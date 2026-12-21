package net.luminary.config;

import com.mojang.blaze3d.platform.InputConstants;
//? if fabric {
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
//?}
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/**
 * Luminary's key binds. Each one is per client: the game keeps it in its own {@code options.txt} in
 * the game folder, as {@code key_} plus the bind's name (for example {@code key_key.luminary.editor}),
 * and the Controls screen changes it. On NeoForge the saved value also carries any modifier. Key
 * binds are never sent to the server or saved with a world.
 * <p>
 * It also holds the shader pack patcher's one client setting, whether a pack in use that an older
 * Luminary patched is patched again by itself ({@link #autoRepatch}), kept in
 * {@code config/luminary-patcher.json}.
 * <p>
 * Luminary's other settings live elsewhere:
 * <ul>
 *   <li>Shadow quality, Global Glass Tint, the editor layout and the editor and Grab key checks: per client,
 *       in {@code config/luminary-client.json}, see {@link net.luminary.render.shadow.ShadowSettings}.</li>
 *   <li>Ambient, the global post-processing grade and each player's grade override: per world, in
 *       the world's {@code luminary/config.json}, see {@link net.luminary.light.LightSerializer}.</li>
 *   <li>The largest custom gobo the server accepts, {@code maxGoboUploadBytes}: per server, in the
 *       server's {@code config/luminary-server.json}, see {@link net.luminary.projector.ProjectorAssets}.</li>
 * </ul>
 */
public class LuminaryConfig {

//? if <1.21.9 {
    public static final String CATEGORY = "key.categories.luminary";
//?} else {

    /*public static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("luminary", "luminary"));
*///?}

    /** Opens or closes the editor ({@code key.luminary.editor}). Starts on I before 1.21.11 and on U
     *  from 1.21.11, see {@link #moveEditorKeyOffI}. */
    public static KeyMapping EDITOR_KEY;
    /** The editor's second key ({@code key.luminary.pane_editor}), made by
     *  {@link #createAlternateEditorKey} from LuminaryPaneEditor.init. Starts on U before 1.21.11
     *  and unbound from 1.21.11. */
    public static KeyMapping ALTERNATE_EDITOR_KEY;
    /** Shows or hides the light wireframes ({@code key.luminary.visualiser}), V by default. Whether
     *  they are shown is not saved: they start hidden each time the game starts. */
    public static KeyMapping VISUALISER_KEY;
    /** Grabs the selected light with the gizmo ({@code key.luminary.gizmo_grab}), N by default. A
     *  Grab key saved on G, the game's Quick Actions key from 1.21.6, can be moved off it, see
     *  {@link #moveGrabKeyOffG}. */
    public static KeyMapping GIZMO_GRAB_KEY;
    /** Cycles the gizmo mode ({@code key.luminary.gizmo_mode}), M by default. */
    public static KeyMapping GIZMO_MODE_KEY;
    /** Shows or hides the scene HUD ({@code key.luminary.scene_hud}), H by default. It starts hidden
     *  on every join. */
    public static KeyMapping SCENE_HUD_KEY;
    /** Opens or closes the timeline window ({@code key.luminary.animation}), J by default. */
    public static KeyMapping ANIMATION_KEY;
    /** Patches the shader pack selected in the shader pack options, without opening the editor
     *  ({@code key.luminary.patch_shader_pack}); no key by default. */
    public static KeyMapping PATCH_KEY;
    /** Frees the mouse to click in Luminary's windows, or locks it back to the game
     *  ({@code key.luminary.free_mouse}), Y by default. While the windows hold the mouse, a press
     *  with Ctrl held does nothing, as Ctrl+Y is the editor's redo. See
     *  {@link net.luminary.ui.FreeMouseKey}. */
    public static KeyMapping FREE_MOUSE_KEY;

    /** The editor key's and the second editor key's defaults before 1.21.11. */
    private static final int OLD_EDITOR_DEFAULT = GLFW.GLFW_KEY_I;
    private static final int OLD_ALTERNATE_DEFAULT = GLFW.GLFW_KEY_U;
    private static boolean keyCheckDone = false;
    /** The Grab key's old default, which the game's Quick Actions uses from 1.21.6. */
    private static final int OLD_GRAB_DEFAULT = GLFW.GLFW_KEY_G;
    private static boolean grabCheckDone = false;

