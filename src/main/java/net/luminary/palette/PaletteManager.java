package net.luminary.palette;

import com.google.gson.*;
import net.luminary.LuminaryMod;
import net.luminary.io.SafeJsonFile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import java.nio.file.Path;
import java.util.*;

/**
 * The server's colour palettes, shared by every operator and saved in
 * {@code world/luminary/palettes.json}. Palettes are server only: nothing is synced to clients.
 * Palette names are matched ignoring case. The built-in Cinematic and Neon palettes are added back,
 * with any of their colours that are missing, every time the world loads.
 *
 * <p>One instance per running server: {@code LuminaryMod.onServerStarted} creates it with
 * {@link #init(MinecraftServer)}, and {@code LuminaryMod.onServerStopping} saves it and calls
 * {@link #clear}. {@link #get} is null with no server running. Changes set the dirty flag, and
 * {@code LuminaryMod}'s server tick saves within about ten seconds. Not thread-safe: server thread
 * only.
 */
public class PaletteManager {

    private static PaletteManager instance;

    private final Map<String, ColourPalette> palettes = new LinkedHashMap<>();
    private boolean dirty = false;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private PaletteManager() {}

    /** {@link #init(Path)} from this world's {@code palettes.json}, replacing any previous manager. */
    public static void init(MinecraftServer server) {
        init(palettesFile(server));
    }

    /** Starts the registry from {@code file}, then adds any built-in palette or colour it lacks. */
    public static void init(Path file) {
        instance = new PaletteManager();
        instance.load(file);
    }

    /** Drops the manager on server stop, after {@code LuminaryMod} has saved it; does not save. */
    public static void clear() { instance = null; }
    /** The running server's manager, or null when no server is running in this process. */
    public static PaletteManager get() { return instance; }


    /**
     * Adds an empty palette, keeping the name as given. False, with nothing changed, when a palette
     * already has that name ignoring case. Marks palettes dirty.
     */
    public boolean create(String name) {
        if (palettes.containsKey(name.toLowerCase(java.util.Locale.ROOT))) return false;
        palettes.put(name.toLowerCase(java.util.Locale.ROOT), new ColourPalette(name));
        dirty = true;
        return true;
    }

    /**
     * Removes the palette with this name, ignoring case; false when there is none. Marks palettes
     * dirty. A built-in palette comes back with its colours the next time the world loads.
     */
    public boolean delete(String name) {
        if (palettes.remove(name.toLowerCase(java.util.Locale.ROOT)) == null) return false;
        dirty = true;
        return true;
    }

    /**
     * Adds a colour (each channel stored as given, normally 0..1) to the end of a palette. False,
     * with nothing changed, when no palette has that name or it already has a colour with that name,
     * both ignoring case. Marks palettes dirty when added.
     */
    public boolean addColor(String paletteName, String entryName, float r, float g, float b) {
        ColourPalette p = palettes.get(paletteName.toLowerCase(java.util.Locale.ROOT));
        if (p == null) return false;
        boolean added = p.addEntry(entryName, r, g, b);
        if (added) dirty = true;
        return added;
    }

    /**
     * Removes a colour from a palette, both names ignoring case; false when either is missing. Marks
     * palettes dirty when removed. A built-in colour comes back the next time the world loads.
     */
    public boolean removeColor(String paletteName, String entryName) {
        ColourPalette p = palettes.get(paletteName.toLowerCase(java.util.Locale.ROOT));
        if (p == null) return false;
        boolean removed = p.removeEntry(entryName);
        if (removed) dirty = true;
        return removed;
    }


    /**
     * Gives a colour of a palette new channels (each stored as given, normally 0..1), keeping its
     * place in the palette. False, with nothing changed, when no palette has that name or it has no
     * colour with that name, both ignoring case. Marks palettes dirty when changed. A built-in colour
     * changed this way keeps the new channels: only a missing built-in colour comes back on load.
     */
    public boolean setColor(String paletteName, String entryName, float r, float g, float b) {
        ColourPalette p = palettes.get(paletteName.toLowerCase(java.util.Locale.ROOT));
        if (p == null) return false;
        boolean changed = p.setEntryColour(entryName, r, g, b);
        if (changed) dirty = true;
        return changed;
    }

    /**
     * Gives a palette a new name, as given, keeping its colours in order and its place among the
     * palettes. False, with nothing changed, when no palette has the old name, or another palette
     * already has the new one, both ignoring case; the palette's own name doesn't count, so a rename
     * that only changes the case works. Marks palettes dirty. A built-in palette renamed comes back
     * under its own name, with its colours, the next time the world loads ({@link #isBuiltin}).
     */
    public boolean rename(String oldName, String newName) {
        String oldKey = oldName.toLowerCase(java.util.Locale.ROOT);
        String newKey = newName.toLowerCase(java.util.Locale.ROOT);
        ColourPalette p = palettes.get(oldKey);
        if (p == null) return false;
        if (!newKey.equals(oldKey) && palettes.containsKey(newKey)) return false;
        p.setName(newName);
        // Built again so the palette keeps its place: a new key would otherwise go to the end.
        Map<String, ColourPalette> ordered = new LinkedHashMap<>();
        for (Map.Entry<String, ColourPalette> e : palettes.entrySet()) {
            ordered.put(e.getKey().equals(oldKey) ? newKey : e.getKey(), e.getValue());
        }
        palettes.clear();
        palettes.putAll(ordered);
        dirty = true;
        return true;
    }

