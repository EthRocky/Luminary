package net.luminary.ui;

import net.ethrocky.pane.core.Component;
import net.ethrocky.pane.core.Focus;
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
import net.ethrocky.pane.widget.Checkbox;
import net.ethrocky.pane.widget.ColorPicker;
import net.ethrocky.pane.widget.Dropdown;
import net.ethrocky.pane.widget.Label;
import net.ethrocky.pane.widget.NumberField;
import net.ethrocky.pane.widget.Panel;
import net.ethrocky.pane.widget.TextInput;
import net.ethrocky.pane.widget.Window;
import net.luminary.LuminaryModClient;
import net.luminary.light.LuminaryLight;
import net.luminary.light.LuminaryLight.AnimKeyframe;
import net.luminary.light.LuminaryLight.AnimSequence;
import net.luminary.light.LuminaryLight.FalloffProfile.EaseCurve;
import net.luminary.network.packets.SetAnimSequenceC2SPacket;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * Keyframe timeline on Pane. Edits the light selected in the Pane editor. One lane
 * for each animated track that a keyframe drives (up to ten), each with its own
 * curve and square key markers; the keyframe editor below exposes all animated
 * properties. Every change sends the full sequence packet, so the server plays the
 * animation for everyone.
 */
public final class LuminaryPaneTimeline {
    private static final List<String> EASES = List.of("Linear", "Ease In", "Ease Out", "Ease In/Out");

    private static Window window;
    private static TimelineStrip strip;

    private static AnimSequence seq = new AnimSequence(true);
    /** The light is locked and an edit was refused: the next tick reloads its timeline, putting
     *  back what the window changed on screen. */
    private static boolean reloadNextTick;
    /** The light's timeline as this client last saw it, and the timelines this window has sent since
     *  (null for none), oldest first. A change to the light's timeline that is none of those came
     *  from a command, the API or another player: the window loads it, or its next edit would send
     *  the old copy back over it. */
    private static AnimSequence seenSeq;
    private static final List<AnimSequence> sentSeqs = new ArrayList<>();
    private static UUID seqLightId;
    private static int selectedKf = -1;
    private static float playTick;
    private static boolean playing;
    private static long lastPlayMs;
    /** True while code (not the user) is writing the keyframe states. */
    private static boolean kfLoading;

    private static final State<String> header = State.of("No light selected");
    private static final State<Boolean> loop = State.of(true);
    private static final State<Float> duration = State.of(0f);
    private static final State<String> kfInfo = State.of("No keyframe selected");
    private static final State<Float> kfTick = State.of(0f);
    private static final State<Float> kfBrightness = State.of(1f);
    private static final State<Integer> kfColor = State.of(0xFFFFFF);
    private static final State<String> kfEase = State.of(EASES.get(0));
    private static final State<Float> kfPosX = State.of(0f);
    private static final State<Float> kfPosY = State.of(0f);
    private static final State<Float> kfPosZ = State.of(0f);
    private static final State<Float> kfDirX = State.of(0f);
    private static final State<Float> kfDirY = State.of(-1f);
    private static final State<Float> kfDirZ = State.of(0f);

    private LuminaryPaneTimeline() {
    }

    static void init() {
        loop.onChange(v -> {
            if (kfLoading) return;
            seq.loop = v;
            sendSeq();
        });
        duration.onChange(v -> {
            if (kfLoading) return;
            seq.durationTicks = Math.max(0, Math.round(v));
            sendSeq();
        });
        kfTick.onChange(v -> editKf(kf -> kf.tickOffset = Math.max(0, Math.round(v))));
        // NaN or infinity typed in a box is ignored: it would play for every player.
        kfBrightness.onChange(v -> {
            if (v != null && Float.isFinite(v)) editKf(kf -> kf.brightness = v);
        });
        kfColor.onChange(rgb -> editKf(kf -> {
            kf.r = ((rgb >> 16) & 0xFF) / 255f;
            kf.g = ((rgb >> 8) & 0xFF) / 255f;
            kf.b = (rgb & 0xFF) / 255f;
        }));
        kfEase.onChange(v -> editKf(kf ->
                kf.ease = EaseCurve.values()[Math.max(0, EASES.indexOf(v))]));
        kfPosX.onChange(v -> { if (v != null && Float.isFinite(v)) editKf(kf -> { if (kf.hasPos()) kf.posX = v; }); });
        kfPosY.onChange(v -> { if (v != null && Float.isFinite(v)) editKf(kf -> { if (kf.hasPos()) kf.posY = v; }); });
        kfPosZ.onChange(v -> { if (v != null && Float.isFinite(v)) editKf(kf -> { if (kf.hasPos()) kf.posZ = v; }); });
        kfDirX.onChange(v -> { if (v != null && Float.isFinite(v)) editKf(kf -> { if (kf.hasDir()) kf.dirX = v; }); });
        kfDirY.onChange(v -> { if (v != null && Float.isFinite(v)) editKf(kf -> { if (kf.hasDir()) kf.dirY = v; }); });
        kfDirZ.onChange(v -> { if (v != null && Float.isFinite(v)) editKf(kf -> { if (kf.hasDir()) kf.dirZ = v; }); });
    }

    /** Opens the timeline window on the light selected in the editor, or closes it when it is open.
     *  Opening needs edit permission (a toast says so otherwise) and reloads the light's timeline,
     *  which may have changed while the window was shut. It opens with the mouse free, as the editor
     *  does, on both loaders, so the window takes a click straight away. Closing gives the mouse back
     *  to the game when no other Luminary window is left (see {@link #lockMouseIfLast}). The timeline
     *  key, the window's x and {@code /luminary timeline} call it. Client thread only. */
    public static void toggle() {
        if (window == null) window = build();
        if (!PaneOverlay.hasWindow(window)) {
            if (!LuminaryPaneEditor.requireEditPermission()) return;
            // The light's timeline may have changed while the window was shut.
            loadFrom(LuminaryPaneEditor.selectedLightId());
            PaneOverlay.addWindow(window);
            PaneWindows.keepOnScreen(window);   // opens at x 300, past the edge at GUI scale 3
            if (!PaneOverlay.cursorActive()) PaneOverlay.toggleCursor();
        } else {
            PaneWindows.interrupt(window);
            PaneOverlay.removeWindow(window);
            lockMouseIfLast();
        }
    }

