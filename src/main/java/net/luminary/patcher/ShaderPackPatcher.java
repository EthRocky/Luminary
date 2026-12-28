package net.luminary.patcher;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Installs Luminary's integration into a clean shader pack. The jar carries only Luminary's own
 * GLSL plus manifests of find/replace hunks, and the online patch list (see {@link RemotePatchList})
 * can add more. No shader pack code is redistributed: the player supplies their own download
 * (folder or zip) and gets a new pack next to it, called {@code <name> + Luminary}.
 *
 * <p>A pack is recognised by what is inside it, whatever its file is called. Packs have no version
 * string of their own, so a release's version is the manifest that fits: every hunk matches its
 * source file exactly once and every required line is there. A pack nothing fits is listed and
 * explained, and no half-patched pack is left behind.
 *
 * <p>It also owns the numbers the patched GLSL is built around: the binding points
 * ({@link #LIGHTS_BINDING}, {@link #POST_BINDING}) and the patch version ({@link #PATCH_GEN}).
 * {@link #inspect} reads them back out of a pack, so {@code ShaderBuffers} knows where a pack
 * patched by any Luminary build reads its buffers. {@link #checkPatch} goes further and checks the
 * whole patch, every hunk and every added file, so {@link #findOldPatches} and {@link #detect} can
 * tell a pack that needs patching again. It touches no game state, only files. {@link #patch} runs on a worker
 * thread that {@code net.luminary.ui.LuminaryPanePatcher} starts, for the patcher window, the
 * Patch Shader Pack key and the patch commands alike. Everything else runs on the calling thread:
 * the render thread, both for the patcher and for {@code ShaderBuffers}, which inspects a pack
 * once, when Iris loads it.
 */
public final class ShaderPackPatcher {

    /** One find and replace edit in {@code file}, a path inside the pack under shaders/. The
     *  {@code find} lines, joined with "\n", must occur exactly once in the file, and are swapped for
     *  the {@code replace} lines. */
    public record Hunk(String file, List<String> find, List<String> replace) {}
    /** Text a release must contain for a manifest to fit, outside the hunks. Luminary's GLSL leans on it. */
    public record Required(String file, String text) {}
    /** A file the patch adds. Its text is the jar's copy of {@code bundled}, or {@code text} when the
     *  patch list carried it, which only a signed release, or a testing release read with the testing
     *  property, may do (see PatchListParser). Exactly one of the two is set. */
    public record NewFile(String path, String bundled, String text) {}
    /**
     * One pack release's patch. {@code origin} says where it came from: "built-in", "online", "saved",
     * "local test" or "test" (see {@link #patchSource}).
     * {@code generation} is the patch version it was made at: {@link #PATCH_GEN} for every release
     * the jar carries, and for a patch list release its "patchVersion" (or "generation" in older lists),
     * 0 when it has none. A list release only replaces the jar's release of the same id when its patch
     * version is higher (see
     * {@link PatchCatalog#merge}), so an older saved or online list can't bring back an older patch.
     */
    public record Manifest(String id, String name, List<Required> requires, List<NewFile> newFiles,
                           List<Hunk> hunks, String origin, int generation) {
        /** A release with no patch version, which counts as 0: older than any release the jar carries. */
        public Manifest(String id, String name, List<Required> requires, List<NewFile> newFiles,
                        List<Hunk> hunks, String origin) {
            this(id, name, requires, newFiles, hunks, origin, 0);
        }

        /** The same release at another patch version. */
        public Manifest withGeneration(int g) {
            return g == generation ? this : new Manifest(id, name, requires, newFiles, hunks, origin, g);
        }
    }
    /** What {@link #patch} did. {@code packName} is the output folder's name, written or not. On
     *  failure {@code messages} has a line for each hunk or file that went wrong; on success it has
     *  one summary line, which names the patch used: built-in or online, and its patch version. */
    public record Result(boolean ok, String packName, List<String> messages) {}

    /** What a pack turned out to be. {@code pack} is set once the pack is recognised. {@code manifest}
     *  is set when {@code supported()}, and for OLD_PATCH it is the release the pack's patch was made
     *  for when that can be told (see {@link #cleanSourceAmong}). {@code detail} says why, in a few
     *  words for a log line: see {@link Kind}. */
    public record Detection(Path path, Kind kind, PatchCatalog.Pack pack, Manifest manifest, String detail) {
        /** True when a manifest fits this pack, so it can be patched. */
        public boolean supported() { return kind == Kind.SUPPORTED; }

        /** Why this pack can't be patched, in a few words for a log line. NOT_RECOGNISED, NOT_A_PACK and
         *  ALREADY_PATCHED already name the pack in their detail, and UNREADABLE's is what went wrong.
         *  UNSUPPORTED's detail is only the closest release, as the patcher window shows it, so here
         *  the pack's file and name come first. */
        public String reason() {
            if (kind != Kind.UNSUPPORTED) return detail;
            String which = "'" + displayName(path) + "' is " + (pack != null ? pack.name() : "a known pack");
            return detail.isEmpty() ? which + ", and Luminary has no patch for any release of it yet"
                    : which + ", but no release Luminary has a patch for fits it (closest: " + detail + ")";
        }
    }
    /** NOT_RECOGNISED: a shader pack Luminary's patch list doesn't include; the detail names it and
     *  says how many packs the list has. NOT_A_PACK: no shaders folder at all. ALREADY_PATCHED: the pack
     *  holds this build's whole patch (see {@link #checkPatch}), so there is nothing to do; the detail
     *  names a file only a Luminary patch adds. OLD_PATCH: the pack holds Luminary's files but not all
     *  of this build's patch, because another build patched it or only part of a patch is there; the
     *  detail names the file and what differs, and the pack is patched again from its own download
     *  (see {@link #cleanSourceFor}). UNSUPPORTED: a known pack, but no release's manifest fits it; the
     *  detail names the closest one, empty when the pack has none this Luminary can use, and
     *  {@link Detection#reason} says it with the pack's name. UNREADABLE: the folder or zip couldn't be
     *  read; the detail says why. SUPPORTED: a manifest fits and the pack can be patched; the detail is
     *  the release's name. */
    // OLD_PATCH is kept apart from ALREADY_PATCHED: a pack holding an old or partial patch counted as
    // patched would leave the player at a dead end.
    public enum Kind { NOT_A_PACK, NOT_RECOGNISED, ALREADY_PATCHED, OLD_PATCH, UNSUPPORTED, UNREADABLE, SUPPORTED }

    /** How a manifest fits a pack. {@code miss} is the first file that didn't fit, null if none. */
    private record Fit(int points, String miss) {}

    static final String RES_ROOT = "/assets/luminary/photon_patch";
    private static final String SUFFIX = " + Luminary";

    private ShaderPackPatcher() {}

    /** The game's shaderpacks folder: packs are read from here and patched packs are written here. */
    public static Path shaderpacksDir() {
        return net.luminary.util.Env.gameDir().resolve("shaderpacks");
    }

    /** Every pack (folder or .zip) that doesn't already hold this build's whole patch, recognised or
     *  not, so a pack with no patch can still be picked and requested. A zip that can't be read is
     *  listed too, so a broken download gets a reason and not silence, and so is a pack that holds an
     *  old or partial patch (OLD_PATCH), so it can be picked and patched again. */
    public static List<Detection> findCandidates() {
        List<Detection> out = new ArrayList<>();
        List<PatchCatalog.Pack> catalog = PatchCatalog.current();
        for (Path p : downloads()) {
            Detection d = detect(p, catalog);
            if (d.kind() != Kind.NOT_A_PACK && d.kind() != Kind.ALREADY_PATCHED) out.add(d);
        }
        out.sort(Comparator.comparing(d -> d.path().getFileName().toString()));
        return out;
    }

    /** The folders and zips in the shaderpacks folder that aren't a Luminary patch, in name order. Only
     *  their names are read and no pack is opened, so this is quick. The name test also skips the
     *  ".partial" and ".old" folders a patch can leave, as theirs carry " + Luminary" too. */
    public static List<Path> downloads() {
        return downloads(shaderpacksDir());
    }

    /** {@link #downloads()} in {@code dir} instead of the shaderpacks folder, so a test can use a folder
     *  of its own. */
    public static List<Path> downloads(Path dir) {
        List<Path> packs = new ArrayList<>();
        if (!Files.isDirectory(dir)) return packs;
        try (var stream = Files.list(dir)) {
            stream.forEach(p -> {
                String n = p.getFileName().toString();
                boolean pack = Files.isDirectory(p) || n.toLowerCase(Locale.ROOT).endsWith(".zip");
                if (pack && !n.contains(SUFFIX)) packs.add(p);
            });
        } catch (IOException | java.io.UncheckedIOException ignored) {
        }
        packs.sort(Comparator.comparing(p -> p.getFileName().toString()));
        return packs;
    }

    /**
     * The downloads behind {@code chosen}, a pack name as Iris keeps it: the pack itself when it is a
     * download, else the downloads a "+ Luminary" pack of that name was made from (a folder and a zip
     * of one release make the same name). Names match with case ignored, as Windows folders do. Only
     * names are read, so the Patch Shader Pack key can use this on the render thread where
     * {@link #scan} would open every pack. Empty when there is no such download.
     */
    public static List<Path> sourcesFor(String chosen) {
        return sourcesFor(chosen, shaderpacksDir());
    }

    /** {@link #sourcesFor(String)} among the downloads in {@code dir}. */
    public static List<Path> sourcesFor(String chosen, Path dir) {
        return sourcesAmong(chosen, downloads(dir));
    }

    private static List<Path> sourcesAmong(String chosen, List<Path> all) {
        List<Path> out = new ArrayList<>();
        for (Path p : all) {
            if (p.getFileName().toString().equalsIgnoreCase(chosen)) out.add(p);
        }
        if (!out.isEmpty()) return out;
        for (Path p : all) {
            if (outputName(p).equalsIgnoreCase(chosen)) out.add(p);
        }
        return out;
    }

    /** Which pack the Patch Shader Pack key and the two patch-the-selected-pack commands patch:
     *  {@code pack}, the name Iris keeps for it, or null with {@code refusal}, the chat line saying why
     *  there is none. */
    public record Choice(String pack, String refusal) {
        public boolean ok() { return pack != null; }
    }

    /**
     * The decision behind the Patch Shader Pack key, {@code /luminary patcher patchselected} and
     * {@code /luminarypack patch}, from what Iris says: whether it is loaded, whether shaders are on
     * ({@code IrisConfig.areShadersEnabled}), the pack name its config keeps and the name of the pack
     * it has loaded ("(off)" or "(internal)" when none). Iris keeps the last pack's name while shaders
     * are off, so with shaders off this refuses rather than patch that name as if it were in use, and
     * says to turn them on and pick a pack first. Pure, so a test can call it without Iris.
     */
    public static Choice choosePack(boolean irisLoaded, boolean shadersOn, String configName, String currentName) {
        if (!irisLoaded) return new Choice(null, "Patching a shader pack needs Iris.");
        if (!shadersOn) {
            return new Choice(null, "Shaders are off. Turn them on and pick a shader pack in the shader pack options first.");
        }
        if (configName != null && !configName.isBlank()) return new Choice(configName, null);
        // Iris names no pack "(off)" or "(internal)".
        if (currentName != null && !currentName.isBlank() && !currentName.startsWith("(")) return new Choice(currentName, null);
        return new Choice(null, "No shader pack is selected. Pick one in the shader pack options first.");
    }

    /**
     * True when {@code download} is, by its name, the download {@code pack} was made or unpacked from:
     * the same name without ".zip", once " + Luminary" is taken off the pack's, case ignored, and not
     * the pack itself. "X + Luminary" and a folder "X" both pair with "X.zip" and with a folder "X",
     * as the patcher window's list of old patches pairs a patch with its download ({@link #outputName}).
     */
    public static boolean pairs(Path download, Path pack) {
        if (download.getFileName().toString().equalsIgnoreCase(pack.getFileName().toString())) return false;
        String base = displayName(pack);
        if (base.toLowerCase(Locale.ROOT).endsWith(SUFFIX.toLowerCase(Locale.ROOT))) {
            base = base.substring(0, base.length() - SUFFIX.length());
        }
        return displayName(download).equalsIgnoreCase(base);
    }

    /** {@link #cleanSourceFor(Path, List, List)} with the shaderpacks folder's downloads and the patch
     *  list in use. */
    public static Detection cleanSourceFor(Path stale) {
        return cleanSourceFor(stale, downloads(), PatchCatalog.current());
    }

    /**
     * The download to patch again in place of {@code stale}, a pack that holds Luminary's files but not
     * this build's whole patch (OLD_PATCH), looked for by name only (see {@link #pairs}). Only those
     * downloads are opened, so the Patch Shader Pack key can use it on the render thread. The first one
     * a manifest fits wins. Null when none of them can be patched: the pack then needs its own download.
     */
    public static Detection cleanSourceFor(Path stale, List<Path> downloads, List<PatchCatalog.Pack> catalog) {
        for (Path p : downloads) {
            if (!pairs(p, stale)) continue;
            Detection d = detect(p, catalog);
            if (d.supported()) return d;
        }
        return null;
    }

    /**
     * The download to patch again in place of {@code stale}, from {@code downloads}, packs already
     * detected (the patcher window's list). One whose name pairs with the stale pack's comes first, as
     * in {@link #cleanSourceFor(Path)}. Otherwise one that is the same pack and the same release as the
     * stale pack's patch was made for, so a folder renamed after it was patched still finds its
     * download. Null when none can be patched, or the stale pack's release can't be told and no name pairs.
     */
    public static Detection cleanSourceAmong(Detection stale, List<Detection> downloads) {
        for (Detection d : downloads) {
            if (d.supported() && pairs(d.path(), stale.path())) return d;
        }
        if (stale.pack() == null || stale.manifest() == null) return null;
        for (Detection d : downloads) {
            if (d.supported() && !d.path().equals(stale.path()) && d.pack().id().equals(stale.pack().id())
                    && d.manifest().id().equals(stale.manifest().id())) {
                return d;
            }
        }
        return null;
    }

    /** The word that may follow a pack's name in the patch commands, in any case, to patch over an
     *  earlier patch of it. */
    public static final String REPLACE = "replace";

    /** What {@code /luminarypack patch} says when the name it was given can't be a pack's file name. */
    public static final String PACK_NAME_HINT = packNameHint("/luminarypack patch");

    /** What a patch command says when the name it was given can't be a pack's file name. {@code command}
     *  is the command's own words, such as "/luminary patcher patch", for the example. */
    public static String packNameHint(String command) {
        return "Give the pack's file name as it is in the shaderpacks folder, for example " + command
                + " Photon v1.4.zip, and add replace after it to patch over an earlier patch.";
    }

    /** A pack named in {@code /luminarypack patch} or {@code /luminary patcher patch}, as
     *  {@link #parsePackArg} reads it: the pack's file name, whether "replace" came after it, and the line
     *  saying why the text can't be used, or null when it can. */
    public record PackArg(String name, boolean replace, String error) {
        public boolean ok() { return error == null; }
    }

    /** A last word "replace", in any case, after a space. */
    private static final Pattern TRAILING_REPLACE = Pattern.compile("(?is)(.*\\S)\\s+" + REPLACE);

    /**
     * Reads the text after {@code /luminarypack patch} or {@code /luminary patcher patch}: a pack's file
     * name, then "replace" in any case or nothing. The name needs no quotes, whatever it holds: spaces,
     * brackets, an apostrophe or an accented letter. In this order:
     * <ul>
     *   <li>Text that is a whole name {@code exists} knows is that pack, so a pack whose name ends in
     *       " replace" is still found.</li>
     *   <li>Text that is a name {@code exists} knows, a space and a last word "replace", is that pack with
     *       replace, so a name that starts with an apostrophe of its own ("'90s Retro.zip") is found too.</li>
     *   <li>Text that starts with a double quote is a quoted name, read as the game reads one, with \
     *       before a quote or a \ inside it. Only "replace" may follow it. When the quote never closes, it
     *       is dropped and the rest is read as below. Text that starts with an apostrophe is read the same
     *       way only when that reads cleanly with nothing or "replace" after it; otherwise the apostrophe
     *       is part of the name, as in "'90s Retro.zip", and the text is read as below.</li>
     *   <li>Otherwise a last word "replace" after a space is taken off, and the rest is the name.</li>
     * </ul>
     * The name must pass {@link #validPackFile}. {@code exists} is only asked about the text as typed,
     * with and without a last "replace": the client's command gives {@link #inFolder} for the shaderpacks
     * folder, and the server's, which can't see the player's folder, one that is always false, so there a
     * name ending in " replace" needs double quotes. {@code command} is the
     * command's own words, for the examples in the error lines. Uses no game class, so a test can call it
     * on a server.
     */
    public static PackArg parsePackArg(String raw, java.util.function.Predicate<String> exists, String command) {
        String text = raw == null ? "" : raw.strip();
        if (!text.isEmpty() && exists.test(text)) return checkedArg(text, false, command);
        Matcher named = TRAILING_REPLACE.matcher(text);
        if (named.matches() && exists.test(named.group(1).strip())) return checkedArg(named.group(1).strip(), true, command);
        if (text.startsWith("\"") || text.startsWith("'")) {
            // An apostrophe is also a character a file name may start with, so text starting with one is
            // only read as quoted when that reads cleanly; otherwise the apostrophe is part of the name.
            boolean apostrophe = text.startsWith("'");
            com.mojang.brigadier.StringReader r = new com.mojang.brigadier.StringReader(text);
            try {
                String name = r.readQuotedString();
                String rest = r.getRemaining().strip();
                if (rest.isEmpty()) return checkedArg(name, false, command);
                if (rest.equalsIgnoreCase(REPLACE)) return checkedArg(name, true, command);
                if (!apostrophe) {
                    return new PackArg(name, false, "Only replace can come after a pack's name in quotes, for example "
                            + command + " \"Photon v1.4.zip\" replace.");
                }
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
                if (!apostrophe) text = text.substring(1).strip();   // a double quote that never closes is left out
            }
        }
        Matcher m = TRAILING_REPLACE.matcher(text);
        if (m.matches()) return checkedArg(m.group(1).strip(), true, command);
        return checkedArg(text, false, command);
    }

    private static PackArg checkedArg(String name, boolean replace, String command) {
        return new PackArg(name, replace, validPackFile(name) ? null : packNameHint(command));
    }

    /**
     * True when {@code name}, case ignored, is a folder or file in {@code dir}, or the "+ Luminary" pack a
     * download there makes (see {@link #sourcesFor}), so the patch commands can tell a pack whose name
     * ends in " replace" from a name with replace after it. Only names are read. False when {@code dir}
     * can't be read.
     */
    public static boolean inFolder(String name, Path dir) {
        if (name == null || name.isBlank()) return false;
        if (!sourcesFor(name, dir).isEmpty()) return true;
        try (var stream = Files.list(dir)) {
            return stream.anyMatch(p -> p.getFileName().toString().equalsIgnoreCase(name));
        } catch (IOException | java.io.UncheckedIOException e) {
            return false;
        }
    }

    /**
     * What Tab offers after {@code /luminarypack patch } for {@code typed}, the text typed so far, among
     * {@code names}, the downloads' file names. Each suggestion replaces the whole of {@code typed} and
     * reads back through {@link #parsePackArg} as that pack. Unquoted, a name is offered as it
     * is, and once a whole name and a space are typed, the name with "replace" after it. After an opening
     * quote, the names are offered in quotes, and once the quote is closed, "replace" after it. The names
     * as they are are offered after a quote too, matched with the quote as part of the name, so a name
     * that starts with an apostrophe of its own ("'90s Retro.zip") is offered as it is typed. Case is
     * ignored. Uses no game class, so a test can call it.
     */
    public static List<String> packSuggestions(String typed, List<String> names) {
        List<String> out = new ArrayList<>();
        String lower = typed.toLowerCase(Locale.ROOT);
        String replace = REPLACE;
        if (typed.startsWith("\"") || typed.startsWith("'")) {
            com.mojang.brigadier.StringReader r = new com.mojang.brigadier.StringReader(typed);
            boolean closed = false;
            try {
                r.readQuotedString();
                closed = true;
                String rest = r.getRemaining();
                if (!rest.isEmpty() && Character.isWhitespace(rest.charAt(0))
                        && replace.startsWith(rest.strip().toLowerCase(Locale.ROOT))) {
                    out.add(typed.substring(0, r.getCursor()) + " " + replace);
                }
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
                // The quote is still open: the name is being typed.
            }
            if (!closed) {
                String inQuote = lower.substring(1);
                for (String name : names) {
                    if (name.toLowerCase(Locale.ROOT).startsWith(inQuote)) {
                        out.add("\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\"");
                    }
                }
            }
        }
        for (String name : names) {
            String n = name.toLowerCase(Locale.ROOT);
            if (n.startsWith(lower)) {
                out.add(name);
            } else if (lower.startsWith(n) && Character.isWhitespace(lower.charAt(n.length()))
                    && replace.startsWith(lower.substring(n.length()).strip())) {
                out.add(name + " " + replace);
            }
        }
        return out;
    }

    /** A name that can be a pack's file name in the shaderpacks folder, as {@code /luminary patcher
     *  patch} and {@code /luminarypack patch} take it: not blank, at most 255 characters, with no
     *  {@code /}, {@code \} or control character. It is only ever matched against the packs already in
     *  the folder. Uses no game class, so the server's command can share it. */
    public static boolean validPackFile(String pack) {
        if (pack == null || pack.isBlank() || pack.length() > 255) return false;
        for (int i = 0; i < pack.length(); i++) {
            char ch = pack.charAt(i);
            if (ch == '/' || ch == '\\' || Character.isISOControl(ch)) return false;
        }
        return true;
    }

    /**
     * The pack named after {@code /luminarypack repatch}: a name in quotes, read as the game reads one,
     * when the whole text is that (the [Patch again] button writes a name with spaces that way, with
     * StringArgumentType.escapeIfRequired), else the text as it is, so a typed name needs no quotes. Null
     * when that can't be a pack's file name ({@link #validPackFile}). Uses no game class, so a test can
     * call it.
     */
    public static String repatchName(String raw) {
        String text = raw == null ? "" : raw.strip();
        if (text.startsWith("\"") || text.startsWith("'")) {
            com.mojang.brigadier.StringReader r = new com.mojang.brigadier.StringReader(text);
            try {
                String name = r.readQuotedString();
                if (r.getRemaining().isBlank()) text = name;
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
                // Not a whole name in quotes: the text as it is, as a name may start with an apostrophe.
            }
        }
        return validPackFile(text) ? text : null;
    }

    /**
     * Why a pack can't be patched as it is, for the patcher window's status line or a chat line.
     * {@code inWindow}: the line is shown in the patcher window, so "below" points at its request box.
     * From the Patch Shader Pack key or a command the player is sent to the patcher instead, and the
     * line ends "request it in the patcher." {@code clean}: for OLD_PATCH, the download patched in the
     * pack's place, null when there is none. Empty for SUPPORTED.
     */
    public static String whyNot(Detection d, boolean inWindow, Detection clean) {
        String request = inWindow ? " You can request it below." : " You can request it in the patcher.";
        return switch (d.kind()) {
            case UNSUPPORTED -> d.pack().name() + ": this release can't be patched yet. Supported, unedited: "
                    + d.pack().versionNames() + (d.detail().isEmpty() ? "." : ". Closest: " + d.detail() + ".")
                    + request;
            // Points to a refresh, as a newer patch list may have the pack.
            case NOT_RECOGNISED -> "Luminary's patch list doesn't include this pack yet. "
                    + (inWindow ? "Refresh the list or request it below." : "Refresh the list or request it in the patcher.");
            case OLD_PATCH -> oldPatchLine(d, clean);
            // These two each say plainly what the pack is, so the player knows what to do about it.
            case ALREADY_PATCHED -> "This pack already holds this build's whole Luminary patch, so there is nothing to patch.";
            case NOT_A_PACK -> "This isn't a shader pack: it has no shaders folder.";
            case UNREADABLE -> "Can't read this pack: " + d.detail();
            case SUPPORTED -> "";
        };
    }

    /** A pack holding Luminary's files but not all of this build's patch: patched by another build, or
     *  only partly. It is patched again from {@code clean}, its own download, or, with none, the player is
     *  told plainly that it needs one. */
    public static String oldPatchLine(Detection d, Detection clean) {
        String what = "This pack holds Luminary's patch from another build, or only part of it";
        if (clean != null) {
            return what + ". Patch makes '" + outputName(clean.path()) + "' from its download '"
                    + clean.path().getFileName() + "' instead.";
        }
        return what + ", and patching it again needs the pack's own download. " + putDownloadLine(d);
    }

    /** How a patch from the Patch Shader Pack key or {@code /luminarypack patch} turned out before
     *  anything is written. PATCH: it can go ahead. The rest are refusals: BAD_NAME, a name that can't
     *  be a pack's file name; NOT_FOUND, no such pack in the folder; NEEDS_DOWNLOAD, a pack holding an
     *  old or partial patch with no download beside it to patch again; CANT_PATCH, a pack this Luminary
     *  can't patch ({@link #whyNot}); EXISTS, the patched pack is already there and replacing it wasn't
     *  asked for. */
    public enum Verdict { PATCH, BAD_NAME, NOT_FOUND, NEEDS_DOWNLOAD, CANT_PATCH, EXISTS }

    /**
     * A patch worked out by {@link #planNamed} or {@link #planSelected}. {@code found}: what the pack
     * named turned out to be, null when there is no such pack. {@code source}: the download to patch,
     * which is {@code found} or, for a pack holding an old or partial patch, its own download; null when
     * there is none to patch. {@code out}: the pack the patch writes, and {@code replaces}: whether a
     * pack is there already; null and false without a source. {@code note}: a chat line for before the
     * patch when a download is patched in place of the pack named, else null; for an automatic repatch
     * that {@link #planRepatch} refuses, the patcher's own line when the pack itself is why, else null.
     * {@code refusal}: the chat line saying why nothing is patched, null for PATCH.
     */
    public record PackPlan(Verdict verdict, Detection found, Detection source, Path out, boolean replaces,
                           String note, String refusal) {
        public boolean ok() { return verdict == Verdict.PATCH; }
    }

    /**
     * {@code /luminarypack patch "pack file" [replace]}: patching the pack called {@code file} in
     * {@code dir}, checked against {@code catalog}. The name is matched against the downloads there with
     * case ignored, and a "+ Luminary" pack's name against the downloads it was made from (see
     * {@link #sourcesFor}). A pack holding an old or partial patch is patched again from its download,
     * found by name as the key does, or, for a folder renamed after it was patched, by pack and release
     * among the other downloads, as the patcher window does. Without {@code replace} a pack already at
     * the output name is left alone and the refusal says to add replace. Otherwise only the packs the
     * name points to are opened, and no game class is used, so a test can call it on a dedicated server.
     */
    public static PackPlan planNamed(String file, boolean replace, Path dir, List<PatchCatalog.Pack> catalog) {
        if (!validPackFile(file)) return new PackPlan(Verdict.BAD_NAME, null, null, null, false, null, PACK_NAME_HINT);
        return plan(file, true, replace, dir, catalog, true);
    }

    /**
     * The Patch Shader Pack key and the bare {@code /luminarypack patch}: patching {@code chosen}, the
     * name Iris keeps for the selected pack (see {@link #choosePack}), as {@link #planNamed} does, except
     * that an earlier patch at the output name is always replaced, as there is nowhere to ask, and a
     * name with no download behind it says so in the key's own words. A "+ Luminary" pack holding an old
     * patch whose download was renamed, such as 'Photon v1.4 (1).zip', has its download found by pack and
     * release among the others, as the patcher window does.
     */
    public static PackPlan planSelected(String chosen, Path dir, List<PatchCatalog.Pack> catalog) {
        return plan(chosen, false, true, dir, catalog, true);
    }

    /** Says that a patch made with only the patches Luminary already has may find more online. */
    public static final String ONLINE_CHECK = "The patcher and /luminarypack patch check online for new patches first.";

    /**
     * The automatic repatch of {@code pack}, the pack in use, which an older Luminary patched: a PATCH
     * plan only when the pack is called "X + Luminary", a download X or X.zip beside it in {@code dir}
     * fits a release in {@code catalog} (or holds an old patch itself, with its own download beside it),
     * and patching that download writes {@code pack} again. Otherwise the plan's refusal says why in a
     * few words, without a capital or a full stop, for the chat line that offers [Patch again] instead,
     * and nothing is patched by itself. When the pack itself is why, the plan's note is the patcher's own
     * line for it, for that chat line too: for a download no patch fits, the line the patcher and
     * /luminarypack patch give for a pack they can't patch ({@link #whyNot}, ending "request it in the
     * patcher."), followed for a release they don't cover by {@link #ONLINE_CHECK}, as this plan only
     * uses the patches Luminary already has, and with no unedited download beside it, which download to
     * put there. The note always ends in a full stop. Only the downloads
     * the name points to are opened, and the pack itself when its download is missing, so a renamed
     * download is left for [Patch again], which finds it as {@link #planSelected} does. No game class is
     * used, so a test can call it on a dedicated server.
     */
    public static PackPlan planRepatch(String pack, Path dir, List<PatchCatalog.Pack> catalog) {
        if (pack == null || pack.length() <= SUFFIX.length()
                || !pack.toLowerCase(Locale.ROOT).endsWith(SUFFIX.toLowerCase(Locale.ROOT))) {
            return new PackPlan(Verdict.NEEDS_DOWNLOAD, null, null, null, false, null,
                    "its name doesn't end in \"" + SUFFIX.strip() + "\", so its download can't be told by its name");
        }
        PackPlan plan = plan(pack, false, true, dir, catalog, false);
        String download = plan.found() == null ? "" : " '" + plan.found().path().getFileName() + "'";
        String base = pack.substring(0, pack.length() - SUFFIX.length());
        String why = switch (plan.verdict()) {
            case PATCH -> plan.out().getFileName().toString().equalsIgnoreCase(pack) ? null
                    : "its download makes a pack of another name";
            case NOT_FOUND -> "no download called '" + base + "' or '" + base + ".zip' is in the shaderpacks folder;"
                    + " [Patch again] also finds one saved under another name";
            case NEEDS_DOWNLOAD -> "its download" + download + " holds a Luminary patch itself";
            case CANT_PATCH -> "the patches Luminary has can't patch its download" + download;
            case BAD_NAME, EXISTS -> "it can't be patched again by itself";
        };
        if (why == null) return plan;
        String hint = switch (plan.verdict()) {
            case CANT_PATCH -> plan.found() == null ? null : whyNot(plan.found(), false, null)
                    + (plan.found().kind() == Kind.UNSUPPORTED ? " " + ONLINE_CHECK : "");
            case NOT_FOUND -> putDownloadLine(dir.resolve(pack), catalog);
            case NEEDS_DOWNLOAD -> putDownloadLine(plan.found());
            default -> null;
        };
        if (hint != null && hint.isBlank()) hint = null;
        else if (hint != null && !hint.endsWith(".")) hint += ".";
        return new PackPlan(plan.verdict() == Verdict.PATCH ? Verdict.NEEDS_DOWNLOAD : plan.verdict(),
                plan.found(), null, null, false, hint, why);
    }

    /** Whether [Patch again] can still work after {@link #planRepatch} refused {@code plan}. It can't for
     *  a download of a release or pack the patches Luminary has don't cover, as it uses the same patches,
     *  so the chat line gives the patcher's own line for it alone. */
    public static boolean patchAgainCanWork(PackPlan plan) {
        if (plan.ok() || plan.verdict() != Verdict.CANT_PATCH || plan.found() == null) return true;
        Kind kind = plan.found().kind();
        return kind != Kind.UNSUPPORTED && kind != Kind.NOT_RECOGNISED;
    }

    /** Which download to put beside {@code patched}, a pack holding an old patch, to patch it again, by
     *  the release its patch was made for when that can be told: the patcher's own words for an old patch
     *  with no download beside it (see {@link #oldPatchLine}). */
    private static String putDownloadLine(Path patched, List<PatchCatalog.Pack> catalog) {
        Detection d = null;
        try {
            if (Files.exists(patched)) d = detect(patched, catalog);
        } catch (RuntimeException e) {
            d = null;   // the line still says what to do, without the release's name
        }
        return putDownloadLine(d);
    }

    private static String putDownloadLine(Detection d) {
        String release = d != null && d.manifest() != null ? d.manifest().name()
                : d != null && d.pack() != null ? d.pack().name() : "this pack";
        return "Put the unedited download of " + release + " in your shaderpacks folder, then patch that.";
    }

    /** {@code searchRenamed}: a pack holding an old patch whose download pairs with it by no name has the
     *  other downloads read, to find the one of the same pack and release. Only for a patch the player
     *  started; the automatic repatch opens no download its name doesn't point to. */
    private static PackPlan plan(String name, boolean named, boolean replace, Path dir, List<PatchCatalog.Pack> catalog,
                                 boolean searchRenamed) {
        List<Path> downloads = downloads(dir);
        // The download itself first, else the download a patch came from. When a folder and a zip both
        // made that patch, the first one a patch fits wins.
        Detection found = null;
        for (Path p : sourcesAmong(name, downloads)) {
            Detection d = detect(p, catalog);
            if (found == null || (d.supported() && !found.supported())) found = d;
            if (found.supported()) break;
        }
        if (found == null && searchRenamed && name.toLowerCase(Locale.ROOT).contains(" + luminary")
                && Files.exists(dir.resolve(name))) {
            // A "+ Luminary" pack whose download was saved under another name, such as 'Photon v1.4 (1).zip':
            // read the pack itself, so an old patch in it is patched again from the download below.
            Detection patched = detect(dir.resolve(name), catalog);
            if (patched.kind() == Kind.OLD_PATCH) found = patched;
        }
        if (found == null) {
            // A "+ Luminary" pack that is there but whose download isn't: the pack exists, so say what
            // is missing, as the key does, rather than that there is no such pack.
            boolean patchThere = name.toLowerCase(java.util.Locale.ROOT).contains(" + luminary")
                    && Files.exists(dir.resolve(name));
            return new PackPlan(Verdict.NOT_FOUND, null, null, null, false, null, named && !patchThere
                    ? "No shader pack called '" + name + "' in your shaderpacks folder."
                    : "Can't patch '" + name + "': its download isn't in the shaderpacks folder.");
        }
        Detection source = found;
        String note = null;
        // A pack holding an old or partial patch is patched again from its own download. The download
        // is found by name first, so for the key no other pack is opened. A pack named in the command
        // whose name pairs with no download, such as a folder renamed after it was patched, has the
        // other downloads read too and gets the one that is the same pack and release, as the patcher
        // window does.
        if (found.kind() == Kind.OLD_PATCH) {
            Detection clean = cleanSourceFor(found.path(), downloads, catalog);
            if (clean == null && searchRenamed && found.pack() != null && found.manifest() != null) {
                List<Detection> others = new ArrayList<>();
                for (Path p : downloads) if (!p.equals(found.path())) others.add(detect(p, catalog));
                clean = cleanSourceAmong(found, others);
            }
            if (clean == null) {
                return new PackPlan(Verdict.NEEDS_DOWNLOAD, found, null, null, false, null,
                        "Can't patch '" + name + "'. " + oldPatchLine(found, null));
            }
            note = "'" + name + "' holds Luminary's patch from another build, or only part of it, so its download '"
                    + clean.path().getFileName() + "' is patched instead.";
            source = clean;
        }
        if (!source.supported()) {
            return new PackPlan(Verdict.CANT_PATCH, found, null, null, false, null,
                    "Can't patch '" + name + "'. " + whyNot(found, false, null));
        }
        Path out = dir.resolve(outputName(source.path()));
        boolean exists = Files.exists(out);
        if (exists && !replace) {
            return new PackPlan(Verdict.EXISTS, found, source, out, true, null, "Not patched: '" + out.getFileName()
                    + "' is already in your shaderpacks folder. To patch over it, type /luminarypack patch "
                    + com.mojang.brigadier.arguments.StringArgumentType.escapeIfRequired(name) + " replace.");
        }
        return new PackPlan(Verdict.PATCH, found, source, out, exists, note, null);
    }

    /** The packs found, which patch list they were checked against (its generation, see
     *  {@link RemotePatchList#generation}), the line saying where that list came from, the packs that
     *  need patching again ({@link #findOldPatches}) and, of those, the ones that show no lights until
     *  then because their Luminary GLSL is another build's ({@link OldPatch#noLights}). */
    public record Scan(List<Detection> candidates, int generation, String source, List<String> oldPatches,
                       List<String> noLights) {}

    /**
     * {@link #findCandidates}, tied to the patch list it was checked against. The generation and the
     * line are read before the packs, because reading every pack takes a moment and the list fetched
     * when the patcher first opens usually arrives during it. Read afterwards, they would say the new
     * list was in use while the packs had been checked against the built-in patches only, and nothing
     * would look again: a pack the new list could patch would show as having no patch until Refresh.
     */
    public static Scan scan() {
        int generation = RemotePatchList.generation();
        String source = RemotePatchList.describe();
        List<PatchCatalog.Pack> catalog = PatchCatalog.current();
        List<Detection> candidates = findCandidates();
        List<String> old = new ArrayList<>();
        List<String> noLights = new ArrayList<>();
        for (OldPatch o : oldPatchesIn(shaderpacksDir(), catalog)) {
            old.add(o.name());
            if (o.noLights()) noLights.add(o.name());
        }
        return new Scan(candidates, generation, source, old, noLights);
    }

    /** What only a Photon patched with subsurface support has, in both the file that defines it and the one that calls it. A patch from before subsurface lacks them, and also reads Luminary's buffers at the old binding points (see {@link Bindings#OLD}). */
    private static final String SUBSURFACE_MARKER = "get_luminary_sss";
    private static final String SUBSURFACE_CALLER = "shaders/program/d4_deferred_shading.fsh";
    /** The shared library's subsurface function, as the other packs' patches call it. */
    private static final String SUBSURFACE_CALL = "luminary_sss(";

    /** Binding points of Luminary's buffers, as {@code binding = N} in its GLSL. ShaderBuffers binds
     *  them there. */
    public static final int LIGHTS_BINDING = 4;
    public static final int POST_BINDING = 5;
    /** Where packs patched by earlier builds read them. */
    public static final int OLD_LIGHTS_BINDING = 20;
    public static final int OLD_POST_BINDING = 21;

    /**
     * The generation of the GLSL this build patches in: {@code #define LUMINARY_PATCH_GEN} in
     * luminary.glsl, luminary_lights.glsl and luminary_post.glsl, the same number in all three. It goes
     * up whenever that GLSL changes, so a pack patched before the change is known to need patching
     * again even when its buffers already sit at today's binding points. A pack patched before there
     * was a number has none, which counts as older.
     *
     * <p>It also goes up whenever the hunks of a patch the jar carries change, even with the GLSL as it
     * was: every release the jar carries counts as this generation, and a saved or online patch list's
     * release of the same id is only used in its place when the list's generation is higher (see
     * {@link PatchCatalog#merge}). tools/build_patch_list.py stamps every list release with it. 33: Photon's
     * pane hunks changed, so a saved list stamped 32 can't win over the jar. 36: the projector's beam
     * in Photon's air. 37: where Photon's light volume seeds a light beside a pane or inside slime
     * or honey. 38: lights below 0 dim all the light on a surface and Luminary's light in the air.
     */
    public static final int PATCH_GEN = 38;

    /** A declaration of one of Luminary's buffers: its layout qualifiers and which buffer it is. */
    private static final Pattern BUFFER = Pattern.compile(
            "layout\\s*\\(([^)]*)\\)[^;{}]*\\bbuffer\\s+Luminary(Light|Post)Buffer\\b");
    private static final Pattern SHADER_FILE = Pattern.compile("\\.(glsl|fsh|vsh|gsh|csh|tcs|tes)$");
    private static final Pattern BINDING = Pattern.compile("\\bbinding\\s*=\\s*(\\d{1,4})\\b");
    private static final Pattern GENERATION = Pattern.compile("#[ \\t]*define[ \\t]+LUMINARY_PATCH_GEN[ \\t]+(\\d{1,6})\\b");

    /**
     * Why Luminary GLSL that a patch list carries as text can't go into a pack, or null when it can.
     * Text that declares Luminary's light or post buffer must declare it at this build's binding point
     * ({@link #LIGHTS_BINDING}, {@link #POST_BINDING}) and carry this build's {@code LUMINARY_PATCH_GEN}
     * ({@link #PATCH_GEN}), as {@link #inspect} reads a pack: otherwise the pack it is patched into
     * reads as patched by another build and shows no lights. Text that declares neither buffer isn't
     * checked. Pure, so the list parser and a test can call it.
     */
    static String listGlslProblem(String text) {
        if (text == null) return null;
        boolean declares = false;
        Matcher m = BUFFER.matcher(text);
        while (m.find()) {
            declares = true;
            boolean lights = m.group(2).equals("Light");
            int want = lights ? LIGHTS_BINDING : POST_BINDING;
            Matcher b = BINDING.matcher(m.group(1));
            if (!b.find() || Integer.parseInt(b.group(1)) != want) {
                return "declares Luminary's " + (lights ? "light" : "post") + " buffer somewhere other than binding " + want;
            }
        }
        if (!declares) return null;
        Matcher g = GENERATION.matcher(text);
        int gen = g.find() ? Integer.parseInt(g.group(1)) : 0;
        if (gen != PATCH_GEN) {
            return "carries Luminary GLSL of patch version " + gen + ", this Luminary writes " + PATCH_GEN;
        }
        return null;
    }

    /** Whether a pack can take Luminary's buffers as this build fills them. NONE: it has none of
     *  Luminary's GLSL. OLD: another Luminary patched it, so it reads a buffer somewhere other than
     *  this build puts it, or its GLSL is from another generation ({@link #PATCH_GEN}). It shows no
     *  lights until it is patched again. READY: it reads them where they are, and its GLSL is this
     *  build's. UNREADABLE: the pack couldn't be read. READY says nothing about the hunks in the pack's
     *  own files: {@link #checkPatch} checks those. */
    public enum Bindings { NONE, OLD, READY, UNREADABLE }

    /**
     * What a pack's Luminary GLSL says. {@code lightPoints} and {@code postPoints} are the binding
     * points it declares Luminary's light and grading buffers at, so an OLD pack can be given empty
     * buffers wherever it reads them. {@code generation} is the lowest {@link #PATCH_GEN} its files
     * carry: 0 when one carries none, and 0 too when the pack has no Luminary GLSL or couldn't be read.
     */
    public record PackGlsl(Bindings bindings, Set<Integer> lightPoints, Set<Integer> postPoints, int generation) {
        public static final PackGlsl NONE = new PackGlsl(Bindings.NONE, Set.of(), Set.of(), 0);
        public static final PackGlsl UNREADABLE = new PackGlsl(Bindings.UNREADABLE, Set.of(), Set.of(), 0);

        /** True when a newer Luminary than this one patched the pack. */
        public boolean newer() {
            return generation > PATCH_GEN;
        }
    }

    /** {@link #inspect}, only saying whether the pack can take Luminary's buffers. */
    public static Bindings bindingsOf(Path pack) {
        return inspect(pack).bindings();
    }

    /** Looks at the Luminary GLSL in a pack folder or zip: where it reads the buffers and its
     *  generation. That is all {@code ShaderBuffers} needs to fill them; whether the rest of the patch
     *  is there is {@link #checkPatch}'s job. Never throws. Reads the pack from disk each call, so
     *  don't call it every frame. */
    public static PackGlsl inspect(Path pack) {
        try (PackFiles files = PackFiles.open(pack)) {
            return inspect(files);
        } catch (Exception e) {
            return PackGlsl.UNREADABLE;
        }
    }

    private static PackGlsl inspect(PackFiles files) throws IOException {
        Set<Integer> lightPoints = new TreeSet<>();
        Set<Integer> postPoints = new TreeSet<>();
        boolean any = false;
        boolean stale = false;
        int generation = Integer.MAX_VALUE;
        for (String text : files.luminarySources()) {
            boolean declares = false;
            Matcher m = BUFFER.matcher(text);
            while (m.find()) {
                declares = true;
                boolean lights = m.group(2).equals("Light");
                Matcher b = BINDING.matcher(m.group(1));
                if (!b.find()) {
                    stale = true;   // no fixed point, so there is nowhere safe to put an empty buffer
                    continue;
                }
                int point = Integer.parseInt(b.group(1));
                (lights ? lightPoints : postPoints).add(point);
                if (point != (lights ? LIGHTS_BINDING : POST_BINDING)) stale = true;
            }
            if (!declares) continue;   // a Luminary file that reads no buffer says nothing either way
            any = true;
            Matcher g = GENERATION.matcher(text);
            int gen = g.find() ? Integer.parseInt(g.group(1)) : 0;
            if (gen != PATCH_GEN) stale = true;
            generation = Math.min(generation, gen);
        }
        if (!any) return PackGlsl.NONE;
        return new PackGlsl(stale ? Bindings.OLD : Bindings.READY, Set.copyOf(lightPoints), Set.copyOf(postPoints),
                generation);
    }

    /** The names of packs in the shaderpacks folder that need patching again, in name order: another
     *  Luminary build patched them, older or newer, or only part of this build's patch is there (see
     *  {@link #checkPatch}). */
    public static List<String> findOldPatches() {
        List<String> out = new ArrayList<>();
        for (OldPatch o : oldPatchesIn(shaderpacksDir(), PatchCatalog.current())) out.add(o.name());
        return out;
    }

    /** A pack that needs patching again: its file name, and whether it shows no Luminary lights until
     *  then, because its Luminary GLSL reads the buffers elsewhere or is from another generation
     *  ({@link Bindings#OLD}). False means its GLSL is this build's but a hunk or file is not, so its
     *  lights show but part of this build's patch is missing. */
    public record OldPatch(String name, boolean noLights) {}

    /**
     * The packs in {@code dir} (folders and zips) that need patching again, in name order: those
     * {@link #checkPatch} finds STALE against {@code catalog}. The whole patch is compared, not only
     * the GLSL's generation and binding points, so a pack missing a hunk, or patched by a build whose
     * hunks differ under the same generation, is listed too.
     */
    public static List<OldPatch> oldPatchesIn(Path dir, List<PatchCatalog.Pack> catalog) {
        List<OldPatch> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        List<Path> packs = new ArrayList<>();
        try (var stream = Files.list(dir)) {
            stream.forEach(p -> {
                String n = p.getFileName().toString();
                boolean pack = Files.isDirectory(p) || n.toLowerCase(Locale.ROOT).endsWith(".zip");
                // The two folders a patch can leave behind are not packs to pick.
                if (pack && !n.endsWith(".partial") && !n.endsWith(".old")) packs.add(p);
            });
        } catch (IOException | java.io.UncheckedIOException ignored) {
        }
        for (Path p : packs) {
            PatchCheck c = checkPatch(p, catalog);
            if (c.state() == PatchState.STALE) out.add(new OldPatch(p.getFileName().toString(), c.noLights()));
        }
        out.sort(Comparator.comparing(OldPatch::name));
        return out;
    }

    /** How much of this build's patch a pack holds. NONE: none of Luminary's files. CURRENT: this
     *  build's whole patch, or, for a pack no entry in the patch list recognises, this build's
     *  Luminary GLSL, which is all that can be checked there. STALE: Luminary's files, but not all of
     *  this build's patch, so it needs patching again. UNREADABLE: the pack couldn't be read. */
    public enum PatchState { NONE, CURRENT, STALE, UNREADABLE }

    /**
     * What {@link #checkPatch} found. {@code pack}: the patch list's entry for the pack, null when none
     * recognises it. {@code release}: the release its patch was made for, the manifest it holds most
     * of, null when that can't be told. {@code file}: the first Luminary file found, null for NONE and
     * UNREADABLE. {@code noLights}: STALE because the Luminary GLSL is another build's, so the pack shows
     * no lights at all until it is patched again. {@code detail}: for STALE, what differs, and for
     * UNREADABLE, what went wrong, in a few words for a log line; otherwise "".
     */
    public record PatchCheck(PatchState state, PatchCatalog.Pack pack, Manifest release, String file,
                             boolean noLights, String detail) {}

    private static final PatchCheck NO_PATCH = new PatchCheck(PatchState.NONE, null, null, null, false, "");

    /** {@link #checkPatch(Path, List)} against the patch list in use. */
    public static PatchCheck checkPatch(Path pack) {
        return checkPatch(pack, PatchCatalog.current());
    }

    /**
     * Checks a pack folder or zip for this build's whole patch, not just the generation number in
     * Luminary's GLSL: every hunk of the release's manifest must be there (its replace text present)
     * and every file the patch adds must equal the jar's (or the patch list's) copy. A pack is CURRENT
     * when some release of a pack in {@code catalog} that recognises it passes, and STALE otherwise.
     * That way a pack patched by a build whose hunks changed without a new {@link #PATCH_GEN} still
     * shows as needing patching again. Never throws. Reads the pack from disk, so not every frame.
     */
    public static PatchCheck checkPatch(Path pack, List<PatchCatalog.Pack> catalog) {
        try (PackFiles files = PackFiles.open(pack)) {
            return checkPatch(files, catalog);
        } catch (Exception e) {
            return new PatchCheck(PatchState.UNREADABLE, null, null, null, false,
                    e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private static PatchCheck checkPatch(PackFiles files, List<PatchCatalog.Pack> catalog) throws IOException {
        PackGlsl glsl = inspect(files);
        String held = null;
        for (PatchCatalog.Pack p : catalog) {
            for (String rel : p.patchedFiles()) {
                if (held == null && files.has(rel)) held = rel;
            }
        }
        if (held == null && glsl.bindings() == Bindings.NONE) return NO_PATCH;
        if (held == null) held = "a Luminary shader file";
        boolean oldGlsl = glsl.bindings() == Bindings.OLD;
        // Every release of each pack that recognises it is compared, as a patched pack no longer fits
        // any manifest's find text. The release it holds most of is the one its patch was made for. Releases
        // that share one patch tie there, and the first whose required lines are all in the pack is taken.
        PatchCatalog.Pack bestPack = null;
        Manifest best = null;
        Completeness bestFit = null;
        boolean bestHolds = false;
        for (PatchCatalog.Pack p : catalog) {
            if (!isPack(files, p)) continue;
            if (bestPack == null) bestPack = p;
            for (Manifest m : p.versions()) {
                Completeness c = completeness(files, m);
                boolean holds = missingLine(files, m) == null;
                boolean better = bestFit == null || (c.complete() != bestFit.complete() ? c.complete()
                        : c.score() != bestFit.score() ? c.score() > bestFit.score() : holds && !bestHolds);
                if (better) {
                    bestPack = p;
                    best = m;
                    bestFit = c;
                    bestHolds = holds;
                }
            }
        }
        if (bestFit != null && bestFit.complete() && !oldGlsl) {
            return new PatchCheck(PatchState.CURRENT, bestPack, best, held, false, "");
        }
        Manifest release = bestFit != null && bestFit.score() > 0 ? best : null;
        if (oldGlsl) {
            return new PatchCheck(PatchState.STALE, bestPack, release, held, true, "its Luminary GLSL is from "
                    + (glsl.newer() ? "a newer" : "an older") + " build (patch version " + glsl.generation()
                    + ", this build's is " + PATCH_GEN + ") or reads the buffers elsewhere");
        }
        // No entry recognises the pack, or its entry has no release to compare: the GLSL is all there is
        // to go on, and it is this build's.
        if (bestFit == null) return new PatchCheck(PatchState.CURRENT, bestPack, null, held, false, "");
        return new PatchCheck(PatchState.STALE, bestPack, release, held, false, bestFit.miss());
    }

    /** How much of manifest {@code m} a pack holds. {@code applied}: hunks whose replace text is there.
     *  {@code fits}: hunks not applied whose find text is there once, as in an unedited copy of that
     *  release. {@code miss}: the first thing that differs, in a few words, null when the pack holds it
     *  all. */
    private record Completeness(int applied, int fits, String miss) {
        boolean complete() { return miss == null; }
        int score() { return applied + fits; }
    }

    /**
     * Checks a pack against one manifest's patch. The hunks are taken back off, last first: each
     * replace text found once is turned back into its find text, so an earlier hunk on the same file is
     * checked against the text it left, even when a later hunk edited part of it (patch() applies them
     * in order, each on the text the one before left). A hunk whose replace text is empty counts as
     * there when its find text is gone.
     */
    private static Completeness completeness(PackFiles files, Manifest m) throws IOException {
        List<Hunk> hunks = m.hunks();
        Map<String, String> texts = new HashMap<>();
        int applied = 0;
        int fits = 0;
        int firstMiss = -1;
        for (int i = hunks.size() - 1; i >= 0; i--) {
            Hunk h = hunks.get(i);
            String text = texts.containsKey(h.file()) ? texts.get(h.file()) : files.read(h.file());
            String find = String.join("\n", h.find());
            String replace = String.join("\n", h.replace());
            boolean there = false;
            if (text != null) {
                if (replace.isEmpty()) {
                    there = countOf(text, find) == 0;
                } else {
                    int n = countOf(text, replace);
                    there = n > 0;
                    // Only undone when there is no doubt where, else the text is left as it is.
                    if (n == 1) text = text.replace(replace, find);
                }
            }
            if (there) {
                applied++;
            } else {
                if (text != null && countOf(text, find) == 1) fits++;
                firstMiss = i;
            }
            texts.put(h.file(), text);
        }
        String miss = firstMiss < 0 ? null : "patch point " + (firstMiss + 1) + " of " + hunks.size() + " ("
                + hunks.get(firstMiss).file() + ") is missing or from another build";
        if (miss == null) {
            for (NewFile f : m.newFiles()) {
                String want = expectedText(f);
                String have = files.read(f.path());
                if (have == null || !have.equals(want)) {
                    miss = f.path() + (have == null ? " is missing" : " is not this build's copy");
                    break;
                }
            }
        }
        return new Completeness(applied, fits, miss);
    }

    /** The jar's added files by their name under photon_patch/files, as {@link PackFiles#read} gives a
     *  pack's: line endings made "\n". They can't change while the game runs, so each is read once. */
    private static final Map<String, String> BUNDLED_TEXT = new java.util.concurrent.ConcurrentHashMap<>();

    /** The text a file the patch adds has once patched: the patch list's own text, or the jar's copy.
     *  Null when the jar lacks it, which no pack can match (patch() fails on it too). */
    private static String expectedText(NewFile f) {
        if (f.bundled() == null) return f.text() == null ? null : f.text().replace("\r\n", "\n");
        String cached = BUNDLED_TEXT.get(f.bundled());
        if (cached != null) return cached;
        try (InputStream in = ShaderPackPatcher.class.getResourceAsStream(RES_ROOT + "/files/" + f.bundled())) {
            if (in == null) return null;
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            BUNDLED_TEXT.put(f.bundled(), text);
            return text;
        } catch (IOException e) {
            return null;
        }
    }

    /** What a pack can do with the Subsurface setting. A patched Photon reads it, and so do the packs
     *  whose patch calls luminary_sss. NOT_PATCHED: no such patch at all. OLD_PATCH: patched before
     *  subsurface existed, or by a build that read Luminary's buffers elsewhere, so the setting does
     *  nothing until the pack is patched again. READY: the patch is there and reads it. NOT_LISTED: the
     *  pack is patched, but the patch list in use doesn't have it or has another patch for it, so there
     *  is no telling. UNREADABLE: the pack couldn't be read. */
    public enum Subsurface { NOT_PATCHED, OLD_PATCH, READY, NOT_LISTED, UNREADABLE }

    /** Checks a pack folder or zip for subsurface support. Never throws: a pack that can't be read
     *  gives UNREADABLE. Reads the pack from disk each call, so don't call it every frame. */
    public static Subsurface subsurfaceOf(Path pack) {
        try (PackFiles files = PackFiles.open(pack)) {
            if (!files.has(PatchCatalog.PHOTON_PATCHED_FILE)) {
                PatchCheck patch = checkPatch(files, PatchCatalog.current());
                if (patch.release() == null) {
                    return patch.state() == PatchState.NONE ? Subsurface.NOT_PATCHED : Subsurface.NOT_LISTED;
                }
                for (Hunk h : patch.release().hunks()) {
                    if (!String.join("\n", h.replace()).contains(SUBSURFACE_CALL)) continue;
                    String text = files.read(h.file());
                    return !patch.noLights() && text != null && text.contains(SUBSURFACE_CALL)
                            ? Subsurface.READY : Subsurface.OLD_PATCH;
                }
                // Lacking a file this release adds, the pack was patched with another list, so this one can't say.
                for (NewFile f : patch.release().newFiles()) {
                    if (!patch.noLights() && !files.has(f.path())) return Subsurface.NOT_LISTED;
                }
                return Subsurface.NOT_PATCHED;
            }
            boolean both = files.read(PatchCatalog.PHOTON_PATCHED_FILE).contains(SUBSURFACE_MARKER)
                    && files.has(SUBSURFACE_CALLER) && files.read(SUBSURFACE_CALLER).contains(SUBSURFACE_MARKER);
            return both && inspect(files).bindings() == Bindings.READY ? Subsurface.READY : Subsurface.OLD_PATCH;
        } catch (Exception e) {
            return Subsurface.UNREADABLE;
        }
    }

    /** Looks inside a pack without unpacking it, against the patch list in use. Never throws: what
     *  went wrong is in the detail. */
    public static Detection detect(Path pack) {
        return detect(pack, PatchCatalog.current());
    }

    /** {@link #detect(Path)} against {@code catalog}, for example {@link PatchCatalog#builtIn} alone. */
    public static Detection detect(Path pack, List<PatchCatalog.Pack> catalog) {
        try (PackFiles files = PackFiles.open(pack)) {
            if (!files.hasShaders()) {
                return new Detection(pack, Kind.NOT_A_PACK, null, null, "'" + displayName(pack) + "' has no shaders folder");
            }
            List<PatchCatalog.Pack> matches = new ArrayList<>();
            for (PatchCatalog.Pack p : catalog) {
                if (isPack(files, p)) matches.add(p);
            }
            if (matches.isEmpty()) {
                // Says what to do about it, rather than only that there is no patch for the pack. The
                // count tells a log reader whether the online list was in use.
                return new Detection(pack, Kind.NOT_RECOGNISED, null, null, "Luminary's patch list ("
                        + (catalog.size() == 1 ? "one pack" : catalog.size() + " packs") + ") doesn't include '"
                        + displayName(pack) + "' yet: refresh the list or request it in the patcher");
            }
            // A pack holding Luminary's files is judged on the whole patch, not refused as soon as one
            // such file is there, so a pack patched by another build or only partly can be patched again.
            PatchCheck held = checkPatch(files, matches);
            if (held.state() == PatchState.CURRENT) {
                return new Detection(pack, Kind.ALREADY_PATCHED, held.pack(), null, "'" + displayName(pack)
                        + "' already holds " + held.file() + ", which only a Luminary patch adds, and the rest of this build's patch");
            }
            if (held.state() == PatchState.STALE) {
                return new Detection(pack, Kind.OLD_PATCH, held.pack(), held.release(), "'" + displayName(pack)
                        + "' holds " + held.file() + ", which only a Luminary patch adds, but not all of this build's patch: "
                        + held.detail());
            }
            // The first manifest that fits wins. Otherwise the one with the most fitting hunks is kept, or
            // of those that tie the first whose required lines are all there, so the player is told which
            // release came closest and where it differs.
            String closest = "";
            PatchCatalog.Pack closestPack = matches.get(0);
            int closestPoints = -1;
            boolean closestHolds = false;
            for (PatchCatalog.Pack p : matches) {
                for (Manifest m : p.versions()) {
                    Fit fit = fit(files, m);
                    if (fit.miss() == null && !m.hunks().isEmpty()) {
                        return new Detection(pack, Kind.SUPPORTED, p, m, m.name());
                    }
                    boolean holds = missingLine(files, m) == null;
                    if (fit.points() > closestPoints || fit.points() == closestPoints && holds && !closestHolds) {
                        closestPoints = fit.points();
                        closestHolds = holds;
                        closestPack = p;
                        closest = m.name() + ", " + fit.points() + " of "
                                + net.luminary.util.Plural.of(m.hunks().size(), "patch point") + " fit, "
                                + (fit.points() == m.hunks().size() ? "but a line the patch needs in " + fit.miss() + " is missing"
                                        : fit.miss() + " differs");
                    }
                }
            }
            return new Detection(pack, Kind.UNSUPPORTED, closestPack, null, closest);
        } catch (IOException | RuntimeException e) {
            return new Detection(pack, Kind.UNREADABLE, null, null, e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /** Any one detect marker is enough (text only that pack has, in a file every release so far has
     *  carried), unless an exclude marker is there too. */
    private static boolean isPack(PackFiles files, PatchCatalog.Pack p) throws IOException {
        return anyMarker(files, p.detect()) && !anyMarker(files, p.exclude());
    }

    private static boolean anyMarker(PackFiles files, List<PatchCatalog.Marker> markers) throws IOException {
        for (PatchCatalog.Marker marker : markers) {
            String text = files.read(marker.file());
            if (text != null && text.contains(marker.text())) return true;
        }
        return false;
    }

    /** The file of the first required line of {@code m} the pack doesn't hold, or null when it holds them all. */
    private static String missingLine(PackFiles files, Manifest m) throws IOException {
        for (Required r : m.requires()) {
            String text = files.read(r.file());
            if (text == null || !text.contains(r.text())) return r.file();
        }
        return null;
    }

    /** Runs a manifest over a pack in memory, the way {@link #patch} does on disk. */
    private static Fit fit(PackFiles files, Manifest m) throws IOException {
        String miss = missingLine(files, m);
        Map<String, String> texts = new HashMap<>();
        int points = 0;
        for (Hunk h : m.hunks()) {
            // Hunks are applied in order to an in-memory copy, so a later hunk on the same file sees
            // the text the earlier ones left, exactly as patch() sees it on disk.
            String text = texts.containsKey(h.file()) ? texts.get(h.file()) : files.read(h.file());
            String find = String.join("\n", h.find());
            if (text != null && countOf(text, find) == 1) {
                points++;
                text = text.replace(find, String.join("\n", h.replace()));
            } else if (miss == null) {
                miss = h.file();
            }
            texts.put(h.file(), text);
        }
        return new Fit(points, miss);
    }

    /** A byte that isn't UTF-8 (a comment added in another encoding) must not stop a pack patching. */
    private static String readText(Path file) throws IOException {
        // Hunks are joined with "\n", so Windows line endings are turned into that before matching.
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** Windows PowerShell's Compress-Archive writes backslashes. */
    private static String entryName(ZipEntry e) {
        return e.getName().replace('\\', '/');
    }

    /** The patch's source in words, for the line a finished patch logs and reports: the built-in patch,
     *  the online patch, the saved copy of the online one, or a test list's, local or from the web. */
    public static String patchSource(String origin) {
        if (origin == null) return "the patch";
        return switch (origin) {
            case "built-in" -> "the built-in patch";
            case "online" -> "the online patch";
            case "saved" -> "the saved copy of the online patch";
            case "local test" -> "the local test patch";
            case "test" -> "the test list's patch";
            default -> "the " + origin + " patch";
        };
    }

    /** Output pack name for a source ("photon_v1.4.zip" gives "photon_v1.4 + Luminary"). */
    public static String outputName(Path source) {
        return displayName(source) + SUFFIX;
    }

    /** The file name without ".zip", as a player would name the pack. */
    public static String displayName(Path source) {
        String base = source.getFileName().toString();
        return base.toLowerCase(Locale.ROOT).endsWith(".zip") ? base.substring(0, base.length() - 4) : base;
    }

    /** Patches {@code source} into a NEW folder in the shaderpacks dir. Never edits the source.
     *  The pack is built beside any earlier patch and only replaces it once every hunk applied,
     *  so a failed patch (a pack the manifest doesn't fit, a source that went missing) leaves
     *  the earlier working pack in place. */
    public static Result patch(Path source, Manifest m) {
        return patch(source, m, shaderpacksDir());
    }

    /** {@link #patch(Path, Manifest)} with the new pack written in {@code dir} instead of the
     *  shaderpacks folder, so a test can patch a pack it built in a folder of its own and check the
     *  result with {@link #checkPatch}. */
    public static Result patch(Path source, Manifest m, Path dir) {
        String outName = outputName(source);
        Path out = dir.resolve(outName);
        Path build = dir.resolve(outName + ".partial");   // never listed: has "+ Luminary"
        List<String> messages = new ArrayList<>();
        try {
            deleteRecursively(build);   // left over if the game closed mid-patch
            if (Files.isDirectory(source)) copyTree(source, build);
            else extractZip(source, build);

            boolean allOk = true;
            // Each hunk is written back before the next is matched, so a later hunk on the same file
            // sees the text the earlier ones left; fit() runs them in the same order in memory. The
            // rest still run after a miss, so the player gets every mismatch in one go.
            for (Hunk h : m.hunks()) {
                Path target = inside(build, h.file());
                if (!Files.isRegularFile(target)) {
                    messages.add("missing file: " + h.file());
                    allOk = false;
                    continue;
                }
                String text = readText(target);
                String find = String.join("\n", h.find());
                int count = countOf(text, find);
                if (count != 1) {
                    messages.add(h.file() + ": anchor matched " + count + "x (pack version mismatch?)");
                    allOk = false;
                    continue;
                }
                Files.writeString(target, text.replace(find, String.join("\n", h.replace())),
                        StandardCharsets.UTF_8);
            }

            for (NewFile f : m.newFiles()) {
                Path target = inside(build, f.path());
                Files.createDirectories(target.getParent());
                if (f.bundled() != null) {
                    try (InputStream in = ShaderPackPatcher.class.getResourceAsStream(RES_ROOT + "/files/" + f.bundled())) {
                        if (in == null) throw new IOException("bundled file missing: " + f.bundled());
                        Files.copy(in, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                } else {
                    Files.writeString(target, f.text(), StandardCharsets.UTF_8);
                }
            }

            if (!allOk) {
                deleteRecursively(build);   // never leave a half-patched pack
                return new Result(false, outName, messages);
            }
            // Swapped in by renaming, so the earlier pack stays whole until the new one is in place.
            // Deleting it first could stop halfway (a file held open, the game closing) and leave the
            // selected pack broken.
            Path old = dir.resolve(outName + ".old");   // never listed: has "+ Luminary"
            deleteRecursively(old);
            if (Files.exists(out)) Files.move(out, old);
            try {
                Files.move(build, out);
            } catch (IOException e) {
                if (!Files.exists(out) && Files.exists(old)) Files.move(old, out);
                throw e;
            }
            try { deleteRecursively(old); } catch (IOException ignored) { }   // a leftover goes next time
            // Names the patch used by where it really came from, so the log tells a built-in patch from
            // a patch list's, and never calls a test list's patch online.
            messages.add("patched " + net.luminary.util.Plural.of(m.hunks().size(), "point") + " for " + m.name()
                    + " with " + patchSource(m.origin()) + " (patch version " + m.generation() + "), added "
                    + net.luminary.util.Plural.of(m.newFiles().size(), "file"));
            return new Result(true, outName, messages);
        } catch (IOException e) {
            try { deleteRecursively(build); } catch (IOException ignored) { }
            messages.add(e.getMessage() == null ? e.toString() : e.getMessage());
            return new Result(false, outName, messages);
        }
    }

    /** A path from a manifest, resolved inside the pack being built. The patch list is checked when
     *  it is read (see PatchListParser); this is the last line against a path leaving the pack. */
    private static Path inside(Path root, String rel) throws IOException {
        if (!PatchListParser.safePath(rel)) throw new IOException("refused path in patch: " + rel);
        Path base = root.toAbsolutePath().normalize();
        Path target = base.resolve(rel).normalize();
        if (!target.startsWith(base)) throw new IOException("refused path in patch: " + rel);
        return target;
    }

    /** How many times {@code find} occurs in {@code text}, overlapping matches included, so an anchor
     *  that could land in two places never counts as one. An empty anchor counts as none. */
    private static int countOf(String text, String find) {
        if (find.isEmpty()) return 0;
        int c = 0;
        for (int i = text.indexOf(find); i >= 0; i = text.indexOf(find, i + 1)) c++;
        return c;
    }

    /** One pack's files by their path inside the pack, from a folder or a zip. */
    interface PackFiles extends Closeable {
        /** True when the pack has a file at {@code rel}, a path from the pack root with "/" between parts. */
        boolean has(String rel);

        /** True when the pack has a shaders folder, the one thing every shader pack has. */
        boolean hasShaders();

        /** The file's text with line endings normalised, or null if the pack doesn't have it. */
        String read(String rel) throws IOException;

        /** The text of every shader file a Luminary patch adds: under a shaders folder, with "luminary" in
         *  its name. In a zip that folder may sit at any depth, as Iris looks for it there. */
        List<String> luminarySources() throws IOException;

        private static boolean isLuminaryFile(String rel) {
            if (!rel.startsWith("shaders/")) return false;
            String name = rel.substring(rel.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
            return name.contains("luminary") && SHADER_FILE.matcher(name).find();
        }

        /** Opens a pack folder or zip. Paths are always relative to the pack root, so a zip's single
         *  wrapper folder is looked through. The caller must close it, which closes the zip. */
        static PackFiles open(Path pack) throws IOException {
            if (Files.isDirectory(pack)) {
                return new PackFiles() {
                    @Override public boolean has(String rel) { return Files.isRegularFile(pack.resolve(rel)); }
                    @Override public boolean hasShaders() { return Files.isDirectory(pack.resolve("shaders")); }
                    @Override public String read(String rel) throws IOException {
                        return has(rel) ? readText(pack.resolve(rel)) : null;
                    }
                    @Override public List<String> luminarySources() throws IOException {
                        if (!hasShaders()) return List.of();
                        List<Path> found;
                        // Links are followed, as Iris follows them.
                        try (var walk = Files.walk(pack.resolve("shaders"), FileVisitOption.FOLLOW_LINKS)) {
                            found = walk.filter(p -> isLuminaryFile(pack.relativize(p).toString().replace('\\', '/'))
                                    && Files.isRegularFile(p)).toList();
                        } catch (java.io.UncheckedIOException e) {
                            throw e.getCause();
                        }
                        List<String> out = new ArrayList<>();
                        for (Path p : found) out.add(readText(p));
                        return out;
                    }
                    @Override public void close() { }
                };
            }
            ZipFile zf = new ZipFile(pack.toFile());
            String prefix = commonWrapper(zf);
            // Indexed once by name (backslashes made slashes), so each lookup below is a map read
            // rather than a walk of the whole zip.
            Map<String, ZipEntry> entries = new HashMap<>();
            boolean shaders = false;
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = entryName(e);
                entries.put(name, e);
                if (name.startsWith(prefix + "shaders/")) shaders = true;
            }
            boolean hasShaders = shaders;
            return new PackFiles() {
                @Override public boolean has(String rel) { return entries.containsKey(prefix + rel); }
                @Override public boolean hasShaders() { return hasShaders; }
                @Override public String read(String rel) throws IOException {
                    ZipEntry e = entries.get(prefix + rel);
                    if (e == null) return null;
                    try (InputStream in = zf.getInputStream(e)) {
                        return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
                    }
                }
                @Override public List<String> luminarySources() throws IOException {
                    List<String> out = new ArrayList<>();
                    for (Map.Entry<String, ZipEntry> e : entries.entrySet()) {
                        String name = e.getKey();
                        int at = name.startsWith("shaders/") ? 0 : name.indexOf("/shaders/") + 1;
                        if ((at == 0 && !name.startsWith("shaders/")) || !isLuminaryFile(name.substring(at))) continue;
                        try (InputStream in = zf.getInputStream(e.getValue())) {
                            out.add(new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n"));
                        }
                    }
                    return out;
                }
                @Override public void close() throws IOException { zf.close(); }
            };
        }
    }

    /** Copies a pack folder into {@code dst}, a build folder that was just cleared, so nothing in it
     *  is overwritten. */
    private static void copyTree(Path src, Path dst) throws IOException {
        try (var walk = Files.walk(src)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path t = dst.resolve(src.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(t);
                else {
                    Files.createDirectories(t.getParent());
                    Files.copy(p, t);
                }
            }
        }
    }

    /** Extracts a zipped pack into {@code dst}. Some packs zip the folder itself ("Photon/shaders/..."),
     *  so a single wrapper folder is stripped and the output is always a pack root holding "shaders/".
     *  Only entries that land inside {@code dst} are written: see {@link #safeEntry}. */
    private static void extractZip(Path zip, Path dst) throws IOException {
        Path base = dst.toAbsolutePath().normalize();
        try (ZipFile zf = new ZipFile(zip.toFile())) {
            String prefix = commonWrapper(zf);
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = entryName(e);
                if (!safeEntry(name)) continue;
                boolean folder = name.endsWith("/");
                if (!prefix.isEmpty() && name.startsWith(prefix)) name = name.substring(prefix.length());
                // Checked again once the wrapper is gone: "Photon//x" becomes "/x".
                if (name.isEmpty() || !safeEntry(name)) continue;
                Path t;
                try {
                    t = base.resolve(name).normalize();
                } catch (InvalidPathException ex) {
                    continue;   // a name this system can't give a file
                }
                if (!t.startsWith(base) || t.equals(base)) continue;
                if (folder) Files.createDirectories(t);
                else {
                    Files.createDirectories(t.getParent());
                    // The build folder was cleared first, so a file already here came from this zip: a
                    // repeated entry, or one differing only in case on Windows. The later one wins.
                    try (InputStream in = zf.getInputStream(e)) {
                        Files.copy(in, t, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
    }

    /** False for a zip entry that could reach outside the pack folder or isn't part of the pack: a
     *  name starting with "/" (which covers "\" and UNC shares once backslashes are slashes), a name
     *  with a colon (a drive letter or a Windows file stream), a ".." part, or the "__MACOSX" folder a
     *  zip made on a Mac carries. extractZip still checks where each entry resolves. */
    private static boolean safeEntry(String name) {
        if (name.startsWith("/") || name.indexOf(':') >= 0 || name.startsWith("__MACOSX/")) return false;
        for (String part : name.split("/")) {
            if (part.equals("..")) return false;
        }
        return true;
    }

    /** The one top-level folder every entry sits under ("Photon/"), or "" when the zip is already a
     *  pack root or has more than one top-level entry. The "__MACOSX" folder doesn't count. */
    private static String commonWrapper(ZipFile zf) {
        Enumeration<? extends ZipEntry> en = zf.entries();
        String prefix = null;
        while (en.hasMoreElements()) {
            String name = entryName(en.nextElement());
            if (name.startsWith("__MACOSX/")) continue;  // a zip made on a Mac carries this beside the pack
            int slash = name.indexOf('/');
            String top = slash < 0 ? "" : name.substring(0, slash + 1);
            if (top.equals("shaders/")) return "";       // already a pack root
            if (prefix == null) prefix = top;
            else if (!prefix.equals(top)) return "";     // multiple top-level entries: no wrapper
        }
        return prefix == null ? "" : prefix;
    }

    /** Deletes a file or folder tree, deepest paths first so each folder is empty when it goes. Does
     *  nothing when {@code p} doesn't exist. */
    private static void deleteRecursively(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (var walk = Files.walk(p)) {
            List<Path> all = new ArrayList<>();
            walk.forEach(all::add);
            all.sort(Comparator.comparingInt((Path x) -> x.getNameCount()).reversed());
            for (Path x : all) Files.delete(x);
        }
    }
}
