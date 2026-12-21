package net.luminary.patcher;

import com.google.gson.Gson;
import net.luminary.LuminaryMod;
import net.luminary.patcher.ShaderPackPatcher.Hunk;
import net.luminary.patcher.ShaderPackPatcher.Manifest;
import net.luminary.patcher.ShaderPackPatcher.NewFile;
import net.luminary.patcher.ShaderPackPatcher.Required;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The shader packs Luminary can patch: the ones built into the jar, plus whatever the online patch
 * list adds. The jar carries Photon (its own manifests); every other pack comes from the online list.
 * {@link #BUILT_IN_LIST} can carry more built-in packs, and is empty now. The built-in ones always
 * stay, so they keep patching when the site can't be reached. A patch list release with the same id
 * as a built-in one replaces it only when the list's release was made at a higher patch version than
 * this jar's ({@link ShaderPackPatcher#PATCH_GEN}), so a fix can go out without a new Luminary build
 * while an older saved or online list never brings back an older patch (see {@link #merge}).
 */
public final class PatchCatalog {

    /** Text that identifies a pack: any one marker found means it is this pack. */
    public record Marker(String file, String text) {}

    /** A shader pack and the releases Luminary can patch, newest first. Any {@code detect} marker found
     *  and no {@code exclude} marker found means a pack is this one; exclude tells a fork from the pack
     *  it was forked from. {@code patchedFiles} are files only a pack Luminary already patched has.
     *  {@code page} is the pack's download page, or "". */
    public record Pack(String id, String name, String page, List<Marker> detect, List<Marker> exclude,
                       List<String> patchedFiles, List<Manifest> versions) {
        /** The release names a player can patch, for "supported: ..." lines. */
        public String versionNames() {
            List<String> names = new ArrayList<>();
            for (Manifest m : versions) names.add(m.name());
            return names.isEmpty() ? "none yet" : String.join(", ", names);
        }
    }

    /** Which Luminary GLSL a patch was written against: the light buffer layout and the functions
     *  the built-in GLSL files offer. Raise it when either changes in a way an older patch can't
     *  use, and the patch list then needs entries made for the new value. 3: Photon's floodfill hunk
     *  reads luminary_lpv_keep, which an older jar's luminary.glsl doesn't have. */
    public static final int BRIDGE = 3;

    /**
     * The API level of Luminary's shader library, {@code #define LUMINARY_LIBRARY} in
     * {@link #CORE_FILE}: which functions the hunks may call. A patch list release gives the lowest
     * level it calls as "library" (1 when it gives none) and is left out by a jar with a lower level,
     * so a release written for a newer library never reaches a jar whose GLSL lacks the functions.
     * Raise it, with the define, whenever the library gains a function or changes one a hunk calls.
     * tools/build_patch_list.py reads it from here.
     */
    public static final int LIBRARY = 1;

    /** Luminary's shader library, at the same path in every patched pack. The jar carries it under
     *  photon_patch/files (a copy of shaderpacks/luminary_core.glsl), so a patch list release that uses
     *  it names it in newFiles as a file the jar carries ({@link #hasBundledFile}). A release or a jar
     *  manifest that includes it without naming it gets it added ({@link #withCore}). */
    public static final String CORE_FILE = "shaders/luminary/luminary_core.glsl";

    /** Added by every Photon manifest, so a pack holding it has been patched already. */
    static final String PHOTON_PATCHED_FILE = "shaders/include/lighting/lpv/luminary.glsl";

    /**
     * The Photon releases built into the jar, newest first. To add the next one:
     *  1. Unpack the clean zip to run/shaderpacks/Photon-vX, copy over it the files the newest
     *     manifest's newFiles lists from photon_patch/files/ (that folder also holds the GLSL other
     *     packs share, which Photon doesn't use), then make the edits the newest manifest lists. If
     *     is_translucent in floodfill.glsl has new ids, define LUMINARY_TINT_ID_FIRST and _END in
     *     floodfill.csh, as photon_v1.4.json does.
     *  2. Run it in the Overworld, the Nether and the End with shaders on: Iris compiles each
     *     dimension separately. Leave every #version as the pack has it. Each program that includes
     *     luminary.glsl or luminary_post.glsl needs the LUMINARY_BUFFERS lines the newest manifest adds
     *     at its top, or it compiles and shows no light.
     *  3. python tools/generate_photon_patch.py photon_vX.zip run/shaderpacks/Photon-vX photon_vX "Photon vX"
     *  4. Add "photon_vX" to this list. Then check each supported zip still shows its own name in
     *     the patcher window.
     * A release that changes no patch point and no required line is picked up by the older manifest
     * with no work. Anything else shows as not supported until it has its own manifest. A release
     * can also go out through the online patch list instead (docs/SHADERPACK-MANIFEST.md).
     */
    private static final List<String> PHOTON_MANIFESTS = List.of("photon_v1.4", "photon_v1.2");

    /** Text only Photon has, in files every release so far has carried. */
    private static final List<Marker> PHOTON_MARKERS = List.of(
            new Marker("shaders/lang/en_US.lang", "Photon Shaders"),
            new Marker("shaders/program/final.fsh", "Photon Shader by SixthSurge"));

    /** Photon's pack id, here and in the patch list. */
    static final String PHOTON_ID = "photon";

    /**
     * The jar's other built-in packs, under photon_patch/ in the online list's own format. Packs other
     * than Photon come from the online list, and the releases marked builtIn in shaderpacks/packs.json
     * are in the jar as well, so those can be patched without the list. None is now: the file holds
     * "packs": [], and is kept so a pack can be built in again without new code. Don't edit this file
     * by hand: tools/build_patch_list.py writes it, with every release marked builtIn that has no
     * manifest of its own here (Photon's are photon_v*.json). Those must be live and may only add files
     * the jar carries.
     */
    static final String BUILT_IN_LIST = "built_in_packs.json";

    private static List<Pack> builtIn;

    private PatchCatalog() {}

    /** The packs to patch with right now: built-in merged with the online list in use. */
    public static List<Pack> current() {
        return merge(builtIn(), RemotePatchList.packs());
    }

    /** The jar's own packs, which stay whatever the online list says: Photon first, then the packs
     *  in {@link #BUILT_IN_LIST} in its order. */
    public static synchronized List<Pack> builtIn() {
        if (builtIn == null) {
            // Read once: the jar's manifests can't change while the game runs. One that can't be read
            // is logged and left out, and the rest still load.
            List<Manifest> photon = new ArrayList<>();
            for (String id : PHOTON_MANIFESTS) {
                try {
                    photon.add(loadBuiltIn(id));
                } catch (IOException | RuntimeException e) {
                    LuminaryMod.LOGGER.error("Luminary patcher: built-in manifest {} can't be read", id, e);
                }
            }
            Set<String> patched = new LinkedHashSet<>();
            patched.add(PHOTON_PATCHED_FILE);
            for (Manifest m : photon) for (NewFile f : m.newFiles()) patched.add(f.path());
            List<Pack> packs = new ArrayList<>();
            packs.add(new Pack(PHOTON_ID, "Photon Shaders", "https://modrinth.com/shader/photon-shader",
                    PHOTON_MARKERS, List.of(), List.copyOf(patched), List.copyOf(photon)));
            // Photon stays hard-coded above, so it patches even if the list below can't be read. A
            // listed pack with Photon's id, or one listed twice, would hide the other, so it is left out.
            Set<String> ids = new LinkedHashSet<>(List.of(PHOTON_ID));
            for (Pack p : loadBuiltInList()) {
                if (ids.add(p.id())) {
                    packs.add(p);
                } else {
                    LuminaryMod.LOGGER.error("Luminary patcher: {} lists pack {} again, left out", BUILT_IN_LIST, p.id());
                }
            }
            builtIn = List.copyOf(packs);
        }
        return builtIn;
    }

    /**
     * The built-in releases and their statuses, "packId/releaseId" to status, Photon's first. Photon's
     * own manifests are always "live". For the other packs it is the status {@link #BUILT_IN_LIST}
     * writes for every release in it, used or not, so a test can tell a release the jar must not
     * carry is missing even as "testing". Only "live" ones are used ({@link #builtIn}).
     */
    public static Map<String, String> builtInStatuses() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Manifest m : builtIn().get(0).versions()) out.put(PHOTON_ID + "/" + m.id(), "live");
        String list = readBuiltInList();
        if (list != null) out.putAll(PatchListParser.statuses(list));
        return out;
    }

    /** The jar's list of other built-in packs read as the jar does: live releases only (testing ones
     *  never, whatever the testing property says), no minLuminary check as the list is this build's
     *  own, no signing keys, new files only from the jar, and every release's origin "built-in". Never
     *  throws. */
    static PatchListParser.Parsed parseBuiltInList(String json) {
        return PatchListParser.parse(json, false, null, PatchCatalog::hasBundledFile, "built-in", PatchSigning.Keys.NONE);
    }

    /** The packs in {@link #BUILT_IN_LIST}. Anything in it that can't be used is logged as an error,
     *  as it means the jar was built wrong, and the rest still loads. Every release counts as this
     *  jar's {@link ShaderPackPatcher#PATCH_GEN}, as Photon's do: one the list gives another number
     *  is logged too, as the list wasn't built again for this patch version, and used all the same. */
    private static List<Pack> loadBuiltInList() {
        String text = readBuiltInList();
        if (text == null) return List.of();
        PatchListParser.Parsed parsed = parseBuiltInList(text);
        for (String s : parsed.skipped()) {
            LuminaryMod.LOGGER.error("Luminary patcher: built-in pack list entry left out: {}", s);
        }
        List<Pack> out = new ArrayList<>();
        for (Pack p : parsed.packs()) {
            List<Manifest> versions = new ArrayList<>();
            for (Manifest m : p.versions()) {
                if (m.generation() != ShaderPackPatcher.PATCH_GEN) {
                    LuminaryMod.LOGGER.error("Luminary patcher: {} gives {}/{} patch version {}, this build's is {}: "
                            + "tools/build_patch_list.py wasn't run for it", BUILT_IN_LIST, p.id(), m.id(),
                            m.generation(), ShaderPackPatcher.PATCH_GEN);
                }
                versions.add(m.withGeneration(ShaderPackPatcher.PATCH_GEN));
            }
            out.add(new Pack(p.id(), p.name(), p.page(), p.detect(), p.exclude(), p.patchedFiles(), List.copyOf(versions)));
        }
        return List.copyOf(out);
    }

    /** Each release in {@link #BUILT_IN_LIST} with the patch version the file gives it, as written
     *  ("packId/releaseId" to the number, 0 when it has none), so a test can tell the file was built for
     *  this {@link ShaderPackPatcher#PATCH_GEN}. {@link #builtIn} counts them all as PATCH_GEN whatever
     *  the file says. Empty when the jar lacks the file or the file lists no pack. */
    public static Map<String, Integer> builtInListGenerations() {
        String list = readBuiltInList();
        return list == null ? Map.of() : PatchListParser.generations(list);
    }

    /** The text of {@link #BUILT_IN_LIST}, or null (logged) when the jar doesn't have it. */
    private static String readBuiltInList() {
        try (InputStream in = PatchCatalog.class.getResourceAsStream(ShaderPackPatcher.RES_ROOT + "/" + BUILT_IN_LIST)) {
            if (in == null) throw new IOException("missing from jar");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            LuminaryMod.LOGGER.error("Luminary patcher: built-in pack list {} can't be read", BUILT_IN_LIST, e);
            return null;
        }
    }

    /** The shape of Photon's built-in manifest files, which differs from the online list's format. */
    private record BuiltInJson(String name, List<Required> requires, List<String> newFiles, List<Hunk> hunks) {}

    private static Manifest loadBuiltIn(String id) throws IOException {
        try (InputStream in = PatchCatalog.class.getResourceAsStream(ShaderPackPatcher.RES_ROOT + "/" + id + ".json")) {
            if (in == null) throw new IOException("patch manifest missing from jar: " + id);
            BuiltInJson j = new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), BuiltInJson.class);
            List<NewFile> files = new ArrayList<>();
            // Built-in manifests name each new file by its path in the pack, which is also its name
            // under photon_patch/files in the jar.
            for (String rel : j.newFiles()) files.add(new NewFile(rel, rel, null));
            return new Manifest(id, j.name(), List.copyOf(j.requires()), withCore(files, j.hunks()), List.copyOf(j.hunks()),
                    "built-in", ShaderPackPatcher.PATCH_GEN);
        }
    }

    /** An #include of Luminary's shader library, by any path that ends in its file name. */
    private static final java.util.regex.Pattern CORE_INCLUDE =
            java.util.regex.Pattern.compile("#[ \\t]*include[ \\t]+\"[^\"\\n]*luminary_core\\.glsl\"");

    /** Whether the jar's copy of each file includes the library, by its name under photon_patch/files.
     *  The jar can't change while the game runs, so each is read once. */
    private static final Map<String, Boolean> BUNDLED_INCLUDES_CORE = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * {@code newFiles} with {@link #CORE_FILE} added first, as the jar's file, when the patch includes
     * the library (a hunk's replace text, a new file's text, or the jar's copy of a bundled new file has
     * {@code #include "/luminary/luminary_core.glsl"}) and no new file is written at that path. Without
     * it the patched pack would include a file it lacks, and Iris would refuse the whole pack. Patch
     * lists written before the library existed name only shaders/lib/luminary_lights.glsl, whose jar
     * copy now includes the library, and the jar's own Photon manifests may lack it too; both are read
     * through here (PatchListParser.readVersion and {@link #loadBuiltIn}), so patching, the check of a
     * patched pack and the files that mark a pack as patched all see the library. Unchanged when the
     * jar doesn't carry the library. Never null.
     */
    static List<NewFile> withCore(List<NewFile> newFiles, List<Hunk> hunks) {
        for (NewFile f : newFiles) if (CORE_FILE.equals(f.path())) return List.copyOf(newFiles);
        boolean uses = false;
        for (Hunk h : hunks) {
            if (CORE_INCLUDE.matcher(String.join("\n", h.replace())).find()) {
                uses = true;
                break;
            }
        }
        for (int i = 0; i < newFiles.size() && !uses; i++) {
            NewFile f = newFiles.get(i);
            uses = f.text() != null ? CORE_INCLUDE.matcher(f.text()).find() : bundledIncludesCore(f.bundled());
        }
        if (!uses || !hasBundledFile(CORE_FILE)) return List.copyOf(newFiles);
        List<NewFile> out = new ArrayList<>(newFiles.size() + 1);
        out.add(new NewFile(CORE_FILE, CORE_FILE, null));
        out.addAll(newFiles);
        return List.copyOf(out);
    }

    /** True when the jar's copy of {@code rel}, under photon_patch/files, includes the library. False
     *  when the jar doesn't carry it. */
    private static boolean bundledIncludesCore(String rel) {
        if (rel == null || !PatchListParser.safePath(rel)) return false;
        return BUNDLED_INCLUDES_CORE.computeIfAbsent(rel, r -> {
            try (InputStream in = PatchCatalog.class.getResourceAsStream(ShaderPackPatcher.RES_ROOT + "/files/" + r)) {
                return in != null && CORE_INCLUDE.matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8)).find();
            } catch (IOException e) {
                return false;
            }
        });
    }

    /** True when the jar carries this file under photon_patch/files, so an entry in the online list or
     *  in {@link #BUILT_IN_LIST} may use it.
     *  Besides Photon's files, that folder holds {@link #CORE_FILE}, Luminary's shader library (a copy
     *  of shaderpacks/luminary_core.glsl), and shaders/lib/luminary_lights.glsl, the GLSL every other
     *  pack's patch adds (a copy of shaderpacks/luminary_lights.glsl). */
    static boolean hasBundledFile(String rel) {
        return PatchListParser.safePath(rel)
                && PatchCatalog.class.getResource(ShaderPackPatcher.RES_ROOT + "/files/" + rel) != null;
    }

    /**
     * Patch list packs first, in the list's order, then built-in packs the list doesn't name. A pack
     * in both keeps both sets of markers and only the jar's exclude markers, so a wrong marker online
     * can't hide a pack the jar knows. Its releases are the list's, in the list's order, then the
     * built-in ones the list doesn't name. A list release with the id of a built-in one replaces it
     * only when its patch version is higher ({@link ShaderPackPatcher.Manifest#generation}); the same,
     * lower or none puts the jar's release in its place instead, so detect still tries releases
     * newest first. This way a saved list from before a patch changed can't bring the old patch back.
     * A list release the jar has no release of is offered whatever its patch version. The same rule holds
     * for the saved copy, the list fetched this session and a test list, as all three meet here.
     * Public so a test can call it.
     */
    public static List<Pack> merge(List<Pack> builtIn, List<Pack> online) {
        Map<String, Pack> byId = new LinkedHashMap<>();
        for (Pack p : online) byId.put(p.id(), p);
        for (Pack b : builtIn) {
            Pack o = byId.get(b.id());
            if (o == null) {
                byId.put(b.id(), b);
                continue;
            }
            Map<String, Manifest> jar = new LinkedHashMap<>();
            for (Manifest m : b.versions()) jar.put(m.id(), m);
            List<Manifest> versions = new ArrayList<>();
            Set<String> used = new LinkedHashSet<>();
            for (Manifest m : o.versions()) {
                Manifest mine = jar.get(m.id());
                Manifest pick = mine != null && m.generation() <= mine.generation() ? mine : m;
                if (used.add(pick.id())) versions.add(pick);
            }
            for (Manifest m : b.versions()) if (used.add(m.id())) versions.add(m);
            Set<Marker> markers = new LinkedHashSet<>(o.detect());
            markers.addAll(b.detect());
            Set<String> patched = new LinkedHashSet<>(o.patchedFiles());
            patched.addAll(b.patchedFiles());
            byId.put(b.id(), new Pack(b.id(), o.name().isEmpty() ? b.name() : o.name(),
                    o.page().isEmpty() ? b.page() : o.page(), List.copyOf(markers), b.exclude(),
                    List.copyOf(patched), List.copyOf(versions)));
        }
        return List.copyOf(byId.values());
    }

    /**
     * The patch list releases {@link #merge} sets aside for the jar's own, one line each in list
     * order, such as "photon/photon_v1.4 is patch version 32, not newer than this build's 33", or "...
     * has no patch version, ..." for one without. Empty when the list replaces nothing it shouldn't.
     * For the log, and for a test.
     */
    public static List<String> setAside(List<Pack> builtIn, List<Pack> list) {
        Map<String, Manifest> jar = new LinkedHashMap<>();
        for (Pack b : builtIn) for (Manifest m : b.versions()) jar.put(b.id() + "/" + m.id(), m);
        List<String> out = new ArrayList<>();
        for (Pack p : list) {
            for (Manifest m : p.versions()) {
                Manifest mine = jar.get(p.id() + "/" + m.id());
                if (mine == null || m.generation() > mine.generation()) continue;
                // 0 is what a release with no patch version reads as.
                out.add(p.id() + "/" + m.id() + (m.generation() == 0 ? " has no patch version" : " is patch version " + m.generation())
                        + ", not newer than this build's " + mine.generation());
            }
        }
        return List.copyOf(out);
    }
}
