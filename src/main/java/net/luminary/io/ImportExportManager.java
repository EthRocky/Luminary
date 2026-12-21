package net.luminary.io;

import com.google.gson.*;
import net.luminary.LuminaryMod;
import net.luminary.light.LightManager;
import net.luminary.light.LightSerializer;
import net.luminary.light.LuminaryLight;
import net.luminary.scene.LuminaryScene;
import net.luminary.scene.SceneManager;
import net.luminary.scene.SceneSerializer;
import net.luminary.util.Plural;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Export and import of whole light setups, single lights and scene templates. Files live in
 * {@code world/luminary/exports/}; a trailing {@code .json} on a name is optional, and other
 * characters than letters, digits, '_' and '-' become '_'. The clipboard forms carry the same JSON
 * as Base64 text. Each light keeps the dimension the file names for it; a file from an older build
 * names none, and its lights go to the overworld. Server thread only.
 */
public class ImportExportManager {

    private static final Gson GSON         = new GsonBuilder().setPrettyPrinting().create();
    private static final Gson GSON_COMPACT = new Gson();

    /**
     * Writes every light, persistent or not, and every scene with its stored looks to
     * {@code exports/<name>.json}, replacing a file of that name. False, with the error logged, when
     * the write fails, and false when no server is running.
     */
    public static boolean export(MinecraftServer server, String filename) {
        LightManager lm = LightManager.get();
        SceneManager sm = SceneManager.get();
        if (lm == null) return false;

        Path file = exportsDir(server).resolve(baseName(filename) + ".json");
        try {
            Files.createDirectories(file.getParent());

            JsonObject root = new JsonObject();

            // Lights
            JsonArray lightsArr = new JsonArray();
            for (LuminaryLight l : lm.getAllLights()) lightsArr.add(LightSerializer.serialize(l));
            root.add("lights", lightsArr);

            // Scenes
            JsonArray scenesArr = new JsonArray();
            if (sm != null) {
                for (LuminaryScene s : sm.getAll()) scenesArr.add(serializeScene(s));
            }
            root.add("scenes", scenesArr);

            write(file, root);
            return true;
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to export to {}", filename, e);
            return false;
        }
    }

    /**
     * Reads {@code exports/<name>.json} into this world. Each light is added and synced, and saved if
     * it is persistent. A light whose id matches one here replaces it and keeps its name, unless the
     * one here is locked, which is kept as it is and counted. Otherwise a light whose name a different
     * light has is renamed {@code name_imported_N}. Scenes are matched by name: a new name creates the
     * scene with its lights, their stored looks, its fade-in, time trigger and active flag (the
     * lights are not changed by that flag); a name already here keeps that scene as it is and is
     * counted. Each imported light lists the scenes here that hold it, not the ids the file gives. An
     * imported light keeps its link only when its partner is here afterwards and links back, and a
     * light here linked to an imported one that doesn't link back loses its link, so no link goes
     * one way. The caller sends the scene list to players. Every light and scene is read before
     * anything changes, so one that can't be read ends the import with an error and nothing changed.
     */
    public static ImportResult importFile(MinecraftServer server, String filename) {
        if (LightManager.get() == null) return new ImportResult(0, 0, "Light manager not ready.");
        Path file = exportsDir(server).resolve(baseName(filename) + ".json");
        if (!Files.exists(file)) return new ImportResult(0, 0, "File not found: " + baseName(filename) + ".json");
        try (Reader reader = Files.newBufferedReader(file)) {
            return importFromJson(JsonParser.parseReader(reader).getAsJsonObject());
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to import from {}", filename, e);
            return new ImportResult(0, 0, "Parse error: " + firstLine(e));
        }
    }

    /**
     * Writes one light, found by name ignoring case, to {@code exports/<name>.json} in the same form
     * as {@link #export} with no scenes, so {@link #importFile} reads it. False when there is no such
     * light or the write fails.
     */
    public static boolean exportLight(MinecraftServer server, String lightName, String filename) {
        LightManager lm = LightManager.get();
        if (lm == null) return false;
        Optional<LuminaryLight> opt = lightByName(lm, lightName);
        if (opt.isEmpty()) return false;
        Path file = exportsDir(server).resolve(baseName(filename) + ".json");
        try {
            Files.createDirectories(file.getParent());
            write(file, singleLightJson(opt.get()));
            return true;
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to export light {}", lightName, e);
            return false;
        }
    }