    /** {@code /luminary timeline} and {@code timeline open}: opens the window as the key does, or,
     *  when it is already open and the game has the mouse, frees the mouse for it, as
     *  {@code /luminary editor} does for the editor. Never closes it. */
    static void open() {
        if (!isShown()) {
            toggle();
        } else if (!PaneOverlay.cursorActive()) {
            PaneOverlay.toggleCursor();
        }
    }

    /** Whatever is still held in the window is dropped first: a keyframe drag or ruler scrub is
     *  undone, not sent. When this closed the window, the mouse goes back to the game as when the key
     *  closes it; a window that was already shut leaves the mouse alone, as the editor's close does. */
    static void close() {
        boolean wasShown = isShown();
        PaneWindows.interrupt(window);
        if (window != null) PaneOverlay.removeWindow(window);
        playing = false;
        if (wasShown) lockMouseIfLast();
    }

    /** With the timeline shut and no other Luminary window up, there is nothing left to click, so
     *  the mouse goes back to the game if Pane had freed it, as it does when the editor closes. A
     *  gizmo drag held with the mouse ends first, as its release would go to the game. Pane does
     *  nothing while a screen is open or no world is loaded. */
    private static void lockMouseIfLast() {
        if (!PaneOverlay.cursorActive() || LuminaryPaneEditor.anyWindowShown()) return;
        net.luminary.render.LuminaryGizmo.endPointerDrag();
        PaneOverlay.toggleCursor();
    }

    /** A press held in the timeline will get no release: drop it. */
    static void interrupt() {
        PaneWindows.interrupt(window);
    }

    static boolean isShown() {
        return window != null && PaneOverlay.hasWindow(window);
    }

    /** Called from the editor's tick: follow its selection, advance playback. */
    static void tick() {
        if (window == null || !PaneOverlay.hasWindow(window)) return;

        UUID sel = LuminaryPaneEditor.selectedLightId();
        if (!java.util.Objects.equals(sel, seqLightId) || reloadNextTick) {
            reloadNextTick = false;
            loadFrom(sel);
        } else if (seqLightId != null && !strip.live() && !LuminaryPaneEditor.draggingInPane()
                && Focus.current() == null) {
            // Not under a drag or while a box is typed in: the check waits for the next quiet tick.
            followServer();
        }

        if (playing) {
            long now = System.currentTimeMillis();
            playTick += (now - lastPlayMs) * 20f / 1000f;
            lastPlayMs = now;
            int total = Math.max(1, seq.getTotalTicks());
            if (playTick > total) {
                if (seq.loop) playTick %= total;
                else {
                    playTick = total;
                    playing = false;
                }
            }
        }
    }

    private static void loadFrom(UUID id) {
        if (strip != null) strip.cancel();   // a drag belongs to the sequence going away
        seqLightId = id;
        selectedKf = -1;
        LuminaryLight light = id == null ? null : LuminaryModClient.getLight(id);
        AnimSequence existing = light != null ? light.getAnimSequence() : null;
        // The preview plays when the light's timeline does, so Play/Stop starts out in step with it.
        playing = existing != null && light.isAnimSeqPlaying();
        playTick = 0f;
        lastPlayMs = System.currentTimeMillis();
        seq = new AnimSequence(existing == null || existing.loop);
        if (existing != null) {
            seq.durationTicks = existing.durationTicks;
            for (AnimKeyframe kf : existing.keyframes) seq.keyframes.add(copyOf(kf));
        }
        seenSeq = copyOfSeq(existing);
        sentSeqs.clear();
        kfLoading = true;
        header.set(light == null ? "No light selected - pick one in the editor"
                : "Animating: " + light.getName());
        loop.set(seq.loop);
        duration.set((float) seq.durationTicks);
        kfLoading = false;
        syncKfStates();
    }

    /** A locked light keeps its timeline, as the server insists: says so, and the next tick puts
     *  the window back to the light's own keyframes. */
    private static boolean refuseLocked() {
        LuminaryLight light = LuminaryModClient.getLight(seqLightId);
        if (light == null || !LuminaryPaneEditor.refuseIfLocked(light)) return false;
        reloadNextTick = true;
        return true;
    }

    private static AnimKeyframe copyOf(AnimKeyframe kf) {
        AnimKeyframe copy = new AnimKeyframe(kf.tickOffset, kf.brightness, kf.r, kf.g, kf.b, kf.ease);
        copy.posX = kf.posX; copy.posY = kf.posY; copy.posZ = kf.posZ;
        copy.dirX = kf.dirX; copy.dirY = kf.dirY; copy.dirZ = kf.dirZ;
        return copy;
    }

    /** Follows the light's timeline on the client: the server's copy of an edit sent from here is
     *  taken as it is, anything else is loaded into the window. */
    private static void followServer() {
        LuminaryLight light = LuminaryModClient.getLight(seqLightId);
        if (light == null) return;   // the editor drops the selection, and the window follows it
        AnimSequence now = light.getAnimSequence();
        if (sameSeq(now, seenSeq)) return;
        for (int i = 0; i < sentSeqs.size(); i++) {
            if (sameSeq(now, sentSeqs.get(i))) {
                sentSeqs.subList(0, i + 1).clear();
                seenSeq = copyOfSeq(now);
                return;
            }
        }
        loadFrom(seqLightId);
    }

    private static AnimSequence copyOfSeq(AnimSequence s) {
        if (s == null) return null;
        AnimSequence copy = new AnimSequence(s.loop);
        copy.durationTicks = s.durationTicks;
        for (AnimKeyframe kf : s.keyframes) copy.keyframes.add(copyOf(kf));
        return copy;
    }

    /** Same loop, length and keys in the same order. NaN (a key without that track) equals NaN. */
    private static boolean sameSeq(AnimSequence a, AnimSequence b) {
        if (a == null || b == null) return a == b;
        if (a.loop != b.loop || a.durationTicks != b.durationTicks || a.keyframes.size() != b.keyframes.size()) {
            return false;
        }
        for (int i = 0; i < a.keyframes.size(); i++) {
            AnimKeyframe x = a.keyframes.get(i), y = b.keyframes.get(i);
            if (x.tickOffset != y.tickOffset || x.ease != y.ease
                    || Float.compare(x.brightness, y.brightness) != 0
                    || Float.compare(x.r, y.r) != 0 || Float.compare(x.g, y.g) != 0 || Float.compare(x.b, y.b) != 0
                    || Float.compare(x.posX, y.posX) != 0 || Float.compare(x.posY, y.posY) != 0
                    || Float.compare(x.posZ, y.posZ) != 0 || Float.compare(x.dirX, y.dirX) != 0
                    || Float.compare(x.dirY, y.dirY) != 0 || Float.compare(x.dirZ, y.dirZ) != 0) {
                return false;
            }
        }
        return true;
    }

