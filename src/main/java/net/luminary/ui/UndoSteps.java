package net.luminary.ui;

import net.luminary.LuminaryModClient;
import net.luminary.light.LuminaryLight;
import net.luminary.light.LuminaryLight.AnimKeyframe;
import net.luminary.light.LuminaryLight.AnimSequence;
import net.luminary.light.LuminaryLight.FalloffProfile;
import net.luminary.network.ClientNet;
import net.luminary.network.packets.PlayAnimSeqC2SPacket;
import net.luminary.network.packets.SetAnimSequenceC2SPacket;
import net.luminary.network.packets.SetGoboC2SPacket;
import net.luminary.network.packets.SetLightLinkC2SPacket;
import net.luminary.network.packets.UpdateLightAnimationC2SPacket;
import net.luminary.network.packets.UpdateLightDirectionC2SPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * What an editor undo step puts back on a light beyond the property and position bursts that
 * {@link UndoStack} records: the animation, the timeline, the gobo, the link, the attach and track
 * rig and the aim, taken from this client's copy of the light before the edit went out. Every value is
 * the light's own setting, never a frame of a flicker, pulse or timeline. Render thread only.
 */
final class UndoSteps {

    private UndoSteps() {}

    /** The parts of a light a step can put back. DIRECTION is the aim alone, put back after the rig,
     *  without the other properties. */
    enum Facet { PROPS, POSITION, ANIMATION, TIMELINE, GOBO, LINK, RIG, DIRECTION }

    /** The parts of the rig a step changed. Its undo sends them whatever this client's copy says, as
     *  the copy may not show the change yet: a drag's offset goes out only when the drag ends, and a
     *  command's echo takes a round trip. */
    enum RigPart { ATTACH, OFFSET, MODE, ANGLES, TRACK }

    /** A light's flicker, pulse or fade settings. */
    record AnimState(int mode, float amplitude, int periodTicks, int waveform, float phase, int ease) {
        static AnimState of(LuminaryLight l) {
            FalloffProfile fp = l.getFalloff();
            return new AnimState(fp.getMode().ordinal(), fp.getAmplitude(), fp.getPeriodTicks(),
                    fp.getWaveformType().ordinal(), fp.getPhaseOffset(), fp.getEaseCurve().ordinal());
        }

        /** The packet that puts it back. A fade in flight goes back as no animation: only the server
         *  starts a fade, and the brightness is put back with the properties. */
        UpdateLightAnimationC2SPacket packet(UUID id) {
            return packet(id, true);
        }

        /** {@link #packet(UUID)}, for a step that may put no properties back: with {@code endFade}
         *  false a fade in flight goes back as TRIGGERED, which the server takes as its waveform,
         *  phase and ease only, so a fade still running carries on. Ended, it would leave the light
         *  at the level the fade had reached, with nothing to put the level back. */
        UpdateLightAnimationC2SPacket packet(UUID id, boolean endFade) {
            boolean fade = mode == FalloffProfile.Mode.TRIGGERED.ordinal();
            int m = fade && endFade ? FalloffProfile.Mode.NONE.ordinal() : mode;
            return new UpdateLightAnimationC2SPacket(id, m, amplitude, periodTicks, waveform, phase, ease);
        }
    }

    /** A light's timeline (null for none) and whether it was playing. */
    record SeqState(AnimSequence seq, boolean playing) {
        static SeqState of(LuminaryLight l) {
            AnimSequence s = l.getAnimSequence();
            return new SeqState(copy(s), s != null && l.isAnimSeqPlaying());
        }
    }

    /**
     * The attach and track rig: the entity ridden (null for none), its offset, whether the offset turns
     * with the entity, the aim mode and the aim offsets, and the entity aimed at. {@code tracking} is
     * whether the light aimed at an entity at all; {@code tracked} is that entity, or null when this
     * client did not have it loaded.
     */
    record RigState(UUID attached, Vec3 offset, boolean local, LuminaryLight.AttachRot rot,
                    float yawOff, float pitchOff, boolean tracking, UUID tracked) {
        static RigState of(LuminaryLight l) {
            int net = l.getTrackedEntityNetId();
            UUID tracked = null;
            Minecraft mc = Minecraft.getInstance();
            if (net >= 0 && mc.level != null) {
                Entity e = mc.level.getEntity(net);
                if (e != null) tracked = e.getUUID();
            }
            return new RigState(l.getAttachedEntityId(), l.getAttachOffset(), l.isAttachLocalOffset(),
                    l.getAttachRot(), l.getAttachYawOff(), l.getAttachPitchOff(), net >= 0, tracked);
        }
    }