    /** What {@link #export} would write, as Base64 text of compact JSON; null with no server running. */
    public static String exportToClipboardString(MinecraftServer server) {
        LightManager lm = LightManager.get();
        SceneManager sm = SceneManager.get();
        if (lm == null) return null;
        JsonObject root = new JsonObject();
        JsonArray lights = new JsonArray();
        for (LuminaryLight l : lm.getAllLights()) lights.add(LightSerializer.serialize(l));
        root.add("lights", lights);
        JsonArray scenes = new JsonArray();
        if (sm != null) for (LuminaryScene s : sm.getAll()) scenes.add(serializeScene(s));
        root.add("scenes", scenes);
        return toBase64(root);
    }

    /**
     * What {@link #exportLight} would write, as Base64 text of compact JSON; null when there is no
     * such light or no server running.
     */
    public static String exportLightToClipboardString(MinecraftServer server, String lightName) {
        LightManager lm = LightManager.get();
        if (lm == null) return null;
        Optional<LuminaryLight> opt = lightByName(lm, lightName);
        return opt.map(l -> toBase64(singleLightJson(l))).orElse(null);
    }


    /**
     * Writes one scene, found by name ignoring case, as a template to
     * {@code exports/<name>.lscene.json}: its name, fade-in, time trigger, its lights in full and
     * their stored looks. False when there is no such scene or the write fails.
     */
    public static boolean exportSceneTemplate(MinecraftServer server, String sceneName, String filename) {
        SceneManager sm = SceneManager.get();
        LightManager lm = LightManager.get();
        if (sm == null || lm == null) return false;
        LuminaryScene scene = sm.findByName(sceneName).orElse(null);
        if (scene == null) return false;

        Path file = exportsDir(server).resolve(templateBase(filename) + ".lscene.json");
        try {
            Files.createDirectories(file.getParent());
            JsonObject root = new JsonObject();
            root.addProperty("templateVersion", 1);
            root.addProperty("sceneName", scene.getName());
            root.addProperty("fadeInTicks", scene.getFadeInTicks());
            root.addProperty("timeTriggerTick", scene.getTimeTriggerTick());
            JsonArray lights = new JsonArray();
            for (UUID lightId : scene.getLightIds()) {
                lm.getLight(lightId).ifPresent(l -> lights.add(LightSerializer.serialize(l)));
            }
            root.add("lights", lights);
            root.add("looks", SceneSerializer.writeLooks(scene));
            write(file, root);
            return true;
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to export scene template '{}'", sceneName, e);
            return false;
        }
    }

    /**
     * What {@link #importSceneTemplate} did: how many lights it added and the new scene's name, or
     * an error message. {@code error} is null on success; on failure the scene name is null.
     */
    public record TemplateImportResult(int lightsImported, String sceneName, String error) {}

