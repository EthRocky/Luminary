package net.luminary.render.shadow;

import net.luminary.LuminaryMod;
import net.luminary.util.Plural;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/**
 * The point-light shadow atlas: a depth-only TEXTURE_2D_ARRAY holding SIX layers per point caster
 * (one per cube face, standard cube-face order +X -X +Y -Y +Z -Z). Cube-map arrays need GL4.0 GLSL
 * that Photon's fragment programs don't request, so the shader addresses the faces manually with
 * the classic dominant-axis formulas instead. Exposed as sampler "luminary_pointShadow" (registered
 * 2D; IrisSamplerBindingCubeMixin puts it on the array target). Faces render at the tier's full map
 * size from Fancy up and at half on Fast (ShadowQuality.pointResolution).
 *
 * <p>Beside it sit the glass arrays, six layers a caster as well: the depth of the nearest glass face
 * facing the light (cleared to 1.0) and the light the glass lets through (R11F_G11F_B10F, cleared to
 * white).
 *
 * <p>As with {@link SpotShadowMap}, when GL runs out of memory the faces are made at half the size, down
 * to 256 pixels, then for half the casters; {@link #getResolution} and {@link #getCasters} say what was
 * made, and {@link #getGeneration} changes whenever the arrays are made again or freed.
 */
public final class PointShadowMap {

    private static int resolution = 0;
    private static int casters = 0;
    private static int fbo = -1;
    private static int depthTex = -1;
    // Translucent MRT: per-face nearest-glass depth + glass transmission (six layers/caster).
    private static int transDepthTex = -1;
    private static int transColorTex = -1;
    private static int transFbo = -1;
    // What the baker last asked for, and whether every try at it failed.
    private static int requestedRes = 0;
    private static int requestedCasters = 0;
    private static boolean failed = false;
    private static int generation = 0;

    private PointShadowMap() {}

    /** (Re)create the array for {@code casterCount} point lights at face size {@code res}. A size or count
     *  of 0 frees it. The same request as last time does nothing, also when it failed. */
    public static void ensure(int res, int casterCount) {
        if (res <= 0 || casterCount <= 0) {
            if (fbo != -1 || depthTex != -1 || transFbo != -1) generation++;
            cleanup();
            resolution = 0;
            casters = 0;
            requestedRes = 0;
            requestedCasters = 0;
            failed = false;
            return;
        }
        if (res == requestedRes && casterCount == requestedCasters && (fbo != -1 || failed)) return;
        cleanup();
        generation++;
        requestedRes = res;
        requestedCasters = casterCount;
        failed = false;
        int r = res, n = Math.max(1, Math.min(casterCount, ShadowArrays.maxLayers() / 6));
        while (true) {
            resolution = r;
            casters = n;
            if (create()) break;
            cleanup();
            if (r > ShadowMapBudget.MIN_RES) r = Math.max(ShadowMapBudget.MIN_RES, r / 2);
            else if (n > 1) n /= 2;
            else {
                resolution = 0;
                casters = 0;
                failed = true;
                LuminaryMod.LOGGER.error("Luminary: no video memory for any point shadow map; point lights cast no shadow");
                return;
            }
        }
        if (resolution != res || casters != casterCount) {
            LuminaryMod.LOGGER.warn("Luminary: asked for point shadow maps for {} of {} pixels, made them for {} of {} pixels (video memory or the GL layer limit)",
                    Plural.of(casterCount, "light"), res, casters, resolution);
        }
    }

