package net.luminary.scene;

import com.google.gson.*;
import net.luminary.LuminaryMod;
import net.luminary.io.SafeJsonFile;
import net.luminary.light.LightSerializer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reads and writes {@code world/luminary/scenes.json}: each scene's id, name, active flag, fade-in,
 * time trigger, light ids, the stored look of each light, and its place in the sequence
 * ({@code /luminary scene sequence}). File access goes through {@link SafeJsonFile}, so a damaged
 * file is kept, not saved over.
 *
 * <p>The file is a list of scenes, which an earlier build can still read, and the sequence is kept
 * on them: {@code sequencePosition} is a scene's place in it from 0, and {@code sequenceCurrent}
 * marks the scene it last stepped to. A scene without them is not in the sequence.
 */
public class SceneSerializer {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** What {@link #loadAll(Path)} read: the scenes, the sequence in order, and the index in it of
     *  the scene the sequence last stepped to, -1 before the first step. */
    public record Loaded(List<LuminaryScene> scenes, List<UUID> sequence, int sequenceIndex) {}

    /** The scenes in this world's {@code scenes.json} and its sequence; all empty on a first run. */
    public static Loaded loadAll(MinecraftServer server) {
        return loadAll(scenesFile(server));
    }

    /**
     * The scenes in {@code file} and its sequence. Each scene is read on its own, so one bad scene is
     * left out with a WARN and the rest load. A stored look, or a place in the sequence, that can't be
     * read is left out the same way while its scene still loads. Any of these gets the file a .bak
     * copy before it is next saved over. The places are put in order, so a gap or a repeat, as from
     * editing the file by hand, still gives a sequence with each scene in it once. A file whose scenes
     * have no place gives an empty sequence.
     */
    public static Loaded loadAll(Path file) {
        Map<UUID, Integer> places = new LinkedHashMap<>();
        List<UUID> current = new ArrayList<>();
        List<LuminaryScene> scenes = SafeJsonFile.readList(file, "scenes", "scene", "id", el -> {
            JsonObject obj = el.getAsJsonObject();
            LuminaryScene scene = deserialize(obj, file);
            readSequencePlace(obj, scene, file, places, current);
            return scene;
        });
        List<UUID> sequence = new ArrayList<>(places.keySet());
        sequence.sort(Comparator.comparingInt(places::get));   // a stable sort: a repeated place keeps file order
        int index = -1;
        for (UUID id : current) {
            int i = sequence.indexOf(id);
            if (i >= 0 && (index < 0 || i < index)) index = i;
        }
        return new Loaded(scenes, sequence, index);
    }

    /** Writes this world's {@code scenes.json} from {@code sm}: every scene, and the sequence with
     *  the scene it last stepped to. */
    public static void save(MinecraftServer server, SceneManager sm) {
        save(scenesFile(server), sm.getAll(), sm.getSequence(), sm.getSequenceIndex());
    }

    /** Writes every scene to {@code file}, replacing what is there, with no sequence. A failure is
     *  logged, not thrown. */
    public static void save(Path file, Iterable<LuminaryScene> scenes) {
        save(file, scenes, List.of(), -1);
    }

    /**
     * Writes every scene to {@code file}, replacing what is there. A scene in {@code sequence} gets
     * {@code sequencePosition}, its place from 0, and the one at {@code sequenceIndex} also gets
     * {@code sequenceCurrent}. An earlier build ignores both and still reads the scenes. A failure
     * is logged, not thrown.
     */
    public static void save(Path file, Iterable<LuminaryScene> scenes, List<UUID> sequence, int sequenceIndex) {
        try {
            JsonArray arr = new JsonArray();
            for (LuminaryScene s : scenes) {
                JsonObject obj = serialize(s);
                int place = sequence.indexOf(s.getId());
                if (place >= 0) {
                    obj.addProperty("sequencePosition", place);
                    if (place == sequenceIndex) obj.addProperty("sequenceCurrent", true);
                }
                arr.add(obj);
            }
            SafeJsonFile.save(file, GSON.toJson(arr));
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to save scenes.json", e);
        }
    }

    private static Path scenesFile(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("luminary").resolve("scenes.json");
    }