    /**
     * Makes a new scene from {@code exports/<name>.lscene.json}, called {@code overrideName}
     * (trimmed) when that is not blank, else the template's own name, with {@code _2}, {@code _3}
     * and so on added while the name is taken. An {@code overrideName} that breaks the name rule
     * ({@link net.luminary.light.LightNames}) is an error with nothing made; the template's own name
     * is used as it is, as older files can hold any. Every light comes in as a new persistent light
     * with a fresh id, renamed {@code name_imported_N} if its name is taken, in the dimension the
     * template saved (the overworld for a template with none), and joins the scene with
     * the template's look for it. Links are not kept, as every light gets a new id. The scene starts
     * inactive and the caller sends the scene list to
     * players. Every light is read before anything changes, so one that can't be read ends the
     * import with an error and no scene or light made.
     */
    public static TemplateImportResult importSceneTemplate(MinecraftServer server, String filename, String overrideName) {
        SceneManager sm = SceneManager.get();
        LightManager lm = LightManager.get();
        if (sm == null || lm == null) return new TemplateImportResult(0, null, "Managers not ready.");

        Path file = exportsDir(server).resolve(templateBase(filename) + ".lscene.json");
        if (!Files.exists(file)) return new TemplateImportResult(0, null, "File not found: " + templateBase(filename) + ".lscene.json");

        // A name the player gives must keep the rule every other scene and light name keeps. The
        // file's own name is taken as it is, as an older template can hold one with spaces.
        boolean given = overrideName != null && !overrideName.isBlank();
        if (given) {
            String problem = net.luminary.light.LightNames.problem(overrideName.trim());
            if (problem != null) return new TemplateImportResult(0, null, problem);
        }

        LightSerializer.beginNoGroupNotes();   // one log line per group named none or -
        try (Reader reader = Files.newBufferedReader(file)) {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            String baseName = given ? overrideName.trim() : root.get("sceneName").getAsString();
            int fadeInTicks = root.has("fadeInTicks") ? root.get("fadeInTicks").getAsInt() : 0;
            int timeTriggerTick = root.has("timeTriggerTick") ? root.get("timeTriggerTick").getAsInt() : -1;

            // Every light is read before anything changes, so a bad one leaves no half-made scene.
            List<LuminaryLight> parsed = new ArrayList<>();
            if (root.has("lights")) {
                JsonArray arr = root.getAsJsonArray("lights");
                for (int i = 0; i < arr.size(); i++) {
                    try {
                        parsed.add(LightSerializer.deserialize(arr.get(i).getAsJsonObject()));
                    } catch (Exception e) {
                        return new TemplateImportResult(0, null, unreadable("light", i, e));
                    }
                }
            }

            // Auto-suffix if scene name already taken. A name the player gave is shortened to make
            // room for the suffix, so the result still keeps the length rule.
            String newName = baseName;
            int n = 2;
            while (sm.findByName(newName).isPresent()) {
                String suffix = "_" + n++;
                String head = given && baseName.length() + suffix.length() > net.luminary.light.LightNames.MAX_LENGTH
                        ? baseName.substring(0, net.luminary.light.LightNames.MAX_LENGTH - suffix.length())
                        : baseName;
                newName = head + suffix;
            }

            LuminaryScene newScene = sm.create(newName);
            newScene.setFadeInTicks(fadeInTicks);
            newScene.setTimeTriggerTick(timeTriggerTick);

            int imported = 0;
            JsonObject looks = root.has("looks") && root.get("looks").isJsonObject() ? root.getAsJsonObject("looks") : new JsonObject();
            for (LuminaryLight light : parsed) {
                String oldId = light.getId().toString();
                // A fresh id, so it can't collide with a light already here
                LuminaryLight fresh = new LuminaryLight(UUID.randomUUID(), light.getName(), light.getPosition());
                fresh.copyPropertiesFrom(light);   // everything: falloff, timeline, tags, shadows, gobo...
                // The dimension the template saved, set before the light is sent; an older template
                // with none gives the overworld.
                fresh.setDimension(light.getDimension());
                fresh.setPersistent(true);
                // Auto-rename if name taken
                String lightBase = fresh.getName();
                int ln = 2;
                while (lm.getLightByName(fresh.getName()).isPresent())
                    fresh.setName(lightBase + "_imported_" + ln++);
                fresh.getSceneIds().add(newScene.getId());   // the light lists its scene, as scene addlight keeps both sides
                lm.addLight(fresh);
                sm.addLight(newScene, fresh.getId());   // stores the new light's look
                if (looks.has(oldId) && looks.get(oldId).isJsonObject()) {
                    // The template's own look, moved to the new light's id.
                    try {
                        LuminaryLight look = LightSerializer.deserialize(looks.getAsJsonObject(oldId));
                        LuminaryLight moved = new LuminaryLight(fresh.getId(), fresh.getName(), look.getPosition());
                        moved.copyPropertiesFrom(look);
                        moved.setDimension(look.getDimension());
                        moved.setDirection(look.getDirection());
                        newScene.setLook(fresh.getId(), moved);
                    } catch (Exception ex) {
                        LuminaryMod.LOGGER.warn("Scene template '{}': skipped a stored look ({})", filename, ex.toString());
                    }
                }
                imported++;
            }
            return new TemplateImportResult(imported, newName, null);
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to import scene template '{}'", filename, e);
            return new TemplateImportResult(0, null, "Parse error: " + firstLine(e));
        } finally {
            LightSerializer.endNoGroupNotes();
        }
    }

