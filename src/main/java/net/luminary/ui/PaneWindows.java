package net.luminary.ui;

import net.ethrocky.pane.core.Component;
import net.ethrocky.pane.core.UiEvent;
import net.ethrocky.pane.widget.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;

/** Helpers for the editor's side windows. */
final class PaneWindows {

    private PaneWindows() {}

    /** Has the hint Pane shows in {@code w}'s title bar while the game has the mouse name Luminary's
     *  free-mouse key, which frees the mouse for every Luminary window, as it is bound now. With that
     *  key unbound the hint names Pane's own toggle key, which works too. Returns {@code w}. */
    static Window mouseHint(Window w) {
        return w.lockedHintKey(() -> {
            net.minecraft.client.KeyMapping key = net.luminary.config.LuminaryConfig.FREE_MOUSE_KEY;
            return key == null || key.isUnbound() ? null : key.getTranslatedKeyMessage().getString();
        });
    }

    /**
     * Pulls the window left until its whole width is on screen, measuring its real width (bounds
     * are a frame stale), for a window placed near the right edge or one that grows wider after
     * it opens (the patcher's status line). Pane also keeps windows on screen itself each time it
     * lays one out, width included, before it draws it, so this is redundant but harmless: it
     * only moves the window a little sooner.
     */
    static void keepOnScreen(Window w) {
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        int width = w.measure(new Component.TextMeasurer() {
            @Override public int width(String s) { return font.width(s); }
            @Override public int height() { return font.lineHeight; }
        }).w();
        int screenW = mc.getWindow().getGuiScaledWidth();
        int x = Math.max(0, Math.min(w.posX(), screenW - width));
        if (x != w.posX()) w.at(x, w.posY());
    }

    /** Lets go of a press held on {@code w} without clicking anything. The release comes from far
     *  outside every window, so a held button or checkbox doesn't fire, while a slider, colour
     *  picker, scroll bar or window drag ends. Pane resets its own press count when the game takes
     *  the mouse back. */
    static void releaseHeld(Window w) {
        if (w != null) w.onMouse(UiEvent.Mouse.up(-1.0e6, -1.0e6, 0, 0));
    }

    /** Drops every press or drag held anywhere in {@code w}, whichever mouse button holds it,
     *  without clicking or keeping anything. Pane ends a widget's gesture when it is disabled,
     *  so the window is switched off and straight back on. For a press whose release will
     *  never reach the window: it closed, or the game or a screen took the mouse. */
    static void interrupt(Window w) {
        if (w != null) w.enabled(false).enabled(true);
    }
}
