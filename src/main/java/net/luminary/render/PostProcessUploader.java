package net.luminary.render;

import net.luminary.LuminaryMod;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * Fills the small shader storage buffer at binding point {@link ShaderBuffers#POST} that the patched
 * shader pack's grading pass reads (LuminaryPostBuffer in luminary_post.glsl): exposure bias in EV,
 * then saturation, contrast and bloom multipliers, four floats in that order (std430). Render thread
 * only. The buffer only exists while a pack that reads it is in use (see {@link ShaderBuffers}).
 */
public class PostProcessUploader {

    private static final int BUFFER_BYTES  = 16; // 4 floats

    private static int ssboId = -1;

    /** Makes the buffer with neutral values. */
    private static void create() {
        ssboId = GL15.glGenBuffers();
        // Start neutral, not zeroed: saturation, contrast and bloom are multipliers, so zeros would
        // grey the image out until the first upload. Order matches luminary_post.glsl.
        ByteBuffer initBuf = MemoryUtil.memAlloc(BUFFER_BYTES);
        try {
            initBuf.putFloat(0f);   // exposure bias (EV)
            initBuf.putFloat(1f);   // saturation
            initBuf.putFloat(1f);   // contrast
            initBuf.putFloat(1f);   // bloom
            initBuf.flip();
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, ssboId);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, initBuf, GL15.GL_DYNAMIC_DRAW);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        } finally {
            MemoryUtil.memFree(initBuf);
        }
        LuminaryMod.LOGGER.info("Luminary post-process SSBO initialised at binding {}.", ShaderBuffers.POST);
    }

    /** Writes this frame's grading values. {@code exposureBias} is in EV added on top of the pack's
     *  own exposure (0 changes nothing); the other three multiply the pack's settings (1 changes
     *  nothing). Does nothing while the buffer doesn't exist ({@link ShaderBuffers#prepare}), unless Iris
     *  holds it ({@link ShaderBuffers#irisHolds}). */
    public static void upload(float exposureBias, float saturation, float contrast, float bloom) {
        if (ssboId == -1 && !ShaderBuffers.irisHolds()) return;
        ByteBuffer buf = MemoryUtil.memAlloc(BUFFER_BYTES);
        try {
            buf.putFloat(exposureBias);
            buf.putFloat(saturation);
            buf.putFloat(contrast);
            buf.putFloat(bloom);
            buf.flip();
            if (!ShaderBuffers.irisUpload(ShaderBuffers.POST, buf)) {
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, ssboId);
                GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, buf, GL15.GL_DYNAMIC_DRAW);
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            }
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    /** Binds the buffer to its point at the start of each world render, making it first if there is
     *  none, in case something else bound a buffer there since. Only {@link ShaderBuffers#prepare}
     *  calls this, once it knows the pack in use reads it. */
    static void ensureBound() {
        if (ssboId == -1) create();
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, ShaderBuffers.POST, ssboId);
    }

    /** Deletes the buffer, if there is one, which also unbinds it. Uploads do nothing afterwards until
     *  it is bound again. */
    static void cleanup() {
        if (ssboId != -1) {
            GL15.glDeleteBuffers(ssboId);
            ssboId = -1;
        }
    }
}
