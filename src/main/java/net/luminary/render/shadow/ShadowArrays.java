package net.luminary.render.shadow;

import net.luminary.LuminaryMod;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

/**
 * What the spot and point shadow arrays share: making an array texture with a check that GL had the
 * memory for it, the glass colour format with its fallback, and the GL limit on array layers. Render
 * thread only.
 */
final class ShadowArrays {

    /** Glass colour: three packed floats in 4 bytes a texel, linear, with no alpha. */
    static final int PACKED_COLOUR = GL30.GL_R11F_G11F_B10F;
    /** The fallback when a driver can't draw into the packed format: half floats, 8 bytes a texel. */
    static final int HALF_COLOUR = GL30.GL_RGBA16F;

    // The glass colour format in use. It drops to HALF_COLOUR for the session once a framebuffer with the
    // packed format comes out incomplete.
    private static int colourFormat = PACKED_COLOUR;
    private static int maxLayers = -1;

    private ShadowArrays() {}

    /** The glass colour format the arrays are made with. */
    static int colourFormat() {
        return colourFormat;
    }

    /** Called when a glass framebuffer with the packed format came out incomplete: later arrays use half
     *  floats. Returns false when they already did, so the caller knows the fallback didn't help. */
    static boolean dropToHalfFloats() {
        if (colourFormat == HALF_COLOUR) return false;
        colourFormat = HALF_COLOUR;
        LuminaryMod.LOGGER.warn("Luminary: this driver can't draw glass shadows into packed float textures; "
                + "using half floats, which take a little more video memory");
        return true;
    }

    /** Bytes one texel takes across a map's three layers: depth, glass depth (both 24 bit, padded to 4)
     *  and glass colour. */
    static int bytesPerTexel() {
        return 8 + (colourFormat == PACKED_COLOUR ? 4 : 8);
    }

    /** GL_MAX_ARRAY_TEXTURE_LAYERS, read once. */
    static int maxLayers() {
        if (maxLayers < 0) maxLayers = Math.max(1, GL11.glGetInteger(GL30.GL_MAX_ARRAY_TEXTURE_LAYERS));
        return maxLayers;
    }

    /** Clears any GL errors left from before, so the next read is about the call that follows. A caller
     *  that has written to an array it made reads {@link #outOfMemory} before making the next one, as this
     *  throws away an out of memory error that first write raised. */
    static void drainErrors() {
        for (int i = 0; i < 32 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) {
            // nothing: each read clears one
        }
    }

    /** True when GL reports it ran out of memory since the last read. Clears every error it reads. */
    static boolean outOfMemory() {
        boolean oom = false;
        for (int i = 0; i < 32; i++) {
            int err = GL11.glGetError();
            if (err == GL11.GL_NO_ERROR) break;
            if (err == GL11.GL_OUT_OF_MEMORY) oom = true;
        }
        return oom;
    }

    /**
     * A new array texture of {@code layers} layers of {@code res} x {@code res}, bound to
     * GL_TEXTURE_2D_ARRAY, or -1 when GL ran out of memory making it (its name is deleted again).
     */
    static int makeArray(int internalFormat, int format, int type, int res, int layers, boolean linear) {
        int tex = GL11.glGenTextures();
        GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, tex);
        drainErrors();
        GL12.glTexImage3D(GL30.GL_TEXTURE_2D_ARRAY, 0, internalFormat, res, res, layers, 0, format, type, (ByteBuffer) null);
        if (outOfMemory()) {
            GL11.glDeleteTextures(tex);
            return -1;
        }
        int filter = linear ? GL11.GL_LINEAR : GL11.GL_NEAREST;
        GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MIN_FILTER, filter);
        GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MAG_FILTER, filter);
        GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        return tex;
    }

    /** The glass colour array in the current format, cleared later by the caller. */
    static int makeColourArray(int res, int layers) {
        int fmt = colourFormat;
        return makeArray(fmt, GL11.GL_RGB, fmt == PACKED_COLOUR ? GL30.GL_HALF_FLOAT : GL11.GL_FLOAT, res, layers, true);
    }
}