    /** True for the name of a palette the world adds back on every load (Cinematic and Neon), ignoring case. */
    public static boolean isBuiltin(String name) {
        for (String b : BUILTIN_NAMES) if (b.equalsIgnoreCase(name)) return true;
        return false;
    }

    /** The palette with this name, ignoring case. */
    public Optional<ColourPalette> find(String name) {
        return Optional.ofNullable(palettes.get(name.toLowerCase(java.util.Locale.ROOT)));
    }

    /** Read-only live view of every palette, in load and creation order. */
    public Collection<ColourPalette> getAll() {
        return Collections.unmodifiableCollection(palettes.values());
    }


    // palettes.json save flag, read and cleared by LuminaryMod's server tick.
    /** True when a palette changed since palettes.json was last written. */
    public boolean isDirty() { return dirty; }
    /** Called once palettes.json has been written: nothing is waiting to be saved. */
    public void clearDirty() { dirty = false; }

    /** Writes this world's {@code palettes.json}; see {@link #save(Path)}. */
    public void save(MinecraftServer server) {
        save(palettesFile(server));
    }

    /**
     * Writes every palette, built-ins included, to {@code file}, replacing what is there. Does not
     * clear the dirty flag. A failure is logged, not thrown.
     */
    public void save(Path file) {
        try {
            JsonArray arr = new JsonArray();
            for (ColourPalette p : palettes.values()) {
                JsonObject po = new JsonObject();
                po.addProperty("name", p.getName());
                JsonArray entries = new JsonArray();
                for (ColourPalette.Entry e : p.getEntries()) {
                    JsonObject eo = new JsonObject();
                    eo.addProperty("name", e.getName());
                    eo.addProperty("r", e.getR());
                    eo.addProperty("g", e.getG());
                    eo.addProperty("b", e.getB());
                    entries.add(eo);
                }
                po.add("entries", entries);
                arr.add(po);
            }
            SafeJsonFile.save(file, GSON.toJson(arr));
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to save palettes.json", e);
        }
    }

    /** Each palette is read on its own, so one bad palette is left out with a WARN and the rest load. */
    private void load(Path file) {
        for (ColourPalette p : SafeJsonFile.readList(file, "palettes", "palette", "name",
                el -> readPalette(el.getAsJsonObject()))) {
            palettes.put(p.getName().toLowerCase(java.util.Locale.ROOT), p);
        }
        seedDefaults();
    }

    private static ColourPalette readPalette(JsonObject po) {
        ColourPalette p = new ColourPalette(po.get("name").getAsString());
        if (po.has("entries")) {
            for (JsonElement ee : po.getAsJsonArray("entries")) {
                JsonObject eo = ee.getAsJsonObject();
                p.addEntry(eo.get("name").getAsString(),
                        eo.get("r").getAsFloat(),
                        eo.get("g").getAsFloat(),
                        eo.get("b").getAsFloat());
            }
        }
        return p;
    }

    /** The built-in palettes seedDefaults adds back; keep the two in step. */
    private static final List<String> BUILTIN_NAMES = List.of("Cinematic", "Neon");

    private void seedDefaults() {
        addBuiltin("Cinematic", new String[][]{
                {"Daylight",    "1.00", "0.98", "0.95"},
                {"Golden Hour", "1.00", "0.75", "0.35"},
                {"Moonlight",   "0.70", "0.80", "1.00"},
                {"Tungsten",    "1.00", "0.82", "0.55"},
                {"Candle",      "1.00", "0.57", "0.22"},
                {"Overcast",    "0.85", "0.90", "1.00"},
        });
        addBuiltin("Neon", new String[][]{
                {"Neon Blue",   "0.20", "0.40", "1.00"},
                {"Neon Pink",   "1.00", "0.20", "0.60"},
                {"Deep Red",    "0.90", "0.05", "0.05"},
                {"Emerald",     "0.10", "0.90", "0.40"},
        });
    }

    private void addBuiltin(String paletteName, String[][] colors) {
        palettes.computeIfAbsent(paletteName.toLowerCase(java.util.Locale.ROOT), k -> new ColourPalette(paletteName));
        ColourPalette p = palettes.get(paletteName.toLowerCase(java.util.Locale.ROOT));
        for (String[] c : colors) {
            p.addEntry(c[0], Float.parseFloat(c[1]), Float.parseFloat(c[2]), Float.parseFloat(c[3]));
        }
    }

    private static Path palettesFile(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("luminary").resolve("palettes.json");
    }
}