    /** Every KeyMapping the mod creates, in creation order. Fabric registers each one on the
     *  spot in {@link #create}; the NeoForge entry replays this list when its
     *  RegisterKeyMappingsEvent fires (that event runs after mod construction, so the list is
     *  complete by then). */
    public static final java.util.List<KeyMapping> ALL_KEYS = new java.util.ArrayList<>();

    /** Central keybind factory. All Luminary key mappings must be created through this so
     *  both loaders' registration paths see them. */
    public static KeyMapping create(String translationKey, int defaultGlfwKey) {
        KeyMapping key = new KeyMapping(translationKey, InputConstants.Type.KEYSYM, defaultGlfwKey, CATEGORY);
        ALL_KEYS.add(key);
//? if fabric {
        KeyBindingHelper.registerKeyBinding(key);
//?}
        return key;
    }

    /** Creates the main key binds with their defaults; client start-up calls it once. */
    public static void register() {
        // Defaults avoid keys other mods commonly claim: Iris uses K, R and O, vanilla L and P.
        // From 1.21.11 the game binds I (Copy Data), and so does Iris on 26.2 and 26.3, so there the
        // editor starts on U. moveEditorKeyOffI moves game folders that saved the editor on I before.
        // Grab starts on N on every version, as G is the game's Quick Actions from 1.21.6.
        // moveGrabKeyOffG moves game folders that saved Grab on G.
        // The free-mouse key starts on Y, which no game, Iris or Pane bind uses. Ctrl+Y is the
        // editor's redo, so while Luminary's windows hold the mouse a press with Ctrl held does
        // nothing. While the game has the mouse it still frees it with Ctrl held.
//? if <1.21.11 {
        EDITOR_KEY     = create("key.luminary.editor",     GLFW.GLFW_KEY_I);
//?} else {
        /*EDITOR_KEY     = create("key.luminary.editor",     GLFW.GLFW_KEY_U);
*///?}
        VISUALISER_KEY = create("key.luminary.visualiser", GLFW.GLFW_KEY_V);
        GIZMO_GRAB_KEY = create("key.luminary.gizmo_grab", GLFW.GLFW_KEY_N);
        GIZMO_MODE_KEY = create("key.luminary.gizmo_mode", GLFW.GLFW_KEY_M);
        SCENE_HUD_KEY  = create("key.luminary.scene_hud",  GLFW.GLFW_KEY_H);
        ANIMATION_KEY  = create("key.luminary.animation",  GLFW.GLFW_KEY_J);
        PATCH_KEY      = create("key.luminary.patch_shader_pack", GLFW.GLFW_KEY_UNKNOWN);
        FREE_MOUSE_KEY = create("key.luminary.free_mouse", GLFW.GLFW_KEY_Y);
    }

    /** The editor's second key. It sits on U before 1.21.11, where the editor is on I. From 1.21.11
     *  the editor itself is on U, so this one starts with no key: two binds on U would show as a
     *  clash in NeoForge's Controls screen. */
    public static KeyMapping createAlternateEditorKey() {
//? if <1.21.11 {
        ALTERNATE_EDITOR_KEY = create("key.luminary.pane_editor", GLFW.GLFW_KEY_U);
//?} else {
        /*ALTERNATE_EDITOR_KEY = create("key.luminary.pane_editor", GLFW.GLFW_KEY_UNKNOWN);
*///?}
        return ALTERNATE_EDITOR_KEY;
    }

