package net.luminary.render.shadow;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

/**
 * GL state the shadow bake changes and does not put back. {@link SpotlightShadowBaker} saves it before the
 * bake and restores it exactly afterwards, on every version. Render thread only, with the game's GL
 * context current.
 *
 * <p>The game keeps its own record of the GL state and skips a GL call when the record says the value
 * is already set. The bake draws with plain GL, so anything it leaves changed is also wrong in that
 * record, and the game's next request for the old value never reaches the driver.
 *
 * <p>Left as the bake sets it, the depth test would hide the world on 26.3 NeoForge. The bake's
 * programs leave it at LEQUAL, while 26.2 and 26.3 draw the level reverse-Z: GEQUAL against a depth
 * buffer cleared to 0. The record would still say GEQUAL, so the level's GEQUAL would be skipped and
 * every block and entity would fail the depth test. Only the sky, which sits at depth 0, would still
 * draw. A pack whose Iris shadow pass draws something that frame is not affected, because the shadow
 * pass flips the test and so sets it for real. Mellow's shadow pass draws nothing at night, and Bliss
 * has no shadow pass in the Nether or End. Up to 26.1 the level draws LEQUAL, so there the same leak
 * would only hit the next draw that asks for a different test, until something asks for LEQUAL again.
 *
 * <p>The rest is the same kind of mismatch. 26.2 and 26.3 record the colour mask per draw buffer, and
 * 26.3 blend too, but the bake sets them for all buffers at once. From 1.21.2 the game records the
 * read and draw framebuffers apart, but the bake binds both together and so could change the read
 * one. The bake also sets the clear colour for the coloured-shadow layers and does not put it back.
 */
final class BakeGlState {

    // 26.2 and 26.3 record 8 draw buffers apart. GL 3 guarantees at least 8.
    private static final int BUFFERS = 8;

    private static int depthFunc;
    private static final boolean[] BLEND = new boolean[BUFFERS];
    private static final boolean[] COLOR_MASK = new boolean[BUFFERS * 4];
    private static final float[] CLEAR_COLOR = new float[4];
    private static int readFbo;
    private static int drawFbo;

    private BakeGlState() {}

    /** Reads the state above straight from GL, not from the game's record. Call on the render thread
     *  right before the bake. */
    static void save() {
        depthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer mask = stack.malloc(4);
            for (int i = 0; i < BUFFERS; i++) {
                BLEND[i] = GL30.glIsEnabledi(GL11.GL_BLEND, i);
                GL30.glGetBooleani_v(GL11.GL_COLOR_WRITEMASK, i, mask);
                for (int c = 0; c < 4; c++) COLOR_MASK[i * 4 + c] = mask.get(c) != 0;
            }
        }
        GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, CLEAR_COLOR);
        readFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        drawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
    }

    /** Puts back what {@link #save} read, in GL and, before 1.21.5, in the game's record too. Call
     *  once after the bake, even when it failed part way. */
    static void restore() {
//? if <1.21.5 {
        // Before 1.21.5 the bake also draws entities and blocks through the game's own state calls.
        // Those keep the record in step with GL but can leave blend, depth test and colour mask
        // different from before the bake, so plain GL alone would now put GL and the record apart.
        // Set the record back first. Each call only reaches GL when the record differs, and the plain
        // calls below then set every draw buffer exactly.
        if (BLEND[0]) com.mojang.blaze3d.platform.GlStateManager._enableBlend();
        else com.mojang.blaze3d.platform.GlStateManager._disableBlend();
        com.mojang.blaze3d.platform.GlStateManager._depthFunc(depthFunc);
        com.mojang.blaze3d.platform.GlStateManager._colorMask(COLOR_MASK[0], COLOR_MASK[1],
                COLOR_MASK[2], COLOR_MASK[3]);
//?}
        GL11.glDepthFunc(depthFunc);
        for (int i = 0; i < BUFFERS; i++) {
            if (BLEND[i]) GL30.glEnablei(GL11.GL_BLEND, i); else GL30.glDisablei(GL11.GL_BLEND, i);
            GL30.glColorMaski(i, COLOR_MASK[i * 4], COLOR_MASK[i * 4 + 1],
                    COLOR_MASK[i * 4 + 2], COLOR_MASK[i * 4 + 3]);
        }
        GL11.glClearColor(CLEAR_COLOR[0], CLEAR_COLOR[1], CLEAR_COLOR[2], CLEAR_COLOR[3]);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
    }
}
