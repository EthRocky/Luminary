package net.luminary.render;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.luminary.LuminaryModClient;
import net.luminary.light.LuminaryLight;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * What the flare and the dust ask about a light, worked out the same way as the light buffer in
 * {@link SsboUploader}, so they agree with what this client actually lights: solo, the distance cull,
 * lights hidden for this client, per-player overrides, group tints and scene blends. The shadow pick
 * uses it too, so only lights this client draws take a shadow slot.
 */
public final class ShownLight {

    private ShownLight() {}

    /** The cheap check first, so a world with none of a feature turned on costs one flag per light. */
    static boolean anyHas(java.util.function.Predicate<LuminaryLight> feature) {
        for (LuminaryLight l : LuminaryModClient.getLights()) {
            if (feature.test(l)) return true;
        }
        return false;
    }

    /** The lights this client lights right now: only the soloed one if there is one, otherwise those
     *  past the distance cull, less any hidden for this player. A new list each call. */
    public static List<LuminaryLight> all() {
        List<LuminaryLight> base;
        java.util.UUID solo = LuminaryModClient.getSoloedId();
        if (solo != null) {
            LuminaryLight l = LuminaryModClient.getLight(solo);
            base = l != null ? Collections.singletonList(l) : Collections.emptyList();
        } else {
            base = LightCuller.visible(LuminaryModClient.getLights());
        }
        List<LuminaryLight> out = new ArrayList<>(base.size());
        for (LuminaryLight l : base) {
            LuminaryModClient.PlayerLightOverride o = LuminaryModClient.getMyLightOverride(l.getId());
            if (o == null || !o.hidden()) out.add(l);
        }
        return out;
    }

    /** The light's world position as of the frame's {@link LightAim} pass. A camera-relative light
     *  stores an offset, so {@code camera} is added to it. */
    static Vec3 position(LuminaryLight l, Vec3 camera) {
        return l.isCameraRelative() ? camera.add(l.getRenderPosition()) : l.getRenderPosition();
    }

    /** The same for this moment. On 26.x the HUD pass runs before the frame's {@link LightAim} does, and a sync replaces the
     *  light with one that has no render position yet, so a flare on an attached light asks the entity itself. */
    static Vec3 positionNow(LuminaryLight l, Vec3 camera, float partial) {
        Vec3 attached = LightAim.attachedPosition(l, partial);
        Vec3 base = attached != null ? attached : l.getRenderPosition();
        return l.isCameraRelative() ? camera.add(base) : base;
    }

    /** The brightness this client uses: a per-player override if set, times the scene blend weight. */
    public static float brightness(LuminaryLight l) {
        LuminaryModClient.PlayerLightOverride o = LuminaryModClient.getMyLightOverride(l.getId());
        float b = o != null && o.brightness() != null ? o.brightness() : l.getBrightness();
        Float blend = LuminaryModClient.getBlendWeight(l.getId());
        return blend != null ? b * blend : b;
    }

    /** Whether this client shows the light at all right now: solo and per-player hiding. */
    static boolean isShown(java.util.UUID id) {
        java.util.UUID solo = LuminaryModClient.getSoloedId();
        if (solo != null && !solo.equals(id)) return false;
        LuminaryModClient.PlayerLightOverride o = LuminaryModClient.getMyLightOverride(id);
        return o == null || !o.hidden();
    }

    /** How strong the light's colour is, 0 for black, so a black or dim light has no flare or dust either. */
    static float colourStrength(LuminaryLight l) {
        float[] raw = rawColour(l);
        return Math.min(1f, Math.max(raw[0], Math.max(raw[1], raw[2])));
    }

    /** The light's colour scaled so its strongest channel is 1, since brightness is carried apart from it. */
    static float[] hue(LuminaryLight l) {
        float[] c = rawColour(l);
        float m = Math.max(c[0], Math.max(c[1], c[2]));
        return m > 1e-4f ? new float[]{c[0] / m, c[1] / m, c[2] / m} : new float[]{1f, 1f, 1f};
    }

    private static float[] rawColour(LuminaryLight l) {
        LuminaryModClient.PlayerLightOverride o = LuminaryModClient.getMyLightOverride(l.getId());
        float r = (o != null && o.r() != null ? o.r() : l.getR()) * l.getBrightR();
        float g = (o != null && o.g() != null ? o.g() : l.getG()) * l.getBrightG();
        float b = (o != null && o.b() != null ? o.b() : l.getB()) * l.getBrightB();
        if (l.getGroup() != null) {
            float[] tint = LuminaryModClient.getGroupTint(l.getGroup());
            if (tint != null) { r *= tint[0]; g *= tint[1]; b *= tint[2]; }
        }
        return new float[]{r, g, b};
    }

    /** The light's aim as a unit vector, straight down when it has none, as {@link SsboUploader} sends it. */
    static Vec3 direction(LuminaryLight l) {
        Vec3 d = l.getRenderDirection();
        double len = d.length();
        return len > 1.0e-4 ? d.scale(1.0 / len) : new Vec3(0, -1, 0);
    }

    /** The same for this moment, for the same reason as {@link #positionNow}: on 26.x the HUD pass comes before the frame's aim. */
    static Vec3 directionNow(LuminaryLight l) {
        Vec3 d = LightAim.lastAim(l);
        double len = d.length();
        return len > 1.0e-4 ? d.scale(1.0 / len) : new Vec3(0, -1, 0);
    }

