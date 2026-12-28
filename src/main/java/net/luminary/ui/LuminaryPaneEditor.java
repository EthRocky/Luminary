package net.luminary.ui;

import net.ethrocky.pane.core.Component;
import net.ethrocky.pane.core.Focus;
import net.ethrocky.pane.core.State;
import net.ethrocky.pane.core.Toasts;
import net.ethrocky.pane.core.layout.Flex;
import net.ethrocky.pane.core.style.Style;
import net.ethrocky.pane.runtime.PaneOverlay;
import net.ethrocky.pane.widget.Button;
import net.ethrocky.pane.widget.Checkbox;
import net.ethrocky.pane.widget.ContextMenu;
import net.ethrocky.pane.widget.Dialog;
import net.ethrocky.pane.widget.ColorPicker;
import net.ethrocky.pane.widget.Dropdown;
import net.ethrocky.pane.widget.Label;
import net.ethrocky.pane.widget.ListView;
import net.ethrocky.pane.widget.NumberField;
import net.ethrocky.pane.widget.Panel;
import net.ethrocky.pane.widget.Responsive;
import net.ethrocky.pane.widget.ScrollContainer;
import net.ethrocky.pane.widget.Slider;
import net.ethrocky.pane.widget.Swatch;
import net.ethrocky.pane.widget.Tabs;
import net.ethrocky.pane.widget.TextArea;
import net.ethrocky.pane.widget.TextInput;
import net.ethrocky.pane.widget.Window;
//? if fabric {
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
//?}
import net.luminary.LuminaryModClient;
import net.luminary.config.LuminaryConfig;
import net.luminary.light.LuminaryLight;
import net.luminary.network.packets.ApplyPresetC2SPacket;
import net.luminary.network.packets.CreateLightC2SPacket;
import net.luminary.network.packets.CreateProjectorC2SPacket;
import net.luminary.network.packets.DeletePresetC2SPacket;
import net.luminary.network.packets.SavePresetC2SPacket;
import net.luminary.network.packets.SetAmbientC2SPacket;
import net.luminary.network.packets.SetGoboC2SPacket;
import net.luminary.network.packets.SetGroupTintC2SPacket;
import net.luminary.network.packets.SetLightLinkC2SPacket;
import net.luminary.network.packets.SetPostProcessC2SPacket;
import net.luminary.network.packets.SetPlayerPostProcessC2SPacket;
import net.luminary.network.packets.UpdateLightAnimationC2SPacket;
import net.luminary.network.packets.UpdateLightPositionC2SPacket;
import net.luminary.preset.LightPreset;
import net.luminary.render.WireframeRenderer;
import net.luminary.render.shadow.GoboTexture;
import net.luminary.util.KelvinConverter;
import net.luminary.util.Plural;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.luminary.render.shadow.ShadowManager;
import net.luminary.render.shadow.ShadowQuality;
import net.luminary.render.shadow.ShadowSettings;
import net.luminary.scene.LuminaryScene;
import org.lwjgl.glfw.GLFW;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The light editor, built on Pane, on the client. Top-level tabs: Lights (the light list, and the
 * selected light's properties in the Core, Shape, Shadow, Anim, Adv and FX tabs), Scenes
 * (activate, fade, membership, sequence, blend), Groups (toggle, brightness, colour, tint, parents,
 * exclusive sets), Global (this client's settings, the world's ambient and post-processing grade,
 * the shader pack patcher, import and export) and Players (one player's own post-processing
 * grade). Per-light edits go through the full-fidelity packet the undo stack uses; most scene and
 * group actions run the matching {@code /luminary} command.
 */
public final class LuminaryPaneEditor {
    private static final List<String> TYPES = List.of("Point", "Area", "Directional");
    private static final List<String> FALLOFFS = List.of("Recommended", "Custom");
    private static final List<String> SHADOW_MODES = List.of("None", "Entities", "Blocks", "Both");
    private static final List<String> QUALITIES = List.of("Off", "Fast", "Fancy", "Ultra", "Extreme");

    private static KeyMapping toggleKey;
    /** The alternate key goes through the same wrapper as the main editor key, so it still fires
     *  when another bind shares its key (Fabric hands a key's presses to one bind only). */
    private static net.luminary.config.RobustKeybind toggleBind;
    private static Window window;
    private static ListView lightList, sceneList, groupList;
    private static List<String> lastNames = List.of();
    /** The scene and group rows as last put in their lists; null until the next refresh puts them in. */
    private static List<String> lastScenes = List.of();
    private static List<String> lastGroups = List.of();
    private static int refreshTicks;
    private static boolean glassTintDirty;

    // ---- lights ----
    private static final State<String> selectedName = State.of("");
    private static final State<String> nameField = State.of("");
    private static final State<String> groupField = State.of("");
    private static final State<Integer> color = State.of(0xFFFFFF);
    private static final State<Float> brightness = State.of(1f);
    private static final State<Float> radius = State.of(16f);
    private static final State<Float> glassTint = State.of(1f);
    private static final State<String> typeName = State.of(TYPES.get(0));
    private static final State<Boolean> persistent = State.of(false);
    // Aim is edited as yaw (turn) + pitch (tilt), like looking around, not raw vector components.
    private static final State<Float> yaw = State.of(0f);
    private static final State<Float> pitch = State.of(90f);   // default: straight down
    private static final State<Float> angle = State.of(45f);
    private static final State<Float> innerAngle = State.of(0f);
    private static final State<Float> hardness = State.of(0.5f);
    private static final State<String> falloffName = State.of(FALLOFFS.get(0));
    private static final State<Float> falloffExp = State.of(1.5f);
    private static final State<String> shadowModeName = State.of(SHADOW_MODES.get(0));
    private static final State<Float> shadowRange = State.of(16f);
    private static final State<Boolean> softDim = State.of(false);
    private static final State<Float> brightR = State.of(1f);
    private static final State<Float> brightG = State.of(1f);
    private static final State<Float> brightB = State.of(1f);
    private static final State<Float> surfaceMul = State.of(1f);
    private static final State<Float> fogMul = State.of(1f);
    private static final State<Float> absoluteMul = State.of(0f);
    private static final State<Float> areaWidth = State.of(1f);
    private static final State<Float> areaHeight = State.of(1f);
    private static final State<Float> roll = State.of(0f);
    private static final State<Boolean> cameraRel = State.of(false);
    private static final State<Boolean> locked = State.of(false);
    private static final State<String> notesField = State.of("");
    private static final State<Boolean> flareOn = State.of(false);
    private static final State<Float> flareScale = State.of(1f);
    private static final State<Float> flareLength = State.of(1f);
    private static final State<Float> flareWidth = State.of(1f);
    private static final State<Float> flareRays = State.of(6f);
    private static final State<Integer> flareRaysField = State.of(6);
    private static final State<Boolean> dustOn = State.of(false);
    private static final State<Float> dustDensity = State.of(1f);
    private static final State<Float> dustSize = State.of(1f);
    private static final State<Boolean> sssOn = State.of(false);
    private static final State<Float> sssAmount = State.of(1f);
    private static final State<String> sssStatus = State.of("");
    private static String sssStatusPack = "";

    /** Called when a patch lands. Replacing a pack keeps its name, so the pack check alone wouldn't notice. */
    public static void refreshSubsurfaceStatus() {
        sssStatusPack = LuminaryPanePatcher.activePackKey();
        sssStatus.set(LuminaryPanePatcher.subsurfaceStatus());
    }

    private static final State<Float> posXF = State.of(0f);
    private static final State<Float> posYF = State.of(0f);
    private static final State<Float> posZF = State.of(0f);
    private static final State<Boolean> soloState = State.of(false);
    private static final State<String> filterField = State.of("");
    private static final State<java.util.Set<String>> multiSel = State.of(java.util.Set.of());
    private static final State<String> multiInfo = State.of("0 selected");
    private static final State<Float> bulkBrightness = State.of(1f);
    private static final State<Integer> bulkColor = State.of(0xFFFFFF);
    private static final State<String> bulkGroup = State.of("");
    /** Recently applied colours, newest first. */
    private static final java.util.List<Integer> colorHistory = new ArrayList<>();
    /** The Core tab builds a narrow and a wide layout up front, each with its own strip, and either
     *  can be the one on screen, so both are kept up to date. Emptied when the window is rebuilt. */
    private static final java.util.List<Panel> historyRows = new ArrayList<>();
    private static final State<Float> kelvin = State.of(6500f);
    private static final State<Float> seedSpread = State.of(0f);
    private static final State<Boolean> rangeRings = State.of(false);
    private static final State<Boolean> coneViz = State.of(false);

    // ---- falloff animation tuning (waveform path, sent with the light's animation packet) ----
    private static final List<String> WAVEFORMS = List.of("Sine", "Square", "Sawtooth", "Triangle", "Random Step");
    private static final List<String> EASES = List.of("Linear", "Ease In", "Ease Out", "Ease In/Out");
    private static final State<String> waveformName = State.of(WAVEFORMS.get(0));
    private static final State<Float> phaseOffset = State.of(0f);
    private static final State<String> easeName = State.of(EASES.get(0));

    // ---- named light presets ----
    private static final State<String> presetName = State.of("");
    private static final State<String> selectedPreset = State.of("");
    private static ListView presetList;
    private static List<String> lastPresets = List.of();
    /** Greyed while no preset row is selected, so it can't be pressed for nothing. */
    private static Button presetApply;
    /** Greyed while no preset row is selected, as Apply is. */
    private static Button presetDelete;
    /** Greyed while no light is selected: there is nothing for it to snapshot. */
    private static Button presetSave;

    // ---- gizmo key line (Shape tab) ----
    /** The dim line under Pitch, naming the Grab key as it is bound now; kept up by {@link #refreshKeyNames}. */
    private static final State<String> gizmoHint = State.of("(the gizmo also aims lights)");
    /** The dim line in the Global tab naming the free-mouse key as it is bound now; kept up by
     *  {@link #refreshKeyNames}. */
    private static final State<String> freeMouseHint = State.of("");

    // ---- shadow slot hint (Shadow tab) ----
    // Each quality tier has only so many shadow slots, so a light past them casts no shadow. One
    // dim line under Shadow Casters says so, and only while it is true.
    private static final State<String> slotHint = State.of("");
    /** The hint line, made with the window. Added to {@link #slotHintBox} only while it has text. */
    private static Label slotHintLabel;
    /** The Shadow Casters box (label over dropdown) the hint goes into, under the dropdown. */
    private static Component slotHintBox;
    private static boolean slotHintShown;
    /** What the hint was last built from, packed, so it is only built again when that changes. */
    private static long slotHintKey = -1;
    // The map sizes the slot line's hover text was last built with (ShadowManager.mapSizeStamp).
    private static int slotHintMaps = 0;

    // ---- server note (Lights tab, both layouts) ----
    // On a server whose Luminary doesn't match this one, or that has none, the Lights list stays
    // empty and edits are not sent. One line under Filter says why, and only while it is true.
    private static final State<String> serverNote = State.of("");
    /** The note line, made with the window. Added to {@link #serverNoteBox} only while it has text. */
    private static Label serverNoteLabel;
    /** The Filter box (label over text box) the note goes into, under the text box. */
    private static Component serverNoteBox;
    private static boolean serverNoteShown;
    /** The note's text when it was last set, so the window is only touched when it changes. */
    private static String serverNoteKey;

    // ---- + Add selects the light it asked for ----
    /** Light ids there when + Add was pressed: a new one near the player is one it made. */
    private static java.util.Set<UUID> addKnownIds;
    private static int addWaitTicks;
    private static int addPending;          // presses whose light hasn't arrived yet
    private static UUID addSelectionAtPress;   // if the selection moves off this, the user chose
    private static java.util.Set<String> addMultiAtPress;   // the same for the multi-selection
    private static final int ADD_WAIT_TICKS = 100;   // 5 s for the server's copy to arrive

    // ---- post-processing + visualiser (Global tab) ----
    private static final State<Boolean> visualiser = State.of(false);
    private static final State<Float> ppExposure = State.of(0f);
    private static final State<Float> ppSaturation = State.of(1f);
    private static final State<Float> ppContrast = State.of(1f);
    private static final State<Float> ppBloom = State.of(1f);

    // ---- per-player post-processing (Players tab) ----
    private static final State<String> playerSel = State.of("");
    private static final ArrayList<String> playerOptions = new ArrayList<>();
    private static final State<Float> plExposure = State.of(0f);
    private static final State<Float> plSaturation = State.of(1f);
    private static final State<Float> plContrast = State.of(1f);
    private static final State<Float> plBloom = State.of(1f);
    private static final State<String> playerPpStatus = State.of("Pick a player");
    private static List<String> lastPlayers = List.of();
    private static LuminaryModClient.PlayerPpEntry lastAppliedPlayerPp = null;

    // ---- gobo / link (Adv tab) ----
    private static final List<String> GOBO_BUILTINS = List.of("None", "Blinds", "Window", "Leaves", "Dots");
    private static final ArrayList<String> goboOptions = new ArrayList<>(GOBO_BUILTINS);
    private static final State<String> goboState = State.of(GOBO_BUILTINS.get(0));
    private static final State<String> linkStatus = State.of("Not linked");
    private static final State<String> linkTarget = State.of("");
    private static final State<String> trackTarget = State.of("");

    // ---- editor layout (vertical = classic column; horizontal = list | properties) ----
    private static boolean horizontalLayout =
            net.luminary.render.shadow.ShadowSettings.isHorizontalEditor();
    private static final State<Boolean> layoutWide = State.of(horizontalLayout);
    static {
        layoutWide.onChange(v -> {
            horizontalLayout = v;
            net.luminary.render.shadow.ShadowSettings.setHorizontalEditor(v);
            rebuildWindow();
        });
    }

    /** The layout toggle rebuilds the window; every widget re-binds to the same states. An open
     *  window comes back open with the mouse where it was: a layout set by command while the game
     *  holds the mouse leaves it with the game. */
    private static void rebuildWindow() {
        boolean shown = window != null && PaneOverlay.hasWindow(window);
        if (shown) PaneOverlay.removeWindow(window);
        window = null;
        if (!shown) return;
        window = build();
        showWindow();
    }

    // ---- entity attachment (light rides an entity) ----
    private static final List<String> ATTACH_MODES = List.of("Fixed", "Relative", "Headlamp");
    private static final State<String> attachStatus = State.of("Not attached");
    private static final State<String> attachTarget = State.of("");
    private static final State<Float> attachOffX = State.of(0f);
    private static final State<Float> attachOffY = State.of(0f);
    private static final State<Float> attachOffZ = State.of(0f);
    private static final State<Boolean> attachLocal = State.of(false);
    private static final State<String> attachModeState = State.of(ATTACH_MODES.get(0));
    private static final State<Float> attachYawOff = State.of(0f);
    private static final State<Float> attachPitchOff = State.of(0f);

    // ---- per-light animation triggers ----
    private static final State<Float> animTicks = State.of(20f);
    private static final State<Float> flickerAmt = State.of(0.25f);
    private static final State<Float> pulseAmp = State.of(0.2f);
    private static final State<Float> pulsePeriod = State.of(40f);
    /** What the selected light is doing right now, so the tab never has to be remembered. */
    private static final State<String> animStatus = State.of("Animation: none");

    // ---- scene time / sequence / blend ----
    private static final ArrayList<String> sceneOptions = new ArrayList<>();
    private static final State<Float> timeTrigger = State.of(13000f);
    private static final State<String> blendA = State.of("");
    private static final State<String> blendB = State.of("");
    private static final State<Float> blendWA = State.of(1f);
    private static final State<Float> blendWB = State.of(0f);

    // ---- scenes ----
    private static final State<String> selectedScene = State.of("");
    private static final State<String> sceneStatus = State.of("No scene selected");
    private static final State<String> newSceneField = State.of("");
    private static final State<Float> fadeTicks = State.of(20f);

    // ---- groups ----
    private static final State<String> selectedGroup = State.of("");
    private static final State<Float> groupBrightness = State.of(1f);
    private static final State<Integer> groupColor = State.of(0xFFFFFF);
    private static final State<Integer> groupTint = State.of(0xFFFFFF);
    private static final State<String> renameGroup = State.of("");
    private static final State<String> parentGroup = State.of("");
    private static final State<String> xsetName = State.of("");

    // ---- globals ----
    private static final State<String> qualityName = State.of(QUALITIES.get(2));
    private static final State<Float> ambient = State.of(0f);
    private static final State<Float> globalGlassTint = State.of(1f);
    private static final State<String> fileField = State.of("setup1");

    private static UUID selectedId;
    /** The light {@link #syncStates} last filled the boxes from, so a change of light always refills
     *  them; null once the selection is cleared, so the next light selected refills them too. */
    private static UUID syncedId;
    /** Each slider row's number fields, by the State they edit, so a resync can tell what is being typed. */
    private static final java.util.Map<State<?>, List<Component>> fieldsOf = new java.util.IdentityHashMap<>();
    /** True while selection/open is populating the states, so nothing is pushed back. */
    private static boolean loading;

    /** The editor owns the undo history and props clipboard. Replaced on disconnect so one
     *  world's history can't be replayed in the next. */
    private static UndoStack undoStack = new UndoStack(64);
    private static UndoStack.PropsSnapshot clipboard;

    private LuminaryPaneEditor() {
    }

    /** End-of-tick editor pump: fabric registers it in {@link #init}, the NeoForge entry
     *  calls it from ClientTickEvent.Post. */
    public static void paneTick() {
        LuminaryPanePatcher.tick();
        if (toggleBind == null && toggleKey != null) toggleBind = new net.luminary.config.RobustKeybind(toggleKey);
        // Held down, the key counts once, as the main editor key does.
        boolean alternatePressed = toggleBind != null && toggleBind.consumeFreshPress(Minecraft.getInstance())
                && !alternateLeavesPress();
        if (alternatePressed && !PaneOverlay.wantsKeyboard()) toggle();
        if (PaneOverlay.cursorActive()) lockedByWorldClick = false;   // the mouse is free again
        FreeMouseKey.tick();
        closeOrphans();
        dropHeldPresses();
        trackScreenCursor();
        tick();
        LuminaryPaneTimeline.tick();
    }

    /** The second editor key leaves its press to another Luminary key on the same key: the main
     *  editor key, when that bind takes this press (a second toggle would shut the editor again),
     *  and the timeline key, when the player has edit permission. The permission alone is tested,
     *  never whether the timeline is open, so the answer is the same on both loaders even though
     *  they run the keys in a different order within a tick.
     *  <p>
     *  Before 1.21.9 on Fabric a very short tap, or a press on a key with no key code, reaches only
     *  the bind the game picked (see RobustKeybind). When that is this bind and it leaves the press
     *  to another key here, the press does nothing. */
    private static boolean alternateLeavesPress() {
        KeyMapping editor = LuminaryConfig.EDITOR_KEY;
        if (sameKey(toggleKey, editor) && net.luminary.config.RobustKeybind.modifierActive(editor)
                && !net.luminary.config.RobustKeybind.claimed(editor)) return true;
        KeyMapping timeline = LuminaryConfig.ANIMATION_KEY;
        return sameKey(toggleKey, timeline) && net.luminary.config.RobustKeybind.modifierActive(timeline)
                && !net.luminary.config.RobustKeybind.claimed(timeline) && hasEditPermission();
    }

    /** Client start-up, once: makes the second editor key, hooks the editor's tick (on Fabric; the
     *  NeoForge entry calls {@link #paneTick} itself), sets up the timeline window, the overlay's
     *  mouse rules and the gizmo's pointer, and links each editor field to the light it edits. */
    public static void init() {
        toggleKey = LuminaryConfig.createAlternateEditorKey();
//? if fabric {
        ClientTickEvents.END_CLIENT_TICK.register(client -> paneTick());
//?}
        LuminaryPaneTimeline.init();

        // Vanilla screens own the mouse outright. Otherwise pause-menu clicks reach the editor
        // behind it, and on the title screen (no HUD pass, so Pane's pointer stops updating)
        // every click lands on a stale window and is swallowed.
        PaneOverlay.setInteractThroughScreens(false);

        // Mouse-driven gizmo: while the overlay cursor is up the camera is frozen, so the gizmo
        // aims down the pointer and grabs on left-press. Clicks that miss a handle are declined,
        // so clicking empty space still relocks the cursor and returns to gameplay.
        net.luminary.render.LuminaryGizmo.setPointerModeSupplier(PaneOverlay::cursorActive);
        net.luminary.config.RobustKeybind.setHistoryKeyTest(LuminaryPaneEditor::historyKeyNow);
        // A press the gizmo declines goes on to the game, which locks the mouse: remember that the
        // world click did it, so the editor key's next press gives the mouse back instead of closing.
        // A press of the mouse button an editor key is set to is that key, not a click on the world:
        // the game runs the key on the same press, and it closes the editor.
        PaneOverlay.setWorldClickHandler((button, action) -> {
            boolean took = net.luminary.render.LuminaryGizmo.onPointerClick(button, action);
            if (!took && action == 1 && isOpen() && !editorKeyOnMouse(button)) lockedByWorldClick = true;
            return took;
        });

        selectedName.onChange(name -> {
            if (!loading) select(name);
        });
        selectedPreset.onChange(v -> updatePresetApply());
        // Brightness and colour are the light's base settings: an animation keeps playing on top.
        color.onChange(rgb -> {
            pushLook(l -> l.setBaseColor(((rgb >> 16) & 0xFF) / 255f,
                    ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f), false, true);
            if (!loading) pushColorHistory(rgb);
        });
        // Notes are exempt from the lock, so production notes can still go on a locked light.
        notesField.onChange(v -> push(l -> l.setNotes(v), true));
        multiSel.onChange(sel -> multiInfo.set(sel.size() + " selected"));
        // Bulk brightness/colour apply live to every selected light as you drag, with no Set button.
        bulkBrightness.onChange(finite(v -> bulkApplyLive(l -> l.setBaseBrightness(v), true, false)));
        bulkColor.onChange(rgb -> bulkApplyLive(l -> l.setBaseColor(
                ((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f), false, true));
        brightness.onChange(finite(v -> pushLook(l -> l.setBaseBrightness(v), true, false)));
        radius.onChange(finite(v -> push(l -> l.setRadius(v))));
        glassTint.onChange(finite(v -> push(l -> l.setGlassTint(v))));
        typeName.onChange(v -> push(l ->
                l.setType(LuminaryLight.Type.values()[ordinal(TYPES, v)])));
        persistent.onChange(v -> push(l -> l.setPersistent(v)));
        yaw.onChange(v -> pushDirection());
        pitch.onChange(v -> pushDirection());
        angle.onChange(finite(v -> push(l -> {
            l.setAngle(v);
            l.setInnerAngle(Math.min(l.getInnerAngle(), v));
        })));
        innerAngle.onChange(finite(v -> push(l -> l.setInnerAngle(Math.min(v, l.getAngle())))));
        hardness.onChange(finite(v -> push(l -> l.setHardness(v))));
        falloffName.onChange(v -> push(l ->
                l.setFalloffMethod(LuminaryLight.FalloffMethod.values()[ordinal(FALLOFFS, v)])));
        falloffExp.onChange(finite(v -> push(l -> l.setFalloffExponent(v))));
        shadowModeName.onChange(v -> push(l ->
                l.setShadowMode(LuminaryLight.ShadowMode.values()[ordinal(SHADOW_MODES, v)])));
        shadowRange.onChange(finite(v -> push(l -> l.setShadowBlockRange(v))));
        softDim.onChange(v -> push(l -> l.setBlockShadows(v)));
        brightR.onChange(finite(v -> push(l -> l.setBrightR(v))));
        brightG.onChange(finite(v -> push(l -> l.setBrightG(v))));
        brightB.onChange(finite(v -> push(l -> l.setBrightB(v))));
        surfaceMul.onChange(finite(v -> push(l -> l.setSurfaceMul(v))));
        fogMul.onChange(finite(v -> push(l -> l.setFogMul(v))));
        absoluteMul.onChange(finite(v -> push(l -> l.setAbsoluteMul(v))));
        areaWidth.onChange(finite(v -> push(l -> l.setWidth(v))));
        areaHeight.onChange(finite(v -> push(l -> l.setHeight(v))));
        roll.onChange(finite(v -> push(l -> l.setRoll(v))));
        flareOn.onChange(v -> push(l -> l.setFx(l.getFx().withFlare(v))));
        flareScale.onChange(v -> pushFx(v, net.luminary.light.LightFx::withFlareScale, net.luminary.light.LightFx::flareScale));
        flareLength.onChange(v -> pushFx(v, net.luminary.light.LightFx::withFlareLength, net.luminary.light.LightFx::flareLength));
        flareWidth.onChange(v -> pushFx(v, net.luminary.light.LightFx::withFlareWidth, net.luminary.light.LightFx::flareWidth));
        // The slider moves in fractions and a light only takes whole numbers, so the field shows the whole
        // number and only a change of whole number goes out.
        flareRays.onChange(v -> flareRaysField.set(Math.round(v)));
        flareRaysField.onChange(v -> {
            if (v == null) return;
            if (Math.round(flareRays.get()) != v) flareRays.set((float) v);
            push(l -> l.setFx(l.getFx().withFlareRays(v)));
        });
        dustOn.onChange(v -> push(l -> l.setFx(l.getFx().withDust(v))));
        dustDensity.onChange(v -> pushFx(v, net.luminary.light.LightFx::withDustDensity, net.luminary.light.LightFx::dustDensity));
        dustSize.onChange(v -> pushFx(v, net.luminary.light.LightFx::withDustSize, net.luminary.light.LightFx::dustSize));
        sssOn.onChange(v -> push(l -> l.setFx(l.getFx().withSss(v))));
        sssAmount.onChange(v -> pushFx(v, net.luminary.light.LightFx::withSssAmount, net.luminary.light.LightFx::sssAmount));
        cameraRel.onChange(LuminaryPaneEditor::toggleCameraRelative);
        locked.onChange(v -> push(l -> l.setLocked(v), true));   // must stay editable to unlock
        // Attachment edits ride the server commands so the rig logic stays in one place.
        attachOffX.onChange(v -> pushAttachOffset());
        attachOffY.onChange(v -> pushAttachOffset());
        attachOffZ.onChange(v -> pushAttachOffset());
        attachLocal.onChange(v -> pushAttachOffset());
        attachYawOff.onChange(v -> pushAttachAngles());
        attachPitchOff.onChange(v -> pushAttachAngles());
        attachModeState.onChange(v -> {
            if (loading) return;
            LuminaryLight light = selected();
            if (light != null && !refuseIfLocked(light)) rigCommandStep(light, "attachmode", " " + v.toLowerCase(Locale.ROOT));
        });
        posXF.onChange(v -> pushPosition());
        posYF.onChange(v -> pushPosition());
        posZF.onChange(v -> pushPosition());
        soloState.onChange(v -> {
            if (loading || selectedId == null) return;
            if (v) LuminaryModClient.setSoloed(selectedId);
            else LuminaryModClient.clearSolo();
        });
        goboState.onChange(v -> {
            if (loading) return;
            applyGobo(v);
        });
        filterField.onChange(v -> refreshLists());
        kelvin.onChange(finite(v -> {
            if (loading) return;
            float[] rgb = KelvinConverter.toRgb(Math.round(v));
            color.set((Math.round(rgb[0] * 255) << 16) | (Math.round(rgb[1] * 255) << 8) | Math.round(rgb[2] * 255));
        }));
        seedSpread.onChange(finite(v -> push(l -> l.setSeedSpread(v))));
        rangeRings.onChange(v -> {
            if (!loading && selectedId != null) LuminaryModClient.setRangeRings(selectedId, v);
        });
        coneViz.onChange(v -> {
            if (!loading && selectedId != null) LuminaryModClient.setConeViz(selectedId, v);
        });
        visualiser.onChange(v -> {
            if (!loading && v != WireframeRenderer.isEnabled()) WireframeRenderer.toggle();
        });
        waveformName.onChange(v -> sendAnimTuning());
        phaseOffset.onChange(v -> sendAnimTuning());
        easeName.onChange(v -> sendAnimTuning());
        ppExposure.onChange(v -> pushPostProcess(0));
        ppSaturation.onChange(v -> pushPostProcess(1));
        ppContrast.onChange(v -> pushPostProcess(2));
        ppBloom.onChange(v -> pushPostProcess(3));

        playerSel.onChange(v -> { if (!loading) syncPlayerPpSliders(); });
        plExposure.onChange(v -> pushPlayerPp());
        plSaturation.onChange(v -> pushPlayerPp());
        plContrast.onChange(v -> pushPlayerPp());
        plBloom.onChange(v -> pushPlayerPp());

        selectedScene.onChange(name -> {
            if (!loading) updateSceneStatus();
            updateTabButtons();
        });
        selectedGroup.onChange(name -> {
            if (!loading) syncGroupFromMembers(name);
            updateTabButtons();
        });
        // A drag would run the command every frame, and each run is a chat line for every operator,
        // so only the value let go at is sent, once the drag is over (see throttledCmd). Nothing is
        // sent for a group with no row in the list, as its buttons are greyed then.
        groupBrightness.onChange(finite(v -> {
            if (loading || !groupRowSelected()) return;
            String target = "luminary group setbrightness " + selectedGroup.get();
            String command = String.format(Locale.ROOT, "%s %.3f", target, v);
            groupValueBurst(selectedGroup.get(), true, command);
            throttledCmd(target, command);
        }));
        groupColor.onChange(rgb -> {
            if (loading || !groupRowSelected()) return;
            String target = "luminary group setcolor " + selectedGroup.get();
            String command = String.format(Locale.ROOT, "%s %.3f %.3f %.3f", target,
                    ((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f);
            groupValueBurst(selectedGroup.get(), false, command);
            throttledCmd(target, command);
        });
        groupTint.onChange(rgb -> {
            if (loading || !groupRowSelected()) return;
            SetGroupTintC2SPacket packet = new SetGroupTintC2SPacket(selectedGroup.get(),
                    ((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f, false);
            groupTintStep(selectedGroup.get(), packet, true);
            net.luminary.network.ClientNet.toServer(packet);
            holdFollow();
        });

        qualityName.onChange(v -> {
            if (loading) return;
            ShadowQuality was = ShadowSettings.getQuality();
            ShadowQuality now = ShadowQuality.values()[ordinal(QUALITIES, v)];
            ShadowSettings.setQuality(now);
            holdFollow();
            // This client's setting, so it needs no permission to step.
            if (was != now) {
                flushUndo();
                pushStep(List.of(), false, true, () -> ShadowSettings.setQuality(was), () -> ShadowSettings.setQuality(now),
                        valueGuard(ShadowSettings::getQuality, was));
            }
        });
        ambient.onChange(v -> {
            if (loading) return;
            // NaN and infinity are refused, as in the FX boxes: nothing is sent and the box goes
            // back to the world's value on the next tick.
            if (v == null || !Float.isFinite(v)) {
                ambientResyncNextTick = true;
                return;
            }
            // The world keeps ambient between 0 and 4 (see LightManager.clampAmbient), so the box
            // shows what was kept on the next tick.
            float kept = net.luminary.light.LightManager.clampAmbient(v);
            float was = LuminaryModClient.getAmbientOverride();
            openBurst("ambient", List.of(), false, false, () -> () -> sendAmbient(was), () -> sendAmbient(kept),
                    () -> valueGuard(LuminaryModClient::getAmbientOverride, was));
            // Shown at once, but only where the server will take it: it lights the whole world.
            boolean taken = serverTakesEdits();
            if (taken) LuminaryModClient.setAmbientOverride(kept);
            net.luminary.network.ClientNet.toServer(new SetAmbientC2SPacket(kept));
            holdFollow();
            if (kept != v || !taken) ambientResyncNextTick = true;
        });
        globalGlassTint.onChange(v -> {
            if (loading) return;
            // NaN and infinity are refused, as in Ambient: the box shows the kept value on the next tick.
            if (v == null || !Float.isFinite(v)) {
                globalsResyncNextTick = true;
                return;
            }
            float was = ShadowSettings.getGlassTint();
            openBurst("glass-tint", List.of(), false, true, () -> () -> setGlassTint(was), () -> setGlassTint(v),
                    () -> valueGuard(ShadowSettings::getGlassTint, was));
            ShadowSettings.setGlassTint(v);
            glassTintDirty = true;      // persisted on the next tick boundary, not per drag frame
            holdFollow();
        });
    }

    /** A typed box takes any text, so NaN and infinity can arrive here. They are refused: nothing is
     *  sent, and the light's own value goes back in the box on the next tick. */
    private static Consumer<Float> finite(Consumer<Float> listener) {
        return v -> {
            if (!loading && (v == null || !Float.isFinite(v))) {
                resyncNextTick = true;
                return;
            }
            listener.accept(v);
        };
    }

    private static boolean allFinite(float... values) {
        for (float v : values) {
            if (!Float.isFinite(v)) return false;
        }
        return true;
    }

    /** Writes a Global Glass Tint change to the client config now, if one is waiting. */
    private static void persistGlassTint() {
        if (!glassTintDirty) return;
        glassTintDirty = false;
        ShadowSettings.persist();
    }

    private static int ordinal(List<String> options, String value) {
        int i = options.indexOf(value);
        return Math.max(0, i);
    }

    /** The editor keys and {@code /luminary editor toggle}: opens the editor with the mouse free; when
     *  it is open and a click on the world gave the game the mouse, frees the mouse; otherwise closes
     *  it. After Pane's Toggle Pane overlay key, the free-mouse key or any other lock it closes. */
    public static void toggle() {
        if (window == null) window = build();
        if (!PaneOverlay.hasWindow(window)) {
            lockedByWorldClick = false;
            showWindow();
            if (!PaneOverlay.cursorActive()) PaneOverlay.toggleCursor();
        } else if (lockedByWorldClick && !PaneOverlay.cursorActive() && gameHasMouse()) {
            // The player clicked the world to play with the editor up: this press only frees the mouse.
            lockedByWorldClick = false;
            PaneOverlay.toggleCursor();
        } else {
            hide();
        }
    }

    /** Puts the built window on screen with its controls filled from the current state. The mouse
     *  is left as it is. */
    private static void showWindow() {
        // Opens without operator permission too: the Global tab's client settings (shadow
        // quality, Patch Shader Pack) live only here. Edits are refused with a toast instead.
        requireEditPermission();
        refreshAll();
        syncGlobals();
        syncPlayerPpSliders();
        resyncSelected();   // a command may have changed the light while the editor was shut
        refreshSubsurfaceStatus();
        refreshKeyNames();   // the key may have been rebound while it was shut
        updateServerNote();   // the server may have changed while it was shut
        PaneOverlay.addWindow(window);
    }

    /** True from a click on the world that the gizmo declined while the editor was open (the game
     *  then takes the mouse) until Pane's cursor is out again or the editor closes. Only that lock
     *  makes the editor key free the mouse; a lock from any key leaves the key closing the editor. */
    private static boolean lockedByWorldClick;

    /** True when the main or second editor key is set to this mouse button (and, on NeoForge, its
     *  modifier is held), so a press of it is the key itself and not a click on the world. The button is
     *  in Pane's numbering, GLFW's on every version (0 left, 1 right, 2 middle). */
    private static boolean editorKeyOnMouse(int button) {
        for (KeyMapping k : new KeyMapping[] { LuminaryConfig.EDITOR_KEY, LuminaryConfig.ALTERNATE_EDITOR_KEY }) {
            if (k == null) continue;
            InputConstants.Key key = net.luminary.config.RobustKeybind.boundKey(k);
            if (key == null || key.getType() != InputConstants.Type.MOUSE) continue;
            int bound = key.getValue();
//? if >=26.3 {
            /*// 26.3 numbers mouse buttons as SDL does (left 1, middle 2, right 3, then 4 and up); turn the
            // bound one into Pane's numbers the way Pane's SdlInput.fromGameButton does.
            bound = bound == InputConstants.MOUSE_BUTTON_LEFT ? 0 : bound == InputConstants.MOUSE_BUTTON_RIGHT ? 1
                    : bound == InputConstants.MOUSE_BUTTON_MIDDLE ? 2 : bound - 1;
*///?}
            if (bound == button && net.luminary.config.RobustKeybind.modifierActive(k)) return true;
        }
        return false;
    }

    /** Pane clears its cursor flag on every grab attempt, even one the game refuses (the window
     *  doesn't have focus), so the flag can say "locked" while the mouse is free. A press judged by
     *  the flag would then only flip it and look like it did nothing. Ask the game instead. */
    static boolean gameHasMouse() {
        return Minecraft.getInstance().mouseHandler.isMouseGrabbed();
    }

    /** True while the editor window is on screen. */
    public static boolean isOpen() {
        return window != null && PaneOverlay.hasWindow(window);
    }

    /** Closes the editor, as pressing its key with it open does; nothing when it is shut. */
    public static void close() {
        if (isOpen()) hide();
    }

    /** True when the editor uses the side-by-side layout. */
    public static boolean isHorizontal() {
        return horizontalLayout;
    }

    /** Switches the layout as the Global tab's box does (saved, and the window rebuilt). */
    public static void setHorizontal(boolean on) {
        if (on != layoutWide.get()) layoutWide.set(on);
    }

    /** Ctrl+Z in the editor: undoes the editor's last change. An edit still being made (a drag
     *  within the last half second) is closed first, as the key does, so it is the one undone.
     *  While a create, delete or restore has yet to show here, it waits for it, as the key does. */
    public static void undo() {
        if (historyWaitPending() || !queuedHistorySteps.isEmpty()) {
            queuedHistorySteps.add(true);
            return;
        }
        flushAndStep(true);
        resyncSelection();
    }

    /** Ctrl+Y in the editor: redoes the last undone change. An edit still being made is closed
     *  first, as for undo: being newer, it clears what was there to redo. Waits as undo does. */
    public static void redo() {
        if (historyWaitPending() || !queuedHistorySteps.isEmpty()) {
            queuedHistorySteps.add(false);
            return;
        }
        flushAndStep(false);
        resyncSelection();
    }

    /** Puts settings changed from outside the editor (a command) back into its controls. */
    public static void refreshGlobals() {
        if (window == null) return;
        if (buttonHeldInPane()) {
            // Not over a slider being dragged: the sliders follow once it is let go (followGlobals).
            loading = true;
            qualityName.set(QUALITIES.get(ShadowSettings.getQuality().ordinal()));
            visualiser.set(WireframeRenderer.isEnabled());
            loading = false;
        } else {
            syncGlobals();
        }
        LuminaryLight light = selected();
        if (light != null) {
            loading = true;
            rangeRings.set(LuminaryModClient.isRangeRingsOn(light.getId()));
            coneViz.set(LuminaryModClient.isConeVizOn(light.getId()));
            soloState.set(light.getId().equals(LuminaryModClient.getSoloedId()));
            loading = false;
        }
    }

    /** /luminary editor: opens the editor like the key does, but never closes it. */
    public static void open() {
        if (window != null && PaneOverlay.hasWindow(window)) {
            if (!PaneOverlay.cursorActive()) PaneOverlay.toggleCursor();
            return;
        }
        toggle();
    }

    /** The designer and the patcher belong to the editor: whatever takes the editor away, they
     *  go with it the same tick. */
    private static void closeOrphans() {
        if (window != null && PaneOverlay.hasWindow(window)) return;
        if (LuminaryPaneGobo.isShown()) LuminaryPaneGobo.close();
        if (LuminaryPanePatcher.isShown()) LuminaryPanePatcher.close();
    }

    private static void hide() {
        lockedByWorldClick = false;
        // A gizmo drag still going on (the grab key, or a handle whose release comes next tick)
        // carries on as a step of its own from here, so its last movement still goes on the history.
        UUID gizmoLight = openGizmoLight();
        flushUndo();
        rearmGizmoEdit(gizmoLight);
        sendThrottled();   // the last value of a drag still waiting to go out
        offsetWait = null;   // the boxes are filled again when the editor opens
        persistGlassTint();
        // A press still held on a slider, a window's title bar or a gizmo handle would lose its
        // release once the mouse goes back to the game, and the drag would carry on. End it here,
        // without clicking a button the pointer happens to be on.
        net.luminary.render.LuminaryGizmo.endPointerDrag();
        if (draggingInPane()) {
            PaneWindows.releaseHeld(window);
            LuminaryPaneGobo.releaseHeld();
            LuminaryPanePatcher.releaseHeld();
        }
        // A press held with another button (a right-button scrub on a number field) gets no
        // release either.
        PaneWindows.interrupt(window);
        PaneOverlay.removeWindow(window);
        // The designer, patcher and timeline are separate windows opened from here; they go with
        // it, and drop whatever is held in them. A keyframe drag or scrub in the timeline is
        // undone, not sent.
        LuminaryPaneGobo.close();
        LuminaryPanePatcher.close();
        LuminaryPaneTimeline.close();
        closeEditorDialog();
        if (PaneOverlay.cursorActive()) PaneOverlay.toggleCursor();
    }

    /** Disconnect: nothing Luminary draws may outlive the world it edits, or it would sit
     *  on the title screen. Pending edits are dropped, not flushed: the world is going away. */
    public static void closeAll() {
        lockedByWorldClick = false;
        pendingBefore = null;
        pendingPos = null;
        pendingStep = null;
        gizmoEditOpen = false;
        armedProps = null;
        armedPos = null;
        structureWaits.clear();   // a create or delete still waiting belongs to the world being left
        sceneWaits.clear();
        replayWaits.clear();
        queuedHistorySteps.clear();
        renamedGroupTo = null;
        // The scene and group picked belong to the world being left too: kept, a Group slider or
        // picker would act on that name in the next world.
        loading = true;
        selectedScene.set("");
        selectedGroup.set("");
        loading = false;
        throttled.clear();
        offsetWait = null;
        resyncNextTick = false;
        globalsResyncNextTick = false;
        followHoldTicks = 0;
        persistGlassTint();   // a client setting, not the world's: it outlives the world
        stopAddWait();   // a + Add still waiting belongs to the world being left
        PaneWindows.interrupt(window);
        if (window != null) PaneOverlay.removeWindow(window);
        LuminaryPaneTimeline.close();
        LuminaryPaneGobo.close();
        LuminaryPanePatcher.close();
        closeEditorDialog();
        if (PaneOverlay.cursorActive()) PaneOverlay.toggleCursor();
        // toggleCursor does nothing while a screen is open or the level is gone, which is most
        // disconnects. A button held at that moment would then make the next world's mouse grab
        // be refused, so reset the overlay's cursor state without touching the mouse.
        PaneOverlay.onCursorLocked();
        undoStack = new UndoStack(64);
        screenWasOpen = false;
        cursorBeforeScreen = false;
        multiSel.set(java.util.Set.of());
        clearSelection();
    }

    private static void closeEditorDialog() {
        if (editorDialog != null) editorDialog.close();
        editorDialog = null;
    }

    /** The same permission the server checks. Without it every edit is silently dropped, so
     *  this says why. */
    static boolean requireEditPermission() {
        boolean allowed = hasEditPermission();
        if (!allowed) Toasts.show("Editing lights needs operator permission");
        return allowed;
    }

    /** True when the server will take this player's edits: it is on this build's protocol, and the
     *  player has permission. */
    private static boolean serverTakesEdits() {
        return net.luminary.network.ClientNet.serverMatched() && hasEditPermission();
    }

    /** The player has the permission the server checks for edits (operator, level 2). No toast;
     *  {@link #requireEditPermission} shows one. */
    public static boolean hasEditPermission() {
        Minecraft mc = Minecraft.getInstance();
        boolean allowed = false;
        if (mc.player != null) {
//? if <1.21.11 {
            allowed = mc.player.hasPermissions(2);
//?} else {
            /*allowed = mc.player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
*///?}
        }
        return allowed;
    }

    /** Where the editor sits on screen, or null while it is hidden. */
    static net.ethrocky.pane.core.Rect shownBounds() {
        return window != null && PaneOverlay.hasWindow(window) ? window.bounds() : null;
    }

    /** True while any Luminary window is on screen: the editor, the timeline, the gobo window or the patcher. */
    static boolean anyWindowShown() {
        return (window != null && PaneOverlay.hasWindow(window)) || LuminaryPaneTimeline.isShown()
                || LuminaryPaneGobo.isShown() || LuminaryPanePatcher.isShown();
    }

    private static boolean screenWasOpen;
    private static boolean cursorBeforeScreen;
    private static boolean pointerWasLive;

    /** The game took the mouse back, or a screen opened over the windows, with a press still held
     *  on one of them. Its release goes to the game or the screen, so a slider, a number field
     *  scrub or a keyframe drag would carry on when the pointer comes back. Drop it then. */
    private static void dropHeldPresses() {
        boolean live = PaneOverlay.pointerActive() && Minecraft.getInstance().screen == null;
        if (pointerWasLive && !live) {
            PaneWindows.interrupt(window);
            LuminaryPaneGobo.interrupt();
            LuminaryPanePatcher.interrupt();
            LuminaryPaneTimeline.interrupt();
        }
        pointerWasLive = live;
    }

    /** Closing a vanilla screen re-locks the cursor unless the pointer happens to be over a
     *  window, which would leave the windows up with the game holding the mouse. If Pane had the
     *  cursor when the screen opened, hand it back when the screen closes. Not while F1 hides the
     *  windows with the HUD and Pane leaves them out of input: then the game keeps the mouse, as it
     *  would with no window up. */
    private static void trackScreenCursor() {
        Minecraft mc = Minecraft.getInstance();
        boolean screenOpen = mc.screen != null;
        if (screenOpen && !screenWasOpen) {
            cursorBeforeScreen = PaneOverlay.cursorActive();
        } else if (!screenOpen && screenWasOpen) {
            if (cursorBeforeScreen && !PaneOverlay.cursorActive() && anyWindowShown() && !PaneOverlay.hiddenWithHud()) {
                PaneOverlay.toggleCursor();
            }
            cursorBeforeScreen = false;
        }
        screenWasOpen = screenOpen;
    }

    // ---- window structure ----

    private static Window build() {
        // y = 8: Pane keeps a window's height within the screen less 8 pixels and within the room
        // below its top, so 8 gives the editor the full height.
        Window win = PaneWindows.mouseHint(Window.of("Luminary (Pane)").at(30, 8));
        win.closable(LuminaryPaneEditor::hide);
        historyRows.clear();   // the old window's strips go with it
        fieldsOf.clear();      // and its number fields
        // Side-by-side needs room: don't let a resize crush the two columns into each other.
        if (horizontalLayout) win.minSize(520, 160);
        win.add(Tabs.of()
                .tab("Lights", lightsTab())
                .tab("Scenes", scenesTab())
                .tab("Groups", groupsTab())
                .tab("Global", globalTab())
                .tab("Players", playersTab()));
        return win;
    }

    private static Component lightsTab() {
        Component sel = selectionColumn();
        Component props = propertiesColumn();
        if (horizontalLayout) {
            Panel row = Panel.row();
            row.style(Style.empty().padding(0).gap(8));
            row.align(Flex.Align.START);
            row.add(sel);
            props.grow(1);
            row.add(props);
            return row;
        }
        Panel col = bareColumn();
        col.add(sel);
        col.add(props);
        return col;
    }

    private static Component selectionColumn() {
        Panel p = bareColumn();
        TextInput filter = TextInput.of(filterField);
        Component filterBox = labeled("Filter", filter);
        p.add(filterBox);
        // The server note goes into this box under the text box, and only while there is something
        // to say, so it leaves no empty line the rest of the time (see updateServerNote).
        serverNoteBox = filterBox;
        serverNoteLabel = Label.of(serverNote);
        serverNoteLabel.style(Style.empty().fg(0xFFFFCC44));
        serverNoteShown = false;
        serverNoteKey = null;   // a new window: work the note out again and put it in if it is due
        updateServerNote();
        lightList = ListView.of(selectedName, List.of()).multiSelect(multiSel)
                .rowContextMenu(name -> ContextMenu.of()
                        .item("Duplicate", () -> copyLight(name))
                        .separator()
                        .item("Delete", () -> {
                            editorDialog = Dialog.confirm("Delete '" + name + "'?",
                                    "Ctrl+Z brings it back.", () -> {
                                        deleteLights(List.of(name));
                                        if (name.equals(selectedName.get())) clearSelection();
                                    });
                        }));
        ScrollContainer scroll = ScrollContainer.of(80);
        scroll.align(Flex.Align.STRETCH);
        scroll.add(lightList);
        p.add(scroll);

        Panel actions = Panel.row();
        actions.style(Style.empty().padding(0));
        actions.add(Button.of("+ Add").onClick(LuminaryPaneEditor::addLight));
        actions.add(Button.of("Copy").onClick(() -> {
            LuminaryLight light = selected();
            if (light != null) copyLight(light.getName());
        }).tooltip(Tooltips.wrap("Duplicate the selected light in place")));
        actions.add(Button.of("Delete").onClick(LuminaryPaneEditor::deleteSelected));
        actions.add(Button.of("TP").onClick(() -> {
            LuminaryLight light = selected();
            if (light == null) return;
            // A camera-relative light's position is an offset from each player's camera, not a place.
            // /luminary light tp refuses it too.
            if (light.isCameraRelative()) {
                refuse(light.getName() + " is camera relative, so there is nowhere to go to");
                return;
            }
            cmd(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f",
                    light.getPosition().x, light.getPosition().y, light.getPosition().z));
        }).tooltip(Tooltips.wrap("Teleport to the selected light")));
        p.add(actions);

        Panel tools = row(p);
        tools.add(Button.of("+ Proj").onClick(() -> {
                    if (net.luminary.network.ClientNet.toServer(new CreateProjectorC2SPacket())) awaitCreate(NEAR_PLAYER);
                })
                .tooltip(Tooltips.wrap("Create a projector light (projects gobos)")));
        tools.add(Button.of("Copy Props").onClick(LuminaryPaneEditor::copyProps)
                .tooltip(Tooltips.wrap("Copy the selected light's settings (colour, brightness, shape, falloff, "
                        + "shadows, glass tint and FX) so Paste can put them on another light. "
                        + "Position, Camera Relative, name, lock and notes are not copied.")));
        tools.add(Button.of("Paste").onClick(LuminaryPaneEditor::pasteProps)
                .tooltip(Tooltips.wrap("Paste copied settings onto the selected light")));
        p.add(Checkbox.of("Solo (show only this light)", soloState));

        p.add(Label.of(multiInfo).dim(true)
                .tooltip(Tooltips.wrap("Ctrl-click to add, shift-click for a range")));
        Panel selRow = row(p);
        selRow.add(Button.of("All").onClick(() -> multiSel.set(new java.util.LinkedHashSet<>(lastNames))));
        selRow.add(Button.of("None").onClick(() -> multiSel.set(java.util.Set.of())));
        selRow.add(Button.of("Delete Sel.").onClick(LuminaryPaneEditor::bulkDelete)
                .tooltip(Tooltips.wrap("Delete every selected light")));

        // Bulk brightness: slider + draggable number field, applies live to all selected.
        p.add(sliderRow("Bulk brightness (all selected)", bulkBrightness, 0f, 8f));
        p.add(labeled("Bulk colour (all selected)", ColorPicker.of(bulkColor)));

        // Group is text, so it applies on Enter rather than per keystroke.
        TextInput grpField = TextInput.of(bulkGroup);
        grpField.tooltip(Tooltips.wrap("Group name (empty clears). Enter applies to all selected."));
        grpField.onSubmit(() -> {
            String g = bulkGroup.get().trim();
            // Empty or "none" takes the lights out of their group, as setgroup <light> none does.
            boolean none = g.isEmpty() || net.luminary.light.LightNames.meansNoGroup(g);
            String problem = none ? null : net.luminary.light.LightNames.problem(g);
            if (problem != null) {
                refuse(problem);
                return;
            }
            bulkApplyLive(l -> l.setGroup(none ? null : g), false, false);
        });
        p.add(labeled("Bulk group (Enter applies)", grpField));
        return p;
    }

    private static Component propertiesColumn() {
        Panel p = bareColumn();
        p.add(Label.of("Name (Enter applies)").dim(true));
        TextInput nameInput = TextInput.of(nameField);
        nameInput.onSubmit(LuminaryPaneEditor::pushName);
        p.add(nameInput);

        p.add(Tabs.of()
                .tab("Core", coreTab())
                .tab("Shape", shapeTab())
                .tab("Shadow", shadowsTab())
                .tab("Anim", animTab())
                .tab("Adv", advTab())
                .tab("FX", fxTab()));
        return p;
    }

    private static Component coreTab() {
        // Same states in both variants: Responsive swaps layout, not data.
        return Responsive.of()
                .when(0, coreColumn(false))
                .when(320, coreColumn(true));
    }

    private static Component coreColumn(boolean wide) {
        Panel p = bareColumn();
        if (wide) {
            Panel top = Panel.row();
            top.style(Style.empty().padding(0).gap(6));
            top.add(ColorPicker.of(color));
            Panel sliders = bareColumn();
            sliders.grow(1);
            sliders.add(sliderRow("Brightness", brightness, 0f, 10f));
            sliders.add(sliderRow("Radius", radius, 0f, 256f));
            sliders.add(sliderRow("Glass Tint", glassTint, 0.01f, 3f));
            top.add(sliders);
            p.add(top);
        } else {
            p.add(ColorPicker.of(color));
            p.add(sliderRow("Brightness", brightness, 0f, 10f));
            p.add(sliderRow("Radius", radius, 0f, 256f));
            p.add(sliderRow("Glass Tint", glassTint, 0.01f, 3f));
        }
        Panel historyRow = Panel.row();
        historyRow.style(Style.empty().padding(0).gap(2));
        historyRows.add(historyRow);
        rebuildHistoryRow();
        p.add(labeled("Recent colours", historyRow));
        p.add(sliderRow("Kelvin (drag to apply)", kelvin, 1000f, 12000f));
        p.add(labeled("Type", Dropdown.of(typeName, TYPES)));
        p.add(Checkbox.of("Persistent", persistent));
        TextInput groupInput = TextInput.of(groupField);
        groupInput.onSubmit(LuminaryPaneEditor::pushGroup);
        p.add(labeled("Group (Enter applies)", groupInput));

        Panel pos = Panel.row();
        pos.style(Style.empty().padding(0).gap(4));
        pos.align(Flex.Align.CENTER);
        pos.add(positionField(posXF));
        pos.add(positionField(posYF));
        pos.add(positionField(posZF));
        p.add(labeled("Position X / Y / Z (drag to nudge)", pos));
        return p;
    }

    private static Component shapeTab() {
        Panel p = bareColumn();
        p.add(sliderRow("Yaw (turn)", yaw, -180f, 180f));
        p.add(sliderRow("Pitch (tilt)", pitch, -90f, 90f));
        p.add(Label.of(gizmoHint).dim(true));
        p.add(sliderRow("Outer Cone", angle, 1f, 179f));
        p.add(sliderRow("Inner Cone", innerAngle, 0f, 179f));
        p.add(sliderRow("Hardness", hardness, 0f, 1f));
        p.add(labeled("Falloff", Dropdown.of(falloffName, FALLOFFS)));
        p.add(sliderRow("Exponent", falloffExp, 0.1f, 5f));
        p.add(sliderRow("Seed Spread", seedSpread, 0f, 4f));
        Panel reset = row(p);
        reset.add(Button.of("Reset Falloff").onClick(LuminaryPaneEditor::resetFalloff));
        p.add(Checkbox.of("Range Rings", rangeRings)
                .tooltip(Tooltips.wrap("Full-radius and half-power rings in the visualiser (point/area)")));
        p.add(Checkbox.of("Cone Visualiser", coneViz)
                .tooltip(Tooltips.wrap("Inner/outer cone wireframes in the visualiser (directional)")));
        return p;
    }

    private static Component shadowsTab() {
        Panel p = bareColumn();
        // Every version Luminary ships draws block and entity occluders, 26.x included. They only
        // show with Iris and a patched pack.
        Component casters = labeled("Shadow Casters", Dropdown.of(shadowModeName, SHADOW_MODES));
        p.add(casters);
        // The full-slots hint goes into this box under the dropdown, and only while there is
        // something to say, so it leaves no empty line the rest of the time (see updateSlotHint).
        slotHintBox = casters;
        slotHintLabel = Label.of(slotHint).dim(true);
        slotHintShown = false;
        slotHintKey = -1;   // a new window: work the hint out again and put it in if it is due
        updateSlotHint();
        // 64 is the most a light keeps (LuminaryLight.setShadowBlockRange), as the command and the docs say.
        p.add(sliderRow("Block Range", shadowRange, 0f, 64f));
        p.add(Checkbox.of("Soft Block Dimming", softDim)
                .tooltip(Tooltips.wrap("Old soft voxel dimming behind blocks - not the shadow map")));
        return p;
    }

    private static Component animTab() {
        Panel p = bareColumn();
        p.add(Label.of(animStatus).dim(true));
        Panel fade = row(p);
        fade.add(Button.of("Fade In").onClick(() -> lightAnim("fadein", tickArg())));
        fade.add(Button.of("Fade Out").onClick(() -> lightAnim("fadeout", tickArg())));
        TextInput ticks = NumberField.of(animTicks, 1f, 1200f);
        ticks.style(Style.empty().width(46));
        ticks.tooltip(Tooltips.wrap("Fade length in ticks"));
        fade.add(ticks);
        p.add(sliderRow("Flicker Amount", flickerAmt, 0f, 1f));
        p.add(sliderRow("Pulse Amplitude", pulseAmp, 0f, 1f));
        p.add(sliderRow("Pulse Period (ticks)", pulsePeriod, 4f, 200f));
        Panel run = row(p);
        run.add(Button.of("Flicker").onClick(() ->
                lightAnim("flicker", fmt(flickerAmt.get()))));
        run.add(Button.of("Pulse").onClick(() ->
                lightAnim("pulse", fmt(pulseAmp.get()) + " " + Math.round(pulsePeriod.get()))));
        run.add(Button.of("Stop").onClick(() -> lightAnim("animstop", null)));

        p.add(Label.of("Presets").dim(true));
        Panel pre1 = row(p);
        pre1.add(Button.of("Candle").onClick(() -> sendAnimPreset(flickerMode(), 0.12f, 10)));
        pre1.add(Button.of("Fire").onClick(() -> sendAnimPreset(flickerMode(), 0.38f, 4)));
        pre1.add(Button.of("Neon").onClick(() -> sendAnimPreset(flickerMode(), 0.55f, 3)));
        Panel pre2 = row(p);
        pre2.add(Button.of("Lightning").onClick(() -> sendAnimPreset(flickerMode(), 0.9f, 180)));
        pre2.add(Button.of("Off").onClick(LuminaryPaneEditor::animOff));

        p.add(labeled("Waveform", Dropdown.of(waveformName, WAVEFORMS)));
        p.add(sliderRow("Phase Offset", phaseOffset, 0f, 1f));
        p.add(labeled("Ease", Dropdown.of(easeName, EASES)));

        Panel tl = row(p);
        tl.add(Button.of("Timeline...").onClick(LuminaryPaneTimeline::toggle)
                .tooltip(Tooltips.wrap("Keyframe editor: brightness, colour, position and direction over time")));
        return p;
    }

    private static int flickerMode() {
        return LuminaryLight.FalloffProfile.Mode.FLICKER.ordinal();
    }

    /** Looks that are off until asked for: each goes on or off per light, for the shot. */
    private static Component fxTab() {
        Panel p = bareColumn();
        p.add(Checkbox.of("Lens Flare", flareOn)
                .tooltip(Tooltips.wrap("A glow and rays over the picture where this light is. "
                        + "Goes behind solid blocks and shows with the HUD hidden. A spot only flares from in or near its beam, "
                        + "and a panel from in front. Shows with or without shaders, even where the light itself lights nothing.")));
        p.add(sliderRow("Flare Scale", flareScale, net.luminary.light.LightFx.SCALE_MIN, net.luminary.light.LightFx.SCALE_MAX));
        p.add(sliderRow("Flare Length (sideways)", flareLength, net.luminary.light.LightFx.STRETCH_MIN, net.luminary.light.LightFx.STRETCH_MAX));
        p.add(sliderRow("Flare Width (up and down)", flareWidth, net.luminary.light.LightFx.STRETCH_MIN, net.luminary.light.LightFx.STRETCH_MAX));
        p.add(wholeNumberRow("Flare Rays", flareRays, flareRaysField, 0, net.luminary.light.LightFx.RAYS_MAX, net.luminary.light.LightFx.RAYS_CAP));
        p.add(Checkbox.of("Dust Motes", dustOn)
                .tooltip(Tooltips.wrap("Specks floating in the air this light reaches, tinted by its colour, paler with shaders. "
                        + "Shows with or without shaders, even where the light itself lights nothing. Follows the game's Particles setting.")));
        p.add(sliderRow("Dust Density", dustDensity, net.luminary.light.LightFx.DENSITY_MIN, net.luminary.light.LightFx.DENSITY_MAX));
        p.add(sliderRow("Dust Size", dustSize, net.luminary.light.LightFx.SIZE_MIN, net.luminary.light.LightFx.SIZE_MAX));
        p.add(Checkbox.of("Subsurface Scattering", sssOn)
                .tooltip(Tooltips.wrap("This light shines through what the shader pack marks as thin, such as leaves and plants. With Photon "
                        + "that is also vines, packed and blue ice, and wool faintly, and its Hardcoded SSS option has to be on. Works with a patched "
                        + "Photon, Complementary, BSL, Super Duper Vanilla, Solas, Bliss, MakeUp or Mellow. A wall between the light and the surface only stops it with block shadows on for this light.")));
        p.add(sliderRow("Subsurface Amount", sssAmount, 0f, net.luminary.light.LightFx.AMOUNT_MAX));
        p.add(Label.of(sssStatus).dim(true));
        return p;
    }

    private static Component advTab() {
        Panel p = bareColumn();
        p.add(sliderRow("Bright R", brightR, 0f, 4f));
        p.add(sliderRow("Bright G", brightG, 0f, 4f));
        p.add(sliderRow("Bright B", brightB, 0f, 4f));
        p.add(sliderRow("Surface Mul", surfaceMul, 0f, 4f));
        p.add(sliderRow("Fog Mul", fogMul, 0f, 8f));
        p.add(sliderRow("Absolute", absoluteMul, 0f, 1f));
        p.add(sliderRow("Area Width", areaWidth, 0f, 32f));
        p.add(sliderRow("Area Height", areaHeight, 0f, 32f));
        p.add(sliderRow("Roll", roll, -180f, 180f));
        p.add(Checkbox.of("Camera Relative", cameraRel)
                .tooltip(Tooltips.wrap("Light follows your camera at a fixed offset (for first-person rigs / head lights). "
                        + "Toggling keeps it where it is.")));
        p.add(Checkbox.of("Locked", locked)
                .tooltip(Tooltips.wrap("Blocks every change to this light from the editor, the gizmo, commands and "
                        + "the API, animation, link, track and attach included. Notes stay editable, and copy and "
                        + "delete still work. Effects already running keep playing.")));
        TextArea notes = TextArea.of(notesField).rows(3);
        notes.tooltip(Tooltips.wrap("Production notes - saved as you type"));
        p.add(labeled("Notes", notes));

        p.add(labeled("Projector Gobo", Dropdown.of(goboState, goboOptions)));
        Panel goboRow = row(p);
        goboRow.add(Button.of("Refresh gobos").onClick(LuminaryPaneEditor::refreshGobos)
                .tooltip(Tooltips.wrap("Reload PNG/GIF gobos from config/luminary/projectors")));
        goboRow.add(Button.of("Design...").onClick(LuminaryPaneGobo::show)
                .tooltip(Tooltips.wrap("Paint your own gobo pattern and save it")));

        p.add(Label.of(linkStatus).dim(true));
        p.add(labeled("Link to light (name)", TextInput.of(linkTarget)));
        Panel linkRow = row(p);
        linkRow.add(Button.of("Link").onClick(LuminaryPaneEditor::linkSelected)
                .tooltip(Tooltips.wrap("Linked lights mirror each other's edits")));
        linkRow.add(Button.of("Unlink").onClick(LuminaryPaneEditor::unlinkSelected));

        p.add(Label.of("Track entity (aim follows a target)").dim(true));
        TextInput trackField = TextInput.of(trackTarget);
        trackField.tooltip(Tooltips.wrap("A username or a selector like @e[type=player,limit=1,sort=nearest]. "
                + "Aims until Stop. For live autocomplete use /luminary light trackentity in chat."));
        p.add(labeled("Target (name or @selector)", trackField));
        Panel trackRow = row(p);
        trackRow.add(Button.of("Track").onClick(LuminaryPaneEditor::trackSelected)
                .tooltip(Tooltips.wrap("Aim this light at the target every tick, until stopped")));
        trackRow.add(Button.of("Stop").onClick(LuminaryPaneEditor::trackStopSelected));

        p.add(Label.of(attachStatus).dim(true));
        TextInput attachField = TextInput.of(attachTarget);
        attachField.tooltip(Tooltips.wrap("A username or a selector like @e[type=player,limit=1,sort=nearest]. "
                + "The light rides the entity: position = entity + offset. Combine with Track for a follow spot."));
        p.add(labeled("Attach to (name or @selector)", attachField));
        Panel attachRow = row(p);
        attachRow.add(Button.of("Attach").onClick(LuminaryPaneEditor::attachSelected)
                .tooltip(Tooltips.wrap("Parent this light to the entity. It keeps its current distance unless an offset is set.")));
        attachRow.add(Button.of("Detach").onClick(LuminaryPaneEditor::detachSelected)
                .tooltip(Tooltips.wrap("Release the light. It stays where it is.")));
        Panel attachOff = Panel.row();
        attachOff.style(Style.empty().padding(0).gap(4));
        attachOff.align(Flex.Align.CENTER);
        attachOff.add(positionField(attachOffX));
        attachOff.add(positionField(attachOffY));
        attachOff.add(positionField(attachOffZ));
        p.add(labeled("Attach offset X / Y / Z (drag to nudge)", attachOff));
        p.add(Checkbox.of("Offset follows facing (local, +Z = forward)", attachLocal)
                .tooltip(Tooltips.wrap("On: the offset rotates with the entity, as in 'always behind their back'. "
                        + "Off: world-aligned, as in 'always two blocks above'.")));
        Dropdown attachModeDrop = Dropdown.of(attachModeState, ATTACH_MODES);
        attachModeDrop.tooltip(Tooltips.wrap("Fixed: aim untouched. Relative: aim turns with the entity. "
                + "Headlamp: aim follows their exact look direction, and the offset turns with them."));
        p.add(labeled("Attach aim", attachModeDrop));
        Panel attachAng = Panel.row();
        attachAng.style(Style.empty().padding(0).gap(4));
        attachAng.align(Flex.Align.CENTER);
        attachAng.add(positionField(attachYawOff));
        attachAng.add(positionField(attachPitchOff));
        p.add(labeled("Aim offset Yaw / Pitch, degrees (drag to nudge)", attachAng)
                .tooltip(Tooltips.wrap("Extra swing applied after the rig aim (Relative/Headlamp), "
                        + "such as a headlamp tilted 15 degrees down, or 30 degrees off the shoulder.")));

        p.add(Label.of("Light Presets").dim(true));
        TextInput presetIn = TextInput.of(presetName);
        p.add(labeled("New preset name", presetIn));
        Panel saveRow = row(p);
        presetSave = Button.of("Save Preset").onClick(LuminaryPaneEditor::savePreset);
        presetSave.tooltip(Tooltips.wrap("Snapshot the selected light's look, shared world-wide"));
        saveRow.add(presetSave);
        updatePresetSave();
        presetList = ListView.of(selectedPreset, List.of());
        ScrollContainer presetScroll = ScrollContainer.of(60);
        presetScroll.align(Flex.Align.STRETCH);
        presetScroll.add(presetList);
        p.add(presetScroll);
        Panel presetRow = row(p);
        presetApply = Button.of("Apply").onClick(() -> {
            LuminaryLight light = selected();
            if (light != null && !light.isLocked() && !selectedPreset.get().isEmpty()) {
                // A preset sets the light's settings and its gobo; the step puts both back.
                java.util.Set<UndoSteps.Facet> f = java.util.EnumSet.of(UndoSteps.Facet.PROPS, UndoSteps.Facet.GOBO);
                java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(List.of(light.getId()), f);
                ApplyPresetC2SPacket packet = new ApplyPresetC2SPacket(selectedPreset.get(), light.getId());
                net.luminary.network.ClientNet.toServer(packet);
                pushLightStep(before, f, true, true, false, () -> net.luminary.network.ClientNet.toServer(packet));
            }
        });
        presetRow.add(presetApply);
        presetDelete = Button.of("Delete").onClick(() -> {
            String name = selectedPreset.get();
            if (!name.isEmpty()) {
                SavePresetC2SPacket old = presetPacket(name);
                flushUndo();
                net.luminary.network.ClientNet.toServer(new DeletePresetC2SPacket(name));
                if (old != null) {
                    pushStep(List.of(), false, false, () -> net.luminary.network.ClientNet.toServer(old),
                            () -> net.luminary.network.ClientNet.toServer(new DeletePresetC2SPacket(name)));
                }
                // Grey at once, so a second press before the server's list arrives sends nothing.
                selectedPreset.set("");
            }
        });
        presetRow.add(presetDelete);
        updatePresetApply();
        return p;
    }

    private static Component scenesTab() {
        Panel p = bareColumn();
        sceneButtons.clear();
        sceneLightButtons.clear();
        sceneList = ListView.of(selectedScene, List.of());
        ScrollContainer scroll = ScrollContainer.of(80);
        scroll.align(Flex.Align.STRETCH);
        scroll.add(sceneList);
        p.add(scroll);
        p.add(Label.of(sceneStatus).dim(true));

        Panel act = row(p);
        act.add(sceneBtn(Button.of("Activate").onClick(() -> sceneCmd("activate"))));
        act.add(sceneBtn(Button.of("Deactivate").onClick(() -> sceneCmd("deactivate"))));

        Panel fade = row(p);
        fade.add(sceneBtn(Button.of("Fade In").onClick(() -> sceneFade("fadein"))));
        fade.add(sceneBtn(Button.of("Fade Out").onClick(() -> sceneFade("fadeout"))));
        TextInput ticks = NumberField.of(fadeTicks, 1f, 1200f);
        ticks.style(Style.empty().width(46));
        ticks.tooltip(Tooltips.wrap("Fade length in ticks"));
        fade.add(ticks);
        fade.add(sceneBtn(Button.of("Set Default").onClick(() -> sceneFade("setfade")))
                .tooltip(Tooltips.wrap("Make this the scene's default fade length")));

        Panel anim = row(p);
        anim.add(sceneBtn(Button.of("Flicker").onClick(() ->
                sceneAnim("flicker", fmt(flickerAmt.get())))).tooltip(Tooltips.wrap("Uses the Anim tab's amounts")));
        anim.add(sceneBtn(Button.of("Pulse").onClick(() ->
                sceneAnim("pulse", fmt(pulseAmp.get()) + " " + Math.round(pulsePeriod.get())))));
        anim.add(sceneBtn(Button.of("Stop").onClick(() -> sceneAnim("animstop", null))));

        Panel xfade = row(p);
        xfade.add(sceneBtn(Button.of("Crossfade to this").onClick(() -> sceneFade("crossfade")))
                .tooltip(Tooltips.wrap("Fades this scene in and every other active scene out")));

        Panel membership = row(p);
        membership.add(sceneLightBtn(Button.of("+ Sel. light").onClick(() -> sceneMembership("addlight"))));
        membership.add(sceneLightBtn(Button.of("- Sel. light").onClick(() -> sceneMembership("removelight"))));
        membership.add(sceneBtn(Button.of("Capture").onClick(() -> sceneCmd("capture")))
                .tooltip(Tooltips.wrap("Stores how the scene's lights look now. Activating the scene brings that look back")));

        p.add(Label.of("New scene name").dim(true));
        TextInput newScene = TextInput.of(newSceneField);
        p.add(newScene);
        Panel manage = row(p);
        manage.add(Button.of("Create").onClick(() -> {
            String n = newSceneField.get().trim();
            if (!n.isEmpty()) {
                cmd("luminary scene create " + n);
                awaitScene(n);   // an undo step once the scene shows
                newSceneField.set("");
            }
        }));
        manage.add(sceneBtn(Button.of("Copy").onClick(() -> sceneCmd("copy"))));
        manage.add(sceneBtn(Button.of("Delete").onClick(() -> sceneCmd("delete"))));

        Panel time = row(p);
        time.add(sceneBtn(Button.of("Bind Time").onClick(() ->
                        sceneAnim("settime", String.valueOf(Math.round(timeTrigger.get())))))
                .tooltip(Tooltips.wrap("Auto-activate this scene at a world time (0-23999 ticks)")));
        TextInput timeField = NumberField.of(timeTrigger, 0f, 23999f);
        timeField.style(Style.empty().width(56));
        time.add(timeField);
        time.add(sceneBtn(Button.of("Clear").onClick(() -> sceneCmd("cleartime"))));

        p.add(Label.of("Sequence").dim(true));
        Panel seqEdit = row(p);
        seqEdit.add(sceneBtn(Button.of("+ This scene").onClick(() -> seqCmd("add " + selectedScene.get()))));
        seqEdit.add(sceneBtn(Button.of("- This scene").onClick(() -> seqCmd("remove " + selectedScene.get()))));
        Panel seqRun = row(p);
        seqRun.add(Button.of("Prev").onClick(() -> seqCmd("prev")));
        seqRun.add(Button.of("Next").onClick(() -> seqCmd("next")));
        seqRun.add(Button.of("Clear").onClick(() -> seqCmd("clear")));

        p.add(Label.of("Blend two scenes").dim(true));
        Dropdown blendPickA = Dropdown.of(blendA, sceneOptions);
        blendPickA.style(Style.empty().width(120));
        p.add(labeled("Scene A", blendPickA));
        p.add(sliderRow("Weight A", blendWA, 0f, 1f));
        Dropdown blendPickB = Dropdown.of(blendB, sceneOptions);
        blendPickB.style(Style.empty().width(120));
        p.add(labeled("Scene B", blendPickB));
        p.add(sliderRow("Weight B", blendWB, 0f, 1f));
        Panel blendRow = row(p);
        blendRow.add(Button.of("Apply Blend").onClick(LuminaryPaneEditor::applyBlend));
        blendRow.add(Button.of("Clear Blend").onClick(() -> blendStep("luminary scene blend clear"))
                .tooltip(Tooltips.wrap("Restores normal per-light brightness")));
        updateTabButtons();
        return p;
    }

    private static Component groupsTab() {
        Panel p = bareColumn();
        groupButtons.clear();
        groupList = ListView.of(selectedGroup, List.of());
        ScrollContainer scroll = ScrollContainer.of(80);
        scroll.align(Flex.Align.STRETCH);
        scroll.add(groupList);
        p.add(scroll);
        p.add(Label.of("Assign lights via Core > Group").dim(true));

        Panel act = row(p);
        act.add(groupBtn(Button.of("Toggle On/Off").onClick(() -> {
            String group = selectedGroup.get();
            if (group.isEmpty()) return;
            flushUndo();
            // Switching a group on also switches off the other groups in its exclusive sets, which
            // a second toggle would leave off: then undo switches it off and those back on.
            boolean wasOn = groupOnNow(group);
            List<String> othersOn = wasOn ? List.of() : exclusiveOthersOn(group);
            cmd("luminary group toggle " + group);
            // Undo and redo switch it on or off rather than toggle, so neither turns the other way once
            // the group has changed since; on and off keep the levels the server remembers, as toggle
            // does. A redo is left undone when the group has changed since the undo.
            String back = "luminary group " + (wasOn ? "on " : "off ") + group;
            String again = "luminary group " + (wasOn ? "off " : "on ") + group;
            pushStep(List.of(), false, false, () -> {
                sendCommand(back);
                for (String other : othersOn) {
                    if (!groupOnNow(other)) sendCommand("luminary group on " + other);
                }
            }, () -> sendCommand(again), valueGuard(() -> groupOnNow(group), wasOn));
        })));

        p.add(sliderRow("Group Brightness", groupBrightness, 0f, 5f));
        p.add(labeled("Group Color (destructive)", ColorPicker.of(groupColor)));
        p.add(labeled("Group Tint (non-destructive multiplier)", ColorPicker.of(groupTint)));
        Panel tintRow = row(p);
        tintRow.add(groupBtn(Button.of("Clear Tint").onClick(() -> {
            if (!selectedGroup.get().isEmpty()) {
                SetGroupTintC2SPacket packet = new SetGroupTintC2SPacket(selectedGroup.get(), 1f, 1f, 1f, true);
                groupTintStep(selectedGroup.get(), packet, false);
                net.luminary.network.ClientNet.toServer(packet);
                holdFollow();
                loading = true;
                groupTint.set(0xFFFFFF);
                loading = false;
            }
        })));

        Panel ganim1 = row(p);
        ganim1.add(groupBtn(Button.of("Fade In").onClick(() -> groupAnim("fadein", tickArg()))));
        ganim1.add(groupBtn(Button.of("Fade Out").onClick(() -> groupAnim("fadeout", tickArg()))));
        Panel ganim2 = row(p);
        ganim2.add(groupBtn(Button.of("Flicker").onClick(() -> groupAnim("flicker", fmt(flickerAmt.get()))))
                .tooltip(Tooltips.wrap("Uses the Anim tab's amounts and tick length")));
        ganim2.add(groupBtn(Button.of("Pulse").onClick(() ->
                groupAnim("pulse", fmt(pulseAmp.get()) + " " + Math.round(pulsePeriod.get())))));
        ganim2.add(groupBtn(Button.of("Stop").onClick(() -> groupAnim("animstop", null))));

        TextInput rename = TextInput.of(renameGroup);
        p.add(labeled("Rename to", rename));
        Panel renameRow = row(p);
        renameRow.add(groupBtn(Button.of("Rename").onClick(LuminaryPaneEditor::renameSelectedGroup)));

        p.add(labeled("Parent group", TextInput.of(parentGroup)));
        Panel parentRow = row(p);
        parentRow.add(groupBtn(Button.of("Set Parent").onClick(() -> {
            String par = parentGroup.get().trim();
            String group = selectedGroup.get();
            if (!group.isEmpty() && !par.isEmpty()) {
                String old = LuminaryModClient.getAllGroupParents().get(group);
                flushUndo();
                cmd("luminary group setparent " + group + " " + par);
                commandStep(old == null ? "luminary group unparent " + group : "luminary group setparent " + group + " " + old,
                        "luminary group setparent " + group + " " + par);
            }
        })).tooltip(Tooltips.wrap("Child groups follow their parent's toggles and fades")));
        parentRow.add(groupBtn(Button.of("Unparent").onClick(() -> {
            String group = selectedGroup.get();
            if (group.isEmpty()) return;
            String old = LuminaryModClient.getAllGroupParents().get(group);
            flushUndo();
            cmd("luminary group unparent " + group);
            if (old != null) commandStep("luminary group setparent " + group + " " + old, "luminary group unparent " + group);
        })));

        p.add(Label.of("Exclusive sets (one group on at a time)").dim(true));
        p.add(labeled("Set name", TextInput.of(xsetName)));
        Panel xs = row(p);
        xs.add(Button.of("Create").onClick(() -> {
            String set = xsetName.get().trim();
            if (set.isEmpty()) return;
            boolean existed = LuminaryModClient.getAllGroupXSets().containsKey(set);
            flushUndo();
            cmd("luminary group exclusive create " + set);
            if (!existed) commandStep("luminary group exclusive delete " + set, "luminary group exclusive create " + set);
        }));
        xs.add(Button.of("Delete").onClick(() -> {
            String set = xsetName.get().trim();
            if (set.isEmpty()) return;
            java.util.Set<String> members = LuminaryModClient.getAllGroupXSets().get(set);
            List<String> kept = members == null ? null : List.copyOf(members);
            flushUndo();
            cmd("luminary group exclusive delete " + set);
            // Undo makes the set again with the groups it had.
            if (kept != null) pushStep(List.of(), false, false, () -> {
                sendCommand("luminary group exclusive create " + set);
                for (String g : kept) sendCommand("luminary group exclusive add " + set + " " + g);
            }, () -> sendCommand("luminary group exclusive delete " + set));
        }));
        xs.add(groupBtn(Button.of("+ Sel. group").onClick(() -> {
            String set = xsetName.get().trim();
            String group = selectedGroup.get();
            if (!set.isEmpty() && !group.isEmpty()) {
                java.util.Set<String> members = LuminaryModClient.getAllGroupXSets().get(set);
                boolean was = members != null && members.contains(group);
                flushUndo();
                cmd("luminary group exclusive add " + set + " " + group);
                if (!was) commandStep("luminary group exclusive remove " + set + " " + group,
                        "luminary group exclusive add " + set + " " + group);
            }
        })).tooltip(Tooltips.wrap("Add the selected group to the named set")));
        updateTabButtons();
        return p;
    }

    /** The Scenes tab's buttons that act on the selected scene, greyed while none is selected. */
    private static final List<Button> sceneButtons = new ArrayList<>();
    /** + Sel. light and - Sel. light, which need a light selected as well. */
    private static final List<Button> sceneLightButtons = new ArrayList<>();
    /** The Groups tab's buttons that act on the selected group, greyed while none is selected. */
    private static final List<Button> groupButtons = new ArrayList<>();
    /** The Players tab's Reset, greyed while the picked player has no override. */
    private static Button playerReset;

    private static Button sceneBtn(Button b) {
        sceneButtons.add(b);
        return b;
    }

    private static Button sceneLightBtn(Button b) {
        sceneLightButtons.add(b);
        return b;
    }

    private static Button groupBtn(Button b) {
        groupButtons.add(b);
        return b;
    }

    /** Greys the Scenes, Groups and Players buttons that would act on nothing: no scene or group row
     *  selected (or its row gone), no light for the scene's + and - Sel. light, and no override on
     *  the picked player for Reset. On open, after a selection change and about once a second. */
    private static void updateTabButtons() {
        String scene = selectedScene.get();
        boolean sceneOk = !scene.isEmpty() && lastScenes != null && lastScenes.contains(scene);
        for (Button b : sceneButtons) b.enabled(sceneOk);
        boolean lightOk = sceneOk && selected() != null;
        for (Button b : sceneLightButtons) b.enabled(lightOk);
        boolean groupOk = groupRowSelected();
        for (Button b : groupButtons) b.enabled(groupOk);
        if (playerReset != null) {
            UUID id = selectedPlayerUuid();
            playerReset.enabled(id != null && LuminaryModClient.getPlayerPpTable().containsKey(id));
        }
    }

    /** True when the selected group has a row in the Groups list, so its controls have a group to
     *  act on. A name with no row (gone, or never there) sends nothing. */
    private static boolean groupRowSelected() {
        String group = selectedGroup.get();
        return !group.isEmpty() && lastGroups != null && lastGroups.contains(group);
    }

    private static void groupAnim(String action, String args) {
        String group = selectedGroup.get();
        if (group.isEmpty()) return;
        String tail = args == null ? "" : " " + args;
        // Fades, flicker, pulse and stop over the group's lights: undo puts each light's level and
        // animation back, skipping locked ones.
        java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(groupMembers(group), PROPS_ANIM);
        cmd("luminary group " + action + " " + group + tail);
        pushLightStep(before, PROPS_ANIM, true, false, true,
                () -> sendCommand("luminary group " + action + " " + group + tail));
    }

    /** Group Brightness and Group Colour: a drag is one undo step, which puts each member's own
     *  brightness or colour back (locked ones skipped); redo sends the value let go at. */
    private static void groupValueBurst(String group, boolean brightnessEdited, String command) {
        List<UUID> ids = groupMembers(group);
        java.util.Set<UndoSteps.Facet> f = java.util.EnumSet.of(UndoSteps.Facet.PROPS);
        openLightBurst((brightnessEdited ? "group-brightness:" : "group-colour:") + group, ids, true,
                f, brightnessEdited, !brightnessEdited, false, NO_RIG_PARTS, () -> sendCommand(command));
        holdFollow();
    }

    /** Group Tint and Clear Tint: undo puts back the tint the group had, or none. A drag of the tint
     *  is one step. */
    private static void groupTintStep(String group, SetGroupTintC2SPacket packet, boolean burst) {
        float[] tint = LuminaryModClient.getGroupTint(group);
        SetGroupTintC2SPacket old = tint == null ? new SetGroupTintC2SPacket(group, 1f, 1f, 1f, true)
                : new SetGroupTintC2SPacket(group, tint[0], tint[1], tint[2], false);
        Runnable undo = () -> net.luminary.network.ClientNet.toServer(old);
        Runnable redo = () -> net.luminary.network.ClientNet.toServer(packet);
        float[] was = tint == null ? null : tint.clone();
        if (burst) {
            openBurst("group-tint:" + group, List.of(), false, false, () -> undo, redo,
                    () -> valueGuard(() -> groupTintNow(group), was));
        } else if (tint != null || !packet.clear()) {
            // Clear Tint on a group with no tint changes nothing: no step, so the redo stays.
            flushUndo();
            pushStep(List.of(), false, false, undo, redo, valueGuard(() -> groupTintNow(group), was));
        }
    }

    /** A copy of the group's tint as this client has it; null for none. */
    private static float[] groupTintNow(String group) {
        float[] t = LuminaryModClient.getGroupTint(group);
        return t == null ? null : t.clone();
    }

    /** A group renamed from here, until its new name shows in the list (refreshLists picks its row
     *  then); null for none. */
    private static String renamedGroupFrom, renamedGroupTo;
    private static long renamedGroupUntil;

    private static void renameSelectedGroup() {
        String from = selectedGroup.get();
        String to = renameGroup.get().trim();
        if (from.isEmpty() || to.isEmpty()) return;
        // The server refuses a rename that only changes the letter case, so nothing is sent: the
        // row stays picked, and no step that does nothing goes on the history.
        if (to.equalsIgnoreCase(from)) {
            refuse("'" + to + "' is the same group name as '" + from + "'");
            return;
        }
        flushUndo();
        // Onto a name that is already a group, the rename merges the two, and renaming back would
        // take that group's own lights too.
        Runnable undo = groupKnown(to) ? mergeUndo(from, to)
                : () -> sendCommand("luminary group rename " + to + " " + from);
        cmd("luminary group rename " + from + " " + to);
        renameGroup.set("");
        // The server refuses a name a group can't have; the row then stays under its old name.
        if (net.luminary.light.LightNames.groupProblem(to) != null) return;
        pushStep(List.of(), false, false, undo, () -> sendCommand("luminary group rename " + from + " " + to));
        // The row stays picked under its new name once the server's change shows here.
        renamedGroupFrom = from;
        renamedGroupTo = to;
        renamedGroupUntil = System.currentTimeMillis() + 5000;
    }

    /** True when the name is a group already, ignoring case as the server matches it: a light
     *  carries it, a parent link or an exclusive set names it, or it has a tint. */
    private static boolean groupKnown(String name) {
        for (LuminaryLight l : LuminaryModClient.getLights()) {
            if (name.equalsIgnoreCase(l.getGroup())) return true;
        }
        for (java.util.Map.Entry<String, String> e : LuminaryModClient.getAllGroupParents().entrySet()) {
            if (e.getKey().equalsIgnoreCase(name) || e.getValue().equalsIgnoreCase(name)) return true;
        }
        for (java.util.Set<String> set : LuminaryModClient.getAllGroupXSets().values()) {
            for (String g : set) if (g.equalsIgnoreCase(name)) return true;
        }
        return LuminaryModClient.getGroupTint(name) != null;
    }

    /** The undo of a rename that merges {@code from} into the group {@code to}: the lights that
     *  were in {@code from} get it back, and the tint, parent links and exclusive sets the rename
     *  moved onto {@code to} are put back as they were. A locked light stays in {@code to}, as its
     *  properties can't be sent back, and the undo says so. Taken before the rename goes out. */
    private static Runnable mergeUndo(String from, String to) {
        List<UUID> ids = new ArrayList<>();
        for (LuminaryLight l : LuminaryModClient.getLights()) {
            if (from.equalsIgnoreCase(l.getGroup())) ids.add(l.getId());
        }
        java.util.Set<UndoSteps.Facet> props = java.util.EnumSet.of(UndoSteps.Facet.PROPS);
        Runnable lights = restoreOf(UndoSteps.capture(ids, props), props, false, false);
        float[] fromTint = LuminaryModClient.getGroupTint(from), toTint = LuminaryModClient.getGroupTint(to);
        float[] fromTintWas = fromTint == null ? null : fromTint.clone();
        float[] toTintWas = toTint == null ? null : toTint.clone();
        String fromParent = null, toParent = null;
        List<String> children = new ArrayList<>();
        for (java.util.Map.Entry<String, String> e : LuminaryModClient.getAllGroupParents().entrySet()) {
            if (e.getKey().equalsIgnoreCase(from)) fromParent = e.getValue();
            else if (e.getKey().equalsIgnoreCase(to)) toParent = e.getValue();
            if (e.getValue().equalsIgnoreCase(from) && !e.getKey().equalsIgnoreCase(to)) children.add(e.getKey());
        }
        List<String> setsBack = new ArrayList<>(), setsOut = new ArrayList<>();
        for (java.util.Map.Entry<String, java.util.Set<String>> e : LuminaryModClient.getAllGroupXSets().entrySet()) {
            boolean hadFrom = false, hadTo = false;
            for (String g : e.getValue()) {
                hadFrom |= g.equalsIgnoreCase(from);
                hadTo |= g.equalsIgnoreCase(to);
            }
            if (!hadFrom) continue;
            setsBack.add(e.getKey());
            if (!hadTo) setsOut.add(e.getKey());
        }
        String fromParentWas = fromParent, toParentWas = toParent;
        // The rename moves from's parent link onto to, and points a link from to at to itself.
        boolean toParentMoved = fromParent != null || (toParent != null && toParent.equalsIgnoreCase(from));
        return () -> {
            lights.run();
            if (fromTintWas != null) {   // the rename moved it onto to, over to's own
                net.luminary.network.ClientNet.toServer(new SetGroupTintC2SPacket(from,
                        fromTintWas[0], fromTintWas[1], fromTintWas[2], false));
                net.luminary.network.ClientNet.toServer(toTintWas == null
                        ? new SetGroupTintC2SPacket(to, 1f, 1f, 1f, true)
                        : new SetGroupTintC2SPacket(to, toTintWas[0], toTintWas[1], toTintWas[2], false));
            }
            if (toParentMoved) {
                sendCommand(toParentWas == null ? "luminary group unparent " + to
                        : "luminary group setparent " + to + " " + toParentWas);
            }
            if (fromParentWas != null) sendCommand("luminary group setparent " + from + " " + fromParentWas);
            for (String child : children) sendCommand("luminary group setparent " + child + " " + from);
            for (String set : setsBack) sendCommand("luminary group exclusive add " + set + " " + from);
            for (String set : setsOut) sendCommand("luminary group exclusive remove " + set + " " + to);
            int stayed = 0;
            for (UUID id : ids) {
                LuminaryLight l = LuminaryModClient.getLight(id);
                if (l != null && l.isLocked()) stayed++;
            }
            if (stayed > 0) Toasts.show(Plural.of(stayed, "locked light") + " stayed in " + to);
        };
    }

    /** True when a toggle would switch the group off, as the server judges it: an unlocked light
     *  in the group or in a group under it is lit. Names match ignoring case. */
    private static boolean groupOnNow(String group) {
        java.util.Set<String> tree = new java.util.HashSet<>();
        java.util.ArrayDeque<String> todo = new java.util.ArrayDeque<>();
        todo.add(group.toLowerCase(Locale.ROOT));
        while (!todo.isEmpty()) {
            String g = todo.poll();
            if (!tree.add(g)) continue;   // a parent loop ends here
            for (java.util.Map.Entry<String, String> e : LuminaryModClient.getAllGroupParents().entrySet()) {
                if (e.getValue().equalsIgnoreCase(g)) todo.add(e.getKey().toLowerCase(Locale.ROOT));
            }
        }
        for (LuminaryLight l : LuminaryModClient.getLights()) {
            String g = l.getGroup();
            if (g != null && tree.contains(g.toLowerCase(Locale.ROOT)) && !l.isLocked() && l.isLit()) return true;
        }
        return false;
    }

    /** The other groups in this group's exclusive sets that are on now, each once: switching the
     *  group on switches them off. */
    private static List<String> exclusiveOthersOn(String group) {
        List<String> out = new ArrayList<>();
        for (java.util.Set<String> set : LuminaryModClient.getAllGroupXSets().values()) {
            boolean holds = false;
            for (String g : set) holds |= g.equalsIgnoreCase(group);
            if (!holds) continue;
            for (String g : set) {
                if (g.equalsIgnoreCase(group) || out.stream().anyMatch(g::equalsIgnoreCase)) continue;
                if (groupOnNow(g)) out.add(g);
            }
        }
        return out;
    }


    private static Component globalTab() {
        Panel p = bareColumn();
        // At the top: at the foot of the Lights tab it would fall in the band the screen cuts off.
        p.add(Checkbox.of("Horizontal layout", layoutWide)
                .tooltip(Tooltips.wrap("Side-by-side: light list on the left, properties on the right")));
        p.add(labeled("Shadow Quality (this client)", Dropdown.of(qualityName, QUALITIES), ShadowManager.qualityTooltip()));
        // These change the whole world's look, so a wheel passing over them must not step them.
        // Ambient starts at 0, which adds nothing. It can only add light, so the world keeps nothing
        // below that (LightManager.clampAmbient).
        p.add(sliderRow("Ambient Override", ambient, 0f, 4f, false));
        p.add(sliderRow("Global Glass Tint", globalGlassTint, 0f, 3f));
        visualiserBox = Checkbox.of("Visualiser (wireframes, gizmo)", visualiser);
        visualiserKeyShown = null;   // a rebuilt tab starts without a tooltip
        refreshKeyNames();
        p.add(visualiserBox);
        p.add(Label.of(freeMouseHint).dim(true));
        p.add(Label.of("Post-Processing").dim(true));
        p.add(sliderRow("Exposure Bias (EV)", ppExposure, -3f, 3f, false));
        p.add(sliderRow("Saturation", ppSaturation, 0f, 2f, false));
        p.add(sliderRow("Contrast", ppContrast, 0f, 2f, false));
        p.add(sliderRow("Bloom", ppBloom, 0f, 4f, false));
        Panel ppRow = row(p);
        ppRow.add(Button.of("Reset All").onClick(() -> {
            loading = true;
            ppExposure.set(0f);
            ppSaturation.set(1f);
            ppContrast.set(1f);
            ppBloom.set(1f);
            loading = false;
            pushPostProcess();
        }));
        p.add(Label.of("Shaderpack").dim(true));
        Panel patchRow = row(p);
        patchRow.add(Button.of("Patch Shader Pack...").onClick(LuminaryPanePatcher::show)
                .tooltip(Tooltips.wrap("Install Luminary's integration into a clean shader pack, or request one it can't patch yet. No manual file copying.")));
        p.add(labeled("Import/Export file", TextInput.of(fileField)));
        Panel io = row(p);
        io.add(Button.of("Export").onClick(() -> ioCmd("export"))
                .tooltip(Tooltips.wrap("Writes lights and scenes to world/luminary/exports")));
        io.add(Button.of("Import").onClick(() -> ioCmd("import")));
        return p;
    }

    /** Export and Import with the file field. The field goes into the command as it is, so it must be
     *  one word a command takes as a file name: "delete show" would run export delete and remove
     *  show.json, and "list" would list the exports and write nothing. Anything else is refused. */
    private static void ioCmd(String action) {
        String file = fileField.get().trim();
        if (file.isEmpty()) return;
        if (!file.matches("[A-Za-z0-9_.+\\-]+")) {
            refuse("A file name can only use letters, digits and _ - . +, with no spaces.");
            return;
        }
        if ((action.equals("export") ? EXPORT_WORDS : IMPORT_WORDS).contains(file)) {
            refuse("'" + file + "' can't be a file name: " + action + " " + file + " is a command of its own.");
            return;
        }
        cmd("luminary " + action + " " + file);
        if (action.equals("import")) clearHistory();
    }

    /** An import replaces the world's lights and scenes, so no earlier step fits them any more: the
     *  history starts again. */
    private static void clearHistory() {
        pendingBefore = null;
        pendingPos = null;
        pendingStep = null;
        gizmoEditOpen = false;
        structureWaits.clear();
        sceneWaits.clear();
        replayWaits.clear();
        queuedHistorySteps.clear();
        undoStack = new UndoStack(64);
    }

    /** The words after export, and after import, that are commands rather than file names. */
    private static final List<String> EXPORT_WORDS = List.of("list", "delete", "clipboard");
    private static final List<String> IMPORT_WORDS = List.of("clipboard");

    // ---- layout helpers ----

    private static Panel bareColumn() {
        Panel p = Panel.column();
        p.style(Style.empty().padding(0));
        p.align(Flex.Align.STRETCH);
        return p;
    }

    /** New padding-free row already added to the given column. */
    private static Panel row(Panel parent) {
        Panel r = Panel.row();
        r.style(Style.empty().padding(0).gap(4));
        r.align(Flex.Align.CENTER);
        parent.add(r);
        return r;
    }

    private static Component labeled(String text, Component control) {
        return labeled(text, control, null);
    }

    /** The same with hover text on both the label and the control, or none when {@code tooltip} is null. */
    private static Component labeled(String text, Component control, String tooltip) {
        Panel p = Panel.column();
        p.style(Style.empty().padding(0).gap(1));
        p.align(Flex.Align.STRETCH);
        // The label opens a dropdown or focuses a text field, as the control itself does.
        Label label = Label.of(text).dim(true).target(control);
        if (tooltip != null) {
            label.tooltip(Tooltips.wrap(tooltip));
            control.tooltip(Tooltips.wrap(tooltip));
        }
        p.add(label);
        p.add(control);
        return p;
    }

    /** Label over [slider that grows | typed number field]. The field is unbounded:
     *  type past the slider's range (negative light, huge radii) and it applies. */
    private static Component sliderRow(String text, State<Float> state, float min, float max) {
        return sliderRow(text, state, min, max, true);
    }

    /** {@code wheel} false: the number field leaves the mouse wheel to the window (Pane does that
     *  for a scroll step of 0), so scrolling the editor carries on over it and never nudges the
     *  value. */
    private static Component sliderRow(String text, State<Float> state, float min, float max, boolean wheel) {
        Panel row = Panel.row();
        row.style(Style.empty().padding(0).gap(4));
        row.align(Flex.Align.CENTER);
        row.add(Slider.of(state, min, max).grow(1));
        NumberField field = NumberField.unbounded(state);
        if (!wheel) field.scrollStep(0f);
        field.style(Style.empty().width(46));
        row.add(field);
        fieldsOf.computeIfAbsent(state, s -> new ArrayList<>()).add(field);
        return labeled(text, row);
    }

    /** A sliderRow for a count: the field shows and takes whole numbers, and one wheel notch is one more or one fewer.
     *  The slider covers min to max; the field takes anything up to {@code cap}, and the slider sits at full past max.
     *  Scrubbing the field moves it (max - min) / 150 a pixel, so its speed follows the slider's
     *  range, not {@code cap}. */
    private static Component wholeNumberRow(String text, State<Float> state, State<Integer> whole, int min, int max, int cap) {
        Panel row = Panel.row();
        row.style(Style.empty().padding(0).gap(4));
        row.align(Flex.Align.CENTER);
        row.add(Slider.of(state, min, max).grow(1));
        NumberField field = NumberField.integer(whole, min, cap).dragStep((max - min) / 150f).allowBlank(false).scrollStep(1f);
        field.style(Style.empty().width(46));
        row.add(field);
        return labeled(text, row);
    }

    // ---- scene/group actions ----

    private static void cmd(String command) {
        sendThrottled();   // a drag's last value goes first, so the commands keep their order
        sendCommand(command);
    }

    private static void sendCommand(String command) {
        if (refuseWithoutPermission()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null) mc.getConnection().sendCommand(command);
    }

    /** Drag-driven commands not sent yet, by what they set (the command up to its values): only the
     *  latest value of each is kept. */
    private static final java.util.LinkedHashMap<String, String> throttled = new java.util.LinkedHashMap<>();
    /** Ticks since one of those last changed. */
    private static int throttledQuietTicks;
    /** How long those values must stay still, with no button held in a Pane window, before they go out. */
    private static final int THROTTLE_QUIET_TICKS = 5;

    /** For controls that change on every frame of a drag. Each run of the command is a chat line for
     *  every operator, so only the value let go at is sent: once the gesture is over (see tick), or
     *  sooner when the editor hides or another command goes out. The world shows the change when
     *  it is sent, not during the drag. */
    private static void throttledCmd(String target, String command) {
        throttled.put(target, command);
        throttledQuietTicks = 0;
        holdFollow();
    }

    /** Sends every waiting command, in the order their controls were first moved. */
    private static void sendThrottled() {
        if (throttled.isEmpty()) return;
        List<String> due = new ArrayList<>(throttled.values());
        throttled.clear();
        for (String command : due) sendCommand(command);
        holdFollow();   // the group rows follow the members once the command has had time to land
    }

    /** Fire the existing server command so tracking uses the tested, sticky, aim-at-target logic.
     *  The one field accepts both a username and a @selector (EntityArgumentType handles either). */
    private static void trackSelected() {
        LuminaryLight light = selected();
        String target = trackTarget.get().trim();
        if (light != null && !target.isEmpty() && !refuseIfLocked(light)) {
            rigCommandStep(light, "trackentity", " " + target);
        }
    }

    private static void trackStopSelected() {
        LuminaryLight light = selected();
        if (light != null && !refuseIfLocked(light)) rigCommandStep(light, "trackstop", "");
    }

    /** Attach rides the server command (same as Track) so the rig logic lives in one place. */
    private static void attachSelected() {
        LuminaryLight light = selected();
        String target = attachTarget.get().trim();
        if (light != null && !target.isEmpty() && !refuseIfLocked(light)) {
            rigCommandStep(light, "attach", " " + target);
        }
    }

    private static void detachSelected() {
        LuminaryLight light = selected();
        if (light != null && !refuseIfLocked(light)) rigCommandStep(light, "detach", "");
    }

    /** The offset and aim boxes scrub on every frame, so their commands are throttled like the group
     *  controls'. A NaN or infinity typed in one is refused and the box goes back on the next tick. */
    private static void pushAttachOffset() {
        if (loading) return;
        LuminaryLight light = selected();
        if (light == null || light.getAttachedEntityId() == null || refuseIfLocked(light)) return;
        if (light.getId().equals(offsetWait)) return;   // the boxes still show the offset from before
        if (!allFinite(attachOffX.get(), attachOffY.get(), attachOffZ.get())) {
            resyncNextTick = true;
            return;
        }
        String target = "luminary light attachoffset " + light.getName();
        String values = fmt(attachOffX.get()) + " " + fmt(attachOffY.get()) + " " + fmt(attachOffZ.get())
                + (attachLocal.get() ? " local" : " world");
        rigBurst(light, "attachoffset", values);
        throttledCmd(target, target + " " + values);
    }

    /** A run of attach offset or aim offset changes is one undo step, which puts the rig back. */
    private static void rigBurst(LuminaryLight light, String action, String values) {
        UUID id = light.getId();
        java.util.Set<UndoSteps.Facet> rig = java.util.EnumSet.of(UndoSteps.Facet.RIG);
        // The drag's command waits for the drag to settle, so this client's copy still shows the old
        // offset or angles when the undo is made: they are sent whatever it shows.
        UndoSteps.RigPart part = action.equals("attachangles") ? UndoSteps.RigPart.ANGLES : UndoSteps.RigPart.OFFSET;
        openLightBurst("rig-" + action + ":" + id, List.of(id), false, rig, false, false, false,
                java.util.EnumSet.of(part),
                () -> withName(id, n -> {
                    sendCommand("luminary light " + action + " " + n + " " + values);
                    if (part == UndoSteps.RigPart.OFFSET) awaitOffset(id, values.endsWith(" local"));
                }));
    }

    private static void pushAttachAngles() {
        if (loading) return;
        LuminaryLight light = selected();
        if (light == null || light.getAttachedEntityId() == null || refuseIfLocked(light)) return;
        if (!allFinite(attachYawOff.get(), attachPitchOff.get())) {
            resyncNextTick = true;
            return;
        }
        float yawOff = Math.max(-180f, Math.min(180f, attachYawOff.get()));
        float pitchOff = Math.max(-90f, Math.min(90f, attachPitchOff.get()));
        String target = "luminary light attachangles " + light.getName();
        rigBurst(light, "attachangles", fmt(yawOff) + " " + fmt(pitchOff));
        throttledCmd(target, target + " " + fmt(yawOff) + " " + fmt(pitchOff));
    }

    /** Camera-relative lights store their position as an OFFSET from the camera and follow it.
     *  Toggling would otherwise teleport the light (world pos suddenly read as an offset, or vice
     *  versa), which reads as "the light turned off". Rebase the stored position across the toggle
     *  so the light stays exactly where it is and simply starts/stops following the camera. */
    private static void toggleCameraRelative(boolean on) {
        if (loading) return;
        LuminaryLight light = selected();
        if (light == null || refuseIfLocked(light) || light.isCameraRelative() == on) return;
        // An edit burst still open holds the old setting: close it first, so no undo step reaches
        // across the toggle.
        flushUndo();
        setCameraRelative(light, on);
        Vec3 rebased = light.getPosition();
        loading = true;
        posXF.set((float) rebased.x);
        posYF.set((float) rebased.y);
        posZF.set((float) rebased.z);
        loading = false;
        // Its own undo step, which unticks or ticks the box again, rebasing the same way.
        UUID id = light.getId();
        pushUndo(id, new UndoStack.Action() {
            /** Sets the box back as it was before this change. */
            public void undo() { setCameraRelative(id, !on); }

            /** Sets the box as this change left it. */
            public void redo() { setCameraRelative(id, on); }
        }, false);
    }

    private static void setCameraRelative(UUID id, boolean on) {
        LuminaryLight light = LuminaryModClient.getLight(id);
        if (light != null) setCameraRelative(light, on);
    }

    /** Sets Camera Relative with the stored position rebased against the camera, and sends both. */
    private static void setCameraRelative(LuminaryLight light, boolean on) {
        if (light.isCameraRelative() == on) return;
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        Vec3 rebased = on ? light.getPosition().subtract(cam) : light.getPosition().add(cam);
        light.setPosition(rebased);
        light.setCameraRelative(on);
        net.luminary.network.ClientNet.toServer(new UpdateLightPositionC2SPacket(light.getId(), rebased.x, rebased.y, rebased.z));
        net.luminary.network.ClientNet.toServer(UndoStack.propsPacket(light));
    }

    /** Yaw/pitch (degrees) to unit direction vector, matching Minecraft's own convention:
     *  yaw 0 faces +Z (south), +90 faces west; pitch -90 is straight up, +90 straight down. */
    private static void pushDirection() {
        if (!loading && !allFinite(yaw.get(), pitch.get())) {   // NaN or infinity typed in a box
            resyncNextTick = true;
            return;
        }
        push(l -> {
            double yr = Math.toRadians(yaw.get()), pr = Math.toRadians(pitch.get());
            double cp = Math.cos(pr);
            l.setDirection(new Vec3(-Math.sin(yr) * cp, -Math.sin(pr), Math.cos(yr) * cp));
        });
    }

    /** Inverse of pushDirection: a unit direction vector back to yaw/pitch degrees. */
    private static void syncAimFrom(Vec3 dir) {
        double len = dir.length();
        if (len < 1e-6) return;
        double nx = dir.x / len, ny = dir.y / len, nz = dir.z / len;
        pitch.set((float) Math.toDegrees(Math.asin(-Math.max(-1, Math.min(1, ny)))));
        yaw.set((float) Math.toDegrees(Math.atan2(-nx, nz)));
    }

    /** Applies an edit to every multi-selected light (locked ones skipped) and
     *  pushes each through the full snapshot packet, which says whether the edit sets the brightness
     *  or the colour. Live path for sliders/pickers: no undo bookkeeping or panel resync, so it's
     *  cheap to run every drag frame. */
    private static void bulkApplyLive(Consumer<LuminaryLight> mutation, boolean brightnessEdited, boolean colorEdited) {
        java.util.Set<String> names = multiSel.get();
        if (names.isEmpty()) return;
        List<LuminaryLight> targets = new ArrayList<>();
        for (LuminaryLight l : new ArrayList<>(LuminaryModClient.getLights())) {
            if (names.contains(l.getName()) && !l.isLocked()) targets.add(l);
        }
        if (targets.isEmpty()) return;
        // A drag over the same lights is one undo step over all of them.
        List<UUID> ids = new ArrayList<>();
        for (LuminaryLight l : targets) ids.add(l.getId());
        java.util.Set<UndoSteps.Facet> f = java.util.EnumSet.of(UndoSteps.Facet.PROPS);
        // Each light's properties go out whole, and the server passes them on to a linked partner,
        // so the undo puts them back the same way.
        openLightBurst("bulk:" + brightnessEdited + colorEdited + ids, ids, true,
                f, brightnessEdited, colorEdited, true, NO_RIG_PARTS, () -> { });
        List<UndoStack.PropsSnapshot> after = new ArrayList<>();
        for (LuminaryLight l : targets) {
            mutation.accept(l);
            UndoStack.PropsSnapshot snap = UndoStack.PropsSnapshot.of(l);
            after.add(snap);
            net.luminary.network.ClientNet.toServer(snap.toPacket(brightnessEdited, colorEdited));
        }
        if (pendingStep != null && pendingStep.key.equals("bulk:" + brightnessEdited + colorEdited + ids)) {
            pendingStep.redo = () -> {
                for (UndoStack.PropsSnapshot snap : after) {
                    LuminaryLight l = LuminaryModClient.getLight(snap.id());
                    if (l != null && !l.isLocked()) UndoStack.applyProps(null, snap, brightnessEdited, colorEdited);
                }
                resyncSelection();
            };
        }
    }

    /** The server's trash keeps only the last {@link net.luminary.light.LightManager#TRASH_SIZE}
     *  deleted lights, so a delete of more than that can't be undone in full: it says so and makes
     *  no undo step, rather than one that would lose the lights deleted first. */
    private static void bulkDelete() {
        java.util.Set<String> names = new java.util.LinkedHashSet<>(multiSel.get());
        if (names.isEmpty()) return;
        int count = 0;
        for (LuminaryLight l : LuminaryModClient.getLights()) if (names.contains(l.getName())) count++;
        boolean undoable = count <= net.luminary.light.LightManager.TRASH_SIZE;
        Runnable delete = () -> {
            deleteLights(names, undoable);
            multiSel.set(java.util.Set.of());
            clearSelection();
        };
        String title = "Delete " + Plural.of(names.size(), "light") + "?";
        editorDialog = undoable ? Dialog.confirm(title, "Ctrl+Z brings them back.", delete)
                : Dialog.of(title).body("This can't be undone with Ctrl+Z:")
                        .body("the server keeps only the last " + net.luminary.light.LightManager.TRASH_SIZE
                                + " deleted lights.")
                        .button("Confirm", delete).button("Cancel", null).open();
    }

    /** Newest first, without repeats, capped. */
    private static void pushColorHistory(int rgb) {
        colorHistory.remove((Integer) rgb);
        colorHistory.add(0, rgb);
        while (colorHistory.size() > 8) colorHistory.remove(colorHistory.size() - 1);
        rebuildHistoryRow();
    }

    private static void rebuildHistoryRow() {
        for (Panel historyRow : historyRows) {
            historyRow.clearChildren();
            for (int rgb : colorHistory) {
                historyRow.add(Swatch.of(rgb).onClick(() -> color.set(rgb))
                        .tooltip(Tooltips.wrap(String.format("#%06X", rgb))));
            }
            historyRow.invalidate();
        }
    }

    private static void lightAnim(String action, String args) {
        LuminaryLight light = selected();
        if (light == null || refuseIfLocked(light)) return;
        animCommandStep(light, action, args == null ? "" : " " + args);
    }

    private static String tickArg() {
        return String.valueOf(Math.max(1, Math.round(animTicks.get())));
    }

    private static String fmt(float v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }

    private static void sceneCmd(String action) {
        String scene = selectedScene.get();
        if (scene.isEmpty()) return;
        LuminaryScene s = sceneByName(scene);
        if (s == null) {
            cmd("luminary scene " + action + " " + scene);
            return;
        }
        UUID id = s.getId();
        if (action.equals("activate") == s.isActive() && (action.equals("activate") || action.equals("deactivate"))) {
            // Activate on a scene already on, or Deactivate on one already off, only sets its lights
            // again: undo puts each light's level and animation back instead, skipping locked ones.
            java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(sceneMembers(id), PROPS_ANIM);
            cmd("luminary scene " + action + " " + scene);
            pushLightStep(before, PROPS_ANIM, true, false, true,
                    () -> withScene(id, n -> sendCommand("luminary scene " + action + " " + n)));
            return;
        }
        flushUndo();
        cmd("luminary scene " + action + " " + scene);
        // Each goes on the history as its opposite: a show control is put back at once, with no fade.
        switch (action) {
            case "activate" -> pushStep(List.of(), false, false,
                    () -> withScene(id, n -> sendCommand("luminary scene deactivate " + n + " 0")),
                    () -> withScene(id, n -> sendCommand("luminary scene activate " + n)),
                    valueGuard(() -> sceneActiveNow(id), false));
            case "deactivate" -> pushStep(List.of(), false, false,
                    () -> withScene(id, n -> sendCommand("luminary scene activate " + n + " 0")),
                    () -> withScene(id, n -> sendCommand("luminary scene deactivate " + n)),
                    valueGuard(() -> sceneActiveNow(id), true));
            case "delete" -> {
                // An undo or redo waits until the scene is gone here, or it would find it still there.
                awaitReplay(() -> sceneById(id) == null);
                pushStep(List.of(), false, false, () -> restoreSceneStep(id), () -> deleteSceneStep(id));
                // Grey at once, so a second press before the server's list arrives sends nothing.
                selectedScene.set("");
            }
            case "capture" -> {
                // With no member light the server keeps no copy to go back to, so there is no step.
                boolean any = false;
                for (UUID lightId : s.getLightIds()) any |= LuminaryModClient.getLight(lightId) != null;
                if (any) pushStep(List.of(), false, false,
                        () -> sendCommand("luminary scene restore " + id),
                        () -> withScene(id, n -> sendCommand("luminary scene capture " + n)));
            }
            case "copy" -> awaitScene(null);
            case "cleartime" -> {
                int old = s.getTimeTriggerTick();
                if (old >= 0) pushStep(List.of(), false, false,
                        () -> withScene(id, n -> sendCommand("luminary scene settime " + n + " " + old)),
                        () -> withScene(id, n -> sendCommand("luminary scene cleartime " + n)));
            }
            default -> { }
        }
    }

    private static void seqCmd(String args) {
        if (args.endsWith(" ")) return;
        String action = args.split(" ", 2)[0];
        boolean stepping = action.equals("next") || action.equals("prev");
        java.util.Set<UUID> before = new java.util.HashSet<>();
        for (LuminaryScene s : LuminaryModClient.getScenes()) if (s.isActive()) before.add(s.getId());
        flushUndo();
        cmd("luminary scene sequence " + args);
        // The sequence and where it stands aren't sent to this client, so Add, Remove and Clear
        // can't be put back and go on no history: their opposite would often be wrong, as the
        // sequence wraps and Add or Remove may change nothing. Next and Prev go on it as the scenes
        // they turned on and off: undo turns each back at once, as Crossfade's undo does, and redo
        // turns those the undo turned. Where the sequence stands is not put back.
        if (!stepping) return;
        java.util.concurrent.atomic.AtomicReference<java.util.Map<UUID, Boolean>> undone =
                new java.util.concurrent.atomic.AtomicReference<>();
        pushStep(List.of(), false, false, () -> {
            java.util.Map<UUID, Boolean> turned = new java.util.LinkedHashMap<>();   // each scene as the undo found it
            for (LuminaryScene s : new ArrayList<>(LuminaryModClient.getScenes())) {
                boolean was = before.contains(s.getId());
                if (was == s.isActive()) continue;
                turned.put(s.getId(), s.isActive());
                sendCommand("luminary scene " + (was ? "activate " : "deactivate ") + s.getName() + " 0");
            }
            undone.set(turned);
        }, () -> {
            java.util.Map<UUID, Boolean> turned = undone.get();
            if (turned == null) {
                sendCommand("luminary scene sequence " + args);
                return;
            }
            for (java.util.Map.Entry<UUID, Boolean> e : turned.entrySet()) {
                boolean on = e.getValue();
                withScene(e.getKey(), n -> sendCommand("luminary scene " + (on ? "activate " : "deactivate ") + n + " 0"));
            }
        });
    }

    private static void applyBlend() {
        String a = blendA.get(), b = blendB.get();
        if (a.isEmpty() || b.isEmpty() || a.equals(b)) return;
        // A pick whose scene went since the list last refreshed: the server would refuse the blend.
        if (sceneByName(a) == null || sceneByName(b) == null) return;
        blendStep(String.format(Locale.ROOT, "luminary scene blend %s %.4f %s %.4f",
                a, blendWA.get(), b, blendWB.get()));
    }

    /** The last blend this editor applied, which an undo can put back; null for none or after Clear. */
    private static String lastBlend;

    /** Apply Blend and Clear Blend: undo puts back the blend there was, which this client knows only
     *  when this editor applied it. One set elsewhere is cleared instead, and the step says so. */
    private static void blendStep(String command) {
        boolean blended = anyBlend();
        String before = blended ? lastBlend : null;
        flushUndo();
        cmd(command);
        lastBlend = command.endsWith(" clear") ? null : command;
        pushStep(List.of(), false, false, () -> {
            if (before != null) {
                sendCommand(before);
            } else {
                sendCommand("luminary scene blend clear");
                if (blended) Toasts.show("The earlier blend was set elsewhere, so it was cleared");
            }
            lastBlend = before;
        }, () -> {
            sendCommand(command);
            lastBlend = command.endsWith(" clear") ? null : command;
        });
    }

    private static boolean anyBlend() {
        for (LuminaryLight l : LuminaryModClient.getLights()) {
            if (LuminaryModClient.getBlendWeight(l.getId()) != null) return true;
        }
        return false;
    }

    /** Slim base width so three of them never inflate the tab's natural width;
     *  grow(1) shares whatever space the row actually has. */
    private static Component positionField(State<Float> axis) {
        NumberField f = NumberField.unbounded(axis).dragStep(0.25f);
        f.style(Style.empty().width(50));
        return f.grow(1);
    }

    private static void pushPosition() {
        if (loading) return;
        LuminaryLight light = selected();
        if (light == null || refuseIfLocked(light)) return;
        if (!allFinite(posXF.get(), posYF.get(), posZF.get())) {   // NaN or infinity typed in a box
            resyncNextTick = true;
            return;
        }
        // A drag is one undo entry, closed after the same quiet spell as property edits.
        if (pendingPos == null || !pendingPos.id().equals(light.getId())) {
            flushUndo();
            pendingPos = UndoStack.PosSnapshot.of(light);
        }
        quietTicks = 0;
        Vec3 pos = new Vec3(posXF.get(), posYF.get(), posZF.get());
        light.setPosition(pos);
        net.luminary.network.ClientNet.toServer(new UpdateLightPositionC2SPacket(light.getId(), pos.x, pos.y, pos.z));
    }

    /** Waveform/phase/ease changes ride the light's animation packet. */
    private static void sendAnimTuning() {
        if (loading) return;
        LuminaryLight light = selected();
        if (light == null || refuseIfLocked(light)) return;
        if (!Float.isFinite(phaseOffset.get())) {   // NaN or infinity typed in the box
            resyncNextTick = true;
            return;
        }
        // A run of waveform, phase and ease changes is one undo step, which puts the animation back.
        List<UUID> ids = withPartner(light);
        openLightBurst("anim-style:" + light.getId(), ids, false, ANIM_ONLY, false, false, false, NO_RIG_PARTS, () -> { });
        LuminaryLight.FalloffProfile fp = light.getFalloff();
        fp.setWaveformType(LuminaryLight.FalloffProfile.WaveformType.values()[ordinal(WAVEFORMS, waveformName.get())]);
        fp.setPhaseOffset(phaseOffset.get());
        fp.setEaseCurve(LuminaryLight.FalloffProfile.EaseCurve.values()[ordinal(EASES, easeName.get())]);
        UpdateLightAnimationC2SPacket packet = new UpdateLightAnimationC2SPacket(
                light.getId(), fp.getMode().ordinal(), fp.getAmplitude(), fp.getPeriodTicks(),
                fp.getWaveformType().ordinal(), fp.getPhaseOffset(), fp.getEaseCurve().ordinal());
        net.luminary.network.ClientNet.toServer(packet);
        if (pendingStep != null && pendingStep.key.equals("anim-style:" + light.getId())) {
            pendingStep.redo = () -> net.luminary.network.ClientNet.toServer(packet);
        }
    }

    private static final java.util.Set<UndoSteps.Facet> ANIM_ONLY = java.util.EnumSet.of(UndoSteps.Facet.ANIMATION);

    /** Off is {@code animstop}, as the Stop button is: it ends a flicker, pulse or fade and also
     *  forgets one a fade, group toggle or scene paused, which the animation packet can't tell apart
     *  from a style change. A linked partner stops too, as the presets reach it, unless it is locked. */
    private static void animOff() {
        LuminaryLight light = selected();
        if (light == null || refuseIfLocked(light)) return;
        List<UUID> ids = withPartner(light);
        java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(ids, PROPS_ANIM);
        cmd("luminary light animstop " + light.getName());
        UUID partnerId = light.getLinkedLightId();
        LuminaryLight partner = partnerId == null ? null : LuminaryModClient.getLight(partnerId);
        if (partner != null && !partner.isLocked()) cmd("luminary light animstop " + partner.getName());
        pushLightStep(before, PROPS_ANIM, true, false, false, () -> {
            for (UUID id : ids) withName(id, n -> sendCommand("luminary light animstop " + n));
        });
    }

    private static void sendAnimPreset(int modeOrdinal, float amplitude, int periodTicks) {
        LuminaryLight light = selected();
        if (light == null || refuseIfLocked(light)) return;
        // A preset reaches the linked light too, so the step puts both back.
        java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(withPartner(light), PROPS_ANIM);
        LuminaryLight.FalloffProfile fp = light.getFalloff();
        // Read before the mode changes, as the server does: not a frame of what runs now, nor the
        // idle profile's old target.
        float base = light.getStableAnimBase();
        fp.setMode(LuminaryLight.FalloffProfile.Mode.values()[modeOrdinal]);
        fp.setAmplitude(amplitude);
        fp.setPeriodTicks(periodTicks);
        LuminaryLight.FalloffProfile.Mode mode = fp.getMode();
        if (mode == LuminaryLight.FalloffProfile.Mode.FLICKER
                || mode == LuminaryLight.FalloffProfile.Mode.PULSE) {
            fp.setTargetBrightness(base);
        }
        UpdateLightAnimationC2SPacket packet = new UpdateLightAnimationC2SPacket(
                light.getId(), modeOrdinal, amplitude, periodTicks,
                fp.getWaveformType().ordinal(), fp.getPhaseOffset(), fp.getEaseCurve().ordinal());
        net.luminary.network.ClientNet.toServer(packet);
        pushLightStep(before, PROPS_ANIM, true, false, false, () -> net.luminary.network.ClientNet.toServer(packet));
    }

    private static void pushPostProcess() {
        pushPostProcess(-1);
    }

    /**
     * Sends the grade with slider {@code index} (0 exposure, 1 saturation, 2 contrast, 3 bloom) changed
     * and the other three as the client has them now, or all four sliders with -1 (Reset All). The other
     * sliders stop following commands while one is dragged, so sending them too would put back values a
     * command changed in the meantime.
     */
    private static void pushPostProcess(int index) {
        if (loading) return;
        // NaN or infinity typed in a box would reach every player's grade: refused, as in Ambient.
        if (!allFinite(ppExposure.get(), ppSaturation.get(), ppContrast.get(), ppBloom.get())) {
            globalsResyncNextTick = true;
            return;
        }
        float[] was = {LuminaryModClient.getPpExposureBias(), LuminaryModClient.getPpSaturation(),
                LuminaryModClient.getPpContrast(), LuminaryModClient.getPpBloom()};
        float[] sliders = {ppExposure.get(), ppSaturation.get(), ppContrast.get(), ppBloom.get()};
        float[] now = index < 0 ? sliders : was.clone();
        if (index >= 0) now[index] = sliders[index];
        // A drag, or Reset All, is one undo step over the four values. One that changes none of them
        // (Reset All on a neutral grade) is still sent, but is no step: it would clear the redo.
        if (!java.util.Arrays.equals(was, now)) {
            openBurst("postprocess", List.of(), false, false, () -> () -> sendPostProcess(was), () -> sendPostProcess(now),
                    () -> valueGuard(LuminaryPaneEditor::globalGrade, was));
        }
        // Shown at once, but only where the server will take it, as with Ambient.
        if (serverTakesEdits()) {
            LuminaryModClient.setPostProcess(now[0], now[1], now[2], now[3]);
        } else {
            globalsResyncNextTick = true;
        }
        net.luminary.network.ClientNet.toServer(new SetPostProcessC2SPacket(now[0], now[1], now[2], now[3]));
        holdFollow();
    }

    /** The Global and Players values as an undo or redo step sets them: sent, shown at once where
     *  the server takes them, and followed by the tabs straight away. */
    private static void sendAmbient(float v) {
        if (serverTakesEdits()) LuminaryModClient.setAmbientOverride(v);
        net.luminary.network.ClientNet.toServer(new SetAmbientC2SPacket(v));
        followHoldTicks = 0;
    }

    /** The Global grade as this client has it: exposure bias, saturation, contrast, bloom. */
    private static float[] globalGrade() {
        return new float[] {LuminaryModClient.getPpExposureBias(), LuminaryModClient.getPpSaturation(),
                LuminaryModClient.getPpContrast(), LuminaryModClient.getPpBloom()};
    }

    private static void sendPostProcess(float[] v) {
        if (serverTakesEdits()) LuminaryModClient.setPostProcess(v[0], v[1], v[2], v[3]);
        net.luminary.network.ClientNet.toServer(new SetPostProcessC2SPacket(v[0], v[1], v[2], v[3]));
        followHoldTicks = 0;
    }

    private static void setGlassTint(float v) {
        ShadowSettings.setGlassTint(v);
        glassTintDirty = true;
        followHoldTicks = 0;
    }

    /** A player's grade override: undo puts back the override they had, or none (they follow the
     *  Global grade again). A drag of the sliders is one step. */
    private static void playerPpStep(UUID player, SetPlayerPostProcessC2SPacket packet, boolean burst) {
        LuminaryModClient.PlayerPpEntry e = LuminaryModClient.getPlayerPpTable().get(player);
        SetPlayerPostProcessC2SPacket old = e == null
                ? new SetPlayerPostProcessC2SPacket(player, true, 0f, 1f, 1f, 1f)
                : new SetPlayerPostProcessC2SPacket(player, false, e.exposureBias(), e.saturation(), e.contrast(), e.bloom());
        Runnable undo = () -> {
            net.luminary.network.ClientNet.toServer(old);
            followHoldTicks = 0;
        };
        Runnable redo = () -> {
            net.luminary.network.ClientNet.toServer(packet);
            followHoldTicks = 0;
        };
        float[] was = playerGrade(player);
        if (burst) {
            openBurst("player-pp:" + player, List.of(), false, false, () -> undo, redo,
                    () -> valueGuard(() -> playerGrade(player), was));
        } else {
            flushUndo();
            pushStep(List.of(), false, false, undo, redo, valueGuard(() -> playerGrade(player), was));
        }
    }

    /** The player's grade override as this client has it; null when they follow the Global grade. */
    private static float[] playerGrade(UUID player) {
        LuminaryModClient.PlayerPpEntry e = LuminaryModClient.getPlayerPpTable().get(player);
        return e == null ? null : new float[] {e.exposureBias(), e.saturation(), e.contrast(), e.bloom()};
    }

    private static Component playersTab() {
        Panel p = bareColumn();
        p.add(Label.of("Per-player post-processing").dim(true));
        p.add(Label.of("Overrides the Global grade for one player - everyone else keeps Global.").dim(true));
        Dropdown pick = Dropdown.of(playerSel, playerOptions);
        pick.style(Style.empty().width(140));
        p.add(labeled("Player", pick));
        p.add(Label.of(playerPpStatus).dim(true));
        p.add(sliderRow("Exposure Bias (EV)", plExposure, -3f, 3f));
        p.add(sliderRow("Saturation", plSaturation, 0f, 2f));
        p.add(sliderRow("Contrast", plContrast, 0f, 2f));
        p.add(sliderRow("Bloom", plBloom, 0f, 4f));
        Panel r = row(p);
        playerReset = Button.of("Reset (follow Global)").onClick(LuminaryPaneEditor::clearPlayerPp);
        r.add(playerReset
                .tooltip(Tooltips.wrap("Removes this player's override - they follow the Global grade again")));
        return p;
    }

    private static final String OFFLINE_SUFFIX = " (offline)";
    /** Offline dropdown rows, label -> exact UUID (rebuilt alongside the options list). */
    private static final java.util.HashMap<String, UUID> offlineRowIds = new java.util.HashMap<>();

    /** The selected player's UUID. Offline rows carry their exact UUID via {@link #offlineRowIds};
     *  online rows resolve ONLY against the tab list, and names never cross domains, so a stored
     *  override can neither be shadowed by nor mistaken for a same-named account. */
    private static UUID selectedPlayerUuid() {
        String name = playerSel.get();
        if (name.isEmpty()) return null;
        if (name.endsWith(OFFLINE_SUFFIX)) return offlineRowIds.get(name);
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null) {
            for (net.minecraft.client.multiplayer.PlayerInfo e : mc.getConnection().getOnlinePlayers()) {
                if (e.getProfile().getName().equals(name)) return e.getProfile().getId();
            }
        }
        return null;
    }

    private static void pushPlayerPp() {
        if (loading) return;
        if (!allFinite(plExposure.get(), plSaturation.get(), plContrast.get(), plBloom.get())) {
            globalsResyncNextTick = true;
            return;
        }
        UUID id = selectedPlayerUuid();
        if (id == null) {
            playerPpStatus.set("Player not found - pick again");
            return;
        }
        SetPlayerPostProcessC2SPacket packet = new SetPlayerPostProcessC2SPacket(id, false,
                plExposure.get(), plSaturation.get(), plContrast.get(), plBloom.get());
        if (!serverTakesEdits()) {
            // The server drops it without a word: the next tick puts back the real values and status.
            net.luminary.network.ClientNet.toServer(packet);
            globalsResyncNextTick = true;
            return;
        }
        playerPpStep(id, packet, true);
        net.luminary.network.ClientNet.toServer(packet);
        holdFollow();
        playerPpStatus.set("Override active");
    }

    private static void clearPlayerPp() {
        UUID id = selectedPlayerUuid();
        if (id == null) {
            playerPpStatus.set("Player not found - pick again");
            return;
        }
        SetPlayerPostProcessC2SPacket packet = new SetPlayerPostProcessC2SPacket(id, true, 0f, 1f, 1f, 1f);
        if (LuminaryModClient.getPlayerPpTable().containsKey(id)) playerPpStep(id, packet, false);
        net.luminary.network.ClientNet.toServer(packet);
        holdFollow();
        // Don't touch the sliders here: keep lastApplied latched on the STILL-CACHED entry so
        // the tick poll stays quiet until the table echo lands, then re-seeds from the (clean)
        // globals in one step, with no flicker back to "Override active" mid-round-trip.
        lastAppliedPlayerPp = LuminaryModClient.getPlayerPpTable().get(id);
    }

    /** Load the selected player's override (or the Global values) into the Players-tab sliders. */
    private static void syncPlayerPpSliders() {
        UUID id = selectedPlayerUuid();
        LuminaryModClient.PlayerPpEntry e = id != null ? LuminaryModClient.getPlayerPpTable().get(id) : null;
        loading = true;
        if (e != null) {
            plExposure.set(e.exposureBias());
            plSaturation.set(e.saturation());
            plContrast.set(e.contrast());
            plBloom.set(e.bloom());
            playerPpStatus.set("Override active");
            seededGlobal = null;
        } else {
            // Seed from the client's live idea of the GLOBALS (packet-synced), not the
            // Global-tab States, which go stale while the window sits open.
            plExposure.set(LuminaryModClient.getPpExposureBias());
            plSaturation.set(LuminaryModClient.getPpSaturation());
            plContrast.set(LuminaryModClient.getPpContrast());
            plBloom.set(LuminaryModClient.getPpBloom());
            playerPpStatus.set(playerSel.get().isEmpty() ? "Pick a player" : "Following Global");
            seededGlobal = new float[]{LuminaryModClient.getPpExposureBias(), LuminaryModClient.getPpSaturation(),
                    LuminaryModClient.getPpContrast(), LuminaryModClient.getPpBloom()};
        }
        loading = false;
        lastAppliedPlayerPp = e;
        updateTabButtons();
    }

    private static boolean playerPpMatchesSliders(LuminaryModClient.PlayerPpEntry e) {
        return e != null
                && e.exposureBias() == plExposure.get() && e.saturation() == plSaturation.get()
                && e.contrast() == plContrast.get() && e.bloom() == plBloom.get();
    }

    private static void refreshPlayerOptions() {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        java.util.LinkedHashSet<UUID> onlineIds = new java.util.LinkedHashSet<>();
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null) {
            for (net.minecraft.client.multiplayer.PlayerInfo e : mc.getConnection().getOnlinePlayers()) {
                names.add(e.getProfile().getName());
                onlineIds.add(e.getProfile().getId());
            }
        }
        // Overridden players who are OFFLINE (judged by UUID, since names can be reused by a
        // different account) get a marked row so the override stays reachable; a label that
        // would collide gets a uuid tag so every row maps to exactly one entry.
        java.util.HashMap<String, UUID> offline = new java.util.HashMap<>();
        for (java.util.Map.Entry<UUID, LuminaryModClient.PlayerPpEntry> e
                : LuminaryModClient.getPlayerPpTable().entrySet()) {
            if (onlineIds.contains(e.getKey())) continue;
            String label = e.getValue().name() + OFFLINE_SUFFIX;
            if (names.contains(label) || offline.containsKey(label)) {
                label = e.getValue().name() + " [" + e.getKey().toString().substring(0, 8) + "]" + OFFLINE_SUFFIX;
            }
            offline.put(label, e.getKey());
            names.add(label);
        }
        offlineRowIds.clear();
        offlineRowIds.putAll(offline);
        List<String> list = new ArrayList<>(names);
        list.sort(String.CASE_INSENSITIVE_ORDER);
        if (!list.equals(lastPlayers)) {
            lastPlayers = list;
            playerOptions.clear();
            playerOptions.addAll(list);
            if (playerSel.get().isEmpty() && !list.isEmpty()) playerSel.set(list.get(0));
        }
    }

    private static void resetFalloff() {
        loading = true;
        hardness.set(0.5f);
        falloffName.set(FALLOFFS.get(0));
        falloffExp.set(1.5f);
        seedSpread.set(0f);
        loading = false;
        push(l -> {
            l.setHardness(0.5f);
            l.setFalloffMethod(LuminaryLight.FalloffMethod.RECOMMENDED);
            l.setFalloffExponent(1.5f);
            l.setSeedSpread(0f);
        });
    }

    private static void savePreset() {
        LuminaryLight l = selected();
        String name = presetName.get().trim();
        if (l == null || name.isEmpty()) return;
        Vec3 d = l.getDirection();
        // The base colour and level (4.0 for a light flickering around 4), never this tick's frame.
        LuminaryLight.Base base = l.getBase();
        SavePresetC2SPacket old = presetPacket(name);
        SavePresetC2SPacket packet = new SavePresetC2SPacket(
                name, l.getType().ordinal(),
                base.r(), base.g(), base.b(), base.brightness(), l.getRadius(),
                (float) d.x, (float) d.y, (float) d.z,
                l.getAngle(), l.getInnerAngle(),
                l.getFalloffMethod().ordinal(), l.getHardness(), l.getFalloffExponent(), l.getSeedSpread(),
                l.getSurfaceMul(),
                l.getBrightR(), l.getBrightG(), l.getBrightB(),
                l.getFogMul(), l.getAbsoluteMul(),
                l.getWidth(), l.getHeight(), l.getRoll(),
                l.getGlassTint(),
                l.getGoboIndex(), l.getGoboName());
        flushUndo();
        net.luminary.network.ClientNet.toServer(packet);
        // Undo deletes the new preset, or saves back the one it replaced.
        pushStep(List.of(), false, false,
                () -> net.luminary.network.ClientNet.toServer(old != null ? old : new DeletePresetC2SPacket(name)),
                () -> net.luminary.network.ClientNet.toServer(packet));
        presetName.set("");
    }

    /** The preset of that name as this client has it, as the packet that saves it again; null for
     *  none. */
    private static SavePresetC2SPacket presetPacket(String name) {
        for (LightPreset p : LuminaryModClient.getPresets()) {
            if (!p.name.equals(name)) continue;
            return new SavePresetC2SPacket(p.name, p.typeOrdinal, p.r, p.g, p.b, p.brightness, p.radius,
                    p.dx, p.dy, p.dz, p.angle, p.innerAngle, p.falloffMethodOrdinal, p.hardness,
                    p.falloffExponent, p.seedSpread, p.surfaceMul, p.brightR, p.brightG, p.brightB,
                    p.fogMul, p.absoluteMul, p.width, p.height, p.roll, p.glassTint, p.goboIndex, p.goboName);
        }
        return null;
    }

    private static void applyGobo(String choice) {
        LuminaryLight light = selected();
        if (light == null || refuseIfLocked(light)) return;
        int builtin = GOBO_BUILTINS.indexOf(choice);
        if (builtin >= 0) {
            sendGobo(light.getId(), builtin - 1, "");
        } else {
            sendGobo(light.getId(), -1, choice);
            GoboTexture.uploadGoboIfLocal(choice);   // share it with the server
        }
    }

    /** Repopulate the dropdown from gobos already loaded at mod init, with NO GL work. Safe to call
     *  on every editor open. */
    private static void refreshGoboNames() {
        goboOptions.clear();
        goboOptions.addAll(GOBO_BUILTINS);
        goboOptions.addAll(GoboTexture.getCustomNames());
    }

    /** The Adv tab's "Refresh gobos" button and /luminary refreshgobos: re-decode and re-upload the
     *  gobo textures in config/luminary/projectors (GL). Only ever called from a button press or that
     *  command, never the tick/open path: re-uploading textures every open is wasteful and, on some
     *  drivers, unstable. */
    public static void refreshGobos() {
        GoboTexture.reloadCustom();
        refreshGoboNames();
    }

    private static void linkSelected() {
        LuminaryLight light = selected();
        String target = linkTarget.get().trim();
        if (light == null || target.isEmpty() || refuseIfLocked(light)) return;
        for (LuminaryLight candidate : LuminaryModClient.getLights()) {
            if (candidate.getName().equals(target) && !candidate.getId().equals(light.getId())) {
                if (refuseIfLocked(candidate) || refuseIfPartnerLocked(light) || refuseIfPartnerLocked(candidate)) return;
                // Linking ends both lights' old links, so the step puts all four back.
                List<UUID> ids = new ArrayList<>(List.of(light.getId(), candidate.getId()));
                if (light.getLinkedLightId() != null) ids.add(light.getLinkedLightId());
                if (candidate.getLinkedLightId() != null) ids.add(candidate.getLinkedLightId());
                java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(ids, LINK_ONLY);
                SetLightLinkC2SPacket packet = new SetLightLinkC2SPacket(light.getId(), true, candidate.getId());
                net.luminary.network.ClientNet.toServer(packet);
                pushLightStep(before, LINK_ONLY, false, false, false, () -> net.luminary.network.ClientNet.toServer(packet));
                linkTarget.set("");
                return;
            }
        }
    }

    private static void unlinkSelected() {
        LuminaryLight light = selected();
        if (light != null && !refuseIfLocked(light) && !refuseIfPartnerLocked(light)) {
            List<UUID> ids = withPartner(light);
            java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(ids, LINK_ONLY);
            SetLightLinkC2SPacket packet = new SetLightLinkC2SPacket(light.getId(), false, new UUID(0, 0));
            net.luminary.network.ClientNet.toServer(packet);
            pushLightStep(before, LINK_ONLY, false, false, false, () -> net.luminary.network.ClientNet.toServer(packet));
        }
    }

    private static final java.util.Set<UndoSteps.Facet> LINK_ONLY = java.util.EnumSet.of(UndoSteps.Facet.LINK);

    /** What a rig command step puts back: the rig, the position (attach and detach move the light)
     *  and the aim, which tracking and a turning attachment set and a stop or detach leaves where it was. */
    private static final java.util.Set<UndoSteps.Facet> RIG_POS_AIM = java.util.EnumSet.of(
            UndoSteps.Facet.RIG, UndoSteps.Facet.POSITION, UndoSteps.Facet.DIRECTION);

    /** A rig command on the selected light (track, stop, attach, detach, aim mode): undo puts the rig,
     *  the position and the aim back, redo runs the command again. {@code tail} follows the light's
     *  name. The undo sends the part of the rig the command changed even when this client's copy
     *  doesn't show the change yet. */
    private static void rigCommandStep(LuminaryLight light, String action, String tail) {
        UUID id = light.getId();
        java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(List.of(id), RIG_POS_AIM);
        cmd("luminary light " + action + " " + light.getName() + tail);
        UndoSteps.RigPart part = switch (action) {
            case "trackentity", "trackstop" -> UndoSteps.RigPart.TRACK;
            case "attachmode" -> UndoSteps.RigPart.MODE;
            default -> UndoSteps.RigPart.ATTACH;   // attach, detach
        };
        java.util.Set<UndoSteps.RigPart> parts = java.util.EnumSet.of(part);
        // Headlamp also makes the offset turn with the entity.
        boolean headlamp = part == UndoSteps.RigPart.MODE && tail.trim().equals("headlamp");
        if (headlamp) {
            parts.add(UndoSteps.RigPart.OFFSET);
            awaitHeadlamp(id);
        }
        pushLightStep(before, RIG_POS_AIM, false, false, false, parts, () -> withName(id, n -> {
            sendCommand("luminary light " + action + " " + n + tail);
            if (headlamp) awaitHeadlamp(id);
        }));
    }

    /** {@link #awaitOffset} for a light just sent headlamp mode. With its entity not loaded the server
     *  leaves the offset as it is, so there is nothing to wait for. */
    private static void awaitHeadlamp(UUID id) {
        LuminaryLight light = LuminaryModClient.getLight(id);
        if (light != null && light.getAttachedEntityNetId() != -1) awaitOffset(id, true);
    }

    /** Holds the offset boxes of a light whose offset the server was just told to make {@code local} or
     *  not, until that shows here. The boxes hold the offset from before until then, and touching one would
     *  send it back. */
    private static void awaitOffset(UUID id, boolean local) {
        LuminaryLight light = LuminaryModClient.getLight(id);
        if (light == null || !id.equals(selectedId) || light.getAttachedEntityId() == null) return;
        if (light.isAttachLocalOffset() == local) {
            // The step before this one hasn't shown here yet and this one takes it back: nothing to wait for.
            if (id.equals(offsetWait)) {
                offsetWait = null;
                resyncNextTick = true;
            }
            return;
        }
        offsetWait = id;
        offsetWaitLocal = local;
        offsetWaitTicks = 40;
    }

    /** Linking or unlinking also clears the link of the light's current partner, so a locked
     *  partner refuses it as well, as the server does. */
    private static boolean refuseIfPartnerLocked(LuminaryLight light) {
        UUID partnerId = light.getLinkedLightId();
        LuminaryLight partner = partnerId == null ? null : LuminaryModClient.getLight(partnerId);
        return partner != null && refuseIfLocked(partner);
    }

    private static void updateLinkStatus() {
        LuminaryLight light = selected();
        if (light == null) {
            linkStatus.set("Not linked");
            return;
        }
        UUID partnerId = light.getLinkedLightId();
        if (partnerId == null) {
            linkStatus.set("Not linked");
        } else {
            // The client only holds the lights of its own dimension, so a partner it doesn't have is
            // in another one.
            LuminaryLight partner = LuminaryModClient.getLight(partnerId);
            linkStatus.set("Linked to " + (partner != null ? partner.getName() : "(in another dimension)"));
        }
    }

    private static void copyProps() {
        LuminaryLight light = selected();
        if (light != null) clipboard = UndoStack.PropsSnapshot.of(light);
    }

    /** Paste keeps the target's identity (name, lock, notes). It keeps the
     *  target's Camera Relative setting too, which says how its stored position is read: taking the
     *  copied one would move the light to the camera's offset or to near the world's origin. */
    private static void pasteProps() {
        LuminaryLight target = selected();
        UndoStack.PropsSnapshot clip = clipboard;
        if (target == null || clip == null || refuseIfLocked(target)) return;
        flushUndo();
        UndoStack.PropsSnapshot before = UndoStack.PropsSnapshot.of(target);
        UndoStack.PropsSnapshot pasted = new UndoStack.PropsSnapshot(
                target.getId(), target.getName(), clip.typeOrdinal(),
                clip.r(), clip.g(), clip.b(), clip.brightness(), clip.radius(),
                clip.group(), clip.persistent(),
                clip.dx(), clip.dy(), clip.dz(), clip.angle(),
                clip.hardness(), clip.falloffMethodOrdinal(), clip.falloffExponent(), clip.seedSpread(),
                clip.innerAngle(), clip.surfaceMul(),
                clip.brightR(), clip.brightG(), clip.brightB(),
                clip.fogMul(),
                clip.width(), clip.height(), clip.roll(),
                target.isLocked(),
                target.getNotes(),
                target.isCameraRelative(),
                clip.absoluteMul(),
                clip.blockShadows(),
                clip.shadowModeOrdinal(),
                clip.shadowBlockRange(),
                clip.glassTint(),
                clip.fx()
        );
        pasted.applyTo(target, true, true);
        net.luminary.network.ClientNet.toServer(pasted.toPacket(true, true));
        pushUndo(target.getId(), UndoStack.propsAction(LuminaryPaneEditor::resyncSelection, before, pasted, true, true), false,
                () -> UndoStack.propsUnchanged(before, pasted, true, true));
        syncStatesOver(target);
    }

    private static void sceneAnim(String action, String args) {
        String scene = selectedScene.get();
        if (scene.isEmpty()) return;
        String tail = args == null ? "" : " " + args;
        LuminaryScene s = sceneByName(scene);
        if (s == null) {
            cmd("luminary scene " + action + " " + scene + tail);
            return;
        }
        UUID id = s.getId();
        if (action.equals("settime")) {
            int old = s.getTimeTriggerTick();
            flushUndo();
            cmd("luminary scene settime " + scene + tail);
            pushStep(List.of(), false, false,
                    () -> withScene(id, n -> sendCommand(old >= 0 ? "luminary scene settime " + n + " " + old
                            : "luminary scene cleartime " + n)),
                    () -> withScene(id, n -> sendCommand("luminary scene settime " + n + tail)),
                    valueGuard(() -> { LuminaryScene now = sceneById(id); return now == null ? null : now.getTimeTriggerTick(); }, old));
            return;
        }
        // Flicker, pulse and stop over the scene's lights: undo puts each light's level and
        // animation back, skipping locked ones.
        java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(sceneMembers(id), PROPS_ANIM);
        cmd("luminary scene " + action + " " + scene + tail);
        pushLightStep(before, PROPS_ANIM, true, false, true,
                () -> withScene(id, n -> sendCommand("luminary scene " + action + " " + n + tail)));
    }

    private static void sceneFade(String action) {
        String scene = selectedScene.get();
        if (scene.isEmpty()) return;
        String tail = " " + Math.max(1, Math.round(fadeTicks.get()));
        LuminaryScene s = sceneByName(scene);
        if (s == null) {
            cmd("luminary scene " + action + " " + scene + tail);
            return;
        }
        UUID id = s.getId();
        switch (action) {
            case "setfade" -> {
                int old = s.getFadeInTicks();
                flushUndo();
                cmd("luminary scene setfade " + scene + tail);
                pushStep(List.of(), false, false,
                        () -> withScene(id, n -> sendCommand("luminary scene setfade " + n + " " + old)),
                        () -> withScene(id, n -> sendCommand("luminary scene setfade " + n + tail)),
                        valueGuard(() -> { LuminaryScene now = sceneById(id); return now == null ? null : now.getFadeInTicks(); }, old));
            }
            case "crossfade" -> {
                // Undo turns each scene back on or off as it was, at once.
                java.util.Set<UUID> wasActive = new java.util.HashSet<>();
                for (LuminaryScene other : LuminaryModClient.getScenes()) if (other.isActive()) wasActive.add(other.getId());
                flushUndo();
                cmd("luminary scene crossfade " + scene + tail);
                pushStep(List.of(), false, false, () -> {
                    for (LuminaryScene other : new ArrayList<>(LuminaryModClient.getScenes())) {
                        boolean was = wasActive.contains(other.getId());
                        boolean now = other.isActive() || other.getId().equals(id);
                        if (was && !other.isActive()) sendCommand("luminary scene activate " + other.getName() + " 0");
                        else if (!was && now) sendCommand("luminary scene deactivate " + other.getName() + " 0");
                    }
                }, () -> withScene(id, n -> sendCommand("luminary scene crossfade " + n + tail)));
            }
            default -> {
                // Fade in and out over the scene's lights: undo puts each light's level and
                // animation back, skipping locked ones.
                java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(sceneMembers(id), PROPS_ANIM);
                cmd("luminary scene " + action + " " + scene + tail);
                pushLightStep(before, PROPS_ANIM, true, false, true,
                        () -> withScene(id, n -> sendCommand("luminary scene " + action + " " + n + tail)));
            }
        }
    }

    private static void sceneMembership(String action) {
        String scene = selectedScene.get();
        LuminaryLight light = selected();
        if (scene.isEmpty() || light == null) return;
        LuminaryScene s = sceneByName(scene);
        flushUndo();
        cmd("luminary scene " + action + " " + scene + " " + light.getName());
        if (s == null) return;
        // + and - Sel. light go on the history as each other's opposite.
        UUID id = s.getId(), lightId = light.getId();
        boolean member = s.getLightIds().contains(lightId);
        if (action.equals("addlight") == member) return;   // nothing changes
        String undo = action.equals("addlight") ? "removelight" : "addlight";
        pushStep(List.of(), false, false,
                () -> withScene(id, n -> withAnyName(lightId, l -> sendCommand("luminary scene " + undo + " " + n + " " + l))),
                () -> withScene(id, n -> withAnyName(lightId, l -> sendCommand("luminary scene " + action + " " + n + " " + l))));
    }

    private static void updateSceneStatus() {
        String name = selectedScene.get();
        for (LuminaryScene s : LuminaryModClient.getScenes()) {
            if (s.getName().equals(name)) {
                sceneStatus.set((s.isActive() ? "Active" : "Inactive")
                        + " - " + Plural.of(s.getLightIds().size(), "light"));
                return;
            }
        }
        sceneStatus.set(name.isEmpty() ? "No scene selected" : "Scene not found");
    }

    /** Seed the group controls from the first member so edits start from reality. A locked light
     *  keeps its own values through a group change, so the first unlocked member is the one taken;
     *  the first member only when every one is locked. */
    private static void syncGroupFromMembers(String group) {
        loading = true;
        float[] tint = LuminaryModClient.getGroupTint(group);
        groupTint.set(tint == null ? 0xFFFFFF
                : (Math.round(tint[0] * 255) << 16) | (Math.round(tint[1] * 255) << 8) | Math.round(tint[2] * 255));
        loading = false;
        LuminaryLight seed = null;
        for (LuminaryLight l : LuminaryModClient.getLights()) {
            if (!group.equals(l.getGroup())) continue;
            if (!l.isLocked()) {
                seed = l;
                break;
            }
            if (seed == null) seed = l;
        }
        if (seed != null) {
            loading = true;
            groupBrightness.set(seed.getBaseBrightness());
            groupColor.set(colorOf(seed));
            loading = false;
        }
    }

    // ---- data flow ----

    /** Auto-refresh all lists (external changes), age the undo burst, flush saves. */
    private static void tick() {
        selectAddedLight();   // also with the editor hidden: the light should still end up selected
        followStructureWaits();   // a create or delete goes on the history once it shows here
        followSceneWaits();
        followReplayWaits();
        runQueuedHistorySteps();   // an undo or redo from a server action that had to wait
        // An edit burst closes after a quiet spell, with the editor shown or not (the timeline and
        // the gizmo work without it), but never under a drag.
        if ((pendingBefore != null || pendingPos != null || pendingStep != null) && !draggingInPane()
                && !gizmoEditOpen && ++quietTicks >= 10) {
            flushUndo();
        }
        if (window == null || !PaneOverlay.hasWindow(window)) {
            if (LuminaryPaneTimeline.isShown()) {
                pollUndoKeys();   // Ctrl+Z and Ctrl+Y work with only the timeline up
            } else {
                historyPresses.clear();   // a press queued just before the editor shut must not fire when it reopens
                followHistoryKeys();
            }
            sendThrottled();
            persistGlassTint();
            return;
        }
        // A drag's value goes out once the gesture is over: no button held in a Pane window, and
        // the value still for a moment, so a run of wheel notches is one command too.
        if (!throttled.isEmpty() && ++throttledQuietTicks >= THROTTLE_QUIET_TICKS && !buttonHeldInPane()) sendThrottled();
        if (globalsResyncNextTick) {
            globalsResyncNextTick = false;
            syncGlobals();
            syncPlayerPpSliders();
        }
        // A light deleted by a command or another player is gone before resyncSelected drops it,
        // which waits while a field has focus, so check every tick.
        updatePresetSave();
        updateTabButtons();   // the light picked for + Sel. light, and the player override for Reset
        updateSlotHint();   // the caster pick runs every frame, so follow it closely and cheaply
        updateServerNote();
        // Not under a held button: a box dragged from before the answer would carry on from its old number.
        if (offsetWait != null && !buttonHeldInPane()) {
            LuminaryLight waiting = LuminaryModClient.getLight(offsetWait);
            if (waiting == null || waiting.isAttachLocalOffset() == offsetWaitLocal || !offsetWait.equals(selectedId)
                    || --offsetWaitTicks <= 0) {
                offsetWait = null;
                resyncNextTick = true;
            }
        }
        if (resyncNextTick) {
            resyncNextTick = false;
            // A refused value goes back in its box even while the box still has the keyboard.
            forceFields = true;
            try {
                resyncSelected();
            } finally {
                forceFields = false;
            }
        }
        if (ambientResyncNextTick) {
            ambientResyncNextTick = false;
            loading = true;
            ambient.set(LuminaryModClient.getAmbientOverride());
            loading = false;
        }
        // A command, another operator or an undo can change the Global values while the tab is open.
        if (followHoldTicks > 0) {
            followHoldTicks--;
        } else {
            followGlobals();
            followPlayersGlobal();
        }
        pollUndoKeys();
        if (++refreshTicks < 20) return;
        refreshTicks = 0;
        // Follow outside changes (commands, other players) unless the user is mid-edit.
        // Not while an offset command still waits to go out either: the boxes would show the old value.
        // A gizmo drag is followed as it goes, as before its burst was recorded.
        if ((gizmoEditOpen || pendingBefore == null && pendingPos == null) && throttled.isEmpty()
                && Focus.current() == null) {
            resyncSelected();
        }
        refreshAnimStatus();
        if (!LuminaryPanePatcher.activePackKey().equals(sssStatusPack)) refreshSubsurfaceStatus();
        persistGlassTint();
        refreshLists();
        updateSceneStatus();
        updateLinkStatus();
        // Another operator (or a command) may have changed the selected player's override,
        // but never fight a local drag whose echo carries the same values.
        UUID ppSelId = selectedPlayerUuid();
        LuminaryModClient.PlayerPpEntry ppCur =
                ppSelId != null ? LuminaryModClient.getPlayerPpTable().get(ppSelId) : null;
        if (!java.util.Objects.equals(ppCur, lastAppliedPlayerPp) && followHoldTicks == 0 && !buttonHeldInPane()) {
            if (playerPpMatchesSliders(ppCur)) {
                lastAppliedPlayerPp = ppCur;
                playerPpStatus.set("Override active");
            } else {
                syncPlayerPpSliders();
            }
        }
        // The visualiser key can flip the visualiser outside this UI, so track it, and the key
        // itself can be rebound in Controls while the editor is up.
        loading = true;
        visualiser.set(WireframeRenderer.isEnabled());
        loading = false;
        // The group's controls follow its members (a group command, another operator, an undo),
        // but not while one of them is being changed here or its command still waits to go out.
        if (followHoldTicks == 0 && throttled.isEmpty() && !buttonHeldInPane() && Focus.current() == null
                && !selectedGroup.get().isEmpty()) {
            syncGroupFromMembers(selectedGroup.get());
        }
        refreshKeyNames();
    }

    /** Names the keys the editor mentions as they are bound now, so a rebind in Controls shows up:
     *  the Grab key in the Shape tab's gizmo line, the free-mouse key in the Global tab's line, and
     *  the visualiser key in the Visualiser box's tooltip. Runs on open, on a tab rebuild and about
     *  once a second while the editor is up. */
    private static void refreshKeyNames() {
        KeyMapping grab = LuminaryConfig.GIZMO_GRAB_KEY;
        String hint = grab == null || grab.isUnbound() ? "(the gizmo also aims lights)"
                : "(the gizmo (" + grab.getTranslatedKeyMessage().getString() + ") also aims lights)";
        if (!hint.equals(gizmoHint.get())) gizmoHint.set(hint);
        KeyMapping free = LuminaryConfig.FREE_MOUSE_KEY;
        String mouse = free == null ? ""
                : free.isUnbound() ? "No key frees the mouse (set one in Controls)"
                : free.getTranslatedKeyMessage().getString() + " frees or locks the mouse";
        if (!mouse.equals(freeMouseHint.get())) freeMouseHint.set(mouse);
        refreshVisualiserTooltip();
    }

    /** The Visualiser box's tooltip names the key the visualiser is bound to now, so a rebind
     *  shows up. The window is built once and kept, so this runs on open and while it is up. */
    private static void refreshVisualiserTooltip() {
        if (visualiserBox == null) return;
        KeyMapping key = LuminaryConfig.VISUALISER_KEY;
        String bound = key == null ? "" : key.isUnbound() ? "-" : key.getTranslatedKeyMessage().getString();
        if (bound.equals(visualiserKeyShown)) return;
        visualiserKeyShown = bound;
        String text;
        if (key == null) text = "Same as the visualiser key";
        else if (key.isUnbound()) text = "Same as the visualiser key, which is not bound";
        else text = "Same as the visualiser key (" + bound + ")";
        visualiserBox.tooltip(Tooltips.wrap(text));
    }

    /** Apply and Delete act on the selected preset row, so both are greyed while there is none. */
    private static void updatePresetApply() {
        boolean row = !selectedPreset.get().isEmpty();
        if (presetApply != null) presetApply.enabled(row);
        if (presetDelete != null) presetDelete.enabled(row);
    }

    /** Save Preset snapshots the selected light, so it is greyed while there is none. The same
     *  test as savePreset, so the button is on exactly when a press would save something. */
    private static void updatePresetSave() {
        if (presetSave != null) presetSave.enabled(selected() != null);
    }

    /** Shows or hides the Shadow tab's slot hint from what the last caster pick left out
     *  (ShadowManager). Runs every tick the editor is open; it reads a few numbers and only builds
     *  text when one of them changed, so an unchanged hint costs no allocation. */
    private static void updateSlotHint() {
        if (slotHintBox == null || slotHintLabel == null) return;
        LuminaryLight light = selected();
        boolean mine = light != null && light.getId().equals(ShadowManager.selectedLeftOut());
        // The selected light's kind only matters when the line is about it.
        boolean point = mine && light.getType() == LuminaryLight.Type.POINT;
        boolean projector = mine && ShadowManager.projectsImage(light);
        int spotOut = ShadowManager.spotLeftOut(), pointOut = ShadowManager.pointLeftOut();
        int spotMax = ShadowManager.spotCap(), pointMax = ShadowManager.pointCap();
        long key = Math.min(spotOut, 0xFFFF) | (long) Math.min(pointOut, 0xFFFF) << 16
                | (long) (spotMax & 0xFF) << 32 | (long) (pointMax & 0xFF) << 40
                | (mine ? 1L << 48 : 0L) | (point ? 1L << 49 : 0L) | (projector ? 1L << 50 : 0L)
                | (long) ShadowSettings.getQuality().ordinal() << 51;   // Ultra and Extreme share caps, not names
        int maps = ShadowManager.mapSizeStamp();
        if (key == slotHintKey && maps == slotHintMaps) return;
        slotHintKey = key;
        slotHintMaps = maps;
        String text = ShadowManager.slotHint(mine, point, projector, spotOut, pointOut, spotMax, pointMax);
        slotHint.set(text);
        boolean show = !text.isEmpty();
        if (show) slotHintLabel.tooltip(Tooltips.wrap(slotHintTooltip()));
        if (show == slotHintShown) return;
        slotHintShown = show;
        if (show) slotHintBox.add(slotHintLabel);
        else slotHintBox.remove(slotHintLabel);
    }

    /** Hover text for the slot hint: ShadowManager.slotTooltip for this client's Shadow Quality,
     *  which reads the counts from ShadowQuality so they can't drift from the real caps. */
    private static String slotHintTooltip() {
        return ShadowManager.slotTooltip(ShadowSettings.getQuality());
    }

    /** Shows or hides the Lights tab's server note, which says why the list is empty and edits are not
     *  sent: the server's Luminary doesn't match this one, it has none, or its lights haven't come yet.
     *  Runs on open and every tick the editor is up, and only touches the window when the text changes.
     *  Hover it for the full sentence. */
    private static void updateServerNote() {
        if (serverNoteBox == null || serverNoteLabel == null) return;
        boolean matched = net.luminary.network.ClientNet.serverMatched();
        boolean mismatched = !matched && net.luminary.network.ClientNet.serverMismatched();
        boolean hasLuminary = matched || mismatched || net.luminary.network.ClientNet.serverHasLuminary();
        String text;
        if (matched) text = "";
        else if (mismatched) text = net.luminary.network.LuminaryProtocol.shortNote(net.luminary.network.ClientNet.serverStamp());
        else if (!hasLuminary) text = "Lights off: no Luminary on this server";
        else text = "No lights from this server yet";
        if (text.equals(serverNoteKey)) return;
        serverNoteKey = text;
        serverNote.set(text);
        boolean show = !text.isEmpty();
        if (show) {
            String full;
            if (mismatched) {
                String line = net.luminary.network.LuminaryProtocol.clientLine(
                        net.luminary.network.ClientNet.serverStamp(), net.luminary.util.Env.modVersion("luminary"));
                full = Character.toUpperCase(line.charAt(0)) + line.substring(1);
            } else if (!hasLuminary) {
                full = "This server does not have Luminary, so the editor can't add or change lights here. "
                        + "The Global tab's own settings, such as Shadow Quality, still work.";
            } else {
                full = "This server has Luminary but has not sent its lights yet, so the editor can't add or "
                        + "change lights here.";
            }
            serverNoteLabel.tooltip(Tooltips.wrap(full));
        }
        if (show == serverNoteShown) return;
        serverNoteShown = show;
        if (show) serverNoteBox.add(serverNoteLabel);
        else serverNoteBox.remove(serverNoteLabel);
    }

    /** + Add: asks the server for a light and remembers which ones were already there. A press the
     *  server never gets (see ClientNet.toServer) waits for nothing. */
    private static void addLight() {
        // Sent first: the server's reply is handled in a later client task, never inside this press.
        if (!net.luminary.network.ClientNet.toServer(new CreateLightC2SPacket())) return;
        awaitCreate(NEAR_PLAYER);   // the light made is an undo step once it arrives
        if (addWaitTicks <= 0) {   // a second press while waiting adds to the same wait
            addKnownIds = new java.util.HashSet<>();
            for (LuminaryLight l : LuminaryModClient.getLights()) addKnownIds.add(l.getId());
            addPending = 0;
        }
        // Every press counts from the selection it was made with.
        addSelectionAtPress = selectedId;
        addMultiAtPress = java.util.Set.copyOf(multiSel.get());
        addPending++;
        addWaitTicks = ADD_WAIT_TICKS;
    }

    private static void stopAddWait() {
        addWaitTicks = 0;
        addPending = 0;
        addKnownIds = null;
        addSelectionAtPress = null;
        addMultiAtPress = null;
    }

    /** Selects the light + Add asked for once the server's copy arrives, as a click on its row
     *  would. With several presses it ends on the newest. */
    private static void selectAddedLight() {
        if (addWaitTicks <= 0) return;
        if (--addWaitTicks == 0 || window == null) {   // refused, or never came back
            stopAddWait();
            return;
        }
        // The user picked another light, or changed the multi-selection, meanwhile: theirs stands.
        if (!java.util.Objects.equals(selectedId, addSelectionAtPress)
                || !java.util.Objects.equals(multiSel.get(), addMultiAtPress)) {
            stopAddWait();
            return;
        }
        // Not under a drag or while a field is being typed in: try again next tick.
        if (draggingInPane() || Focus.current() != null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Vec3 at = mc.player.position();
        LuminaryLight made = null;
        for (LuminaryLight l : LuminaryModClient.getLights()) {   // in the order they arrived
            if (addKnownIds.contains(l.getId())) continue;
            // The server makes it where the player stands, so a new light far off is someone else's.
            if (l.getPosition().distanceToSqr(at) > 16 * 16) continue;
            addKnownIds.add(l.getId());
            addPending--;
            made = l;
        }
        if (made == null) return;
        refreshLists();   // so its row is there to highlight
        multiSel.set(java.util.Set.of(made.getName()));
        selectedName.set(made.getName());
        if (addPending <= 0) {
            stopAddWait();
        } else {   // the next one may move it on from here
            addSelectionAtPress = selectedId;
            addMultiAtPress = java.util.Set.copyOf(multiSel.get());
        }
    }

    private static void refreshAll() {
        lastNames = List.of();
        // Never equal to a real list, so the rows always go in on open: a rebuilt window's list is
        // empty, and a kept one may still hold another world's presets, scenes or groups with one
        // selected, which an empty list now would otherwise leave selected.
        lastScenes = null;
        lastGroups = null;
        lastPresets = null;
        refreshGoboNames();   // names only, no GL upload on open
        refreshLists();
    }

    private static void refreshLists() {
        List<String> names = currentNames();
        if (!names.equals(lastNames)) {
            lastNames = names;
            lightList.setItems(names);
        }
        List<String> scenes = new ArrayList<>();
        for (LuminaryScene s : LuminaryModClient.getScenes()) scenes.add(s.getName());
        scenes.sort(String.CASE_INSENSITIVE_ORDER);
        if (!scenes.equals(lastScenes)) {
            lastScenes = scenes;
            sceneList.setItems(scenes);
            // As with presets: a scene deleted or renamed elsewhere leaves nothing selected, so its
            // buttons grey rather than act on a name that is gone.
            if (!scenes.contains(selectedScene.get())) selectedScene.set("");
            sceneOptions.clear();
            sceneOptions.addAll(scenes);
            // A blend pick whose scene is gone goes back to the first or last scene, or to none.
            if (!scenes.contains(blendA.get())) blendA.set(scenes.isEmpty() ? "" : scenes.get(0));
            if (!scenes.contains(blendB.get())) blendB.set(scenes.isEmpty() ? "" : scenes.get(scenes.size() - 1));
        }
        TreeSet<String> groups = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (LuminaryLight l : LuminaryModClient.getLights()) {
            if (l.getGroup() != null && !l.getGroup().isEmpty()) groups.add(l.getGroup());
        }
        List<String> groupNames = new ArrayList<>(groups);
        if (!groupNames.equals(lastGroups)) {
            lastGroups = groupNames;
            groupList.setItems(groupNames);
            // A group renamed from here: its row stays picked under the new name once that shows.
            if (renamedGroupTo != null && (System.currentTimeMillis() > renamedGroupUntil
                    || !selectedGroup.get().equals(renamedGroupFrom))) {
                renamedGroupTo = null;
            }
            if (renamedGroupTo != null) {
                for (String g : groupNames) {
                    if (!g.equalsIgnoreCase(renamedGroupTo)) continue;
                    renamedGroupTo = null;
                    selectedGroup.set(g);
                    break;
                }
            }
            if (!groupNames.contains(selectedGroup.get())) selectedGroup.set("");
        }
        List<String> presets = new ArrayList<>();
        for (LightPreset preset : LuminaryModClient.getPresets()) presets.add(preset.name);
        presets.sort(String.CASE_INSENSITIVE_ORDER);
        if (!presets.equals(lastPresets)) {
            lastPresets = presets;
            presetList.setItems(presets);
            // The list keeps a selected name whose row has gone, so drop it here: a deleted
            // preset, or a list reloaded without it, leaves nothing selected and Apply greyed.
            if (!presets.contains(selectedPreset.get())) selectedPreset.set("");
        }
        refreshPlayerOptions();
    }

    private static List<String> currentNames() {
        String filter = filterField.get().trim().toLowerCase(Locale.ROOT);
        List<String> names = new ArrayList<>();
        for (LuminaryLight l : LuminaryModClient.getLights()) {
            if (filter.isEmpty() || l.getName().toLowerCase(Locale.ROOT).contains(filter)) {
                names.add(l.getName());
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    private static void syncGlobals() {
        loading = true;
        qualityName.set(QUALITIES.get(ShadowSettings.getQuality().ordinal()));
        ambient.set(LuminaryModClient.getAmbientOverride());
        globalGlassTint.set(ShadowSettings.getGlassTint());
        visualiser.set(WireframeRenderer.isEnabled());
        ppExposure.set(LuminaryModClient.getPpExposureBias());
        ppSaturation.set(LuminaryModClient.getPpSaturation());
        ppContrast.set(LuminaryModClient.getPpContrast());
        ppBloom.set(LuminaryModClient.getPpBloom());
        loading = false;
    }

    private static void select(String name) {
        flushUndo();
        for (LuminaryLight l : LuminaryModClient.getLights()) {
            if (l.getName().equals(name)) {
                selectedId = l.getId();
                syncStates(l);
                break;
            }
        }
        updatePresetSave();
    }

    private static void syncStates(LuminaryLight l) {
        boolean sameLight = l.getId().equals(syncedId) && !forceFields;
        syncedId = l.getId();
        loading = true;
        nameField.set(l.getName());
        groupField.set(l.getGroup() == null ? "" : l.getGroup());
        // The base settings, not this tick's frame of a flicker, pulse or timeline, and never over a
        // value the user is dragging or typing on the same light, unless that value was refused.
        if (!(sameLight && editing(color))) color.set(colorOf(l));
        if (!(sameLight && editing(brightness))) brightness.set(l.getBaseBrightness());
        radius.set(l.getRadius());
        glassTint.set(l.getGlassTint());
        typeName.set(TYPES.get(l.getType().ordinal()));
        persistent.set(l.isPersistent());
        syncAimFrom(l.getDirection());
        angle.set(l.getAngle());
        innerAngle.set(l.getInnerAngle());
        hardness.set(l.getHardness());
        falloffName.set(FALLOFFS.get(l.getFalloffMethod().ordinal()));
        falloffExp.set(l.getFalloffExponent());
        shadowModeName.set(SHADOW_MODES.get(l.getShadowMode().ordinal()));
        shadowRange.set(l.getShadowBlockRange());
        softDim.set(l.isBlockShadows());
        brightR.set(l.getBrightR());
        brightG.set(l.getBrightG());
        brightB.set(l.getBrightB());
        surfaceMul.set(l.getSurfaceMul());
        fogMul.set(l.getFogMul());
        absoluteMul.set(l.getAbsoluteMul());
        areaWidth.set(l.getWidth());
        areaHeight.set(l.getHeight());
        roll.set(l.getRoll());
        net.luminary.light.LightFx fx = l.getFx();
        flareOn.set(fx.flare());
        flareScale.set(fx.flareScale());
        flareLength.set(fx.flareLength());
        flareWidth.set(fx.flareWidth());
        flareRays.set((float) fx.flareRays());
        dustOn.set(fx.dust());
        dustDensity.set(fx.dustDensity());
        dustSize.set(fx.dustSize());
        sssOn.set(fx.sss());
        sssAmount.set(fx.sssAmount());
        cameraRel.set(l.isCameraRelative());
        locked.set(l.isLocked());
        notesField.set(l.getNotes() == null ? "" : l.getNotes());
        Vec3 pos = l.getPosition();
        posXF.set((float) pos.x);
        posYF.set((float) pos.y);
        posZF.set((float) pos.z);
        soloState.set(l.getId().equals(LuminaryModClient.getSoloedId()));
        String goboName = l.getGoboName();
        // A gobo saved in the designer or received from the server since the list was filled: list
        // it now (names only, no GL), or the box would show None.
        if (goboName != null && !goboName.isEmpty() && !goboOptions.contains(goboName)) refreshGoboNames();
        if (goboName != null && !goboName.isEmpty() && goboOptions.contains(goboName)) {
            goboState.set(goboName);
        } else {
            int idx = Math.max(0, Math.min(l.getGoboIndex() + 1, GOBO_BUILTINS.size() - 1));
            goboState.set(GOBO_BUILTINS.get(idx));
        }
        seedSpread.set(l.getSeedSpread());
        rangeRings.set(LuminaryModClient.isRangeRingsOn(l.getId()));
        coneViz.set(LuminaryModClient.isConeVizOn(l.getId()));
        LuminaryLight.FalloffProfile fp = l.getFalloff();
        waveformName.set(WAVEFORMS.get(fp.getWaveformType().ordinal()));
        phaseOffset.set(fp.getPhaseOffset());
        easeName.set(EASES.get(fp.getEaseCurve().ordinal()));
        String anim = describeAnim(l);
        // The amounts are staged for the Flicker/Pulse buttons: the periodic resync leaves them
        // alone unless the light's animation itself changed.
        if (!keepStagedAnim || !anim.equals(animStatus.get())) syncAnimSliders(fp);
        animStatus.set(anim);
        if (l.getAttachedEntityId() != null) {
            attachStatus.set(l.getAttachedEntityNetId() != -1
                    ? "Attached (entity in range)" : "Attached (entity not loaded)");
            attachOffX.set((float) l.getAttachOffset().x);
            attachOffY.set((float) l.getAttachOffset().y);
            attachOffZ.set((float) l.getAttachOffset().z);
            attachLocal.set(l.isAttachLocalOffset());
            attachModeState.set(ATTACH_MODES.get(l.getAttachRot().ordinal()));
            attachYawOff.set(l.getAttachYawOff());
            attachPitchOff.set(l.getAttachPitchOff());
        } else {
            attachStatus.set("Not attached");
            attachOffX.set(0f); attachOffY.set(0f); attachOffZ.set(0f);
            attachLocal.set(false);
            attachModeState.set(ATTACH_MODES.get(0));
            attachYawOff.set(0f);
            attachPitchOff.set(0f);
        }
        loading = false;
        updateLinkStatus();
    }

    /** One line for the Anim tab: the animation the light carries, as the server last sent it. */
    private static String describeAnim(LuminaryLight l) {
        if (l.getAnimSequence() != null && l.isAnimSeqPlaying()) return "Animation: timeline playing";
        LuminaryLight.FalloffProfile fp = l.getFalloff();
        return switch (fp.getMode()) {
            case FLICKER -> String.format(Locale.ROOT, "Animation: flicker %.2f", fp.getAmplitude());
            case PULSE -> String.format(Locale.ROOT, "Animation: pulse %.2f every %s, %s",
                    fp.getAmplitude(), Plural.of(fp.getPeriodTicks(), "tick"),
                    WAVEFORMS.get(fp.getWaveformType().ordinal()).toLowerCase(Locale.ROOT));
            case TRIGGERED -> "Animation: fading";
            default -> "Animation: none";
        };
    }

    /** Commands and other players change animations too, so the status line follows the
     *  light on the regular refresh instead of only on selection. */
    private static void refreshAnimStatus() {
        LuminaryLight light = selected();
        String s = light == null ? "Animation: none" : describeAnim(light);
        if (s.equals(animStatus.get())) return;
        animStatus.set(s);
        if (light != null) {
            boolean was = loading;
            loading = true;
            syncAnimSliders(light.getFalloff());
            loading = was;
        }
    }

    /** The sliders show the animation this light actually has, not the last one typed in. */
    private static void syncAnimSliders(LuminaryLight.FalloffProfile fp) {
        switch (fp.getMode()) {
            case FLICKER -> flickerAmt.set(fp.getAmplitude());
            case PULSE -> {
                pulseAmp.set(fp.getAmplitude());
                pulsePeriod.set((float) fp.getPeriodTicks());
            }
            default -> { }
        }
    }

    private static LuminaryLight selected() {
        return selectedId == null ? null : LuminaryModClient.getLight(selectedId);
    }

    /** The timeline window follows this selection. */
    public static UUID selectedLightId() {
        return selectedId;
    }

    /** Gizmo picking selects a light here. */
    public static void setSelectedById(UUID id) {
        if (id == null) {
            selectedId = null;
            syncedId = null;   // the next light selected, this one again included, fills every box
            loading = true;
            selectedName.set("");
            loading = false;
            updatePresetSave();
            return;
        }
        LuminaryLight l = LuminaryModClient.getLight(id);
        if (l != null) selectedName.set(l.getName());   // onChange calls select(name), which sets selectedId
    }

    /**
     * {@code /luminary editor select}, with the editor open or shut, as the Lights list picks lights:
     * "only" selects the light {@code id} as a plain click on its row does, "add" ticks it as well as
     * the rows already ticked and shows it, as a Ctrl-click on an unticked row does, "all" ticks every
     * row the list shows, as the All button does, and "none" clears the selection and every tick. A
     * light this client doesn't have is passed over. False when it has to wait, and ClientActions
     * tries again next tick: a mouse button held in a Luminary window, a gizmo drag or a field with
     * the keyboard would carry its edit over to the newly selected light.
     */
    static boolean selectFromCommand(String how, UUID id) {
        if (commandMustWait()) return false;
        switch (how) {
            case "only", "add" -> {
                LuminaryLight l = id == null ? null : LuminaryModClient.getLight(id);
                if (l == null) return true;
                java.util.Set<String> ticked = new java.util.LinkedHashSet<>();
                if (how.equals("add")) ticked.addAll(multiSel.get());
                ticked.add(l.getName());
                multiSel.set(ticked);
                setSelectedById(id);
            }
            case "all" -> multiSel.set(new java.util.LinkedHashSet<>(currentNames()));
            case "none" -> {
                flushUndo();
                multiSel.set(java.util.Set.of());
                clearSelection();
            }
            default -> { }
        }
        return true;
    }

    /**
     * {@code /luminary editor layout}: switches the layout as {@link #setHorizontal} does, the editor
     * left open or shut and the mouse where it was. False when it has to wait, and ClientActions tries
     * again next tick: with the editor open in the other layout, the rebuild would cut off a mouse
     * button held in a Luminary window, a gizmo drag or a field with the keyboard.
     */
    static boolean layoutFromCommand(boolean horizontal) {
        if (horizontal != layoutWide.get() && isOpen() && commandMustWait()) return false;
        setHorizontal(horizontal);
        return true;
    }

    /** True while a command's change to the editor waits: a mouse button is held in a Luminary
     *  window, the gizmo is being dragged or a field has the keyboard. */
    private static boolean commandMustWait() {
        return buttonHeldInPane() || Focus.current() != null || gizmoEditOpen
                || net.luminary.render.LuminaryGizmo.isDragging();
    }

    /** How many rows of the Lights list are ticked, for {@code /luminary editor select}. */
    static int tickedCount() {
        return multiSel.get().size();
    }

    /** The gobo designer applies its saved pattern to this light. */
    static LuminaryLight selectedLight() {
        return selected();
    }

    // ---- undo: one entry per burst of edits (a slider drag collapses into one) ----

    private static UndoStack.PropsSnapshot pendingBefore;
    /** Whether an edit in the open burst set the brightness or the colour; only then does its undo
     *  step put them back. */
    private static boolean pendingBrightnessEdited, pendingColorEdited;
    private static UndoStack.PosSnapshot pendingPos;
    private static int quietTicks;
    private static boolean prevZ, prevY;
    /** Z or Y is down and the key callback saw it go down, with or without Ctrl. */
    private static boolean sawZ, sawY;
    /** Z or Y went down as an undo or redo the editor took, and hasn't been let go since. */
    private static boolean takenZ, takenY;
    /** Ctrl+Z (true) and Ctrl+Y (false) presses the key callback saw since the last tick, in order. */
    private static final java.util.ArrayDeque<Boolean> historyPresses = new java.util.ArrayDeque<>();
    /** What the last history step did (see pushUndo). */
    private static int stepResult;
    /** STEP_STALE: a redo whose values were changed since its undo (see RedoGuard). */
    private static final int STEP_GONE = 0, STEP_APPLIED = 1, STEP_LOCKED = 2, STEP_STALE = 3;
    /** While set, history entries only report what they would do. */
    private static boolean probingHistory;
    private static boolean resyncNextTick;
    /** The light whose new offset is on its way from the server, for two seconds at most (see awaitOffset). */
    private static UUID offsetWait;
    private static boolean offsetWaitLocal;
    private static int offsetWaitTicks;
    /** True while a resync puts the light's own values back over refused ones, or follows an undo,
     *  redo or paste: syncStates then sets the brightness and colour even while the user is
     *  dragging or typing in their controls. A number box that has the keyboard keeps its text until
     *  it lets go: then it shows the value, or applies what was typed in it. */
    private static boolean forceFields;
    /** Set when the Ambient box holds a value the world won't keep; put right on the next tick. */
    private static boolean ambientResyncNextTick;
    /** Set when a Global or Players tab box holds NaN or infinity: the next tick puts every box there
     *  back to the value in use. */
    private static boolean globalsResyncNextTick;
    /** Ticks left before the Global, Players and Groups tabs follow the values in use again. A local
     *  edit sets it, so the echo of a value just sent, or one a command set a moment before it, can't
     *  pull a slider back under the user. */
    private static int followHoldTicks;
    private static final int FOLLOW_HOLD_TICKS = 20;
    /** The Global values the Players tab's sliders were last seeded from, while the picked player has
     *  no override; null otherwise. */
    private static float[] seededGlobal;
    /** The Global tab's Visualiser box, and the key name its tooltip shows. */
    private static Component visualiserBox;
    private static String visualiserKeyShown;
    private static boolean keepStagedAnim;
    private static long lastLockToastMs;
    private static Dialog editorDialog;

    /** Applies one mutation to the selected light and sends the full snapshot packet, for an edit
     *  that changes neither brightness nor colour. */
    private static void push(Consumer<LuminaryLight> mutation) {
        push(mutation, false, false, false);
    }

    /** {@code lockExempt}: the Locked box and Notes stay editable on a locked light. */
    private static void push(Consumer<LuminaryLight> mutation, boolean lockExempt) {
        push(mutation, lockExempt, false, false);
    }

    /** {@link #push} for the Brightness and Colour controls: the packet says which of the two this
     *  edit sets, so the server takes it even when its copy here was out of date. */
    private static void pushLook(Consumer<LuminaryLight> mutation, boolean brightnessEdited, boolean colorEdited) {
        push(mutation, false, brightnessEdited, colorEdited);
    }

    private static void push(Consumer<LuminaryLight> mutation, boolean lockExempt,
                             boolean brightnessEdited, boolean colorEdited) {
        if (loading) return;
        LuminaryLight light = selected();
        if (light == null) return;
        if (lockExempt ? refuseWithoutPermission() : refuseIfLocked(light)) return;
        if (pendingBefore == null || !pendingBefore.id().equals(light.getId())) {
            flushUndo();
            pendingBefore = UndoStack.PropsSnapshot.of(light);
            pendingBrightnessEdited = false;
            pendingColorEdited = false;
        }
        pendingBrightnessEdited |= brightnessEdited;
        pendingColorEdited |= colorEdited;
        quietTicks = 0;
        mutation.accept(light);
        net.luminary.network.ClientNet.toServer(UndoStack.PropsSnapshot.of(light).toPacket(brightnessEdited, colorEdited));
    }

    /** One FX value from its slider or its box. The box may go past the slider's top, up to LightFx's cap.
     *  NaN and infinity are refused. Whenever the light ends up holding something other than what came in
     *  (under the floor, over the cap, refused, or a locked light) the box shows the light's value again
     *  on the next tick. */
    private static void pushFx(Float v,
                               java.util.function.BiFunction<net.luminary.light.LightFx, Float, net.luminary.light.LightFx> edit,
                               java.util.function.Function<net.luminary.light.LightFx, Float> held) {
        if (loading) return;
        if (v != null && Float.isFinite(v)) push(l -> l.setFx(edit.apply(l.getFx(), v)));
        LuminaryLight light = selected();
        if (light != null && !held.apply(light.getFx()).equals(v)) resyncNextTick = true;
    }

    /** A locked light's fields send nothing (the server would drop it anyway). Says why now and
     *  then, and puts the fields back on the next tick: setting a state from inside its own
     *  change listener would fire the listener again. The timeline window uses it too. */
    /** For the gizmo, as a handle is about to be taken: true, with the reason shown, when the light is
     *  locked or this player may not edit lights, so the drag never starts. */
    public static boolean gizmoRefuses(UUID lightId) {
        LuminaryLight light = lightId == null ? null : LuminaryModClient.getLight(lightId);
        return light != null && refuseIfLocked(light);
    }

    static boolean refuseIfLocked(LuminaryLight light) {
        if (refuseWithoutPermission()) return true;
        if (!light.isLocked()) return false;
        refuse(light.getName() + " is locked");
        return true;
    }

    /** Without operator permission the server drops every edit, so the editor sends none. */
    private static boolean refuseWithoutPermission() {
        if (hasEditPermission()) return false;
        refuse("Editing lights needs operator permission");
        return true;
    }

    private static void refuse(String message) {
        long now = System.currentTimeMillis();
        if (now - lastLockToastMs > 2000) {
            lastLockToastMs = now;
            Toasts.show(message);
        }
        resyncNextTick = true;
    }

    /** Closes the open edit burst (properties, position or a {@link Burst}) into one undo entry on
     *  the editor's own stack. Only one burst is ever open: starting any kind flushes the others
     *  first, except that a gizmo drag holds a property and a position burst together. */
    private static void flushUndo() {
        if (pendingBefore != null) {
            UndoStack.PropsSnapshot before = pendingBefore;
            pendingBefore = null;
            LuminaryLight light = LuminaryModClient.getLight(before.id());
            if (light != null) {
                UndoStack.PropsSnapshot after = UndoStack.PropsSnapshot.of(light);
                if (!after.equals(before)) {
                    // An entry made on a locked light (notes) or one that toggles the lock may
                    // still step on a locked light; the server takes only the notes or the lock.
                    boolean brightnessEdited = pendingBrightnessEdited, colorEdited = pendingColorEdited;
                    pushUndo(before.id(), UndoStack.propsAction(LuminaryPaneEditor::resyncSelection, before, after,
                                    brightnessEdited, colorEdited),
                            before.locked() || after.locked(),
                            () -> UndoStack.propsUnchanged(before, after, brightnessEdited, colorEdited));
                }
            }
        }
        if (pendingPos != null) {
            UndoStack.PosSnapshot before = pendingPos;
            pendingPos = null;
            LuminaryLight light = LuminaryModClient.getLight(before.id());
            if (light != null) {
                UndoStack.PosSnapshot after = UndoStack.PosSnapshot.of(light);
                if (!samePosition(after.pos(), before.pos())) {
                    pushUndo(before.id(), UndoStack.posAction(LuminaryPaneEditor::resyncSelection, before, after), false,
                            () -> UndoStack.posUnchanged(before, after));
                }
            }
        }
        if (pendingStep != null) {
            Burst b = pendingStep;
            pendingStep = null;
            pushStep(b.ids, b.multi, b.clientOnly, b.undo, b.redo, b.guard);
        }
    }

    /** {@link #pushUndo(UUID, UndoStack.Action, boolean, RedoGuard)} with no check before a redo. */
    private static void pushUndo(UUID lightId, UndoStack.Action action, boolean allowWhenLocked) {
        pushUndo(lightId, action, allowWhenLocked, null);
    }

    /** Wraps the entry so a step can tell whether its light still exists or is locked (see
     *  stepHistory). Stepping an older edit onto a locked light would unlock it (the snapshot
     *  carries the old lock state) or move it on this client only, so that is refused unless
     *  {@code allowWhenLocked}. A redo that {@code guard} (may be null) finds changed since the
     *  undo is not made (STEP_STALE). */
    private static void pushUndo(UUID lightId, UndoStack.Action action, boolean allowWhenLocked, RedoGuard guard) {
        undoStack.push(new UndoStack.Action() {
            /** Undoes the wrapped edit, if its light still allows it. */
            public void undo() { step(action::undo, true); }

            /** Redoes the wrapped edit, if its light still allows it. */
            public void redo() { step(action::redo, false); }

            private void step(Runnable apply, boolean undo) {
                LuminaryLight light = LuminaryModClient.getLight(lightId);
                if (light == null) {
                    stepResult = STEP_GONE;
                } else if (light.isLocked() && !allowWhenLocked) {
                    stepResult = STEP_LOCKED;
                    if (!probingHistory) refuseIfLocked(light);
                } else if (!undo && guard != null && !guard.unchanged()) {
                    stepResult = STEP_STALE;
                } else {
                    stepResult = STEP_APPLIED;
                    if (probingHistory) return;
                    if (undo && guard != null) guard.beforeUndo();
                    apply.run();
                }
            }
        });
    }

    /** One key press undoes (or redoes) one edit. Entries for deleted lights are stepped past
     *  together, and that press stops there rather than reaching on to an edit of another light.
     *  An entry refused for a locked light stays where it is. A redo whose values were changed
     *  since its undo (a command, another player) is not made: it would write over the newer
     *  change, so the whole redo history goes, with a notice. */
    private static void stepHistory(boolean undo) {
        boolean skipped = false;
        while (undo ? undoStack.canUndo() : undoStack.canRedo()) {
            if (skipped && peekHistory(undo) != STEP_GONE) return;
            stepHistoryOnce(undo);
            if (stepResult == STEP_APPLIED) return;
            if (stepResult == STEP_LOCKED || stepResult == STEP_STALE) {
                boolean stale = stepResult == STEP_STALE;
                probingHistory = true;
                stepHistoryOnce(!undo);    // put the refused entry back
                probingHistory = false;
                if (stale) {
                    undoStack.clearRedo();
                    Toasts.show("Nothing redone: it was changed after the undo");
                }
                return;
            }
            skipped = true;
        }
    }

    /**
     * What a step's redo checks first: whether what its undo put back is still in place. When it is
     * not, a command, another player or a command block has changed it since the undo, and the redo
     * would write over that newer change.
     */
    private interface RedoGuard {
        /** Called just before the step's undo is made. */
        default void beforeUndo() { }

        /** True when what the undo put back is still there, or the undo has yet to show here. */
        boolean unchanged();
    }

    /** A guard over one value (a Global setting, a group's tint, a player's grade): {@code now} reads
     *  it as it is, {@code before} is what the undo puts back. Until the undo shows here the value it
     *  had when the undo ran passes too. */
    /** Whether scene {@code id} is on as this client last heard; false once it is gone. */
    private static boolean sceneActiveNow(UUID id) {
        LuminaryScene s = sceneById(id);
        return s != null && s.isActive();
    }

    private static RedoGuard valueGuard(java.util.function.Supplier<Object> now, Object before) {
        return new RedoGuard() {
            private boolean undone;
            private Object from;

            public void beforeUndo() {
                undone = true;
                from = now.get();
            }

            public boolean unchanged() {
                Object cur = now.get();
                return sameValue(cur, before) || (undone && sameValue(cur, from));
            }
        };
    }

    /** A guard over the lights in {@code before}, for the facets a light step puts back. */
    private static RedoGuard lightGuard(java.util.Map<UUID, UndoSteps.LightState> before,
                                        java.util.Set<UndoSteps.Facet> facets, boolean brightness, boolean color) {
        java.util.Set<UndoSteps.Facet> kept = java.util.EnumSet.copyOf(facets);
        return new RedoGuard() {
            private java.util.Map<UUID, UndoSteps.LightState> from;

            public void beforeUndo() {
                from = UndoSteps.capture(before.keySet(), kept);
            }

            public boolean unchanged() {
                return UndoSteps.unchangedSince(before, from, kept, brightness, color);
            }
        };
    }

    private static boolean sameValue(Object a, Object b) {
        if (a instanceof float[] x && b instanceof float[] y) {
            if (x.length != y.length) return false;
            for (int i = 0; i < x.length; i++) if (!UndoStack.nearFloat(x[i], y[i])) return false;
            return true;
        }
        return UndoStack.near(a, b);
    }

    /** What the next step would do, leaving the history as it was. */
    private static int peekHistory(boolean undo) {
        probingHistory = true;
        stepHistoryOnce(undo);
        int result = stepResult;
        stepHistoryOnce(!undo);
        probingHistory = false;
        return result;
    }

    private static void stepHistoryOnce(boolean undo) {
        stepResult = STEP_GONE;
        if (undo) undoStack.undo();
        else undoStack.redo();
    }

    // ---- history for everything besides the property and position bursts ----

    /** True while a history step is being made: what it sends is not a new edit, so nothing it does
     *  goes on the history. */
    private static boolean replaying;

    /** An edit still being made that isn't a property or position burst: a run of animation tuning,
     *  rig offsets, bulk or group values, Global values or timeline edits. Edits with the same key
     *  that follow within the quiet spell are part of it: it keeps the first undo and the last redo.
     *  Closed by {@link #flushUndo}. */
    private static final class Burst {
        final String key;
        final List<UUID> ids;
        final boolean multi;
        final boolean clientOnly;
        final Runnable undo;
        Runnable redo;
        /** Taken with {@code undo}, from before the first edit; may be null. */
        final RedoGuard guard;

        Burst(String key, List<UUID> ids, boolean multi, boolean clientOnly, Runnable undo, Runnable redo,
              RedoGuard guard) {
            this.key = key;
            this.ids = ids;
            this.multi = multi;
            this.clientOnly = clientOnly;
            this.undo = undo;
            this.redo = redo;
            this.guard = guard;
        }
    }

    private static Burst pendingStep;

    /**
     * Puts a step that has already been made on the history. {@code ids} are the lights it acts on,
     * the first being the one the edit was made on; empty for a step on no light (a scene, a group, a
     * preset or a Global value). With {@code multi} a step over several lights is refused only when
     * every one of them is locked, and leaves out the locked ones with one notice; otherwise the first
     * light decides, as for a single-light edit. {@code clientOnly} marks a setting of this client,
     * which needs no operator permission. Every step first sends a drag value still waiting, so the
     * server gets the edits in the order they were made.
     */
    private static void pushStep(List<UUID> ids, boolean multi, boolean clientOnly, Runnable undo, Runnable redo) {
        pushStep(ids, multi, clientOnly, undo, redo, null);
    }

    /** {@link #pushStep(List, boolean, boolean, Runnable, Runnable)}, with a redo that {@code guard}
     *  (may be null) finds changed since the undo not made (STEP_STALE). */
    private static void pushStep(List<UUID> ids, boolean multi, boolean clientOnly, Runnable undo, Runnable redo,
                                 RedoGuard guard) {
        if (replaying) return;
        List<UUID> lights = List.copyOf(ids);
        undoStack.push(new UndoStack.Action() {
            /** Undoes the step, if its lights still allow it. */
            public void undo() { step(undo, true); }

            /** Makes the step again, if its lights still allow it and nothing it sets has changed since. */
            public void redo() { step(redo, false); }

            private void step(Runnable apply, boolean undo) {
                if (!undo && guard != null && !guard.unchanged()) {
                    stepResult = STEP_STALE;
                    return;
                }
                stepResult = stepStatus(lights, multi, clientOnly);
                if (stepResult != STEP_APPLIED || probingHistory) return;
                if (!clientOnly) sendThrottled();
                if (undo && guard != null) guard.beforeUndo();
                replaying = true;
                try {
                    apply.run();
                } finally {
                    replaying = false;
                }
            }
        });
    }

    /** What a step on these lights would do now (see pushStep), with the notice it gives unless
     *  the history is only being probed. */
    private static int stepStatus(List<UUID> ids, boolean multi, boolean clientOnly) {
        if (!clientOnly && !hasEditPermission()) {
            if (!probingHistory) refuseWithoutPermission();
            return STEP_LOCKED;
        }
        if (ids.isEmpty()) return STEP_APPLIED;
        if (!multi) {
            LuminaryLight first = LuminaryModClient.getLight(ids.get(0));
            if (first == null) return STEP_GONE;
            if (first.isLocked()) {
                if (!probingHistory) refuseIfLocked(first);
                return STEP_LOCKED;
            }
            return STEP_APPLIED;
        }
        int present = 0, locked = 0;
        for (UUID id : ids) {
            LuminaryLight l = LuminaryModClient.getLight(id);
            if (l == null) continue;
            present++;
            if (l.isLocked()) locked++;
        }
        if (present == 0) return STEP_GONE;
        if (locked == present) {
            if (!probingHistory) refuse(present == 1 ? "That light is locked" : "Every light in that step is locked");
            return STEP_LOCKED;
        }
        if (locked > 0 && !probingHistory) Toasts.show(Plural.of(locked, "locked light") + " skipped");
        return STEP_APPLIED;
    }

    /** Opens (or adds to) the burst with this key. {@code undo} is asked for only when the burst is
     *  new, so it takes the state from before the first edit; call this before the edit goes out. */
    private static void openBurst(String key, List<UUID> ids, boolean multi, boolean clientOnly,
                                  java.util.function.Supplier<Runnable> undo, Runnable redo) {
        openBurst(key, ids, multi, clientOnly, undo, redo, () -> null);
    }

    /** {@link #openBurst(String, List, boolean, boolean, java.util.function.Supplier, Runnable)} with a
     *  check before a redo (see RedoGuard), asked for with {@code undo}. */
    private static void openBurst(String key, List<UUID> ids, boolean multi, boolean clientOnly,
                                  java.util.function.Supplier<Runnable> undo, Runnable redo,
                                  java.util.function.Supplier<RedoGuard> guard) {
        if (replaying) return;
        if (pendingStep == null || !pendingStep.key.equals(key)) {
            flushUndo();
            pendingStep = new Burst(key, List.copyOf(ids), multi, clientOnly, undo.get(), redo, guard.get());
        } else {
            pendingStep.redo = redo;
        }
        quietTicks = 0;
    }

    /** {@link #openBurst} for a run of edits on lights: its undo puts the facets given back as the
     *  lights were before the first edit (see restoreOf), and its redo first checks they are still as
     *  the undo left them. */
    private static void openLightBurst(String key, List<UUID> ids, boolean multi,
                                       java.util.Set<UndoSteps.Facet> facets, boolean brightness, boolean color,
                                       boolean mirror, java.util.Set<UndoSteps.RigPart> rigParts, Runnable redo) {
        boolean fresh = !replaying && (pendingStep == null || !pendingStep.key.equals(key));
        java.util.Map<UUID, UndoSteps.LightState> before = fresh ? UndoSteps.capture(ids, facets) : null;
        openBurst(key, ids, multi, false,
                () -> restoreOf(before, facets, brightness, color, mirror, rigParts),
                redo, () -> lightGuard(before, facets, brightness, color));
    }

    private static final java.util.Set<UndoSteps.RigPart> NO_RIG_PARTS = java.util.EnumSet.noneOf(UndoSteps.RigPart.class);

    /** The lights' state before an edit, for the facets it changes. Any edit still open is closed
     *  first, so it goes on the history before this one. */
    private static java.util.Map<UUID, UndoSteps.LightState> stateBefore(java.util.Collection<UUID> ids,
                                                                         java.util.Set<UndoSteps.Facet> facets) {
        if (!replaying) flushUndo();
        return UndoSteps.capture(ids, facets);
    }

    /** A step that puts the lights in {@code before} back on undo and runs {@code redo} to make the
     *  edit again. {@code brightness} and {@code color} say whether the properties put back include
     *  those two. */
    private static void pushLightStep(java.util.Map<UUID, UndoSteps.LightState> before,
                                      java.util.Set<UndoSteps.Facet> facets, boolean brightness, boolean color,
                                      boolean multi, Runnable redo) {
        pushLightStep(before, facets, brightness, color, multi, java.util.EnumSet.noneOf(UndoSteps.RigPart.class), redo);
    }

    /** {@link #pushLightStep(java.util.Map, java.util.Set, boolean, boolean, boolean, Runnable)} whose
     *  undo always sends the rig parts in {@code rigParts}, the ones the edit changed (see
     *  UndoSteps.RigPart). A redo first checks the lights are still as the undo left them. */
    private static void pushLightStep(java.util.Map<UUID, UndoSteps.LightState> before,
                                      java.util.Set<UndoSteps.Facet> facets, boolean brightness, boolean color,
                                      boolean multi, java.util.Set<UndoSteps.RigPart> rigParts, Runnable redo) {
        if (replaying || before.isEmpty()) return;
        pushStep(new ArrayList<>(before.keySet()), multi, false,
                restoreOf(before, facets, brightness, color, false, rigParts), redo,
                lightGuard(before, facets, brightness, color));
    }

    /** The undo of an edit that did not go across to linked partners (see UndoSteps.restore). */
    private static Runnable restoreOf(java.util.Map<UUID, UndoSteps.LightState> before,
                                      java.util.Set<UndoSteps.Facet> facets, boolean brightness, boolean color) {
        return restoreOf(before, facets, brightness, color, false, java.util.EnumSet.noneOf(UndoSteps.RigPart.class));
    }

    /** {@code mirror}: the edit sent the properties of each light, which the server passed on to its
     *  linked partner, so the undo does the same. {@code rigParts}: the rig parts always sent. */
    private static Runnable restoreOf(java.util.Map<UUID, UndoSteps.LightState> before,
                                      java.util.Set<UndoSteps.Facet> facets, boolean brightness, boolean color,
                                      boolean mirror, java.util.Set<UndoSteps.RigPart> rigParts) {
        List<UndoSteps.LightState> states = List.copyOf(before.values());
        java.util.Set<UndoSteps.Facet> kept = java.util.EnumSet.copyOf(facets);
        java.util.Set<UndoSteps.RigPart> parts = java.util.EnumSet.noneOf(UndoSteps.RigPart.class);
        parts.addAll(rigParts);
        return () -> {
            UndoSteps.restore(states, kept, brightness, color, mirror, parts, LuminaryPaneEditor::sendCommand,
                    LuminaryPaneEditor::resyncSelection);
            for (UndoSteps.LightState s : states) {
                if (s.rig() != null && s.rig().attached() != null) awaitOffset(s.id(), s.rig().local());
            }
        };
    }

    /** Runs {@code withName} with the light's name as it is now, for a redo that runs a command on
     *  it; nothing when the light is gone or locked. */
    private static void withName(UUID id, Consumer<String> withName) {
        LuminaryLight light = LuminaryModClient.getLight(id);
        if (light != null && !light.isLocked()) withName.accept(light.getName());
    }

    /** {@link #withName} for a command a locked light allows (scene membership). */
    private static void withAnyName(UUID id, Consumer<String> withName) {
        LuminaryLight light = LuminaryModClient.getLight(id);
        if (light != null) withName.accept(light.getName());
    }

    /** The light and the light it is linked to, which takes its animation and properties too. */
    private static List<UUID> withPartner(LuminaryLight light) {
        UUID partner = light.getLinkedLightId();
        return partner == null || LuminaryModClient.getLight(partner) == null
                ? List.of(light.getId()) : List.of(light.getId(), partner);
    }

    private static final java.util.Set<UndoSteps.Facet> PROPS_ANIM =
            java.util.EnumSet.of(UndoSteps.Facet.PROPS, UndoSteps.Facet.ANIMATION);

    /** A command run on the selected light that changes its level and animation (fades, flicker,
     *  pulse, stop): undo puts both back, redo runs the command again. */
    private static void animCommandStep(LuminaryLight light, String action, String tail) {
        UUID id = light.getId();
        java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(withPartner(light), PROPS_ANIM);
        cmd("luminary light " + action + " " + light.getName() + tail);
        pushLightStep(before, PROPS_ANIM, true, false, false,
                () -> withName(id, n -> sendCommand("luminary light " + action + " " + n + tail)));
    }

    /** The lights of a scene or group as this client has them now, for a step over all of them. */
    private static List<UUID> sceneMembers(UUID sceneId) {
        LuminaryScene s = sceneById(sceneId);
        return s == null ? List.of() : List.copyOf(s.getLightIds());
    }

    /** Ignoring case, as the server's group commands match a group and the Groups list folds its rows.
     *  Only this dimension's lights: the client has no others. */
    private static List<UUID> groupMembers(String group) {
        List<UUID> ids = new ArrayList<>();
        for (LuminaryLight l : LuminaryModClient.getLights()) {
            if (group.equalsIgnoreCase(l.getGroup())) ids.add(l.getId());
        }
        return ids;
    }

    private static LuminaryScene sceneById(UUID id) {
        if (id == null) return null;
        for (LuminaryScene s : LuminaryModClient.getScenes()) if (s.getId().equals(id)) return s;
        return null;
    }

    private static LuminaryScene sceneByName(String name) {
        for (LuminaryScene s : LuminaryModClient.getScenes()) if (s.getName().equals(name)) return s;
        return null;
    }

    /** Runs {@code withName} with the scene's name as it is now; nothing when the scene is gone. */
    private static void withScene(UUID id, Consumer<String> withName) {
        LuminaryScene s = sceneById(id);
        if (s != null) withName.accept(s.getName());
    }

    /** A step on no light whose undo and redo are commands; each runs only when it isn't null. */
    private static void commandStep(String undo, String redo) {
        pushStep(List.of(), false, false,
                () -> { if (undo != null) sendCommand(undo); },
                () -> { if (redo != null) sendCommand(redo); });
    }

    // ---- create and delete ----

    /** A light the editor asked the server to make, or lights it asked it to delete, waiting for
     *  this client's copy to show the change. Only then does the step go on the history, so it
     *  holds the light's id; a change that never shows in time (refused) records nothing. */
    private static final class StructureWait {
        final boolean create;
        /** create: the lights there were before; delete: the lights asked to go. */
        final java.util.Set<UUID> ids;
        final java.util.function.Predicate<LuminaryLight> accepts;
        int expected;
        int ticks = STRUCTURE_WAIT_TICKS;

        StructureWait(boolean create, java.util.Set<UUID> ids, java.util.function.Predicate<LuminaryLight> accepts, int expected) {
            this.create = create;
            this.ids = ids;
            this.accepts = accepts;
            this.expected = expected;
        }
    }

    private static final int STRUCTURE_WAIT_TICKS = 40;
    private static final List<StructureWait> structureWaits = new ArrayList<>();

    /** After a create was sent: the next new light {@code accepts} takes is the one it made. */
    private static void awaitCreate(java.util.function.Predicate<LuminaryLight> accepts) {
        if (replaying) return;
        // An edit still open goes on the history first, so the create, pushed once the light
        // shows, is above it and undone first.
        flushUndo();
        for (StructureWait w : structureWaits) {
            if (w.create && w.accepts == accepts) {
                w.expected++;
                w.ticks = STRUCTURE_WAIT_TICKS;
                return;
            }
        }
        java.util.Set<UUID> known = new java.util.HashSet<>();
        for (LuminaryLight l : LuminaryModClient.getLights()) known.add(l.getId());
        structureWaits.add(new StructureWait(true, known, accepts, 1));
    }

    /**
     * The server has replaced this client's whole light list, as on joining or changing level. The
     * creates and the + Add still waiting counted their new lights against the old list, so a light
     * that is new in this one, such as one of the new level's near where the player arrives, isn't one
     * they made. They stop waiting: no undo step is pushed and nothing is selected for them.
     */
    public static void lightsReplaced() {
        structureWaits.removeIf(w -> w.create);
        stopAddWait();
    }

    /** After a delete was sent for these lights. */
    private static void awaitDelete(java.util.Collection<UUID> ids) {
        if (replaying || ids.isEmpty()) return;
        flushUndo();
        structureWaits.add(new StructureWait(false, new java.util.LinkedHashSet<>(ids), l -> true, ids.size()));
    }

    /** A new light made near the player: + Add and + Proj make it where the player stands. */
    private static final java.util.function.Predicate<LuminaryLight> NEAR_PLAYER = l -> {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && (l.isCameraRelative() || l.getPosition().distanceToSqr(mc.player.position()) <= 16 * 16);
    };

    /** A copy of {@code source}: the same type, in the same place. */
    private static java.util.function.Predicate<LuminaryLight> copyOf(LuminaryLight source) {
        UUID sourceId = source.getId();
        Vec3 at = source.getPosition();
        LuminaryLight.Type type = source.getType();
        return l -> !l.getId().equals(sourceId) && l.getType() == type && l.getPosition().distanceToSqr(at) <= 1;
    }

    /** Every tick, the editor shown or not: binds the creates and deletes this client's copy now shows. */
    private static void followStructureWaits() {
        if (structureWaits.isEmpty()) return;
        for (java.util.Iterator<StructureWait> it = structureWaits.iterator(); it.hasNext(); ) {
            StructureWait w = it.next();
            if (w.create) {
                for (LuminaryLight l : LuminaryModClient.getLights()) {   // in the order they arrived
                    if (w.expected <= 0) break;
                    if (w.ids.contains(l.getId())) continue;
                    w.ids.add(l.getId());   // another player's light is seen once, and then known
                    if (!w.accepts.test(l)) continue;
                    w.expected--;
                    // Bound here, so no other wait (a second Copy of the same light) takes it too.
                    for (StructureWait other : structureWaits) if (other != w && other.create) other.ids.add(l.getId());
                    pushCreateStep(l.getId());
                }
                if (w.expected <= 0 || --w.ticks <= 0) it.remove();
            } else {
                boolean allGone = true;
                for (UUID id : w.ids) allGone &= LuminaryModClient.getLight(id) == null;
                if (allGone || --w.ticks <= 0) {
                    List<UUID> gone = new ArrayList<>();
                    for (UUID id : w.ids) if (LuminaryModClient.getLight(id) == null) gone.add(id);
                    if (!gone.isEmpty()) pushDeleteStep(gone);
                    it.remove();
                }
            }
        }
    }

    /** While a create or delete waits to show, an undo or redo key press waits too, so the step it
     *  is waiting for can't be passed over. */
    private static boolean structureWaitPending() {
        return !structureWaits.isEmpty();
    }

    /** A light or scene that an undo or redo brought back or took away, until this client's copy
     *  shows it or STRUCTURE_WAIT_TICKS pass. It pushes no step: it only holds the next undo or
     *  redo, which would otherwise read the copy from before it and pass its own step over. */
    private static final class ReplayWait {
        final java.util.function.BooleanSupplier shown;
        int ticks = STRUCTURE_WAIT_TICKS;

        ReplayWait(java.util.function.BooleanSupplier shown) {
            this.shown = shown;
        }
    }

    private static final List<ReplayWait> replayWaits = new ArrayList<>();

    private static void awaitReplay(java.util.function.BooleanSupplier shown) {
        if (!probingHistory) replayWaits.add(new ReplayWait(shown));
    }

    private static void followReplayWaits() {
        replayWaits.removeIf(w -> w.shown.getAsBoolean() || --w.ticks <= 0);
    }

    /** True while an undo or redo must wait: a create or delete from the editor not yet on the
     *  history, or one a step sent not yet shown here. */
    private static boolean historyWaitPending() {
        return structureWaitPending() || !sceneWaits.isEmpty() || !replayWaits.isEmpty();
    }

    /** Undo (true) and redo (false) from a server action that arrived while a step had to wait;
     *  the tick runs them in order once nothing waits, with the editor shown or not. */
    private static final java.util.ArrayDeque<Boolean> queuedHistorySteps = new java.util.ArrayDeque<>();

    private static void runQueuedHistorySteps() {
        boolean stepped = false;
        while (!queuedHistorySteps.isEmpty() && !historyWaitPending()) {
            boolean undo = queuedHistorySteps.poll();
            flushAndStep(undo);
            stepped = true;
        }
        if (stepped) resyncSelection();
    }

    /** A light made from the editor: undo deletes it, redo restores it with the same id. */
    private static void pushCreateStep(UUID id) {
        pushStructureStep(List.of(id), true);
    }

    /** Lights deleted from the editor: undo restores them with the same id, redo deletes them again. */
    private static void pushDeleteStep(List<UUID> ids) {
        pushStructureStep(ids, false);
    }

    /** Delete works on a locked light, so a lock never refuses these. A step whose lights are all
     *  where it would put them already is passed over. */
    private static void pushStructureStep(List<UUID> ids, boolean create) {
        if (replaying) return;
        List<UUID> lights = List.copyOf(ids);
        undoStack.push(new UndoStack.Action() {
            /** Takes a made light away again, or brings deleted ones back. */
            public void undo() { step(!create); }

            /** Brings a made light back, or deletes the lights again. */
            public void redo() { step(create); }

            private void step(boolean restore) {
                if (!hasEditPermission()) {
                    if (!probingHistory) refuseWithoutPermission();
                    stepResult = STEP_LOCKED;
                    return;
                }
                List<UUID> todo = new ArrayList<>();
                for (UUID id : lights) {
                    boolean present = LuminaryModClient.getLight(id) != null;
                    if (present != restore) todo.add(id);
                }
                // Lights come back in the reverse of the order they were deleted in. Of a linked pair
                // deleted together, only the first to go still held the link, so it must come back
                // last, when its partner is back and free to take the link again.
                if (restore) java.util.Collections.reverse(todo);
                stepResult = todo.isEmpty() ? STEP_GONE : STEP_APPLIED;
                if (todo.isEmpty() || probingHistory) return;
                sendThrottled();
                replaying = true;
                try {
                    for (UUID id : todo) sendCommand((restore ? "luminary light restore " : "luminary light delete ") + id);
                } finally {
                    replaying = false;
                }
                // The next undo or redo waits until the lights are back or gone here.
                awaitReplay(() -> {
                    for (UUID id : todo) if ((LuminaryModClient.getLight(id) != null) != restore) return false;
                    return true;
                });
            }
        });
    }

    /** A scene made from the editor (Create, Copy), waiting for its row: undo deletes it, redo brings
     *  it back with the same id through the scene trash. */
    private static final class SceneWait {
        final java.util.Set<UUID> known;
        final String name;   // null: any new scene
        int ticks = STRUCTURE_WAIT_TICKS;

        SceneWait(java.util.Set<UUID> known, String name) {
            this.known = known;
            this.name = name;
        }
    }

    private static final List<SceneWait> sceneWaits = new ArrayList<>();

    private static void awaitScene(String name) {
        if (replaying) return;
        flushUndo();   // an edit still open goes on the history below the scene made
        java.util.Set<UUID> known = new java.util.HashSet<>();
        for (LuminaryScene s : LuminaryModClient.getScenes()) known.add(s.getId());
        sceneWaits.add(new SceneWait(known, name));
    }

    private static void followSceneWaits() {
        if (sceneWaits.isEmpty()) return;
        for (java.util.Iterator<SceneWait> it = sceneWaits.iterator(); it.hasNext(); ) {
            SceneWait w = it.next();
            LuminaryScene made = null;
            for (LuminaryScene s : LuminaryModClient.getScenes()) {
                if (w.known.contains(s.getId())) continue;
                if (w.name == null || s.getName().equalsIgnoreCase(w.name)) {
                    made = s;
                    break;
                }
            }
            if (made != null) {
                UUID id = made.getId();
                pushStep(List.of(), false, false,
                        () -> deleteSceneStep(id), () -> restoreSceneStep(id));
                it.remove();
            } else if (--w.ticks <= 0) {
                it.remove();
            }
        }
    }

    /** A step that deletes the scene: the next undo or redo waits until it is gone here. */
    private static void deleteSceneStep(UUID id) {
        withScene(id, n -> {
            sendCommand("luminary scene delete " + n);
            awaitReplay(() -> sceneById(id) == null);
        });
    }

    /** A step that brings the scene back from the scene trash with the same id: the next undo or
     *  redo waits until it is back here. */
    private static void restoreSceneStep(UUID id) {
        if (sceneById(id) != null) return;
        sendCommand("luminary scene restore " + id);
        awaitReplay(() -> sceneById(id) != null);
    }

    // ---- gizmo ----

    /** True while a gizmo drag is one open property and position burst: the quiet spell doesn't
     *  close it, its release does. */
    private static boolean gizmoEditOpen;
    private static UndoStack.PropsSnapshot armedProps;
    private static UndoStack.PosSnapshot armedPos;

    /** From the gizmo each tick before it acts while no handle is held: the light as it is, in case
     *  this tick starts a drag. */
    public static void armGizmoEdit(UUID lightId) {
        LuminaryLight light = lightId == null ? null : LuminaryModClient.getLight(lightId);
        armedProps = light == null ? null : UndoStack.PropsSnapshot.of(light);
        armedPos = light == null ? null : UndoStack.PosSnapshot.of(light);
    }

    /** From the gizmo when a handle drag starts: the drag is one undo step, from the light as it was
     *  just before it. */
    public static void beginGizmoEdit() {
        if (armedProps == null || replaying) return;
        flushUndo();
        pendingBefore = armedProps;
        pendingBrightnessEdited = false;
        pendingColorEdited = false;
        pendingPos = armedPos;
        gizmoEditOpen = true;
        quietTicks = 0;
    }

    /** From the gizmo when a handle drag ends, by release, the grab key or the gizmo dropping it. */
    public static void endGizmoEdit() {
        if (!gizmoEditOpen) return;
        gizmoEditOpen = false;
        flushUndo();
    }

    /** The light a gizmo drag still going on is moving; null when there is no such drag. */
    private static UUID openGizmoLight() {
        if (!gizmoEditOpen) return null;
        if (pendingPos != null) return pendingPos.id();
        if (pendingBefore != null) return pendingBefore.id();
        return armedProps == null ? null : armedProps.id();
    }

    /** After something closed a gizmo drag's step while the drag goes on (a history step, the editor
     *  closing): the rest of the drag is a step of its own, from the light as it is now. Without it
     *  the drag's end would push nothing, and the part undone would stay to be redone over it. */
    private static void rearmGizmoEdit(UUID lightId) {
        if (lightId == null || !gizmoEditOpen || replaying) return;
        LuminaryLight light = LuminaryModClient.getLight(lightId);
        if (light == null) return;
        pendingBefore = UndoStack.PropsSnapshot.of(light);
        pendingBrightnessEdited = false;
        pendingColorEdited = false;
        pendingPos = UndoStack.PosSnapshot.of(light);
        quietTicks = 0;
    }

    /** Closes the edit still open and makes one history step (see stepHistory). A gizmo drag going
     *  on carries on as a new step from where the step left the light. */
    private static void flushAndStep(boolean undo) {
        UUID gizmoLight = openGizmoLight();
        flushUndo();
        stepHistory(undo);
        rearmGizmoEdit(gizmoLight);
    }

    // ---- timeline ----

    /**
     * From the timeline window, after it sent a light's timeline: {@code before} is the timeline the
     * server had before this send (null for none) and whether it was playing, {@code after} what was
     * sent. With {@code merge}, edits to the same light's timeline within the quiet spell are one step;
     * Play and Stop are a step of their own.
     */
    static void recordSeqEdit(UUID id, LuminaryLight.AnimSequence before, boolean wasPlaying,
                              LuminaryLight.AnimSequence after, boolean playing, boolean merge) {
        if (replaying || id == null) return;
        LuminaryLight.AnimSequence b = UndoSteps.copy(before), a = UndoSteps.copy(after);
        Runnable undo = () -> LuminaryPaneTimeline.applySeqFromHistory(id, b, wasPlaying);
        Runnable redo = () -> LuminaryPaneTimeline.applySeqFromHistory(id, a, playing);
        if (merge) {
            openBurst("timeline:" + id, List.of(id), false, false, () -> undo, redo, () -> timelineGuard(id, b, wasPlaying));
        } else {
            flushUndo();
            pushStep(List.of(id), false, false, undo, redo, timelineGuard(id, b, wasPlaying));
        }
    }

    /** A redo of a timeline step checks the light's keys are still the ones its undo put back. */
    private static RedoGuard timelineGuard(UUID id, LuminaryLight.AnimSequence before, boolean wasPlaying) {
        java.util.Set<UndoSteps.Facet> f = java.util.EnumSet.of(UndoSteps.Facet.TIMELINE);
        UndoSteps.LightState state = new UndoSteps.LightState(id, null, null, null,
                new UndoSteps.SeqState(before, wasPlaying), -1, "", null, null, null);
        return lightGuard(java.util.Map.of(id, state), f, false, false);
    }

    // ---- gobo ----

    /** Sends a gobo for the light as one undo step. The Projector Gobo box and the gobo designer use it. */
    static void sendGobo(UUID id, int index, String name) {
        java.util.Set<UndoSteps.Facet> f = java.util.EnumSet.of(UndoSteps.Facet.GOBO);
        java.util.Map<UUID, UndoSteps.LightState> before = stateBefore(List.of(id), f);
        SetGoboC2SPacket packet = new SetGoboC2SPacket(id, index, name);
        net.luminary.network.ClientNet.toServer(packet);
        pushLightStep(before, f, false, false, false, () -> net.luminary.network.ClientNet.toServer(packet));
    }

    /** The position fields hold floats, so a burst that ends where it started can still differ
     *  from the stored double in the last digits. That is no visible change. */
    private static boolean samePosition(Vec3 a, Vec3 b) {
        return (float) a.x == (float) b.x && (float) a.y == (float) b.y && (float) a.z == (float) b.z;
    }

    /** A drag on a Pane window held still for a moment is still one drag, so the burst stays open
     *  while it lasts. Only while Pane owns the mouse: holding the button to dig must not count.
     *  The timeline waits for it too before following outside changes. */
    static boolean draggingInPane() {
        return heldInPane(GLFW.GLFW_MOUSE_BUTTON_LEFT);
    }

    /**
     * True while the user is changing {@code s}: typing in one of its number fields, or holding a
     * mouse button in a Luminary window, which is how a slider, colour or field drag goes.
     */
    private static boolean editing(State<?> s) {
        return buttonHeldInPane() || fieldFocused(s);
    }

    /** True while one of {@code s}'s number fields has the keyboard. */
    private static boolean fieldFocused(State<?> s) {
        Component focused = Focus.current();
        if (focused == null) return false;
        java.util.List<Component> fields = fieldsOf.get(s);
        if (fields == null) return false;
        for (Component f : fields) if (f == focused) return true;
        return false;
    }

    /** A Global, Players or Groups control was just changed here: those tabs wait a moment before
     *  following the values in use again. */
    private static void holdFollow() {
        followHoldTicks = FOLLOW_HOLD_TICKS;
    }

    /**
     * The Global tab follows the values in use: Ambient and the post-processing sliders as the server
     * last sent them (a command, another operator, an undo), and Glass Tint and Shadow Quality as this
     * client has them. Runs every tick, but not during a mouse drag in a Luminary window, nor over a
     * box being typed in, nor for a moment after a local edit (see holdFollow).
     */
    private static void followGlobals() {
        if (buttonHeldInPane()) return;
        loading = true;
        try {
            followValue(ambient, LuminaryModClient.getAmbientOverride());
            followValue(ppExposure, LuminaryModClient.getPpExposureBias());
            followValue(ppSaturation, LuminaryModClient.getPpSaturation());
            followValue(ppContrast, LuminaryModClient.getPpContrast());
            followValue(ppBloom, LuminaryModClient.getPpBloom());
            followValue(globalGlassTint, ShadowSettings.getGlassTint());
            String quality = QUALITIES.get(ShadowSettings.getQuality().ordinal());
            if (!quality.equals(qualityName.get())) qualityName.set(quality);
        } finally {
            loading = false;
        }
    }

    private static void followValue(State<Float> state, float value) {
        Float shown = state.get();
        if (shown != null && shown == value) return;
        if (fieldFocused(state)) return;
        state.set(value);
    }

    /** While the picked player has no override the Players tab shows the Global grade, so it follows
     *  a Global change as the Global tab does. */
    private static void followPlayersGlobal() {
        if (seededGlobal == null || lastAppliedPlayerPp != null || buttonHeldInPane()) return;
        float[] now = {LuminaryModClient.getPpExposureBias(), LuminaryModClient.getPpSaturation(),
                LuminaryModClient.getPpContrast(), LuminaryModClient.getPpBloom()};
        if (java.util.Arrays.equals(now, seededGlobal)) return;
        if (fieldFocused(plExposure) || fieldFocused(plSaturation) || fieldFocused(plContrast) || fieldFocused(plBloom)) return;
        syncPlayerPpSliders();
    }

    /** Any of the three buttons: a number field scrubs with the right or middle button too. */
    private static boolean buttonHeldInPane() {
        return heldInPane(GLFW.GLFW_MOUSE_BUTTON_LEFT) || heldInPane(GLFW.GLFW_MOUSE_BUTTON_RIGHT)
                || heldInPane(GLFW.GLFW_MOUSE_BUTTON_MIDDLE);
    }

    private static boolean heldInPane(int button) {
        if (!PaneOverlay.wantsMouse()) return false;
        //? if <1.21.9 {
        long handle = Minecraft.getInstance().getWindow().getWindow();
        //?} else {
        /*long handle = Minecraft.getInstance().getWindow().handle();
        *///?}
        return GLFW.glfwGetMouseButton(handle, button) == GLFW.GLFW_PRESS;
    }

    private static boolean sameKey(KeyMapping a, KeyMapping b) {
        if (a == null || b == null) return false;
        InputConstants.Key ka = net.luminary.config.RobustKeybind.boundKey(a);
        InputConstants.Key kb = net.luminary.config.RobustKeybind.boundKey(b);
        return ka.getType() == kb.getType() && ka.getValue() == kb.getValue();
    }

    /** Every key press, from KeyboardHandlerMixin; true stops the press there. The tick samples
     *  key state 20 times a second, so a quick tap could come and go between two samples.
     *
     *  With the editor or the timeline up, Ctrl+Z and Ctrl+Y are undo and redo and nothing else. While it can be
     *  clicked the press stops here, so a bind on Z or Y can't act on it too: otherwise an editor key
     *  on Z or Y would shut the editor on Ctrl+Z or Ctrl+Y (Pane's toggle on Z leaves a press with
     *  Ctrl held alone itself while Pane's cursor is out). With the editor out of reach the press carries on to other mods, but no
     *  Luminary bind on the bare key takes it, apart from Grab and the free-mouse key put on that key,
     *  which are used then, often with Ctrl held to sprint (see RobustKeybind). The free-mouse key
     *  still leaves it to an editor key, or the timeline key with edit permission, on the same key,
     *  so then nothing acts on it (see FreeMouseKey). With the editor shut it's an ordinary key
     *  press. Escape is handled in {@link #escapePressed}. */
    public static boolean onKeyPress(int key, int action, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) return escapePressed(action);
        boolean isZ = key == GLFW.GLFW_KEY_Z;
        if (!isZ && key != GLFW.GLFW_KEY_Y) return false;
        if (action != GLFW.GLFW_REPEAT) {   // a new press or a release starts over
            if (isZ) takenZ = false;
            else takenY = false;
        }
        if (isZ) sawZ = action != GLFW.GLFW_RELEASE;
        else sawY = action != GLFW.GLFW_RELEASE;
        if (action == GLFW.GLFW_RELEASE) return false;
        // A held key the editor took stays the editor's, also when Ctrl is let go first (the key
        // keeps repeating without it) or the editor shuts mid-hold.
        if (action == GLFW.GLFW_REPEAT && (isZ ? takenZ : takenY) && Minecraft.getInstance().screen == null) {
            net.luminary.config.RobustKeybind.claim(key, true);
            return true;
        }
        if (Minecraft.getInstance().screen != null || !historyChord(modifiers)) return false;
        if (!historyWindowShown()) return false;
        boolean inReach = editorInReach();
        net.luminary.config.RobustKeybind.claim(key, inReach);
        if (!inReach) return false;
        if (action == GLFW.GLFW_PRESS) historyPresses.add(isZ);   // repeats stop here too, but step nothing
        if (isZ) takenZ = true;
        else takenY = true;
        return true;
    }

    /** Escape closes the editor as the editor key does, as it closes a game screen, whoever has the
     *  mouse: the edit still open is saved and the mouse goes back to the game. An open dialog, or a
     *  focused field while the pointer is Pane's, gets Escape first (Pane closes or unfocuses those;
     *  while the game has the mouse Pane passes a focused field's keys on), then an open list or menu,
     *  then the editor with the windows opened from it. With only the timeline up, it closes the
     *  timeline as its key does. While a Luminary window is up Escape never reaches the game, so it
     *  doesn't open the Game Menu over it (KeyboardHandlerEscapeMixin covers a press Pane passes on). */
    private static boolean escapePressed(int action) {
        if (action == GLFW.GLFW_RELEASE) return false;
        if (action == GLFW.GLFW_REPEAT) return tookEscape && Minecraft.getInstance().screen == null;
        tookEscape = false;
        // F3+Escape pauses without the menu, and the game marks F3 as used so letting go of it
        // doesn't toggle the debug screen. Taking that press would skip both, so it is left to the game.
        if (Minecraft.getInstance().screen != null || debugModifierDown()) return false;
        boolean editor = isOpen();
        boolean timeline = LuminaryPaneTimeline.isShown();
        if (!editor && !timeline) return false;
        if (PaneOverlay.wantsKeyboard()) {
            // Pane unfocuses the field or closes the dialog with this press. Its repeats stop here,
            // or a held Escape would go on to open the Game Menu over the window.
            tookEscape = true;
            return false;
        }
        // While F1 hides the windows with the HUD and Pane leaves them out of input, a list left open
        // in one is out of sight too, so this press closes the editor at once; hide() closes the list.
        if (net.ethrocky.pane.core.Popups.current() != null && !PaneOverlay.hiddenWithHud()) net.ethrocky.pane.core.Popups.close();
        else if (editor) hide();
        else LuminaryPaneTimeline.toggle();   // shown, so this closes it as the timeline key does
        tookEscape = true;
        return true;
    }

    /** The last Escape press closed something, so its repeats don't open the Game Menu. */
    private static boolean tookEscape;

    /** From KeyboardHandlerEscapeMixin, for a press neither {@link #onKeyPress} nor Pane stopped. An
     *  Escape press with the editor or the timeline up and no game screen open means a widget kept
     *  the keyboard but did nothing with Escape (a dropdown with no options left, a field disabled
     *  while focused). It lets go of the keyboard and the press stops there, so the Game Menu never
     *  opens over the window; the next Escape closes the window. F3+Escape stays the game's.
     *  @return true to stop the press */
    public static boolean escapeLeftOver(int key, int action) {
        if (key != GLFW.GLFW_KEY_ESCAPE || action == GLFW.GLFW_RELEASE) return false;
        if (Minecraft.getInstance().screen != null || debugModifierDown()) return false;
        if (!isOpen() && !LuminaryPaneTimeline.isShown()) return false;
        if (action != GLFW.GLFW_REPEAT) net.ethrocky.pane.core.Focus.clear();
        tookEscape = true;
        return true;
    }

    /** The debug modifier: F3, which can be rebound from 1.21.11. */
    private static boolean debugModifierDown() {
//? if <1.21.11 {
        return keyDown(GLFW.GLFW_KEY_F3);
//?} else {
        /*KeyMapping modifier = Minecraft.getInstance().options.keyDebugModifier;
        InputConstants.Key bound = net.luminary.config.RobustKeybind.boundKey(modifier);
        return modifier.isDown() || (bound.getType() == InputConstants.Type.KEYSYM
                && bound.getValue() != GLFW.GLFW_KEY_UNKNOWN && keyDown(bound.getValue()));   // unbound: GLFW logs an error
*///?}
    }

    /** The editor or the timeline is up and takes clicks: undo and redo work in either. Pane's
     *  pointer counts, not its cursor flag: the flag is off whenever the game tried to take the mouse
     *  back, which it can't while its window is in the background, and Pane's own toggle key flips it.
     *  Not while F1 hides the windows with the HUD and Pane leaves them out of input: Ctrl+Z and Ctrl+Y
     *  go to the game then, so nothing is undone out of sight. */
    private static boolean editorInReach() {
        return historyWindowShown() && PaneOverlay.pointerActive() && !PaneOverlay.hiddenWithHud();
    }

    /** The editor's window or the timeline's is shown: the windows Ctrl+Z and Ctrl+Y work in. */
    private static boolean historyWindowShown() {
        return (window != null && PaneOverlay.hasWindow(window)) || LuminaryPaneTimeline.isShown();
    }

    /** Ctrl without Alt. The press's modifier bits come from the system's keyboard state, which
     *  misses a Ctrl that an input tool posts to the window, so GLFW's own key state counts too.
     *  Alt is refused because on Windows AltGr reports as Ctrl+Alt, and AltGr+Z types a letter on
     *  some layouts. */
    private static boolean historyChord(int modifiers) {
        boolean ctrl = (modifiers & GLFW.GLFW_MOD_CONTROL) != 0
                || keyDown(GLFW.GLFW_KEY_LEFT_CONTROL) || keyDown(GLFW.GLFW_KEY_RIGHT_CONTROL);
        boolean alt = (modifiers & GLFW.GLFW_MOD_ALT) != 0
                || keyDown(GLFW.GLFW_KEY_LEFT_ALT) || keyDown(GLFW.GLFW_KEY_RIGHT_ALT);
        return ctrl && !alt;
    }

    private static boolean keyDown(int key) {
        //? if <1.21.9 {
        return InputConstants.isKeyDown(Minecraft.getInstance().getWindow().getWindow(), key);
        //?} else {
        /*return InputConstants.isKeyDown(Minecraft.getInstance().getWindow(), key);
        *///?}
    }

    /** True when a press of {@code key} now is the editor's undo or redo: Z or Y with Ctrl held and
     *  no Alt, no game screen open, and the editor in reach, as {@link #onKeyPress} takes it.
     *  RobustKeybind asks when a press begins, so no Luminary bind on Z or Y acts on an undo or
     *  redo, also when another mod stopped the press before onKeyPress saw it and only
     *  {@link #pollUndoKeys} catches it. */
    private static boolean historyKeyNow(InputConstants.Key key) {
        if (key.getType() != InputConstants.Type.KEYSYM) return false;
        int code = key.getValue();
        if (code != GLFW.GLFW_KEY_Z && code != GLFW.GLFW_KEY_Y) return false;
        return Minecraft.getInstance().screen == null && historyChord(0) && editorInReach();
    }

    /** Ctrl+Z / Ctrl+Y while the editor or the timeline is in reach: one step per press. */
    private static void pollUndoKeys() {
        java.util.List<Boolean> presses = new java.util.ArrayList<>(historyPresses);
        historyPresses.clear();
        boolean wasZ = prevZ, wasY = prevY;
        followHistoryKeys();
        if (Minecraft.getInstance().screen != null) return;
        // The poll only covers a press the callback never saw (another mod cancelled keyPress
        // first). One it saw was already taken or turned down there, often still held here. And
        // only while the editor holds the mouse itself: a mod that frees the cursor for its own
        // editor (Axiom) keeps Ctrl+Z for its own undo.
        // A press is Z or Y going down while Ctrl is held, as onKeyPress takes it: Ctrl pressed
        // while Z or Y is already down is not one.
        boolean poll = editorInReach() && PaneOverlay.cursorActive() && historyChord(0);
        if (poll && prevZ && !wasZ && !sawZ) presses.add(true);
        if (poll && prevY && !wasY && !sawY) presses.add(false);
        // A create or delete not yet shown here isn't on the history yet: the presses wait for it
        // (at most STRUCTURE_WAIT_TICKS), or they would step past it. So do the presses after a
        // step that brought lights or a scene back or took them away, until that shows here.
        boolean stepped = false;
        for (int i = 0; i < presses.size(); i++) {   // in the order they were pressed
            if (historyWaitPending()) {
                historyPresses.addAll(presses.subList(i, presses.size()));
                break;
            }
            flushAndStep(presses.get(i));   // an edit still open is closed first, so it is undone, or clears the redo
            stepped = true;
        }
        if (stepped) resyncSelection();
    }

    /** The poll's key memory follows Z and Y every tick, with or without Ctrl, so a key already
     *  held when the editor opens or comes into reach isn't a new press (Ctrl+Y opening an editor
     *  bound to Y), nor is a held Y that Ctrl is pressed with later (the plain press went to a bind on Y). */
    private static void followHistoryKeys() {
        prevZ = keyDown(GLFW.GLFW_KEY_Z);
        prevY = keyDown(GLFW.GLFW_KEY_Y);
    }

    /** After an undo, redo or paste: every control takes what the light now has, one the user is
     *  dragging or typing in included, since the change was made over it, so the old value typed
     *  again afterwards is taken. A number box that has the keyboard keeps its text until it lets go,
     *  as Pane's boxes do: then it shows the new value, or applies what was typed in it. */
    private static void resyncSelection() {
        LuminaryLight light = selected();
        if (light != null) syncStatesOver(light);
    }

    /** {@link #syncStates}, setting the brightness and colour even while the user is in their controls. */
    private static void syncStatesOver(LuminaryLight light) {
        boolean was = forceFields;
        forceFields = true;
        try {
            syncStates(light);
        } finally {
            forceFields = was;
        }
    }

    /** Commands and other players change lights while the editor shows them: pull the selected
     *  light's current values, or drop the selection if the light is gone. */
    private static void resyncSelected() {
        if (selectedId == null) return;
        LuminaryLight light = LuminaryModClient.getLight(selectedId);
        if (light == null) {
            clearSelection();
            return;
        }
        if (!light.getName().equals(selectedName.get())) {
            loading = true;
            selectedName.set(light.getName());   // renamed by command: keep its row highlighted
            loading = false;
        }
        keepStagedAnim = true;
        syncStates(light);
        keepStagedAnim = false;
    }

    /** A name is refused, and the field goes back to the light's own, when it isn't one a command
     *  argument can take or another light has it in any case: commands find a light by name, so
     *  either would leave the editor's buttons acting on the wrong light or on none. */
    private static void pushName() {
        String name = nameField.get().trim();
        if (name.isEmpty()) {
            resyncNextTick = true;
            return;
        }
        LuminaryLight light = selected();
        if (light == null || refuseIfLocked(light)) return;
        if (!name.equals(light.getName())) {
            String problem = nameProblem(light.getId(), name);
            if (problem != null) {
                refuse(problem);
                return;
            }
        }
        push(l -> l.setName(name));
        loading = true;
        selectedName.set(name);     // keep the row highlighted under its new name
        loading = false;
        refreshLists();
    }

    /** Why the light {@code self} can't be called {@code name}, or null when it can. Its own name in
     *  another case is allowed. Undo uses it too, before putting an old name back. */
    static String nameProblem(UUID self, String name) {
        String problem = net.luminary.light.LightNames.problem(name);
        if (problem != null) return problem;
        for (LuminaryLight other : LuminaryModClient.getLights()) {
            if (!other.getId().equals(self) && other.getName().equalsIgnoreCase(name)) {
                return "A light named '" + name + "' already exists.";
            }
        }
        return null;
    }

    /** Group (Enter applies): empty clears it, and a name a command argument can't take is refused
     *  with the field going back to the light's group. */
    private static void pushGroup() {
        String g = groupField.get().trim();
        // Empty or "none" takes the light out of its group, as setgroup <light> none does.
        boolean none = g.isEmpty() || net.luminary.light.LightNames.meansNoGroup(g);
        String problem = none ? null : net.luminary.light.LightNames.problem(g);
        if (problem != null) {
            if (selected() != null) refuse(problem);
            return;
        }
        push(l -> l.setGroup(none ? null : g));
    }

    private static void deleteSelected() {
        LuminaryLight light = selected();
        if (light == null) return;
        String name = light.getName();
        editorDialog = Dialog.confirm("Delete '" + name + "'?", "Ctrl+Z brings it back.", () -> {
            deleteLights(List.of(name));
            clearSelection();
        });
    }

    /** Deletes the named lights; once this client's copy shows them gone they are one undo step,
     *  which brings them back with the same ids and settings. */
    private static void deleteLights(java.util.Collection<String> names) {
        deleteLights(names, true);
    }

    /** As {@link #deleteLights(java.util.Collection)}; with {@code undoable} false no undo step is
     *  made, for a delete of more lights than the server's trash keeps. */
    private static void deleteLights(java.util.Collection<String> names, boolean undoable) {
        List<UUID> ids = new ArrayList<>();
        for (String name : names) {
            for (LuminaryLight l : LuminaryModClient.getLights()) {
                if (l.getName().equals(name)) ids.add(l.getId());
            }
            cmd("luminary light delete " + name);
        }
        if (undoable && ids.size() <= net.luminary.light.LightManager.TRASH_SIZE) awaitDelete(ids);
    }

    /** Copy and Duplicate: the copy, once it shows here, is an undo step of its own. */
    private static void copyLight(String name) {
        LuminaryLight source = null;
        for (LuminaryLight l : LuminaryModClient.getLights()) if (l.getName().equals(name)) source = l;
        cmd("luminary light copy " + name);
        if (source != null) awaitCreate(copyOf(source));
    }

    private static void clearSelection() {
        selectedId = null;
        syncedId = null;   // the next light selected, this one again included, fills every box
        loading = true;
        selectedName.set("");
        loading = false;
        clearFields();
        updatePresetSave();
    }

    /** Back to the blank defaults, so a deleted light's values don't linger in the fields. */
    private static void clearFields() {
        loading = true;
        nameField.set("");
        groupField.set("");
        notesField.set("");
        color.set(0xFFFFFF);
        brightness.set(1f);
        radius.set(16f);
        glassTint.set(1f);
        typeName.set(TYPES.get(0));
        persistent.set(false);
        yaw.set(0f);
        pitch.set(90f);
        angle.set(45f);
        innerAngle.set(0f);
        hardness.set(0.5f);
        falloffName.set(FALLOFFS.get(0));
        falloffExp.set(1.5f);
        shadowModeName.set(SHADOW_MODES.get(0));
        shadowRange.set(16f);
        softDim.set(false);
        brightR.set(1f);
        brightG.set(1f);
        brightB.set(1f);
        surfaceMul.set(1f);
        fogMul.set(1f);
        absoluteMul.set(0f);
        areaWidth.set(1f);
        areaHeight.set(1f);
        roll.set(0f);
        flareOn.set(false);
        flareScale.set(1f);
        flareLength.set(1f);
        flareWidth.set(1f);
        flareRays.set(6f);
        dustOn.set(false);
        dustDensity.set(1f);
        dustSize.set(1f);
        sssOn.set(false);
        sssAmount.set(1f);
        cameraRel.set(false);
        locked.set(false);
        posXF.set(0f);
        posYF.set(0f);
        posZF.set(0f);
        soloState.set(false);
        goboState.set(GOBO_BUILTINS.get(0));
        seedSpread.set(0f);
        rangeRings.set(false);
        coneViz.set(false);
        animStatus.set("Animation: none");
        attachStatus.set("Not attached");
        attachOffX.set(0f);
        attachOffY.set(0f);
        attachOffZ.set(0f);
        attachLocal.set(false);
        attachModeState.set(ATTACH_MODES.get(0));
        attachYawOff.set(0f);
        attachPitchOff.set(0f);
        linkStatus.set("Not linked");
        loading = false;
    }

    /** The light's base colour, as the colour pickers show it. */
    private static int colorOf(LuminaryLight l) {
        int r = Math.round(Math.max(0f, Math.min(1f, l.getBaseR())) * 255);
        int g = Math.round(Math.max(0f, Math.min(1f, l.getBaseG())) * 255);
        int b = Math.round(Math.max(0f, Math.min(1f, l.getBaseB())) * 255);
        return (r << 16) | (g << 8) | b;
    }
}