    /** The parts of one light a step took; the ones it did not take are null (or -1 and "" for the gobo). */
    record LightState(UUID id, UndoStack.PropsSnapshot props, UndoStack.PosSnapshot pos, AnimState anim,
                      SeqState seq, int goboIndex, String goboName, UUID link, RigState rig, Vec3 dir) {
        static LightState of(LuminaryLight l, Set<Facet> facets) {
            return new LightState(l.getId(),
                    facets.contains(Facet.PROPS) ? UndoStack.PropsSnapshot.of(l) : null,
                    facets.contains(Facet.POSITION) ? UndoStack.PosSnapshot.of(l) : null,
                    facets.contains(Facet.ANIMATION) ? AnimState.of(l) : null,
                    facets.contains(Facet.TIMELINE) ? SeqState.of(l) : null,
                    facets.contains(Facet.GOBO) ? l.getGoboIndex() : -1,
                    facets.contains(Facet.GOBO) ? l.getGoboName() : "",
                    facets.contains(Facet.LINK) ? l.getLinkedLightId() : null,
                    facets.contains(Facet.RIG) ? RigState.of(l) : null,
                    facets.contains(Facet.DIRECTION) ? l.getDirection() : null);
        }
    }

    /** The lights with these ids as this client has them, in the order given; a light it does not
     *  have is left out. */
    static Map<UUID, LightState> capture(Collection<UUID> ids, Set<Facet> facets) {
        Map<UUID, LightState> out = new LinkedHashMap<>();
        for (UUID id : ids) {
            if (id == null || out.containsKey(id)) continue;
            LuminaryLight l = LuminaryModClient.getLight(id);
            if (l != null) out.put(id, LightState.of(l, facets));
        }
        return out;
    }

    static EnumSet<Facet> facets(Facet first, Facet... rest) {
        return EnumSet.of(first, rest);
    }

    /** {@link #restore(Collection, Set, boolean, boolean, boolean, Set, Consumer, Runnable)} for an edit
     *  that did not go across to linked partners, with no rig part sent regardless. */
    static void restore(Collection<LightState> states, Set<Facet> facets, boolean brightness, boolean color,
                        Consumer<String> command, Runnable resync) {
        restore(states, facets, brightness, color, false, EnumSet.noneOf(RigPart.class), command, resync);
    }

