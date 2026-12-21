package net.luminary.render;

import net.luminary.patcher.ShaderPackPatcher;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * Keeps a pack another Luminary patched safe until it is patched again. Such a pack may read its lights
 * and grading at the old binding points, or at the current ones with GLSL that doesn't match what this
 * build writes, and a light volume pass that reads an unbound buffer can take the driver down. So while
 * one is in use an empty light list and neutral grading sit wherever its GLSL says it reads them. A pack
 * that couldn't be looked into gets the same at the old points, and at the current ones where nothing
 * else is bound: it may be a patch of any age. Render thread only, with the game's GL context current.
 */
final class OldPatchBuffers {

    private static int lights = -1;
    private static int post = -1;

    private OldPatchBuffers() {}

    /** Makes and binds the buffers for a pack another Luminary patched, or one that couldn't be looked
     *  into, and frees them for any other. A point past what the driver offers couldn't have been built
     *  there, so nothing is bound at it. */
    static void update(ShaderPackPatcher.PackGlsl glsl) {
        boolean old = glsl.bindings() == ShaderPackPatcher.Bindings.OLD;
        boolean unsure = glsl.bindings() == ShaderPackPatcher.Bindings.UNREADABLE;
        if (!old && !unsure) {
            if (lights != -1) GL15.glDeleteBuffers(lights);
            if (post != -1) GL15.glDeleteBuffers(post);
            lights = post = -1;
            return;
        }
        if (lights == -1) {
            // Count 0, ambient 0, no gobo owner, glass tint 1.
            ByteBuffer header = MemoryUtil.memAlloc(16);
            ByteBuffer grade = MemoryUtil.memAlloc(16);
            try {
                header.putInt(0).putFloat(0f).putInt(-1).putFloat(1f).flip();
                grade.putFloat(0f).putFloat(1f).putFloat(1f).putFloat(1f).flip();
                lights = filled(header);
                post = filled(grade);
            } finally {
                MemoryUtil.memFree(header);
                MemoryUtil.memFree(grade);
            }
        }
        if (old) {
            // Its own GLSL claims these points for Luminary's buffers, so nothing of the pack's can be there.
            for (int point : glsl.lightPoints()) bind(point, lights);
            for (int point : glsl.postPoints()) bind(point, post);
        } else {
            bind(ShaderPackPatcher.OLD_LIGHTS_BINDING, lights);
            bind(ShaderPackPatcher.OLD_POST_BINDING, post);
            bindIfFree(ShaderBuffers.LIGHTS, lights);
            bindIfFree(ShaderBuffers.POST, post);
        }
    }

    private static void bind(int point, int buffer) {
        if (point < ShaderBuffers.maxBindings()) GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, point, buffer);
    }

    /** Binds at {@code point} unless something is there already: the pack may have a buffer of its own. */
    private static void bindIfFree(int point, int buffer) {
        if (point < ShaderBuffers.maxBindings() && GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, point) == 0) {
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, point, buffer);
        }
    }

    private static int filled(ByteBuffer data) {
        int id = GL15.glGenBuffers();
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, id);
        GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, data, GL15.GL_STATIC_DRAW);
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        return id;
    }
}
