package net.luminary.render.shadow;

import net.luminary.LuminaryMod;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

/**
 * Textured depth+colour pass for translucent occluders: samples the block atlas, skips texels with
 * alpha under 0.5/255, and multiplies each texel's transmission into the bound colour attachment while
 * writing depth. Rendered into the glass layers of {@link SpotShadowMap} and {@link PointShadowMap} so
 * Photon dims and tints light passing through glass. A texel passes (1 - alpha) of the light: tinted by
 * its colour, (1 - a) * rgb, from Fancy up, and plain, vec3(1 - a), on Fast. Nothing reads alpha from
 * the colour layer, which has none. Each glass block counts at the faces facing the light, where light
 * goes in, except one the light sits in, which counts at the faces light leaves by. VBO layout is
 * (x,y,z,u,v) = 5 floats, stride 20.
 */
public final class LuminaryColorDepthProgram {

    private static final String VERT = """
            #version 150
            in vec3 aPos;
            in vec2 aUv;
            uniform mat4 uMvp;
            out vec2 vUv;
            void main() { vUv = aUv; gl_Position = uMvp * vec4(aPos, 1.0); }
            """;
    // The atlas is read with texelFetch: exactly one texel of mip level 0, the one GL_NEAREST would
    // pick. texture() would follow the bound filter or sampler, which can blend in smaller mip
    // levels, and at shadow map scale that would soften the edges of a glass pattern in coloured
    // shadows. texelFetch ignores all of that, so every version reads the same texel and no GL
    // state of the game's is touched. LuminaryCutoutDepthProgram reads its texture the same way.
    private static final String FRAG = """
            #version 150
            in vec2 vUv;
            uniform sampler2D uTex;
            uniform float uCutoff;
            uniform int uMono;
            out vec4 fragColor;
            void main() {
                ivec2 size = textureSize(uTex, 0);
                ivec2 texel = clamp(ivec2(floor(vUv * vec2(size))), ivec2(0), size - 1);
                vec4 t = texelFetch(uTex, texel, 0);
                if (t.a < uCutoff) discard;   // a clear texel lets everything through: no occluder at all
                float pass = 1.0 - t.a;
                fragColor = vec4(uMono != 0 ? vec3(pass) : pass * t.rgb, 1.0);   // alpha is masked off
            }
            """;

    /** Texels with alpha under this are skipped: they would multiply the light by 1 anyway. */
    public static final float GLASS_CUTOFF = 0.5f / 255f;

    private static int program = -1, mvpLoc = -1, texLoc = -1, cutoffLoc = -1, monoLoc = -1, vao = -1;
    private static boolean broken = false;

    private LuminaryColorDepthProgram() {}

