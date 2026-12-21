package net.luminary.ui;

import net.ethrocky.pane.core.Component;
import net.ethrocky.pane.core.Rect;
import net.ethrocky.pane.core.Size;
import net.ethrocky.pane.core.State;
import net.ethrocky.pane.core.UiEvent;
import net.ethrocky.pane.core.layout.Flex;
import net.ethrocky.pane.core.style.Style;
import net.ethrocky.pane.core.style.Theme;
import net.ethrocky.pane.render.PaneRenderer;
import net.ethrocky.pane.runtime.PaneOverlay;
import net.ethrocky.pane.widget.Button;
import net.ethrocky.pane.widget.ColorPicker;
import net.ethrocky.pane.widget.Label;
import net.ethrocky.pane.widget.NumberField;
import net.ethrocky.pane.widget.Panel;
import net.ethrocky.pane.widget.TextInput;
import net.ethrocky.pane.widget.Window;
import net.luminary.light.LuminaryLight;
import net.luminary.render.shadow.GoboTexture;

import java.util.Arrays;

/**
 * Paint-your-own projector gobo on Pane. A pixel canvas
 * that saves straight to config/luminary/projectors as a PNG, applies it to the selected
 * projector, and uploads it to the server so everyone sees the same pattern.
 */
public final class LuminaryPaneGobo {
    private static final int N = 64;   // canvas is N x N cells

    private static Window window;
    private static final int[] canvas = new int[N * N];   // 0xRRGGBB per cell, 0 = mask (no light)

    private static final State<Integer> paintColor = State.of(0xFFFFFF);
    private static final State<Float> brush = State.of(2f);
    private static final State<String> saveName = State.of("gobo1");
    private static final State<String> status = State.of("Black = no light. Paint white where light passes.");

    private LuminaryPaneGobo() {
    }

    /** Opens the designer or brings it to the front; never toggles it closed. */
    static void show() {
        if (window == null) window = build();
        PaneOverlay.removeWindow(window);
        PaneOverlay.addWindow(window);
        PaneWindows.keepOnScreen(window);   // opens at x 340, past the edge at GUI scale 3
    }

    static void close() {
        PaneWindows.interrupt(window);
        if (window != null) PaneOverlay.removeWindow(window);
    }

    /** A press held in the designer will get no release: drop it. */
    static void interrupt() {
        PaneWindows.interrupt(window);
    }

    static boolean isShown() {
        return window != null && PaneOverlay.hasWindow(window);
    }

    /** The editor is closing with a press still held: end it without a click. */
    static void releaseHeld() {
        if (isShown()) PaneWindows.releaseHeld(window);
    }

    private static Window build() {
        // y = 8: Pane caps a window's height at the screen height minus 8 without allowing
        // for its top position, so a lower window loses its bottom controls off screen.
        Window win = PaneWindows.mouseHint(Window.of("Gobo Designer").at(340, 8));
        win.style().width(300);
        win.closable(LuminaryPaneGobo::close);

        win.add(Label.of("Paint colour").dim(true));
        win.add(ColorPicker.of(paintColor));

        Panel quick = row(win);
        quick.add(Button.of("White").onClick(() -> paintColor.set(0xFFFFFF)));
        quick.add(Button.of("Black").onClick(() -> paintColor.set(0x000000))
                .tooltip(Tooltips.wrap("Black = no light. Paint black to erase.")));
        quick.add(Button.of("Clear").onClick(LuminaryPaneGobo::clearCanvas));
        quick.add(Button.of("Fill").onClick(() -> Arrays.fill(canvas, packed())));

        Panel brushRow = row(win);
        brushRow.add(Label.of("Brush").dim(true));
        TextInput brushField = NumberField.of(brush, 1f, 6f);
        brushField.style(Style.empty().width(40));
        brushRow.add(brushField);

        win.add(new PaintCanvas());

        win.add(labeled("File name", TextInput.of(saveName)));
        Panel saveRow = row(win);
        saveRow.add(Button.of("Save + Apply").onClick(LuminaryPaneGobo::save)
                .tooltip(Tooltips.wrap("Saves a PNG to config/luminary/projectors and applies it to the selected projector")));
        win.add(Label.of(status).dim(true));
        return win;
    }

    private static Panel row(Window win) {
        Panel r = Panel.row();
        r.style(Style.empty().padding(0).gap(4));
        r.align(Flex.Align.CENTER);
        win.add(r);
        return r;
    }

    private static Component labeled(String text, Component control) {
        Panel p = Panel.column();
        p.style(Style.empty().padding(0).gap(1));
        p.align(Flex.Align.STRETCH);
        p.add(Label.of(text).dim(true));
        p.add(control);
        return p;
    }

