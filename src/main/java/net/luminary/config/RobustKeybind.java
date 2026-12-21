package net.luminary.config;

import com.mojang.blaze3d.platform.InputConstants;
//? if fabric {
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
//?}
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/**
 * Before 1.21.9 on Fabric the game delivers a physical key to exactly ONE KeyBinding: when several
 * mods claim the same key, the winner of the key-to-binding map slot is effectively arbitrary, and
 * the losers go silent. From 1.21.9, and on NeoForge, every bind on the key gets it, but another mod
 * can still stop or eat a press before it reaches the game. In a large modpack nearly every key is
 * claimed, so Luminary's binds (default or rebound) can simply stop firing. This wrapper drains the
 * vanilla press queue AND raw-polls the bound key with edge detection, so our binds work even when
 * another mod owns the key. Before 1.21.9 on Fabric two presses still reach only the bind the game
 * picked, as the poll can't see them: a tap so short that no frame sees the key down, and any press
 * on a key with no key code (a scancode key), which can't be polled.
 *
 * Presses are suppressed while a vanilla screen is open (chat, inventory), and while the debug
 * modifier (F3) is held, so F3 combos stay vanilla's. While a Pane widget or dialog has the keyboard
 * ({@code PaneOverlay.wantsKeyboard()}: a text field or a dropdown, say, while the pointer is Pane's,
 * or an open dialog) the callers drain the press and ignore it. From Pane 0.5.1 a focused field lets
 * the keys go to the game while the game has the mouse, so the binds work then.
 */
public class RobustKeybind {

    /** Counts the tick and ages the editor's claims. Called once per client tick at the start of
     *  LuminaryModClient.clientTick, before its binds are drained. On Fabric the editor's own tick
     *  (LuminaryPaneEditor.paneTick: the second editor key and the free-mouse key) runs before it,
     *  so those read the claims as the last tick left them; on NeoForge they run after it. */
    public static void beginTick() {
        tickCount++;
        // A claim outlives its key's release by a tick, so the tick that drains the press sees it.
        claims.replaceAll((key, claim) -> keyDown(key) ? new Claim(tickCount, claim.taken()) : claim);
        claims.entrySet().removeIf(e -> e.getValue().tick() < tickCount - 1);
    }

    /** Keys pressed as Ctrl+Z or Ctrl+Y with the editor up, with the last tick they were down in.
     *  A Luminary bind on the bare key stays quiet while its key is claimed, so an editor key on Z
     *  or Y can't act on the same press. {@code taken}: the editor was in reach and used the press
     *  for undo or redo; only then does a bind set to Ctrl plus the key give way as well, and only
     *  then do Grab and the free-mouse key give way when on Z or Y, as both are used while the game
     *  has the mouse, often with Ctrl held to sprint or fly fast. Other mods' binds aren't covered
     *  here: KeyboardHandlerMixin stops the press for them when taken. */
    private record Claim(int tick, boolean taken) {}
    private static final java.util.Map<Integer, Claim> claims = new java.util.HashMap<>();
    private static int tickCount;

    /** Marks {@code keyCode} as pressed with Ctrl for the editor's undo or redo this tick, so a
     *  Luminary bind on the bare key stays quiet. {@code taken}: the editor used the press, so a bind
     *  set to Ctrl plus the key gives way too. Called from the editor's key handler,
     *  LuminaryPaneEditor.onKeyPress. */
    public static void claim(int keyCode, boolean taken) {
        Claim old = claims.get(keyCode);
        claims.put(keyCode, new Claim(tickCount, taken || (old != null && old.taken())));
    }

    /** True when a press of the given key now would be the editor's undo or redo (Z or Y with Ctrl
     *  held and the editor in reach). Set by the editor, LuminaryPaneEditor. */
    private static java.util.function.Predicate<InputConstants.Key> historyKeyTest = key -> false;

