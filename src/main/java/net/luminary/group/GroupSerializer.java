package net.luminary.group;

import com.google.gson.*;
import net.luminary.LuminaryMod;
import net.luminary.io.SafeJsonFile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import java.nio.file.Path;
import java.util.*;

/**
 * Reads and writes {@code world/luminary/groups.json}: group tints, parent links, exclusive sets and
 * the level each light a group switched off goes back to, keyed by light id. Group membership is not
 * here, as it is saved on each light. File access goes through
 * {@link SafeJsonFile}, so a damaged file is kept, not saved over.
 */
public class GroupSerializer {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Reads one entry of a section, throwing when it is malformed. */
    private interface EntryReader {
        void read(String key, JsonElement value);
    }

    /**
     * Loads this world's {@code groups.json} into {@code gm} without marking it dirty or syncing; a
     * missing file adds nothing.
     */
    public static void load(MinecraftServer server, LightGroupManager gm) {
        load(groupsFile(server), gm);
    }

    /** Each tint, parent, exclusive set and saved level is read on its own, so a bad one is left out
     *  with a WARN. A saved level for a light that is not loaded is dropped, so call this after the
     *  lights are loaded. */
    public static void load(Path file, LightGroupManager gm) {
        JsonObject root = SafeJsonFile.readObject(file, "groups");
        if (root == null) return;

        // A file from an older build can hold a group called none or -. Both words mean no group, so
        // their tints, parent links and exclusive set places are left out: a child under one becomes a
        // top-level group. Each such name is logged once, however many entries name it.
        Set<String> logged = new HashSet<>();
        eachEntry(file, root, "tints", (key, value) -> {
            if (droppedNoGroup(key, logged)) return;
            JsonArray arr = value.getAsJsonArray();
            gm.setTintQuiet(key, arr.get(0).getAsFloat(), arr.get(1).getAsFloat(), arr.get(2).getAsFloat());
        });

        eachEntry(file, root, "parents", (key, value) -> {
            if (droppedNoGroup(key, logged) || droppedNoGroup(value.getAsString(), logged)) return;
            gm.setParentQuiet(key, value.getAsString());
        });

        eachEntry(file, root, "exclusiveSets", (key, value) -> {
            Set<String> members = new LinkedHashSet<>();
            boolean dropped = false;
            for (JsonElement g : value.getAsJsonArray()) {
                if (droppedNoGroup(g.getAsString(), logged)) dropped = true;
                else members.add(g.getAsString());
            }
            // A set that held only groups that mean no group would be left empty, so it goes too.
            // A set saved empty stays: a player can make one and fill it later.
            if (dropped && members.isEmpty()) {
                net.luminary.LuminaryMod.LOGGER.info("Luminary: left out the exclusive set '{}', which held only groups that now mean no group", key);
                return;
            }
            gm.loadExclusiveSet(key, members);
        });

        // A light that is not loaded was deleted, or was not persistent: its level has nothing to restore.
        net.luminary.light.LightManager lm = net.luminary.light.LightManager.get();
        eachEntry(file, root, "savedLevels", (key, value) -> {
            UUID id = UUID.fromString(key);
            if (lm != null && lm.getLight(id).isEmpty()) return;
            gm.setSavedBrightnessQuiet(id, value.getAsFloat());
        });
    }

    /** True when a saved group entry names none or -, which both mean no group. The first entry for
     *  each such name, in any case, logs one line; {@code logged} holds the names logged so far. */
    private static boolean droppedNoGroup(String group, Set<String> logged) {
        if (!net.luminary.light.LightNames.meansNoGroup(group)) return false;
        if (logged.add(group.toLowerCase(Locale.ROOT))) {
            net.luminary.LuminaryMod.LOGGER.info("Luminary: left out saved group data for '{}', which now means no group", group);
        }
        return true;
    }

    private static void eachEntry(Path file, JsonObject root, String section, EntryReader reader) {
        if (!root.has(section)) return;
        if (!root.get(section).isJsonObject()) {
            SafeJsonFile.skipped(file, "section " + section, new IllegalStateException("not a JSON object"));
            return;
        }
        for (Map.Entry<String, JsonElement> e : root.getAsJsonObject(section).entrySet()) {
            try {
                reader.read(e.getKey(), e.getValue());
            } catch (Exception ex) {
                SafeJsonFile.skipped(file, section + " entry " + e.getKey(), ex);
            }
        }
    }

    /** Writes this world's {@code groups.json}; see {@link #save(Path, LightGroupManager)}. */
    public static void save(MinecraftServer server, LightGroupManager gm) {
        save(groupsFile(server), gm);
    }

    /**
     * Writes {@code gm}'s tints, parents, exclusive sets and saved levels to {@code file}, replacing
     * what is there, then clears its dirty flag even when the write failed. A failure is logged, not
     * thrown.
     */
    public static void save(Path file, LightGroupManager gm) {
        try {
            JsonObject root = new JsonObject();

            JsonObject tints = new JsonObject();
            for (Map.Entry<String, float[]> e : gm.getAllTints().entrySet()) {
                JsonArray arr = new JsonArray();
                arr.add(e.getValue()[0]); arr.add(e.getValue()[1]); arr.add(e.getValue()[2]);
                tints.add(e.getKey(), arr);
            }
            root.add("tints", tints);

            JsonObject parents = new JsonObject();
            for (Map.Entry<String, String> e : gm.getAllParents().entrySet())
                parents.addProperty(e.getKey(), e.getValue());
            root.add("parents", parents);

            JsonObject xsets = new JsonObject();
            for (Map.Entry<String, Set<String>> e : gm.getAllExclusiveSets().entrySet()) {
                JsonArray arr = new JsonArray();
                for (String g : e.getValue()) arr.add(g);
                xsets.add(e.getKey(), arr);
            }
            root.add("exclusiveSets", xsets);

            // The level each light a group switched off goes back to, for lights that still exist.
            net.luminary.light.LightManager lm = net.luminary.light.LightManager.get();
            JsonObject levels = new JsonObject();
            for (Map.Entry<UUID, Float> e : gm.getAllSavedBrightnesses().entrySet()) {
                if (!Float.isFinite(e.getValue())) continue;
                if (lm != null && lm.getLight(e.getKey()).isEmpty()) continue;
                levels.addProperty(e.getKey().toString(), e.getValue());
            }
            root.add("savedLevels", levels);

            SafeJsonFile.save(file, GSON.toJson(root));
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to save groups.json", e);
        }
        gm.clearDirty();
    }

    private static Path groupsFile(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("luminary/groups.json");
    }
}
