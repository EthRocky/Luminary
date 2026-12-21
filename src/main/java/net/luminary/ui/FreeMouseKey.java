package net.luminary.ui;

import com.mojang.blaze3d.platform.InputConstants;
import net.ethrocky.pane.runtime.PaneOverlay;
import net.luminary.config.LuminaryConfig;
import net.luminary.config.RobustKeybind;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/**
 * The free-mouse key ({@code key.luminary.free_mouse}, Y by default, in the Luminary section of
 * Controls). It frees the mouse to click in Luminary's windows, or locks it back to the game.
 * <p>
 * The editor keys and the timeline key free the mouse too as they open their windows, but they also
 * close them, and the mouse locks again once no Luminary window is left. After this key or Pane's
 * toggle locks the mouse, the editor key closes the editor; only a lock from a click on the world
 * leaves the editor key freeing the mouse (LuminaryPaneEditor.toggle). This key frees or locks it
 * with the windows left as they are. The key players used to free it was Pane's Toggle Pane overlay,
 * which Controls lists outside Luminary's section. A game folder set up by an older Pane still has
 * that key saved on P, the game's Social Interactions key, so one press did both. This key is
 * Luminary's own, on a key no game bind uses.
 * <p>
 * It works as Pane's toggle does, for Luminary's windows. While Pane holds the mouse, a press locks
 * it back to the game. While the game has the mouse, a press frees it if a Luminary window is up;
 * with nothing to click it does nothing, so the mouse is never freed over an empty screen. While
 * Pane holds the mouse, a press with Ctrl held does nothing, as Ctrl+Y is the editor's redo (a
 * NeoForge bind set to Ctrl plus a key is the exception, as it is always pressed with Ctrl). While
 * the game has the mouse it still frees it with Ctrl held, as Ctrl is also the game's sprint key
 * (RobustKeybind lets the key through then, as it does Grab). It does nothing while a Pane widget
 * or dialog has the keyboard (PaneOverlay.wantsKeyboard: a text field or a dropdown, say, while the
 * pointer is Pane's, or an open dialog), or had it at the tick before, so a Y typed in a light name is only typed, also when
 * the field lets go of the keyboard in the same tick. Held down, it counts once: the game's key
 * repeat doesn't flip the mouse back and forth.
 * <p>
 * Pane's cursor flag decides, as it does for Pane's toggle, not the game's own grab state
 * (LuminaryPaneEditor.gameHasMouse).
 * The flag can say locked while the mouse is free (a grab the game refused, or another mod such as
 * Axiom freed it). A press then hands the mouse to Pane with no change on screen, and
 * the next press locks it. Locking straight away would mean grabbing the mouse from under another
 * mod that freed it for its own editor.
 * <p>
 * One press must never free the mouse and lock it again. So the key leaves the press alone when
 * the editor key, the second editor key or the timeline key is on the same key and takes it (they
 * free or lock the mouse themselves, see LuminaryPaneEditor.toggle and LuminaryPaneTimeline.toggle),
 * and when Pane's toggle is on the same key, as Pane's own handler then acts on it. The loaders run
 * this key and the timeline key in a different order within a tick, so without that the same press
 * would end free on one loader and locked on the other.
 * <p>
 * Of those Luminary keys, the timeline key without edit permission is passed over, and this key acts
 * as it would alone, as the timeline key can't open the window then, only show a toast saying so.
 * The test is the permission alone, never whether the window is open, as the timeline key may
 * already have closed it when this runs (NeoForge runs that key first), so the answer is the same
 * on both loaders. With the permission lost while the timeline is open, the timeline key closes the
 * window on the same press, and both loaders still end with the mouse in the same state, unless
 * another mod freed the mouse while Pane's flag says locked: Fabric, where this key runs first, then
 * gives the mouse to the game, and NeoForge leaves it with that mod. A Ctrl+Z
 * or Ctrl+Y the editor holds back from a Luminary key on the bare key is still left to that key,
 * so neither acts on it (see luminaryKeyTakes).
 * <p>
 * Before 1.21.9 on Fabric the game gives a press to one bind on its key only. A press any frame sees
 * still reaches every Luminary bind on the key through RobustKeybind's own poll, but a tap so short
 * that no frame sees it, or any press on a key with no key code, reaches only the bind the game
 * picked. When that is this key and it leaves the press to one of those Luminary keys, the press
 * does nothing. Client thread only, from LuminaryPaneEditor.paneTick.
 */
public final class FreeMouseKey {

    /** Pane's Toggle Pane overlay bind, found by name: Luminary doesn't name Pane's entry classes. */
    private static final String PANE_TOGGLE = "key.pane.toggle";

    private static RobustKeybind bind;
    /** A Pane widget or dialog had the keyboard at the last tick, so a press waiting now may have been typed. */
    private static boolean typedLastTick;

    private FreeMouseKey() {
    }