    /**
     * Puts every light in {@code states} back to its state there, for the facets given: the properties
     * (the brightness and colour only when {@code brightness} and {@code color} say so), the
     * animation, the properties again (a stopped loop leaves its level, which the properties then put
     * right), the timeline, the gobo, the link, the rig, the aim (unless the rig put back sets it) and
     * last the position, which a rig change moves. A light that is gone or locked is skipped.
     * <p>
     * The server passes a property or animation packet on a linked light to its partner as well. With
     * {@code mirror} (the edit itself went across that way: the properties sent to every selected
     * light) the first light, the one the edit was made on, goes last, so its own values are the ones
     * that stay. Without it (a preset, an Anim tab preset, a command, a group or scene control) each
     * linked light is unlinked while it is put back and linked again after, so a partner keeps its own
     * values, or gets its own back when the step holds it too. Linking copies nothing.
     * <p>
     * The rig parts in {@code rigParts} are sent whatever this client's copy shows (see RigPart); the
     * rest only where the copy differs. Commands go out through {@code command}, naming each light as
     * it is called now.
     */
    static void restore(Collection<LightState> states, Set<Facet> facets, boolean brightness, boolean color,
                        boolean mirror, Set<RigPart> rigParts, Consumer<String> command, Runnable resync) {
        List<LightState> order = new ArrayList<>(states);
        java.util.Collections.reverse(order);
        boolean props = facets.contains(Facet.PROPS);
        boolean anim = facets.contains(Facet.ANIMATION);
        List<UUID[]> relink = new ArrayList<>();
        if (!mirror && (props || anim)) {
            Set<UUID> unlinked = new HashSet<>();
            for (LightState s : order) {
                if (!usable(s.id()) || unlinked.contains(s.id())) continue;
                UUID partner = LuminaryModClient.getLight(s.id()).getLinkedLightId();
                if (partner == null) continue;
                // A locked partner refuses both; the server then passes nothing on to it anyway.
                ClientNet.toServer(new SetLightLinkC2SPacket(s.id(), false, new UUID(0, 0)));
                unlinked.add(s.id());
                unlinked.add(partner);
                relink.add(new UUID[] { s.id(), partner });
            }
        }
        for (LightState s : order) {
            if (!usable(s.id())) continue;
            if (props && s.props() != null) UndoStack.applyProps(null, s.props(), brightness, color);
            // Without the properties (a waveform, phase or ease run) a fade in flight is left to run.
            if (anim && s.anim() != null) ClientNet.toServer(s.anim().packet(s.id(), props && s.props() != null));
            if (props && anim && s.props() != null) UndoStack.applyProps(null, s.props(), brightness, color);
            if (facets.contains(Facet.TIMELINE) && s.seq() != null) {
                LuminaryPaneTimeline.applySeqFromHistory(s.id(), s.seq().seq(), s.seq().playing());
            }
            if (facets.contains(Facet.GOBO)) ClientNet.toServer(new SetGoboC2SPacket(s.id(), s.goboIndex(), s.goboName()));
        }
        for (UUID[] pair : relink) ClientNet.toServer(new SetLightLinkC2SPacket(pair[0], true, pair[1]));
        if (facets.contains(Facet.LINK)) {
            for (LightState s : order) {
                if (!usable(s.id())) continue;
                if (s.link() == null) ClientNet.toServer(new SetLightLinkC2SPacket(s.id(), false, new UUID(0, 0)));
                else if (LuminaryModClient.getLight(s.link()) != null) ClientNet.toServer(new SetLightLinkC2SPacket(s.id(), true, s.link()));
            }
        }
        for (LightState s : order) {
            if (!usable(s.id())) continue;
            LuminaryLight light = LuminaryModClient.getLight(s.id());
            if (facets.contains(Facet.RIG) && s.rig() != null) restoreRig(light, s.rig(), rigParts, command);
            // After the rig: a rig still tracking or turning the light would set the aim over it, and
            // one that does neither leaves the aim as it is.
            RigState rig = s.rig() != null ? s.rig() : RigState.of(light);
            if (facets.contains(Facet.DIRECTION) && s.dir() != null && !rig.tracking()
                    && (rig.attached() == null || rig.rot() == LuminaryLight.AttachRot.FIXED)) {
                light.setDirection(s.dir());
                ClientNet.toServer(new UpdateLightDirectionC2SPacket(s.id(), s.dir().x, s.dir().y, s.dir().z));
            }
            if (facets.contains(Facet.POSITION) && s.pos() != null
                    && (s.rig() == null || s.rig().attached() == null)) {
                UndoStack.applyPosition(null, s.pos());
            }
        }
        if (resync != null) resync.run();
    }

    private static boolean usable(UUID id) {
        LuminaryLight l = LuminaryModClient.getLight(id);
        return l != null && !l.isLocked();
    }

    /** The rig commands that turn the light's rig into {@code to}. A part in {@code parts} (one the step
     *  changed) is always sent, as this client's copy may not show the change yet; any other only
     *  where the copy differs, as each command is a chat line. A new attachment sends its offset, aim
     *  mode and angles too. */
    private static void restoreRig(LuminaryLight light, RigState to, Set<RigPart> parts, Consumer<String> command) {
        if (light == null) return;
        RigState now = RigState.of(light);
        String n = light.getName();
        if (to.attached() == null) {
            if (now.attached() != null || parts.contains(RigPart.ATTACH)) command.accept("luminary light detach " + n);
        } else {
            boolean attach = parts.contains(RigPart.ATTACH) || !to.attached().equals(now.attached());
            if (attach) {
                command.accept("luminary light attach " + n + " " + to.attached() + " "
                        + num(to.offset().x) + " " + num(to.offset().y) + " " + num(to.offset().z));
            }
            // The mode goes before the offset, as headlamp makes the offset turn with the entity. One fixed
            // in the world is sent again after it.
            boolean mode = attach || parts.contains(RigPart.MODE) || to.rot() != now.rot();
            if (mode) command.accept("luminary light attachmode " + n + " " + to.rot().name().toLowerCase(Locale.ROOT));
            boolean undone = mode && to.rot() == LuminaryLight.AttachRot.HEADLAMP && !to.local();
            if (attach || undone || parts.contains(RigPart.OFFSET) || !to.offset().equals(now.offset()) || to.local() != now.local()) {
                command.accept("luminary light attachoffset " + n + " " + num(to.offset().x) + " "
                        + num(to.offset().y) + " " + num(to.offset().z) + (to.local() ? " local" : " world"));
            }
            if (attach || parts.contains(RigPart.ANGLES)
                    || Float.compare(to.yawOff(), now.yawOff()) != 0 || Float.compare(to.pitchOff(), now.pitchOff()) != 0) {
                command.accept("luminary light attachangles " + n + " "
                        + num(Math.max(-180f, Math.min(180f, to.yawOff()))) + " "
                        + num(Math.max(-90f, Math.min(90f, to.pitchOff()))));
            }
        }
        boolean track = parts.contains(RigPart.TRACK);
        if (!to.tracking()) {
            if (now.tracking() || track) command.accept("luminary light trackstop " + n);
        } else if (to.tracked() != null && (track || !to.tracked().equals(now.tracked()))) {
            command.accept("luminary light trackentity " + n + " " + to.tracked());
        }
    }

