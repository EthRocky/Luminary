package net.luminary.render.shadow;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.luminary.LuminaryMod;
import net.luminary.io.SafeJsonFile;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Per-client preferences, all five kept in {@code config/luminary-client.json} in the game folder:
 * shadow quality, Global Glass Tint, the editor layout, and the editor and Grab key checks. They are never sent
 * to the server or saved with a world, so each player and each game folder has its own. Read once at
 * client start-up; call the setters on the client thread only. A file that cannot be read at start-up
 * is left as it is and every save to it is refused, so changes then last only until the game closes
 * (see {@link net.luminary.io.SafeJsonFile}), and the editor and Grab keys are not moved that session (see
 * {@link #isFileUnreadable()}).
 */
public final class ShadowSettings {

    /** Shadow quality, {@code shadowQuality} in the file as the tier's name (OFF, FAST, FANCY, ULTRA
     *  or EXTREME); FANCY when unset. */
    private static ShadowQuality quality = ShadowQuality.FANCY;
    /** Global Glass Tint, {@code glassTint} in the file, 0 to 3, default 1: how strongly stained glass
     *  filters spotlight colour on this client. 0 = none, 1 = the glass's true colour (a real filter
     *  multiplies, it does not fade toward white), above 1 = denser glass. It multiplies each light's
     *  own Glass Tint, which is a light property saved with the world. */
    private static float glassTint = 1.0f;
    /** Editor layout, {@code horizontalEditor} in the file: true = side-by-side list and properties,
     *  false (the default) = the classic single column. */
    private static boolean horizontalEditor = false;
    /** {@code editorKeyChecked} in the file: set once the editor key has been checked for the game's
     *  own bind on I, see LuminaryConfig.moveEditorKeyOffI, so the check runs once per game folder
     *  and a player who puts the editor back on I keeps it. While the file can't be read the check
     *  can't be recorded, so it is skipped instead, see {@link #isFileUnreadable()}. */
    private static boolean editorKeyChecked = false;
    /** {@code grabKeyChecked} in the file: set once the Grab key has been found off G or moved off it,
     *  or left on G because N was taken, see LuminaryConfig.moveGrabKeyOffG, so the move happens at
     *  most once per game folder and a player who puts Grab on G keeps it. */
    private static boolean grabKeyChecked = false;
    /** Not in the file: true when {@code config/luminary-client.json} was there at start-up but could
     *  not be read, so nothing is saved to it this session. A missing or empty file leaves it false. */
    private static boolean fileUnreadable = false;

    private ShadowSettings() {}

    /** The shadow quality tier this client uses. Never null. */
    public static ShadowQuality getQuality() {
        return quality;
    }

    /** Global Glass Tint, 0 to 3. Goes to the shader pack in the light buffer's header, each frame one reads it. */
    public static float getGlassTint() { return glassTint; }

    /** Clamps to 0 to 3 and applies at once, without saving; call {@link #persist()} when the edit
     *  gesture finishes. */
    public static void setGlassTint(float v) {
        if (!Float.isFinite(v)) return;
        glassTint = Math.max(0f, Math.min(3f, v));
    }

    /** Writes all five settings to {@code config/luminary-client.json} now. The editor calls it at
     *  most once a second after the Global Glass Tint slider moves, so a drag does not write every
     *  frame. */
    public static void persist() { save(); }

    /** Sets the quality and saves the file at once. Clears the block shadow cache so the new range
     *  is scanned on the next frame. A null or unchanged value does nothing. */
    public static void setQuality(ShadowQuality q) {
        if (q == null || q == quality) return;
        quality = q;
        BlockShadowRenderer.invalidateCache();   // re-scan at the new range next frame
        save();
    }

    /** True when the editor shows the light list and the properties side by side. */
    public static boolean isHorizontalEditor() { return horizontalEditor; }

    /** Sets the editor layout and saves the file at once if it changed. */
    public static void setHorizontalEditor(boolean v) {
        if (v == horizontalEditor) return;
        horizontalEditor = v;
        save();
    }

    /** True once the editor key has been checked against the game's own bind on I in this game folder. */
    public static boolean isEditorKeyChecked() { return editorKeyChecked; }

    /** Records the editor key check and saves the file at once, the first time only. */
    public static void markEditorKeyChecked() {
        if (editorKeyChecked) return;
        editorKeyChecked = true;
        save();
    }

    /** True once the Grab key has been checked for G in this game folder, see {@link #markGrabKeyChecked}. */
    public static boolean isGrabKeyChecked() { return grabKeyChecked; }

    /** Records the Grab key check and saves the file at once, the first time only. */
    public static void markGrabKeyChecked() {
        if (grabKeyChecked) return;
        grabKeyChecked = true;
        save();
    }

    /** True when {@code config/luminary-client.json} was there at start-up but could not be read
     *  (bad JSON, the wrong kind of top level or an IO error). Nothing is saved to it until the next
     *  game start, so the editor and Grab key checks can't be recorded, and LuminaryConfig's
     *  moveEditorKeyOffI and moveGrabKeyOffG leave those keys as they are that session. False for a
     *  missing or empty file (a first run). */
    public static boolean isFileUnreadable() { return fileUnreadable; }

    private static Path file() {
        return net.luminary.util.Env.configDir().resolve("luminary-client.json");
    }

    /**
     * Reads {@code config/luminary-client.json}; client start-up calls it once. A missing file leaves
     * every default. A setting that can't be read is left out with a WARN and keeps its default; the
     * others load. A file that can't be read as a whole leaves every default and sets
     * {@link #isFileUnreadable()}.
     */
    public static void load() {
        Path f = file();
        JsonObject obj = SafeJsonFile.readObject(f, "client settings");
        fileUnreadable = obj == null && SafeJsonFile.savesRefused(f);
        if (obj != null) {
            setting(f, obj, "shadowQuality", v -> quality = ShadowQuality.valueOf(v.getAsString()));
            setting(f, obj, "glassTint", v -> {
                float t = v.getAsFloat();
                if (!Float.isFinite(t)) throw new IllegalArgumentException("not a finite number");
                glassTint = Math.max(0f, Math.min(3f, t));
            });
            setting(f, obj, "horizontalEditor", v -> horizontalEditor = v.getAsBoolean());
            setting(f, obj, "editorKeyChecked", v -> editorKeyChecked = v.getAsBoolean());
            setting(f, obj, "grabKeyChecked", v -> grabKeyChecked = v.getAsBoolean());
        }
        // A layout pref an older version left in luminary-editor-layout.txt is absorbed, and the txt
        // file is deleted once the setting is safely in luminary-client.json.
        try {
            Path old = net.luminary.util.Env.configDir().resolve("luminary-editor-layout.txt");
            if (Files.exists(old)) {
                horizontalEditor = Files.readString(old).trim().equals("horizontal");
                if (save()) Files.delete(old);
            }
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Failed to migrate the editor layout preference", e);
        }
    }

    private static void setting(Path f, JsonObject obj, String key, java.util.function.Consumer<JsonElement> apply) {
        if (!obj.has(key)) return;
        try {
            JsonElement v = obj.get(key);
            if (!v.isJsonPrimitive()) throw new IllegalStateException("not a single value");
            apply.accept(v);
        } catch (Exception e) {
            SafeJsonFile.skipped(f, "setting " + key, e);
        }
    }

    /** False when nothing was written, because of an error or because the file couldn't be read at load. */
    private static boolean save() {
        try {
            JsonObject obj = new JsonObject();
            obj.addProperty("shadowQuality", quality.name());
            obj.addProperty("glassTint", glassTint);
            obj.addProperty("horizontalEditor", horizontalEditor);
            obj.addProperty("editorKeyChecked", editorKeyChecked);
            obj.addProperty("grabKeyChecked", grabKeyChecked);
            return SafeJsonFile.save(file(), new Gson().toJson(obj));
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Failed to save luminary-client.json", e);
            return false;
        }
    }
}