    /**
     * Imports what {@link #exportToClipboardString} or {@link #exportLightToClipboardString} gave,
     * with the same rules as {@link #importFile}. Text that is not valid Base64 JSON gives an error.
     */
    public static ImportResult importFromString(MinecraftServer server, String base64) {
        try {
            String json = new String(Base64.getDecoder().decode(base64.trim()), StandardCharsets.UTF_8);
            return importFromJson(JsonParser.parseString(json).getAsJsonObject());
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to import from clipboard string", e);
            return new ImportResult(0, 0, "Invalid string: " + firstLine(e));
        }
    }

    /** Reads and applies an import, with one log line per group named none or - in it, however many
     *  lights and stored looks name it. */
    private static ImportResult importFromJson(JsonObject root) {
        LightSerializer.beginNoGroupNotes();
        try {
            return applyImport(root);
        } finally {
            LightSerializer.endNoGroupNotes();
        }
    }

    private static ImportResult applyImport(JsonObject root) {
        LightManager lm = LightManager.get();
        SceneManager sm = SceneManager.get();
        if (lm == null) return new ImportResult(0, 0, "Light manager not ready.");
        int lightsImported = 0, scenesImported = 0, scenesKept = 0, lockedKept = 0;

        // Everything is read before anything changes, so a file with one bad entry changes nothing.
        List<LuminaryLight> parsedLights = new ArrayList<>();
        if (root.has("lights")) {
            JsonArray arr = root.getAsJsonArray("lights");
            for (int i = 0; i < arr.size(); i++) {
                try {
                    parsedLights.add(LightSerializer.deserialize(arr.get(i).getAsJsonObject()));
                } catch (Exception e) {
                    return new ImportResult(0, 0, unreadable("light", i, e));
                }
            }
        }
        List<LuminaryScene> parsedScenes = new ArrayList<>();
        if (sm != null && root.has("scenes")) {
            JsonArray arr = root.getAsJsonArray("scenes");
            for (int i = 0; i < arr.size(); i++) {
                try {
                    parsedScenes.add(deserializeScene(arr.get(i).getAsJsonObject()));
                } catch (Exception e) {
                    return new ImportResult(0, 0, unreadable("scene", i, e));
                }
            }
        }

        // A locked light is left as it is, as every change to many lights leaves it.
        List<LuminaryLight> incoming = new ArrayList<>();
        for (LuminaryLight light : parsedLights) {
            Optional<LuminaryLight> existing = lm.getLight(light.getId());
            if (existing.isPresent() && existing.get().isLocked()) lockedKept++;
            else incoming.add(light);
        }
        List<LuminaryLight> unlinked = keepMutualLinks(lm, incoming);

        for (LuminaryLight light : incoming) {
            String baseName = light.getName();
            // A light with the same id is the same light: it is replaced in place and keeps its
            // name. Only a different light already using the name forces a rename.
            if (nameTakenByOther(lm, baseName, light.getId())) {
                int n = 1;
                String candidate;
                do { candidate = baseName + "_imported_" + n++; }
                while (nameTakenByOther(lm, candidate, light.getId()));
                light.setName(candidate);
            }
            // The file's scene ids belong to the world it came from; list the scenes here that hold it.
            light.getSceneIds().clear();
            if (sm != null) {
                for (LuminaryScene s : sm.getAll()) {
                    if (s.getLightIds().contains(light.getId())) light.getSceneIds().add(s.getId());
                }
            }
            lm.addLight(light);
            lightsImported++;
        }
        // Lights already here that pointed at an imported light which no longer points back.
        for (LuminaryLight l : unlinked) {
            l.setLinkedLightId(null);
            lm.markUpdated(l);
        }
        Set<LuminaryLight> joined = new LinkedHashSet<>();
        for (LuminaryScene scene : parsedScenes) {
            if (sm.findByName(scene.getName()).isEmpty()) {
                LuminaryScene created = sm.create(scene.getName());
                created.setFadeInTicks(scene.getFadeInTicks());
                created.setTimeTriggerTick(scene.getTimeTriggerTick());
                for (UUID id : scene.getLightIds()) {
                    sm.addLight(created, id);   // stores the imported light's look now
                    if (scene.getLook(id) != null) created.setLook(id, scene.getLook(id));   // the file's own, when it has one
                    // The light lists the new scene too, as scene addlight keeps both sides.
                    lm.getLight(id).ifPresent(l -> {
                        if (!l.getSceneIds().contains(created.getId())) {
                            l.getSceneIds().add(created.getId());
                            joined.add(l);
                        }
                    });
                }
                if (scene.isActive()) sm.activate(created);
                scenesImported++;
            } else {
                scenesKept++;
            }
        }
        for (LuminaryLight l : joined) lm.markUpdated(l);
        return new ImportResult(lightsImported, scenesImported, scenesKept, lockedKept, null);
    }

