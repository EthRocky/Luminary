package net.luminary.render.shadow;

import net.luminary.LuminaryMod;
import net.luminary.util.Plural;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/**
 * The spotlight/area shadow atlas: a depth-only TEXTURE_2D_ARRAY with one layer per simultaneous
 * caster. Depth is DEPTH_COMPONENT24; exposed to Iris/Photon as sampler "luminary_spotShadow"
 * (offered to Iris as 2D; IrisSamplerBindingCubeMixin puts it on the array target). Layers are
 * cleared to 1.0 (far plane) so an un-baked layer reads as fully lit.
 *
 * <p>Beside it sit the glass arrays: the depth of the nearest glass face facing the light (cleared to
 * 1.0, no glass) and the light the glass lets through (R11F_G11F_B10F, cleared to white, (1, 1, 1)).
 *
 * <p>The baker asks for a size and a layer count with {@link #ensure} (see ShadowMapBudget). When GL
 * runs out of memory making them the array is made at half the size, down to 256 pixels, then with half
 * the layers; {@link #getResolution} and {@link #getLayers} say what was made. {@link #getGeneration}
 * changes every time the arrays are made again or freed, as every layer then needs drawing afresh.
 */
public final class SpotShadowMap {

    private static int resolution = 0;
    private static int layers = 0;
    private static int fbo = -1;
    private static int depthTex = -1;
    // Translucent MRT: nearest-glass depth + glass transmission, one layer per caster.
    private static int transDepthTex = -1;
    private static int transColorTex = -1;
    private static int transFbo = -1;
    // What the baker last asked for, and whether every try at it failed.
    private static int requestedRes = 0;
    private static int requestedLayers = 0;
    private static boolean failed = false;
    private static int generation = 0;

    private SpotShadowMap() {}

    /** (Re)create the array at {@code res} x {@code layerCount} if needed. A {@code res} of 0 or less frees it.
     *  The same request as last time does nothing, also when it failed, so a size GL can't hold isn't
     *  tried again every frame. */
    public static void ensure(int res, int layerCount) {
        if (res <= 0 || layerCount <= 0) {
            if (fbo != -1 || depthTex != -1 || transFbo != -1) generation++;
            cleanup();
            resolution = 0;
            layers = 0;
            requestedRes = 0;
            requestedLayers = 0;
            failed = false;
            return;
        }
        if (res == requestedRes && layerCount == requestedLayers && (fbo != -1 || failed)) return;
        cleanup();
        generation++;
        requestedRes = res;
        requestedLayers = layerCount;
        failed = false;
        int r = res, n = Math.min(layerCount, ShadowArrays.maxLayers());
        while (true) {
            resolution = r;
            layers = n;
            if (create()) break;
            cleanup();
            if (r > ShadowMapBudget.MIN_RES) r = Math.max(ShadowMapBudget.MIN_RES, r / 2);
            else if (n > 1) n /= 2;
            else {
                resolution = 0;
                layers = 0;
                failed = true;
                LuminaryMod.LOGGER.error("Luminary: no video memory for any spot shadow map; spot and panel lights cast no shadow");
                return;
            }
        }
        if (resolution != res || layers != layerCount) {
            LuminaryMod.LOGGER.warn("Luminary: asked for {} spot shadow maps of {} pixels, made {} of {} pixels (video memory or the GL layer limit)",
                    layerCount, res, layers, resolution);
        }
    }

    /** Back-compat entry point. Makes nothing: the first bake that needs the array makes it through
     *  {@link #ensure}, so no memory is held while no shader pack can read it. */
    public static void init() {
    }

