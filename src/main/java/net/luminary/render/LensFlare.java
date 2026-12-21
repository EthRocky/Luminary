package net.luminary.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.luminary.light.LightFx;
import net.luminary.light.LuminaryLight;
import net.luminary.mixin.GameRendererFovAccessor;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
//? if <26.4 {
import net.minecraft.client.renderer.texture.DynamicTexture;
//?}
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector4f;

/**
 * A 2D lens flare on lights that have it turned on: a soft glow and thin rays, drawn over the finished
 * frame through the GUI pass, under the HUD. It runs from its own mixin on the HUD's entry point because
 * that also runs with the HUD hidden (F1), which is how a shot is framed. The images are drawn here in
 * code. Nothing in this class uses raw GL, so it is safe on Vulkan.
 */
public final class LensFlare {

    private static final ResourceLocation GLOW = ResourceLocation.fromNamespaceAndPath("luminary", "flare_glow");
    private static final ResourceLocation RAY = ResourceLocation.fromNamespaceAndPath("luminary", "flare_ray");
    private static final int GLOW_SIZE = 128;
    private static final int RAY_LENGTH = 128, RAY_THICKNESS = 16, RAY_FADE_IN = 3;

    /** Flare radius at scale 1 and full size, as a share of the screen height. */
    private static final float BASE_RADIUS = 0.16f;
    private static final float RAY_REACH = 2.4f, RAY_WIDTH = 0.10f;
    /** Seconds for a flare to mostly fade in or out as its light comes into view or goes behind something. */
    private static final float FADE_SECONDS = 0.07f;
    /** Up to this many flares test for blocks every frame. Past it each takes its turn every third frame. */
    private static final int EVERY_FRAME_LIMIT = 8;

    private static boolean texturesMade;
    private static final Map<UUID, Float> FADE = new HashMap<>();
    private static final Map<UUID, Boolean> IN_VIEW = new HashMap<>();
    private static long lastNanos;
    private static int frame;

    private LensFlare() {}

    /** Called when leaving a world, so no fade carries over to the next one. */
    public static void reset() {
        FADE.clear();
        IN_VIEW.clear();
    }