    // ---- before a redo: is what the undo put back still there? ----

    /** True while something besides the light's own setting turns its aim: it tracks an entity, rides
     *  one that turns it, plays a timeline or turns to a new aim. */
    static boolean aimMovesByItself(LuminaryLight l) {
        return l.getTrackedEntityNetId() >= 0
                || (l.getAttachedEntityId() != null && l.getAttachRot() != LuminaryLight.AttachRot.FIXED)
                || l.isAnimSeqPlaying() || l.isDirAnimActive();
    }

    /** True while something besides the light's own setting moves it: it rides an entity or plays a
     *  timeline. */
    static boolean movesByItself(LuminaryLight l) {
        return l.getAttachedEntityId() != null || l.isAnimSeqPlaying();
    }

    /**
     * Before a redo: true when every light in {@code before} still holds, in the facets given, what the
     * step's undo put back, being the values in {@code before}, or those it had when the undo ran
     * ({@code from}, null when unknown), as what the undo sent may not show here yet. False when a
     * command, another player or a command block has changed one since, as the redo would write over
     * that. Each facet may match either. A light that is gone counts as unchanged (the step passes it
     * over). The brightness and colour count only with {@code brightness} and {@code color}. Values the
     * light changes by itself are not compared: the aim while it tracks, turns with an entity or plays
     * a timeline, the position while it rides an entity or plays a timeline, and whether a timeline
     * still plays. A fade counts as no animation.
     */
    static boolean unchangedSince(Map<UUID, LightState> before, Map<UUID, LightState> from,
                                  Set<Facet> facets, boolean brightness, boolean color) {
        for (LightState b : before.values()) {
            LuminaryLight l = LuminaryModClient.getLight(b.id());
            if (l == null) continue;
            LightState now = LightState.of(l, facets);
            LightState f = from == null ? null : from.get(b.id());
            for (Facet facet : facets) {
                if (same(facet, now, b, l, brightness, color)) continue;
                if (f != null && same(facet, now, f, l, brightness, color)) continue;
                return false;
            }
        }
        return true;
    }

    private static boolean same(Facet facet, LightState now, LightState was, LuminaryLight l,
                                boolean brightness, boolean color) {
        return switch (facet) {
            case PROPS -> now.props() == null || was.props() == null
                    || UndoStack.sameProps(now.props(), was.props(), l, brightness, color, !aimMovesByItself(l));
            case POSITION -> now.pos() == null || was.pos() == null || movesByItself(l)
                    || now.pos().cameraRelative() != was.pos().cameraRelative()
                    || now.pos().pos().distanceToSqr(was.pos().pos()) < 1e-6;
            case ANIMATION -> now.anim() == null || was.anim() == null || sameAnim(now.anim(), was.anim());
            case TIMELINE -> now.seq() == null || was.seq() == null || sameSeq(now.seq().seq(), was.seq().seq());
            case GOBO -> now.goboIndex() == was.goboIndex() && Objects.equals(now.goboName(), was.goboName());
            case LINK -> Objects.equals(now.link(), was.link());
            case RIG -> now.rig() == null || was.rig() == null || sameRig(now.rig(), was.rig());
            case DIRECTION -> now.dir() == null || was.dir() == null || aimMovesByItself(l)
                    || now.dir().distanceToSqr(was.dir()) < 1e-6;
        };
    }