    private static int packed() {
        return paintColor.get() & 0xFFFFFF;
    }

    /** {@code /luminary gobodesigner save}: Save + Apply under {@code name}, applied to the light with
     *  {@code lightId} instead of the editor's selection. {@code named}: a light was given, so a
     *  missing one is said rather than the canvas going to no light. */
    static void saveAs(String name, java.util.UUID lightId, boolean named) {
        saveName.set(name);
        LuminaryLight light = lightId == null ? null : net.luminary.LuminaryModClient.getLight(lightId);
        if (named && light == null) {
            status.set("That light is gone, so the gobo wasn't saved.");
            return;
        }
        save(light);
    }

    /** {@code /luminary gobodesigner clear}: the Clear button. Every cell goes back to black, no light. */
    static void clearCanvas() {
        Arrays.fill(canvas, 0);
    }

    /** {@code /luminary gobodesigner fill <colour>}: picks {@code rgb} as the paint colour and presses
     *  Fill, so every cell takes it. Black is no light, as on the canvas. */
    static void fillCanvas(int rgb) {
        paintColor.set(rgb & 0xFFFFFF);
        Arrays.fill(canvas, packed());
    }

    private static void save() {
        save(LuminaryPaneEditor.selectedLight());
    }

    private static void save(LuminaryLight light) {
        String name = saveName.get().trim();
        if (name.isEmpty()) {
            status.set("Give it a file name first.");
            return;
        }
        String file = GoboTexture.saveGobo(name, N, canvas);
        if (file == null) {
            status.set("Save failed - see the log.");
            return;
        }
        if (light != null && light.isLocked()) {
            // The server refuses gobo changes on a locked light, so don't claim it was applied.
            net.luminary.render.shadow.GoboTexture.uploadGoboIfLocal(file);
            status.set("Saved " + file + " (" + light.getName() + " is locked, not applied)");
        } else if (light != null) {
            LuminaryPaneEditor.sendGobo(light.getId(), -1, file);   // one undo step; the PNG stays saved
            net.luminary.render.shadow.GoboTexture.uploadGoboIfLocal(file);   // share it with the server
            status.set("Saved " + file + " and applied to " + light.getName());
        } else {
            net.luminary.render.shadow.GoboTexture.uploadGoboIfLocal(file);
            status.set("Saved " + file + " (select a projector to apply it)");
        }
    }

    /** The pixel grid: drag to paint with the current colour and brush size. */
    private static final class PaintCanvas extends Component {
        private boolean painting;

        @Override
        protected void interrupt() {
            painting = false;
        }

        @Override
        public Size measure(TextMeasurer tm) {
            int size = style().width != null ? style().width : 256;
            return new Size(size, size);
        }

        private void paintAt(double mx, double my) {
            Rect b = bounds();
            double cell = b.w() / (double) N;
            int cx = (int) ((mx - b.x()) / cell);
            int cy = (int) ((my - b.y()) / cell);
            int radius = Math.round(brush.get()) - 1;
            int color = packed();
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    int nx = cx + dx, ny = cy + dy;
                    if (nx >= 0 && nx < N && ny >= 0 && ny < N) canvas[ny * N + nx] = color;
                }
            }
        }

        @Override
        protected boolean handleMouse(UiEvent.Mouse e) {
            switch (e.kind()) {
                case DOWN -> {
                    if (e.inside(bounds())) {
                        painting = true;
                        paintAt(e.x(), e.y());
                        return true;
                    }
                }
                case MOVE -> {
                    if (painting) {
                        paintAt(e.x(), e.y());
                        return true;
                    }
                }
                case UP -> {
                    if (painting) {
                        painting = false;
                        return true;
                    }
                }
                default -> { }
            }
            return false;
        }

        @Override
        protected void paintSelf(PaneRenderer r, Theme theme) {
            Rect b = bounds();
            r.fill(b, 0xFF282828);            // masked cells show this backdrop
            double cell = b.w() / (double) N;
            for (int y = 0; y < N; y++) {
                for (int x = 0; x < N; x++) {
                    int c = canvas[y * N + x];
                    if (c == 0) continue;      // mask: nothing drawn
                    int px = b.x() + (int) (x * cell);
                    int py = b.y() + (int) (y * cell);
                    int pw = Math.max(1, (int) ((x + 1) * cell) - (int) (x * cell));
                    int ph = Math.max(1, (int) ((y + 1) * cell) - (int) (y * cell));
                    r.fill(new Rect(px, py, pw, ph), 0xFF000000 | c);
                }
            }
            r.border(b, theme.border(), 1);
        }
    }
}
