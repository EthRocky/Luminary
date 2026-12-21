package net.luminary.ui;

import net.luminary.LuminaryModClient;
import net.luminary.light.LuminaryLight;
import net.luminary.network.packets.UpdateLightPositionC2SPacket;
import net.luminary.network.packets.UpdateLightPropertiesC2SPacket;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

/**
 * The editor's undo and redo history, on the client. A step puts a light's properties or position
 * back on this client's copy and sends the same change to the server, which treats it like any
 * other editor edit, so a locked light refuses it. Past the size limit the oldest step is dropped,
 * and a new step clears the redo history. Render thread only.
 */
public class UndoStack {

    /** One undoable step. Both methods may be called many times, alternately. */
    public interface Action {
        /** Puts things back as they were before the step. */
        void undo();
        /** Makes the step again after {@link #undo}. */
        void redo();
    }

    /** The full property packet for a light as it is now, the same one every editor control sends,
     *  for an edit that changes neither brightness nor colour. Public for the gizmo, which sends it
     *  while a range or cone angle handle is dragged. */
    public static UpdateLightPropertiesC2SPacket propsPacket(LuminaryLight light) {
        return PropsSnapshot.of(light).toPacket(false, false);
    }

    record PropsSnapshot(
        UUID id, String name, int typeOrdinal,
        float r, float g, float b, float brightness, float radius,
        String group, boolean persistent,
        float dx, float dy, float dz, float angle,
        float hardness, int falloffMethodOrdinal, float falloffExponent, float seedSpread,
        float innerAngle, float surfaceMul,
        float brightR, float brightG, float brightB,
        float fogMul,
        float width, float height, float roll,
        boolean locked,
        String notes,
        boolean cameraRelative,
        float absoluteMul,
        boolean blockShadows,
        int shadowModeOrdinal,
        float shadowBlockRange,
        float glassTint,
        net.luminary.light.LightFx fx
    ) {
        static PropsSnapshot of(LuminaryLight l) {
            Vec3 dir = l.getDirection();
            // The base colour and level, never a frame of a flicker, pulse or timeline: the server
            // takes these as the light's settings.
            LuminaryLight.Base base = l.getBase();
            return new PropsSnapshot(
                l.getId(), l.getName(), l.getType().ordinal(),
                base.r(), base.g(), base.b(), base.brightness(), l.getRadius(),
                l.getGroup(), l.isPersistent(),
                (float) dir.x, (float) dir.y, (float) dir.z, l.getAngle(),
                l.getHardness(), l.getFalloffMethod().ordinal(), l.getFalloffExponent(), l.getSeedSpread(),
                l.getInnerAngle(), l.getSurfaceMul(),
                l.getBrightR(), l.getBrightG(), l.getBrightB(),
                l.getFogMul(),
                l.getWidth(), l.getHeight(), l.getRoll(),
                l.isLocked(),
                l.getNotes(),
                l.isCameraRelative(),
                l.getAbsoluteMul(),
                l.isBlockShadows(),
                l.getShadowMode().ordinal(),
                l.getShadowBlockRange(),
                l.getGlassTint(),
                l.getFx()
            );
        }

        /** The edit as a packet. {@code brightnessEdited} and {@code colorEdited} say whether this
         *  edit sets the brightness or the colour: the control the user changed, or an undo step or
         *  paste that changes them. The server leaves the other ones as it has them, so a gizmo move or
         *  radius drag made before a fade, toggle or timeline end reached this client doesn't undo it. */
        UpdateLightPropertiesC2SPacket toPacket(boolean brightnessEdited, boolean colorEdited) {
            return new UpdateLightPropertiesC2SPacket(
                id, name, typeOrdinal, r, g, b, brightness, radius,
                group, persistent, dx, dy, dz, angle,
                hardness, falloffMethodOrdinal, falloffExponent, seedSpread, innerAngle, surfaceMul,
                brightR, brightG, brightB, fogMul,
                width, height, roll, locked, notes, cameraRelative,
                absoluteMul, blockShadows, shadowModeOrdinal, shadowBlockRange, glassTint, fx,
                brightnessEdited, colorEdited
            );
        }

        /** Puts the snapshot on this client's copy of the light. The brightness and colour go on only
         *  when {@code brightness} and {@code color} say the edit sets them, the same flags its
         *  packet carries. */
        void applyTo(LuminaryLight l, boolean brightness, boolean color) {
            l.setName(name);
            l.setType(LuminaryLight.Type.values()[typeOrdinal]);
            // As the server takes them, and in its order: only a flagged value that differs from the
            // light's base is set, so the local copy matches what the server will send back.
            if (brightness && Float.compare(this.brightness, l.getBaseBrightness()) != 0) l.setBaseBrightness(this.brightness);
            if (color && (Float.compare(r, l.getBaseR()) != 0 || Float.compare(g, l.getBaseG()) != 0
                    || Float.compare(b, l.getBaseB()) != 0)) {
                l.setBaseColor(r, g, b);
            }
            l.setRadius(radius);
            l.setGroup(group);
            l.setPersistent(persistent);
            l.setDirection(new Vec3(dx, dy, dz));
            l.setAngle(angle);
            l.setHardness(hardness);
            l.setFalloffMethod(LuminaryLight.FalloffMethod.values()[falloffMethodOrdinal]);
            l.setFalloffExponent(falloffExponent);
            l.setSeedSpread(seedSpread);
            l.setInnerAngle(innerAngle);
            l.setSurfaceMul(surfaceMul);
            l.setBrightR(brightR);
            l.setBrightG(brightG);
            l.setBrightB(brightB);
            l.setFogMul(fogMul);
            l.setAbsoluteMul(absoluteMul);
            l.setWidth(width);
            l.setHeight(height);
            l.setRoll(roll);
            l.setLocked(locked);
            l.setNotes(notes);
            l.setCameraRelative(cameraRelative);
            l.setBlockShadows(blockShadows);
            l.setShadowMode(LuminaryLight.ShadowMode.values()[shadowModeOrdinal]);
            l.setShadowBlockRange(shadowBlockRange);
            l.setGlassTint(glassTint);
            l.setFx(fx);
        }

        /** This snapshot as a step may put it on the light now. The light keeps its Camera Relative
         *  setting, since its stored position depends on it and only that box changes it. It keeps its
         *  name too when the old one is no longer a valid name or another light has it now. */
        PropsSnapshot fittedTo(LuminaryLight l) {
            String keptName = name;
            if (!java.util.Objects.equals(name, l.getName())
                    && (name == null || LuminaryPaneEditor.nameProblem(id, name) != null)) {
                keptName = l.getName();
            }
            boolean keptCameraRelative = l.isCameraRelative();
            if (java.util.Objects.equals(keptName, name) && keptCameraRelative == cameraRelative) return this;
            return new PropsSnapshot(
                id, keptName, typeOrdinal, r, g, b, brightness, radius,
                group, persistent, dx, dy, dz, angle,
                hardness, falloffMethodOrdinal, falloffExponent, seedSpread, innerAngle, surfaceMul,
                brightR, brightG, brightB, fogMul,
                width, height, roll, locked, notes, keptCameraRelative,
                absoluteMul, blockShadows, shadowModeOrdinal, shadowBlockRange, glassTint, fx
            );
        }
    }

