package net.luminary.patcher;

import net.luminary.LuminaryMod;
import net.luminary.util.Env;
import net.luminary.util.Plural;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The online patch list, so Luminary can patch a new shader pack release without a new Luminary
 * build. It is one JSON file on ethrocky.net ({@link #URL}, format in docs/SHADERPACK-MANIFEST.md).
 *
 * Nothing is fetched at game start. The first time in a session that the patcher window opens, or
 * that a pack is patched without it (the Patch Shader Pack key, /luminary patcher patchselected, or
 * /luminarypack patch with or without a pack named), the list is fetched in the background, and
 * Refresh in that window fetches it again. A good copy is saved in
 * the config folder and used when the site can't be reached; with neither, only the patches built
 * into the jar are offered, so Photon always keeps working. A list that can't be read, or any part of
 * it, is left out and never stops the patcher. A list release with the id of one the jar carries is
 * only used when it was made at a newer patch version (see PatchCatalog.merge); the ones set aside
 * are logged once.
 *
 * Every list, wherever it comes from, is read with the keys built into the jar
 * ({@link PatchSigning#jarKeys}): a release signed with one of them may carry its own GLSL whatever its
 * status, and a release whose signature doesn't check out is left out (see PatchListParser).
 *
 * Java system properties, for testing a list before it goes live:
 *   luminary.patcher.manifest=URL or file path  read the list from there instead of {@link #URL}; blank
 *                                               counts as not set. A Windows path works as typed, also
 *                                               in quotes or mangled by a launcher (see
 *                                               {@link #manifestPath})
 *   luminary.patcher.testing=true               also offer releases marked "testing", which may then carry
 *                                               the text of their new files in the list unsigned
 *   luminary.patcher.online=false               never download; the saved copy (if any) and the built-in
 *                                               patches only. A test list given as a file path is still
 *                                               read (it goes nowhere); one given as a web address is not
 */
public final class RemotePatchList {

    /** Where the live patch list is fetched from, unless {@link #MANIFEST_PROPERTY} is set. Only a
     *  list fetched from here is saved for later sessions. */
    public static final String URL = "https://ethrocky.net/luminary/shaderpacks/v1/manifest.json";
    /** System property: a URL or file path to read the list from instead of {@link #URL}. A list read
     *  this way is never saved, and the saved copy isn't used alongside it. */
    public static final String MANIFEST_PROPERTY = "luminary.patcher.manifest";
    /** System property: "true" also offers releases marked "testing". */
    public static final String TESTING_PROPERTY = "luminary.patcher.testing";
    /** System property: "false" stops every fetch. The saved copy, if there is one, and the built-in
     *  patches stay in use. */
    public static final String ONLINE_PROPERTY = "luminary.patcher.online";

    /** The note on a list read from {@link #MANIFEST_PROPERTY} rather than the live address. */
    private static final String TEST_NOTE = "test list";

    /** What the window and the log add when a test list file given as a Windows path can't be read:
     *  a path with forward slashes goes through every launcher as it is. */
    static final String FORWARD_SLASH_HINT = "write its path with forward slashes, like C:/Users/Alex/manifest.json";

    /** Bigger than any real list could be; a response past this is cut off and refused. */
    private static final int MAX_BYTES = 4 * 1024 * 1024;

    /** Where the online packs in use came from. BUILT_IN: no list, so only the jar's patches.
     *  SAVED: the copy an earlier session saved in the config folder. ONLINE: fetched this session. */
    public enum Source { BUILT_IN, SAVED, ONLINE }

    private record State(List<PatchCatalog.Pack> packs, Source source, String note) {}

    private static volatile State state = new State(List.of(), Source.BUILT_IN, "");
    private static volatile boolean loadedSaved;
    private static volatile boolean fetchedThisSession;
    private static volatile boolean fetching;
    /** Goes up every time the packs in use or the line describing them change, so a window can tell
     *  it should look again. Bumped from the fetch thread and the render thread both. */
    private static final AtomicInteger generation = new AtomicInteger();
    private static HttpClient client;

    private RemotePatchList() {}

    /** The online packs in use: from this session's fetch, else the saved copy, else none. */
    public static List<PatchCatalog.Pack> packs() {
        loadSavedOnce();
        return state.packs();
    }

    /** A counter that goes up whenever the packs in use, the line from {@link #describe}, or the
     *  fetching state change. Keep the value read and compare it later to know when to look again.
     *  Safe from any thread. */
    public static int generation() {
        return generation.get();
    }

    /** True while a background fetch is running. */
    public static boolean fetching() {
        return fetching;
    }

    /** One short line for the patcher window about where the patch list came from. */
    public static String describe() {
        loadSavedOnce();
        String test = testList();
        if (fetching) {
            if (test == null) return "Checking ethrocky.net for new patches...";
            return isUrl(test) ? "Checking " + hostOf(test) + " for the test patch list..." : "Reading the test patch list...";
        }
        State s = state;
        String testing = Boolean.getBoolean(TESTING_PROPERTY) ? " Testing releases shown." : "";
        if (s.source() == Source.ONLINE && TEST_NOTE.equals(s.note()) && test != null) {
            return "Patch list: test list from " + test + "." + testing;
        }
        return switch (s.source()) {
            case ONLINE -> (s.note().isEmpty() ? "Patch list: up to date."
                    : "Patch list: from earlier this session (" + s.note() + ").") + testing;
            case SAVED -> "Patch list: saved copy" + (s.note().isEmpty() ? "" : " (" + s.note() + ")") + "." + testing;
            case BUILT_IN -> "Patch list: built-in only" + (s.note().isEmpty() ? "" : " (" + s.note() + ")") + "." + testing;
        };
    }

    /** Fetches in the background. Without {@code force}, only once per session. With the online list
     *  turned off ({@link #ONLINE_PROPERTY}) nothing is downloaded and {@link #fetching} stays false. */
    public static synchronized void refresh(boolean force) {
        loadSavedOnce();
        if (fetching || (fetchedThisSession && !force)) return;
        String test = testList();
        boolean testFile = test != null && !isUrl(test);
        // Turning the online list off stops every download, but a test list given as a file on this
        // computer is still read: reading it goes nowhere, and tests run with the online list off.
        if ("false".equalsIgnoreCase(System.getProperty(ONLINE_PROPERTY)) && !testFile) {
            fetchedThisSession = true;
            if (test != null) {
                LuminaryMod.LOGGER.info("Luminary patcher: test patch list {} not read: the online list is turned off", test);
            }
            if (state.source() == Source.BUILT_IN) set(new State(List.of(), Source.BUILT_IN, "online list turned off"));
            return;
        }
        fetching = true;
        fetchedThisSession = true;
        generation.incrementAndGet();   // so the window shows "Checking..." straight away
        Thread t = new Thread(RemotePatchList::fetch, "Luminary patch list");
        t.setDaemon(true);
        t.start();
    }

    /** The body of the background fetch. A list that gives no packs because it couldn't be read at
     *  all leaves what was in use alone, so a broken upload never wipes a good saved copy. A list that
     *  reads is used even when none of its packs suit this Luminary. */
    private static void fetch() {
        String raw = System.getProperty(MANIFEST_PROPERTY);
        String test = manifestPath(raw);
        String where = test != null ? test : URL;
        if (test != null && !test.equals(raw.strip())) {
            // Say what the path was read as, so whoever set it can see the quotes or control characters a
            // launcher put in were dealt with.
            LuminaryMod.LOGGER.info("Luminary patcher: test patch list location read as {}", test);
        }
        try {
            String text = isUrl(where) ? download(where) : readFile(where);
            // Each release says where it came from, so the patch line never calls a test list online.
            PatchListParser.Parsed parsed = parse(text, where.equals(URL) ? "online" : isUrl(where) ? "test" : "local test");
            if (parsed.packs().isEmpty() && !parsed.skipped().isEmpty() && looksBroken(parsed)) {
                LuminaryMod.LOGGER.warn("Luminary patcher: the patch list from {} can't be used: {}", where, parsed.skipped());
                keepSaved(where.equals(URL) ? "the online list can't be read"
                        : isUrl(where) ? "the test list can't be read" : "the patch list file can't be read");
                return;
            }
            logSkipped(parsed);
            // Only the live list is saved. A test list from the property must not outlive the test.
            if (where.equals(URL)) save(text);
            set(new State(parsed.packs(), Source.ONLINE, where.equals(URL) ? "" : TEST_NOTE));
            LuminaryMod.LOGGER.info("Luminary patcher: patch list from {}: {}", where, Plural.of(parsed.packs().size(), "pack"));
            logSetAside(where.equals(URL) ? "online" : "test", parsed.packs());
        } catch (Answered e) {
            LuminaryMod.LOGGER.info("Luminary patcher: patch list from {} not used ({}), using {}", where,
                    e.getMessage(), fallback());
            keepSaved(e.getMessage());
        } catch (IOException | RuntimeException e) {
            LuminaryMod.LOGGER.info("Luminary patcher: patch list not fetched ({}), using {}", e.toString(), fallback());
            keepSaved(notReached(where));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            keepSaved(notReached(where));
        } finally {
            fetching = false;
            generation.incrementAndGet();
        }
    }

    /** The host answered, or the file was read, but what came back isn't a list to use. The message
     *  is the note shown beside the list in use. */
    private static final class Answered extends IOException {
        Answered(String note) {
            super(note);
        }
    }

    private static boolean isUrl(String where) {
        return where.startsWith("https://") || where.startsWith("http://");
    }

    /** The test list from {@link #MANIFEST_PROPERTY}, cleaned by {@link #manifestPath}, or null when it
     *  isn't set. Set but blank counts as not set, everywhere: the live list and the saved copy are used. */
    private static String testList() {
        return manifestPath(System.getProperty(MANIFEST_PROPERTY));
    }

    /**
     * Where to read a test list from, as {@link #MANIFEST_PROPERTY} gives it, made usable; null when
     * that is null or blank. Pure, so a test can call it.
     *
     * A Windows path is fine as typed, but some launchers read a JVM argument's backslash sequences as
     * escapes, so "C:\lists\rain\manifest.json" arrives with a carriage return where "\r" was and the
     * file name can't be understood. Each control character is turned back into the sequence it came
     * from: \b \t \n \f \r, \a and \v, and any other below a space as an octal escape (\0 to \37).
     * Control characters at the very end are dropped first instead: there they are far more likely a
     * stray line end than a one letter file name. Then spaces at both ends and wrapping quotes, which
     * some launchers keep, are taken off: a matching pair of " or ', and a lone " at either end, as no
     * Windows file name can hold one. A web address comes back as it was, less those.
     */
    public static String manifestPath(String raw) {
        String test = raw == null ? null : unquote(restoreEscapes(raw).trim());
        return test == null || test.isBlank() ? null : test.trim();
    }

    /** {@link #manifestPath}'s first step: trailing control characters off, the rest turned back into
     *  the backslash sequences a launcher made them from. */
    private static String restoreEscapes(String raw) {
        int end = raw.length();
        while (end > 0 && raw.charAt(end - 1) <= ' ') end--;
        StringBuilder out = new StringBuilder(end + 8);
        for (int i = 0; i < end; i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '\b' -> out.append("\\b");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\f' -> out.append("\\f");
                case '\r' -> out.append("\\r");
                case '\u0007' -> out.append("\\a");
                case '\u000B' -> out.append("\\v");
                default -> {
                    if (c < ' ') out.append('\\').append(Integer.toOctalString(c));
                    else out.append(c);
                }
            }
        }
        return out.toString();
    }

    /** Takes off wrapping quotes, as {@link #manifestPath} describes. */
    private static String unquote(String s) {
        while (s.length() >= 2 && (s.charAt(0) == '"' || s.charAt(0) == '\'') && s.charAt(s.length() - 1) == s.charAt(0)) {
            s = s.substring(1, s.length() - 1).trim();
        }
        if (s.startsWith("\"")) s = s.substring(1).trim();
        if (s.endsWith("\"")) s = s.substring(0, s.length() - 1).trim();
        return s;
    }

    /** True for a path written the Windows way: with a backslash, or a drive letter with no slash
     *  after it, which is what is left when a launcher drops the backslashes. Such a path that can't be
     *  read gets {@link #FORWARD_SLASH_HINT}; a path with forward slashes that can't be read is just
     *  missing. Pure, so a test can call it. */
    public static boolean windowsStylePath(String path) {
        if (path == null) return false;
        if (path.indexOf('\\') >= 0) return true;
        char d = path.isEmpty() ? ' ' : path.charAt(0);
        return path.length() > 2 && ((d >= 'A' && d <= 'Z') || (d >= 'a' && d <= 'z')) && path.charAt(1) == ':'
                && path.charAt(2) != '/';
    }

    /** The host of a web address, for the line the window shows, or the address itself if it has none. */
    private static String hostOf(String url) {
        try {
            String host = URI.create(url).getHost();
            if (host != null) return host;
        } catch (IllegalArgumentException ignored) {
        }
        return url;
    }

    /** What stays in use after a failed fetch, for the log. */
    private static String fallback() {
        return switch (state.source()) {
            case ONLINE -> "the list fetched earlier";
            case SAVED -> "the saved copy";
            case BUILT_IN -> "the built-in patches";
        };
    }

    /** The note for a list that couldn't be had at all: no connection to its host, or a test file
     *  that couldn't be read. */
    private static String notReached(String where) {
        if (!isUrl(where)) return "patch list file not read";
        try {
            String host = URI.create(where).getHost();
            if (host != null) return host + " not reached";
        } catch (IllegalArgumentException ignored) {
        }
        return "patch list site not reached";
    }

    /** A whole list that gave nothing because it couldn't be read at all, rather than one whose
     *  packs simply aren't for this Luminary. */
    private static boolean looksBroken(PatchListParser.Parsed parsed) {
        String first = parsed.skipped().get(0);
        return first.startsWith("not ") || first.startsWith("no packs");
    }

    /** The fetch failed: whatever was in use stays in use, with the reason shown beside it. */
    private static void keepSaved(String why) {
        State s = state;
        set(new State(s.packs(), s.source(), why));
    }

    /** Reads a list with this Luminary's version, the testing property, the jar's signing keys and the
     *  jar's files. {@code origin} is what every release says it came from: "online", "saved", "local
     *  test" or "test". */
    private static PatchListParser.Parsed parse(String text, String origin) {
        return PatchListParser.parse(text, Boolean.getBoolean(TESTING_PROPERTY),
                Env.modVersion("luminary"), PatchCatalog::hasBundledFile, origin, PatchSigning.jarKeys());
    }

    /** Set once the log has said this Java runtime can't check signatures. */
    private static volatile boolean saidNoEd25519;

    /** Logs each release a list left out, with the reason, at INFO: a list fetched or read this session
     *  and the saved copy alike. Releases left out only for their status ("testing", "review",
     *  "withdrawn") get no line, and a runtime without Ed25519 gets one WARN a session in place of a line
     *  for each signed release. */
    private static void logSkipped(PatchListParser.Parsed parsed) {
        for (String s : parsed.skipped()) {
            // Releases waiting for testing or review are normal and not worth a line each.
            if (s.contains("status \"testing\"") || s.contains("status \"review\"") || s.contains("status \"withdrawn\"")) continue;
            // A runtime without Ed25519 leaves out every signed release: said once a session, not once each.
            if (s.contains(PatchSigning.NO_ED25519)) {
                if (!saidNoEd25519) {
                    saidNoEd25519 = true;
                    LuminaryMod.LOGGER.warn("Luminary patcher: this Java runtime has no Ed25519, so the patch list's "
                            + "signed releases are left out and only the unsigned ones are used");
                }
                continue;
            }
            LuminaryMod.LOGGER.info("Luminary patcher: patch list entry left out: {}", s);
        }
    }

    private static void set(State s) {
        state = s;
        generation.incrementAndGet();
    }

    private static String download(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", userAgent())
                .header("Accept", "application/json")
                .GET().build();
        HttpResponse<InputStream> response = http().send(request, HttpResponse.BodyHandlers.ofInputStream());
        // A test list given as a web address comes this way too, and is never called the online list.
        String what = url.equals(URL) ? "online list" : "test list";
        try (InputStream in = response.body()) {
            if (response.statusCode() != 200) throw new Answered(what + " not available, HTTP " + response.statusCode());
            // One byte past the limit is enough to tell a list is too large, without reading all of it.
            byte[] body = in.readNBytes(MAX_BYTES + 1);
            if (body.length > MAX_BYTES) throw new Answered(what + " too large");
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    /** Reads a test list file. A file that can't be read is an {@link Answered}, so the window says
     *  why; for a Windows style path that note also says to use forward slashes, which the log line
     *  {@link #fetch} writes carries too. */
    private static String readFile(String path) throws IOException {
        String hint = windowsStylePath(path) ? ": " + FORWARD_SLASH_HINT : "";
        Path p;
        try {
            p = path.startsWith("file:") ? Path.of(URI.create(path)) : Path.of(path);
        } catch (IllegalArgumentException e) {   // a bad URI or path (InvalidPathException is one)
            LuminaryMod.LOGGER.info("Luminary patcher: test patch list file name {} not understood ({})", path, e.getMessage());
            throw new Answered("patch list file name not understood" + hint);
        }
        String text;
        try {
            text = Files.size(p) > MAX_BYTES ? null : Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // Thrown as Answered, so the window's note says the file wasn't read and, for a Windows
            // style path, adds the forward slash hint.
            LuminaryMod.LOGGER.info("Luminary patcher: test patch list file {} not read ({})", p, e.toString());
            throw new Answered("patch list file not read" + hint);
        }
        if (text == null) throw new Answered("patch list file too large");
        return text;
    }

    /** The client for the list download, made on first use. PackRequests keeps its own, which never
     *  follows a redirect. */
    static synchronized HttpClient http() {
        if (client == null) {
            client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(8))
                    .followRedirects(HttpClient.Redirect.NORMAL)   // never from https down to http
                    .build();
        }
        return client;
    }

    /** The User-Agent sent with every request: the Luminary and Minecraft versions and the loader's
     *  name, nothing about the player. Pack requests send it too. */
    static String userAgent() {
        String loader;
//? if fabric {
        loader = "fabric";
//?} else {
        /*loader = "neoforge";
*///?}
        return "Luminary/" + orUnknown(Env.modVersion("luminary")) + " (Minecraft " + orUnknown(Env.modVersion("minecraft"))
                + "; " + loader + ")";
    }

    private static String orUnknown(String s) {
        return s == null ? "unknown" : s;
    }

    /** Where the list fetched from {@link #URL} is saved: config/luminary/shaderpack-patches.json.
     *  Every build that has saved one used this path (the 0.18 releases saved none), so there is no
     *  older place to read it from. Public so a test can check the path. */
    public static Path savedFile() {
        return Env.configDir().resolve("luminary").resolve("shaderpack-patches.json");
    }

    /** The saved copy is read on first use, not at game start. */
    private static void loadSavedOnce() {
        if (loadedSaved) return;
        synchronized (RemotePatchList.class) {
            if (loadedSaved) return;
            loadedSaved = true;
            String test = testList();
            if (test != null) {
                // A test list is never mixed with the saved one. A test list file is read now, so the
                // patch command sees it as well as the patcher window; a web address waits for a fetch.
                if (!isUrl(test)) {
                    fetchedThisSession = true;
                    fetching = true;
                    fetch();
                }
                return;
            }
            Path f = savedFile();
            try {
                PatchListParser.Parsed parsed = readSaved(f);
                if (parsed == null) return;
                // The saved copy is read as a fetched list is, so what it leaves out is logged the same way.
                logSkipped(parsed);
                if (parsed.packs().isEmpty()) return;
                String age = java.time.LocalDate.ofInstant(Files.getLastModifiedTime(f).toInstant(),
                        java.time.ZoneId.systemDefault()).toString();
                set(new State(parsed.packs(), Source.SAVED, "from " + age));
                logSetAside("saved", parsed.packs());
            } catch (IOException | RuntimeException e) {
                LuminaryMod.LOGGER.info("Luminary patcher: saved patch list not used ({})", e.toString());
            }
        }
    }

    /**
     * Reads a saved patch list file the way the saved copy is read: the same parse as a fetched list
     * (this Luminary's version, the testing property, new files only from the jar), with origin "saved".
     * Null when {@code f} isn't a regular file or is over the size limit. Nothing in use changes, so a
     * test can read a list it wrote, and merge it with {@link PatchCatalog#merge} to see what would
     * be patched with.
     */
    public static PatchListParser.Parsed readSaved(Path f) throws IOException {
        if (!Files.isRegularFile(f) || Files.size(f) > MAX_BYTES) return null;
        return parse(Files.readString(f, StandardCharsets.UTF_8), "saved");
    }

    /** The set-aside lines last logged, with the list they came from, so the same list read again
     *  doesn't log them again. */
    private static String loggedSetAside = "";
    private static final Object LOG_LOCK = new Object();

    /**
     * Logs once, at INFO, each release of a list just put in use that the jar's own release of the same
     * id is used in place of, as the list's is not of a newer patch version (see PatchCatalog.merge).
     * {@code which}: "saved", "online" or "test", for the line.
     */
    private static void logSetAside(String which, List<PatchCatalog.Pack> packs) {
        List<String> lines = PatchCatalog.setAside(PatchCatalog.builtIn(), packs);
        synchronized (LOG_LOCK) {
            String key = which + lines;
            if (lines.isEmpty() || key.equals(loggedSetAside)) return;
            loggedSetAside = key;
        }
        for (String s : lines) {
            LuminaryMod.LOGGER.info("Luminary patcher: the {} patch list's {}, so the built-in patch is used", which, s);
        }
    }

    /** Written beside and moved over, so a game closing mid-write can't leave half a file. */
    private static void save(String text) {
        Path f = savedFile();
        try {
            Files.createDirectories(f.getParent());
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LuminaryMod.LOGGER.info("Luminary patcher: patch list not saved ({})", e.toString());
        }
    }
}
