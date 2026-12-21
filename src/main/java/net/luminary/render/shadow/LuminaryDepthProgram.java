package net.luminary.render.shadow;

//? if >=1.21.5 {


/*import net.luminary.LuminaryMod;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

/^**
 * A tiny self-contained GL pipeline for the shadow depth pass: one position-only shader with an
 * MVP uniform, one VAO, and helpers to draw a raw triangle VBO. 1.21.11's renderer no longer
 * exposes global matrices or a bindable draw path, so the depth pass owns its GL end to end,
 * which also makes it immune to future Minecraft rendering refactors.
 *
 * <p>Exists on 1.21.5 and later, on both loaders. Render thread only, with the game's GL context
 * current. The program is built on the first draw; if that fails, full-cube blocks cast no shadow for the
 * rest of the session (cutout and glass blocks have programs of their own).
 *^/
public final class LuminaryDepthProgram {

    private static final String VERT = """
            #version 150
            in vec3 aPos;
            uniform mat4 uMvp;
            void main() { gl_Position = uMvp * vec4(aPos, 1.0); }
            """;
    private static final String FRAG = """
            #version 150
            void main() {}
            """;

    private static int program = -1;
    private static int mvpLoc = -1;
    private static int vao = -1;
    private static boolean broken = false;

    private LuminaryDepthProgram() {}

    private static boolean ensure() {
        if (broken) return false;
        if (program != -1) return true;
        try {
            int vs = compile(GL20.GL_VERTEX_SHADER, VERT);
            int fs = compile(GL20.GL_FRAGMENT_SHADER, FRAG);
            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, vs);
            GL20.glAttachShader(program, fs);
            GL20.glBindAttribLocation(program, 0, "aPos");
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw new IllegalStateException("link: " + GL20.glGetProgramInfoLog(program));
            }
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            mvpLoc = GL20.glGetUniformLocation(program, "uMvp");
            vao = GL30.glGenVertexArrays();
            LuminaryMod.LOGGER.info("Luminary depth program built (block shadows active).");
            return true;
        } catch (Throwable t) {
            broken = true;
            LuminaryMod.LOGGER.error("Luminary depth program failed to build, block shadows disabled", t);
            return false;
        }
    }

    private static int compile(int type, String src) {
        int id = GL20.glCreateShader(type);
        GL20.glShaderSource(id, src);
        GL20.glCompileShader(id);
        if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            throw new IllegalStateException("compile: " + GL20.glGetShaderInfoLog(id));
        }
        return id;
    }

    /^** Upload {@code positions} (xyz triangles) into a new STATIC_DRAW VBO. Returns the VBO id. *^/
    public static int uploadVbo(float[] positions) {
        int prev = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int vbo = GL15.glGenBuffers();
        FloatBuffer buf = MemoryUtil.memAllocFloat(positions.length);
        try {
            buf.put(positions).flip();
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STATIC_DRAW);
        } finally {
            MemoryUtil.memFree(buf);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prev);
        }
        return vbo;
    }

    /^* Deletes a buffer made by {@link #uploadVbo}. 0 or less (none made) is ignored. Render thread
     *  only. ^/
    public static void deleteVbo(int vbo) {
        if (vbo > 0) GL15.glDeleteBuffers(vbo);
    }

    /^**
     * Draw {@code vertexCount} triangle vertices from {@code vbo} with the given MVP into the
     * currently bound framebuffer. Depth-writes both faces. Puts back the program, vertex array,
     * buffer, depth test, cull and blend it changes; the depth function (LEQUAL) and depth mask stay
     * as set here, and the baker puts the game's back once the whole bake is done.
     *^/
    public static void draw(int vbo, int vertexCount, Matrix4f mvp) {
        if (vbo <= 0 || vertexCount <= 0 || !ensure()) return;

        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevVbo = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        boolean hadDepth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean hadCull  = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean hadBlend = GL11.glIsEnabled(GL11.GL_BLEND);

        GL20.glUseProgram(program);
        float[] m = new float[16];
        GL20.glUniformMatrix4fv(mvpLoc, false, mvp.get(m));

        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 0, 0);

        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);   // nearest face writes depth regardless of winding

        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, vertexCount);

        GL20.glDisableVertexAttribArray(0);
        GL30.glBindVertexArray(prevVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevVbo);
        GL20.glUseProgram(prevProgram);
        if (!hadDepth) GL11.glDisable(GL11.GL_DEPTH_TEST);
        if (hadCull) GL11.glEnable(GL11.GL_CULL_FACE);
        if (hadBlend) GL11.glEnable(GL11.GL_BLEND);
    }
}
*///?}