    /** {@code cameraRelative}: whether {@code pos} was an offset from the camera when it was taken. */
    record PosSnapshot(UUID id, Vec3 pos, boolean cameraRelative) {
        static PosSnapshot of(LuminaryLight l) {
            return new PosSnapshot(l.getId(), l.getPosition(), l.isCameraRelative());
        }
    }

    private final int maxSize;
    private final Deque<Action> undos = new ArrayDeque<>();
    private final Deque<Action> redos = new ArrayDeque<>();

    /** An empty history that keeps at most {@code maxSize} undo steps. */
    public UndoStack(int maxSize) {
        this.maxSize = maxSize;
    }

    /**
     * Records a step that has already been made, without running it. Drops the oldest steps past the
     * size limit and clears the redo history.
     */
    public void push(Action a) {
        while (undos.size() >= maxSize) ((ArrayDeque<Action>) undos).pollLast();
        undos.push(a);
        redos.clear();
    }

    /** Undoes the latest step and moves it to the redo history; does nothing when there is none. */
    public void undo() {
        if (undos.isEmpty()) return;
        Action a = undos.pop();
        a.undo();
        redos.push(a);
    }

    /** Makes the latest undone step again; does nothing when there is none. */
    public void redo() {
        if (redos.isEmpty()) return;
        Action a = redos.pop();
        a.redo();
        undos.push(a);
    }

    /** Whether there is a step to undo, even one whose light is gone. */
    public boolean canUndo() { return !undos.isEmpty(); }
    /** Whether there is an undone step to make again, even one whose light is gone. */
    public boolean canRedo() { return !redos.isEmpty(); }