    private static boolean sameAnim(AnimState a, AnimState b) {
        int none = FalloffProfile.Mode.NONE.ordinal(), fade = FalloffProfile.Mode.TRIGGERED.ordinal();
        int ma = a.mode() == fade ? none : a.mode(), mb = b.mode() == fade ? none : b.mode();
        return ma == mb && UndoStack.nearFloat(a.amplitude(), b.amplitude()) && a.periodTicks() == b.periodTicks()
                && a.waveform() == b.waveform() && UndoStack.nearFloat(a.phase(), b.phase()) && a.ease() == b.ease();
    }

    /** The details of an attachment count only while attached; the entity tracked only when this
     *  client knows it on both sides. Commands round the offsets and angles to 4 places. */
    private static boolean sameRig(RigState a, RigState b) {
        if (!Objects.equals(a.attached(), b.attached()) || a.tracking() != b.tracking()) return false;
        if (a.tracked() != null && b.tracked() != null && !a.tracked().equals(b.tracked())) return false;
        if (a.attached() == null) return true;
        return a.offset().distanceToSqr(b.offset()) < 1e-6 && a.local() == b.local() && a.rot() == b.rot()
                && Math.abs(a.yawOff() - b.yawOff()) < 1e-3f && Math.abs(a.pitchOff() - b.pitchOff()) < 1e-3f;
    }

    /** The same keys, in the same order, the same loop and length; no timeline and one with no keys
     *  are the same. */
    static boolean sameSeq(AnimSequence a, AnimSequence b) {
        boolean noA = a == null || a.keyframes.isEmpty(), noB = b == null || b.keyframes.isEmpty();
        if (noA || noB) return noA == noB;
        if (a.loop != b.loop || a.durationTicks != b.durationTicks || a.keyframes.size() != b.keyframes.size()) return false;
        for (int i = 0; i < a.keyframes.size(); i++) {
            AnimKeyframe x = a.keyframes.get(i), y = b.keyframes.get(i);
            if (x.tickOffset != y.tickOffset || x.ease != y.ease
                    || !UndoStack.nearFloat(x.brightness, y.brightness)
                    || !UndoStack.nearFloat(x.r, y.r) || !UndoStack.nearFloat(x.g, y.g) || !UndoStack.nearFloat(x.b, y.b)
                    || !UndoStack.nearFloat(x.posX, y.posX) || !UndoStack.nearFloat(x.posY, y.posY)
                    || !UndoStack.nearFloat(x.posZ, y.posZ) || !UndoStack.nearFloat(x.dirX, y.dirX)
                    || !UndoStack.nearFloat(x.dirY, y.dirY) || !UndoStack.nearFloat(x.dirZ, y.dirZ)) {
                return false;
            }
        }
        return true;
    }

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.4f", v);
    }

    /** A deep copy of a timeline; null stays null. */
    static AnimSequence copy(AnimSequence s) {
        if (s == null) return null;
        AnimSequence c = new AnimSequence(s.loop);
        c.durationTicks = s.durationTicks;
        for (AnimKeyframe kf : s.keyframes) {
            AnimKeyframe k = new AnimKeyframe(kf.tickOffset, kf.brightness, kf.r, kf.g, kf.b, kf.ease);
            k.posX = kf.posX; k.posY = kf.posY; k.posZ = kf.posZ;
            k.dirX = kf.dirX; k.dirY = kf.dirY; k.dirZ = kf.dirZ;
            c.keyframes.add(k);
        }
        return c;
    }

    /** Sends {@code s} as the light's timeline (none for null or no keys), then starts it when
     *  {@code play} says so: a new timeline always arrives stopped. */
    static void sendSeq(UUID id, AnimSequence s, boolean play) {
        boolean has = s != null && !s.keyframes.isEmpty();
        List<SetAnimSequenceC2SPacket.KfData> list = new ArrayList<>();
        if (has) {
            for (AnimKeyframe kf : s.keyframes) {
                list.add(new SetAnimSequenceC2SPacket.KfData(
                        kf.tickOffset, kf.brightness, kf.r, kf.g, kf.b, kf.ease.ordinal(),
                        kf.posX, kf.posY, kf.posZ, kf.dirX, kf.dirY, kf.dirZ));
            }
        }
        ClientNet.toServer(new SetAnimSequenceC2SPacket(id, has, s == null || s.loop, s == null ? 0 : s.durationTicks, list));
        if (has && play) ClientNet.toServer(new PlayAnimSeqC2SPacket(id, true));
    }
}
