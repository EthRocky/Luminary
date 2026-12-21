package net.luminary.preset;

import com.google.gson.*;
import net.luminary.LuminaryMod;
import net.luminary.io.SafeJsonFile;
import net.luminary.light.LuminaryLight;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import java.nio.file.Path;
import java.util.*;

/**
 * The server's named light presets, shared by the whole world and saved in
 * {@code world/luminary/presets.json}. Names are case-sensitive and matched exactly. Nothing here
 * syncs: callers send {@code LuminaryPackets.sendSyncPresets} after a change.
 *
 * <p>One instance per running server: {@code LuminaryMod.onServerStarted} creates it with
 * {@link #init} and loads it, and {@code LuminaryMod.onServerStopping} saves it and calls
 * {@link #clear}. {@link #get} is null with no server running. Changes set the dirty flag, and
 * {@code LuminaryMod}'s server tick saves within about ten seconds. Not thread-safe: server thread
 * only.
 */
public class PresetManager {

    private static PresetManager instance;
    /** Special float values are allowed, so a preset holding a NaN still saves along with the rest. */
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();
    /** Copies a preset for {@link #rename} through the same Gson form presets.json holds, so every
     *  saved field comes across. Special float values are allowed so a NaN can't stop the copy. */
    private static final Gson COPY = new GsonBuilder().serializeSpecialFloatingPointValues().create();

    /** What {@link #rename} did. */
    public enum RenameOutcome {
        /** The preset now has the new name. */
        RENAMED,
        /** The new name was null, or blank once trimmed. */
        BLANK_NAME,
        /** No preset has the old name. */
        UNKNOWN_PRESET,
        /** The new name is the preset's own name. */
        SAME_NAME,
        /** Another preset already has the new name. */
        NAME_TAKEN
    }

    /**
     * The result of {@link #rename}: what it did, and the new name after trimming, as it was checked
     * and, when renamed, stored. A null new name comes back as an empty string.
     */
    public record RenameResult(RenameOutcome outcome, String newName) {
        /** True when the preset now has the new name. */
        public boolean renamed() { return outcome == RenameOutcome.RENAMED; }
    }

    private final Map<String, LightPreset> presets = new LinkedHashMap<>();
    private boolean dirty = false;

    private PresetManager() {}

    /** Creates an empty manager for a server that has just started, replacing any previous one. */
    public static void init() { instance = new PresetManager(); }
    /** The running server's manager, or null when no server is running in this process. */
    public static PresetManager get() { return instance; }
    /** Drops the manager on server stop, after {@code LuminaryMod} has saved it; does not save. */
    public static void clear() { instance = null; }

    /**
     * Saves {@code light}'s current look under {@code name}, as given, replacing a preset with that
     * exact name in its place in the list. The light is not changed. Marks presets dirty.
     */
    public void savePreset(String name, LuminaryLight light) {
        presets.put(name, LightPreset.from(name, light));
        dirty = true;
    }

    /**
     * Stores {@code preset} under its own name, replacing a preset with that exact name in its place
     * in the list, or adding it at the end. Marks presets dirty.
     */
    public void putPreset(LightPreset preset) {
        presets.put(preset.name, preset);
        dirty = true;
    }

    /** Removes the preset with exactly this name; false when there is none. Marks presets dirty. */
    public boolean delete(String name) {
        if (presets.remove(name) == null) return false;
        dirty = true;
        return true;
    }

    /** The preset with exactly this name. */
    public Optional<LightPreset> find(String name) {
        return Optional.ofNullable(presets.get(name));
    }

    /**
     * Gives a preset a new name and keeps every value it holds, glass tint and special float values
     * included. This is the one rename that {@code /luminary preset rename} and the API's
     * {@code PresetHandle.rename} share.
     *
     * <p>The old name is matched exactly. The new name is trimmed and, like every preset name, case
     * sensitive, so {@code Warm} can become {@code warm}. These are refused with nothing changed,
     * checked in this order: a null or blank new name, an unknown old name, and a new name a preset
     * already has (the preset's own name included).
     *
     * <p>On success a copy of the preset under the new name is stored at the end of the list, the
     * old name is removed and presets.json is marked for saving. The caller syncs the list to
     * clients.
     */
    public RenameResult rename(String oldName, String newName) {
        String trimmed = newName == null ? "" : newName.trim();
        if (trimmed.isEmpty()) return new RenameResult(RenameOutcome.BLANK_NAME, trimmed);
        LightPreset old = oldName == null ? null : presets.get(oldName);
        if (old == null) return new RenameResult(RenameOutcome.UNKNOWN_PRESET, trimmed);
        if (presets.containsKey(trimmed)) {
            return new RenameResult(trimmed.equals(oldName) ? RenameOutcome.SAME_NAME : RenameOutcome.NAME_TAKEN, trimmed);
        }
        LightPreset renamed = COPY.fromJson(COPY.toJsonTree(old), LightPreset.class);
        renamed.name = trimmed;
        putPreset(renamed);
        delete(oldName);
        return new RenameResult(RenameOutcome.RENAMED, trimmed);
    }

    /** Read-only live view of every preset, in the order they were first saved. */
    public Collection<LightPreset> getAll() {
        return Collections.unmodifiableCollection(presets.values());
    }

    // presets.json save flag. LuminaryMod's server tick reads it; save clears it.
    /** True when a preset changed since presets.json was last written. */
    public boolean isDirty() { return dirty; }
    /** Drops the save flag without writing; {@link #save(Path)} clears it itself. */
    public void clearDirty() { dirty = false; }

    /**
     * Adds the presets in this world's {@code presets.json} to the ones held, a preset with the same
     * name replacing the one held. Nothing is synced or marked dirty; a missing file adds nothing.
     */
    public void load(MinecraftServer server) {
        load(presetsFile(server));
    }

    /** Each preset is read on its own, so a bad or nameless one is left out with a WARN and the rest load. */
    public void load(Path file) {
        for (LightPreset p : SafeJsonFile.readList(file, "presets", "preset", "name", el -> {
            LightPreset read = GSON.fromJson(el, LightPreset.class);
            if (read == null || read.name == null || read.name.isEmpty()) throw new IllegalArgumentException("no name");
            return read;
        })) {
            presets.put(p.name, p);
        }
    }

    /** Writes this world's {@code presets.json}; see {@link #save(Path)}. */
    public void save(MinecraftServer server) {
        save(presetsFile(server));
    }

    /**
     * Writes every preset to {@code file}, replacing what is there, and clears the dirty flag even
     * when the write fails. A failure is logged, not thrown.
     */
    public void save(Path file) {
        try {
            JsonArray arr = new JsonArray();
            for (LightPreset p : presets.values()) arr.add(GSON.toJsonTree(p));
            SafeJsonFile.save(file, GSON.toJson(arr));
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to save presets.json", e);
        }
        dirty = false;
    }

    private static Path presetsFile(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("luminary/presets.json");
    }
}
