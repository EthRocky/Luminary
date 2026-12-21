package net.luminary.render.shadow;

//? if >=1.21.5 {


/*import net.luminary.LuminaryMod;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

/^**
 * Textured depth pass: like {@link LuminaryDepthProgram} but carries a UV per vertex, binds a
 * texture, and discards texels below an alpha cutoff. Used for cutout occluders (leaves, bars,
 * glass, entity skins) so transparent texels cast no shadow. Interleaved VBO layout is
 * (x,y,z,u,v) = 5 floats, stride 20 bytes.
 *
 * <p>Exists on 1.21.5 and later, on both loaders. Render thread only, with the game's GL context
 * current. The program is built on the first draw.
 *^/
public final class LuminaryCutoutDepthProgram {

    private static final String VERT = """
            #version 150
            in vec3 aPos;
            in vec2 aUv;
            uniform mat4 uMvp;
            out vec2 vUv;
            void main() { vUv = aUv; gl_Position = uMvp * vec4(aPos, 1.0); }
            """;
    // The texture is read with texelFetch, as in LuminaryColorDepthProgram: exactly one texel of mip
    // level 0, the one GL_NEAREST would pick, clamped to the texture as GL_CLAMP_TO_EDGE would be.
    // texture() would let the bound filter choose. From 1.21.5 to 1.21.10 that is the atlas's own
    // GL_NEAREST_MIPMAP_LINEAR, so a leaf or a bar drawn small in the shadow map would take its alpha
    // from the smaller mip levels and its outline would move by a few atlas texels. On 1.21.11 it is
    // whichever sampler object the game last left on unit 0, which may be linear. texelFetch ignores the
    // texture's filter, its mip levels and any sampler object, so every version tests the same texels
    // as 26.x, where the nearest sampler below is bound. Entity skins drawn here are read the same way.
    private static final String FRAG = """
            #version 150
            in vec2 vUv;
            uniform sampler2D uTex;
            uniform float uCutoff;
            void main() {
                ivec2 size = textureSize(uTex, 0);
                ivec2 texel = clamp(ivec2(floor(vUv * vec2(size))), ivec2(0), size - 1);
                if (texelFetch(uTex, texel, 0).a < uCutoff) discard;
            }
            """;

    private static int program = -1;
    private static int mvpLoc = -1, texLoc = -1, cutoffLoc = -1;
    private static int vao = -1;
    private static boolean broken = false;

    private LuminaryCutoutDepthProgram() {}

    /^* True once the program has failed to build. {@link #draw} then draws nothing for the rest of the
     *  session, so cutout blocks and entities cast no shadow. ^/
    public static boolean isBroken() { return broken; }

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
            GL20.glBindAttribLocation(program, 1, "aUv");
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw new IllegalStateException("link: " + GL20.glGetProgramInfoLog(program));
            }
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            mvpLoc = GL20.glGetUniformLocation(program, "uMvp");
            texLoc = GL20.glGetUniformLocation(program, "uTex");
            cutoffLoc = GL20.glGetUniformLocation(program, "uCutoff");
            vao = GL30.glGenVertexArrays();
            LuminaryMod.LOGGER.info("Luminary cutout depth program built.");
            return true;
        } catch (Throwable t) {
            broken = true;
            LuminaryMod.LOGGER.error("Luminary cutout depth program failed; cutout shadows disabled", t);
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

    /^** Upload interleaved (x,y,z,u,v) vertices into a STATIC_DRAW VBO. Returns the VBO id. *^/
    public static int uploadVbo(float[] posUv) {
        int prev = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int vbo = GL15.glGenBuffers();
        FloatBuffer buf = MemoryUtil.memAllocFloat(posUv.length);
        try {
            buf.put(posUv).flip();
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

    /^*
     * Draw the cutout VBO with {@code texGlId} bound, discarding texels with alpha &lt; cutoff, into the
     * currently bound framebuffer. Draws nothing for an empty buffer, no texture or a program that
     * failed to build. Puts back the program, vertex array, buffer, texture, active texture unit (and
     * from 26.1 the sampler), depth test, cull and blend it changes; the depth function (LEQUAL) and
     * depth mask stay as set here, as in {@link LuminaryDepthProgram#draw}.
     ^/
    public static void draw(int vbo, int vertexCount, int texGlId, Matrix4f mvp, float cutoff) {
        draw(vbo, new int[] {0, vertexCount}, 1, texGlId, mvp, cutoff);
    }

    /^*
     * As the form above, drawing only some of the buffer: {@code rangeCount} ranges, each a first vertex
     * and a vertex count, two numbers a range in {@code ranges}. Draws nothing when no range has vertices.
     ^/
    public static void draw(int vbo, int[] ranges, int rangeCount, int texGlId, Matrix4f mvp, float cutoff) {
        int vertexCount = 0;
        for (int i = 0; i < rangeCount && i * 2 + 1 < ranges.length; i++) vertexCount += Math.max(0, ranges[i * 2 + 1]);
        if (vbo <= 0 || vertexCount <= 0 || texGlId <= 0 || !ensure()) return;

        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevVbo = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int prevActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean hadDepth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean hadCull  = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean hadBlend = GL11.glIsEnabled(GL11.GL_BLEND);

        GL20.glUseProgram(program);
        float[] m = new float[16];
        GL20.glUniformMatrix4fv(mvpLoc, false, mvp.get(m));
        GL20.glUniform1i(texLoc, 0);
        GL20.glUniform1f(cutoffLoc, cutoff);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texGlId);
//? if >=26.1 {
        /^int prevSampler = LuminaryTextures.bindNearestSampler();   // see LuminaryTextures for why
^///?}

        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 20, 0L);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, 20, 12L);

        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);

        for (int i = 0; i < rangeCount && i * 2 + 1 < ranges.length; i++) {
            if (ranges[i * 2 + 1] > 0) GL11.glDrawArrays(GL11.GL_TRIANGLES, ranges[i * 2], ranges[i * 2 + 1]);
        }

        GL20.glDisableVertexAttribArray(0);
        GL20.glDisableVertexAttribArray(1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
//? if >=26.1 {
        /^if (prevSampler >= 0) org.lwjgl.opengl.GL33.glBindSampler(0, prevSampler);
^///?}
        GL13.glActiveTexture(prevActive);
        GL30.glBindVertexArray(prevVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevVbo);
        GL20.glUseProgram(prevProgram);
        if (!hadDepth) GL11.glDisable(GL11.GL_DEPTH_TEST);
        if (hadCull) GL11.glEnable(GL11.GL_CULL_FACE);
        if (hadBlend) GL11.glEnable(GL11.GL_BLEND);
    }
}
*///?}