    /** Drops every undone step, as a new step does: what they would put back has been changed since. */
    public void clearRedo() {
        redos.clear();
    }

    /** A step that puts a light's properties back to {@code before} on undo, and on redo sets again
     *  the values that differ between {@code before} and {@code after}, on this client's copy and on
     *  the server. A redo leaves every other value as the light has it then, so a change a command
     *  made to one of those since the undo stays. {@link PropsSnapshot#fittedTo} keeps the
     *  light's Camera Relative setting, and its current name when the old one is taken or not valid.
     *  The brightness and colour are part of the step only when the edit set them
     *  ({@code brightnessEdited}, {@code colorEdited}) and they differ between the two snapshots, so
     *  a fade, group toggle or timeline end the server made during the edit is not undone with it.
     *  A light that is gone by then is skipped. {@code resync} refreshes whatever editor is open once
     *  a step is applied; it may be null. */
    static Action propsAction(Runnable resync, PropsSnapshot before, PropsSnapshot after,
                              boolean brightnessEdited, boolean colorEdited) {
        boolean stepsBrightness = brightnessEdited && Float.compare(before.brightness(), after.brightness()) != 0;
        boolean stepsColor = colorEdited && (Float.compare(before.r(), after.r()) != 0
                || Float.compare(before.g(), after.g()) != 0 || Float.compare(before.b(), after.b()) != 0);
        return new Action() {
            public void undo() { applyProps(resync, before, stepsBrightness, stepsColor); }
            public void redo() {
                LuminaryLight light = LuminaryModClient.getLight(after.id());
                applyProps(resync, light == null ? after : onto(PropsSnapshot.of(light), before, after),
                        stepsBrightness, stepsColor);
            }
        };
    }

    // ---- comparing snapshots, part by part ----

    /** The snapshot's parts in the order the record declares them. */
    private static final java.lang.reflect.RecordComponent[] PROPS_PARTS = PropsSnapshot.class.getRecordComponents();

    private static Object part(PropsSnapshot s, int i) {
        try {
            return PROPS_PARTS[i].getAccessor().invoke(s);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Can't read " + PROPS_PARTS[i].getName(), e);
        }
    }

    /** {@code now} with every value that differs between {@code from} and {@code to} set to
     *  {@code to}'s. */
    static PropsSnapshot onto(PropsSnapshot now, PropsSnapshot from, PropsSnapshot to) {
        Object[] args = new Object[PROPS_PARTS.length];
        Class<?>[] types = new Class<?>[PROPS_PARTS.length];
        for (int i = 0; i < PROPS_PARTS.length; i++) {
            types[i] = PROPS_PARTS[i].getType();
            Object t = part(to, i);
            args[i] = java.util.Objects.equals(part(from, i), t) ? part(now, i) : t;
        }
        try {
            return PropsSnapshot.class.getDeclaredConstructor(types).newInstance(args);
        } catch (ReflectiveOperationException e) {
            return to;
        }
    }

    /** Equal, a number within a rounding step: values that came back through the server may have
     *  been normalised or rounded on the way. */
    static boolean near(Object a, Object b) {
        if (a instanceof Float x && b instanceof Float y) return nearFloat(x, y);
        return java.util.Objects.equals(a, b);
    }

    static boolean nearFloat(float a, float b) {
        if (Float.compare(a, b) == 0) return true;
        return Math.abs(a - b) <= 1e-4f * Math.max(1f, Math.max(Math.abs(a), Math.abs(b)));
    }

    /**
     * Before a redo of a {@link #propsAction} step: true when the light still holds, in every value
     * the step changed, what its undo put back, or the step's own value (the server's copy of the
     * edit may reach this client after the undo). False when a command, another player or a command
     * block has set one of them since, as the redo would write over that. The brightness and colour
     * count only when the step set them. A light that is gone counts as unchanged.
     */
    static boolean propsUnchanged(PropsSnapshot before, PropsSnapshot after, boolean brightnessEdited, boolean colorEdited) {
        LuminaryLight light = LuminaryModClient.getLight(before.id());
        if (light == null) return true;
        boolean brightness = brightnessEdited && Float.compare(before.brightness(), after.brightness()) != 0;
        boolean color = colorEdited && (Float.compare(before.r(), after.r()) != 0
                || Float.compare(before.g(), after.g()) != 0 || Float.compare(before.b(), after.b()) != 0);
        PropsSnapshot now = PropsSnapshot.of(light), was = before.fittedTo(light);
        for (int i = 0; i < PROPS_PARTS.length; i++) {
            String n = PROPS_PARTS[i].getName();
            if (!brightness && n.equals("brightness")) continue;
            if (!color && (n.equals("r") || n.equals("g") || n.equals("b"))) continue;
            Object a = part(after, i);
            if (java.util.Objects.equals(part(before, i), a)) continue;   // not a value the step changed
            Object c = part(now, i);
            if (!near(c, part(was, i)) && !near(c, a)) return false;
        }
        return true;
    }