    /**
     * Keeps a link on an imported light only when its partner will be here after the import (in
     * the file or already in this world) and links back; any other link, a light linked to itself
     * included, is cleared on the imported light before it is added. Returns the lights already here,
     * not replaced by the import, that link to an imported light which won't link back to them: the
     * caller clears those once the import is in. Changes nothing in the manager.
     */
    private static List<LuminaryLight> keepMutualLinks(LightManager lm, List<LuminaryLight> incoming) {
        Map<UUID, LuminaryLight> after = new HashMap<>();
        for (LuminaryLight l : lm.getAllLights()) after.put(l.getId(), l);
        Set<UUID> incomingIds = new HashSet<>();
        for (LuminaryLight l : incoming) {
            after.put(l.getId(), l);
            incomingIds.add(l.getId());
        }
        for (LuminaryLight l : incoming) {
            UUID partnerId = l.getLinkedLightId();
            if (partnerId == null) continue;
            LuminaryLight partner = after.get(partnerId);
            if (partnerId.equals(l.getId()) || partner == null || !l.getId().equals(partner.getLinkedLightId())) {
                l.setLinkedLightId(null);
            }
        }
        List<LuminaryLight> stale = new ArrayList<>();
        for (LuminaryLight l : lm.getAllLights()) {
            UUID partnerId = l.getLinkedLightId();
            if (partnerId == null || incomingIds.contains(l.getId()) || !incomingIds.contains(partnerId)) continue;
            if (!l.getId().equals(after.get(partnerId).getLinkedLightId())) stale.add(l);
        }
        return stale;
    }

    /** The error for an entry of an import that can't be read; nothing has been changed by then. */
    private static String unreadable(String what, int index, Exception e) {
        LuminaryMod.LOGGER.error("Import: {} {} in the file could not be read", what, index + 1, e);
        return "Parse error in " + what + " " + (index + 1) + " of the file: " + firstLine(e) + ". Nothing was imported.";
    }

    /**
     * The first line of {@code e}'s message for chat, or its class name when it has none. From 1.21.4
     * the game's Gson adds a second line to a malformed-file message, a link to its troubleshooting
     * page, which would reach chat as a line break. The server log keeps the whole exception.
     */
    private static String firstLine(Exception e) {
        String msg = e.getMessage();
        return msg == null || msg.isBlank() ? e.getClass().getSimpleName() : msg.split("\\R", 2)[0];
    }

    private static boolean nameTakenByOther(LightManager lm, String name, UUID id) {
        for (LuminaryLight l : lm.getAllLights()) {
            if (l.getName().equalsIgnoreCase(name) && !l.getId().equals(id)) return true;
        }
        return false;
    }

    private static JsonObject singleLightJson(LuminaryLight l) {
        JsonObject root = new JsonObject();
        JsonArray arr = new JsonArray();
        arr.add(LightSerializer.serialize(l));
        root.add("lights", arr);
        root.add("scenes", new JsonArray());
        return root;
    }

    private static String toBase64(JsonObject obj) {
        return Base64.getEncoder().encodeToString(
                GSON_COMPACT.toJson(obj).getBytes(StandardCharsets.UTF_8));
    }

    private static Optional<LuminaryLight> lightByName(LightManager lm, String name) {
        return lm.getAllLights().stream()
                .filter(l -> l.getName().equalsIgnoreCase(name))
                .findFirst();
    }


    /** The folder exports are written to and imports read from: {@code world/luminary/exports}. */
    public static Path exportsDir(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("luminary").resolve("exports");
    }

    /**
     * Writes what {@link #exportToClipboardString} or {@link #exportLightToClipboardString} gave to
     * {@code dir/<name>.json} as the export it holds, the same JSON {@link #export} writes, so
     * {@link #importFile} reads it. For a client whose clipboard refused an export. False, with the
     * error logged, when the text is not Base64 JSON or the write fails. Unlike the rest of this class
     * it is safe on any thread, as it touches nothing but that file.
     */
    public static boolean writeClipboardString(Path dir, String name, String base64) {
        try {
            String json = new String(Base64.getDecoder().decode(base64.trim()), StandardCharsets.UTF_8);
            JsonElement root = JsonParser.parseString(json);
            Files.createDirectories(dir);
            write(dir.resolve(baseName(name) + ".json"), root);
            return true;
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to save a clipboard export to {}", dir.resolve(name + ".json"), e);
            return false;
        }
    }