    /** Tells the binds when a press of a key is the editor's undo or redo. The editor's key handler
     *  claims a press it sees (see {@link #claim}); this also covers one another mod stopped before
     *  the handler saw it, which only the editor's poll of the keys catches, so one Ctrl+Y can't
     *  both redo and grab. Null means never. */
    public static void setHistoryKeyTest(java.util.function.Predicate<InputConstants.Key> test) {
        historyKeyTest = test != null ? test : key -> false;
    }

    /** The editor would take a press of this bind's key now as undo or redo. */
    private static boolean historyKey(KeyMapping binding) {
        return historyKeyTest.test(boundKey(binding));
    }

    /** The editor claimed this bind's key for undo or redo (see {@link #claim}), so the bind stays
     *  quiet on the press. The second editor key asks it of a Luminary bind on its own key, so it
     *  doesn't leave a press to a bind that stays quiet on it. */
    public static boolean claimed(KeyMapping binding) {
        InputConstants.Key key = boundKey(binding);
        if (key.getType() != InputConstants.Type.KEYSYM) return false;
        Claim claim = claims.get(key.getValue());
        if (claim == null) return false;
        // Grab and the free-mouse key are pressed with the game holding the mouse, often while Ctrl
        // sprints or flies fast, so they only give way to a press the editor took for undo or redo.
        // The free-mouse key starts on Y, so this lets it free the mouse while sprinting, as Pane's
        // toggle on Z does.
        if (binding == LuminaryConfig.GIZMO_GRAB_KEY || binding == LuminaryConfig.FREE_MOUSE_KEY) return claim.taken();
        // A bind set to Ctrl plus the key was meant for that chord: it only gives way to undo and redo.
        return claim.taken() || !wantsCtrl(binding);
    }

    /** NeoForge binds can carry a modifier (Ctrl+Y); Fabric's can't. Matched by name, as newer
     *  NeoForge adds CONTROL_OR_COMMAND next to CONTROL. The free-mouse key asks as well: a bind set
     *  to Ctrl plus a key is always pressed with Ctrl, so its Ctrl guard must not stop it. */
    public static boolean wantsCtrl(KeyMapping binding) {
//? if neoforge {
        /*return binding.getKeyModifier().name().startsWith("CONTROL");
*///?} else {
        return false;
//?}
    }

    private static boolean keyDown(int keyCode) {
//? if <1.21.9 {
        return InputConstants.isKeyDown(Minecraft.getInstance().getWindow().getWindow(), keyCode);
//?} else {
        /*return InputConstants.isKeyDown(Minecraft.getInstance().getWindow(), keyCode);
*///?}
    }

    private static final java.util.List<RobustKeybind> ALL =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    private final KeyMapping binding;
    private boolean wasDown = false;
    private boolean frameWasDown = false;
    private boolean pendingPress = false;
    /** This press of the key began as the editor's undo or redo (seen at frame rate or at the
     *  tick), so it fires nothing here until the key is let go, also once Ctrl is up. */
    private boolean historyPress = false;
    /** The last {@link #consumePress} found a click for this bind in the game's own queue. */
    private boolean clickFromGame = false;
    /** The last {@link #consumePress} saw the key go down since the tick before, rather than only
     *  the game's key repeat on a key already held. */
    private boolean freshPress = false;

    public RobustKeybind(KeyMapping binding) {
        this.binding = binding;
        ALL.add(this);
    }

    /** Call once per render frame. The raw poll in consumePress runs at tick rate (20 Hz),
     *  so a quick tap can land and lift entirely between two ticks and vanish, most likely
     *  exactly when the vanilla queue is starved because another mod owns the key. Latching
     *  the rising edge at frame rate makes every physical press reach the next tick. */
    public static void framePump(Minecraft client) {
        boolean screenOpen = client.screen != null;
        boolean debugHeld = debugModifierHeld(client);
        for (RobustKeybind kb : ALL) {
            boolean down = pollDown(kb.binding, client);
            boolean debugBlocked = debugHeld && !isDebugModifierKey(kb.binding, client);
            if (down && !kb.frameWasDown) {
                kb.historyPress = historyKey(kb.binding);
                if (!screenOpen && !debugBlocked && !claimed(kb.binding) && !kb.historyPress) kb.pendingPress = true;
            }
            kb.frameWasDown = down;
        }
    }