    /** Makes the three arrays and their framebuffers at the current size, all layers cleared. False when
     *  GL ran out of memory or a framebuffer could not be completed; the caller then frees what was made. */
    private static boolean create() {
        int layers = casters * 6;
        // This can run in the middle of a frame, so the game's framebuffer and array texture
        // bindings are read here and put back at the end.
        int prevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        int prevTex = GL11.glGetInteger(GL30.GL_TEXTURE_BINDING_2D_ARRAY);
        boolean hadScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        double prevClearDepth = GL11.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE);
        boolean prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        try {
            depthTex = ShadowArrays.makeArray(GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT,
                    resolution, layers, false);
            if (depthTex == -1) return false;

            fbo = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
            GL11.glDrawBuffer(GL11.GL_NONE);
            GL11.glReadBuffer(GL11.GL_NONE);
            GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, depthTex, 0, 0);
            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                LuminaryMod.LOGGER.error("Luminary point shadow array FBO incomplete: 0x{}", Integer.toHexString(status));
                return false;
            }

            // Force the write mask and drop any GUI scissor first, as a masked/scissored clear silently
            // leaves garbage depth in the faces.
            if (hadScissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            // 26.2 is reverse-Z and leaves the clear value at 0; clear to 1.0 (far) and put it back after.
            GL11.glClearDepth(1.0);
            GL11.glDepthMask(true);
            for (int l = 0; l < layers; l++) {
                GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, depthTex, 0, l);
                GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
            }
            // The clears are the depth array's first write, where some drivers find they are out of
            // memory. Read now: making the next array starts by clearing GL's errors.
            if (ShadowArrays.outOfMemory()) return false;

            // --- translucent MRT: per-face nearest-glass depth + transmission ---
            transDepthTex = ShadowArrays.makeArray(GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT,
                    resolution, layers, false);
            if (transDepthTex == -1) return false;
            transColorTex = ShadowArrays.makeColourArray(resolution, layers);
            if (transColorTex == -1) return false;

            transFbo = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, transFbo);
            GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, transDepthTex, 0, 0);
            GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, transColorTex, 0, 0);
            GL20.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
            int tstatus = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (tstatus != GL30.GL_FRAMEBUFFER_COMPLETE) {
                LuminaryMod.LOGGER.error("Luminary point translucent MRT incomplete: 0x{}", Integer.toHexString(tstatus));
                if (ShadowArrays.dropToHalfFloats()) {
                    GL11.glDeleteTextures(transColorTex);
                    transColorTex = ShadowArrays.makeColourArray(resolution, layers);
                    if (transColorTex == -1) return false;
                    GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, transColorTex, 0, 0);
                    if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) return false;
                } else {
                    return false;
                }
            }
            // White = multiply identity: no glass lets all the light through.
            GL11.glColorMask(true, true, true, true);
            GL11.glClearColor(1f, 1f, 1f, 1f);
            for (int l = 0; l < layers; l++) {
                GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, transDepthTex, 0, l);
                GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, transColorTex, 0, l);
                GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_COLOR_BUFFER_BIT);
            }
            if (ShadowArrays.outOfMemory()) return false;
            LuminaryMod.LOGGER.info("Luminary point shadow array ({}x{} x{}, tex {}).",
                    resolution, resolution, Plural.of(casters, "caster"), depthTex);
            return true;
        } finally {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
            GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, prevTex);
            if (hadScissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glClearDepth(prevClearDepth);
            GL11.glDepthMask(prevDepthMask);
        }
    }

    /** Bind the FBO with its depth attachment pointed at caster {@code slot}, face {@code face} (0..5). */
    public static void bindFace(int slot, int face) {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                depthTex, 0, slot * 6 + face);
    }

    /** Bind the translucent MRT (depth + transmission) at caster {@code slot} face {@code face}, cleared
     *  to far depth and white (multiply identity: no glass). */
    public static void bindTransFace(int slot, int face) {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, transFbo);
        int layer = slot * 6 + face;
        GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, transDepthTex, 0, layer);
        GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, transColorTex, 0, layer);
        GL20.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
        GL11.glDepthMask(true);
        GL11.glColorMask(true, true, true, true);
        GL11.glClearColor(1f, 1f, 1f, 1f);
        GL11.glClearDepth(1.0);   // far; the baker restores the game's value afterwards
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_COLOR_BUFFER_BIT);
    }

    /** GL name of the nearest-glass depth array for the shader pack's sampler, or 0 before it exists. */
    public static int getTransDepthGlId() { return transDepthTex == -1 ? 0 : transDepthTex; }
    /** GL name of the glass transmission array (R11F_G11F_B10F, or RGBA16F where a driver can't draw
     *  into that; white where there is no glass), or 0 before it exists. */
    public static int getTransColorGlId() { return transColorTex == -1 ? 0 : transColorTex; }

    /** Width and height of each cube face in pixels, 0 while no array exists. */
    public static int getResolution() {
        return resolution;
    }

    /** How many point lights the array has room for (six layers each); 0 while no array exists. */
    public static int getCasters() {
        return casters;
    }

    /** Changes every time the arrays are made again or freed: every face's contents are gone then. */
    public static int getGeneration() {
        return generation;
    }

    /** Video memory the three arrays take, in bytes; 0 while none exist. */
    public static long getBytes() {
        return (long) resolution * resolution * casters * 6L * ShadowArrays.bytesPerTexel();
    }

    /** GL handle for the Iris sampler IntSupplier. 0 until the array exists. */
    public static int getGlTextureId() {
        return depthTex == -1 ? 0 : depthTex;
    }

    /** GL name of the depth framebuffer, or -1 before it exists. */
    public static int getFbo() {
        return fbo;
    }

    /** Deletes the framebuffers and textures. Render thread only; {@link #ensure} makes them again. */
    public static void cleanup() {
        if (fbo != -1) { GL30.glDeleteFramebuffers(fbo); fbo = -1; }
        if (depthTex != -1) { GL11.glDeleteTextures(depthTex); depthTex = -1; }
        if (transFbo != -1) { GL30.glDeleteFramebuffers(transFbo); transFbo = -1; }
        if (transDepthTex != -1) { GL11.glDeleteTextures(transDepthTex); transDepthTex = -1; }
        if (transColorTex != -1) { GL11.glDeleteTextures(transColorTex); transColorTex = -1; }
    }
}