    // ---- window ----

    private static Window build() {
        // y = 8: Pane caps a window's height at the screen height minus 8 without allowing
        // for its top position, so a lower window loses its bottom controls off screen.
        Window win = PaneWindows.mouseHint(Window.of("Luminary Timeline").at(300, 8));
        win.style().width(300);
        win.closable(LuminaryPaneTimeline::toggle);

        win.add(Label.of(header).dim(true));
        strip = new TimelineStrip();
        win.add(strip);

        Panel transport = row(win);
        transport.add(Button.of("Play/Stop").onClick(LuminaryPaneTimeline::togglePlay));
        transport.add(Button.of("Reset").onClick(() -> playTick = 0f));
        transport.add(Checkbox.of("Loop", loop));

        Panel timing = row(win);
        timing.add(Button.of("+ Key @ playhead").onClick(LuminaryPaneTimeline::addKeyframe)
                .tooltip(Tooltips.wrap("Add a keyframe at the playhead from the light's own brightness and colour, not a frame of an animation playing on it")));
        TextInput dur = NumberField.of(duration, 0f, 12000f);
        dur.style(Style.empty().width(50));
        dur.tooltip(Tooltips.wrap("Timeline length in ticks; 0 = last keyframe"));
        timing.add(dur);
        timing.add(Button.of("Clear").onClick(() -> {
            seq.keyframes.clear();
            selectedKf = -1;
            sendSeq();
            syncKfStates();
        }));

        win.add(Label.of("Presets").dim(true));
        Panel pr1 = row(win);
        pr1.add(Button.of("Candle").onClick(() -> preset("candle")));
        pr1.add(Button.of("Fire").onClick(() -> preset("fire")));
        pr1.add(Button.of("Neon").onClick(() -> preset("neon")));
        Panel pr2 = row(win);
        pr2.add(Button.of("Lightning").onClick(() -> preset("lightning")));
        pr2.add(Button.of("Pulse").onClick(() -> preset("pulse")));
        pr2.add(Button.of("Strobe").onClick(() -> preset("strobe")));

        win.add(Label.of(kfInfo).dim(true));
        Panel kfRow = row(win);
        TextInput tickField = NumberField.of(kfTick, 0f, 12000f);
        tickField.style(Style.empty().width(50));
        tickField.tooltip(Tooltips.wrap("Keyframe tick"));
        kfRow.add(tickField);
        TextInput brightField = NumberField.unbounded(kfBrightness);
        brightField.style(Style.empty().width(50));
        brightField.tooltip(Tooltips.wrap("Keyframe brightness"));
        kfRow.add(brightField);
        kfRow.add(Button.of("Delete").onClick(LuminaryPaneTimeline::deleteKeyframe));

        win.add(ColorPicker.of(kfColor));
        // Playback eases from a key to the next one with the earlier key's ease, so the label says so.
        win.add(labeled("Ease to the next key", Dropdown.of(kfEase, EASES)));

        win.add(Label.of("Position track (optional)").dim(true));
        Panel posRow = row(win);
        posRow.add(numField(kfPosX));
        posRow.add(numField(kfPosY));
        posRow.add(numField(kfPosZ));
        Panel posBtns = row(win);
        posBtns.add(Button.of("Set from Light").onClick(() -> setFromLight(true)));
        posBtns.add(Button.of("Clear").onClick(() -> editKf(kf -> {
            kf.posX = Float.NaN; kf.posY = Float.NaN; kf.posZ = Float.NaN;
        })));

        win.add(Label.of("Direction track (optional)").dim(true));
        Panel dirRow = row(win);
        dirRow.add(numField(kfDirX));
        dirRow.add(numField(kfDirY));
        dirRow.add(numField(kfDirZ));
        Panel dirBtns = row(win);
        dirBtns.add(Button.of("Set from Light").onClick(() -> setFromLight(false)));
        dirBtns.add(Button.of("Clear").onClick(() -> editKf(kf -> {
            kf.dirX = Float.NaN; kf.dirY = Float.NaN; kf.dirZ = Float.NaN;
        })));
        return win;
    }