    /** How far from its centre a light can reach anything, whatever its shape. */
    static double outerReach(LuminaryLight l) {
        boolean custom = l.getFalloffMethod() == LuminaryLight.FalloffMethod.CUSTOM;
        double spread = Math.max(0f, custom ? l.getSeedSpread() : (1f - l.getHardness()) * 2f);
        double radius = Math.max(0.001f, l.getRadius());
        if (l.getType() != LuminaryLight.Type.AREA) return radius + spread;
        double halfW = (l.getWidth() > 0.001f ? l.getWidth() : radius) * 0.5 + spread;
        double halfH = (l.getHeight() > 0.001f ? l.getHeight() : radius) * 0.5 + spread;
        return Math.sqrt(halfW * halfW + halfH * halfH + (radius + spread) * (radius + spread));
    }

    /** Where to test the line from a point in the air to a light: its centre, or for a panel, straight back along its beam, since a panel's rays are parallel. */
    static Vec3 lineEnd(LuminaryLight l, Vec3 lightPos, Vec3 point) {
        if (l.getType() != LuminaryLight.Type.AREA) return lightPos;
        Vec3 n = direction(l);
        return point.subtract(n.scale(point.subtract(lightPos).dot(n)));
    }

    /** How strongly a light reaches a point in the air, 0 outside its shape. Same shapes as the shader's surface pass. */
    static float reach(LuminaryLight l, Vec3 lightPos, Vec3 point) {
        boolean custom = l.getFalloffMethod() == LuminaryLight.FalloffMethod.CUSTOM;
        float exp = Math.max(0.1f, custom ? l.getFalloffExponent() : 0.5f + l.getHardness() * 2.5f);
        float spread = Math.max(0f, custom ? l.getSeedSpread() : (1f - l.getHardness()) * 2f);
        float radius = Math.max(0.001f, l.getRadius());
        float absolute = l.getAbsoluteMul();
        Vec3 v = point.subtract(lightPos);
        double dist = v.length();
        return switch (l.getType()) {
            case POINT -> {
                if (dist > radius + spread) yield 0f;
                yield fade((float) dist, spread, radius, exp, absolute);
            }
            case DIRECTIONAL -> {
                if (dist > radius + spread || dist < 1e-3) yield 0f;
                float c = (float) (v.dot(direction(l)) / dist);
                float outer = (float) Math.cos(Math.toRadians(l.getAngle()));
                if (c < outer) yield 0f;
                float inner = l.getInnerAngle() < 0.05f
                        ? outer + (1f - outer) * 0.15f
                        : Math.max((float) Math.cos(Math.toRadians(l.getInnerAngle())), outer + 0.001f);
                yield smooth(outer, inner, c) * fade((float) dist, spread, radius, exp, absolute);
            }
            default -> {
                Vec3 n = direction(l);
                double along = v.dot(n);
                if (along <= 1e-4 || along > radius + spread) yield 0f;
                Vec3 up = Math.abs(n.y) < 0.999 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
                Vec3 tangent = up.cross(n).normalize();
                Vec3 bitangent = n.cross(tangent);
                double roll = Math.toRadians(l.getRoll());
                double cr = Math.cos(roll), sr = Math.sin(roll);
                Vec3 inPlane = v.subtract(n.scale(along));
                float halfW = (l.getWidth() > 0.001f ? l.getWidth() : radius) * 0.5f;
                float halfH = (l.getHeight() > 0.001f ? l.getHeight() : radius) * 0.5f;
                float x = (float) Math.abs(inPlane.dot(tangent.scale(cr).add(bitangent.scale(sr))));
                float y = (float) Math.abs(inPlane.dot(bitangent.scale(cr).subtract(tangent.scale(sr))));
                if (x > halfW + spread || y > halfH + spread) yield 0f;
                yield edge(x, halfW, spread, exp, absolute) * edge(y, halfH, spread, exp, absolute) * fade((float) along, spread, radius, exp, absolute);
            }
        };
    }

    private static float fade(float dist, float spread, float radius, float exp, float absolute) {
        float a = (float) Math.pow(Math.max(0f, 1f - Math.max(0f, dist - spread) / radius), exp);
        return a + (1f - a) * absolute;
    }

    /** Across a panel: full inside its half size, then down to nothing over the spread. */
    private static float edge(float from, float half, float spread, float exp, float absolute) {
        float a = (float) Math.pow(Math.max(0f, 1f - Math.max(0f, from - half) / Math.max(spread, 0.001f)), exp);
        return a + (1f - a) * absolute;
    }

    /** GLSL's smoothstep: 0 at {@code edge0}, 1 at {@code edge1}, an S-curve between. */
    static float smooth(float edge0, float edge1, float x) {
        float t = Math.max(0f, Math.min(1f, (x - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }

    /** Whether nothing solid sits between two points. Glass does not count. The last stretch is
     *  skipped, so a light tucked inside a lamp block still reaches past it, even out through a
     *  corner of the block, which is 0.87 from its centre. */
    static boolean clearLine(Level level, Vec3 from, Vec3 to, Entity viewer) {
        Vec3 d = to.subtract(from);
        double len = d.length();
        if (len < 1.1) return true;
        Vec3 end = to.subtract(d.scale(0.9 / len));
        return level.clip(new ClipContext(from, end, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, viewer))
                .getType() == HitResult.Type.MISS;
    }
}
