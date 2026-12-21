package net.luminary.render;

//? if fabric && <26.1 {
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
//?}
import net.luminary.LuminaryModClient;
import net.luminary.config.LuminaryConfig;
import net.luminary.light.LuminaryLight;
import net.luminary.network.packets.UpdateLightDimensionsC2SPacket;
import net.luminary.network.packets.UpdateLightDirectionC2SPacket;
import net.luminary.network.packets.UpdateLightPositionC2SPacket;
import net.minecraft.client.Minecraft;
//? if <26.1 {
import net.minecraft.client.renderer.MultiBufferSource;
//?}
//? if <1.21.11 {
import net.minecraft.client.renderer.RenderType;
//?}
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import org.lwjgl.glfw.GLFW;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The in-world handles for the selected light, shown while the visualiser is on. Aim at a handle with
 * the crosshair and press the grab key, or click it while a UI holds the cursor, then drag; a second
 * press or the release drops it. The light moves on this client at once and the new value goes to the
 * server every third tick of a drag and once more when it ends. A left click in the world while the
 * cursor is locked selects the light nearest the crosshair. Client thread only.
 */
public class LuminaryGizmo {

    /** What the handles edit. TRANSLATE: three axis arrows and a centre dot that drags in the view
     *  plane. ROTATE: three rings that turn a spot's or a panel's aim (point lights skip it). SCALE:
     *  a point light's range, a spot's cone and range, or a panel's width, height and range. */
    public enum GizmoMode { TRANSLATE, ROTATE, SCALE }

    private static final float  AXIS_LENGTH   = 1.2f;
    private static final float  ARROW_HEAD    = 0.18f;
    private static final float  ARROW_SPREAD  = 0.08f;
//? if >=1.21.11 {

    /*// 1.21.11's LINES vertex format carries a per-vertex line width; must be written on every vertex.
    private static final float  LINE_WIDTH    = 2.5f;
*///?}
    private static final double PICK_RADIUS   = 0.25;
    private static final double DOT_PICK_RADIUS = 0.15;
    private static final float  DOT_SIZE      = 0.13f;
    private static final int    SEND_INTERVAL = 2;

    private static final float  RING_RADIUS   = 1.0f;
    private static final float  RING_PICK_TOL = 0.22f;
    private static final int    RING_SEGMENTS = 48;

    private static final Vec3[] AXES = {
            new Vec3(1, 0, 0),
            new Vec3(0, 1, 0),
            new Vec3(0, 0, 1)
    };

    // In-plane tangent pairs for each ring axis (X, Y, Z)
    private static final Vec3[][] RING_TANGENTS = {
            { new Vec3(0, 1, 0), new Vec3(0, 0, 1) },
            { new Vec3(1, 0, 0), new Vec3(0, 0, 1) },
            { new Vec3(1, 0, 0), new Vec3(0, 1, 0) },
    };

    private static Supplier<UUID> selectedIdSupplier;
    private static Consumer<UUID> selectedIdSetter;
    private static GizmoMode mode = GizmoMode.TRANSLATE;

    private static boolean prevLeftPressed = false;

    private static int    hoveredAxis      = -1;
    private static int    dragAxis         = -1;
    private static double dragStartS;
    private static Vec3  dragStartLightPos;
    private static int    sendCooldown     = 0;

    private static boolean hoveredDot          = false;
    private static boolean draggingDot         = false;
    private static Vec3   dotDragPlaneNormal  = null;
    private static Vec3   dotDragStartPos     = null;
    private static Vec3   dotDragOffset       = Vec3.ZERO;

    private static int    hoveredRing       = -1;
    private static int    dragRing          = -1;
    private static Vec3  dragStartDir;
    private static double prevRingAngle;
    private static double totalRingRotation;
    private static int    dirSendCooldown   = 0;

    private static final double SCALE_PICK_RADIUS = 0.20;
    private static final float  SCALE_HANDLE_SIZE = 0.10f;
    private static final float  SCALE_MIN_HALF    = 0.10f;
    private static int    hoveredScale      = -1;  // 0=U+,1=U-,2=V+,3=V-
    private static int    dragScale         = -1;
    private static int    scaleSendCooldown = 0;

    /** The current mode, TRANSLATE at start. On a point light ROTATE drops back to TRANSLATE on the
     *  next tick, since a point light has no aim. */
    public static GizmoMode getMode() { return mode; }

    /** Sets the gizmo mode, as cycling it with its key does. Null is ignored. A cycle asked for before
     *  it and not yet run is dropped, so the mode set here is the one the gizmo ends on. */
    public static void setMode(GizmoMode m) {
        if (m == null) return;
        mode = m;
        cycleRequested = 0;
    }

    /** How many cycles {@link #cycleMode} asked for since the last tick; the next tick moves the mode on
     *  that many times, each as a press of the mode key. */
    private static int cycleRequested;

    /** {@code /luminary gizmo cycle}: on the next tick the mode moves on as a press of the mode key
     *  moves it, with a line on the action bar naming the mode. Unlike the key, it also moves on with
     *  the visualiser off or no light selected, where ROTATE is not skipped. Two before a tick move it
     *  on twice. The count stays at 6 or under: six cycles end where they began with or without
     *  ROTATE, so a seventh counts as a first. */
    public static void cycleMode() { cycleRequested = cycleRequested >= 6 ? cycleRequested - 5 : cycleRequested + 1; }

    /** True while a handle is being dragged, by the grab key or the mouse. */
    public static boolean isDragging() { return dragActive(); }

    /** A cycle with no light to show the mode on: rotate stays in, and the line names the mode. */
    private static void cycleWithNoLight() {
        mode = nextMode(mode, true);
        feedback("Gizmo: " + mode.name().toLowerCase(java.util.Locale.ROOT));
    }

    /** The mode after {@code m} in the cycle: translate, rotate (only when {@code rotates}), scale. */
    private static GizmoMode nextMode(GizmoMode m, boolean rotates) {
        if (m == GizmoMode.TRANSLATE) return rotates ? GizmoMode.ROTATE : GizmoMode.SCALE;
        if (m == GizmoMode.ROTATE) return GizmoMode.SCALE;
        return GizmoMode.TRANSLATE;
    }

    /** Ties the gizmo to the editor's selection: {@code getter} gives the selected light's id, or null
     *  for none, and {@code setter} is called when a click in the world picks a light. The gizmo does
     *  nothing until this has run. Call once at client start. */
    public static void init(Supplier<UUID> getter, Consumer<UUID> setter) {
        selectedIdSupplier = getter;
        selectedIdSetter   = setter;
    }

    /** Hooks the handle drawing into the world render on Fabric before 26.1. On NeoForge and on 26.x
     *  the drawing is called from elsewhere, so this does nothing there. Call once at client start. */
    public static void register() {
//? if fabric && <26.1 {
        WorldRenderEvents.AFTER_ENTITIES.register(LuminaryGizmo::render);
//?}
        // 26.x: DebugGizmosMixin calls emitGizmos directly, so there is nothing to register.
    }

    private static net.luminary.config.RobustKeybind grabBind, modeBind;
    private static boolean grabPressed, modePressed;

    // ---- mouse-driven gizmo (a UI holds the cursor, so aim comes from the pointer) ----

    /** True while some overlay owns the cursor; set by the UI layer so this class needs no
     *  dependency on it. When false the gizmo aims with the crosshair and drags with the grab key. */
    private static java.util.function.BooleanSupplier pointerModeSupplier = () -> false;
    private static boolean pointerStart, pointerStop;
    /** Per-tick drag triggers: the grab key toggles, a pointer press starts and a release ends. */
    private static boolean startPressed, stopPressed;

    /** Tells the gizmo how to know whether a UI holds the cursor. While {@code supplier} says true the
     *  handles aim down the mouse pointer and take clicks through {@link #onPointerClick}. Null means
     *  never, so the crosshair and the grab key are always used. */
    public static void setPointerModeSupplier(java.util.function.BooleanSupplier supplier) {
        pointerModeSupplier = supplier != null ? supplier : () -> false;
    }

    /** Any handle currently under the pointer (hover is refreshed every tick from the ray). */
    private static boolean handleHovered() {
        return hoveredDot || hoveredAxis >= 0 || hoveredRing >= 0 || hoveredScale >= 0;
    }