    /** wasPressed() semantics: true once per physical press, regardless of who owns the key. */
    public boolean consumePress(Minecraft client) {
        // Drain the vanilla queue (delivers when our binding happens to own the key).
        boolean vanilla = false;
        while (binding.consumeClick()) vanilla = true;
        clickFromGame = vanilla;

        // Raw poll with edge detection (delivers when another binding owns the key).
        boolean down = pollDown(binding, client);
        boolean heldBefore = wasDown;
        boolean rising = down && !wasDown;
        wasDown = down;
        // Sync the frame pump's edge state: without this, a press the tick poll just
        // consumed still looks like a fresh rising edge to the next framePump, gets
        // latched again, and fires a second time one tick later (toggle opens+closes).
        frameWasDown = down;

        // Frame-rate latch (delivers taps shorter than a tick; see framePump).
        boolean latched = pendingPress;
        pendingPress = false;
        // The game clicks a bind again on each key repeat while the key is held, so a click with the
        // key already down at the last tick and no new press seen since is only that repeat.
        freshPress = rising || latched || (vanilla && !heldBefore);

        // The editor's undo or redo, marked when the press began: in framePump, or here for a press
        // no frame saw. One framePump latched was plain then, and Ctrl pressed since doesn't change it.
        if (rising && !latched && historyKey(binding)) historyPress = true;
        boolean history = historyPress;
        if (!down) historyPress = false;

        if (client.screen != null || suppressedByDebug(binding, client) || claimed(binding) || history) return false;
        return vanilla || rising || latched;
    }

    /** True when the last {@link #consumePress} found a click for this bind in the game's own queue,
     *  so the game gave that press to this bind. Before 1.21.9 the game gives a press to one bind on
     *  its key only, so no other bind on the same key had it. From 1.21.9, and on NeoForge, the other
     *  binds on the key get it as well, so there this says nothing about them. */
    public boolean clickFromGame() {
        return clickFromGame;
    }

    /** {@link #consumePress} without the game's key repeat: a key held down counts once, when it
     *  goes down, so a toggle held past the repeat delay doesn't flip back and forth. */
    public boolean consumeFreshPress(Minecraft client) {
        return consumePress(client) && freshPress;
    }

    /** isPressed() semantics for hold-style binds, same ownership-independent behaviour. On
     *  NeoForge it is false while the bind's modifier (Ctrl, Shift or Alt) isn't held. */
    public static boolean isDown(KeyMapping binding, Minecraft client) {
        if (client.screen != null || suppressedByDebug(binding, client) || claimed(binding)) return false;
        if (!modifierActive(binding)) return false;
        return binding.isDown() || pollDown(binding, client);
    }

    /** The editor key's press belongs to the editor: other mods' binds on the same key lose it
     *  (vanilla binds keep it). Called from KeyboardHandlerMixin after vanilla hands out the press. */
    public static void takeEditorPress(int keyCode, int action) {
        KeyMapping editor = LuminaryConfig.EDITOR_KEY;
        if (editor == null || action == GLFW.GLFW_RELEASE) return;
        InputConstants.Key key = boundKey(editor);
        if (key.getType() != InputConstants.Type.KEYSYM || key.getValue() != keyCode) return;
        Minecraft client = Minecraft.getInstance();
        // The editor's bind ignores a press under these, and then the other binds keep it. That
        // includes a press without the modifier the editor key was set with (NeoForge only).
        if (client.level == null || client.screen != null
                || suppressedByDebug(editor, client) || claimed(editor) || !modifierActive(editor)
                || net.ethrocky.pane.runtime.PaneOverlay.wantsKeyboard()) return;
        java.util.Set<KeyMapping> game = gameBinds(client);
        for (KeyMapping other : client.options.keyMappings) {
            if (other == editor || game.contains(other) || LuminaryConfig.ALL_KEYS.contains(other)) continue;
            InputConstants.Key bound = boundKey(other);
            if (bound.getType() != key.getType() || bound.getValue() != key.getValue()) continue;
            while (other.consumeClick()) { }
        }
    }