    /**
     * True when {@code now} matches {@code was} (fitted to the light) in every value but the id and
     * Camera Relative, the brightness only with {@code brightness}, the colour only with
     * {@code color}, and the aim only with {@code aim}.
     */
    static boolean sameProps(PropsSnapshot now, PropsSnapshot was, LuminaryLight light,
                             boolean brightness, boolean color, boolean aim) {
        PropsSnapshot fitted = was.fittedTo(light);
        for (int i = 0; i < PROPS_PARTS.length; i++) {
            String n = PROPS_PARTS[i].getName();
            if (n.equals("id") || n.equals("cameraRelative")) continue;
            if (!brightness && n.equals("brightness")) continue;
            if (!color && (n.equals("r") || n.equals("g") || n.equals("b"))) continue;
            if (!aim && (n.equals("dx") || n.equals("dy") || n.equals("dz"))) continue;
            if (!near(part(now, i), part(fitted, i))) return false;
        }
        return true;
    }

    /** Before a redo of a {@link #posAction} step: true when the light is still where its undo put
     *  it, or where the step put it (not shown here yet). A light that is gone, whose Camera Relative
     *  setting changed since, or that moves by itself (it rides an entity or plays a timeline) counts
     *  as unchanged. */
    static boolean posUnchanged(PosSnapshot before, PosSnapshot after) {
        LuminaryLight light = LuminaryModClient.getLight(before.id());
        if (light == null || light.isCameraRelative() != before.cameraRelative() || UndoSteps.movesByItself(light)) {
            return true;
        }
        Vec3 p = light.getPosition();
        return p.distanceToSqr(before.pos()) < 1e-6 || p.distanceToSqr(after.pos()) < 1e-6;
    }

    /** Puts {@code snap}, fitted to the light as it is now, on this client's copy and sends it, the
     *  brightness and colour only when {@code brightness} and {@code color} say so. A light that is
     *  gone is skipped. */
    static void applyProps(Runnable resync, PropsSnapshot snap, boolean brightness, boolean color) {
        LuminaryLight light = LuminaryModClient.getLight(snap.id());
        if (light == null) return;
        PropsSnapshot fitted = snap.fittedTo(light);
        fitted.applyTo(light, brightness, color);
        if (resync != null) resync.run();
        net.luminary.network.ClientNet.toServer(fitted.toPacket(brightness, color));
    }

    /** A step that moves a light back to {@code before} on undo and to {@code after} on redo, on this
     *  client's copy and on the server. If the light's Camera Relative setting has changed since, the
     *  same place is measured the way the light stores it now. A light that is gone by then is
     *  skipped. {@code resync} as for {@link #propsAction}. */
    static Action posAction(Runnable resync, PosSnapshot before, PosSnapshot after) {
        return new Action() {
            public void undo() { applyPosition(resync, before); }
            public void redo() { applyPosition(resync, after); }
        };
    }

    /** Moves the light to {@code snap}'s place on this client's copy and on the server, measured the
     *  way the light stores its position now. A light that is gone is skipped. */
    static void applyPosition(Runnable resync, PosSnapshot snap) {
        LuminaryLight light = LuminaryModClient.getLight(snap.id());
        if (light == null) return;
        Vec3 pos = snap.pos();
        // Camera Relative changed since: the same place, measured the way the light is now.
        if (snap.cameraRelative() != light.isCameraRelative()) {
            Vec3 cam = net.minecraft.client.Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            pos = light.isCameraRelative() ? pos.subtract(cam) : pos.add(cam);
        }
        light.setPosition(pos);
        if (resync != null) resync.run();
        net.luminary.network.ClientNet.toServer(new UpdateLightPositionC2SPacket(
            snap.id(), pos.x, pos.y, pos.z));
    }
}
