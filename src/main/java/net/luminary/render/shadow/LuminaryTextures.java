package net.luminary.render.shadow;

//? if >=1.21.5 && <26.4 {

/*import com.mojang.blaze3d.opengl.GlTexture;
*///?}
import net.minecraft.client.Minecraft;
//? if <26.4 {
import net.minecraft.client.renderer.texture.AbstractTexture;
//?}
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;

/**
 * Resolves the raw GL texture handle behind a Minecraft {@link ResourceLocation}. Used by the coloured
 * glass pass to bind the block atlas so it can sample glass colour/alpha in the fragment shader. Also
 * holds the nearest sampler the shadow bake binds to texture unit 0 (see {@link #bindNearestSampler}).
 */
public final class LuminaryTextures {

    private LuminaryTextures() {}

    /** GL texture id for {@code id}, or 0 if the texture isn't loaded. */
    public static int glId(ResourceLocation id) {
//? if >=26.4 {
        /*net.minecraft.client.renderer.texture.TextureHandle t = Minecraft.getInstance().getTextureManager().getTexture(id);
        if (t == null) return 0;
        try {
            com.mojang.renderpearl.api.textures.GpuTexture tex = t.textureView().texture();
            java.lang.reflect.Method m = tex.getClass().getMethod("glId");
            m.setAccessible(true);
            return (int) m.invoke(tex);
        } catch (Throwable ignored) {   // not GL-backed / not yet uploaded
            return 0;
        }
*///?} else {
        AbstractTexture t = Minecraft.getInstance().getTextureManager().getTexture(id);
        if (t == null) return 0;
        try {
//? if <1.21.5 {
            return t.getId();
        } catch (Throwable ignored) {   // not yet uploaded
//?} else {

            /*return ((GlTexture) t.getTexture()).glId();
        } catch (Throwable ignored) {   // not GL-backed / not yet uploaded
*///?}
            return 0;
        }
//?}
    }

    /** GL texture id of the block atlas (minecraft:textures/atlas/blocks.png). */
    public static int blockAtlas() {
        return glId(TextureAtlas.LOCATION_BLOCKS);
    }

    private static int nearestSampler;
    private static int samplerSupport;   // 0 not checked yet, 1 available, -1 not available

    /**
     * True when GL sampler objects can be used: GL 3.3, or the ARB_sampler_objects extension on an
     * older context. 1.21 to 1.21.10 only ask for GL 3.2, although nearly every driver gives more.
     * From 1.21.11 the game binds sampler objects itself, so this is always true there. Checked once,
     * on the render thread with the game's GL context current.
     */
    public static boolean samplersAvailable() {
        if (samplerSupport == 0) {
            org.lwjgl.opengl.GLCapabilities caps = org.lwjgl.opengl.GL.getCapabilities();
            samplerSupport = caps.OpenGL33 || caps.GL_ARB_sampler_objects ? 1 : -1;
            if (samplerSupport < 0) {
                net.luminary.LuminaryMod.LOGGER.warn("Luminary: this OpenGL has no sampler objects (OpenGL 3.3 or "
                        + "ARB_sampler_objects), so the shadows of cutout blocks read the block texture with its mipmaps");
            }
        }
        return samplerSupport > 0;
    }

    /**
     * Binds a plain nearest, clamped sampler with no mipmaps to texture unit 0, so the next draw that
     * reads unit 0 tests only the level 0 texel GL_NEAREST picks, whatever filter the texture or a
     * leftover sampler would choose.
     *
     * <p>1.21.11 and 26.x read every texture through a separate sampler object, and whichever one is
     * left on a texture unit decides filtering and compare mode for the next draw there. The occluder
     * depth programs bind this one for their own draws on 26.x, so a sampler left over by the game or
     * by Iris can't change which texels they test. Before 1.21.5 the baker binds it around the game's
     * own cut-out block draw, whose shader reads the atlas with texture() and whose atlas is mipmapped.
     *
     * <p>Returns the sampler unit 0 had before, to put back afterwards, or -1 when sampler objects are
     * not available, in which case nothing was changed. Works whichever texture unit is active and
     * leaves the active unit as it found it, since before 1.21.5 the game keeps its own record of it.
     */
    public static int bindNearestSampler() {
        if (!samplersAvailable()) return -1;
        if (nearestSampler == 0) {
            nearestSampler = org.lwjgl.opengl.GL33.glGenSamplers();
            org.lwjgl.opengl.GL33.glSamplerParameteri(nearestSampler, org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
            org.lwjgl.opengl.GL33.glSamplerParameteri(nearestSampler, org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
            org.lwjgl.opengl.GL33.glSamplerParameteri(nearestSampler, org.lwjgl.opengl.GL11.GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            org.lwjgl.opengl.GL33.glSamplerParameteri(nearestSampler, org.lwjgl.opengl.GL11.GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        }
        int previous = unit0Sampler();
        org.lwjgl.opengl.GL33.glBindSampler(0, nearestSampler);   // names the unit, so the active one stays
        return previous;
    }

    /**
     * Puts back the sampler {@link #bindNearestSampler} replaced on unit 0, but only while unit 0 still
     * has the nearest one. A shader that bound its own sampler in between keeps it: Iris records the
     * samplers it binds and skips a bind its record says is already done, so putting ours back under
     * it would leave its record wrong. -1 (nothing was bound) does nothing. Leaves the active texture
     * unit as it found it.
     */
    public static void restoreSampler(int previous) {
        if (previous < 0 || nearestSampler == 0) return;
        if (unit0Sampler() == nearestSampler) org.lwjgl.opengl.GL33.glBindSampler(0, previous);
    }

    // The sampler bound to unit 0. GL only answers for the active unit, so unit 0 is made active for
    // the query and the unit that was active is put back exactly.
    private static int unit0Sampler() {
        int active = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL13.GL_ACTIVE_TEXTURE);
        if (active != org.lwjgl.opengl.GL13.GL_TEXTURE0) org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
        int sampler = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL33.GL_SAMPLER_BINDING);
        if (active != org.lwjgl.opengl.GL13.GL_TEXTURE0) org.lwjgl.opengl.GL13.glActiveTexture(active);
        return sampler;
    }
}