    /** Pane's Toggle Pane overlay bind, found by name: Luminary doesn't name Pane's entry classes. */
    private static final String PANE_TOGGLE = "key.pane.toggle";

    /** The timeline key frees or locks the mouse as it opens or closes its window, so Pane's Toggle
     *  Pane overlay on the same key loses the press: Pane's handler would flip the mouse back on the
     *  same press, and neither loader fixes the order the two mods run their tick in. Taken here,
     *  when the key goes down, it is gone whichever runs first. The game's key repeats while the key
     *  is held are taken the same way, though the timeline key counts a held key once, or Pane's
     *  handler would flip the mouse on each of them. Only Pane's toggle loses them; other mods' binds
     *  on that key keep them.
     *  <p>
     *  The test is edit permission, never whether the window is open, as FreeMouseKey and the second
     *  editor key decide: without it the timeline key only closes an open window, Pane's toggle keeps
     *  the press, and Pane's flip and the close end the same in either order, while Pane's cursor flag
     *  matches the mouse and no other mod's Pane window is up. A press the timeline key ignores as a
     *  screen is open, F3 is held, the editor holds the key for undo or redo, or the bind's modifier
     *  is up stays with Pane's toggle. While a Pane widget has the keyboard the timeline key ignores
     *  the press as well, with or without permission. A text field or an open dialog has stopped the
     *  press before this runs, so only a widget that left the key alone, such as a dropdown (its list
     *  open or not), gets here. Then the press is taken only while Pane's cursor is out: Pane's toggle
     *  would lock the mouse, drop the widget's focus and leave the timeline key free to act on the
     *  same press in one tick order only, so instead nothing acts on it. While the game has the mouse
     *  Pane's toggle keeps the press and frees the mouse, and the widget keeps the keyboard, so the
     *  timeline key ignores the press whichever runs first. Only a keyboard key with a key code is
     *  covered, as for the editor key: on a mouse button, or a key the game lists by scancode only,
     *  Pane's toggle keeps the press. Called from KeyboardHandlerMixin. */
    public static void takeTimelinePress(int keyCode, int action) {
        KeyMapping timeline = LuminaryConfig.ANIMATION_KEY;
        if (timeline == null || action == GLFW.GLFW_RELEASE) return;
        InputConstants.Key key = boundKey(timeline);
        if (key.getType() != InputConstants.Type.KEYSYM || key.getValue() != keyCode) return;
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.screen != null || client.options == null
                || suppressedByDebug(timeline, client) || claimed(timeline) || !modifierActive(timeline)) return;
        if (net.ethrocky.pane.runtime.PaneOverlay.wantsKeyboard()
                ? !net.ethrocky.pane.runtime.PaneOverlay.cursorActive()
                : !net.luminary.ui.LuminaryPaneEditor.hasEditPermission()) return;
        for (KeyMapping other : client.options.keyMappings) {
            if (!PANE_TOGGLE.equals(other.getName())) continue;
            InputConstants.Key bound = boundKey(other);
            if (bound.getType() != key.getType() || bound.getValue() != key.getValue() || !modifierActive(other)) continue;
            while (other.consumeClick()) { }
        }
    }

    private static java.util.Set<KeyMapping> gameBinds;

    /** The game's own binds: the KeyMapping fields of Options, found by type because Fabric runs
     *  with intermediary field names. Its full list, keyMappings, also holds every mod's binds. */
    private static java.util.Set<KeyMapping> gameBinds(Minecraft client) {
        if (gameBinds != null) return gameBinds;
        java.util.Set<KeyMapping> found = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (java.lang.reflect.Field f : net.minecraft.client.Options.class.getFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            try {
                Object value = f.get(client.options);
                if (value instanceof KeyMapping single) found.add(single);
                else if (value instanceof KeyMapping[] many && many != client.options.keyMappings) {
                    found.addAll(java.util.Arrays.asList(many));
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // A field that can't be read is left out; its bind then gives way like a mod's.
            }
        }
        return gameBinds = found;
    }

    /** A bind placed on the debug modifier itself must still fire, or it could never fire at all. */
    private static boolean suppressedByDebug(KeyMapping binding, Minecraft client) {
        return debugModifierHeld(client) && !isDebugModifierKey(binding, client);
    }

    private static boolean isDebugModifierKey(KeyMapping binding, Minecraft client) {
        InputConstants.Key key = boundKey(binding);
//? if <1.21.11 {
        return key.getType() == InputConstants.Type.KEYSYM && key.getValue() == GLFW.GLFW_KEY_F3;
//?} else {
        /*InputConstants.Key mod = boundKey(client.options.keyDebugModifier);
        return key.getType() == mod.getType() && key.getValue() == mod.getValue();
*///?}
    }

    /** The raw poll ignores modifiers, so F3+H, F3+G and the like would also fire our binds.
     *  Any press made while the debug modifier is held belongs to vanilla's debug combos.
     *  The modifier is fixed to F3 before 1.21.11; from then on it is a rebindable option. */
    private static boolean debugModifierHeld(Minecraft client) {
//? if <1.21.9 {
        return InputConstants.isKeyDown(client.getWindow().getWindow(), GLFW.GLFW_KEY_F3);
//?} else if <1.21.11 {
        /*return InputConstants.isKeyDown(client.getWindow(), GLFW.GLFW_KEY_F3);
*///?} else {
        /*return keyHeld(client.options.keyDebugModifier, client);
*///?}
    }

    /** The key {@code binding} is set to now, as the Controls screen shows it, without any modifier. */
    public static InputConstants.Key boundKey(KeyMapping binding) {
//? if fabric {
        return KeyBindingHelper.getBoundKeyOf(binding);
//?} else {
        /*return binding.getKey();   // NeoForge patches the accessor onto KeyMapping
*///?}
    }

    /** The bind's key is held, polled straight from the window, and on NeoForge its modifier too. */
    private static boolean pollDown(KeyMapping binding, Minecraft client) {
        return modifierActive(binding) && keyHeld(binding, client);
    }

    /** NeoForge binds can carry a modifier (Ctrl+Y). The raw poll only sees the key, so without this
     *  check a bind set to Ctrl+Y would also fire on a bare Y. NeoForge decides it, as for its own binds:
     *  the bind's Ctrl, Shift or Alt is held. Luminary's binds with no modifier always pass, as they
     *  are in every context. Fabric's binds carry no modifier, so it is always true there. The second
     *  editor key and the free-mouse key use it to tell whether another Luminary bind on their key
     *  takes a press they share. */
    public static boolean modifierActive(KeyMapping binding) {
//? if neoforge {
        /*return binding.getKeyModifier().isActive(binding.getKeyConflictContext());
*///?} else {
        return true;
//?}
    }

    /** The bind's key is held, polled straight from the window, with no look at any modifier. */
    private static boolean keyHeld(KeyMapping binding, Minecraft client) {
        InputConstants.Key key = boundKey(binding);
//? if <1.21.9 {
        long window = client.getWindow().getWindow();
//?}
        if (key.getType() == InputConstants.Type.KEYSYM) {
            int code = key.getValue();
//? if <1.21.9 {
            return code != GLFW.GLFW_KEY_UNKNOWN && InputConstants.isKeyDown(window, code);
//?} else {

            /*return code != GLFW.GLFW_KEY_UNKNOWN && InputConstants.isKeyDown(client.getWindow(), code);
*///?}
        }
        if (key.getType() == InputConstants.Type.MOUSE) {
//? if <1.21.9 {
            return GLFW.glfwGetMouseButton(window, key.getValue()) == GLFW.GLFW_PRESS;
//?} else {

            /*return GLFW.glfwGetMouseButton(client.getWindow().handle(), key.getValue()) == GLFW.GLFW_PRESS;
*///?}
        }
        return binding.isDown();
    }
}
