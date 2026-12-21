package net.luminary.patcher;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.luminary.LuminaryMod;
import net.luminary.util.Env;

import java.io.InputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.UnresolvedAddressException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Shader pack requests: a player asks for a pack Luminary can't patch yet, from the patcher window
 * or with /luminarypack request. Each one becomes an issue on ethrocky.net/issues through the site's
 * issue API (POST /api/issues), labelled shader-pack-request. The pack, version and note go in the
 * title and in the body, the same way every time: a readable list, then a JSON block a later process
 * can read (format in docs/SHADERPACK-MANIFEST.md). A request is only a request: nothing here writes
 * a patch, and it never adds a pack.
 *
 * Sent: what the player typed (pack, version, note), the Luminary and Minecraft versions, the loader's name,
 * and, from the window, the pack's file name and SHA-1 so the exact release can be found. Nothing
 * else about the player or the computer.
 *
 * The site takes 5 issues an hour from one connection and answers 429 past that. The mod keeps to
 * the same 5 an hour itself within a game session, and after a 429 it waits before sending again.
 * A request that surely wasn't filed (no connection, 429, any other 3xx or 4xx) doesn't count and
 * can be sent again. One whose answer was lost after it went out (no answer in time, a reset, a
 * 5xx) may have been filed, so it still counts, the cooldown stays, and the player is told to look
 * at the issues page before sending it again.
 */
public final class PackRequests {

    /** The site's issue API that requests are posted to, unless {@link #ENDPOINT_PROPERTY} is set. */
    public static final String ENDPOINT = "https://ethrocky.net/api/issues";
    /** The public issues page, named in messages so a player can check whether a request went in. */
    public static final String ISSUES_PAGE = "https://ethrocky.net/issues";
    /** Java system property: send requests somewhere else, for testing without filing real issues. */
    public static final String ENDPOINT_PROPERTY = "luminary.requests.endpoint";
    /** The site's project for these issues. It must be exactly this. */
    public static final String PROJECT = "Luminary";
    /** The site strips a label it doesn't have yet, and the issue is still filed. */
    public static final String LABEL = "shader-pack-request";

    /** Longest pack name a request takes, in characters as the text fields count them. */
    public static final int MAX_PACK = 80;
    /** Longest version a request takes, in characters. */
    public static final int MAX_VERSION = 40;
    /** Longest note a request takes, in characters. */
    public static final int MAX_NOTE = 500;
    /** The site's limits. */
    static final int MAX_TITLE = 200;
    /** What the pack and version may take of the title, in the units the 200 is counted in, so the
     *  note always has room after them. */
    private static final int TITLE_PACK = 80;
    private static final int TITLE_VERSION = 40;
    static final int MAX_BODY = 50_000;
    static final int MAX_PER_HOUR = 5;
    private static final long HOUR_MS = 3_600_000;
    private static final long COOLDOWN_MS = 60_000;
    /** How long to hold off after the site says 429 without saying for how long. */
    private static final long BACK_OFF_MS = 15 * 60_000;
    /** The most of the site's own words a refusal shows, and the longest answer read for them. */
    static final int MAX_SITE_MESSAGE = 160;
    private static final int MAX_ANSWER = 16_384;
    /** Minecraft's formatting character, which would restyle the rest of a chat line. */
    private static final char FORMATTING = (char) 0xA7;

    /**
     * One request as the player made it. The text is taken as typed and cleaned when the title and
     * body are built.
     *
     * @param pack     pack name as the player wrote it
     * @param version  release, "" when not known
     * @param note     anything else the player wants to say, may be ""
     * @param from     "patcher" or "command"
     * @param packId   the patch list's id when Luminary recognised the pack, else ""
     * @param file     the pack's file name in the shaderpacks folder, else ""
     * @param sha1     the zip's SHA-1, else ""
     * @param detail   what the patcher found ("BSL v10, 3 of 12 patch points fit..."), else ""
     */
    public record Request(String pack, String version, String note, String from, String packId, String file,
                          String sha1, String detail) {}

    /** What a send ended in, with {@code message} for the player. {@code url} is the new issue's page
     *  when the site said which, the issues page when it didn't, and "" when nothing was filed. */
    public record Outcome(boolean ok, String message, String url) {}