    private static JsonObject serialize(LuminaryScene s) {
        JsonObject obj = new JsonObject();
        obj.addProperty("id", s.getId().toString());
        obj.addProperty("name", s.getName());
        obj.addProperty("active", s.isActive());
        obj.addProperty("fadeInTicks", s.getFadeInTicks());
        obj.addProperty("timeTriggerTick", s.getTimeTriggerTick());
        JsonArray lightIds = new JsonArray();
        for (UUID id : s.getLightIds()) lightIds.add(id.toString());
        obj.add("lightIds", lightIds);
        obj.add("looks", writeLooks(s));
        return obj;
    }

    /** Each member's stored look as a light object, keyed by light id. Export and templates use it too. */
    public static JsonObject writeLooks(LuminaryScene s) {
        JsonObject looks = new JsonObject();
        s.getLooksView().forEach((id, look) -> looks.add(id.toString(), LightSerializer.serialize(look)));
        return looks;
    }

    /** Reads {@link #writeLooks} back onto a scene's members; a look that can't be read is skipped
     *  with a WARN, and that light comes back as a member with no look. */
    public static void readLooks(JsonObject obj, LuminaryScene scene) {
        readLooks(obj, scene, null);
    }

    /**
     * As {@link #readLooks(JsonObject, LuminaryScene)}, for a look read from the save file
     * {@code file}: one that is skipped goes through {@link SafeJsonFile#skipped}, so the next save
     * keeps a .bak copy of the file it can still be recovered from. A null file only logs the WARN.
     */
    public static void readLooks(JsonObject obj, LuminaryScene scene, Path file) {
        if (!obj.has("looks") || !obj.get("looks").isJsonObject()) return;
        for (var e : obj.getAsJsonObject("looks").entrySet()) {
            try {
                UUID id = UUID.fromString(e.getKey());
                if (scene.getLightIds().contains(id) && e.getValue().isJsonObject()) {
                    scene.setLook(id, LightSerializer.deserialize(e.getValue().getAsJsonObject()));
                }
            } catch (Exception ex) {
                if (file != null) SafeJsonFile.skipped(file, "look " + e.getKey() + " of scene '" + scene.getName() + "'", ex);
                else LuminaryMod.LOGGER.warn("Scene '{}': skipped a stored look that could not be read ({})", scene.getName(), ex.toString());
            }
        }
    }

    private static LuminaryScene deserialize(JsonObject obj, Path file) {
        UUID id = UUID.fromString(obj.get("id").getAsString());
        String name = obj.get("name").getAsString();
        LuminaryScene scene = new LuminaryScene(id, name);
        scene.setActive(obj.has("active") && obj.get("active").getAsBoolean());
        if (obj.has("fadeInTicks")) scene.setFadeInTicks(obj.get("fadeInTicks").getAsInt());
        if (obj.has("timeTriggerTick")) scene.setTimeTriggerTick(obj.get("timeTriggerTick").getAsInt());
        if (obj.has("lightIds")) {
            for (JsonElement el : obj.getAsJsonArray("lightIds")) {
                scene.addLight(UUID.fromString(el.getAsString()));
            }
        }
        readLooks(obj, scene, file);
        return scene;
    }

    /** Notes the scene's place in the sequence, and whether it is the current one, when the file
     *  gives a place. A place that can't be read, or is below 0, is left out with a WARN and the
     *  scene is not put in the sequence. */
    private static void readSequencePlace(JsonObject obj, LuminaryScene scene, Path file,
                                          Map<UUID, Integer> places, List<UUID> current) {
        if (!obj.has("sequencePosition")) return;
        try {
            int place = obj.get("sequencePosition").getAsInt();
            if (place < 0) throw new IllegalArgumentException("a place below 0");
            boolean isCurrent = obj.has("sequenceCurrent") && obj.get("sequenceCurrent").getAsBoolean();
            places.put(scene.getId(), place);
            if (isCurrent) current.add(scene.getId());
        } catch (Exception e) {
            SafeJsonFile.skipped(file, "sequence place of scene '" + scene.getName() + "'", e);
        }
    }
}