    /**
     * options.txt keeps every key once the game has run, so this version's default never reaches a
     * game folder that already saved the editor on I. Called every client tick and acts on the first
     * one, when the game has read options.txt on both loaders. Where the editor starts on U (from
     * 1.21.11), an editor still on plain I moves to U, and the second editor key goes back to no key
     * if it is still on U. A player who had put the editor on another key keeps it. If something
     * else already uses U, the editor stays where it is and the log says so.
     * luminary-client.json records the check, so it runs once per game folder and a player can put
     * the editor back on I. When luminary-client.json is there but can't be read, nothing can record
     * the check, so the editor key is left as it is for that session (the log says so when it is
     * still on I). Versions that start the editor on I (before 1.21.11) record nothing.
     */
    public static void moveEditorKeyOffI(Minecraft client) {
        if (keyCheckDone || EDITOR_KEY == null || client.options == null) return;
        keyCheckDone = true;
        InputConstants.Key oldEditor = InputConstants.Type.KEYSYM.getOrCreate(OLD_EDITOR_DEFAULT);
        InputConstants.Key newEditor = EDITOR_KEY.getDefaultKey();
        if (newEditor.equals(oldEditor)) return;
        if (net.luminary.render.shadow.ShadowSettings.isEditorKeyChecked()) return;
        if (net.luminary.render.shadow.ShadowSettings.isFileUnreadable()) {
            // Moving the key now would move it again on every launch, even after a player put it back on I.
            if (onPlainKey(EDITOR_KEY, oldEditor)) {
                net.luminary.LuminaryMod.LOGGER.info("Left the editor key on {} this session: luminary-client.json "
                        + "could not be read, so a move to {} could not be recorded", oldEditor.getName(), newEditor.getName());
            }
            return;
        }
        if (onPlainKey(EDITOR_KEY, oldEditor)) {
            if (usedElsewhere(client, newEditor)) {
                net.luminary.LuminaryMod.LOGGER.info("Left the editor key on {}: {} is already bound to something else",
                        oldEditor.getName(), newEditor.getName());
            } else {
                resetToDefault(EDITOR_KEY);
                InputConstants.Key oldAlternate = InputConstants.Type.KEYSYM.getOrCreate(OLD_ALTERNATE_DEFAULT);
                if (ALTERNATE_EDITOR_KEY != null && onPlainKey(ALTERNATE_EDITOR_KEY, oldAlternate)) {
                    resetToDefault(ALTERNATE_EDITOR_KEY);
                }
                KeyMapping.resetMapping();
                client.options.save();
                net.luminary.LuminaryMod.LOGGER.info("Moved the editor key from {} to {}, as this version of the game uses {} itself",
                        oldEditor.getName(), newEditor.getName(), oldEditor.getName());
            }
        }
        net.luminary.render.shadow.ShadowSettings.markEditorKeyChecked();
    }

    /**
     * options.txt keeps the key a game folder saved, so one set up by an older Luminary can still have
     * Grab on G, which the game's own Quick Actions uses from 1.21.6. Called every client tick and acts
     * on the first one, as {@link #moveEditorKeyOffI} does. A Grab key still on plain G moves to its
     * default, N, when another bind is on G: any but the game's F3 debug binds, which Luminary's keys
     * stay out of while F3 is held. When such a bind is already on N, Grab stays on G and the log says so.
     * luminary-client.json records the check once Grab is found off G (on N, the player's own key or
     * no key), moved or not, or once a move was stopped that way, so it happens at most once per game
     * folder and a player who puts Grab on G later keeps it. With Grab on G and nothing else on G, as
     * before 1.21.6, nothing is recorded, so a later version that uses G still gets the move. While
     * luminary-client.json can't be read nothing could be recorded, so Grab is left on G for that
     * session.
     */
    public static void moveGrabKeyOffG(Minecraft client) {
        if (grabCheckDone || GIZMO_GRAB_KEY == null || client.options == null) return;
        grabCheckDone = true;
        InputConstants.Key oldGrab = InputConstants.Type.KEYSYM.getOrCreate(OLD_GRAB_DEFAULT);
        InputConstants.Key newGrab = GIZMO_GRAB_KEY.getDefaultKey();
        if (newGrab.equals(oldGrab)) return;
        if (net.luminary.render.shadow.ShadowSettings.isGrabKeyChecked()) return;
        if (!onPlainKey(GIZMO_GRAB_KEY, oldGrab)) {
            // Nothing is left to move. Recording that keeps a later move to G the player's own.
            if (!net.luminary.render.shadow.ShadowSettings.isFileUnreadable()) {
                net.luminary.render.shadow.ShadowSettings.markGrabKeyChecked();
            }
            return;
        }
        if (!otherBindOn(client, GIZMO_GRAB_KEY, oldGrab)) return;
        if (net.luminary.render.shadow.ShadowSettings.isFileUnreadable()) {
            net.luminary.LuminaryMod.LOGGER.info("Left the Grab key on {} this session: luminary-client.json "
                    + "could not be read, so a move to {} could not be recorded", oldGrab.getName(), newGrab.getName());
            return;
        }
        if (otherBindOn(client, GIZMO_GRAB_KEY, newGrab)) {
            net.luminary.LuminaryMod.LOGGER.info("Left the Grab key on {}, which another bind also uses: {} is already bound to something else",
                    oldGrab.getName(), newGrab.getName());
        } else {
            resetToDefault(GIZMO_GRAB_KEY);
            KeyMapping.resetMapping();
            client.options.save();
            net.luminary.LuminaryMod.LOGGER.info("Moved the Grab key from {} to {}, as another bind uses {}",
                    oldGrab.getName(), newGrab.getName(), oldGrab.getName());
        }
        net.luminary.render.shadow.ShadowSettings.markGrabKeyChecked();
    }