    private static boolean dragActive() {
        return draggingDot || dragAxis >= 0 || dragRing >= 0 || dragScale >= 0;
    }

    /**
     * A world click while a UI holds the cursor. Press on a handle begins a drag and is swallowed
     * (so it neither punches nor relocks the cursor); release ends a live drag. Clicks on empty
     * space are declined, so they still relock and hand control back to the game.
     *
     * @return true when the gizmo claims the click.
     */
    public static boolean onPointerClick(int button, int action) {
        if (button != 0 || !WireframeRenderer.isEnabled()) return false;
        if (action != 0) {
            if (dragActive() || !handleHovered()) return dragActive();
            pointerStart = true;
            return true;
        }
        if (dragActive()) {
            pointerStop = true;
            return true;
        }
        return false;
    }

    /** The UI holding the cursor is closing: a pointer drag ends on the next tick, where it sends
     *  its final position, and a press that hasn't started a drag yet is dropped. Once the mouse
     *  is back with the game the release would never reach here, and a click can't end it. */
    public static void endPointerDrag() {
        pointerStart = false;
        if (pointerDrag && dragActive()) pointerStop = true;
    }

    /** The last drag start came from a pointer press, not the grab key. A grab-key drag goes on
     *  with the crosshair when the UI closes. */
    private static boolean pointerDrag;

    /** Ray through the mouse cursor, built from the camera basis and the projection the game is
     *  actually using. Cursor coordinates live in window space (Window.getWidth), while the
     *  projection's aspect comes from the framebuffer, and on a scaled display those differ. */
    private static Vec3 pointerDir(Minecraft client, Vec3 forward) {
        var window = client.getWindow();
        int w = window.getScreenWidth(), h = window.getScreenHeight();
        int fbW = window.getWidth(), fbH = window.getHeight();
        if (w <= 0 || h <= 0 || fbW <= 0 || fbH <= 0) return forward;
        Vec3 right = forward.cross(new Vec3(0, 1, 0));
        if (right.lengthSqr() < 1e-6) return forward;   // looking straight up or down
        right = right.normalize();
        Vec3 up = right.cross(forward).normalize();

//? if >=26.4 {
        /*double ndcX = (2.0 * client.mouseHandler.getScaledXPos(window) / window.getGuiScaledWidth()) - 1.0;
        double ndcY = 1.0 - (2.0 * client.mouseHandler.getScaledYPos(window) / window.getGuiScaledHeight());
*///?} else {
        double ndcX = (2.0 * client.mouseHandler.xpos() / w) - 1.0;
        double ndcY = 1.0 - (2.0 * client.mouseHandler.ypos() / h);
//?}
        double tanY = Math.tan(Math.toRadians(effectiveFov(client)) * 0.5);
        double tanX = tanY * ((double) fbW / fbH);
        return forward.add(right.scale(ndcX * tanX))
                      .add(up.scale(ndcY * tanY))
                      .normalize();
    }

    /** The FOV actually rendered with, including Dynamic FOV effects; falls back to the raw
     *  option if the accessor is unavailable. (1.21.1 getFov returns double.) */
    private static double effectiveFov(Minecraft client) {
//? if <26.1 {
        try {
            return ((net.luminary.mixin.GameRendererFovAccessor) client.gameRenderer)
                    .luminary$getFov(client.gameRenderer.getMainCamera(), 1.0f, true);
        } catch (Throwable ignored) {
            return client.options.fov().get();
        }
//?} else {
        /*return client.options.fov().get();
*///?}
    }

    /** Runs the gizmo for one client tick: reads the grab and mode keys, refreshes which handle is
     *  hovered, moves the dragged handle and sends the change to the server. Call once per client tick
     *  on the client thread. With the visualiser off it only drains the keys and drops any drag.
     *  <p>
     *  A handle drag, from the press that takes the handle to the one that lets it go, is one step on
     *  the editor's undo history, from the light as it was just before. */
    public static void tick() {
        boolean wasDragging = dragActive();
        if (!wasDragging && WireframeRenderer.isEnabled()) {   // with the visualiser off no drag starts
            UUID selected = selectedIdSupplier == null ? null : selectedIdSupplier.get();
            net.luminary.ui.LuminaryPaneEditor.armGizmoEdit(selected);
        }
        tickHandles();
        boolean dragging = dragActive();
        if (!wasDragging && dragging) net.luminary.ui.LuminaryPaneEditor.beginGizmoEdit();
        else if (wasDragging && !dragging) net.luminary.ui.LuminaryPaneEditor.endGizmoEdit();
    }

    /** The gizmo's own work for the tick, as {@link #tick} describes it. */
    private static void tickHandles() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) return;

        // Drain the gizmo keys every tick, even with the visualiser off or a text field
        // holding the keyboard. Otherwise the frame pump's latch stores the press and
        // replays it whenever this code next listens. Presses made in those states are
        // dropped, never deferred.
        if (grabBind == null) {
            grabBind = new net.luminary.config.RobustKeybind(LuminaryConfig.GIZMO_GRAB_KEY);
            modeBind = new net.luminary.config.RobustKeybind(LuminaryConfig.GIZMO_MODE_KEY);
        }
        grabPressed = grabBind.consumePress(client);
        modePressed = modeBind.consumePress(client);
        if (net.ethrocky.pane.runtime.PaneOverlay.wantsKeyboard()) {
            grabPressed = false;
            modePressed = false;
        }
        // The cycles asked for by /luminary gizmo cycle. With the visualiser off or no light selected
        // there is no drag to drop and no light to skip ROTATE for, so the mode just moves on.
        int cycles = cycleRequested;
        cycleRequested = 0;

        if (!WireframeRenderer.isEnabled()) {
            for (int i = 0; i < cycles; i++) cycleWithNoLight();
            resetAll();
            return;
        }
        if (selectedIdSupplier == null) {
            for (int i = 0; i < cycles; i++) cycleWithNoLight();
            return;
        }

        Vec3 camPos  = client.gameRenderer.getMainCamera().getPosition();
        Vec3 lookDir = client.player.getViewVector(1.0f);

        // With a UI holding the cursor the camera is frozen, so aim down the pointer instead.
        boolean pointerMode = pointerModeSupplier.getAsBoolean();
        if (pointerMode) lookDir = pointerDir(client, lookDir);

        // The grab key keeps its toggle behaviour everywhere; pointer clicks add press-to-grab,
        // release-to-drop on top of it.
        startPressed = grabPressed || pointerStart;
        stopPressed  = grabPressed || pointerStop;
        // The server refuses every edit to a locked light, and every edit without operator permission:
        // a press that would take a handle then takes none, so nothing moves here and no undo step is made.
        if (startPressed && !dragActive() && handleHovered()
                && net.luminary.ui.LuminaryPaneEditor.gizmoRefuses(selectedIdSupplier.get())) {
            startPressed = false;
        }
        if (startPressed && !dragActive()) pointerDrag = pointerStart && !grabPressed;
        pointerStart = false;
        pointerStop  = false;

        // Left-click edge detection. Only pick while the cursor is locked (normal gameplay). When any
        // UI has the cursor (editor open), a click would fire a world pick along the frozen camera ray
        // and silently swap the light being edited to whatever light is near that ray.
//? if <1.21.9 {
        long window = client.getWindow().getWindow();
