package net.luminary.render;

import net.luminary.light.LuminaryLight;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Client-side distance cull: a light only matters if its glow can reach a rendered block, i.e. it
 * sits within view distance plus its own reach of the camera. The reach is the one the shaders test
 * (luminary_reach): radius plus seed spread, and for an area panel its half width and height too, as a
 * wide panel lights well past its radius. At that boundary the light's contribution to the nearest
 * visible block is zero, so culling never pops.
 */
public final class LightCuller {

    private LightCuller() {}

    /** How far a light's light goes from its position, in blocks, as luminary_reach in the shaders works it out
     *  from what SsboUploader sends. */
    static double reach(LuminaryLight l) {
        double spread = l.getFalloffMethod() == LuminaryLight.FalloffMethod.CUSTOM
                ? Math.max(0f, l.getSeedSpread()) : (1f - l.getHardness()) * 2f;
        double r = Math.max(0f, l.getRadius());
        double reach = r + Math.max(0.0, spread);
        if (l.getType() == LuminaryLight.Type.AREA) {
            double hw = l.getWidth() > 0.001f ? l.getWidth() * 0.5 : r * 0.5;
            double hh = l.getHeight() > 0.001f ? l.getHeight() * 0.5 : r * 0.5;
            reach = Math.sqrt(reach * reach + (hw + spread) * (hw + spread) + (hh + spread) * (hh + spread));
        }
        return Double.isFinite(reach) ? reach : Double.MAX_VALUE;
    }

    /** The subset of {@code lights} whose glow can reach a rendered block this frame. */
    public static List<LuminaryLight> visible(Collection<LuminaryLight> lights) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gameRenderer == null || mc.options == null) {
            return new ArrayList<>(lights);
        }
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        double range = mc.options.renderDistance().get() * 16.0;
        List<LuminaryLight> out = new ArrayList<>(lights.size());
        for (LuminaryLight l : lights) {
            Vec3 pos = l.isCameraRelative()
                    ? cam.add(l.getRenderPosition())
                    : l.getRenderPosition();
            double reach = range + reach(l);
            if (cam.distanceToSqr(pos) <= reach * reach) out.add(l);
        }
        return out;
    }
}