    /** Any bind but {@code self} and the game's F3 debug binds on {@code key}, with or without a modifier. */
    private static boolean otherBindOn(Minecraft client, KeyMapping self, InputConstants.Key key) {
        for (KeyMapping other : client.options.keyMappings) {
            if (other == self || other.getName().startsWith("key.debug.")) continue;
            if (RobustKeybind.boundKey(other).equals(key)) return true;
        }
        return false;
    }

    /** On {@code key} with no modifier. A NeoForge bind can carry one (Ctrl+I), and a player chose that. */
    private static boolean onPlainKey(KeyMapping binding, InputConstants.Key key) {
//? if neoforge {
        /*if (binding.getKeyModifier() != binding.getDefaultKeyModifier()) return false;
*///?}
        return RobustKeybind.boundKey(binding).equals(key);
    }

    /** Any bind but the two editor keys on {@code key}, with or without a modifier. */
    private static boolean usedElsewhere(Minecraft client, InputConstants.Key key) {
        for (KeyMapping other : client.options.keyMappings) {
            if (other == EDITOR_KEY || other == ALTERNATE_EDITOR_KEY) continue;
            if (RobustKeybind.boundKey(other).equals(key)) return true;
        }
        return false;
    }

    /** As the Controls screen's reset does it. NeoForge's also restores the default modifier. */
    private static void resetToDefault(KeyMapping binding) {
//? if neoforge {
        /*binding.setToDefault();
*///?} else {
        binding.setKey(binding.getDefaultKey());
//?}
    }

    // ---- the shader pack patcher's setting

    /** {@code autoRepatch} in {@code config/luminary-patcher.json}: whether a shader pack in use that an
     *  older Luminary patched is patched again by itself, once a session, from its download beside it
     *  (see net.luminary.render.ShaderBuffers). On when the file or the key is missing. Null until the
     *  file is first read. */
    private static Boolean autoRepatch;

    private static java.nio.file.Path patcherFile() {
        return net.luminary.util.Env.configDir().resolve("luminary-patcher.json");
    }

    /** Whether a pack in use that an older Luminary patched is patched again by itself. Reads
     *  {@code config/luminary-patcher.json} the first time; a value that can't be read is logged and
     *  counts as on. Client thread only. */
    public static boolean autoRepatch() {
        if (autoRepatch == null) {
            boolean on = true;
            java.nio.file.Path f = patcherFile();
            com.google.gson.JsonObject obj = net.luminary.io.SafeJsonFile.readObject(f, "patcher settings");
            if (obj != null && obj.has("autoRepatch")) {
                try {
                    com.google.gson.JsonElement v = obj.get("autoRepatch");
                    if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isBoolean()) {
                        throw new IllegalStateException("not true or false");
                    }
                    on = v.getAsBoolean();
                } catch (RuntimeException e) {
                    net.luminary.io.SafeJsonFile.skipped(f, "setting autoRepatch", e);
                }
            }
            autoRepatch = on;
        }
        return autoRepatch;
    }

    /** Turns the automatic repatch on or off and writes {@code config/luminary-patcher.json}. False when
     *  the file couldn't be written, so the change lasts only until the game closes. Client thread only. */
    public static boolean setAutoRepatch(boolean on) {
        autoRepatch();   // reads the file first, so a file that can't be read isn't written over
        autoRepatch = on;
        try {
            com.google.gson.JsonObject obj = new com.google.gson.JsonObject();
            obj.addProperty("autoRepatch", on);
            return net.luminary.io.SafeJsonFile.save(patcherFile(),
                    new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(obj));
        } catch (java.io.IOException | RuntimeException e) {
            net.luminary.LuminaryMod.LOGGER.warn("Failed to save luminary-patcher.json", e);
            return false;
        }
    }
}