    /** Draws this frame's flares for every shown light with a flare turned on, fading each in or out as
     *  its light comes into view or goes behind blocks. Called from the HUD mixin on the render thread;
     *  makes the two images the first time a flare is needed. */
    public static void draw(GuiGraphics ctx, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        if (!ShownLight.anyHas(l -> l.getFx().flare())) {
            if (!FADE.isEmpty()) reset();
            return;
        }
        List<LuminaryLight> flares = new ArrayList<>();
        for (LuminaryLight l : ShownLight.all()) {
            if (l.getFx().flare()) flares.add(l);
        }
        if (!texturesMade) makeTextures();

        long now = System.nanoTime();
        float dt = lastNanos == 0L ? 0f : Math.min(0.1f, (now - lastNanos) * 1.0e-9f);
        lastNanos = now;
        float step = 1f - (float) Math.exp(-dt / FADE_SECONDS);
        frame++;

        Matrix4f projection = new Matrix4f();
        Matrix4f view = new Matrix4f();
        cameraMatrices(mc, delta, projection, view);
        Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
        float partial = delta.getGameTimeDeltaPartialTick(false);
        int guiW = ctx.guiWidth(), guiH = ctx.guiHeight();

        beginDraw();
        Vector4f clip = new Vector4f();
        int index = 0;
        for (LuminaryLight l : flares) {
            UUID id = l.getId();
            Vec3 pos = ShownLight.positionNow(l, camera, partial);
            // Camera-relative position through the view rotation and projection into clip space. A w
            // of 0 or less is behind the camera. Dividing by w gives -1..1 across the screen, which
            // maps to GUI pixels with y flipped, since GUI y runs down.
            clip.set((float) (pos.x - camera.x), (float) (pos.y - camera.y), (float) (pos.z - camera.z), 1f);
            view.transform(clip);
            projection.transform(clip);

            boolean onScreen = clip.w > 0f;
            float sx = 0f, sy = 0f;
            if (onScreen) {
                sx = (clip.x / clip.w * 0.5f + 0.5f) * guiW;
                sy = (0.5f - clip.y / clip.w * 0.5f) * guiH;
                onScreen = sx >= 0f && sx <= guiW && sy >= 0f && sy <= guiH;
            }
            if (onScreen && (flares.size() <= EVERY_FRAME_LIMIT || (index + frame) % 3 == 0)) {
                IN_VIEW.put(id, ShownLight.clearLine(mc.level, camera, pos, mc.player));
            }
            index++;
            // A flare not tested yet counts as in view; between tests the last result stands.
            boolean visible = onScreen && IN_VIEW.getOrDefault(id, Boolean.TRUE);

            float fade = FADE.getOrDefault(id, 0f);
            fade += ((visible ? 1f : 0f) - fade) * step;
            FADE.put(id, fade);
            if (fade < 0.004f || !(clip.w > 0f)) continue;

            float brightness = ShownLight.brightness(l);
            if (brightness <= 0f) continue;
            float dist = (float) camera.distanceTo(pos);
            float radius = Math.max(0.5f, l.getRadius());
            float size = clamp(radius * 1.5f / Math.max(dist, 1f), 0.2f, 1f);
            float strength = fade * facing(l, pos, camera) * clamp(radius * 2.5f / Math.max(dist, 1f), 0.05f, 1f)
                    * Math.min(1f, (float) Math.sqrt(brightness)) * ShownLight.colourStrength(l);
            if (strength < 0.004f) continue;

            LightFx fx = l.getFx();
            float[] hue = ShownLight.hue(l);
            float r = BASE_RADIUS * guiH * fx.flareScale() * size;
            int color = tint(hue, strength);

            float glow = r * 2f / GLOW_SIZE;
            place(ctx, GLOW, -GLOW_SIZE / 2, -GLOW_SIZE / 2, GLOW_SIZE, GLOW_SIZE, 0f, GLOW_SIZE, GLOW_SIZE,
                    sx, sy, fx.flareLength(), fx.flareWidth(), 0f, glow, glow, color, hue, strength);

            int rays = fx.flareRays();
            for (int i = 0; i < rays; i++) {
                float angle = (float) (Math.PI * 2.0 * i / rays);
                // From the middle of the first texel to the middle of the last. The sampler repeats, so going further would put the bright start at the far tip.
                // It starts behind the flare's centre, so its fade-in is past the middle and every ray is at full strength there.
                place(ctx, RAY, -RAY_FADE_IN, -RAY_THICKNESS / 2, RAY_LENGTH - 1, RAY_THICKNESS, 0.5f, RAY_LENGTH, RAY_THICKNESS,
                        sx, sy, fx.flareLength(), fx.flareWidth(), angle,
                        r * RAY_REACH / RAY_LENGTH, r * RAY_WIDTH * 2f / RAY_THICKNESS, color, hue, strength);
            }
        }
        endDraw(ctx);

        if (FADE.size() > flares.size()) {
            List<UUID> keep = new ArrayList<>(flares.size());
            for (LuminaryLight l : flares) keep.add(l.getId());
            FADE.keySet().retainAll(keep);
            IN_VIEW.keySet().retainAll(keep);
        }
    }