//?} else {

        /*long window = client.getWindow().handle();
*///?}
        boolean leftNow = GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        boolean leftJustPressed = leftNow && !prevLeftPressed && client.mouseHandler.isMouseGrabbed();
        prevLeftPressed = leftNow;

        if (leftJustPressed && dragAxis < 0 && dragRing < 0 && !draggingDot) {
            tickPickLight(camPos, lookDir);
        }

        // Everything below requires an actively selected light
        UUID selectedId = selectedIdSupplier.get();
        LuminaryLight light = selectedId == null ? null : LuminaryModClient.getLight(selectedId);
        if (light == null) {
            for (int i = 0; i < cycles; i++) cycleWithNoLight();
            resetAll();
            return;
        }

        // Every type has a size mode: point = range, spot = cone + range, area = dims + range.
        boolean supportsRotate = light.getType() == LuminaryLight.Type.AREA
                || light.getType() == LuminaryLight.Type.DIRECTIONAL;

        if (!supportsRotate && mode == GizmoMode.ROTATE) {
            mode = GizmoMode.TRANSLATE;
            dragRing = -1; hoveredRing = -1;
        }

        int steps = cycles + (modePressed ? 1 : 0);
        if (steps > 0) {
            for (int i = 0; i < steps; i++) mode = nextMode(mode, supportsRotate);
            dragAxis = -1; hoveredAxis = -1;
            dragRing = -1; hoveredRing = -1;
            dragScale = -1; hoveredScale = -1;
            // Every press answers on the actionbar, so a mode change never reads as a dead key.
            feedback("Gizmo: " + modeLabel(mode, light.getType()));
        }

        // A camera-relative light stores its offset from the camera, so its handles are worked out in
        // that frame: the view ray starts at the origin and the light sits at its offset. Drags then
        // move the offset, which is what the server stores for such a light.
        Vec3 rayOrigin = light.isCameraRelative() ? Vec3.ZERO : camPos;

        if (mode == GizmoMode.TRANSLATE) {
            tickTranslate(selectedId, light, rayOrigin, lookDir);
        } else if (mode == GizmoMode.ROTATE) {
            tickRotate(selectedId, light, rayOrigin, lookDir);
        } else {
            tickScale(selectedId, light, rayOrigin, lookDir);
        }
    }

    // Translate

    private static void tickTranslate(UUID selectedId, LuminaryLight light,
                                       Vec3 camPos, Vec3 lookDir) {
        if (draggingDot) {
            if (stopPressed) {
                Vec3 fp = light.getPosition();
                net.luminary.network.ClientNet.toServer(new UpdateLightPositionC2SPacket(selectedId, fp.x, fp.y, fp.z));
                draggingDot = false;
                sendCooldown = 0;
                return;
            }
            Double t = rayPlaneIntersect(camPos, lookDir, dotDragStartPos, dotDragPlaneNormal);
            if (t != null && t > 0) {
                Vec3 newPos = camPos.add(lookDir.scale(t)).add(dotDragOffset);
                if (isShiftHeld()) {
                    // The snap finds a world face, so a camera-relative light's offset goes there and back.
                    Vec3 cam = light.isCameraRelative()
                            ? Minecraft.getInstance().gameRenderer.getMainCamera().getPosition() : Vec3.ZERO;
                    newPos = snapToSurface(newPos.add(cam)).subtract(cam);
                }
                light.setPosition(newPos);
                if (sendCooldown <= 0) {
                    net.luminary.network.ClientNet.toServer(new UpdateLightPositionC2SPacket(
                            selectedId, newPos.x, newPos.y, newPos.z));
                    sendCooldown = SEND_INTERVAL;
                } else {
                    sendCooldown--;
                }
            }
            return;
        }

        if (dragAxis >= 0) {
            if (stopPressed) {
                Vec3 fp = light.getPosition();
                net.luminary.network.ClientNet.toServer(new UpdateLightPositionC2SPacket(selectedId, fp.x, fp.y, fp.z));
                dragAxis = -1;
                sendCooldown = 0;
                return;
            }
            double[] res = rayAxisIntersect(camPos, lookDir, dragStartLightPos, AXES[dragAxis]);
            if (res != null) {
                Vec3 newPos = dragStartLightPos.add(AXES[dragAxis].scale(res[0] - dragStartS));
                if (isShiftHeld()) {
                    double[] c = { newPos.x, newPos.y, newPos.z };
                    c[dragAxis] = Math.round(c[dragAxis] * 2) / 2.0;
                    newPos = new Vec3(c[0], c[1], c[2]);
                }
                light.setPosition(newPos);
                if (sendCooldown <= 0) {
                    net.luminary.network.ClientNet.toServer(new UpdateLightPositionC2SPacket(
                            selectedId, newPos.x, newPos.y, newPos.z));
                    sendCooldown = SEND_INTERVAL;
                } else {
                    sendCooldown--;
                }
            }
            return;
        }

        Vec3 lightPos = light.getPosition();
        hoveredAxis = -1;
        hoveredDot  = false;

        // Dot takes priority: check ray-to-point distance for the origin
        Vec3 toLight = lightPos.subtract(camPos);
        double along = toLight.dot(lookDir);
        if (along > 0) {
            Vec3 closest = camPos.add(lookDir.scale(along));
            if (closest.distanceTo(lightPos) < DOT_PICK_RADIUS) {
                hoveredDot = true;
            }
        }

        // Only check axes if dot isn't hovered
        if (!hoveredDot) {
            double bestDist = PICK_RADIUS;
            for (int i = 0; i < 3; i++) {
                double[] res = rayAxisIntersect(camPos, lookDir, lightPos, AXES[i]);
                if (res == null) continue;
                if (res[1] > 0 && res[0] >= 0 && res[0] <= AXIS_LENGTH && res[2] < bestDist) {
                    bestDist = res[2];
                    hoveredAxis = i;
                }
            }
        }

        if (startPressed) {
            if (hoveredDot) {
                // The dot drags in the plane through the light that faces the camera at the grab.
                // The offset keeps the light where it was instead of jumping to the ray's hit point.
                dotDragStartPos    = lightPos;
                dotDragPlaneNormal = lookDir;
                Double t0 = rayPlaneIntersect(camPos, lookDir, dotDragStartPos, dotDragPlaneNormal);
                Vec3 p0 = (t0 != null) ? camPos.add(lookDir.scale(t0)) : dotDragStartPos;
                dotDragOffset = dotDragStartPos.subtract(p0);
                draggingDot   = true;
                sendCooldown  = 0;
            } else if (hoveredAxis >= 0) {
                dragAxis = hoveredAxis;
                dragStartLightPos = lightPos;
                double[] snap = rayAxisIntersect(camPos, lookDir, dragStartLightPos, AXES[dragAxis]);
                dragStartS = (snap != null) ? snap[0] : 0;
                sendCooldown = 0;
            }
        }
    }

    // Rotate

    private static void tickRotate(UUID selectedId, LuminaryLight light,
                                    Vec3 camPos, Vec3 lookDir) {
        Vec3 lightPos = light.getPosition();

        if (dragRing >= 0) {
            // Second Grab press stops the drag (toggle model)
            if (stopPressed) {
                Vec3 fd = light.getDirection();
                net.luminary.network.ClientNet.toServer(new UpdateLightDirectionC2SPacket(
                        selectedId, fd.x, fd.y, fd.z));
                dragRing = -1;
                dirSendCooldown = 0;
                return;
            }

            // Track the point on the dragged ring nearest the view ray. Unlike a ray-plane
            // intersection, this stays stable when the ring's plane is edge-on to the camera,
            // so the X and Z rings are draggable from any viewing angle.
            double[] track = rayRingClosest(camPos, lookDir, lightPos, dragRing);
            if (track != null) {
                double currentAngle = track[0];

                double delta = currentAngle - prevRingAngle;
                while (delta >  Math.PI) delta -= 2 * Math.PI;
                while (delta < -Math.PI) delta += 2 * Math.PI;
                totalRingRotation += delta;
                prevRingAngle = currentAngle;

                Vec3 newDir = rotateAround(dragStartDir, AXES[dragRing], totalRingRotation).normalize();
                light.setDirection(newDir);

                if (dirSendCooldown <= 0) {
                    net.luminary.network.ClientNet.toServer(new UpdateLightDirectionC2SPacket(
                            selectedId, newDir.x, newDir.y, newDir.z));
                    dirSendCooldown = SEND_INTERVAL;
                } else {
                    dirSendCooldown--;
                }
            }

        } else {
            // Picks the ring whose circle passes nearest the view ray, so rings seen edge-on stay
            // pickable.
            hoveredRing = -1;
            double bestDist = RING_PICK_TOL;
            for (int i = 0; i < 3; i++) {
                double[] res = rayRingClosest(camPos, lookDir, lightPos, i);
                if (res != null && res[1] < bestDist) {
                    bestDist = res[1];
                    hoveredRing = i;
                }
            }

            // First Grab press on a hovered ring starts the drag
            if (hoveredRing >= 0 && startPressed) {
                dragRing = hoveredRing;
                dragStartDir = light.getDirection();
                totalRingRotation = 0;
                dirSendCooldown = 0;

                double[] start = rayRingClosest(camPos, lookDir, lightPos, dragRing);
                prevRingAngle = start != null ? start[0] : 0;
            }
        }
    }

    private static String modeLabel(GizmoMode m, LuminaryLight.Type type) {
        if (m == GizmoMode.ROTATE) return "Aim";
        if (m == GizmoMode.SCALE) {
            return switch (type) {
                case POINT       -> "Range";
                case DIRECTIONAL -> "Cone & range";
                case AREA        -> "Size & range";
            };
        }
        return "Move";
    }

    private static void feedback(String msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
//? if <26.1 {
            mc.player.displayClientMessage(net.minecraft.network.chat.Component.literal(msg), true);
//?} else {
            /*mc.player.sendOverlayMessage(net.minecraft.network.chat.Component.literal(msg));
*///?}
        }
    }

    // Scale

    /** Radius (range) bounds shared by every gizmo range handle, the same span as the editor slider. */
    private static final float RANGE_MIN = 0.5f, RANGE_MAX = 256f;

    private static void tickScale(UUID selectedId, LuminaryLight light,
                                   Vec3 camPos, Vec3 lookDir) {
        if (light.getType() == LuminaryLight.Type.DIRECTIONAL) {
            tickConeAngle(selectedId, light, camPos, lookDir);
            return;
        }
        if (light.getType() == LuminaryLight.Type.POINT) {
            tickRadius(selectedId, light, camPos, lookDir);
            return;
        }
        Vec3 lightPos = light.getPosition();
        float[][] basis = WireframeRenderer.buildRolledBasis(
                (float) light.getDirection().x,
                (float) light.getDirection().y,
                (float) light.getDirection().z,
                (float) Math.toRadians(light.getRoll()));
        Vec3 uVec = new Vec3(basis[0][0], basis[0][1], basis[0][2]);
        Vec3 vVec = new Vec3(basis[1][0], basis[1][1], basis[1][2]);

        float w = light.getWidth()  > 0 ? light.getWidth()  : light.getRadius();
        float h = light.getHeight() > 0 ? light.getHeight() : light.getRadius();

        // Handle 4 pulls the throw (radius) along the panel normal.
        if (dragScale == 4) {
            dragRange(selectedId, light, camPos, lookDir, lightPos, light.getDirection().normalize());
            return;
        }

        if (dragScale >= 0) {
            if (stopPressed) {
                net.luminary.network.ClientNet.toServer(new UpdateLightDimensionsC2SPacket(
                        selectedId, light.getWidth(), light.getHeight()));
                dragScale = -1;
                scaleSendCooldown = 0;
                return;
            }

            Vec3 axisDir = (dragScale < 2) ? uVec : vVec;
            double[] res = rayAxisIntersect(camPos, lookDir, lightPos, axisDir);
            if (res != null) {
                float t = (float) res[0];
                float half;
                if (dragScale == 0 || dragScale == 2) {
                    half = Math.max(SCALE_MIN_HALF, t);
                } else {
                    half = Math.max(SCALE_MIN_HALF, -t);
                }
                if (dragScale < 2) light.setWidth(half * 2);
                else               light.setHeight(half * 2);
                if (scaleSendCooldown <= 0) {
                    net.luminary.network.ClientNet.toServer(new UpdateLightDimensionsC2SPacket(
                            selectedId, light.getWidth(), light.getHeight()));
                    scaleSendCooldown = SEND_INTERVAL;
                } else {
                    scaleSendCooldown--;
                }
            }
            return;
        }

        hoveredScale = -1;
        float hw = w / 2, hh = h / 2;
        Vec3 normal = light.getDirection().normalize();
        Vec3[] handles = {
            lightPos.add(uVec.scale( hw)),
            lightPos.add(uVec.scale(-hw)),
            lightPos.add(vVec.scale( hh)),
            lightPos.add(vVec.scale(-hh)),
            lightPos.add(normal.scale(light.getRadius()))   // 4 = throw (range)
        };
        hoveredScale = pickHandle(handles, camPos, lookDir);

        if (hoveredScale >= 0 && startPressed) {
            if (hoveredScale < 4) {
                if (light.getWidth()  <= 0) light.setWidth(light.getRadius());
                if (light.getHeight() <= 0) light.setHeight(light.getRadius());
            }
            dragScale = hoveredScale;
            scaleSendCooldown = 0;
        }
    }

    /** Nearest handle under the view ray, or -1. Tolerance grows with distance so far-away
     *  handles (a 100-block range marker) stay grabbable at the same screen size. */
    private static int pickHandle(Vec3[] handles, Vec3 camPos, Vec3 lookDir) {
        int best = -1;
        double bestDist = Double.MAX_VALUE;
        for (int i = 0; i < handles.length; i++) {
            Vec3 toH = handles[i].subtract(camPos);
            double along = toH.dot(lookDir);
            if (along <= 0) continue;
            Vec3 closest = camPos.add(lookDir.scale(along));
            double dist = closest.distanceTo(handles[i]);
            double tol = Math.max(SCALE_PICK_RADIUS, 0.03 * camPos.distanceTo(handles[i]));
            if (dist < tol && dist < bestDist) { bestDist = dist; best = i; }
        }
        return best;
    }

    /** Live drag of a range (radius) handle along {@code axis} out of {@code origin}. */
    private static void dragRange(UUID selectedId, LuminaryLight light, Vec3 camPos, Vec3 lookDir,
                                  Vec3 origin, Vec3 axis) {
        if (stopPressed) {
            net.luminary.network.ClientNet.toServer(net.luminary.ui.UndoStack.propsPacket(light));
            dragScale = -1;
            scaleSendCooldown = 0;
            return;
        }
        double[] res = rayAxisIntersect(camPos, lookDir, origin, axis);
        if (res != null) {
            float nr = Math.max(RANGE_MIN, Math.min(RANGE_MAX, (float) res[0]));
            light.setRadius(nr);
            if (scaleSendCooldown <= 0) {
                net.luminary.network.ClientNet.toServer(net.luminary.ui.UndoStack.propsPacket(light));
                scaleSendCooldown = SEND_INTERVAL;
            } else {
                scaleSendCooldown--;
            }
        }
    }

    // Range (point lights' size mode: drag the radius sphere in or out)

    private static void tickRadius(UUID selectedId, LuminaryLight light,
                                    Vec3 camPos, Vec3 lookDir) {
        Vec3 lightPos = light.getPosition();

        if (dragScale >= 0) {
            // ±X / ±Z handles all edit the same radius; flip the axis so dragging outward
            // always grows it no matter which side was grabbed.
            Vec3 axis = (dragScale < 2) ? AXES[0] : AXES[2];
            if (dragScale == 1 || dragScale == 3) axis = axis.scale(-1);
            dragRange(selectedId, light, camPos, lookDir, lightPos, axis);
            return;
        }

        float rad = light.getRadius();
        Vec3[] handles = {
            lightPos.add(AXES[0].scale( rad)),
            lightPos.add(AXES[0].scale(-rad)),
            lightPos.add(AXES[2].scale( rad)),
            lightPos.add(AXES[2].scale(-rad))
        };
        hoveredScale = pickHandle(handles, camPos, lookDir);

        if (hoveredScale >= 0 && startPressed) {
            dragScale = hoveredScale;
            scaleSendCooldown = 0;
        }
    }

    // Cone angle (spot lights' third mode; SCALE reuses its handle state)

    /** The rim handles sit on a plane a fixed way down the beam, close enough to grab from
     *  where you'd stand while aiming, and independent of radius so huge lights stay usable. */
    private static double coneGizmoDist(LuminaryLight light) {
        return Math.max(0.75, Math.min(2.5, light.getRadius() * 0.4));
    }

    private static void tickConeAngle(UUID selectedId, LuminaryLight light,
                                       Vec3 camPos, Vec3 lookDir) {
        Vec3 lightPos = light.getPosition();
        Vec3 dir = light.getDirection().normalize();
        double d = coneGizmoDist(light);
        Vec3 center = lightPos.add(dir.scale(d));

        // Handle 4 pulls the beam's end along its axis: range (radius).
        if (dragScale == 4) {
            dragRange(selectedId, light, camPos, lookDir, lightPos, dir);
            return;
        }

        if (dragScale >= 0) {
            if (stopPressed) {
                net.luminary.network.ClientNet.toServer(net.luminary.ui.UndoStack.propsPacket(light));
                dragScale = -1;
                scaleSendCooldown = 0;
                return;
            }
            // Pull the rim toward or away from the beam axis: the hit point's distance from
            // the axis IS the new rim radius, so the handle tracks the cursor exactly.
            Double t = rayPlaneIntersect(camPos, lookDir, center, dir);
            if (t != null && t > 0) {
                Vec3 hit = camPos.add(lookDir.scale(t));
                double rim = hit.subtract(center).length();
                // atan2 caps below 90°, so cones wider than a hemisphere stay on the editor slider.
                float newAngle = (float) Math.toDegrees(Math.atan2(rim, d));
                newAngle = Math.max(1f, Math.min(89f, newAngle));
                light.setAngle(newAngle);
                if (light.getInnerAngle() > newAngle) light.setInnerAngle(newAngle);
                if (scaleSendCooldown <= 0) {
                    net.luminary.network.ClientNet.toServer(net.luminary.ui.UndoStack.propsPacket(light));
                    scaleSendCooldown = SEND_INTERVAL;
                } else {
                    scaleSendCooldown--;
                }
            }
            return;
        }

        float[][] basis = WireframeRenderer.buildRolledBasis(
                (float) dir.x, (float) dir.y, (float) dir.z, (float) Math.toRadians(light.getRoll()));
        Vec3 uVec = new Vec3(basis[0][0], basis[0][1], basis[0][2]);
        Vec3 vVec = new Vec3(basis[1][0], basis[1][1], basis[1][2]);
        double rim = Math.tan(Math.toRadians(light.getAngle())) * d;

        Vec3[] handles = {
            center.add(uVec.scale( rim)),
            center.add(uVec.scale(-rim)),
            center.add(vVec.scale( rim)),
            center.add(vVec.scale(-rim)),
            lightPos.add(dir.scale(light.getRadius()))   // 4 = range (beam length)
        };
        hoveredScale = pickHandle(handles, camPos, lookDir);

        if (hoveredScale >= 0 && startPressed) {
            dragScale = hoveredScale;
            scaleSendCooldown = 0;
        }
    }

    // Light picking (click-to-select in world)

    private static void tickPickLight(Vec3 camPos, Vec3 lookDir) {
        if (selectedIdSetter == null) return;

        LuminaryLight best = null;
        double bestDist = 2.5; // world-unit pick tolerance from ray

        for (LuminaryLight l : LuminaryModClient.getLights()) {
            // A camera-relative light stores an offset, so it is picked where it shows.
            Vec3 lp = l.isCameraRelative() ? camPos.add(l.getPosition()) : l.getPosition();
            Vec3 toLight = lp.subtract(camPos);
            double along = toLight.dot(lookDir);
            if (along < 0) continue; // behind camera
            Vec3 closest = camPos.add(lookDir.scale(along));
            double dist = closest.distanceTo(lp);
            if (dist < bestDist) {
                bestDist = dist;
                best = l;
            }
        }

        if (best != null) selectedIdSetter.accept(best.getId());
    }

    // Math helpers

    /** True while either Ctrl key is held. Despite the name, Ctrl is the snap modifier: to the half
     *  block along an axis, or for the centre dot to the face under the crosshair (whole blocks when
     *  there is none). */
    private static boolean isShiftHeld() {
//? if <1.21.9 {
        long win = Minecraft.getInstance().getWindow().getWindow();
//?} else {

        /*long win = Minecraft.getInstance().getWindow().handle();
*///?}
        return GLFW.glfwGetKey(win, GLFW.GLFW_KEY_LEFT_CONTROL)  == GLFW.GLFW_PRESS
            || GLFW.glfwGetKey(win, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
    }

    private static Vec3 snapToGrid(Vec3 pos) {
        return new Vec3(Math.round(pos.x), Math.round(pos.y), Math.round(pos.z));
    }

    private static Vec3 snapToSurface(Vec3 fallback) {
        net.minecraft.world.phys.HitResult hit = Minecraft.getInstance().hitResult;
        if (hit instanceof net.minecraft.world.phys.BlockHitResult blockHit) {
            net.minecraft.core.BlockPos bp = blockHit.getBlockPos();
            net.minecraft.core.Direction side = blockHit.getDirection();
            return new Vec3(
                bp.getX() + 0.5 + side.getStepX() * 0.5,
                bp.getY() + 0.5 + side.getStepY() * 0.5,
                bp.getZ() + 0.5 + side.getStepZ() * 0.5
            );
        }
        return snapToGrid(fallback);
    }

    /** Returns {s_axis, t_ray, distance} or null if lines are parallel. */
    private static double[] rayAxisIntersect(Vec3 camPos, Vec3 lookDir,
                                              Vec3 axisOrigin, Vec3 axisDir) {
        Vec3 w0 = camPos.subtract(axisOrigin);
        double a = lookDir.dot(lookDir);
        double b = lookDir.dot(axisDir);
        double c = axisDir.dot(axisDir);
        double d = lookDir.dot(w0);
        double e = axisDir.dot(w0);
        double denom = a * c - b * b;
        if (Math.abs(denom) < 1e-10) return null;
        double t = (b * e - c * d) / denom;
        double s = (a * e - b * d) / denom;
        Vec3 pRay  = camPos.add(lookDir.scale(t));
        Vec3 pAxis = axisOrigin.add(axisDir.scale(s));
        return new double[]{ s, t, pRay.distanceTo(pAxis) };
    }

    /** Returns t along lookDir where the ray intersects the plane, or null if parallel. */
    private static Double rayPlaneIntersect(Vec3 camPos, Vec3 lookDir,
                                            Vec3 planeOrigin, Vec3 planeNormal) {
        double denom = lookDir.dot(planeNormal);
        if (Math.abs(denom) < 1e-8) return null;
        return planeOrigin.subtract(camPos).dot(planeNormal) / denom;
    }

    /**
     * Finds the point on ring {@code ring}'s circle (radius RING_RADIUS around {@code center}, in
     * the plane of AXES[ring]) that passes closest to the view ray. Returns {angleInTangentBasis,
     * rayToCircleDistance}, or null if the whole ring is behind the camera. Sampling the circle
     * keeps this stable at any view angle, including a ring seen edge-on, where a ray-plane
     * intersection has no usable point.
     */
    private static double[] rayRingClosest(Vec3 camPos, Vec3 lookDir, Vec3 center, int ring) {
        Vec3 t1 = RING_TANGENTS[ring][0];
        Vec3 t2 = RING_TANGENTS[ring][1];
        double bestDist = Double.MAX_VALUE;
        double bestAngle = 0;
        final int samples = 256;
        for (int s = 0; s < samples; s++) {
            double a = 2.0 * Math.PI * s / samples;
            double cos = Math.cos(a) * RING_RADIUS;
            double sin = Math.sin(a) * RING_RADIUS;
            double px = center.x + cos * t1.x + sin * t2.x;
            double py = center.y + cos * t1.y + sin * t2.y;
            double pz = center.z + cos * t1.z + sin * t2.z;
            double tx = px - camPos.x, ty = py - camPos.y, tz = pz - camPos.z;
            double along = tx * lookDir.x + ty * lookDir.y + tz * lookDir.z;
            if (along <= 0) continue;   // behind the camera
            double ox = tx - lookDir.x * along;
            double oy = ty - lookDir.y * along;
            double oz = tz - lookDir.z * along;
            double d = Math.sqrt(ox * ox + oy * oy + oz * oz);
            if (d < bestDist) { bestDist = d; bestAngle = a; }
        }
        if (bestDist == Double.MAX_VALUE) return null;
        // The sample angle is the point's angle in the (t1, t2) basis, atan2(sin, cos) of
        // cos*t1 + sin*t2, which is what the ring drag accumulates.
        return new double[]{bestAngle, bestDist};
    }

    /** Rotates {@code v} about the unit vector {@code axis} by {@code angle} radians (Rodrigues'
     *  rotation formula). */
    private static Vec3 rotateAround(Vec3 v, Vec3 axis, double angle) {
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        return v.scale(cos)
                .add(axis.cross(v).scale(sin))
                .add(axis.scale(axis.dot(v) * (1.0 - cos)));
    }

    private static void resetAll() {
        dragAxis = -1; hoveredAxis = -1;
        dragRing = -1; hoveredRing = -1;
        dragScale = -1; hoveredScale = -1;
        draggingDot = false; hoveredDot = false;
        pointerStart = false; pointerStop = false;
    }

    // Render

//? if fabric && <26.1 {
    private static void render(WorldRenderContext ctx) {
//? if <1.21.10 {
        renderWorld(ctx.consumers(), ctx.matrixStack(), ctx.camera().getPosition());
//?} else {

        /*renderWorld(ctx.consumers(), ctx.matrices(),
                Minecraft.getInstance().gameRenderer.getMainCamera().getPosition());
*///?}
    }
//?}

//? if neoforge && <26.1 {

    /*/^* NeoForge before 26.1: draws the selected light's handles while the visualiser is on, from the
     *  world render event after entities, and ends the batch at once, as
     *  {@code WireframeRenderer.renderLevelStage} does. {@code LuminaryNeoForgeClient} calls it on
     *  the render thread. ^/
    public static void renderLevelStage(PoseStack matrices, net.minecraft.client.Camera camera) {
        MultiBufferSource.BufferSource consumers = Minecraft.getInstance().renderBuffers().bufferSource();
        renderWorld(consumers, matrices, WireframeRenderer.cameraPos(camera));
        consumers.endBatch();
    }
*///?}

//? if <26.1 {
    private static void renderWorld(MultiBufferSource consumers, PoseStack matrices, Vec3 camPos) {
        // Frame-rate key sampling for every RobustKeybind: taps shorter than a client tick
        // land here and get latched for the next tick's consumePress.
        net.luminary.config.RobustKeybind.framePump(Minecraft.getInstance());

        if (!WireframeRenderer.isEnabled()) return;
        if (selectedIdSupplier == null) return;
        UUID selectedId = selectedIdSupplier.get();
        if (selectedId == null) return;
        LuminaryLight light = LuminaryModClient.getLight(selectedId);
        if (light == null) return;

        if (consumers == null) return;

        // A camera-relative light stores its offset from the camera, so that is added back here.
        Vec3 lp = light.isCameraRelative() ? camPos.add(light.getPosition()) : light.getPosition();
        // The pose stack is centred on the camera. Moving it to the light lets every handle be
        // drawn in the light's own space, and keeps floats small far from the world origin.
        matrices.pushPose();
        matrices.translate(lp.x - camPos.x, lp.y - camPos.y, lp.z - camPos.z);

        Matrix4f pm    = matrices.last().pose();
//? if <1.21.11 {
        VertexConsumer lines = consumers.getBuffer(RenderType.lines());
//?} else {

        /*VertexConsumer lines = consumers.getBuffer(net.minecraft.client.renderer.rendertype.RenderTypes.LINES);
*///?}

        drawGizmo(lines, pm, light, selectedId);
        matrices.popPose();
    }
//?}

//? if >=26.1 {

    /*/^* 26.x: draws the selected light's handles while the visualiser is on. {@code DebugGizmosMixin}
     *  calls it on the render thread while the game collects the frame's gizmos, and the lines go
     *  through {@code GizmoLineSink} to vanilla's gizmo collector. It also samples the key binds
     *  once a frame, so a tap shorter than a client tick still counts. ^/
    public static void emitGizmos(double camX, double camY, double camZ) {
        // Frame-rate key sampling for every RobustKeybind: taps shorter than a client tick
        // land here and get latched for the next tick's consumePress.
        net.luminary.config.RobustKeybind.framePump(Minecraft.getInstance());

        if (!WireframeRenderer.isEnabled()) return;
        if (selectedIdSupplier == null) return;
        UUID selectedId = selectedIdSupplier.get();
        if (selectedId == null) return;
        LuminaryLight light = LuminaryModClient.getLight(selectedId);
        if (light == null) return;

        Vec3 camPos = new Vec3(camX, camY, camZ);
        // A camera-relative light stores its offset from the camera, so that is added back here.
        Vec3 lp = light.isCameraRelative() ? camPos.add(light.getPosition()) : light.getPosition();
        PoseStack matrices = new PoseStack();
        matrices.translate(lp.x - camX, lp.y - camY, lp.z - camZ);
        Matrix4f pm = matrices.last().pose();
        VertexConsumer lines = new GizmoLineSink(camPos, LINE_WIDTH);
        drawGizmo(lines, pm, light, selectedId);
    }
*///?}

    // The mode-dependent handle set plus the optional range/cone visualisers, shared by
    // the fabric-event path (<26.1) and the Gizmos-collector path (26.x).
    private static void drawGizmo(VertexConsumer lines, Matrix4f pm,
                                  LuminaryLight light, UUID selectedId) {
        boolean supportsRotate = light.getType() == LuminaryLight.Type.AREA
                || light.getType() == LuminaryLight.Type.DIRECTIONAL;

        if (mode == GizmoMode.ROTATE && supportsRotate) {
            drawRings(lines, pm);
        } else if (mode == GizmoMode.SCALE && light.getType() == LuminaryLight.Type.AREA) {
            drawScaleHandles(lines, pm, light);
        } else if (mode == GizmoMode.SCALE && light.getType() == LuminaryLight.Type.DIRECTIONAL) {
            drawConeAngleHandles(lines, pm, light);
        } else if (mode == GizmoMode.SCALE && light.getType() == LuminaryLight.Type.POINT) {
            drawRadiusHandles(lines, pm, light);
        } else {
            drawAxisArrow(lines, pm, AXIS_LENGTH, 0, 0, axisR(0), axisG(0), axisB(0));
            drawAxisArrow(lines, pm, 0, AXIS_LENGTH, 0, axisR(1), axisG(1), axisB(1));
            drawAxisArrow(lines, pm, 0, 0, AXIS_LENGTH, axisR(2), axisG(2), axisB(2));
            drawOriginDot(lines, pm);
        }

        if (light.getType() != LuminaryLight.Type.DIRECTIONAL
                && LuminaryModClient.isRangeRingsOn(selectedId)) {
            drawRangeVisualiser(lines, pm, light);
        }

        if (light.getType() == LuminaryLight.Type.DIRECTIONAL
                && LuminaryModClient.isConeVizOn(selectedId)) {
            drawConeVisualiser(lines, pm, light);
        }
    }

    private static void drawConeVisualiser(VertexConsumer lines, Matrix4f pm, LuminaryLight light) {
        // Display only: follows the smoothed / entity-tracked aim so it matches the wireframe
        // and the actual beam. The gizmo's DRAG maths stays on getDirection() (authoritative).
        Vec3 dir = light.getRenderDirection();
        float ddx = (float) dir.x, ddy = (float) dir.y, ddz = (float) dir.z;
        float[][] basis = WireframeRenderer.buildRolledBasis(ddx, ddy, ddz, (float) Math.toRadians(light.getRoll()));
        float[] u = basis[0], v = basis[1];
        float rad = light.getRadius();
        float lr = light.getR(), lg = light.getG(), lb = light.getB();

        // Outer cone (zero brightness boundary): bright, solid
        WireframeRenderer.drawCone(lines, pm, ddx, ddy, ddz, u, v, rad, light.getAngle(), lr, lg, lb, 0.85f);

        // Inner cone (full brightness boundary): slightly dimmer, clearly distinct
        if (light.getInnerAngle() > 0 && light.getInnerAngle() < light.getAngle()) {
            WireframeRenderer.drawCone(lines, pm, ddx, ddy, ddz, u, v, rad, light.getInnerAngle(), 1f, 1f, 1f, 0.55f);
        }
    }

    private static void drawRangeVisualiser(VertexConsumer lines, Matrix4f pm, LuminaryLight light) {
        float fullR = light.getRadius();
        if (fullR <= 0) return;

        float exponent = light.getFalloffMethod() == LuminaryLight.FalloffMethod.CUSTOM
                ? light.getFalloffExponent()
                : 0.5f + light.getHardness() * 2.0f;
        // The inner circle sits where (1 - d / radius) ^ exponent falls to one half.
        float halfR = fullR * (1f - (float) Math.pow(0.5, 1.0 / Math.max(0.1f, exponent)));

        float lr = light.getR(), lg = light.getG(), lb = light.getB();

        drawSphereCircles(lines, pm, fullR, lr, lg, lb, 0.18f);
        drawSphereCircles(lines, pm, halfR, lr, lg, lb, 0.40f);
    }

    private static void drawSphereCircles(VertexConsumer lines, Matrix4f pm,
                                           float radius, float r, float g, float b, float a) {
        for (int plane = 0; plane < 3; plane++) {
            float prevX = 0, prevY = 0, prevZ = 0;
            for (int i = 0; i <= RING_SEGMENTS; i++) {
                double angle = 2.0 * Math.PI * i / RING_SEGMENTS;
                float cos = (float)(Math.cos(angle) * radius);
                float sin = (float)(Math.sin(angle) * radius);
                float x, y, z;
                if      (plane == 0) { x = cos; y = sin; z = 0; }
                else if (plane == 1) { x = cos; y = 0;   z = sin; }
                else                 { x = 0;   y = cos; z = sin; }
                if (i > 0) {
                    float nx = x - prevX, ny = y - prevY, nz = z - prevZ;
                    float len = (float) Math.sqrt(nx*nx + ny*ny + nz*nz);
                    if (len > 0) { nx /= len; ny /= len; nz /= len; }
//? if <1.21.11 {
                    lines.addVertex(pm, prevX, prevY, prevZ).setColor(r, g, b, a).setNormal(nx, ny, nz);
                    lines.addVertex(pm, x, y, z).setColor(r, g, b, a).setNormal(nx, ny, nz);
//?} else {

                    /*lines.addVertex(pm, prevX, prevY, prevZ).setColor(r, g, b, a).setNormal(nx, ny, nz).setLineWidth(LINE_WIDTH);
                    lines.addVertex(pm, x, y, z).setColor(r, g, b, a).setNormal(nx, ny, nz).setLineWidth(LINE_WIDTH);
*///?}
                }
                prevX = x; prevY = y; prevZ = z;
            }
        }
    }

    private static void drawScaleHandles(VertexConsumer lines, Matrix4f pm, LuminaryLight light) {
        float[][] basis = WireframeRenderer.buildRolledBasis(
                (float) light.getDirection().x,
                (float) light.getDirection().y,
                (float) light.getDirection().z,
                (float) Math.toRadians(light.getRoll()));
        float[] u = basis[0], v = basis[1];

        float w = light.getWidth()  > 0 ? light.getWidth()  : light.getRadius();
        float h = light.getHeight() > 0 ? light.getHeight() : light.getRadius();
        float hw = w / 2, hh = h / 2;

        // Rectangle outline (white guide)
        float c0x =  u[0]*hw + v[0]*hh, c0y =  u[1]*hw + v[1]*hh, c0z =  u[2]*hw + v[2]*hh;
        float c1x =  u[0]*hw - v[0]*hh, c1y =  u[1]*hw - v[1]*hh, c1z =  u[2]*hw - v[2]*hh;
        float c2x = -u[0]*hw - v[0]*hh, c2y = -u[1]*hw - v[1]*hh, c2z = -u[2]*hw - v[2]*hh;
        float c3x = -u[0]*hw + v[0]*hh, c3y = -u[1]*hw + v[1]*hh, c3z = -u[2]*hw + v[2]*hh;
        drawLine(lines, pm, c0x, c0y, c0z, c1x, c1y, c1z, 0.7f, 0.7f, 0.7f);
        drawLine(lines, pm, c1x, c1y, c1z, c2x, c2y, c2z, 0.7f, 0.7f, 0.7f);
        drawLine(lines, pm, c2x, c2y, c2z, c3x, c3y, c3z, 0.7f, 0.7f, 0.7f);
        drawLine(lines, pm, c3x, c3y, c3z, c0x, c0y, c0z, 0.7f, 0.7f, 0.7f);

        // 4 handles: U+, U-, V+, V-
        float[][] hps = {
            { u[0]*hw, u[1]*hw, u[2]*hw },
            {-u[0]*hw,-u[1]*hw,-u[2]*hw },
            { v[0]*hh, v[1]*hh, v[2]*hh },
            {-v[0]*hh,-v[1]*hh,-v[2]*hh }
        };
        for (int i = 0; i < 4; i++) {
            boolean active = (i == hoveredScale || i == dragScale);
            float hr, hg, hb;
            if (i < 2) { hr = active ? 1f : 0.8f; hg = active ? 0.6f : 0.4f; hb = 0f; }          // orange = width
            else       { hr = active ? 0.3f : 0.15f; hg = active ? 0.8f : 0.55f; hb = active ? 1f : 0.8f; } // blue = height
            float hx = hps[i][0], hy = hps[i][1], hz = hps[i][2];
            float s = SCALE_HANDLE_SIZE;
            drawLine(lines, pm, hx-s, hy, hz, hx+s, hy, hz, hr, hg, hb);
            drawLine(lines, pm, hx, hy-s, hz, hx, hy+s, hz, hr, hg, hb);
            drawLine(lines, pm, hx, hy, hz-s, hx, hy, hz+s, hr, hg, hb);
            drawLine(lines, pm, 0, 0, 0, hx, hy, hz, hr * 0.5f, hg * 0.5f, hb * 0.5f);
        }

        // Range (throw) handle along the panel normal
        Vec3 dirN = light.getDirection().normalize();
        drawRangeHandle(lines, pm,
                (float) (dirN.x * light.getRadius()),
                (float) (dirN.y * light.getRadius()),
                (float) (dirN.z * light.getRadius()), 4);
    }

    /** Green range handle (index in the SCALE handle space) at the given offset from the
     *  light, with a faint guide line back to it. Green = range, in every size mode. */
    private static void drawRangeHandle(VertexConsumer lines, Matrix4f pm,
                                        float hx, float hy, float hz, int index) {
        boolean active = (index == hoveredScale || index == dragScale);
        float r = active ? 0.4f : 0.2f;
        float g = active ? 1f   : 0.75f;
        float b = active ? 0.4f : 0.25f;
        float len = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
        float s = Math.max(SCALE_HANDLE_SIZE, len * 0.02f);
        drawLine(lines, pm, hx - s, hy, hz, hx + s, hy, hz, r, g, b);
        drawLine(lines, pm, hx, hy - s, hz, hx, hy + s, hz, r, g, b);
        drawLine(lines, pm, hx, hy, hz - s, hx, hy, hz + s, r, g, b);
        drawLine(lines, pm, 0, 0, 0, hx, hy, hz, r * 0.4f, g * 0.4f, b * 0.4f);
    }

    /** Point lights' size mode: four range handles sitting on the radius sphere's equator. */
    private static void drawRadiusHandles(VertexConsumer lines, Matrix4f pm, LuminaryLight light) {
        float rad = light.getRadius();
        drawRangeHandle(lines, pm,  rad, 0, 0, 0);
        drawRangeHandle(lines, pm, -rad, 0, 0, 1);
        drawRangeHandle(lines, pm, 0, 0,  rad, 2);
        drawRangeHandle(lines, pm, 0, 0, -rad, 3);
    }

    private static void drawConeAngleHandles(VertexConsumer lines, Matrix4f pm, LuminaryLight light) {
        // Drag maths runs on getDirection() (authoritative), so the handles do too. While a
        // tracked light is mid-smooth the beam may lag them, same as the aim rings.
        Vec3 dir = light.getDirection().normalize();
        float[][] basis = WireframeRenderer.buildRolledBasis(
                (float) dir.x, (float) dir.y, (float) dir.z, (float) Math.toRadians(light.getRoll()));
        float[] u = basis[0], v = basis[1];
        double d = coneGizmoDist(light);
        float rim = (float) (Math.tan(Math.toRadians(light.getAngle())) * d);
        float cxp = (float) (dir.x * d), cyp = (float) (dir.y * d), czp = (float) (dir.z * d);

        // Rim circle (white guide) at the handle plane
        float prevX = cxp + u[0] * rim, prevY = cyp + u[1] * rim, prevZ = czp + u[2] * rim;
        for (int s = 1; s <= RING_SEGMENTS; s++) {
            double a = 2.0 * Math.PI * s / RING_SEGMENTS;
            float cos = (float) (Math.cos(a) * rim);
            float sin = (float) (Math.sin(a) * rim);
            float x = cxp + u[0] * cos + v[0] * sin;
            float y = cyp + u[1] * cos + v[1] * sin;
            float z = czp + u[2] * cos + v[2] * sin;
            drawLine(lines, pm, prevX, prevY, prevZ, x, y, z, 0.7f, 0.7f, 0.7f);
            prevX = x; prevY = y; prevZ = z;
        }

        // 4 rim handles (amber = angle) with slant guides back to the apex
        float[][] hps = {
            { cxp + u[0]*rim, cyp + u[1]*rim, czp + u[2]*rim },
            { cxp - u[0]*rim, cyp - u[1]*rim, czp - u[2]*rim },
            { cxp + v[0]*rim, cyp + v[1]*rim, czp + v[2]*rim },
            { cxp - v[0]*rim, cyp - v[1]*rim, czp - v[2]*rim }
        };
        for (int i = 0; i < 4; i++) {
            boolean active = (i == hoveredScale || i == dragScale);
            float hr = active ? 1f : 0.85f;
            float hg = active ? 0.75f : 0.55f;
            float hb = active ? 0.2f : 0.1f;
            float hx = hps[i][0], hy = hps[i][1], hz = hps[i][2];
            float s = SCALE_HANDLE_SIZE;
            drawLine(lines, pm, hx - s, hy, hz, hx + s, hy, hz, hr, hg, hb);
            drawLine(lines, pm, hx, hy - s, hz, hx, hy + s, hz, hr, hg, hb);
            drawLine(lines, pm, hx, hy, hz - s, hx, hy, hz + s, hr, hg, hb);
            drawLine(lines, pm, 0, 0, 0, hx, hy, hz, hr * 0.5f, hg * 0.5f, hb * 0.5f);
        }

        // Range handle at the beam's end
        drawRangeHandle(lines, pm,
                (float) (dir.x * light.getRadius()),
                (float) (dir.y * light.getRadius()),
                (float) (dir.z * light.getRadius()), 4);
    }

    private static void drawRings(VertexConsumer lines, Matrix4f pm) {
        for (int i = 0; i < 3; i++) {
            boolean active = (i == hoveredRing || i == dragRing);
            float r = ringR(i, active);
            float g = ringG(i, active);
            float b = ringB(i, active);
            Vec3 t1 = RING_TANGENTS[i][0];
            Vec3 t2 = RING_TANGENTS[i][1];
            float prevX = (float)(RING_RADIUS * t1.x), prevY = (float)(RING_RADIUS * t1.y), prevZ = (float)(RING_RADIUS * t1.z);
            for (int s = 1; s <= RING_SEGMENTS; s++) {
                double angle = 2.0 * Math.PI * s / RING_SEGMENTS;
                float cos = (float) Math.cos(angle);
                float sin = (float) Math.sin(angle);
                float cx = (float)(RING_RADIUS * (cos * t1.x + sin * t2.x));
                float cy = (float)(RING_RADIUS * (cos * t1.y + sin * t2.y));
                float cz = (float)(RING_RADIUS * (cos * t1.z + sin * t2.z));
                drawLine(lines, pm, prevX, prevY, prevZ, cx, cy, cz, r, g, b);
                prevX = cx; prevY = cy; prevZ = cz;
            }
        }
    }


    private static float axisR(int axis) {
        boolean a = (axis == hoveredAxis || axis == dragAxis);
        return axis == 0 ? (a ? 1f : 0.7f) : (a ? 0.6f : 0.2f);
    }
    private static float axisG(int axis) {
        boolean a = (axis == hoveredAxis || axis == dragAxis);
        return axis == 1 ? (a ? 1f : 0.7f) : (a ? 0.6f : 0.2f);
    }
    private static float axisB(int axis) {
        boolean a = (axis == hoveredAxis || axis == dragAxis);
        return axis == 2 ? (a ? 1f : 0.8f) : (a ? 0.6f : 0.2f);
    }
    private static float ringR(int ring, boolean active) {
        return ring == 0 ? (active ? 1f : 0.7f) : (active ? 0.6f : 0.2f);
    }
    private static float ringG(int ring, boolean active) {
        return ring == 1 ? (active ? 1f : 0.7f) : (active ? 0.6f : 0.2f);
    }
    private static float ringB(int ring, boolean active) {
        return ring == 2 ? (active ? 1f : 0.8f) : (active ? 0.6f : 0.2f);
    }


    private static void drawOriginDot(VertexConsumer lines, Matrix4f pm) {
        float r, g, b;
        if (draggingDot) {
            r = 1f; g = 1f; b = 0f;      // yellow while dragging
        } else if (hoveredDot) {
            r = 1f; g = 0.9f; b = 0.3f;  // bright yellow on hover
        } else {
            r = 0.9f; g = 0.9f; b = 0.9f; // white at rest
        }
        float s = DOT_SIZE;
        drawLine(lines, pm, -s, 0, 0,  s, 0, 0,  r, g, b);
        drawLine(lines, pm, 0, -s, 0,  0,  s, 0,  r, g, b);
        drawLine(lines, pm, 0, 0, -s,  0, 0,  s,  r, g, b);
    }

    private static void drawAxisArrow(VertexConsumer lines, Matrix4f pm,
                                       float ex, float ey, float ez,
                                       float r, float g, float b) {
//? if <1.21.11 {
        lines.addVertex(pm, 0, 0, 0).setColor(r, g, b, 1f).setNormal(ex, ey, ez);
        lines.addVertex(pm, ex, ey, ez).setColor(r, g, b, 1f).setNormal(ex, ey, ez);
//?} else {

        /*lines.addVertex(pm, 0, 0, 0).setColor(r, g, b, 1f).setNormal(ex, ey, ez).setLineWidth(LINE_WIDTH);
        lines.addVertex(pm, ex, ey, ez).setColor(r, g, b, 1f).setNormal(ex, ey, ez).setLineWidth(LINE_WIDTH);
*///?}

        float bx = ex - ex * ARROW_HEAD / AXIS_LENGTH;
        float by = ey - ey * ARROW_HEAD / AXIS_LENGTH;
        float bz = ez - ez * ARROW_HEAD / AXIS_LENGTH;
        float s = ARROW_SPREAD;
        float ox, oy, oz, px, py, pz;
        if (ex != 0) { ox = 0; oy = s; oz = 0; px = 0; py = 0; pz = s; }
        else if (ey != 0) { ox = s; oy = 0; oz = 0; px = 0; py = 0; pz = s; }
        else { ox = s; oy = 0; oz = 0; px = 0; py = s; pz = 0; }

        drawLine(lines, pm, ex, ey, ez, bx + ox, by + oy, bz + oz, r, g, b);
        drawLine(lines, pm, ex, ey, ez, bx - ox, by - oy, bz - oz, r, g, b);
        drawLine(lines, pm, ex, ey, ez, bx + px, by + py, bz + pz, r, g, b);
        drawLine(lines, pm, ex, ey, ez, bx - px, by - py, bz - pz, r, g, b);
    }

    /** One segment in the light's own space ({@code pm} already holds the move to the light). The
     *  lines render type takes the segment's direction as each vertex's normal, and widens the line
     *  on screen across it. */
    private static void drawLine(VertexConsumer lines, Matrix4f pm,
                                  float x1, float y1, float z1,
                                  float x2, float y2, float z2,
                                  float r, float g, float b) {
        float nx = x2 - x1, ny = y2 - y1, nz = z2 - z1;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len > 0) { nx /= len; ny /= len; nz /= len; }
//? if <1.21.11 {
        lines.addVertex(pm, x1, y1, z1).setColor(r, g, b, 1f).setNormal(nx, ny, nz);
        lines.addVertex(pm, x2, y2, z2).setColor(r, g, b, 1f).setNormal(nx, ny, nz);
//?} else {

        /*lines.addVertex(pm, x1, y1, z1).setColor(r, g, b, 1f).setNormal(nx, ny, nz).setLineWidth(LINE_WIDTH);
        lines.addVertex(pm, x2, y2, z2).setColor(r, g, b, 1f).setNormal(nx, ny, nz).setLineWidth(LINE_WIDTH);
*///?}
    }
}
