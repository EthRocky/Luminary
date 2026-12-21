package net.luminary.render;

//? if <1.21.3 {
import net.irisshaders.iris.gl.sampler.GlSampler;

/** Iris only grew the shared NEAREST/LINEAR sampler constants in 1.8.1 (the MC 1.21.3
 *  builds), so the older Iris builds construct the same two samplers lazily here. */
public final class LuminarySamplers {
    private LuminarySamplers() {}

    private static GlSampler nearest, linear;

    /** The shared nearest-filtering sampler, made on first use. Render thread only. */
    public static GlSampler nearest() {
        if (nearest == null) nearest = new GlSampler(false, false, false, false);
        return nearest;
    }

    /** The shared linear-filtering sampler, made on first use. Render thread only. */
    public static GlSampler linear() {
        if (linear == null) linear = new GlSampler(true, false, false, false);
        return linear;
    }
}
//?}
