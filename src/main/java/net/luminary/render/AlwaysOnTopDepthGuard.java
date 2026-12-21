package net.luminary.render;

//? if >=26.1 {

/*import com.mojang.blaze3d.systems.RenderSystem;
import net.luminary.LuminaryMod;
import net.luminary.render.shadow.SpotlightShadowBaker;
//? if >=26.3 {
/^import com.mojang.renderpearl.api.textures.GpuTexture;
^///?} else {
import com.mojang.blaze3d.textures.GpuTexture;
//?}

/^*
 * Keeps the game's main depth buffer intact across vanilla's "always on top" gizmo pass while a
 * shader pack is running.
 *
 * <p>On 26.x the wireframes and gizmo go through vanilla's gizmo collector. The copy of each line
 * that shows through walls, and the light name tags, are "always on top" gizmos. Vanilla draws
 * those by clearing the main depth buffer to far and drawing over the top. Without shaders that is
 * harmless, because nothing reads that depth again this frame.
 *
 * <p>With Iris it isn't. The main depth texture is the pack's depthtex0, and Iris runs the pack's
 * composite passes after this pass. Photon compares depthtex0 with depthtex1 to find water and other
 * translucent surfaces, and uses it for fog distance. A cleared depthtex0 makes every pixel look like a
 * translucent surface at the far plane, so water drops out and fog washes the view out.
 *
 * <p>So, only while a shader pack is in use, we copy the depth aside just before vanilla clears it
 * and copy it back once the always-on-top draws are done. The lines and name tags have already gone
 * into colour by then, so they still read through walls, and the pack sees the depth it would have
 * seen with the visualiser off. Without a shader pack none of this runs and vanilla is untouched.
 *
 * <p>Exists on 26.1 and later, on both loaders. {@code AlwaysOnTopDepthMixin} calls it on the render
 * thread.
 *^/
public final class AlwaysOnTopDepthGuard {

    /^* Our copy of the depth. Kept between frames and only remade when the window size changes. *^/
    private static GpuTexture saved;
    /^* The depth texture we copied from this frame, or null when there is nothing to put back. *^/
    private static GpuTexture target;
    private static boolean warned;

    private AlwaysOnTopDepthGuard() {}

    /^* Copy {@code depth} aside. Called right before the always-on-top pass clears it. *^/
    public static void save(GpuTexture depth) {
        target = null;
        if (depth == null || depth.isClosed() || !SpotlightShadowBaker.shadersActive()) return;
        try {
            int w = depth.getWidth(0), h = depth.getHeight(0);
            if (saved == null || saved.isClosed() || saved.getWidth(0) != w || saved.getHeight(0) != h
                    || !saved.getFormat().equals(depth.getFormat())) {
                if (saved != null && !saved.isClosed()) saved.close();
                // 15 is copy source, copy destination, sampled and attachment: the usage the game
                // gives its own depth textures, so copying is allowed in both directions.
                saved = RenderSystem.getDevice().createTexture("Luminary depth under gizmos", 15,
                        depth.getFormat(), w, h, 1, 1);
            }
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(depth, saved, 0, 0, 0, 0, 0, w, h);
            target = depth;
        } catch (Throwable t) {
            // If the copy can't be made we simply don't restore, as if this guard weren't here.
            target = null;
            warnOnce(t);
        }
    }

    /^* Put the saved depth back. Called once the always-on-top draws are finished. *^/
    public static void restore() {
        GpuTexture into = target;
        target = null;
        if (into == null || saved == null || into.isClosed() || saved.isClosed()) return;
        try {
            int w = Math.min(into.getWidth(0), saved.getWidth(0));
            int h = Math.min(into.getHeight(0), saved.getHeight(0));
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(saved, into, 0, 0, 0, 0, 0, w, h);
        } catch (Throwable t) {
            warnOnce(t);
        }
    }

    private static void warnOnce(Throwable t) {
        if (warned) return;
        warned = true;
        LuminaryMod.LOGGER.warn("Luminary: couldn't keep the depth buffer under the wireframes; "
                + "water may drop out behind them with shaders on.", t);
    }
}
*///?}