    private static long lastSent;
    private static long blockedUntil;
    /** When each request this session went out, for the 5 an hour. */
    private static final Deque<Long> sentTimes = new ArrayDeque<>();
    private static final Set<String> sentThisSession = new HashSet<>();
    /** Its own client: a redirect must not be followed, because following one turns the POST into a
     *  GET that can answer 200 without filing anything. */
    private static HttpClient client;

    private PackRequests() {}

    private static synchronized HttpClient http() {
        if (client == null) {
            client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(8))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
        }
        return client;
    }

    /** Why this request can't be sent now, or null when it can. */
    public static synchronized String problem(Request r) {
        if (!visible(clean(r.pack()))) return "Type the pack's name first.";
        if (chars(r.pack()) > MAX_PACK) return "The pack name is too long (" + MAX_PACK + " characters at most).";
        if (chars(r.version()) > MAX_VERSION) return "The version is too long (" + MAX_VERSION + " characters at most).";
        if (chars(r.note()) > MAX_NOTE) return "The note is too long (" + MAX_NOTE + " characters at most).";
        if (sentThisSession.contains(key(r))) return "You've already requested this pack in this session.";
        long now = System.currentTimeMillis();
        if (now < blockedUntil) return tooMany();
        // A sliding hour: send times older than an hour stop counting.
        while (!sentTimes.isEmpty() && sentTimes.peekFirst() <= now - HOUR_MS) sentTimes.pollFirst();
        if (sentTimes.size() >= MAX_PER_HOUR) return tooMany();
        long wait = lastSent + COOLDOWN_MS - now;
        if (lastSent != 0 && wait > 0) {
            long s = wait / 1000 + 1;
            return "Please wait " + s + (s == 1 ? " second" : " seconds") + " before sending another request.";
        }
        return null;
    }

    /** Characters as the text fields count them, so a character that takes two units counts once. */
    private static int chars(String s) {
        return s.codePointCount(0, s.length());
    }

    private static String tooMany() {
        return "Too many requests from your connection for now (the site takes " + MAX_PER_HOUR
                + " an hour). Please try again later.";
    }

    /** Sends in the background. Completes with what happened; never completes exceptionally. */
    public static CompletableFuture<Outcome> send(Request r) {
        synchronized (PackRequests.class) {
            String why = problem(r);
            if (why != null) return CompletableFuture.completedFuture(new Outcome(false, why, ""));
            long now = System.currentTimeMillis();
            lastSent = now;
            sentTimes.addLast(now);
            sentThisSession.add(key(r));
        }
        CompletableFuture<HttpResponse<String>> sent;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(System.getProperty(ENDPOINT_PROPERTY, ENDPOINT)))
                    .timeout(Duration.ofSeconds(20))
                    .header("User-Agent", RemotePatchList.userAgent())
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload(r)))
                    .build();
            // The request timeout covers the answer's headers; this also covers a body that stalls.
            sent = http().sendAsync(request, HttpResponse.BodyHandlers.ofString()).orTimeout(30, TimeUnit.SECONDS);
        } catch (RuntimeException e) {
            forget(r);
            return CompletableFuture.completedFuture(new Outcome(false, "Request not sent: " + e.getMessage(), ""));
        }
        return sent.handle((response, error) -> {
            try {
                return outcome(r, response, error);
            } catch (RuntimeException e) {
                return new Outcome(false, "Request not sent: " + e, "");
            }
        });
    }

    /** Turns the site's answer into what the player is told. A lost answer or a 5xx may still have
     *  filed the issue, so those keep counting towards the hourly limit; a refusal, or a request that
     *  never left this machine, doesn't. */
    private static Outcome outcome(Request r, HttpResponse<String> response, Throwable error) {
        if (error != null) {
            if (neverSent(error)) {
                forget(r);
                LuminaryMod.LOGGER.info("Luminary: pack request not sent ({})", error.toString());
                return new Outcome(false, "Couldn't reach ethrocky.net. Check your connection and try again.", "");
            }
            mayRetry(r);
            LuminaryMod.LOGGER.info("Luminary: no answer to a pack request ({})", error.toString());
            return new Outcome(false, "No answer from ethrocky.net. The request may still have been filed: look at "
                    + ISSUES_PAGE + " before sending it again.", "");
        }
        int code = response.statusCode();
        if (code == 429) {
            forget(r);
            backOff(response);
            LuminaryMod.LOGGER.info("Luminary: pack request refused, too many requests from this connection");
            return new Outcome(false, tooMany(), "");
        }
        if (code >= 500) {
            mayRetry(r);
            LuminaryMod.LOGGER.info("Luminary: pack request answered HTTP {}", code);
            return new Outcome(false, "The site had a problem (HTTP " + code + "). The request may still have been filed: look at "
                    + ISSUES_PAGE + " before sending it again.", "");
        }
        if (code / 100 != 2) {
            forget(r);
            String said = siteMessage(response.body());
            LuminaryMod.LOGGER.info("Luminary: pack request refused, HTTP {}{}", code, said.isEmpty() ? "" : ": " + said);
            return new Outcome(false, "The site didn't take the request (HTTP " + code + ")"
                    + (said.isEmpty() ? "." : ": " + said + (said.matches(".*[.!?]$") ? "" : ".")), "");
        }
        String url = issueUrl(response.body());
        LuminaryMod.LOGGER.info("Luminary: pack request sent for {} {}", clean(r.pack()), url);
        return new Outcome(true, "Request sent. Thanks!", url);
    }

    /** After a 429, hold off for as long as the site asks (Retry-After in seconds, at most an hour),
     *  or a quarter of an hour when it doesn't say. */
    private static synchronized void backOff(HttpResponse<String> response) {
        long wait = BACK_OFF_MS;
        String after = response.headers().firstValue("Retry-After").orElse("").trim();
        if (after.matches("\\d{1,6}")) wait = Math.min(HOUR_MS, Long.parseLong(after) * 1000L);
        blockedUntil = Math.max(blockedUntil, System.currentTimeMillis() + wait);
    }

    /** True when the failure came before the request could reach the site at all. */
    private static boolean neverSent(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof ConnectException || t instanceof UnknownHostException
                    || t instanceof UnresolvedAddressException || t instanceof HttpConnectTimeoutException
                    || t instanceof javax.net.ssl.SSLException) return true;
            if (t.getCause() == t) break;
        }
        return false;
    }

    /** The answer was lost, so the request may have been filed: it still counts and the cooldown
     *  stays, but the same pack may be sent again once the player has looked. */
    private static synchronized void mayRetry(Request r) {
        sentThisSession.remove(key(r));
    }

    /** A request that didn't go out may be tried again, and doesn't count towards the 5 an hour. */
    private static synchronized void forget(Request r) {
        sentThisSession.remove(key(r));
        // With two sends in flight the newest time may be the other one's; only the count matters.
        if (!sentTimes.isEmpty()) sentTimes.pollLast();
        lastSent = 0;
    }

    private static String key(Request r) {
        // Joined with a character clean() never leaves in, so "A|B" + "C" and "A" + "B|C" stay apart.
        return (clean(r.pack()) + (char) 0 + version(r)).toLowerCase(Locale.ROOT);
    }

    /**
     * What the site said about a refused request, for the player to read: the first text found under
     * "error", "message", "detail" or "errors" in a JSON answer, else a plain text answer. Made one
     * line by {@link #clean}, with Minecraft's formatting character dropped, and cut to
     * {@link #MAX_SITE_MESSAGE} characters. An HTML page (a proxy's error page) or an answer too long
     * to be a message gives "".
     */
    static String siteMessage(String body) {
        if (body == null || body.length() > MAX_ANSWER) return "";
        String text = body.strip();
        if (text.startsWith("<")) return "";
        try {
            text = messageIn(JsonParser.parseString(text), 0);
        } catch (RuntimeException notJson) {
            // Plain text: shown as it is.
        }
        text = clean(text.replace(FORMATTING, ' '));
        return text.length() > MAX_SITE_MESSAGE ? cut(text, MAX_SITE_MESSAGE - 3).stripTrailing() + "..." : text;
    }

    private static String messageIn(JsonElement e, int depth) {
        if (e == null || e.isJsonNull() || depth > 3) return "";
        // Only text counts: {"error": true, "message": "..."} must reach "message", not show "true".
        if (e.isJsonPrimitive()) return e.getAsJsonPrimitive().isString() ? e.getAsString() : "";
        if (e.isJsonArray()) return e.getAsJsonArray().isEmpty() ? "" : messageIn(e.getAsJsonArray().get(0), depth + 1);
        JsonObject o = e.getAsJsonObject();
        for (String key : new String[] {"error", "message", "detail", "errors"}) {
            String s = messageIn(o.get(key), depth + 1);
            if (!s.isBlank()) return s;
        }
        return "";
    }

    private static String issueUrl(String body) {
        try {
            JsonElement e = JsonParser.parseString(body);
            if (e.isJsonObject() && e.getAsJsonObject().has("id")) {
                String id = e.getAsJsonObject().get("id").getAsString();
                // The id becomes part of a link shown in chat, so only a plain one is used.
                if (id.matches("[A-Za-z0-9_-]{1,64}")) return ISSUES_PAGE + "/" + id;
            }
        } catch (RuntimeException ignored) {
        }
        return ISSUES_PAGE;
    }

    /** title, body, project and labels, plus the author the site's own form sends. No "website":
     *  that is the form's spam trap, and an issue with it filled in is dropped. */
    static String payload(Request r) {
        JsonObject o = new JsonObject();
        o.addProperty("title", title(r));
        o.addProperty("body", body(r));
        o.addProperty("project", PROJECT);
        JsonArray labels = new JsonArray();
        labels.add(LABEL);
        o.add("labels", labels);
        o.addProperty("author", "anonymous");
        return new Gson().toJson(o);
    }

    /** "Shader pack request: <pack> | Version: <version> | Note: <note>", at most 200 characters, with
     *  all three parts always there. The pack and version each have a share of the 200, so the note
     *  always has room; any part too long for its share is cut short with "...". The body always has
     *  all of it. */
    static String title(Request r) {
        // A "|" typed in a field would blur where the next field starts.
        String pack = fit(clean(r.pack()).replace('|', '/'), TITLE_PACK);
        String version = version(r).replace('|', '/');
        version = version.isEmpty() ? "not given" : fit(version, TITLE_VERSION);
        String note = clean(r.note()).replace('|', '/');
        String head = "Shader pack request: " + pack + " | Version: " + version + " | Note: ";
        return head + fit(note.isEmpty() ? "none" : note, MAX_TITLE - head.length());
    }

    /** At most {@code max} units, ending in "..." when it had to be cut. */
    private static String fit(String s, int max) {
        if (s.length() <= max) return s;
        return cut(s, Math.max(0, max - 3)).stripTrailing() + "...";
    }

    /** The issue's Markdown body: the request and this game's versions as a list a person reads, then
     *  the same fields as JSON in a fenced block after a marker, for reading back by a program. Typed
     *  text is cleaned and escaped so it shows as plain text. */
    static String body(Request r) {
        String luminary = orUnknown(Env.modVersion("luminary"));
        String minecraft = orUnknown(Env.modVersion("minecraft"));
        String loader = loader();
        String pack = clean(r.pack());
        String version = version(r);
        String note = clean(r.note());
        String file = cut(clean(r.file()), 200);
        String sha1 = r.sha1().matches("[0-9a-f]{40}") ? r.sha1() : "";
        String detail = cut(clean(r.detail()), 1000);

        StringBuilder b = new StringBuilder();
        b.append("A shader pack request, sent from Luminary").append(r.from().equals("command")
                ? " with /luminarypack request.\n\n" : "'s shader pack patcher.\n\n");
        b.append("- **Pack:** ").append(md(pack)).append('\n');
        b.append("- **Version:** ").append(version.isEmpty() ? "not given" : md(version)).append('\n');
        b.append("- **Note:** ").append(note.isEmpty() ? "none" : md(note)).append('\n');
        b.append("- **Luminary:** ").append(md(luminary)).append(" (").append(loader).append(", Minecraft ")
                .append(md(minecraft)).append(")\n");
        if (!file.isEmpty()) {
            b.append("- **Pack file:** ").append(md(file));
            if (!sha1.isEmpty()) b.append(" (SHA-1 ").append(sha1).append(')');
            b.append('\n');
        }
        if (!detail.isEmpty()) b.append("- **Patcher found:** ").append(md(detail)).append('\n');
        b.append("\nThis is a request only. It is not approval to add the pack.\n\n");

        JsonObject data = new JsonObject();
        data.addProperty("type", "luminary-shaderpack-request");
        data.addProperty("format", 1);
        data.addProperty("pack", pack);
        data.addProperty("version", version);
        data.addProperty("note", note);
        data.addProperty("packId", clean(r.packId()));
        data.addProperty("file", file);
        data.addProperty("sha1", sha1);
        data.addProperty("patcher", detail);
        data.addProperty("luminary", luminary);
        data.addProperty("minecraft", minecraft);
        data.addProperty("loader", loader);
        data.addProperty("bridge", PatchCatalog.BRIDGE);
        data.addProperty("from", r.from());
        // A backquote in a note could close the code fence, so it travels escaped.
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(data).replace("`", "\\u0060");
        b.append("<!-- luminary-shaderpack-request -->\n```json\n").append(json).append("\n```\n");
        // Far inside the site's limit with the input limits above; kept as a backstop.
        return b.length() > MAX_BODY ? cut(b.toString(), MAX_BODY) : b.toString();
    }

    /** SHA-1 of a zip for the request, so the exact release can be looked up; "" for a folder or
     *  anything that can't be read. */
    public static String sha1Of(Path pack) {
        if (!Files.isRegularFile(pack)) return "";
        try (InputStream in = Files.newInputStream(pack)) {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    /** One line of text: control characters and line breaks become spaces, invisible characters
     *  that do harm (zero-width space, byte order mark, text direction marks and overrides, soft
     *  hyphen) are dropped, and every kind of space, including the wide space Japanese and Chinese
     *  input types, collapses to one. A name can't turn the rest of the title around. The joiners
     *  that Persian writing and emoji sequences need are kept. */
    static String clean(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]", " ")
                .replaceAll("[\\u00AD\\u061C\\u180E\\u200B\\u200E\\u200F\\u202A-\\u202E\\u2060-\\u2064\\u2066-\\u2069\\uFEFF]", "")
                .replaceAll("[\\p{Z}\\s]+", " ")
                .strip();
    }

    /** True when the text has something a reader can see: not only marks, joiners or the fillers
     *  and blank patterns that draw nothing. */
    static boolean visible(String s) {
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            boolean blank = type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                    || type == Character.FORMAT || type == Character.SPACE_SEPARATOR || type == Character.CONTROL
                    || cp == 0x3164 || cp == 0x115F || cp == 0x1160 || cp == 0xFFA0 || cp == 0x2800;
            if (!blank) return true;
        }
        return false;
    }

    /** The version as typed, with "-" and "?" meaning not known, from the window or the command. */
    static String version(Request r) {
        String v = clean(r.version());
        return v.equals("-") || v.equals("?") ? "" : v;
    }

    /** The patch list's id for a pack the player named, matched on its name or id, else "". */
    public static String knownPackId(String pack) {
        String want = clean(pack).toLowerCase(Locale.ROOT);
        if (want.isEmpty()) return "";
        for (PatchCatalog.Pack p : PatchCatalog.current()) {
            if (p.id().equals(want) || clean(p.name()).toLowerCase(Locale.ROOT).equals(want)) return p.id();
        }
        return "";
    }

    /** At most {@code max} characters, never splitting a character that takes two. */
    public static String cut(String s, int max) {
        if (s.length() <= max) return s;
        int end = max;
        if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))) end--;
        return s.substring(0, end);
    }

    /** Typed text shown as text in the issue, not as Markdown or HTML. */
    private static String md(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) {
            if ("\\`*_[]()<>#|!~{}".indexOf(c) >= 0) out.append('\\');
            out.append(c);
        }
        return out.toString();
    }

    private static String orUnknown(String s) {
        return s == null || s.isBlank() ? "unknown" : s;
    }

    /** The loader's name as the request body shows it. */
    private static String loader() {
//? if fabric {
        return "Fabric";
//?} else {
        /*return "NeoForge";
*///?}
    }
}