    /** A spot only flares when you can see into or near its beam, and a panel when you are in front of it. */
    private static float facing(LuminaryLight l, Vec3 pos, Vec3 camera) {
        if (l.getType() == LuminaryLight.Type.POINT) return 1f;
        Vec3 toCamera = camera.subtract(pos);
        double len = toCamera.length();
        if (len < 1e-3) return 1f;
        float c = (float) (toCamera.dot(ShownLight.directionNow(l)) / len);
        if (l.getType() == LuminaryLight.Type.DIRECTIONAL) {
            float outer = (float) Math.cos(Math.toRadians(Math.min(89.0, l.getAngle() * 1.5)));
            float inner = (float) Math.cos(Math.toRadians(Math.min(89.0, l.getAngle() * 0.75)));
            return ShownLight.smooth(outer, Math.max(inner, outer + 0.001f), c);
        }
        return Math.max(0f, c);
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    /** Fills {@code projection} and {@code view} with this frame's camera, as the world was drawn:
     *  the view is rotation only (positions are camera-relative), and the hurt tilt and view bobbing
     *  are folded into the projection the way the game applies them, so a flare stays on its light. */
    private static void cameraMatrices(Minecraft mc, DeltaTracker delta, Matrix4f projection, Matrix4f view) {
        GameRendererFovAccessor renderer = (GameRendererFovAccessor) mc.gameRenderer;
        PoseStack bob = new PoseStack();
//? if >=26.2 {
        /*var cameraState = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
*///?} else if >=26.1 {
        /*var cameraState = mc.gameRenderer.getGameRenderState().levelRenderState.cameraRenderState;
*///?}
//? if >=26.1 {
        /*projection.set(cameraState.projectionMatrix);
        renderer.luminary$bobHurt(cameraState, bob);
        if (mc.options.bobView().get()) renderer.luminary$bobView(cameraState, bob);
        view.set(cameraState.viewRotationMatrix);
*///?} else {
        float partial = delta.getGameTimeDeltaPartialTick(true);
        var camera = mc.gameRenderer.getMainCamera();
        projection.set(mc.gameRenderer.getProjectionMatrix(renderer.luminary$getFov(camera, partial, true)));
        renderer.luminary$bobHurt(bob, partial);
        if (mc.options.bobView().get()) renderer.luminary$bobView(bob, partial);
        view.rotation(camera.rotation().conjugate(new Quaternionf()));
//?}
        projection.mul(bob.last().pose());
    }

    // ---- the images ----

    private static void makeTextures() {
        texturesMade = true;
        NativeImage glow = new NativeImage(GLOW_SIZE, GLOW_SIZE, false);
        for (int y = 0; y < GLOW_SIZE; y++) {
            for (int x = 0; x < GLOW_SIZE; x++) {
                float dx = (x + 0.5f) / GLOW_SIZE * 2f - 1f;
                float dy = (y + 0.5f) / GLOW_SIZE * 2f - 1f;
                float d2 = dx * dx + dy * dy;
                float edge = Math.max(0f, 1f - d2);
                float v = (0.80f * (float) Math.exp(-d2 * 60f) + 0.28f * (float) Math.exp(-d2 * 9f)) * edge * edge;
                put(glow, x, y, v);
            }
        }
        register(GLOW, glow);

        NativeImage ray = new NativeImage(RAY_LENGTH, RAY_THICKNESS, false);
        for (int y = 0; y < RAY_THICKNESS; y++) {
            float across = (y + 0.5f) / RAY_THICKNESS * 2f - 1f;
            float side = (float) Math.exp(-across * across * 7f) * Math.max(0f, 1f - across * across);
            for (int x = 0; x < RAY_LENGTH; x++) {
                float along = (x + 0.5f) / RAY_LENGTH;
                float tail = 1f - along;
                float start = Math.min(1f, (x + 0.5f) / RAY_FADE_IN);
                put(ray, x, y, 0.75f * tail * tail * side * start);
            }
        }
        register(RAY, ray);
    }

    private static void put(NativeImage image, int x, int y, float value) {
        int c = Math.round(Math.max(0f, Math.min(1f, value)) * 255f);
        // Grey with alpha to match: all four bytes the same, so the channel order doesn't matter.
        int abgr = (c << 24) | (c << 16) | (c << 8) | c;
//? if <1.21.2 {
        image.setPixelRGBA(x, y, abgr);
//?} else if <1.21.5 {
        /*image.setPixel(x, y, abgr);
*///?} else {
        /*image.setPixelABGR(x, y, abgr);
*///?}
    }

    private static void register(ResourceLocation id, NativeImage image) {
//? if <1.21.2 {
        DynamicTexture texture = new DynamicTexture(image);
        texture.setFilter(true, false);
//?} else if <1.21.6 {
        /*DynamicTexture texture = new SmoothTexture(image);
*///?} else if <1.21.11 {
        /*DynamicTexture texture = new DynamicTexture(() -> "luminary flare", image);
        texture.setFilter(true, false);
*///?} else if <26.4 {
        /*DynamicTexture texture = new SmoothTexture(image);
*///?}
//? if >=26.4 {
        /*net.minecraft.client.renderer.texture.TextureResources res = net.minecraft.client.renderer.texture.TextureResources.from2dImage(
                () -> "luminary flare", image,
                com.mojang.blaze3d.systems.RenderSystem.getSamplerCache().getRepeat(com.mojang.blaze3d.textures.FilterMode.LINEAR));
        image.close();
        Minecraft.getInstance().getTextureManager().registerProvider(id, new net.minecraft.client.renderer.texture.ExternalTextureProvider(res));
*///?} else {
        Minecraft.getInstance().getTextureManager().register(id, texture);
//?}
    }

//? if >=1.21.2 && <1.21.5 {
    /*// The GUI's render type turns filtering on from this flag when it draws, whatever was set before.
    private static final class SmoothTexture extends DynamicTexture {
        SmoothTexture(NativeImage image) {
            super(image);
            this.defaultBlur = true;
        }
    }
*///?} else if >=1.21.5 && <1.21.6 {
    /*// The GUI's render type turns filtering on from this flag when it draws, whatever was set before.
    private static final class SmoothTexture extends DynamicTexture {
        SmoothTexture(NativeImage image) {
            super(() -> "luminary flare", image);
            this.defaultBlur = true;
        }
    }
*///?}
//? if >=1.21.11 && <26.4 {
    /*// The default sampler is nearest, which would show the images' pixels at flare size.
    private static final class SmoothTexture extends DynamicTexture {
        SmoothTexture(NativeImage image) {
            super(() -> "luminary flare", image);
            this.sampler = com.mojang.blaze3d.systems.RenderSystem.getSamplerCache().getRepeat(com.mojang.blaze3d.textures.FilterMode.LINEAR);
        }
    }
*///?}

    // ---- drawing ----

//? if >=1.21.2 && <1.21.5 {
    /*// The GUI's additive render type only ever binds the nausea image. This is the same state with ours.
    private static final class Additive extends net.minecraft.client.renderer.RenderStateShard {
        private Additive() {
            super("luminary_flare", () -> {}, () -> {});
        }

        static final java.util.function.Function<ResourceLocation, net.minecraft.client.renderer.RenderType> TYPE = net.minecraft.Util.memoize(id ->
                makeRenderType(id, net.minecraft.client.renderer.RenderType.CompositeState.builder()
                        .setTextureState(new net.minecraft.client.renderer.RenderStateShard.TextureStateShard(id, net.minecraft.util.TriState.DEFAULT, false))
                        .setShaderState(POSITION_TEXTURE_COLOR_SHADER)
                        .setTransparencyState(NAUSEA_OVERLAY_TRANSPARENCY)
                        .setDepthTestState(NO_DEPTH_TEST)
                        .setWriteMaskState(COLOR_WRITE)
                        .createCompositeState(false),
                        new Class<?>[]{String.class, com.mojang.blaze3d.vertex.VertexFormat.class, com.mojang.blaze3d.vertex.VertexFormat.Mode.class, int.class, net.minecraft.client.renderer.RenderType.CompositeState.class},
                        "luminary_flare", com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_TEX_COLOR, com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, 1536));
    }
*///?} else if >=1.21.5 && <1.21.6 {
    /*// The GUI's additive render type only ever binds the nausea image. This is the same pipeline with ours.
    private static final class Additive {
        static final java.util.function.Function<ResourceLocation, net.minecraft.client.renderer.RenderType> TYPE = net.minecraft.Util.memoize(id ->
                makeRenderType(id, net.minecraft.client.renderer.RenderType.CompositeState.builder()
                        .setTextureState(new net.minecraft.client.renderer.RenderStateShard.TextureStateShard(id, net.minecraft.util.TriState.DEFAULT, false))
                        .createCompositeState(false),
                        new Class<?>[]{String.class, int.class, com.mojang.blaze3d.pipeline.RenderPipeline.class, net.minecraft.client.renderer.RenderType.CompositeState.class},
                        "luminary_flare", 1536, net.minecraft.client.renderer.RenderPipelines.GUI_NAUSEA_OVERLAY));
    }
*///?}
//? if >=1.21.2 && <1.21.6 {
    /*// The factory isn't public on every loader and its return type isn't public on any, so it is found by its
    // arguments, which hold under any name mapping. Without it the flare still shows, alpha blended and fainter.
    private static net.minecraft.client.renderer.RenderType makeRenderType(ResourceLocation id, net.minecraft.client.renderer.RenderType.CompositeState state, Class<?>[] arguments, Object... leading) {
        try {
            for (java.lang.reflect.Method m : net.minecraft.client.renderer.RenderType.class.getDeclaredMethods()) {
                if (java.lang.reflect.Modifier.isStatic(m.getModifiers()) && java.util.Arrays.equals(m.getParameterTypes(), arguments)
                        && net.minecraft.client.renderer.RenderType.class.isAssignableFrom(m.getReturnType())) {
                    m.setAccessible(true);
                    Object[] all = java.util.Arrays.copyOf(leading, leading.length + 1);
                    all[leading.length] = state;
                    return (net.minecraft.client.renderer.RenderType) m.invoke(null, all);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            net.luminary.LuminaryMod.LOGGER.warn("Lens flare: no additive render type, using a blended one", e);
        }
        return net.minecraft.client.renderer.RenderType.guiTexturedOverlay(id);
    }
*///?}

    /** The image colour as opaque ARGB with the hue scaled by {@code strength}. The images are drawn
     *  additively, so a darker colour is a fainter flare. */
    private static int tint(float[] hue, float strength) {
        return 0xFF000000 | (Math.round(hue[0] * strength * 255f) << 16)
                | (Math.round(hue[1] * strength * 255f) << 8) | Math.round(hue[2] * strength * 255f);
    }

    /** Sets additive blending with no depth test or depth writes where the GUI has no render type for
     *  it (before 1.21.2); {@link #endDraw} puts the game's defaults back. Later versions get the same
     *  state from the render type or pipeline each image is drawn with, so both do nothing there. */
    private static void beginDraw() {
//? if <1.21.2 {
        com.mojang.blaze3d.systems.RenderSystem.disableDepthTest();
        com.mojang.blaze3d.systems.RenderSystem.depthMask(false);
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.blendFunc(
                com.mojang.blaze3d.platform.GlStateManager.SourceFactor.ONE,
                com.mojang.blaze3d.platform.GlStateManager.DestFactor.ONE);
//?}
    }

    private static void endDraw(GuiGraphics ctx) {
//? if <1.21.2 {
        ctx.setColor(1f, 1f, 1f, 1f);
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        com.mojang.blaze3d.systems.RenderSystem.disableBlend();
        com.mojang.blaze3d.systems.RenderSystem.depthMask(true);
        com.mojang.blaze3d.systems.RenderSystem.enableDepthTest();
//?}
    }

    /** Draws one image: its own scale and turn first, then the flare's length and width, so stretch applies to the flare as a whole. */
    private static void place(GuiGraphics ctx, ResourceLocation id, int x, int y, int w, int h, float u, int texW, int texH,
                              float sx, float sy, float length, float width, float angle, float scaleX, float scaleY,
                              int color, float[] hue, float strength) {
//? if >=26.4 {
        /*var pose = ctx.pose();
        pose.pushMatrix();
        pose.translate(sx, sy);
        pose.scale(length, width);
        pose.rotate(angle);
        pose.scale(scaleX, scaleY);
        ctx.blit(net.minecraft.client.gui.GuiPipeline.NAUSEA_OVERLAY, id, x, y, u, 0f, w, h, texW, texH, color);
        pose.popMatrix();
*///?} else if >=1.21.6 {
        /*var pose = ctx.pose();
        pose.pushMatrix();
        pose.translate(sx, sy);
        pose.scale(length, width);
        pose.rotate(angle);
        pose.scale(scaleX, scaleY);
        ctx.blit(net.minecraft.client.renderer.RenderPipelines.GUI_NAUSEA_OVERLAY, id, x, y, u, 0f, w, h, texW, texH, color);
        pose.popMatrix();
*///?} else if >=1.21.2 {
        /*var pose = ctx.pose();
        pose.pushPose();
        pose.translate(sx, sy, 0f);
        pose.scale(length, width, 1f);
        pose.mulPose(com.mojang.math.Axis.ZP.rotation(angle));
        pose.scale(scaleX, scaleY, 1f);
        ctx.blit(Additive.TYPE, id, x, y, u, 0f, w, h, texW, texH, color);
        pose.popPose();
*///?} else {
        var pose = ctx.pose();
        pose.pushPose();
        pose.translate(sx, sy, 0f);
        pose.scale(length, width, 1f);
        pose.mulPose(com.mojang.math.Axis.ZP.rotation(angle));
        pose.scale(scaleX, scaleY, 1f);
        ctx.setColor(hue[0] * strength, hue[1] * strength, hue[2] * strength, 1f);
        ctx.blit(id, x, y, 0, u, 0f, w, h, texW, texH);
        pose.popPose();
//?}
    }
}
