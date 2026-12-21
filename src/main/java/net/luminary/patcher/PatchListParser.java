package net.luminary.patcher;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.luminary.patcher.PatchCatalog.Marker;
import net.luminary.patcher.PatchCatalog.Pack;
import net.luminary.patcher.ShaderPackPatcher.Hunk;
import net.luminary.patcher.ShaderPackPatcher.Manifest;
import net.luminary.patcher.ShaderPackPatcher.NewFile;
import net.luminary.patcher.ShaderPackPatcher.Required;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Reads the online patch list (format in docs/SHADERPACK-MANIFEST.md). It never throws: a list that
 * isn't JSON gives no packs, and a pack or release that is wrong in any way is left out on its own
 * with a reason, while the rest still loads. Fields it doesn't know are ignored, so the list can grow
 * without breaking older Luminary builds.
 *
 * Only releases marked "live" are used. "testing" ones are used too when the player has asked for
 * them (see RemotePatchList.TESTING_PROPERTY), so a release can be tried before it goes out.
 *
 * A release may be signed ("signature", checked by {@link PatchSigning} against the keys the caller
 * passes). A signed release whose signature checks out, and whose signed copy is the list's own pack
 * and release, may add files whose text comes from the list itself (the shared table, with the
 * sha256 inside the release, or "lines"), whatever its status. A release whose signature is bad, made
 * with a key this Luminary doesn't know, or covers something other than what the list says, is left
 * out on its own; it never falls back to the unsigned rules. An unsigned release may only add files
 * the jar carries, unless it is a testing release read with the testing property, so GLSL the jar
 * doesn't have yet can be tried before a Luminary build ships it. Luminary GLSL a list carries as text
 * must declare this build's binding points and patch version (ShaderPackPatcher.listGlslProblem). A
 * release whose patch includes Luminary's shader library without adding it, as every release written
 * before the library existed does through luminary_lights.glsl, gets it added (PatchCatalog.withCore).
 *
 * The jar's own list of built-in packs other than Photon (PatchCatalog.BUILT_IN_LIST) is in the same
 * format and read here too, with the origin "built-in" and no keys.
 *
 * Each release may say which patch version it was made at ("patchVersion", or "generation" in lists
 * written before that name, see {@link #generation}). A list release with the id of a release the jar
 * carries is only used when that number is higher than the jar's (PatchCatalog.merge). Each release
 * may also say the lowest Luminary shader library it calls ("library", see PatchCatalog.LIBRARY); one
 * that needs a newer library than this jar has is left out.
 */
public final class PatchListParser {

    /** The packs read from a list, and one line for each pack, release or file left out, with the
     *  reason. Both lists may be empty. */
    public record Parsed(List<Pack> packs, List<String> skipped) {}

    // Caps on what one list may hold. A list may be unsigned, so a broken or hostile one must not be
    // able to use up memory or time; anything past a cap is left out.
    static final int MAX_PACKS = 64;
    static final int MAX_VERSIONS = 64;
    static final int MAX_HUNKS = 400;
    static final int MAX_LIST_ITEMS = 128;
    static final int MAX_FILE_CHARS = 512 * 1024;
    static final int MAX_LINES = 20_000;
    /** The longest signed text one signature may carry; a release with a longer one is left out. */
    static final int MAX_PAYLOAD_CHARS = 1024 * 1024;
    /** The most signatures one release may carry (more than one only while a key is replaced). */
    static final int MAX_SIGNATURES = 4;
    /** The "v" a signed text carries: the shape of the payload, not of the list. */
    static final int PAYLOAD_FORMAT = 1;

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    // Plain ASCII only: no backslash, colon, space or look-alike character that could make a path
    // land somewhere else on another system.
    private static final Pattern PATH_CHARS = Pattern.compile("[A-Za-z0-9_./-]+");
    /** What a hunk may edit and what a patch may add: shader sources, plus the pack's own settings
     *  and language files for hunks. Nothing a game or launcher would run. */
    private static final Set<String> HUNK_TYPES = Set.of("glsl", "fsh", "vsh", "gsh", "csh", "tcs", "tes",
            "properties", "lang");
    private static final Set<String> NEW_FILE_TYPES = Set.of("glsl", "fsh", "vsh", "gsh", "csh", "tcs", "tes");

    private PatchListParser() {}

    /** A relative path under shaders/ with plain characters, no ".." and nothing absolute. */
    public static boolean safePath(String p) {
        if (p == null || p.length() > 200 || !p.startsWith("shaders/")) return false;
        if (!PATH_CHARS.matcher(p).matches()) return false;
        for (String part : p.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        }
        return true;
    }

    private static boolean typed(String p, Set<String> types) {
        int dot = p.lastIndexOf('.');
        return dot > p.lastIndexOf('/') && types.contains(p.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** Reads the online patch list: {@link #parse(String, boolean, String, Predicate, String)} with the
     *  origin "online". */
    public static Parsed parse(String json, boolean testing, String modVersion, Predicate<String> bundled) {
        return parse(json, testing, modVersion, bundled, "online");
    }

    /** {@link #parse(String, boolean, String, Predicate, String, PatchSigning.Keys)} with no keys, so a
     *  signed release counts as signed with a key this Luminary doesn't know and is left out. */
    public static Parsed parse(String json, boolean testing, String modVersion, Predicate<String> bundled,
                               String origin) {
        return parse(json, testing, modVersion, bundled, origin, PatchSigning.Keys.NONE);
    }

    /**
     * Reads a patch list into packs. Never throws: anything wrong is a line in {@link Parsed#skipped}.
     *
     * @param json        the list's text
     * @param testing     also take releases marked "testing"
     * @param modVersion  this Luminary's version, for minLuminary; null skips that check
     * @param bundled     whether the jar carries a file the list refers to by name
     * @param origin      what every release read says it came from (Manifest.origin): "online" for the
     *                    list fetched from the site, "saved" for its saved copy, "local test" or "test"
     *                    for a test list from a file or a web address, "built-in" for the jar's own
     *                    list. The patch summary words it ({@link ShaderPackPatcher#patchSource}).
     * @param keys        the keys a signed release may be signed with: {@link PatchSigning#jarKeys} for
     *                    the online list, its saved copy and a test list, none for the jar's own list
     */
    public static Parsed parse(String json, boolean testing, String modVersion, Predicate<String> bundled,
                               String origin, PatchSigning.Keys keys) {
        if (keys == null) keys = PatchSigning.Keys.NONE;
        List<Pack> packs = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        JsonObject root;
        try {
            JsonElement e = JsonParser.parseString(json);
            if (!e.isJsonObject()) {
                skipped.add("not a JSON object");
                return new Parsed(List.of(), skipped);
            }
            root = e.getAsJsonObject();
        } catch (RuntimeException e) {
            skipped.add("not valid JSON: " + e.getMessage());
            return new Parsed(List.of(), skipped);
        }
        Map<String, String> files = readFiles(root, skipped);
        JsonArray list = array(root, "packs");
        if (list == null) {
            skipped.add("no packs list");
            return new Parsed(List.of(), skipped);
        }
        Set<String> seenPacks = new HashSet<>();
        for (int i = 0; i < list.size() && packs.size() < MAX_PACKS; i++) {
            try {
                JsonObject p = list.get(i).getAsJsonObject();
                String id = string(p, "id");
                if (id == null || !ID.matcher(id).matches() || !seenPacks.add(id)) {
                    skipped.add("pack " + i + ": missing, odd or repeated id");
                    continue;
                }
                Pack pack = readPack(id, p, files, testing, modVersion, bundled, skipped, origin, keys);
                if (pack != null) packs.add(pack);
            } catch (RuntimeException e) {
                skipped.add("pack " + i + ": " + e);
            }
        }
        return new Parsed(List.copyOf(packs), skipped);
    }

    /** The shared file table: key to text, each checked against its sha256 when one is given. */
    private static Map<String, String> readFiles(JsonObject root, List<String> skipped) {
        Map<String, String> out = new HashMap<>();
        JsonElement f = root.get("files");
        if (f == null || !f.isJsonObject()) return out;
        for (Map.Entry<String, JsonElement> e : f.getAsJsonObject().entrySet()) {
            try {
                if (!e.getValue().isJsonObject()) continue;
                String text = lines(e.getValue().getAsJsonObject());
                if (text == null) {
                    skipped.add("file " + e.getKey() + ": no lines, or too long");
                    continue;
                }
                String sha = string(e.getValue().getAsJsonObject(), "sha256");
                if (sha != null && !sha.equalsIgnoreCase(sha256(text))) {
                    skipped.add("file " + e.getKey() + ": sha256 doesn't match");
                    continue;
                }
                out.put(e.getKey(), text);
            } catch (RuntimeException ex) {
                skipped.add("file " + e.getKey() + ": " + ex);
            }
        }
        return out;
    }

    private static Pack readPack(String id, JsonObject p, Map<String, String> files, boolean testing,
                                 String modVersion, Predicate<String> bundled, List<String> skipped,
                                 String origin, PatchSigning.Keys keys) {
        String name = orEmpty(string(p, "name"));
        String page = orEmpty(string(p, "page"));
        // The pack's download page may come from an unsigned list, so one that isn't https is dropped.
        if (!page.isEmpty() && !page.startsWith("https://")) page = "";
        List<Marker> detect = markers(p, "detect");
        List<Marker> exclude = markers(p, "exclude");
        if (detect.isEmpty()) {
            skipped.add(id + ": no usable detect markers");
            return null;
        }
        Set<String> patched = new LinkedHashSet<>();
        JsonArray pf = array(p, "patchedFiles");
        if (pf != null) {
            for (int i = 0; i < pf.size() && i < MAX_LIST_ITEMS; i++) {
                String rel = pf.get(i).isJsonPrimitive() ? pf.get(i).getAsString() : null;
                if (safePath(rel)) patched.add(rel);
            }
        }
        List<Manifest> versions = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        JsonArray vs = array(p, "versions");
        if (vs != null) {
            for (int i = 0; i < vs.size() && versions.size() < MAX_VERSIONS; i++) {
                try {
                    JsonObject v = vs.get(i).getAsJsonObject();
                    String vid = string(v, "id");
                    if (vid == null || !ID.matcher(vid).matches() || !seen.add(vid)) {
                        skipped.add(id + " release " + i + ": missing, odd or repeated id");
                        continue;
                    }
                    String why = notUsable(v, testing, modVersion);
                    if (why != null) {
                        skipped.add(id + "/" + vid + ": " + why);
                        continue;
                    }
                    // A signature that is there must check out, or the release is left out: it never
                    // falls back to the rules for an unsigned release.
                    String unsigned = signatureProblem(p, v, keys);
                    if (unsigned != null && !unsigned.isEmpty()) {
                        skipped.add(id + "/" + vid + ": " + unsigned);
                        continue;
                    }
                    boolean signed = unsigned != null;
                    boolean inline = signed || (testing && "testing".equalsIgnoreCase(string(v, "status")));
                    Manifest m = readVersion(vid, v, files, bundled, inline, signed, skipped, id, origin);
                    if (m == null) continue;
                    versions.add(m);
                    // A file a release adds also marks a pack that has been patched already.
                    for (NewFile f : m.newFiles()) patched.add(f.path());
                } catch (RuntimeException e) {
                    skipped.add(id + " release " + i + ": " + e);
                }
            }
        }
        return new Pack(id, name.isEmpty() ? id : name, page, detect, exclude, List.copyOf(patched),
                List.copyOf(versions));
    }

    private static List<Marker> markers(JsonObject p, String key) {
        List<Marker> out = new ArrayList<>();
        JsonArray d = array(p, key);
        if (d != null) {
            for (int i = 0; i < d.size() && i < MAX_LIST_ITEMS; i++) {
                if (!d.get(i).isJsonObject()) continue;
                String file = string(d.get(i).getAsJsonObject(), "file");
                String text = string(d.get(i).getAsJsonObject(), "text");
                // A marker this short could turn up in any pack and claim it.
                if (safePath(file) && text != null && text.length() >= 4) out.add(new Marker(file, text));
            }
        }
        return List.copyOf(out);
    }

    /** Why a release must not be used here, or null when it may. */
    private static String notUsable(JsonObject v, boolean testing, String modVersion) {
        String status = orEmpty(string(v, "status")).toLowerCase(Locale.ROOT);
        if (!status.equals("live") && !(testing && status.equals("testing"))) {
            return "status \"" + status + "\"";
        }
        // A release written against another bridge would call GLSL this jar doesn't have. The number is
        // read from its text, as library() reads its own, so 3.9999999999999999 can never pass as 3 here
        // and as 4 in the signed copy.
        JsonElement bridge = v.get("bridge");
        int b = -1;
        if (bridge != null && !bridge.isJsonNull()) {
            String text = bridge.isJsonPrimitive() && bridge.getAsJsonPrimitive().isNumber() ? bridge.getAsString() : "";
            if (!WHOLE.matcher(text).matches()) return "its bridge isn't a whole number";
            b = Integer.parseInt(text);
        }
        if (b != PatchCatalog.BRIDGE) return "made for bridge " + b + ", this Luminary is " + PatchCatalog.BRIDGE;
        // A release calling shader library functions this jar's library doesn't have would not compile.
        int library = library(v);
        if (library < 0) return "its library isn't a whole number";
        if (library > PatchCatalog.LIBRARY) {
            return "needs a newer Luminary (library " + library + ", this one has " + PatchCatalog.LIBRARY + ")";
        }
        String min = string(v, "minLuminary");
        if (min != null && modVersion != null && compareVersions(modVersion, min) < 0) {
            return "needs Luminary " + min;
        }
        return null;
    }

    /** Up to six digits, as for the patch version: nothing a hostile list can make costly. */
    private static final Pattern LIBRARY = Pattern.compile("\\d{1,6}");
    /** The same, for the bridge. */
    private static final Pattern WHOLE = Pattern.compile("\\d{1,6}");

    /** A release's "library", the lowest API level of Luminary's shader library its hunks and files
     *  call (PatchCatalog.LIBRARY). Missing reads as 1, the first level, which every list written
     *  before the field existed was made for. Anything but a whole number from 0 to 999999 gives -1. */
    static int library(JsonObject v) {
        JsonElement l = v.get("library");
        if (l == null || l.isJsonNull()) return 1;
        if (!l.isJsonPrimitive() || !l.getAsJsonPrimitive().isNumber()) return -1;
        String text = l.getAsString();
        return LIBRARY.matcher(text).matches() ? Integer.parseInt(text) : -1;
    }

    /**
     * Whether a release's signature holds. Null when it carries none. "" when one of its signatures is
     * by a key in {@code keys}, checks out ({@link PatchSigning#verify}), and signs a copy of exactly
     * this pack (without "versions") and this release (without "signature"). Otherwise why not, one
     * reason for each signature, for the skip line.
     */
    private static String signatureProblem(JsonObject pack, JsonObject v, PatchSigning.Keys keys) {
        JsonElement s = v.get("signature");
        if (s == null) return null;
        List<JsonElement> entries = new ArrayList<>();
        if (s.isJsonObject()) entries.add(s);
        else if (s.isJsonArray()) s.getAsJsonArray().forEach(entries::add);
        else return "its signature is neither an object nor a list";
        if (entries.isEmpty()) return "its signature list is empty";
        if (entries.size() > MAX_SIGNATURES) return "it has more than " + MAX_SIGNATURES + " signatures";
        JsonObject packCopy = without(pack, "versions");
        JsonObject releaseCopy = without(v, "signature");
        List<String> why = new ArrayList<>();
        for (JsonElement e : entries) {
            if (!e.isJsonObject()) {
                why.add("a signature is not an object");
                continue;
            }
            JsonObject o = e.getAsJsonObject();
            String key = string(o, "key"), payload = string(o, "payload"), sig = string(o, "sig");
            if (payload != null && payload.length() > MAX_PAYLOAD_CHARS) {
                why.add("its signed text is over " + MAX_PAYLOAD_CHARS / 1024 + " KB");
                continue;
            }
            String bad = PatchSigning.verify(keys, key, payload, sig);
            if (bad == null) bad = payloadDiffers(payload, packCopy, releaseCopy);
            if (bad == null) return "";
            if (!why.contains(bad)) why.add(bad);
        }
        return String.join("; ", why);
    }

    /** Null when a signed text holds exactly this pack and release, else what differs, as
     *  {@link #sameJson} compares them. */
    private static String payloadDiffers(String payload, JsonObject pack, JsonObject release) {
        JsonObject o;
        try {
            JsonElement e = JsonParser.parseString(payload);
            if (!e.isJsonObject()) return "its signed text is not a JSON object";
            o = e.getAsJsonObject();
        } catch (RuntimeException e) {
            return "its signed text is not JSON";
        }
        JsonElement format = o.get("v");
        if (format == null || !format.isJsonPrimitive() || !format.getAsJsonPrimitive().isNumber()
                || !String.valueOf(PAYLOAD_FORMAT).equals(format.getAsString())) {
            return "its signed text is not format " + PAYLOAD_FORMAT;
        }
        if (!sameJson(pack, o.get("pack"))) return "the signed copy of the pack is not the list's";
        if (!sameJson(release, o.get("release"))) return "the signed copy of the release is not the list's";
        return null;
    }

    /** The longest number text compared by value; longer ones must be written the same. No real list
     *  has a number this long, and it keeps a hostile one from making the comparison costly. */
    private static final int MAX_NUMBER_CHARS = 64;

    /**
     * True when two values are the same JSON, compared strictly: objects by the same keys whatever their
     * order, arrays in order, strings and booleans exactly, null only with null, and numbers by their
     * exact decimal value (3 and 3.0 are the same, 3.9999999999999999 and 4 are not). Gson's own equals
     * compares two parsed numbers as doubles, which would let a list change a signed number to another
     * that rounds to the same double. tools/SignPatchList.java compares the same way.
     */
    static boolean sameJson(JsonElement a, JsonElement b) {
        if (a == null || b == null) return a == b;
        if (a.isJsonNull() || b.isJsonNull()) return a.isJsonNull() && b.isJsonNull();
        if (a.isJsonObject() && b.isJsonObject()) {
            JsonObject x = a.getAsJsonObject(), y = b.getAsJsonObject();
            if (x.size() != y.size()) return false;
            for (Map.Entry<String, JsonElement> e : x.entrySet()) {
                if (!y.has(e.getKey()) || !sameJson(e.getValue(), y.get(e.getKey()))) return false;
            }
            return true;
        }
        if (a.isJsonArray() && b.isJsonArray()) {
            JsonArray x = a.getAsJsonArray(), y = b.getAsJsonArray();
            if (x.size() != y.size()) return false;
            for (int i = 0; i < x.size(); i++) if (!sameJson(x.get(i), y.get(i))) return false;
            return true;
        }
        if (!a.isJsonPrimitive() || !b.isJsonPrimitive()) return false;
        JsonPrimitive x = a.getAsJsonPrimitive(), y = b.getAsJsonPrimitive();
        if (x.isNumber() && y.isNumber()) {
            String s = x.getAsString(), t = y.getAsString();
            if (s.equals(t)) return true;
            if (s.length() > MAX_NUMBER_CHARS || t.length() > MAX_NUMBER_CHARS) return false;
            try {
                return new java.math.BigDecimal(s).compareTo(new java.math.BigDecimal(t)) == 0;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        if (x.isString() && y.isString()) return x.getAsString().equals(y.getAsString());
        if (x.isBoolean() && y.isBoolean()) return x.getAsBoolean() == y.getAsBoolean();
        return false;
    }

    /** The object less one key. The values are shared, not copied, as they are only compared. */
    private static JsonObject without(JsonObject o, String key) {
        JsonObject out = new JsonObject();
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            if (!e.getKey().equals(key)) out.add(e.getKey(), e.getValue());
        }
        return out;
    }

    /**
     * The text a signature for this release covers, after {@link PatchSigning#CONTEXT}:
     * {"v":1,"pack":{the pack without "versions"},"release":{the release without "signature"}}, as
     * compact JSON. tools/SignPatchList.java writes the same shape; any JSON text with those values
     * passes, as the parser compares values, not text. Public so a test can sign a release it made.
     */
    public static String payloadFor(JsonObject pack, JsonObject release) {
        JsonObject o = new JsonObject();
        o.addProperty("v", PAYLOAD_FORMAT);
        o.add("pack", without(pack, "versions"));
        o.add("release", without(release, "signature"));
        return new GsonBuilder().disableHtmlEscaping().create().toJson(o);
    }

    /**
     * @param inline  new files may carry their own text: a signed release, or a testing release read
     *                with testing on
     * @param signed  the release's signature checked out, so a file from the shared table must carry
     *                its sha256 inside the release, as the table itself isn't signed
     */
    private static Manifest readVersion(String vid, JsonObject v, Map<String, String> files,
                                        Predicate<String> bundled, boolean inline, boolean signed,
                                        List<String> skipped, String packId, String origin) {
        String where = packId + "/" + vid + ": ";
        // A release is all or nothing: one bad entry leaves the whole release out, since a release
        // missing a hunk or a file would leave the pack half patched.
        String name = string(v, "name");
        if (name == null || name.isBlank()) name = vid;

        List<Required> requires = new ArrayList<>();
        JsonArray rq = array(v, "requires");
        if (rq != null) {
            if (rq.size() > MAX_LIST_ITEMS) { skipped.add(where + "too many required lines"); return null; }
            for (JsonElement e : rq) {
                JsonObject o = e.getAsJsonObject();
                String file = string(o, "file"), text = string(o, "text");
                if (!safePath(file) || text == null || text.isEmpty()) { skipped.add(where + "bad required line"); return null; }
                requires.add(new Required(file, text));
            }
        }

        List<Hunk> hunks = new ArrayList<>();
        JsonArray hs = array(v, "hunks");
        if (hs == null || hs.isEmpty() || hs.size() > MAX_HUNKS) { skipped.add(where + "no hunks, or too many"); return null; }
        for (JsonElement e : hs) {
            JsonObject o = e.getAsJsonObject();
            String file = string(o, "file");
            List<String> find = stringList(o, "find"), replace = stringList(o, "replace");
            if (!safePath(file) || !typed(file, HUNK_TYPES) || find == null || replace == null
                    || String.join("\n", find).isEmpty()) {
                skipped.add(where + "bad hunk for " + file);
                return null;
            }
            hunks.add(new Hunk(file, find, replace));
        }

        List<NewFile> newFiles = new ArrayList<>();
        JsonArray nf = array(v, "newFiles");
        if (nf != null) {
            if (nf.size() > MAX_LIST_ITEMS) { skipped.add(where + "too many new files"); return null; }
            for (JsonElement e : nf) {
                NewFile f = newFile(e, files, bundled, inline, signed);
                if (f == null) {
                    String why;
                    if (!inline && carriesText(e)) {
                        why = " carries its own text, which only a signed release, or a testing release read with the "
                                + "testing property, may use";
                    } else if (signed && takesSharedText(e) && !e.getAsJsonObject().has("sha256")) {
                        why = " takes its text from the shared files with no sha256 in the release, which a signed release must give";
                    } else {
                        why = " can't be used";
                    }
                    skipped.add(where + "new file " + label(e) + why);
                    return null;
                }
                newFiles.add(f);
            }
        }
        // Luminary GLSL the list carries as text must read the buffers where this build puts them and
        // carry its patch version, or the pack it goes into would read as patched by another build.
        for (NewFile f : newFiles) {
            if (f.text() == null) continue;
            String bad = ShaderPackPatcher.listGlslProblem(f.text());
            if (bad != null) {
                skipped.add(where + "new file " + label(new JsonPrimitive(f.path())) + " " + bad);
                return null;
            }
        }
        // A release from a list written before the shader library existed adds only luminary_lights.glsl,
        // whose jar copy now includes the library, so the library is added with it.
        return new Manifest(vid, name, List.copyOf(requires), PatchCatalog.withCore(newFiles, hunks), List.copyOf(hunks),
                origin, generation(v));
    }

    /** Up to six digits: more than any patch version will reach, and nothing a hostile list can make costly. */
    private static final Pattern GENERATION = Pattern.compile("\\d{1,6}");

    /**
     * A release's patch version, the ShaderPackPatcher.PATCH_GEN it was made at, as
     * tools/build_patch_list.py writes it: "patchVersion", or "generation" in lists written before
     * that name, which saved copies and older lists still carry. When "patchVersion" is there it is
     * the one read. Missing, or anything but a whole number from 0 to 999999, reads as 0, which counts
     * as older than every release the jar carries. Lists written before either field existed have
     * none, so their releases never replace the jar's (see PatchCatalog.merge).
     */
    static int generation(JsonObject v) {
        JsonElement g = v.has("patchVersion") ? v.get("patchVersion") : v.get("generation");
        if (g == null || !g.isJsonPrimitive() || !g.getAsJsonPrimitive().isNumber()) return 0;
        String text = g.getAsString();
        return GENERATION.matcher(text).matches() ? Integer.parseInt(text) : 0;
    }

    /**
     * Every release in a list with its patch version as {@link #generation} reads it, "packId/releaseId"
     * to the number, in list order, with nothing checked or left out, as {@link #statuses} does. Never
     * throws: text that isn't a list gives an empty map.
     */
    public static Map<String, Integer> generations(String json) {
        Map<String, Integer> out = new LinkedHashMap<>();
        try {
            JsonElement e = JsonParser.parseString(json);
            JsonArray list = e.isJsonObject() ? array(e.getAsJsonObject(), "packs") : null;
            if (list == null) return out;
            for (JsonElement pe : list) {
                if (!pe.isJsonObject()) continue;
                String id = string(pe.getAsJsonObject(), "id");
                JsonArray vs = array(pe.getAsJsonObject(), "versions");
                if (id == null || vs == null) continue;
                for (JsonElement ve : vs) {
                    if (!ve.isJsonObject()) continue;
                    String vid = string(ve.getAsJsonObject(), "id");
                    if (vid != null) out.put(id + "/" + vid, generation(ve.getAsJsonObject()));
                }
            }
        } catch (RuntimeException ignored) {
            // Not JSON: the map so far, which is empty.
        }
        return out;
    }

    /**
     * Every release in a list with its status as written, "packId/releaseId" to the status in lower
     * case ("" when it has none), in list order. Nothing is checked or left out, so a test can see a
     * release a list carries even when no player would be offered it. Never throws: text that isn't a
     * list gives an empty map.
     */
    public static Map<String, String> statuses(String json) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            JsonElement e = JsonParser.parseString(json);
            JsonArray list = e.isJsonObject() ? array(e.getAsJsonObject(), "packs") : null;
            if (list == null) return out;
            for (JsonElement pe : list) {
                if (!pe.isJsonObject()) continue;
                String id = string(pe.getAsJsonObject(), "id");
                JsonArray vs = array(pe.getAsJsonObject(), "versions");
                if (id == null || vs == null) continue;
                for (JsonElement ve : vs) {
                    if (!ve.isJsonObject()) continue;
                    String vid = string(ve.getAsJsonObject(), "id");
                    if (vid != null) out.put(id + "/" + vid, orEmpty(string(ve.getAsJsonObject(), "status")).toLowerCase(Locale.ROOT));
                }
            }
        } catch (RuntimeException ignored) {
            // Not JSON: the map so far, which is empty.
        }
        return out;
    }

    /** A string names a file the jar carries. An object gives the path and either "bundled" (a jar
     *  file under another name), "file" (a key in the shared table) or "lines". The last two are the
     *  list's own text, taken only when {@code inline} is set. The shared table is outside what a
     *  signature covers, so for a {@code signed} release "file" needs the text's sha256 beside it. */
    private static NewFile newFile(JsonElement e, Map<String, String> files, Predicate<String> bundled, boolean inline,
                                   boolean signed) {
        if (e.isJsonPrimitive()) {
            String rel = e.getAsString();
            return safePath(rel) && typed(rel, NEW_FILE_TYPES) && bundled.test(rel) ? new NewFile(rel, rel, null) : null;
        }
        if (!e.isJsonObject()) return null;
        JsonObject o = e.getAsJsonObject();
        String path = string(o, "path");
        if (!safePath(path) || !typed(path, NEW_FILE_TYPES)) return null;
        String jar = string(o, "bundled");
        if (jar != null) return bundled.test(jar) ? new NewFile(path, jar, null) : null;
        if (!inline) return null;
        String key = string(o, "file");
        String sha = string(o, "sha256");
        if (key != null && signed && sha == null) return null;
        String text = key != null ? files.get(key) : lines(o);
        if (text == null) return null;
        if (sha != null && !sha.equalsIgnoreCase(sha256(text))) return null;
        return new NewFile(path, null, text);
    }

    /** True for a new file whose text would come from the list rather than the jar. */
    private static boolean carriesText(JsonElement e) {
        return e.isJsonObject() && !e.getAsJsonObject().has("bundled")
                && (e.getAsJsonObject().has("file") || e.getAsJsonObject().has("lines"));
    }

    /** True for a new file whose text would come from the list's shared table. */
    private static boolean takesSharedText(JsonElement e) {
        return e.isJsonObject() && !e.getAsJsonObject().has("bundled") && e.getAsJsonObject().has("file");
    }

    /** A new file's path for a skip reason, as JSON so nothing in it can break the log line, and cut
     *  short so a broken entry can't flood the log. */
    private static String label(JsonElement e) {
        JsonElement path = e.isJsonObject() ? e.getAsJsonObject().get("path") : e;
        String s = path == null ? "with no path" : path.toString();
        return s.length() > 120 ? s.substring(0, 120) + "..." : s;
    }

    /** "lines" joined with newlines, or null when missing or over the size limits. */
    private static String lines(JsonObject o) {
        List<String> ls = stringList(o, "lines");
        if (ls == null || ls.size() > MAX_LINES) return null;
        String text = String.join("\n", ls);
        return text.length() > MAX_FILE_CHARS ? null : text;
    }

    /** Lower-case hex SHA-256 of the text's UTF-8 bytes. Null, which matches no hash, when the text
     *  holds a lone surrogate (String.getBytes would write '?' in its place, so the text would pass for
     *  another; see PatchSigning.utf8) or the digest isn't available. */
    static String sha256(String text) {
        byte[] bytes = PatchSigning.utf8(text);
        if (bytes == null) return null;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            return null;
        }
    }

    /** Compares dotted numbers ("0.19.0" with "0.20"); anything after a '-' or '+' is ignored. A
     *  part that isn't a number counts as 0. */
    static int compareVersions(String a, String b) {
        String[] x = a.split("[-+]", 2)[0].split("\\."), y = b.split("[-+]", 2)[0].split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int c = Integer.compare(part(x, i), part(y, i));
            if (c != 0) return c;
        }
        return 0;
    }

    private static int part(String[] parts, int i) {
        if (i >= parts.length) return 0;
        try {
            return Integer.parseInt(parts[i].trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String string(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null;
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    private static JsonArray array(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : null;
    }

    private static List<String> stringList(JsonObject o, String key) {
        JsonArray a = array(o, key);
        if (a == null || a.size() > MAX_LINES) return null;
        List<String> out = new ArrayList<>(a.size());
        for (JsonElement e : a) {
            if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) return null;
            out.add(e.getAsString());
        }
        return List.copyOf(out);
    }
}