    private static Component numField(State<Float> state) {
        NumberField f = NumberField.unbounded(state).dragStep(0.1f);
        f.style(Style.empty().width(50));
        return f.grow(1);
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

    // ---- keyframe operations ----

    private interface KfEdit {
        void apply(AnimKeyframe kf);
    }

    private static void editKf(KfEdit edit) {
        if (kfLoading || selectedKf < 0 || selectedKf >= seq.keyframes.size()) return;
        AnimKeyframe kf = seq.keyframes.get(selectedKf);
        edit.apply(kf);
        kfInfo.set(describeKf(kf));   // the "Keyframe @ Nt" label follows a typed time
        sendSeq();
    }

    private static String describeKf(AnimKeyframe kf) {
        return "Keyframe @ " + kf.tickOffset + "t"
                + (kf.hasPos() ? " +pos" : "") + (kf.hasDir() ? " +dir" : "");
    }

    /** Start/stop is the whole point: it flips the LIGHT's server-side play flag (the timeline's
     *  own playhead is just a local preview). Pushes the current keyframes first so the server
     *  plays exactly what's on screen. */
    private static void togglePlay() {
        if (seqLightId == null || refuseLocked()) return;
        // The light says whether it is playing, not this window: a timeline started by a command,
        // the API or before the window opened stops on the first press.
        LuminaryLight light = LuminaryModClient.getLight(seqLightId);
        boolean target = !(light != null && light.getAnimSequence() != null && light.isAnimSeqPlaying());
        // Play and Stop are an undo step of their own, which plays or stops it again.
        AnimSequence before = lastKnownSeq();
        boolean wasPlaying = !target;
        recordSends = false;
        try {
            sendSeq();   // stops the light's timeline, as every edit does
        } finally {
            recordSends = true;
        }
        playing = target;
        lastPlayMs = System.currentTimeMillis();
        if (playing) playTick = 0f;
        net.luminary.network.ClientNet.toServer(new net.luminary.network.packets.PlayAnimSeqC2SPacket(seqLightId, playing));
        LuminaryPaneEditor.recordSeqEdit(seqLightId, before, wasPlaying,
                seq.keyframes.isEmpty() ? null : copyOfSeq(seq), playing, false);
    }

    private static void addKeyframe() {
        addKeyframeAt(Math.round(playTick));
    }

    /** Add a keyframe at {@code tick} from the light's base brightness and colour (the level and
     *  colour it is set to, never a frame of a flicker, pulse or timeline), select it, and move the
     *  playhead there. Called by the "+ Key" button and by clicking an empty spot on the timeline
     *  track. */
    private static void addKeyframeAt(int tick) {
        LuminaryLight light = seqLightId == null ? null : LuminaryModClient.getLight(seqLightId);
        if (light == null) return;
        LuminaryLight.Base base = light.getBase();
        AnimKeyframe kf = new AnimKeyframe(Math.max(0, tick), base.brightness(),
                base.r(), base.g(), base.b(), EaseCurve.LINEAR);
        seq.keyframes.add(kf);
        selectedKf = seq.keyframes.size() - 1;
        playTick = kf.tickOffset;
        sendSeq();
        syncKfStates();
    }

    /** Remove the keyframe at {@code index} and fix up the selection. */
    private static void deleteKeyframeAt(int index) {
        if (index < 0 || index >= seq.keyframes.size()) return;
        seq.keyframes.remove(index);
        if (selectedKf == index) selectedKf = -1;
        else if (selectedKf > index) selectedKf--;
        sendSeq();
        syncKfStates();
    }

    private static void deleteKeyframe() {
        if (selectedKf < 0 || selectedKf >= seq.keyframes.size()) return;
        seq.keyframes.remove(selectedKf);
        selectedKf = -1;
        sendSeq();
        syncKfStates();
    }

    private static void setFromLight(boolean position) {
        LuminaryLight light = seqLightId == null ? null : LuminaryModClient.getLight(seqLightId);
        if (light == null) return;
        editKf(kf -> {
            if (position) {
                Vec3 p = light.getPosition();
                kf.posX = (float) p.x; kf.posY = (float) p.y; kf.posZ = (float) p.z;
            } else {
                Vec3 d = light.getDirection();
                kf.dirX = (float) d.x; kf.dirY = (float) d.y; kf.dirZ = (float) d.z;
            }
        });
        syncKfStates();
    }

    private static void syncKfStates() {
        kfLoading = true;
        if (selectedKf >= 0 && selectedKf < seq.keyframes.size()) {
            AnimKeyframe kf = seq.keyframes.get(selectedKf);
            kfInfo.set(describeKf(kf));
            kfTick.set((float) kf.tickOffset);
            kfBrightness.set(kf.brightness);
            kfColor.set((clamp255(kf.r) << 16) | (clamp255(kf.g) << 8) | clamp255(kf.b));
            kfEase.set(EASES.get(kf.ease.ordinal()));
            if (kf.hasPos()) { kfPosX.set(kf.posX); kfPosY.set(kf.posY); kfPosZ.set(kf.posZ); }
            if (kf.hasDir()) { kfDirX.set(kf.dirX); kfDirY.set(kf.dirY); kfDirZ.set(kf.dirZ); }
        } else {
            kfInfo.set(seq.keyframes.isEmpty()
                    ? "No keyframes - add one at the playhead" : "No keyframe selected - click a diamond");
        }
        kfLoading = false;
    }

    private static int clamp255(float v) {
        return Math.round(Math.max(0f, Math.min(1f, v)) * 255);
    }

    private static void preset(String name) {
        LuminaryLight light = seqLightId == null ? null : LuminaryModClient.getLight(seqLightId);
        if (light == null) return;
        float br = light.getBaseR(), bg = light.getBaseG(), bb = light.getBaseB();   // its own colour
        seq.keyframes.clear();
        selectedKf = -1;
        switch (name) {
            case "candle" -> {
                setDur(80);
                seq.loop = true;
                int[][] pts = {{0,90},{8,70},{16,100},{24,60},{32,85},{40,75},{48,100},{56,80},{64,65},{72,90},{80,90}};
                for (int[] p : pts) {
                    float f = p[1] / 100f;
                    seq.keyframes.add(new AnimKeyframe(p[0], f * 1.2f, br * f, bg * f * 0.9f, bb * f * 0.5f, EaseCurve.EASE_IN_OUT));
                }
            }
            case "fire" -> {
                setDur(40);
                seq.loop = true;
                Random rng = new Random(7);
                for (int t = 0; t <= 40; t += 4) {
                    float f = 0.5f + rng.nextFloat() * 0.5f;
                    seq.keyframes.add(new AnimKeyframe(t, f * 1.6f,
                            br * (0.88f + rng.nextFloat() * 0.12f), bg * (0.6f + rng.nextFloat() * 0.3f), bb * 0.2f,
                            EaseCurve.LINEAR));
                }
            }
            case "neon" -> {
                setDur(30);
                seq.loop = true;
                int[][] pts = {{0,100},{3,20},{4,100},{7,80},{10,95},{13,10},{14,100},{17,90},{20,100},{23,30},{24,100},{27,90},{30,100}};
                for (int[] p : pts) {
                    float f = p[1] / 100f;
                    seq.keyframes.add(new AnimKeyframe(p[0], f * 2f, br, bg, bb, EaseCurve.LINEAR));
                }
            }
            case "lightning" -> {
                setDur(200);
                seq.loop = false;
                int[][] pts = {{0,0},{60,100},{62,0},{63,80},{65,0},{120,0},{122,100},{124,0},{200,0}};
                for (int[] p : pts) {
                    float f = p[1] / 100f;
                    seq.keyframes.add(new AnimKeyframe(p[0], f * 4f, br, bg * 0.95f, bb * 0.8f, EaseCurve.LINEAR));
                }
            }
            case "pulse" -> {
                setDur(60);
                seq.loop = true;
                for (int t = 0; t <= 60; t += 5) {
                    float f = 0.5f + 0.5f * (float) Math.sin((t / 60.0) * Math.PI * 2);
                    seq.keyframes.add(new AnimKeyframe(t, f * 2f, br, bg, bb, EaseCurve.EASE_IN_OUT));
                }
            }
            case "strobe" -> {
                setDur(20);
                seq.loop = true;
                for (int t = 0; t <= 20; t += 2) {
                    seq.keyframes.add(new AnimKeyframe(t, (t % 4 == 0) ? 2f : 0f, br, bg, bb, EaseCurve.LINEAR));
                }
            }
            default -> { }
        }
        kfLoading = true;
        loop.set(seq.loop);
        duration.set((float) seq.durationTicks);
        kfLoading = false;
        sendSeq();
        syncKfStates();
    }

    private static void setDur(int d) {
        seq.durationTicks = d;
    }

    private static void sendSeq() {
        // Another button's click mid-drag (Play, Delete, a preset) must not send the half-dragged
        // key, so the drag is undone first.
        if (strip != null) strip.cancel();
        if (seqLightId == null || refuseLocked()) return;
        AnimSequence before = lastKnownSeq();
        LuminaryLight light = LuminaryModClient.getLight(seqLightId);
        boolean wasPlaying = light != null && light.getAnimSequence() != null && light.isAnimSeqPlaying();
        List<SetAnimSequenceC2SPacket.KfData> list = new ArrayList<>();
        for (AnimKeyframe kf : seq.keyframes) {
            list.add(new SetAnimSequenceC2SPacket.KfData(
                    kf.tickOffset, kf.brightness, kf.r, kf.g, kf.b, kf.ease.ordinal(),
                    kf.posX, kf.posY, kf.posZ, kf.dirX, kf.dirY, kf.dirZ));
        }
        net.luminary.network.ClientNet.toServer(new SetAnimSequenceC2SPacket(
                seqLightId, !seq.keyframes.isEmpty(), seq.loop, seq.durationTicks, list));
        // The server stops the light's timeline whenever it is given a new one, so the preview stops
        // with it rather than run on while the light stands still.
        playing = false;
        // Remembered, so the server's copy coming back isn't taken for someone else's change. With no
        // keys the server removes the timeline.
        sentSeqs.add(seq.keyframes.isEmpty() ? null : copyOfSeq(seq));
        if (sentSeqs.size() > 64) sentSeqs.remove(0);
        // Every edit here is an undo step; a run of them on the same light is one.
        if (recordSends) {
            LuminaryPaneEditor.recordSeqEdit(seqLightId, before, wasPlaying,
                    seq.keyframes.isEmpty() ? null : copyOfSeq(seq), false, true);
        }
    }

    /** False while Play/Stop sends the timeline: it records its own step. */
    private static boolean recordSends = true;

    /** The timeline the server has, or will have once the sends from here land: the last one sent
     *  that it hasn't echoed yet, else the light's own. Null for none. */
    private static AnimSequence lastKnownSeq() {
        if (!sentSeqs.isEmpty()) return copyOfSeq(sentSeqs.get(sentSeqs.size() - 1));
        LuminaryLight light = seqLightId == null ? null : LuminaryModClient.getLight(seqLightId);
        return light == null ? null : copyOfSeq(light.getAnimSequence());
    }

    /**
     * An undo or redo step puts a light's timeline back: it is sent (and started when
     * {@code play}), and when this window shows that light it shows it at once, as the server's echo
     * of it is taken for this window's own. A box being typed in lets go first, before anything is
     * sent, and its text is dropped, not applied: applied, it would send this window's old timeline
     * with the typed value after the one put back.
     */
    static void applySeqFromHistory(UUID id, AnimSequence s, boolean play) {
        if (id.equals(seqLightId) && isShown()) {
            if (strip != null) strip.cancel();
            Component focused = Focus.current();
            if (focused != null && window != null && focused.isDescendantOf(window)) {
                kfLoading = true;   // the box's text arrives as a change, which nothing takes
                try {
                    Focus.clear();
                } finally {
                    kfLoading = false;
                }
            }
        }
        UndoSteps.sendSeq(id, s, play);
        if (!id.equals(seqLightId)) return;
        boolean has = s != null && !s.keyframes.isEmpty();
        sentSeqs.add(has ? copyOfSeq(s) : null);
        if (sentSeqs.size() > 64) sentSeqs.remove(0);
        if (!isShown()) return;
        selectedKf = -1;
        seq = new AnimSequence(s == null || s.loop);
        if (s != null) {
            seq.durationTicks = s.durationTicks;
            for (AnimKeyframe kf : s.keyframes) seq.keyframes.add(copyOf(kf));
        }
        playing = has && play;
        playTick = 0f;
        lastPlayMs = System.currentTimeMillis();
        kfLoading = true;
        loop.set(seq.loop);
        duration.set((float) seq.durationTicks);
        kfLoading = false;
        syncKfStates();
    }

    // ---- the strip: ruler + brightness curve + keyframe diamonds ----

    private static final class TimelineStrip extends Component {
        private static final int RULER_H = 13;
        private static final int TRACK_H = 26;
        /** The ten animated tracks, in lane order. */
        private static final String[] TRACK_NAMES = {
                "Brightness", "Red", "Green", "Blue",
                "Pos X", "Pos Y", "Pos Z",
                "Dir X", "Dir Y", "Dir Z"};
        private static final int[] TRACK_COLORS = {
                0xFFFFCC44, 0xFFFF5555, 0xFF55FF55, 0xFF5588FF,
                0xFFCC88FF, 0xFFCC88FF, 0xFFCC88FF,
                0xFF44DDCC, 0xFF44DDCC, 0xFF44DDCC};
        private boolean scrubbing;
        private long lastDownMs;         // for double-click-to-add detection
        private double lastDownX, lastDownY;
        private int dragKf = -1;
        private int dragTrack = -1;      // which lane's value the drag edits (-1 = retime only)
        private float[] dragRange;       // frozen value range for the dragged lane
        private Rect dragLane;
        private boolean dragMoved;
        /** Timeline length frozen when a key is grabbed. The scale is otherwise the last key's
         *  tick, which the drag itself changes, so dragging the last key left would collapse it to 1. */
        private int dragTotal = -1;
        /** The key being dragged, followed by reference so a list change can't swap it for another,
         *  and a copy of it as it was grabbed. */
        private AnimKeyframe dragKey;
        private AnimKeyframe grabbed;
        /** The playhead before a scrub, and the button that started the drag or scrub. */
        private float scrubFrom;
        private int dragButton;

        /** Ends a keyframe drag or ruler scrub without keeping it. The key goes back to where it
         *  was grabbed, so nothing follows the pointer and no later send carries the drag. */
        void cancel() {
            int i = dragKey == null ? -1 : seq.keyframes.indexOf(dragKey);   // same object, not equals
            if (i >= 0 && grabbed != null) seq.keyframes.set(i, grabbed);
            if (scrubbing) playTick = scrubFrom;
            boolean live = scrubbing || dragKey != null;
            scrubbing = false;
            endDrag();
            if (live) syncKfStates();
        }

        /** The window is closing, or the press lost its release: undo the drag. */
        @Override
        protected void interrupt() {
            cancel();
        }

        /** A keyframe drag or ruler scrub is under way. */
        boolean live() {
            return scrubbing || dragKey != null;
        }

        private void endDrag() {
            dragKf = -1;
            dragKey = null;
            dragTrack = -1;
            dragRange = null;
            dragLane = null;
            dragTotal = -1;
            dragMoved = false;
            grabbed = null;
        }

        /** Frozen value window for a lane being dragged: its current spread plus a full span of
         *  headroom on each side, so you can drag the value up or down. The dragged lane is drawn
         *  with this same window for the duration, so the point moves one for one with the cursor. */
        private static float[] dragRangeFor(int track) {
            float[] auto = trackRange(track);
            if (auto == null) return new float[]{0f, 1f};
            float span = Math.max(0.5f, auto[1] - auto[0]);
            return new float[]{auto[0] - span, auto[1] + span};
        }

        private static void setTrackValue(AnimKeyframe kf, int track, float v) {
            switch (track) {
                case 0 -> kf.brightness = Math.max(0f, v);
                case 1 -> kf.r = clamp01(v);
                case 2 -> kf.g = clamp01(v);
                case 3 -> kf.b = clamp01(v);
                case 4 -> kf.posX = v;
                case 5 -> kf.posY = v;
                case 6 -> kf.posZ = v;
                default -> setAimPart(kf, track, clampUnit(v));
            }
        }

        /**
         * Sets one part of a key's aim to {@code v} and scales the other two so the aim stays one long,
         * keeping their ratio: the point dragged then sits where playback, which reads the aim as a unit
         * direction, puts it. An aim along the dragged axis alone has no other part to give the rest to,
         * so it is left as it is.
         */
        private static void setAimPart(AnimKeyframe kf, int track, float v) {
            Vec3 aim = unitAim(kf);
            double x = aim.x, y = aim.y, z = aim.z;
            double rest = track == 7 ? Math.hypot(y, z) : track == 8 ? Math.hypot(x, z) : Math.hypot(x, y);
            if (!(rest > 1e-6)) return;
            double scale = Math.sqrt(Math.max(0.0, 1.0 - (double) v * v)) / rest;
            if (track == 7) { x = v; y *= scale; z *= scale; }
            else if (track == 8) { y = v; x *= scale; z *= scale; }
            else { z = v; x *= scale; y *= scale; }
            kf.dirX = (float) x;
            kf.dirY = (float) y;
            kf.dirZ = (float) z;
        }

        private static float clamp01(float v)   { return Math.max(0f, Math.min(1f, v)); }
        private static float clampUnit(float v) { return Math.max(-1f, Math.min(1f, v)); }

        /** The animated value for a track, or NaN when this key doesn't drive it. An aim lane gives the
         *  part of the key's aim as a unit direction, which is what plays, so its points sit on the curve. */
        private static float trackValue(AnimKeyframe kf, int track) {
            return switch (track) {
                case 0 -> kf.brightness;
                case 1 -> kf.r;
                case 2 -> kf.g;
                case 3 -> kf.b;
                case 4 -> kf.posX;
                case 5 -> kf.posY;
                case 6 -> kf.posZ;
                default -> kf.hasDir() ? aimPart(unitAim(kf), track) : Float.NaN;
            };
        }

        /** Value range for a track, so each lane uses its full height. */
        private static float[] trackRange(int track) {
            List<AnimKeyframe> keys = seq.keyframes;
            float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
            for (AnimKeyframe kf : keys) {
                float v = trackValue(kf, track);
                if (Float.isNaN(v)) continue;
                min = Math.min(min, v);
                max = Math.max(max, v);
            }
            if (min > max) return null;                  // track unused by any key
            if (max - min < 1e-4f) {                     // flat track: give it headroom
                min -= 0.5f;
                max += 0.5f;
            }
            return new float[]{min, max};
        }

        /** Tracks that any keyframe drives, in lane order; unused lanes are not drawn. With none, the
         *  brightness lane alone. */
        private static List<Integer> activeTracks() {
            List<Integer> out = new ArrayList<>();
            for (int t = 0; t < TRACK_NAMES.length; t++) {
                if (trackRange(t) != null) out.add(t);
            }
            if (out.isEmpty()) out.add(0);
            return out;
        }

        /** The style's width (280 when it sets none), and tall enough for the ruler and one lane per
         *  track a keyframe drives, so the strip grows as keys add tracks. */
        @Override
        public Size measure(TextMeasurer tm) {
            int lanes = activeTracks().size();
            return new Size(style().width != null ? style().width : 280,
                    RULER_H + 2 + lanes * (TRACK_H + 2));
        }

        private Rect rulerRect() {
            return new Rect(bounds().x(), bounds().y(), bounds().w(), RULER_H);
        }

        /** The whole lane stack, which hit-testing and the playhead span. */
        private Rect trackRect() {
            return new Rect(bounds().x(), bounds().y() + RULER_H + 2, bounds().w(),
                    Math.max(TRACK_H, bounds().h() - RULER_H - 2));
        }

        private Rect laneRect(int laneIndex) {
            return new Rect(bounds().x(), bounds().y() + RULER_H + 2 + laneIndex * (TRACK_H + 2),
                    bounds().w(), TRACK_H);
        }

        private int totalTicks() {
            return dragTotal > 0 ? dragTotal : Math.max(1, seq.getTotalTicks());
        }

        /**
         * A press on the ruler, with any button but the right, scrubs the playhead. In the lanes, a
         * press on a key's point grabs it: dragging sideways retimes the key and up or down changes
         * that lane's value. A double click on empty lane space adds a key there, a single click
         * clears the selection, and a right click on a point deletes that key. A drag is sent to the
         * server once its button is let go, and only if the key moved. Other buttons are ignored
         * while a drag or scrub is under way.
         */
        @Override
        protected boolean handleMouse(UiEvent.Mouse e) {
            switch (e.kind()) {
                case DOWN -> {
                    // A second button pressed mid-drag does nothing: it could delete or grab a
                    // key under the one being dragged.
                    if (scrubbing || dragKey != null) return true;
                    boolean right = e.button() == 1;
                    // Ruler = scrub the playhead (left button only).
                    if (e.inside(rulerRect()) && !right) {
                        scrubbing = true;
                        scrubFrom = playTick;
                        dragButton = e.button();
                        scrubTo(e.x());
                        return true;
                    }
                    if (e.inside(trackRect())) {
                        int[] pt = pointAt(e.x(), e.y());
                        if (right) {
                            // Right-click a point to delete it. Right-click empty does nothing.
                            if (pt != null) deleteKeyframeAt(pt[0]);
                            return true;
                        }
                        long now = System.currentTimeMillis();
                        boolean dbl = now - lastDownMs < 350
                                && Math.abs(e.x() - lastDownX) < 6 && Math.abs(e.y() - lastDownY) < 6;
                        lastDownMs = now;
                        lastDownX = e.x();
                        lastDownY = e.y();
                        if (pt != null) {
                            // Grab a keyframe point and drag it in 2D: left and right retimes it,
                            // up and down changes THIS lane's value (build the curve by dragging).
                            selectedKf = pt[0];
                            dragKf = pt[0];
                            dragKey = seq.keyframes.get(pt[0]);
                            grabbed = copyOf(dragKey);
                            dragButton = e.button();
                            dragTrack = pt[1];
                            dragLane = laneRect(pt[2]);
                            dragRange = dragRangeFor(pt[1]);
                            dragMoved = false;
                            dragTotal = Math.max(1, seq.getTotalTicks());
                            syncKfStates();
                        } else if (dbl) {
                            // Double-click empty space to add a keyframe. A single click only
                            // deselects, so clicking near a point to select it never adds a stray key.
                            addKeyframeAt(xToTick(e.x()));
                        } else {
                            selectedKf = -1;
                            syncKfStates();
                        }
                        return true;
                    }
                }
                case MOVE -> {
                    if (scrubbing) {
                        scrubTo(e.x());
                        return true;
                    }
                    if (dragKey != null) {
                        // Pane sends a move every frame, so without this a click that only selects a
                        // key would edit it: nothing changes until the pointer has left the press point.
                        if (!dragMoved && Math.abs(e.x() - lastDownX) < 3 && Math.abs(e.y() - lastDownY) < 3) {
                            return true;
                        }
                        AnimKeyframe kf = dragKey;
                        int tick = xToTick(e.x());
                        if (kf.tickOffset != tick) {
                            kf.tickOffset = tick;
                            dragMoved = true;
                        }
                        if (dragTrack >= 0 && dragRange != null && dragLane != null) {
                            setTrackValue(kf, dragTrack, valueFromY(e.y()));
                            dragMoved = true;
                        }
                        syncKfStates();   // live-update the keyframe editor fields
                        return true;
                    }
                }
                case UP -> {
                    if (!scrubbing && dragKey == null) return false;
                    if (e.button() != dragButton) return true;   // another button let go: carry on
                    if (scrubbing) {
                        scrubbing = false;
                        return true;
                    }
                    boolean moved = dragMoved;
                    endDrag();   // first: the send below must not see a drag still live
                    if (moved) sendSeq();
                    syncKfStates();
                    return true;
                }
                default -> { }
            }
            return false;
        }

        private void scrubTo(double x) {
            playTick = xToTick(x);
            playing = false;
        }

        private int xToTick(double x) {
            Rect t = trackRect();
            double f = (x - t.x()) / Math.max(1, t.w());
            return (int) Math.round(Math.max(0, Math.min(1, f)) * totalTicks());
        }

        private int tickToX(float tick) {
            Rect t = trackRect();
            return t.x() + Math.round(tick / totalTicks() * (t.w() - 1));
        }

        /** Nearest keyframe POINT (a keyframe's value dot on one lane) within grab range of
         *  (x,y). Hit-tests against where points are actually drawn (auto-fit range).
         *  Returns {keyframeIndex, track, laneIndex} or null. */
        private int[] pointAt(double x, double y) {
            List<Integer> lanes = activeTracks();
            int bestKf = -1, bestTrack = -1, bestLane = -1;
            double bestDist = 7;
            for (int li = 0; li < lanes.size(); li++) {
                int track = lanes.get(li);
                float[] range = trackRange(track);
                if (range == null) continue;
                Rect lane = laneRect(li);
                float span = Math.max(1e-4f, range[1] - range[0]);
                for (int i = 0; i < seq.keyframes.size(); i++) {
                    float v = trackValue(seq.keyframes.get(i), track);
                    if (Float.isNaN(v)) continue;
                    int px = tickToX(seq.keyframes.get(i).tickOffset);
                    int py = lane.bottom() - 2 - Math.round((v - range[0]) / span * (lane.h() - 4));
                    double d = Math.hypot(px - x, py - y);
                    if (d < bestDist) {
                        bestDist = d;
                        bestKf = i;
                        bestTrack = track;
                        bestLane = li;
                    }
                }
            }
            return bestKf < 0 ? null : new int[]{bestKf, bestTrack, bestLane};
        }

        /** The grabbed value moved by how far the cursor has gone up or down, at the frozen drag
         *  window's scale and kept inside it. Read off the cursor's height instead, the wider drag
         *  window would make the value jump on the first move. */
        private float valueFromY(double y) {
            double perPixel = (dragRange[1] - dragRange[0]) / (double) Math.max(1, dragLane.h() - 4);
            double v = trackValue(grabbed, dragTrack) + (lastDownY - y) * perPixel;
            return (float) Math.max(dragRange[0], Math.min(dragRange[1], v));
        }

        /** Draws the ruler and its tick numbers, each lane's curve and key points (the selected key
         *  outlined in white), and the playhead across the whole strip. A lane being dragged keeps
         *  its frozen value window, so the point stays under the cursor. */
        @Override
        protected void paintSelf(PaneRenderer r, Theme theme) {
            Rect ruler = rulerRect();
            r.fill(ruler, 0xFF141414);

            int total = totalTicks();
            // At most about one mark per 12 pixels whatever the length, and a long counter: a huge
            // length from a file or another client would otherwise mean millions of marks a frame,
            // and an int stepping past Integer.MAX_VALUE turns negative and never ends the loop.
            long step = Math.max(chooseStep(total, ruler.w()), (long) total * 12 / Math.max(1, ruler.w()) + 1);
            for (long t = 0; t <= total; t += step) {
                int x = tickToX(t);
                r.fill(new Rect(x, ruler.y() + 8, 1, ruler.h() - 8), 0xFF333338);
                if (t % (step * 2) == 0) r.text(String.valueOf(t), x + 2, ruler.y(), 0xFF555555);
            }

            List<AnimKeyframe> sorted = seq.getSorted();
            List<Integer> lanes = activeTracks();
            for (int li = 0; li < lanes.size(); li++) {
                int track = lanes.get(li);
                Rect lane = laneRect(li);
                r.fill(lane, 0xFF101014);
                r.fill(new Rect(lane.x(), lane.y() + lane.h() / 2, lane.w(), 1), 0xFF1E1E24);

                // While dragging a point on this lane, draw with the frozen window so the point
                // stays exactly under the cursor; otherwise auto-fit to the values.
                float[] range = (dragKf >= 0 && dragTrack == track && dragRange != null)
                        ? dragRange : trackRange(track);
                if (range != null && sorted.size() >= 2) {
                    float span = Math.max(1e-4f, range[1] - range[0]);
                    // One pixel column at a time.
                    for (int px = 0; px < lane.w(); px++) {
                        float t = px / (float) lane.w() * total;
                        float v = interpolate(sorted, track, t);
                        if (Float.isNaN(v)) continue;
                        int y = lane.bottom() - 2 - Math.round((v - range[0]) / span * (lane.h() - 4));
                        // An aim turning between two keys can pass beyond both keys' values; the
                        // curve stays inside its own lane.
                        y = Math.max(lane.y(), Math.min(lane.bottom() - 2, y));
                        r.fill(new Rect(lane.x() + px, y, 1, 2), TRACK_COLORS[track]);
                    }
                }

                // Keys on this lane, at their own value's height.
                for (int i = 0; i < seq.keyframes.size(); i++) {
                    AnimKeyframe kf = seq.keyframes.get(i);
                    float v = trackValue(kf, track);
                    if (Float.isNaN(v) || range == null) continue;
                    float span = Math.max(1e-4f, range[1] - range[0]);
                    int x = tickToX(kf.tickOffset);
                    int y = lane.bottom() - 2 - Math.round((v - range[0]) / span * (lane.h() - 4));
                    r.fill(new Rect(x - 2, y - 2, 5, 5), TRACK_COLORS[track]);
                    if (i == selectedKf) r.border(new Rect(x - 4, y - 4, 9, 9), 0xFFFFFFFF, 1);
                }

                r.text(TRACK_NAMES[track], lane.x() + 3, lane.y() + 1, 0xFF666670);
            }

            // Playhead across the whole stack.
            int px = tickToX(playTick);
            r.fill(new Rect(px, ruler.y(), 1, bounds().h()), 0xFFFFCC44);
        }

        /**
         * One track's value at tick {@code t} as playback sets it (LightFalloffHandler), or NaN where
         * playback leaves it alone, skipping keys that don't drive the track. The position and aim
         * lanes follow playback's rules for them: they move only when two or more keys carry a
         * position (or an aim), and not before the first of those keys, where the light stays as it
         * is. The aim turns from one key's unit direction to the next's (slerp), so the aim lanes draw
         * the parts of that turn.
         */
        private static float interpolate(List<AnimKeyframe> sorted, int track, float t) {
            boolean pos = track >= 4 && track <= 6;
            boolean dir = track >= 7;
            List<AnimKeyframe> relevant = new ArrayList<>();
            for (AnimKeyframe kf : sorted) {
                boolean drives = pos ? kf.hasPos() : dir ? kf.hasDir() : !Float.isNaN(trackValue(kf, track));
                if (drives) relevant.add(kf);
            }
            if (relevant.isEmpty()) return Float.NaN;
            if (pos || dir) {
                if (relevant.size() < 2 || t < relevant.get(0).tickOffset) return Float.NaN;
            } else if (relevant.size() == 1) {
                return trackValue(relevant.get(0), track);
            }
            AnimKeyframe prev = relevant.get(0);
            if (t <= prev.tickOffset) return dir ? aimPart(unitAim(prev), track) : trackValue(prev, track);
            for (int i = 1; i < relevant.size(); i++) {
                AnimKeyframe next = relevant.get(i);
                if (t <= next.tickOffset) {
                    float span = Math.max(1, next.tickOffset - prev.tickOffset);
                    // The earlier key's ease, as playback uses (LightFalloffHandler).
                    float f = ease((t - prev.tickOffset) / span, prev.ease);
                    if (dir) {
                        return aimPart(net.luminary.light.LightFalloffHandler.slerp(unitAim(prev), unitAim(next), f), track);
                    }
                    float a = trackValue(prev, track), b = trackValue(next, track);
                    return a + (b - a) * f;
                }
                prev = next;
            }
            return dir ? aimPart(unitAim(prev), track) : trackValue(prev, track);
        }

        /** A key's aim as a unit direction, as playback reads it. */
        private static Vec3 unitAim(AnimKeyframe kf) {
            return new Vec3(kf.dirX, kf.dirY, kf.dirZ).normalize();
        }

        /** The part of {@code aim} an aim lane draws: X for Dir X (track 7), Y for 8, Z for 9. */
        private static float aimPart(Vec3 aim, int track) {
            return (float) (track == 7 ? aim.x : track == 8 ? aim.y : aim.z);
        }

        /** The curve playback uses, so the lanes draw what plays. */
        private static float ease(float f, EaseCurve curve) {
            return net.luminary.light.LightFalloffHandler.applyEase(f, curve);
        }

        private static int chooseStep(int dur, int width) {
            int[] candidates = {1, 2, 4, 5, 8, 10, 16, 20, 25, 40, 50, 100};
            for (int s : candidates) {
                if (dur / (float) s * 12f < width) return s;
            }
            return 100;
        }
    }
}
