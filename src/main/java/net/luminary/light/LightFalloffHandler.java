package net.luminary.light;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Plays every light's animations on the server: a playing timeline, or else a fade, flicker or
 * pulse, then timed aim swings, cone changes and moves, entity attachment and entity tracking. A
 * light that changed goes to {@link LightManager#markUpdated}, which syncs it to the clients in its level and
 * marks it to be saved; one whose only change was a flicker or pulse tick is synced without being
 * marked. Also holds the ease curves and the rig maths that the client uses too.
 */
public class LightFalloffHandler {

    private static final Random RANDOM = new Random();

    /**
     * Advances every light by one server tick. Call on the server thread, once per tick; does nothing
     * before {@link LightManager} is set up. Pulses keep time by the overworld's game time.
     */
    public static void tick(MinecraftServer server) {
        LightManager manager = LightManager.get();
        if (manager == null) return;

        long worldTime = server.overworld().getGameTime();

        for (LuminaryLight light : new ArrayList<>(manager.getAllLights())) {
            // A flicker or pulse tick only moves the brightness, which lights.json doesn't need: the
            // file keeps the effect and the base it swings around, and the first tick after a restart
            // sets a new level anyway. So those ticks sync without marking the file to be saved, and
            // everything else that moves here (a fade, a timeline, a move, a rig) still marks it.
            boolean changed = false;
            boolean toSave = false;

            // AnimSequence takes priority over FalloffProfile looping animations
            if (light.getAnimSequence() != null && light.isAnimSeqPlaying()) {
                toSave |= tickAnimSequence(light);
            } else {
                LuminaryLight.FalloffProfile fp = light.getFalloff();
                switch (fp.getMode()) {
                    case TRIGGERED -> toSave |= tickTriggered(light, fp);
                    case FLICKER   -> changed |= tickFlicker(light, fp);
                    case PULSE     -> changed |= tickPulse(light, fp, worldTime);
                    default        -> { }
                }
            }

            toSave |= tickDirectionAnim(light);
            toSave |= tickConeAnim(light);
            toSave |= tickPositionFade(light);
            toSave |= tickEntityAttachment(light, server);
            toSave |= tickEntityTracking(light, server);

            if (toSave) manager.markUpdated(light);
            else if (changed) manager.markAnimated(light);
        }
    }

    private static boolean tickTriggered(LuminaryLight light, LuminaryLight.FalloffProfile fp) {
        int remaining = light.getFadeRemainingTicks();
        int duration = fp.getDurationTicks();
        if (remaining <= 0 && duration > 0) return false;   // no fade running
        // A fade with no length lands at its target at once: dividing by its 0 ticks would give
        // infinity or not a number.
        boolean last = remaining <= 1 || duration <= 0;

        float newBrightness;
        if (duration <= 0) {
            newBrightness = fp.getTargetBrightness();
        } else {
            // Clamped, so ticks left beyond the length can't push the level past where it started.
            float rawProgress = Math.max(0f, Math.min(1f, 1f - ((float) (remaining - 1) / duration)));
            float t = applyEase(rawProgress, fp.getEaseCurve());
            newBrightness = light.getFadeStartBrightness()
                    + (fp.getTargetBrightness() - light.getFadeStartBrightness()) * t;
        }
        light.setBrightness(newBrightness);
        light.setFadeRemainingTicks(last ? 0 : remaining - 1);

        if (last) {
            // Idle again, but keep the waveform / phase / ease the light was configured with.
            LuminaryLight.FalloffProfile idle = new LuminaryLight.FalloffProfile();
            idle.setWaveformType(fp.getWaveformType());
            idle.setPhaseOffset(fp.getPhaseOffset());
            idle.setEaseCurve(fp.getEaseCurve());
            light.setFalloff(idle);
            // A fade back up (scene activate, fade in) brings back the flicker/pulse it parked.
            // Any target but 0 counts: below 0 is a light absorber coming back.
            if (fp.getTargetBrightness() != 0f && light.hasParkedAnimation()) light.resumeParkedAnimation();
        }
        return true;
    }

    private static boolean tickFlicker(LuminaryLight light, LuminaryLight.FalloffProfile fp) {
        float base = loopBase(fp);
        float delta = (RANDOM.nextFloat() * 2f - 1f) * fp.getAmplitude();
        light.setBrightness(sameSideAs(base, base + delta));
        return true;
    }

    /** The level a flicker or pulse swings around: its base, below 0 an absorber's, or 1 for a base
     *  of 0. */
    private static float loopBase(LuminaryLight.FalloffProfile fp) {
        return fp.getTargetBrightness() != 0f ? fp.getTargetBrightness() : 1f;
    }

    /** A swing never crosses 0: around a lit level it stops at 0 going down, and around an absorber
     *  (below 0) it stops at 0 going up, so an absorber never flashes light. */
    private static float sameSideAs(float base, float level) {
        return base > 0f ? Math.max(0f, level) : Math.min(0f, level);
    }

    private static boolean tickPulse(LuminaryLight light, LuminaryLight.FalloffProfile fp, long worldTime) {
        float base = loopBase(fp);
        int period = Math.max(1, fp.getPeriodTicks());
        double effectivePhase = fp.getPhaseOffset() + light.getRandPhaseOffset();
        double t = ((worldTime + effectivePhase * period) % period) / (double) period;
        float wave = computeWaveform(fp.getWaveformType(), t);
        light.setBrightness(sameSideAs(base, base + wave * fp.getAmplitude()));
        return true;
    }

    // t is 0.0 to 1.0 representing position within one period
    private static float computeWaveform(LuminaryLight.FalloffProfile.WaveformType type, double t) {
        return switch (type) {
            case SINE        -> (float) Math.sin(2.0 * Math.PI * t);
            case SQUARE      -> t < 0.5 ? 1f : -1f;
            case SAWTOOTH    -> (float) (2.0 * t - 1.0);
            case TRIANGLE    -> t < 0.5 ? (float) (4.0 * t - 1.0) : (float) (3.0 - 4.0 * t);
            case RANDOM_STEP -> RANDOM.nextFloat() * 2f - 1f;
        };
    }


    private static boolean tickAnimSequence(LuminaryLight light) {
        LuminaryLight.AnimSequence seq = light.getAnimSequence();
        if (seq == null || seq.keyframes.isEmpty()) return false;

        int tick = light.getAnimSeqTick();
        int total = seq.getTotalTicks();

        if (tick > total) {
            if (seq.loop) {
                tick = 0;
                light.setAnimSeqTick(0);
            } else {
                // Played once to the end: the light keeps the last frame as its own look, and
                // clients are told the timeline has stopped.
                light.setAnimSeqPlaying(false);
                return true;
            }
        }

        List<LuminaryLight.AnimKeyframe> sorted = seq.getSorted();
        LuminaryLight.AnimKeyframe prev = null, next = null;
        for (LuminaryLight.AnimKeyframe kf : sorted) {
            if (kf.tickOffset <= tick) prev = kf;
            if (kf.tickOffset > tick && next == null) next = kf;
        }

        if (prev == null) {
            LuminaryLight.AnimKeyframe first = sorted.get(0);
            light.setBrightness(first.brightness);
            light.setColor(first.r, first.g, first.b);
        } else if (next == null) {
            light.setBrightness(prev.brightness);
            light.setColor(prev.r, prev.g, prev.b);
        } else {
            int span = next.tickOffset - prev.tickOffset;
            float raw = span > 0 ? (float) (tick - prev.tickOffset) / span : 1f;
            float t = applyEase(raw, prev.ease);
            light.setBrightness(prev.brightness + (next.brightness - prev.brightness) * t);
            light.setColor(
                prev.r + (next.r - prev.r) * t,
                prev.g + (next.g - prev.g) * t,
                prev.b + (next.b - prev.b) * t
            );
        }

        // Position interpolation, only if 2+ keyframes carry pos data
        List<LuminaryLight.AnimKeyframe> posKfs = new ArrayList<>();
        for (LuminaryLight.AnimKeyframe k : sorted) if (k.hasPos()) posKfs.add(k);
        if (posKfs.size() >= 2) {
            LuminaryLight.AnimKeyframe pPrev = null, pNext = null;
            for (LuminaryLight.AnimKeyframe k : posKfs) {
                if (k.tickOffset <= tick) pPrev = k;
                if (k.tickOffset > tick && pNext == null) pNext = k;
            }
            if (pPrev != null && pNext != null) {
                int span = pNext.tickOffset - pPrev.tickOffset;
                float rawT = span > 0 ? (float)(tick - pPrev.tickOffset) / span : 1f;
                float t = applyEase(rawT, pPrev.ease);
                light.setPosition(new Vec3(
                        pPrev.posX + (pNext.posX - pPrev.posX) * t,
                        pPrev.posY + (pNext.posY - pPrev.posY) * t,
                        pPrev.posZ + (pNext.posZ - pPrev.posZ) * t));
            } else if (pPrev != null) {
                light.setPosition(new Vec3(pPrev.posX, pPrev.posY, pPrev.posZ));
            }
        }

        // Direction interpolation: SLERP between keyframes carrying dir data
        List<LuminaryLight.AnimKeyframe> dirKfs = new ArrayList<>();
        for (LuminaryLight.AnimKeyframe k : sorted) if (k.hasDir()) dirKfs.add(k);
        if (dirKfs.size() >= 2) {
            LuminaryLight.AnimKeyframe dPrev = null, dNext = null;
            for (LuminaryLight.AnimKeyframe k : dirKfs) {
                if (k.tickOffset <= tick) dPrev = k;
                if (k.tickOffset > tick && dNext == null) dNext = k;
            }
            if (dPrev != null && dNext != null) {
                int span = dNext.tickOffset - dPrev.tickOffset;
                float rawT = span > 0 ? (float)(tick - dPrev.tickOffset) / span : 1f;
                float t = applyEase(rawT, dPrev.ease);
                Vec3 a = new Vec3(dPrev.dirX, dPrev.dirY, dPrev.dirZ).normalize();
                Vec3 b = new Vec3(dNext.dirX, dNext.dirY, dNext.dirZ).normalize();
                light.setDirection(slerp(a, b, t));
            } else if (dPrev != null) {
                light.setDirection(new Vec3(dPrev.dirX, dPrev.dirY, dPrev.dirZ).normalize());
            }
        }

        light.setAnimSeqTick(tick + 1);
        return true;
    }


    private static boolean tickDirectionAnim(LuminaryLight light) {
        if (!light.isDirAnimActive()) return false;
        int remaining = light.getDirAnimTicksRemaining();
        if (remaining <= 0) {
            if (light.getDirAnimTarget() != null) light.setDirection(light.getDirAnimTarget());
            light.setDirAnimActive(false);
            return true;
        }
        int duration = light.getDirAnimDuration();
        float raw = duration > 0 ? 1f - ((float) (remaining - 1) / duration) : 1f;
        float t = applyEase(raw, light.getDirAnimEase());
        Vec3 result = slerp(light.getDirAnimStart(), light.getDirAnimTarget(), t);
        light.setDirection(result);
        light.setDirAnimTicksRemaining(remaining - 1);
        return true;
    }

    /** Turns direction a toward b by the fraction t of the angle between them. Timed turns,
     *  direction keyframes and the client's aim easing all use it. Exact opposites have no unique
     *  great circle; they turn about the vertical (or X when aimed straight up or down). */
    public static Vec3 slerp(Vec3 a, Vec3 b, double t) {
        if (a == null || b == null) return b != null ? b : Vec3.ZERO;
        double la = a.length(), lb = b.length();
        if (lb < 1e-8) return la < 1e-8 ? b : a.scale(1.0 / la);   // no target heading: stay put
        if (la < 1e-8) return b.scale(1.0 / lb);
        a = a.scale(1.0 / la);
        b = b.scale(1.0 / lb);
        Vec3 axis = a.cross(b);
        double sin = axis.length();
        double cos = a.dot(b);
        if (sin < 1e-6) {
            if (cos > 0) return b;
            Vec3 ref = Math.abs(a.y) < 0.99 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
            axis = ref.subtract(a.scale(a.dot(ref)));   // the part of ref square to a, at least 0.14 long
            axis = axis.scale(1.0 / axis.length());
            sin = 0;
            cos = -1;
        } else {
            axis = axis.scale(1.0 / sin);   // by hand: Vec3.normalize gives zero below 1e-5
        }
        double angle = Math.atan2(sin, cos) * t;
        Vec3 side = axis.cross(a);   // square to a, in the turning plane, on b's side
        Vec3 r = a.scale(Math.cos(angle)).add(side.scale(Math.sin(angle)));
        return r.scale(1.0 / r.length());
    }


    private static boolean tickConeAnim(LuminaryLight light) {
        if (!light.isConeAnimActive()) return false;
        int remaining = light.getConeAnimTicksRemaining();
        if (remaining <= 0) {
            light.setAngle(light.getConeAnimTarget());
            light.setConeAnimActive(false);
            return true;
        }
        int duration = light.getConeAnimDuration();
        float raw = duration > 0 ? 1f - ((float) (remaining - 1) / duration) : 1f;
        float t = applyEase(raw, LuminaryLight.FalloffProfile.EaseCurve.LINEAR);
        light.setAngle(light.getConeAnimStart() + (light.getConeAnimTarget() - light.getConeAnimStart()) * t);
        light.setConeAnimTicksRemaining(remaining - 1);
        return true;
    }


    private static boolean tickPositionFade(LuminaryLight light) {
        int remaining = light.getPosFadeRemainingTicks();
        if (remaining <= 0) return false;

        Vec3 start  = light.getPosFadeStartPos();
        Vec3 target = light.getPosFadeTargetPos();
        if (start == null || target == null) return false;

        float raw = 1f - ((float) (remaining - 1) / light.getPosFadeDurationTicks());
        light.setPosition(start.lerp(target, (double) applyEase(raw, light.getPosFadeEase())));
        light.setPosFadeRemainingTicks(remaining - 1);
        return true;
    }


    /** Entity attachment: the light rides its entity (position from offset, aim from the rotation
     *  mode) and goes with it into another dimension. This is the 20 Hz authoritative fallback;
     *  clients re-rig per frame via LightAim. */
    private static boolean tickEntityAttachment(LuminaryLight light, MinecraftServer server) {
        if (light.getAttachedEntityId() == null) {
            if (light.getAttachedEntityNetId() != -1) { light.setAttachedEntityNetId(-1); return true; }
            return false;
        }

        Entity target = findEntity(server, light.getAttachedEntityId());

        if (target == null) {
            // Entity unloaded / dead: the light freezes where it was until the entity returns.
            if (light.getAttachedEntityNetId() != -1) { light.setAttachedEntityNetId(-1); return true; }
            return false;
        }

        boolean changed = false;
        // The entity went through a portal or was teleported: the light follows it, and the sync
        // tells the players of the old dimension to drop it.
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> entityLevel = target.level().dimension();
        if (!entityLevel.equals(light.getDimension())) {
            light.setDimension(entityLevel);
            changed = true;
        }
        if (light.getAttachedEntityNetId() != target.getId()) {
            light.setAttachedEntityNetId(target.getId());
            changed = true;
        }

        float yaw = target.getYRot();
        Vec3 pos = target.position().add(attachWorldOffset(light, offsetYaw(target)));
        if (!pos.equals(light.getPosition())) {
            light.setPosition(pos);
            changed = true;
        }

        switch (light.getAttachRot()) {
            case HEADLAMP -> {
                Vec3 look = target.getViewVector(1.0f);
                if (look.lengthSqr() > 1e-6) {
                    changed |= setDirectionIfChanged(light, LuminaryLight.applyAngleOffset(
                            look, light.getAttachYawOff(), light.getAttachPitchOff()));
                }
            }
            case RELATIVE -> {
                Vec3 rel = light.getAttachRelDir();
                if (rel != null && rel.lengthSqr() > 1e-6) {
                    changed |= setDirectionIfChanged(light, LuminaryLight.applyAngleOffset(
                            yawToWorld(rel, yaw), light.getAttachYawOff(), light.getAttachPitchOff()));
                }
            }
            case FIXED -> { }
        }
        return changed;
    }

    /** Writes the direction only when it actually moved, so stationary rigs don't
     *  broadcast an unchanged light 20 times a second to every client. */
    private static boolean setDirectionIfChanged(LuminaryLight light, Vec3 dir) {
        Vec3 cur = light.getDirection();
        if (cur != null && cur.distanceToSqr(dir) < 1e-8) return false;
        light.setDirection(dir);
        return true;
    }

    /** The yaw an offset turns by: the way the entity looks, which is what the clients draw with. A mob
     *  that looks round turns its head and leaves its own yaw as it was. A player's head follows their own
     *  yaw on their next tick, so that yaw is the newer one. */
    public static float offsetYaw(Entity entity) {
        return entity instanceof net.minecraft.world.entity.player.Player ? entity.getYRot() : entity.getViewYRot(1.0f);
    }

    /** The attach offset in world space: local offsets rotate with the entity's yaw (+Z = forward). */
    public static Vec3 attachWorldOffset(LuminaryLight light, float yawDeg) {
        Vec3 off = light.getAttachOffset();
        return light.isAttachLocalOffset() ? yawToWorld(off, yawDeg) : off;
    }

    /**
     * Puts the light in headlamp mode, with an offset that turns with the entity. An offset fixed in the
     * world becomes the same place seen from the way the entity faces now, so the light doesn't move until
     * the entity turns. False when the light is attached to an entity that isn't loaded: the mode is set,
     * but with no facing to go by the offset stays as it was.
     */
    public static boolean setHeadlamp(LuminaryLight light, MinecraftServer server) {
        light.setAttachRot(LuminaryLight.AttachRot.HEADLAMP);
        if (light.isAttachLocalOffset()) return true;
        if (light.getAttachedEntityId() != null) {
            Entity target = findEntity(server, light.getAttachedEntityId());
            if (target == null) return false;
            light.setAttachOffset(worldToYawLocal(light.getAttachOffset(), offsetYaw(target)));
        }
        light.setAttachLocalOffset(true);
        return true;
    }

    /** Rotate an entity-local vector (+Z = the way the entity faces) into world space. */
    public static Vec3 yawToWorld(Vec3 local, float yawDeg) {
        return local.yRot((float) -Math.toRadians(yawDeg));
    }

    /** Rotate a world-space vector into entity-local space (inverse of {@link #yawToWorld}). */
    public static Vec3 worldToYawLocal(Vec3 world, float yawDeg) {
        return world.yRot((float) Math.toRadians(yawDeg));
    }

    /** The loaded entity with this UUID, searching every world; null if absent or unloaded. */
    public static Entity findEntity(MinecraftServer server, java.util.UUID id) {
        if (id == null) return null;
        for (ServerLevel world : server.getAllLevels()) {
            Entity e = world.getEntity(id);
            if (e != null) return e;
        }
        return null;
    }

    /** The loaded entity with this UUID in {@code level} alone; null for a null level or id, or when
     *  it is not loaded there. */
    public static Entity findEntityIn(ServerLevel level, java.util.UUID id) {
        if (level == null || id == null) return null;
        return level.getEntity(id);
    }

    private static boolean tickEntityTracking(LuminaryLight light, MinecraftServer server) {
        if (light.getTrackedEntityId() == null) {
            // Not tracking, so make sure clients stop client-side aiming.
            if (light.getTrackedEntityNetId() != -1) { light.setTrackedEntityNetId(-1); return true; }
            return false;
        }

        // Only in the light's own level: the network id goes to clients in that level, and the same
        // id names some other entity, or none, in any other level.
        Entity target = findEntityIn(server.getLevel(light.getDimension()), light.getTrackedEntityId());

        if (target == null) {
            // Entity unloaded / dead / in another dimension: clear the client aim so it eases back to
            // the stored direction.
            if (light.getTrackedEntityNetId() != -1) { light.setTrackedEntityNetId(-1); return true; }
            return false;
        }

        boolean changed = false;
        // Ship the entity's network id so clients can aim every frame at its interpolated position.
        if (light.getTrackedEntityNetId() != target.getId()) {
            light.setTrackedEntityNetId(target.getId());
            changed = true;
        }
        // Keep the authoritative direction fresh too (fallback for clients that can't resolve the entity).
        Vec3 toTarget = target.position().subtract(light.getPosition());
        if (toTarget.lengthSqr() >= 1e-6) {
            changed |= setDirectionIfChanged(light, toTarget.normalize());
        }
        return changed;
    }


    /**
     * Shapes progress {@code t}, 0..1, by the ease curve; null works as LINEAR. Returns 0 at 0 and 1
     * at 1.
     */
    public static float applyEase(float t, LuminaryLight.FalloffProfile.EaseCurve ease) {
        if (ease == null) return t;
        return switch (ease) {
            case LINEAR      -> t;
            case EASE_IN     -> t * t;
            case EASE_OUT    -> t * (2f - t);
            case EASE_IN_OUT -> t < 0.5f ? 2f * t * t : -1f + (4f - 2f * t) * t;
        };
    }
}