    /** Writes an export as pretty-printed UTF-8 JSON in place of {@code file}, through a temp file
     *  moved over it (see {@link SafeJsonFile#replace}), so a crash part way through leaves the old
     *  export or the new one, never half of one. */
    private static void write(Path file, JsonElement json) throws IOException {
        SafeJsonFile.replace(file, GSON.toJson(json).getBytes(StandardCharsets.UTF_8));
    }

    /** "show" and "show.json" both mean exports/show.json; anything else odd becomes an underscore. */
    public static String baseName(String filename) {
        return sanitize(filename.replaceFirst("(?i)\\.json$", ""));
    }

    /** "show", "show.json" and "show.lscene.json" all mean exports/show.lscene.json. */
    public static String templateBase(String filename) {
        return sanitize(filename.replaceFirst("(?i)(\\.lscene)?\\.json$", ""));
    }

    private static String sanitize(String name) {
        return name.replaceAll("[^a-zA-Z0-9_\\-]", "_");
    }

    private static JsonObject serializeScene(LuminaryScene s) {
        JsonObject obj = new JsonObject();
        obj.addProperty("id", s.getId().toString());
        obj.addProperty("name", s.getName());
        obj.addProperty("active", s.isActive());
        obj.addProperty("fadeInTicks", s.getFadeInTicks());
        obj.addProperty("timeTriggerTick", s.getTimeTriggerTick());
        JsonArray ids = new JsonArray();
        for (UUID id : s.getLightIds()) ids.add(id.toString());
        obj.add("lightIds", ids);
        obj.add("looks", SceneSerializer.writeLooks(s));
        return obj;
    }

    private static LuminaryScene deserializeScene(JsonObject obj) {
        UUID id = UUID.fromString(obj.get("id").getAsString());
        String name = obj.get("name").getAsString();
        LuminaryScene scene = new LuminaryScene(id, name);
        scene.setActive(obj.has("active") && obj.get("active").getAsBoolean());
        // Older exports have neither: no fade-in and no time trigger.
        if (obj.has("fadeInTicks")) scene.setFadeInTicks(obj.get("fadeInTicks").getAsInt());
        if (obj.has("timeTriggerTick")) scene.setTimeTriggerTick(obj.get("timeTriggerTick").getAsInt());
        if (obj.has("lightIds")) {
            for (JsonElement el : obj.getAsJsonArray("lightIds")) {
                scene.addLight(UUID.fromString(el.getAsString()));
            }
        }
        SceneSerializer.readLooks(obj, scene);
        return scene;
    }

    /**
     * What an import did: lights added or replaced, scenes created, scenes kept because their name
     * was taken, and locked lights kept. {@code error} is a message for the player, null on success.
     */
    public record ImportResult(int lights, int scenes, int scenesKept, int lockedKept, String error) {
        /** A result with nothing kept, used for errors. */
        public ImportResult(int lights, int scenes, String error) { this(lights, scenes, 0, 0, error); }
        /** True when the import finished without an error. */
        public boolean success() { return error == null; }
        /** Scenes are matched by name and never overwritten, so say when some were left alone. */
        public String scenesKeptNote() {
            return scenesKept == 0 ? "" : " (" + Plural.of(scenesKept, "scene") + " with the same name "
                    + Plural.word(scenesKept, "was", "were") + " already here and " + Plural.word(scenesKept, "was", "were")
                    + " kept as " + Plural.word(scenesKept, "it is", "they are") + ")";
        }
        /** A light in the file whose id belongs to a locked light here is not imported over it. */
        public String lockedKeptNote() {
            return lockedKept == 0 ? "" : " (" + Plural.of(lockedKept, "locked light") + " "
                    + Plural.word(lockedKept, "was", "were") + " already here and " + Plural.word(lockedKept, "was", "were")
                    + " kept as " + Plural.word(lockedKept, "it is", "they are") + ")";
        }
    }
}
