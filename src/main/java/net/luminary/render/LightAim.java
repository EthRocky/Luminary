package net.luminary.render;

import net.luminary.light.LuminaryLight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Client-side per-frame rig driver. Runs once at the start of every world-render frame and writes
 * each light's render position and direction, which the SSBO, shadow baker and wireframe then read
 * via {@link LuminaryLight#getRenderPosition()} / {@link LuminaryLight#getRenderDirection()}.
 *
 *   1. Attached lights ride their entity's render-interpolated position (plus offset) every frame,
 *      and in RELATIVE / HEADLAMP modes their aim follows the entity's interpolated facing.
 *   2. Tracked lights aim exactly at the tracked entity's interpolated position: zero lag, none
 *      of the 20 Hz stepping you get from syncing the aim on the server tick.
 *   3. Every other direction change eases toward the authoritative value, so manual edits and
 *      keyframe animation glide instead of snapping to the next server sync.
 *
 * Smoothing state lives HERE, keyed by light id (not on the light object), because every server
 * sync replaces the client's LuminaryLight instance wholesale, which would wipe any state stored
 * on it (20 times a second for a tracked light).
 */
public final class LightAim {

    // Smoothing time constant (seconds) for the non-tracked fallback. Larger = smoother but laggier.
    private static final float SMOOTH_TAU = 0.08f;

    private static final Map<UUID, Vec3> SMOOTHED = new HashMap<>();
    private static final Map<UUID, Vec3> SMOOTHED_POS = new HashMap<>();
    private static long lastNanos = 0L;

    private LightAim() {}

    /** Writes this frame's render position and direction onto every light in {@code lights}, and
     *  forgets the smoothing state of lights no longer in it. {@code tickDelta} is the frame's partial
     *  tick, 0 to 1. Call once at the start of each world render, on the render thread. */
    public static void advanceAll(Collection<LuminaryLight> lights, float tickDelta) {
        long now = System.nanoTime();
        float dt = (lastNanos == 0L) ? (1f / 60f) : (now - lastNanos) / 1_000_000_000f;
        lastNanos = now;
        if (dt < 0f) dt = 0f;
        if (dt > 0.1f) dt = 0.1f;                       // clamp hitches / pauses so smoothing can't jump
        // Exponential ease: the same share of the gap closes per second whatever the frame rate.
        float alpha = 1f - (float) Math.exp(-dt / SMOOTH_TAU);

        Minecraft mc = Minecraft.getInstance();
        ClientLevel world = mc != null ? mc.level : null;

        for (LuminaryLight l : lights) {
            // --- position: attached lights ride the entity, everything else is authoritative ---
            Entity rig = resolve(l.getAttachedEntityNetId(), world);
            if (rig != null) {
                float yaw = rig.getViewYRot(tickDelta);
                Vec3 off = net.luminary.light.LightFalloffHandler.attachWorldOffset(l, yaw);
                Vec3 pos = rig.getPosition(tickDelta).add(off);
                l.setRenderPosition(pos);
                SMOOTHED_POS.put(l.getId(), pos);       // keep the ease seamless if the entity unloads
            } else if (l.getAttachedEntityId() != null) {
                // Attached, but the entity is outside this client's view. The server still moves
                // the light at 20 Hz, so ease toward it instead of stepping tick to tick.
                Vec3 auth = l.getPosition();
                Vec3 cur = SMOOTHED_POS.get(l.getId());
                Vec3 pos = cur == null ? auth : cur.lerp(auth, alpha);
                l.setRenderPosition(pos);
                SMOOTHED_POS.put(l.getId(), pos);
            } else {
                l.setRenderPosition(null);              // authoritative: exact, no smoothing lag
                SMOOTHED_POS.remove(l.getId());
            }

            // --- direction: rig rotation > tracked aim > smoothed authoritative ---
            Vec3 aim = rigAim(l, rig, tickDelta);
            if (aim == null) aim = trackedAim(l, world, tickDelta);
            if (aim == null) {
                Vec3 auth = l.getDirection();
                if (auth == null) continue;
                Vec3 cur = SMOOTHED.get(l.getId());
                aim = cur == null ? auth : net.luminary.light.LightFalloffHandler.slerp(cur, auth, alpha);
            }
            SMOOTHED.put(l.getId(), aim);
            l.setRenderDirection(aim);                  // stamped fresh every frame, so it survives object replacement
        }

        // Drop state for lights that no longer exist (delete / world change).
        if (SMOOTHED.size() > lights.size() || SMOOTHED_POS.size() > lights.size()) {
            java.util.Set<UUID> live = new java.util.HashSet<>();
            for (LuminaryLight l : lights) live.add(l.getId());
            SMOOTHED.keySet().retainAll(live);
            SMOOTHED_POS.keySet().retainAll(live);
        }
    }

    /** The aim this client last drew the light with. A sync replaces the light, which forgets its own copy until the next world render. */
    public static Vec3 lastAim(LuminaryLight l) {
        Vec3 aim = SMOOTHED.get(l.getId());
        return aim != null ? aim : l.getRenderDirection();
    }

    /** Where an attached light's entity puts it this moment, or null if it has none in view. */
    public static Vec3 attachedPosition(LuminaryLight l, float tickDelta) {
        Minecraft mc = Minecraft.getInstance();
        Entity rig = resolve(l.getAttachedEntityNetId(), mc != null ? mc.level : null);
        if (rig == null) return null;
        return rig.getPosition(tickDelta).add(net.luminary.light.LightFalloffHandler.attachWorldOffset(l, rig.getViewYRot(tickDelta)));
    }

    /** Aim from the attachment's rotation mode, or null if the mode doesn't drive the aim. */
    private static Vec3 rigAim(LuminaryLight l, Entity rig, float tickDelta) {
        if (rig == null) return null;
        switch (l.getAttachRot()) {
            case HEADLAMP -> {
                Vec3 look = rig.getViewVector(tickDelta);
                if (look.lengthSqr() < 1e-6) return null;
                return LuminaryLight.applyAngleOffset(
                        look.normalize(), l.getAttachYawOff(), l.getAttachPitchOff());
            }
            case RELATIVE -> {
                Vec3 rel = l.getAttachRelDir();
                if (rel == null || rel.lengthSqr() < 1e-6) return null;
                return LuminaryLight.applyAngleOffset(
                        net.luminary.light.LightFalloffHandler.yawToWorld(rel, rig.getViewYRot(tickDelta)).normalize(),
                        l.getAttachYawOff(), l.getAttachPitchOff());
            }
            default -> { return null; }
        }
    }

    private static Vec3 trackedAim(LuminaryLight l, ClientLevel world, float tickDelta) {
        Entity e = resolve(l.getTrackedEntityNetId(), world);
        if (e == null) return null;
        // Aim FROM the rigged position, so an attached+tracking light behaves as a follow spot.
        // Camera-relative lights store a camera OFFSET, not a world position.
        Vec3 origin = l.isCameraRelative()
                ? Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().add(l.getRenderPosition())
                : l.getRenderPosition();
        Vec3 aim = e.getPosition(tickDelta).subtract(origin);
        return aim.lengthSqr() < 1e-6 ? null : aim.normalize();
    }

    private static Entity resolve(int netId, ClientLevel world) {
        return (netId < 0 || world == null) ? null : world.getEntity(netId);
    }
}