    /** Makes the three arrays and their framebuffers at the current size, all layers cleared. False when
     *  GL ran out of memory or a framebuffer could not be completed; the caller then frees what was made. */
    private static boolean create() {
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
            GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, depthTex, 0, 0);
            GL11.glDrawBuffer(GL11.GL_NONE);
            GL11.glReadBuffer(GL11.GL_NONE);
            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                LuminaryMod.LOGGER.error("Luminary spot shadow array FBO incomplete: 0x{}", Integer.toHexString(status));
                return false;
            }

            // Clear every layer to far so unused layers read fully lit. Force the write masks and drop
            // any GUI scissor first, as a masked/scissored clear silently leaves garbage in the layers.
            if (hadScissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            // 26.2 is reverse-Z and leaves the clear value at 0; clear to 1.0 (far) and put it back after.
            GL11.glClearDepth(1.0);
            GL11.glDepthMask(true);
            GL11.glColorMask(true, true, true, true);
            for (int l = 0; l < layers; l++) {
                GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, depthTex, 0, l);
                GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
            }
            // The clears are the depth array's first write, where some drivers find they are out of
            // memory. Read now: making the next array starts by clearing GL's errors.
            if (ShadowArrays.outOfMemory()) return false;

            // --- translucent MRT: depth (nearest glass facing the light) + transmission ---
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
                LuminaryMod.LOGGER.error("Luminary translucent MRT incomplete: 0x{}", Integer.toHexString(tstatus));
                // A driver that can't draw into the packed format gets half floats; the caller tries again.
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
            // Clear all glass layers to far depth and white: white is the multiply identity for the light
            // the glass lets through, so a layer with no glass (or not drawn yet) lets all of it through.
            GL11.glClearColor(1f, 1f, 1f, 1f);
            for (int l = 0; l < layers; l++) {
                GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, transDepthTex, 0, l);
                GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, transColorTex, 0, l);
                GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_COLOR_BUFFER_BIT);
            }
            // Some drivers only find they are out of memory when the texture is first written.
            if (ShadowArrays.outOfMemory()) return false;
            LuminaryMod.LOGGER.info("Luminary spot shadow array ({}x{} x{}, tex {}; trans tex {}/{}).",
                    resolution, resolution, Plural.of(layers, "layer"), depthTex, transDepthTex, transColorTex);
            return true;
        } finally {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
            GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, prevTex);
            if (hadScissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glClearDepth(prevClearDepth);
            GL11.glDepthMask(prevDepthMask);
        }
    }

    /** Bind the FBO with its depth attachment pointed at {@code layer}. */
    public static void bindLayer(int layer) {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, depthTex, 0, layer);
    }

    /** Bind the translucent MRT (depth + transmission) at {@code layer} and clear it to far depth and white. */
    public static void bindTransLayer(int layer) {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, transFbo);
        GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, transDepthTex, 0, layer);
        GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, transColorTex, 0, layer);
        GL20.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
        // Force the masks on, else a prior pass leaving depth/colour writes disabled makes glClear a
        // no-op and the layer keeps stale glass -> a ghost pattern projected by lights with no glass.
        GL11.glDepthMask(true);
        GL11.glColorMask(true, true, true, true);
        // White = multiply identity: no glass lets all the light through.
        GL11.glClearColor(1f, 1f, 1f, 1f);
        GL11.glClearDepth(1.0);   // far; the baker restores the game's value afterwards
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_COLOR_BUFFER_BIT);
    }

    /** GL name of the nearest-glass depth array for the shader pack's sampler, or 0 before it exists. */
    public static int getTransDepthGlId() { return transDepthTex == -1 ? 0 : transDepthTex; }
    /** GL name of the glass transmission array (R11F_G11F_B10F, or RGBA16F where a driver can't draw
     *  into that; white where there is no glass), or 0 before it exists. */
    public static int getTransColorGlId() { return transColorTex == -1 ? 0 : transColorTex; }

    /** Width and height of each layer in pixels, 0 while no array exists. */
    public static int getResolution() {
        return resolution;
    }

    /** How many layers the array has, one per spot or panel caster; 0 while no array exists. */
    public static int getLayers() {
        return layers;
    }

    /** Changes every time the arrays are made again or freed: every layer's contents are gone then. */
    public static int getGeneration() {
        return generation;
    }

    /** Video memory the three arrays take, in bytes; 0 while none exist. */
    public static long getBytes() {
        return (long) resolution * resolution * layers * ShadowArrays.bytesPerTexel();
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