    /** True once the program failed to build. Coloured shadows are then skipped for the rest of the
     *  session. */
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
            GL30.glBindFragDataLocation(program, 0, "fragColor");
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw new IllegalStateException("link: " + GL20.glGetProgramInfoLog(program));
            }
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            mvpLoc = GL20.glGetUniformLocation(program, "uMvp");
            texLoc = GL20.glGetUniformLocation(program, "uTex");
            cutoffLoc = GL20.glGetUniformLocation(program, "uCutoff");
            monoLoc = GL20.glGetUniformLocation(program, "uMono");
            vao = GL30.glGenVertexArrays();
            LuminaryMod.LOGGER.info("Luminary colour depth program built.");
            return true;
        } catch (Throwable t) {
            broken = true;
            LuminaryMod.LOGGER.error("Luminary colour depth program failed; coloured shadows disabled", t);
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

    /** Upload interleaved (x,y,z,u,v) vertices into a STATIC_DRAW VBO. Returns the VBO id. */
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

    /** Deletes a buffer made by {@link #uploadVbo}. 0 or less (none made) is ignored. Render thread only. */
    public static void deleteVbo(int vbo) {
        if (vbo > 0) GL15.glDeleteBuffers(vbo);
    }

    /** Draw translucent geometry into the currently bound MRT (colour0 + depth): the vertices from
     *  {@code depthFirst} into the depth, and those from {@code colorFirst} into the colour. Texels with
     *  alpha under {@code cutoff} are skipped. Tinted, with faces wound counter-clockwise from the front;
     *  see the full form. */
    public static void draw(int vbo, int colorFirst, int colorCount, int depthFirst, int depthCount,
                            int texGlId, Matrix4f mvp, float cutoff) {
        draw(vbo, colorFirst, colorCount, depthFirst, depthCount, texGlId, mvp, cutoff, false, GL11.GL_CCW);
    }

    /** Draw translucent geometry into the currently bound MRT (colour0 + depth): the vertices from
     *  {@code depthFirst} into the depth, and those from {@code colorFirst} into the colour. Texels with
     *  alpha under {@code cutoff} are skipped. Both passes draw only the faces that face the light:
     *  {@code frontFace} is the winding a face facing the light has on screen in this projection
     *  (GL_CCW for spot and point views, GL_CW for the mirrored panel view), and the rest are culled, so
     *  a glass block tints once, where the light goes in, and not again where it comes out.
     *  {@code mono} writes the plain (1 - a) form, with no colour. Leaves the colour mask on and the
     *  depth function at LEQUAL; the baker puts the game's back once the whole bake is done. The cull
     *  state is put back as it was. */
    public static void draw(int vbo, int colorFirst, int colorCount, int depthFirst, int depthCount,
                            int texGlId, Matrix4f mvp, float cutoff, boolean mono, int frontFace) {
        draw(vbo, colorFirst, colorCount, depthFirst, depthCount, texGlId, mvp, cutoff, mono, frontFace, null);
    }

    /**
     * As the form above, with the glass blocks the light sits in drawn the other way. {@code inside} is null
     * or holds four numbers for each such block, in the order the blocks lie in the buffer: the first vertex
     * and the vertex count of its faces in the colour range, then the same in the depth range, where every
     * face of it is. Seen from inside a block, every face of it is turned away from the light, so culling
     * would leave the block out and its light would come out untinted. Those blocks are left out of the
     * ranges drawn as above and drawn on their own with the faces facing the light culled instead: light
     * leaving the block is filtered once, at the face it leaves by, in both the depth and the colour.
     */
    public static void draw(int vbo, int colorFirst, int colorCount, int depthFirst, int depthCount,
                            int texGlId, Matrix4f mvp, float cutoff, boolean mono, int frontFace, int[] inside) {
        if (vbo <= 0 || depthCount <= 0 || texGlId <= 0 || !ensure()) return;

        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevVbo = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int prevActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean hadDepth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean hadCull  = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        int prevCullMode = GL11.glGetInteger(GL11.GL_CULL_FACE_MODE);
        int prevFrontFace = GL11.glGetInteger(GL11.GL_FRONT_FACE);
        boolean hadBlend = GL11.glIsEnabled(GL11.GL_BLEND);

        GL20.glUseProgram(program);
        float[] m = new float[16];
        GL20.glUniformMatrix4fv(mvpLoc, false, mvp.get(m));
        GL20.glUniform1i(texLoc, 0);
        GL20.glUniform1f(cutoffLoc, cutoff);
        GL20.glUniform1i(monoLoc, mono ? 1 : 0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texGlId);
//? if >=26.1 {
        /*int prevSampler = LuminaryTextures.bindNearestSampler();   // see LuminaryTextures for why
*///?}

        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 20, 0L);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, 20, 12L);

        // Faces turned away from the light are where light leaves the glass: they are left out of both
        // passes, so the depth is that of the nearest glass face facing the light.
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glCullFace(GL11.GL_BACK);
        GL11.glFrontFace(frontFace == GL11.GL_CW ? GL11.GL_CW : GL11.GL_CCW);

        // Pass 1, depth only: the NEAREST glass face per texel. The shader uses this purely as the gate
        // "is any glass between the light and this fragment".
        GL11.glColorMask(false, false, false, false);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_BLEND);
        drawExcept(depthFirst, depthCount, inside, 2);
        drawInside(inside);

        // Pass 2: transmission, multiplied over every glass face along the ray that faces the light,
        // exactly how stacked physical filters compose (red x blue). Faces hidden between touching glass
        // of one kind are left out by the caller, so a stack tints once and not once per block boundary.
        // The layer is cleared to white (multiply identity); a frame texel multiplies in its own
        // (1 - a) share. Alpha is masked off: the layer has none to read.
        int prevSrcRgb = GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_SRC_RGB);
        int prevDstRgb = GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_DST_RGB);
        int prevSrcA   = GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_SRC_ALPHA);
        int prevDstA   = GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_DST_ALPHA);
        GL11.glColorMask(true, true, true, false);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        GL11.glEnable(GL11.GL_BLEND);
        org.lwjgl.opengl.GL14.glBlendFuncSeparate(
                GL11.GL_DST_COLOR, GL11.GL_ZERO,   // rgb: dst *= src (filter product)
                GL11.GL_ZERO, GL11.GL_ONE);        // alpha: left as it is
        if (colorCount > 0) drawExcept(colorFirst, colorCount, inside, 0);
        // A block the light sits in colours with every face of it, as the face light leaves by may be one
        // the colour range leaves out against the same glass beside it.
        drawInside(inside);
        org.lwjgl.opengl.GL14.glBlendFuncSeparate(prevSrcRgb, prevDstRgb, prevSrcA, prevDstA);
        GL11.glColorMask(true, true, true, true);
        GL11.glDepthMask(true);

        GL20.glDisableVertexAttribArray(0);
        GL20.glDisableVertexAttribArray(1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
//? if >=26.1 {
        /*org.lwjgl.opengl.GL33.glBindSampler(0, prevSampler);
*///?}
        GL13.glActiveTexture(prevActive);
        GL30.glBindVertexArray(prevVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevVbo);
        GL20.glUseProgram(prevProgram);
        if (hadDepth) GL11.glEnable(GL11.GL_DEPTH_TEST); else GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glCullFace(prevCullMode);
        GL11.glFrontFace(prevFrontFace);
        if (hadCull) GL11.glEnable(GL11.GL_CULL_FACE); else GL11.glDisable(GL11.GL_CULL_FACE);
        if (!hadBlend) GL11.glDisable(GL11.GL_BLEND);
    }

    /** Draws the vertices {@code [first, first + count)} less the blocks in {@code inside} (null for none),
     *  whose first vertex and count in this range are at {@code at} and {@code at + 1} of each four. */
    private static void drawExcept(int first, int count, int[] inside, int at) {
        int end = first + count, from = first;
        if (inside != null) {
            for (int i = 0; i + 3 < inside.length; i += 4) {
                int cut = inside[i + at];
                int stop = Math.min(cut, end);
                if (stop > from) GL11.glDrawArrays(GL11.GL_TRIANGLES, from, stop - from);
                from = Math.max(from, cut + inside[i + at + 1]);
            }
        }
        if (end > from) GL11.glDrawArrays(GL11.GL_TRIANGLES, from, end - from);
    }

    /** Draws every face of each block in {@code inside} (null for none) with the faces facing the light
     *  culled, so only the faces the light leaves by are drawn, then culls back faces again. */
    private static void drawInside(int[] inside) {
        if (inside == null) return;
        GL11.glCullFace(GL11.GL_FRONT);
        for (int i = 0; i + 3 < inside.length; i += 4) {
            if (inside[i + 3] > 0) GL11.glDrawArrays(GL11.GL_TRIANGLES, inside[i + 2], inside[i + 3]);
        }
        GL11.glCullFace(GL11.GL_BACK);
    }
}