    /** Every client tick, from LuminaryPaneEditor.paneTick. The press is always drained, also while
     *  typing, so a press ignored now isn't replayed later. */
    public static void tick() {
        if (bind == null) {
            if (LuminaryConfig.FREE_MOUSE_KEY == null) return;
            bind = new RobustKeybind(LuminaryConfig.FREE_MOUSE_KEY);
        }
        Minecraft client = Minecraft.getInstance();
        boolean typing = PaneOverlay.wantsKeyboard() || typedLastTick;
        typedLastTick = PaneOverlay.wantsKeyboard();
        if (!bind.consumeFreshPress(client) || typing) return;
        KeyMapping self = LuminaryConfig.FREE_MOUSE_KEY;
        if (luminaryKeyTakes(self)) return;
        if (paneTakesPress(client, self)) return;
        if (PaneOverlay.cursorActive()) {
            // Ctrl+Y is the editor's redo, not a lock. A bind set to Ctrl plus a key (NeoForge only)
            // is always pressed with Ctrl, so that one still locks.
            if (ctrlDown() && !RobustKeybind.wantsCtrl(self)) return;
            lock();
        } else {
            free();
        }
    }

    /** True while Pane holds the mouse (its cursor flag, as the key reads it). */
    public static boolean isFree() {
        return PaneOverlay.cursorActive();
    }

    /**
     * {@code /luminary mouse free|lock|toggle}, once no screen is open (ClientActions holds it until
     * then): what a press of this key does, without the key's checks for other keys on the same key,
     * Ctrl or typing. "free" frees the mouse when a Luminary window is up, "lock" gives it back to the
     * game, and "toggle" does whichever this key would. Anything else does nothing.
     */
    static void command(String how) {
        boolean free = PaneOverlay.cursorActive();
        switch (how) {
            case "free" -> { if (!free) free(); }
            case "lock" -> { if (free) lock(); }
            case "toggle" -> { if (free) lock(); else free(); }
            default -> { }
        }
    }

    /** Gives the mouse back to the game. A press held on a gizmo handle would lose its release once
     *  the game has the mouse, and the drag would carry on, so it ends here as it does when the editor
     *  closes. Pane ends the presses held in its windows itself. */
    private static void lock() {
        net.luminary.render.LuminaryGizmo.endPointerDrag();
        PaneOverlay.toggleCursor();
    }

    /** Frees the mouse for Luminary's windows; with none on screen it does nothing, so the mouse is
     *  never freed over an empty screen. */
    private static void free() {
        if (LuminaryPaneEditor.anyWindowShown()) PaneOverlay.toggleCursor();
    }

    /** {@code other} is on the same key and takes this press itself. On NeoForge a bind set to
     *  Ctrl+Y ignores a bare Y, and this key then acts alone; Fabric binds have no modifier. */
    private static boolean takesPress(KeyMapping self, KeyMapping other) {
        return other != null && sameKey(self, other) && RobustKeybind.modifierActive(other);
    }

    /** The editor key, the second editor key or the timeline key is on the same key and takes this
     *  press. The timeline key takes it only with edit permission. A Ctrl+Z or Ctrl+Y the editor
     *  holds back from those keys still counts as theirs, so this key leaves it too: on Fabric this
     *  runs before the client tick ages the editor's claims (RobustKeybind.beginTick), so a claim
     *  read here could be one those keys no longer see, and both would act on one press. */
    private static boolean luminaryKeyTakes(KeyMapping self) {
        return takesPress(self, LuminaryConfig.EDITOR_KEY)
                || takesPress(self, LuminaryConfig.ALTERNATE_EDITOR_KEY)
                || (takesPress(self, LuminaryConfig.ANIMATION_KEY) && LuminaryPaneEditor.hasEditPermission());
    }

    /** Pane's toggle is on the same key and hears this press, so its handler frees or locks the
     *  mouse on it. Before 1.21.9 on Fabric the game gives a press to one bind on its key only: when
     *  this bind had it, Pane's didn't, and this key acts. */
    private static boolean paneTakesPress(Minecraft client, KeyMapping self) {
        if (client.options == null) return false;
        for (KeyMapping other : client.options.keyMappings) {
            if (!PANE_TOGGLE.equals(other.getName())) continue;
            if (!takesPress(self, other)) return false;
//? if fabric && <1.21.9 {
            if (bind.clickFromGame()) return false;
//?}
            return true;
        }
        return false;
    }

    private static boolean sameKey(KeyMapping a, KeyMapping b) {
        InputConstants.Key ka = RobustKeybind.boundKey(a);
        InputConstants.Key kb = RobustKeybind.boundKey(b);
        return ka.getType() == kb.getType() && ka.getValue() == kb.getValue();
    }

    /** Either Ctrl key is held, read from the window as the editor's own undo and redo check does. */
    private static boolean ctrlDown() {
        return keyDown(GLFW.GLFW_KEY_LEFT_CONTROL) || keyDown(GLFW.GLFW_KEY_RIGHT_CONTROL);
    }

    private static boolean keyDown(int key) {
//? if <1.21.9 {
        return InputConstants.isKeyDown(Minecraft.getInstance().getWindow().getWindow(), key);
//?} else {
        /*return InputConstants.isKeyDown(Minecraft.getInstance().getWindow(), key);
*///?}
    }
}
