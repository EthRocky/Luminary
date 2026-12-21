package net.luminary.render.shadow;

//? if >=1.21.9 {


/*import net.luminary.LuminaryMod;
import net.luminary.light.LuminaryLight;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
//? if <1.21.11 {
import net.minecraft.client.renderer.RenderType;
//?} else {
/^import net.minecraft.client.renderer.rendertype.RenderType;
^///?}
//? if <26.1 {
import net.minecraft.client.renderer.state.CameraRenderState;
//?} else {
/^import net.minecraft.client.renderer.state.level.CameraRenderState;
^///?}
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;

/^*
 * Entity capture for 1.21.9 and later, 26.x included (EntityShadowRenderer explains the older way).
 *
 * <p>Since 1.21.9 an entity renderer no longer writes vertices. It queues draw commands on a
 * {@link SubmitNodeCollector}, and the frame drains the queue later. We hand each entity a queue
 * of our own whose model calls run straight away instead: pose the model from its render state,
 * exactly as the game's model feature renderer does when it drains, and write it into a
 * position+UV capture consumer. Everything else a renderer can queue (name tags, items, flames,
 * leashes, particles) adds no silhouette and is dropped.
 *
 * <p>Geometry is bucketed by the entity's skin texture, so the whole entity is alpha-tested
 * against its skin.
 *
 * <p>The queue's methods changed in every 26.x release, which is why the stubs at the bottom carry
 * version conditions. The set for each version was checked against the Fabric and NeoForge game
 * jars; NeoForge adds no methods of its own to these interfaces.
 *
 * <p>Render thread only. The queue and camera state are shared, so one capture runs at a time.
 *^/
final class EntitySubmitCapture {

    private static final CaptureQueue      QUEUE = new CaptureQueue();
    private static final CameraRenderState CAM   = new CameraRenderState();

    private EntitySubmitCapture() {}

    /^* Writes every living entity near one of the casters into EntityShadowRenderer's per-texture
     *  buckets. EntityShadowRenderer.capture calls it once a frame on the render thread. ^/
    static void capture(ClientLevel world, List<LuminaryLight> casters, ShadowQuality q, float tickDelta) {
        Minecraft mc = Minecraft.getInstance();
        EntityRenderDispatcher mgr = mc.getEntityRenderDispatcher();
//? if >=26.2 {
        /^Camera camera = mc.gameRenderer.mainCamera();
^///?} else {
        Camera camera = mc.gameRenderer.getMainCamera();
//?}
        if (camera == null) return;

        CAM.pos         = camera.position();
//? if <26.1 {
        CAM.entityPos   = camera.position();
//?}
//? if <1.21.11 {
        CAM.blockPos    = camera.getBlockPosition();
//?} else {
        /^CAM.blockPos    = camera.blockPosition();
^///?}
        CAM.orientation = new Quaternionf(camera.rotation());
        CAM.initialized = true;
        mgr.prepare(camera, mc.getCameraEntity());

        double margin = EntityShadowRenderer.REACH_MARGIN;
        for (Entity e : world.entitiesForRendering()) {
            if (!(e instanceof LivingEntity)) continue;
            if (!EntityShadowRenderer.inRange(e, casters, q, margin)) continue;

            EntityRenderState state;
            try {
                state = mgr.extractEntity(e, tickDelta);
            } catch (Throwable t) {
                continue;
            }
            int texGlId = resolveTexture(mgr, e, state);
            if (texGlId <= 0) continue;

            EntityShadowRenderer.CaptureConsumer bucket = EntityShadowRenderer.bucket(texGlId);
            QUEUE.target = bucket;
            EntityShadowRenderer.beginEntity(e);
            bucket.newEntity();

            Vec3 p = e.getPosition(tickDelta);
            try {
                // Absolute world coords + a fresh identity stack => world-space geometry, matching
                // the block occluders and the light's world-space MVP.
                mgr.submit(state, CAM, p.x, p.y, p.z, new PoseStack(), QUEUE);
            } catch (Throwable t) {
                if (!EntityShadowRenderer.warnedFail) {
                    EntityShadowRenderer.warnedFail = true;
                    LuminaryMod.LOGGER.warn("Luminary: an entity renderer threw in the shadow pass; "
                            + "that entity won't cast a shadow.", t);
                }
            }
        }
    }

    /^* Resolve the entity's skin texture GL id (whole model). 0 if not a living renderer. *^/
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static int resolveTexture(EntityRenderDispatcher mgr, Entity e, EntityRenderState state) {
        try {
            Object renderer = mgr.getRenderer(e);
            if (renderer instanceof LivingEntityRenderer) {
                LivingEntityRenderer lr = (LivingEntityRenderer) renderer;
                ResourceLocation id = (ResourceLocation) lr.getTextureLocation((LivingEntityRenderState) state);
                return id == null ? 0 : LuminaryTextures.glId(id);
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    // --- capturing render-command queue: replays model submits synchronously, ignores the rest -----

    private static final class CaptureQueue implements SubmitNodeCollector {
        EntityShadowRenderer.CaptureConsumer target;   // set per-entity to the current texture's bucket

        /^* Every layer comes back to this same queue: it draws each model as it is handed over, so there
         *  is no order to keep. ^/
        @Override
        public OrderedSubmitNodeCollector order(int layer) { return this; }

        // The model call. Up to 26.2 it carries a sprite and a crumbling overlay; 26.3 swapped the
        // sprite for a UV mapping and moved the overlay to a call of its own. Neither is applied
        // here: the bucket already binds the entity's skin.
//? if <26.3 {
        @Override
        public <S> void submitModel(Model<? super S> model, S state, PoseStack matrices, RenderType layer,
                int light, int overlay, int color, net.minecraft.client.renderer.texture.TextureAtlasSprite sprite,
                int outline, ModelFeatureRenderer.CrumblingOverlay crumbling) {
            // Replicate ModelCommandRenderer's drain: pose from state, then render.
            model.setupAnim(state);
            model.renderToBuffer(matrices, target, light, overlay, color);
        }
//?} else {
        /^@Override
        public <S> void submitModel(Model<? super S> model, S state, PoseStack matrices, RenderType layer,
                int light, int overlay, int color, net.minecraft.client.renderer.texture.UvMapping uvMapping, int outline) {
            // Replicate ModelFeatureRenderer's drain: pose from state, then render.
            model.setupAnim(state);
            model.renderToBuffer(matrices, target, light, overlay, color);
        }

        // The block-breaking crack texture laid over a model adds no shape of its own.
        @Override
        public <S> void submitCrumblingOverlay(Model<? super S> model, S state, PoseStack m, RenderType l,
                int light, int overlay, int color, ModelFeatureRenderer.CrumblingOverlay crumbling) {}
^///?}

        // A lone model part. From 26.2 the interface wraps it as a small model and sends it through
        // submitModel above, so only the older versions need this.
//? if <26.2 {
        @Override
        public void submitModelPart(ModelPart part, PoseStack matrices, RenderType layer,
                int light, int overlay, net.minecraft.client.renderer.texture.TextureAtlasSprite sprite,
                boolean bl1, boolean bl2, int color, ModelFeatureRenderer.CrumblingOverlay crumbling, int i) {
            part.render(matrices, target, light, overlay);
        }
//?}

        // Nothing below contributes occluder depth for a silhouette shadow.
        @Override public void submitShadow(PoseStack m, float f, List<EntityRenderState.ShadowPiece> p) {}
//? if <26.2 {
        @Override public void submitNameTag(PoseStack m, Vec3 v, int i, Component t, boolean b, int j, double d, CameraRenderState c) {}
//?} else {
        /^@Override public void submitNameTag(PoseStack m, Vec3 v, int i, Component t, boolean b, int j, CameraRenderState c) {}
^///?}
        @Override public void submitText(PoseStack m, float x, float y, FormattedCharSequence t, boolean b, Font.DisplayMode l, int i1, int i2, int i3, int i4) {}
//? if >=26.3 {
        /^@Override public void submitTextBackground(PoseStack m, float x0, float y0, float x1, float y1, int c, Font.DisplayMode d, int l) {}
^///?}
        @Override public void submitFlame(PoseStack m, EntityRenderState s, Quaternionf q) {}
        @Override public void submitLeash(PoseStack m, EntityRenderState.LeashState d) {}
//? if <1.21.11 {
        // 1.21.9/1.21.10 still carry hitbox submission on the collector interface.
        @Override public void submitHitbox(PoseStack m, EntityRenderState s,
                net.minecraft.client.renderer.entity.state.HitboxesRenderState h) {}
//?}
//? if <26.1 {
        @Override public void submitBlock(PoseStack m, net.minecraft.world.level.block.state.BlockState s, int i1, int i2, int i3) {}
        @Override public void submitMovingBlock(PoseStack m, MovingBlockRenderState s) {}
        @Override public void submitBlockModel(PoseStack m, RenderType l, net.minecraft.client.renderer.block.model.BlockStateModel bm,
                float r, float g, float b, int i1, int i2, int i3) {}
        @Override public void submitItem(PoseStack m, ItemDisplayContext ctx, int i1, int i2, int i3, int[] a,
                List<net.minecraft.client.renderer.block.model.BakedQuad> q, RenderType l, ItemStackRenderState.FoilType gl) {}
        @Override public void submitParticleGroup(SubmitNodeCollector.ParticleGroupRenderer c) {}
//?} else if <26.2 {
        /^@Override public void submitMovingBlock(PoseStack m, MovingBlockRenderState s) {}
        @Override public void submitBlockModel(PoseStack m, RenderType l,
                List<net.minecraft.client.renderer.block.dispatch.BlockStateModelPart> parts, int[] tints, int i1, int i2, int i3) {}
        @Override public void submitBreakingBlockModel(PoseStack m, net.minecraft.client.renderer.block.dispatch.BlockStateModel model,
                long seed, int progress) {}
        @Override public void submitItem(PoseStack m, ItemDisplayContext ctx, int i1, int i2, int i3, int[] a,
                List<net.minecraft.client.resources.model.geometry.BakedQuad> q, ItemStackRenderState.FoilType gl) {}
        @Override public void submitParticleGroup(SubmitNodeCollector.ParticleGroupRenderer c) {}
^///?} else {
        /^@Override public void submitMovingBlock(PoseStack m, MovingBlockRenderState s, int i) {}
        @Override public void submitBlockModel(PoseStack m, RenderType l,
                List<net.minecraft.client.renderer.block.dispatch.BlockStateModelPart> parts, int[] tints, int i1, int i2, int i3) {}
        @Override public void submitShapeOutline(PoseStack m, net.minecraft.world.phys.shapes.VoxelShape s, RenderType l,
                int c, float w, boolean afterTerrain) {}
        @Override public void submitQuadParticleGroup(net.minecraft.client.renderer.state.level.QuadParticleRenderState p) {}
        @Override public void submitGizmoPrimitives(net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives.Group g,
                CameraRenderState c, boolean onTop) {}
^///?}
//? if >=26.2 && <26.3 {
        /^@Override public void submitBreakingBlockModel(PoseStack m,
                List<net.minecraft.client.renderer.block.dispatch.BlockStateModelPart> parts, int progress) {}
        @Override public void submitItem(PoseStack m, ItemDisplayContext ctx, int i1, int i2, int i3, int[] a,
                List<net.minecraft.client.resources.model.geometry.BakedQuad> q, ItemStackRenderState.FoilType gl) {}
^///?} else if >=26.3 {
        /^@Override public void submitBreakingBlockModel(PoseStack m,
                List<net.minecraft.client.renderer.block.dispatch.BlockStateModelPart> parts, int progress, boolean translucent) {}
        @Override public void submitItem(PoseStack m, ItemDisplayContext ctx, int i1, int i2, int i3, int[] a,
                net.minecraft.client.resources.model.geometry.ItemQuads q, ItemStackRenderState.FoilType gl) {}
^///?}
        @Override public void submitCustomGeometry(PoseStack m, RenderType l, SubmitNodeCollector.CustomGeometryRenderer c) {}
    }
}
*///?}
