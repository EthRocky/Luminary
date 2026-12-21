package net.luminary.render.shadow;

//? if <1.21.5 {
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
//?}
//? if fabric && <1.21.10 {
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
//?} else if fabric && <26.1 {
/*import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldTerrainRenderContext;
*///?}
import net.irisshaders.iris.api.v0.IrisApi;
import net.luminary.LuminaryModClient;
import net.luminary.light.LuminaryLight;
//? if fabric && <1.21.10 {
import net.minecraft.client.Camera;
//?}
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
//? if <1.21.5 {
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
//?}
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
//? if <1.21.5 {
import org.joml.Matrix4fStack;
//?}
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * Bakes the shadow casters' depth at the start of the frame while a shader pack that reads the maps is in
 * use: a perspective map for a SPOT, an orthographic map for an AREA panel, or six 90 degree faces for a
 * POINT light. Spot and panel maps are layers of luminary_spotShadow; point faces are layers of
 * luminary_pointShadow, six per light, in a 2D array rather than a cube map. Beside each map go its glass
 * layers: the nearest glass face facing the light and the share of light the glass lets through. The
 * patched pack samples them all.
 *
 * <p>The arrays are made only as big as the casters need (ShadowMapBudget): grown at once, in powers of
 * two, when more lights cast, shrunk after ten seconds with a quarter or fewer of them in use, and made
 * smaller within the quality's video memory budget. Each caster keeps its layer while it casts, and
 * through a dark spell of up to a second. Its map is drawn again only when something it shows
 * changed: the light (place, aim, shape, range), its block scan's stamp, its layer or the array, or living
 * bodies near it when it casts entity shadows; and every four to six seconds anyway when the frame has
 * room. At most the quality's bake budget of faces is drawn a frame, the longest waiting and then the
 * nearest first, except that a caster whose layer holds nothing of its own yet is always drawn. A map
 * not redrawn stays as it was and is still published. Render thread only.
 */
public final class SpotlightShadowBaker {

//? if <1.21.5 {
    /** How far past a light's block range an entity still goes into its map, in blocks: a body
     *  standing just outside the range can still reach into the light's view. Matches the margin
     *  EntityShadowRenderer uses from 1.21.5. */
    private static final double ENTITY_REACH_MARGIN = 3.0;

    // Entity types whose renderers threw inside the shadow pass, skipped from then on.
    private static final java.util.Set<net.minecraft.world.entity.EntityType<?>> BROKEN_RENDERERS =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
//?}

    // Canonical cube-map face camera orientations (eye = light pos).
    private static final float[][] FACE_DIR = {
            { 1,  0,  0}, {-1,  0,  0}, { 0,  1,  0}, { 0, -1,  0}, { 0,  0,  1}, { 0,  0, -1}
    };
    private static final float[][] FACE_UP = {
            { 0, -1,  0}, { 0, -1,  0}, { 0,  0,  1}, { 0,  0, -1}, { 0, -1,  0}, { 0, -1,  0}
    };

//? if >=26.1 {

    /*// Whether GL is clipping depth to 0..1 for this bake. Read once per frame by clipsDepthZeroToOne().
    private static boolean depthZeroToOne = false;

*///?}
    // True while GL's clip origin is the upper left, which turns every face's winding on screen around.
    // Read each frame from 26.1, where the game may set clip control; never set before that.
    private static boolean upperLeft = false;

    private SpotlightShadowBaker() {}

    // Iris is optional: resolve IrisApi lazily so a no-Iris install never loads the class.
    private static final boolean IRIS_LOADED =
            net.luminary.util.Env.isModLoaded("iris");

    /** Set once Iris's API failed to link: it won't turn up later in the session. */
    private static boolean irisApiGone = false;

    /** True when Iris is installed and has a shader pack in use. Safe to call without Iris installed,
     *  and with an Iris whose API has changed: that counts as no pack in use. */
    public static boolean shadersActive() {
        if (!IRIS_LOADED || irisApiGone) return false;
        try {
            return irisShaderPackInUse();
        } catch (LinkageError e) {
            irisApiGone = true;
            net.luminary.compat.IrisHooks.linkFailed("IrisApi.isShaderPackInUse", e);
            return false;
        }
    }

    private static boolean irisShaderPackInUse() {
        return IrisApi.getInstance().isShaderPackInUse();   // only reached when Iris is present
    }


    /** Hooks the bake to the start of each world render: Fabric's START event before 26.1, and
     *  {@link net.luminary.render.FrameHooks} everywhere else. Call once at client start. */
    public static void register() {
//? if fabric && <1.21.10 {
        WorldRenderEvents.START.register(SpotlightShadowBaker::onFrameStart);
//?} else if fabric && <26.1 {
        /*WorldRenderEvents.START.register(SpotlightShadowBaker::onFrameStart);
*///?} else {
        /*net.luminary.render.FrameHooks.onStart(SpotlightShadowBaker::onFrameStart);
*///?}
    }

//? if fabric && <1.21.10 {
    private static void onFrameStart(WorldRenderContext context) {
//?} else if fabric && <26.1 {
    /*private static void onFrameStart(WorldTerrainRenderContext context) {
*///?} else {
    /*private static void onFrameStart() {
*///?}
        ShadowQuality quality = ShadowSettings.getQuality();
        // Shadows are only baked while a pack is in use that reads them: Luminary's Iris hooks hand the
        // maps over, and a program of the pack has taken luminary_spotShadow or luminary_pointShadow
        // (ShadowSamplerUse). Otherwise nothing reads them, so nothing is drawn or kept.
        if (!shadersActive() || !net.luminary.compat.IrisHooks.active() || quality == ShadowQuality.OFF
                || !ShadowSamplerUse.mapsWanted()) {
            ShadowManager.clear();
            GoboTexture.setActive(-1, "");
            // Nothing can read the maps now, so their memory goes back. The next bake makes them again.
            freeMaps();
            BlockShadowRenderer.forgetIdle(Minecraft.getInstance().level);
            return;
        }

        java.util.List<LuminaryLight> spotCasters  = new java.util.ArrayList<>();
        java.util.List<LuminaryLight> pointCasters = new java.util.ArrayList<>();
        // Only the lights this client draws compete, at the brightness it draws them, as the light
        // buffer has them: the soloed light alone, or those past the distance cull, less hidden ones,
        // with per-player overrides and scene blends. Out-of-range lights skip the whole pipeline here,
        // occluder scans included. The client holds only the lights of the level it is in, so the pick
        // never sees another level's. The rest take the slots nearest to the camera first, so lights far
        // away don't take the slots of the lights in front of the player. A light that held a slot and
        // has gone dark for a moment keeps it (see stillHeld).
        Minecraft mc = Minecraft.getInstance();
        net.minecraft.world.phys.Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
        // The selected light goes first only while something shows the selection: the editor, or the
        // wireframes with their gizmo. The selection outlives the editor, and a light clicked long ago
        // would otherwise keep its slot, and the one projector picture, far behind the player.
        java.util.UUID selected = net.luminary.ui.LuminaryPaneEditor.isOpen() || net.luminary.render.WireframeRenderer.isEnabled()
                ? LuminaryModClient.getSelectedId() : null;
        long now = System.nanoTime();
        ShadowManager.pickCasters(net.luminary.render.ShownLight.all(), selected, camPos,
                l -> stillHeld(l, now), quality.maxSpotCasters, quality.maxPointCasters,
                spotCasters, pointCasters);

        ClientLevel world = mc.level;
//? if fabric && <1.21.10 {
        Camera camera = context.camera();
        if ((spotCasters.isEmpty() && pointCasters.isEmpty()) || world == null || camera == null) {
//?} else {

        /*if ((spotCasters.isEmpty() && pointCasters.isEmpty()) || world == null) {
*///?}
            ShadowManager.clear();
            GoboTexture.setActive(-1, "");
            BlockShadowRenderer.forgetIdle(world);
            // No light casts now. The slots go; the maps stay a while in case a light comes back.
            forgetSlots();
            holdLayers(0, 0, now);
            if (spotHeld == 0) SpotShadowMap.ensure(0, 0);
            if (pointHeld == 0) PointShadowMap.ensure(0, 0);
            return;
        }
        BlockShadowRenderer.forgetIdle(world);
//? if fabric && <1.21.10 {
        float tickDelta = context.tickCounter().getGameTimeDeltaPartialTick(false);
//?} else {

        /*float tickDelta = mc.getTimer().getGameTimeDeltaPartialTick(false);
*///?}

        // The arrays hold room for the casters, grown at once in powers of two and shrunk after a while,
        // within the quality's video memory budget (holdLayers, ShadowMapBudget).
        holdLayers(spotCasters.size(), pointCasters.size(), now);
        ShadowMapBudget.Plan plan = ShadowMapBudget.plan(quality, spotHeld, pointHeld,
                ShadowArrays.maxLayers(), ShadowArrays.bytesPerTexel());
        // Room held for casters still to come must never cost the casters in use their map size: when
        // the arrays sized for only those would be drawn larger, they are held at that size instead.
        ShadowMapBudget.Plan inUse = ShadowMapBudget.plan(quality, spotCasters.size(), pointCasters.size(),
                ShadowArrays.maxLayers(), ShadowArrays.bytesPerTexel());
        if (inUse.spotRes() > plan.spotRes() || inUse.pointRes() > plan.pointRes()) {
            spotHeld = spotCasters.size();
            pointHeld = pointCasters.size();
            spotLowSince = 0;
            pointLowSince = 0;
            plan = inUse;
        }

        // Before ensure(): rebuilding the maps binds framebuffers and sets the clear colour too.
        BakeGlState.save();
        try {
            SpotShadowMap.ensure(plan.spotRes(), plan.spotLayers());
            PointShadowMap.ensure(plan.pointRes(), plan.pointLights());
            int spotRes = SpotShadowMap.getResolution(), pointRes = PointShadowMap.getResolution();
            ShadowManager.noteMapSizes(quality, spotRes, pointRes,
                    SpotShadowMap.getLayers() > 0 && spotRes < quality.resolution,
                    PointShadowMap.getCasters() > 0 && pointRes < quality.pointResolution());
            // GL's layer limit or its memory may have left room for fewer casters than were picked; the
            // last picked go without, and count as left out.
            ShadowManager.trimToRoom(spotCasters, pointCasters, SpotShadowMap.getLayers(), PointShadowMap.getCasters(), selected);
            int spotGen = SpotShadowMap.getGeneration(), pointGen = PointShadowMap.getGeneration();
            assignSlots(SPOT_LAYER, SPOT_BAKED, spotCasters, SpotShadowMap.getLayers());
            assignSlots(POINT_SLOT, POINT_BAKED, pointCasters, PointShadowMap.getCasters());
            DARK_SINCE.keySet().removeIf(id -> !SPOT_LAYER.containsKey(id) && !POINT_SLOT.containsKey(id));
//? if >=26.1 {
            /*depthZeroToOne = clipsDepthZeroToOne();
            upperLeft = clipsUpperLeft();
*///?}

            // Every caster's block scan is kept current each frame. A rescan that finds other blocks
            // changes its stamp, and that is what draws the light's map again.
            for (LuminaryLight c : spotCasters)  if (c.castsBlockShadows()) BlockShadowRenderer.updateCache(world, c);
            for (LuminaryLight c : pointCasters) if (c.castsBlockShadows()) BlockShadowRenderer.updateCache(world, c);

            // Which maps to draw this frame: those that changed, within the quality's budget, the oldest
            // waiting and then the nearest first.
            java.util.List<Vec3> bodies = bodiesNearCasters(world, spotCasters, pointCasters);
            java.util.List<Due> due = new java.util.ArrayList<>();
            collectDue(due, spotCasters, false, spotGen, quality, bodies, camPos, selected, now);
            collectDue(due, pointCasters, true, pointGen, quality, bodies, camPos, selected, now);
            java.util.List<Due> bake = chooseBakes(due, quality.bakeBudget);
//? if >=1.21.5 {

            /*// Capture living-entity silhouettes once for this frame, for the casters drawn now. The VBO is
            // shared by every one of them, so this costs one capture, not one per caster; each caster draws
            // only the bodies within its own reach, the same ones bodiesNear watches for it. How the
            // geometry is caught differs by version (EntityShadowRenderer explains each way), but every
            // version from 1.21.5 up has one, 26.x included.
            java.util.List<LuminaryLight> entityCasters = new java.util.ArrayList<>();
            for (Due d : bake) if (d.light().castsEntityShadows()) entityCasters.add(d.light());
            if (entityCasters.isEmpty()) EntityShadowRenderer.clear();
            else                         EntityShadowRenderer.capture(world, entityCasters, tickDelta);
*///?}

            if (!bake.isEmpty()) {
                // --- save GL + RenderSystem state we are about to clobber ---
                int prevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
                int[] prevViewport = new int[4];
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, prevViewport);
                // A leftover GUI scissor rect silently clips the depth clears below, leaving stale
                // occluders burned into the maps. Drop it for the bake and restore after.
                boolean hadScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
                if (hadScissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
                // 26.2 renders reverse-Z and leaves the depth clear value at 0, which would clear every
                // shadow layer to "fully occluded". Our clears force 1.0 (far); put the game's value back after.
                double prevClearDepth = GL11.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE);
                boolean prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
//? if <1.21.5 {
                Matrix4f prevProj = new Matrix4f(RenderSystem.getProjectionMatrix());
//? if <1.21.2 {
                VertexSorting prevSorter = RenderSystem.getVertexSorting();
//?} else {

                /*com.mojang.blaze3d.ProjectionType prevSorter = RenderSystem.getProjectionType();
*///?}

                EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
//? if fabric {
                dispatcher.prepare(world, camera, mc.getCameraEntity());
//?} else {
                /*dispatcher.prepare(world, mc.gameRenderer.getMainCamera(), mc.getCameraEntity());
*///?}
                MultiBufferSource.BufferSource immediate = mc.renderBuffers().bufferSource();
                PoseStack matrices = new PoseStack();
                Matrix4fStack mv = RenderSystem.getModelViewStack();
//?} else {

                /*GL11.glDepthMask(true);
*///?}

                try {
//? if <1.21.5 {
                    RenderSystem.enableDepthTest();
                    RenderSystem.depthMask(true);

//?}
                    for (Due d : bake) {
                        LuminaryLight caster = d.light();
                        boolean ok;
//? if <1.21.5 {
                        boolean castBlocks = caster.castsBlockShadows();
                        if (d.point()) {
                            ok = bakePoint(caster, d.slot(), pointRes, world, dispatcher, immediate, matrices,
                                    mv, tickDelta, prevSorter, caster.castsEntityShadows(), castBlocks);
                        } else {
                            ok = bakeSpotOrArea(caster, d.slot(), spotRes, world, dispatcher, immediate, matrices,
                                    mv, tickDelta, prevSorter, caster.castsEntityShadows(), castBlocks);
                        }
//?} else {

                        /*ok = d.point() ? bakePoint(caster, d.slot(), pointRes) : bakeSpotOrArea(caster, d.slot(), spotRes);
*///?}
                        java.util.Map<java.util.UUID, Baked> records = d.point() ? POINT_BAKED : SPOT_BAKED;
                        if (ok) records.put(caster.getId(), new Baked(d.slot(), d.point() ? pointGen : spotGen,
                                d.signature(), d.stamp(), d.bodies(), now));
                        else records.remove(caster.getId());
                    }
                } finally {
//? if <1.21.5 {
                    RenderSystem.setProjectionMatrix(prevProj, prevSorter);
//?}
                    GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
                    GL11.glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3]);
                    if (hadScissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
                    GL11.glClearDepth(prevClearDepth);
                    // Restore the mask through RenderSystem where it caches it, so its cache and GL agree.
//? if <1.21.5 {
                    RenderSystem.depthMask(prevDepthMask);
//?} else {
                    /*GL11.glDepthMask(prevDepthMask);
*///?}
                }
            }

            // Every caster whose layer holds its own map is published, drawn this frame or kept from an
            // earlier one. A caster whose layer has nothing of its own yet is sent as not casting.
            java.util.Map<java.util.UUID, Integer> spotSlots  = new java.util.HashMap<>();
            java.util.Map<java.util.UUID, Integer> pointSlots = new java.util.HashMap<>();
            // The directional projectors that have a map, in pick order; one gets the (single) gobo sampler below.
            java.util.List<LuminaryLight> bakedProjectors = new java.util.ArrayList<>();
            // A light dark for a moment keeps its slot and map but is sent as not casting (see stillHeld).
            // The picked picture owner, when it is only dark for a moment: it keeps the picture, so a
            // flicker that touches 0 never hands it to another projector (nothing is drawn for it while dark).
            LuminaryLight darkOwner = null;
            for (LuminaryLight c : spotCasters) {
                Integer layer = SPOT_LAYER.get(c.getId());
                if (layer == null || !holdsOwnMap(SPOT_BAKED.get(c.getId()), layer, spotGen)) continue;
                if (DARK_SINCE.containsKey(c.getId())) {
                    if (c.getId().equals(ShadowManager.pickedImageOwner()) && ShadowManager.projectsImage(c)) darkOwner = c;
                    continue;
                }
                spotSlots.put(c.getId(), layer);
                if (ShadowManager.projectsImage(c)) bakedProjectors.add(c);
            }
            for (LuminaryLight c : pointCasters) {
                Integer slot = POINT_SLOT.get(c.getId());
                if (slot == null || !holdsOwnMap(POINT_BAKED.get(c.getId()), slot, pointGen)) continue;
                if (DARK_SINCE.containsKey(c.getId())) continue;
                pointSlots.put(c.getId(), slot);
            }

            // The (single) gobo sampler goes to the projector the pick chose for its picture. Should that one
            // have no map, to the nearest that has, or last frame's while it is about as near. Worked out
            // before publish, which replaces last frame's owner.
            LuminaryLight goboOwner = darkOwner;
            for (LuminaryLight p : bakedProjectors) {
                if (p.getId().equals(ShadowManager.pickedImageOwner())) goboOwner = p;
            }
            if (goboOwner == null) goboOwner = ShadowManager.goboOwnerFor(bakedProjectors, camPos);
            ShadowManager.publish(spotSlots, pointSlots, goboOwner != null ? goboOwner.getId() : null);
            if (goboOwner != null) {
                GoboTexture.setActive(goboOwner.getGoboIndex(), goboOwner.getGoboName());
            } else {
                GoboTexture.setActive(-1, "");
            }
        } finally {
            BakeGlState.restore();   // last, so its separate read and draw framebuffers win over the rebinds above
        }
    }

    // ---- which layer each caster holds, and when its map is drawn again ----

    /** How long fewer casters than the arrays hold must last before the arrays shrink. */
    private static final long SHRINK_NANOS = 10_000_000_000L;
    /** A map is drawn again at least this often, plus up to half as long again at random, in case a
     *  change came some way nothing here sees. Only with budget to spare. */
    private static final long REFRESH_NANOS = 4_000_000_000L;
    /** A changed map that has waited this long for the budget goes before the nearer ones. */
    private static final long AGED_NANOS = 200_000_000L;

    /** How long a light that holds a slot keeps it while it is dark (brightness 0 here): a blink, the low
     *  point of a pulse or a flicker, or a short dip gives nothing up. */
    private static final long DARK_HOLD_NANOS = 1_000_000_000L;
    // When each light that holds a slot went dark, while it is dark; see stillHeld. A light lit again
    // leaves it, and so does one that no longer holds a slot.
    private static final java.util.Map<java.util.UUID, Long> DARK_SINCE = new java.util.HashMap<>();

    // Casters the arrays are sized for: grown at once in powers of two, shrunk once a quarter or fewer
    // have been needed for SHRINK_NANOS.
    private static int spotHeld = 0, pointHeld = 0;
    private static long spotLowSince = 0, pointLowSince = 0;
    // The layer (spot and panel) or cube slot (point) each caster holds while it casts. A caster keeps
    // its own until it stops casting, so its map isn't drawn again only because another light came or went.
    private static final java.util.Map<java.util.UUID, Integer> SPOT_LAYER = new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Integer> POINT_SLOT = new java.util.HashMap<>();
    // What each caster's map was drawn from, while it holds its layer.
    private static final java.util.Map<java.util.UUID, Baked> SPOT_BAKED = new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Baked> POINT_BAKED = new java.util.HashMap<>();

    /** What one caster's map was drawn from: its layer or slot and the array's generation, the light's
     *  shape and place (signature), its block scan stamp, whether bodies were near, and when. */
    private static final class Baked {
        final int slot;
        final int generation;
        final long signature;
        final long stamp;
        final boolean bodies;
        final long refreshAt;
        long waitingSince = 0;   // when it first needed drawing again and the budget had no room

        Baked(int slot, int generation, long signature, long stamp, boolean bodies, long now) {
            this.slot = slot;
            this.generation = generation;
            this.signature = signature;
            this.stamp = stamp;
            this.bodies = bodies;
            this.refreshAt = now + REFRESH_NANOS
                    + (long) (java.util.concurrent.ThreadLocalRandom.current().nextDouble() * REFRESH_NANOS * 0.5);
        }
    }

    /** One caster that may be drawn this frame. {@code priority}: 0 its layer holds nothing of its own,
     *  1 changed and waited past AGED_NANOS, 2 changed, 3 only due for its safety redraw. Within a priority
     *  the pick's order holds: {@code group} 0 for the projector showing its picture, 1 for the selected
     *  light, 2 for the rest, then by {@code distance} from the camera. */
    private record Due(LuminaryLight light, boolean point, int slot, int priority, int group, double distance,
                       long signature, long stamp, boolean bodies) {}

    /** Frees both arrays and forgets every slot and record. */
    private static void freeMaps() {
        SpotShadowMap.ensure(0, 0);
        PointShadowMap.ensure(0, 0);
        forgetSlots();
        spotHeld = 0;
        pointHeld = 0;
        spotLowSince = 0;
        pointLowSince = 0;
    }

    private static void forgetSlots() {
        SPOT_LAYER.clear();
        POINT_SLOT.clear();
        SPOT_BAKED.clear();
        POINT_BAKED.clear();
        DARK_SINCE.clear();
    }

    /**
     * The brightness the pick ranks a light by: the brightness this client draws it at, except that a light
     * that holds a slot and has been dark (0 or less) for under DARK_HOLD_NANOS counts as barely lit. So a
     * blinking or flickering light keeps its slot and its map through each dark spell, instead of handing
     * them to a waiting light and having its map drawn afresh, outside the bake budget, when it comes back.
     * While dark it is sent as not casting and its map is not drawn. Past DARK_HOLD_NANOS it lets the slot go.
     */
    private static double stillHeld(LuminaryLight l, long now) {
        double b = net.luminary.render.ShownLight.brightness(l);
        java.util.UUID id = l.getId();
        if (b > 0.0) {
            DARK_SINCE.remove(id);
            return b;
        }
        if (!SPOT_LAYER.containsKey(id) && !POINT_SLOT.containsKey(id)) return b;
        long since = DARK_SINCE.computeIfAbsent(id, k -> now);
        return now - since < DARK_HOLD_NANOS ? Double.MIN_VALUE : b;
    }

    /**
     * Updates how many casters the arrays are sized for. They grow at once to the next power of two at or
     * above the casters needed, up to the quality's cap, so they are made again only a few times as lights
     * come into the pick one by one, not once for each. They shrink, to the next power of two over what is
     * needed, only once a quarter or fewer of them have been needed for SHRINK_NANOS. Every change makes
     * the arrays again, and every map in them is drawn afresh.
     */
    private static void holdLayers(int spotNeed, int pointNeed, long now) {
        ShadowQuality q = ShadowSettings.getQuality();
        spotHeld = Math.min(spotHeld, Math.max(spotNeed, q.maxSpotCasters));
        pointHeld = Math.min(pointHeld, Math.max(pointNeed, q.maxPointCasters));
        if (spotNeed > spotHeld) {
            spotHeld = roundedUp(spotNeed, q.maxSpotCasters);
            spotLowSince = 0;
        } else if (spotNeed * 4 > spotHeld) {
            spotLowSince = 0;
        } else if (spotLowSince == 0) {
            spotLowSince = now;
        } else if (now - spotLowSince >= SHRINK_NANOS) {
            spotHeld = roundedUp(spotNeed, q.maxSpotCasters);
            spotLowSince = 0;
        }
        if (pointNeed > pointHeld) {
            pointHeld = roundedUp(pointNeed, q.maxPointCasters);
            pointLowSince = 0;
        } else if (pointNeed * 4 > pointHeld) {
            pointLowSince = 0;
        } else if (pointLowSince == 0) {
            pointLowSince = now;
        } else if (now - pointLowSince >= SHRINK_NANOS) {
            pointHeld = roundedUp(pointNeed, q.maxPointCasters);
            pointLowSince = 0;
        }
    }

    /** {@code need} rounded up to a power of two, but not past {@code cap} unless {@code need} is; 0 for none. */
    private static int roundedUp(int need, int cap) {
        if (need <= 0) return 0;
        int p = 1;
        while (p < need && p < (1 << 30)) p <<= 1;
        return Math.max(need, Math.min(p, cap));
    }

    /**
     * Keeps each caster on the layer it holds, frees the layers of lights that stopped casting (and any
     * past the array's {@code room}), and gives each new caster the lowest free one, in pick order.
     */
    private static void assignSlots(java.util.Map<java.util.UUID, Integer> slots, java.util.Map<java.util.UUID, Baked> baked,
                                    java.util.List<LuminaryLight> casters, int room) {
        java.util.Set<java.util.UUID> ids = new java.util.HashSet<>();
        for (LuminaryLight c : casters) ids.add(c.getId());
        slots.entrySet().removeIf(e -> !ids.contains(e.getKey()) || e.getValue() >= room);
        baked.keySet().removeIf(id -> !slots.containsKey(id));
        boolean[] used = new boolean[Math.max(0, room)];
        for (int s : slots.values()) used[s] = true;
        int next = 0;
        for (LuminaryLight c : casters) {
            if (slots.containsKey(c.getId())) continue;
            while (next < used.length && used[next]) next++;
            if (next >= used.length) break;
            used[next] = true;
            slots.put(c.getId(), next);
        }
    }

    /** True when {@code b} is a map of its own light in {@code slot} of the array's current generation. */
    private static boolean holdsOwnMap(Baked b, int slot, int generation) {
        return b != null && b.slot == slot && b.generation == generation;
    }

    /** Adds each caster that holds a slot and needs drawing to {@code due}, with its priority. */
    private static void collectDue(java.util.List<Due> due, java.util.List<LuminaryLight> casters, boolean point,
                                   int generation, ShadowQuality q, java.util.List<Vec3> bodies, Vec3 camPos,
                                   java.util.UUID selected, long now) {
        java.util.Map<java.util.UUID, Integer> slots = point ? POINT_SLOT : SPOT_LAYER;
        java.util.Map<java.util.UUID, Baked> records = point ? POINT_BAKED : SPOT_BAKED;
        java.util.UUID imageOwner = ShadowManager.pickedImageOwner();
        for (LuminaryLight c : casters) {
            Integer slot = slots.get(c.getId());
            if (slot == null) continue;
            // Dark for a moment: nothing shows its map, so it waits until the light is lit again.
            if (DARK_SINCE.containsKey(c.getId())) continue;
            long signature = signature(c, q);
            long stamp = c.castsBlockShadows() ? BlockShadowRenderer.scanStamp(c) : 0L;
            boolean near = c.castsEntityShadows() && bodiesNear(c, bodies, q);
            Baked b = records.get(c.getId());
            int priority;
            if (!holdsOwnMap(b, slot, generation)) {
                priority = 0;
            } else if (b.signature != signature || b.stamp != stamp || near || b.bodies) {
                // Changed, or bodies are near (they move): drawn again. A body that left is drawn out once.
                if (b.waitingSince == 0) b.waitingSince = now;
                priority = now - b.waitingSince >= AGED_NANOS ? 1 : 2;
            } else if (now >= b.refreshAt) {
                priority = 3;
            } else {
                continue;
            }
            int group = c.getId().equals(imageOwner) ? 0 : c.getId().equals(selected) ? 1 : 2;
            due.add(new Due(c, point, slot, priority, group, ShadowManager.distanceTo(c, camPos), signature, stamp, near));
        }
    }

    /** The maps drawn this frame, from {@code due}: every one whose layer holds nothing of its own, then the
     *  rest in order while the budget lasts (a point light costs six, the others one). The first changed
     *  map is always drawn, so a point light is never held back by a small budget. */
    private static java.util.List<Due> chooseBakes(java.util.List<Due> due, int budget) {
        due.sort(java.util.Comparator.comparingInt(Due::priority).thenComparingInt(Due::group)
                .thenComparingDouble(Due::distance));
        java.util.List<Due> out = new java.util.ArrayList<>();
        int spent = 0;
        for (Due d : due) {
            int cost = d.point() ? 6 : 1;
            boolean changed = d.priority() <= 2;
            if (d.priority() == 0 || (changed && spent == 0) || spent + cost <= budget) {
                out.add(d);
                spent += cost;
            }
        }
        return out;
    }

    /**
     * A light's shape and place as its map sees them: type, shadow mode, where it is drawn (with the camera
     * for a camera-relative light), its aim (not for a point light), cone, size, roll and block range, and
     * the quality. Any change draws the map again.
     */
    private static long signature(LuminaryLight c, ShadowQuality q) {
        Vec3 p = ShadowManager.worldPosition(c, c.getRenderPosition());
        long h = 17;
        h = h * 31 + c.getType().ordinal();
        h = h * 31 + c.getShadowMode().ordinal();
        h = h * 31 + Double.doubleToLongBits(p.x);
        h = h * 31 + Double.doubleToLongBits(p.y);
        h = h * 31 + Double.doubleToLongBits(p.z);
        if (c.getType() != LuminaryLight.Type.POINT) {
            Vec3 d = c.getRenderDirection();
            h = h * 31 + Double.doubleToLongBits(d.x);
            h = h * 31 + Double.doubleToLongBits(d.y);
            h = h * 31 + Double.doubleToLongBits(d.z);
            h = h * 31 + Float.floatToIntBits(c.getAngle());
            h = h * 31 + Float.floatToIntBits(c.getWidth());
            h = h * 31 + Float.floatToIntBits(c.getHeight());
            h = h * 31 + Float.floatToIntBits(c.getRoll());
        }
        h = h * 31 + Float.floatToIntBits(c.getRadius());
        h = h * 31 + Float.floatToIntBits(c.getShadowBlockRange());
        h = h * 31 + q.ordinal();
        return h;
    }

    /** Where the living bodies are this frame, when a caster draws entity shadows; empty otherwise. */
    private static java.util.List<Vec3> bodiesNearCasters(ClientLevel world, java.util.List<LuminaryLight> spot,
                                                          java.util.List<LuminaryLight> point) {
        boolean wanted = false;
        for (LuminaryLight c : spot) wanted |= c.castsEntityShadows();
        for (LuminaryLight c : point) wanted |= c.castsEntityShadows();
        if (!wanted) return java.util.List.of();
        java.util.List<Vec3> out = new java.util.ArrayList<>();
        for (net.minecraft.world.entity.Entity e : world.entitiesForRendering()) {
            if (!(e instanceof net.minecraft.world.entity.LivingEntity)) continue;
            if (FlywheelCompat.skipEntity(e)) continue;
            out.add(e.position());
        }
        return out;
    }

    /** True when a living body is within the light's block range (capped by the quality) plus the margin
     *  entity shadows use, so it lands in the light's map. */
    private static boolean bodiesNear(LuminaryLight c, java.util.List<Vec3> bodies, ShadowQuality q) {
        if (bodies.isEmpty()) return false;
        Vec3 lp = ShadowManager.worldPosition(c, c.getRenderPosition());
        double r = Math.min(c.getShadowBlockRange(), q.blockRangeCap) + 3.0;
        for (Vec3 b : bodies) {
            if (b.distanceToSqr(lp) <= r * r) return true;
        }
        return false;
    }

    /** The winding a glass face facing the light has on screen: counter-clockwise in a spot or point view,
     *  clockwise in the mirrored panel view, each the other way round while GL's clip origin is the upper left. */
    private static int glassFrontFace(boolean panel) {
        return panel != upperLeft ? GL11.GL_CW : GL11.GL_CCW;
    }

//? if >=26.1 {

    /*/^*
     * True when GL is clipping depth to 0..1 rather than the usual -1..1.
     *
     * <p>26.2 and 26.3 turn on glClipControl(LOWER_LEFT, ZERO_TO_ONE) for the whole game when the
     * driver has it. Iris 1.11.4 and 1.11.7 switch the game's own matrices back to -1..1 while a
     * pack draws the level but leave that GL setting on, and our depth programs are plain GL that
     * Iris never patches. So a -1..1 light projection here stores z/w instead of (z/w + 1) / 2, and
     * luminary.glsl decodes every occluder as nearer to the light than it really is (about half
     * the distance for anything close). Every block then shadows its own lit face, and with block
     * shadows on the light seems to stop lighting anything at all. Building the projection in 0..1
     * form when this is on stores exactly the depth the shader expects. It reads the live setting
     * because Iris 1.11.2 for 26.2 flips it every frame instead; 26.1.2 never turns it on at all.
     *
     * <p>Only called once Iris has a pack in use, so never on the Vulkan backend.
     ^/
    private static boolean clipsDepthZeroToOne() {
        if (!org.lwjgl.opengl.GL.getCapabilities().GL_ARB_clip_control) return false;
        return GL11.glGetInteger(org.lwjgl.opengl.ARBClipControl.GL_CLIP_DEPTH_MODE)
                == org.lwjgl.opengl.ARBClipControl.GL_ZERO_TO_ONE;
    }

    /^* True when GL's clip origin is the upper left, which flips the winding the glass pass culls by. The
     *  game sets the lower left today; read live like the depth mode. ^/
    private static boolean clipsUpperLeft() {
        if (!org.lwjgl.opengl.GL.getCapabilities().GL_ARB_clip_control) return false;
        return GL11.glGetInteger(org.lwjgl.opengl.ARBClipControl.GL_CLIP_ORIGIN)
                == org.lwjgl.opengl.ARBClipControl.GL_UPPER_LEFT;
    }

*///?}
    /** SPOT (perspective) / AREA (orthographic) into 2D-array layer {@code layer}. */
//? if <1.21.5 {
    private static boolean bakeSpotOrArea(LuminaryLight caster, int layer, int res, ClientLevel world,
            EntityRenderDispatcher dispatcher, MultiBufferSource.BufferSource immediate, PoseStack matrices,
//? if <1.21.2 {
            Matrix4fStack mv, float tickDelta, VertexSorting sorter, boolean castEntities, boolean castBlocks) {
//?} else {

            /*Matrix4fStack mv, float tickDelta, com.mojang.blaze3d.ProjectionType sorter, boolean castEntities, boolean castBlocks) {
*///?}
//?} else {

    /*private static boolean bakeSpotOrArea(LuminaryLight caster, int layer, int res) {
*///?}
        if (SpotShadowMap.getGlTextureId() == 0 || layer >= SpotShadowMap.getLayers()) return false;

        // Entity-attached lights ride per frame; a camera-relative one is placed where the light buffer puts it.
        Vec3 lp = ShadowManager.worldPosition(caster, caster.getRenderPosition());
        Vec3 d  = caster.getRenderDirection().normalize();   // smoothed / entity-tracked aim (see LightAim)
        float near = 0.05f;
        float far  = Math.max(caster.getRadius(), near + 0.01f);

        Matrix4f lightProj;
        Matrix4f lightView;

        if (caster.getType() == LuminaryLight.Type.AREA) {
            // Orthographic rectangular-panel projection (area light = parallel box-beam).
            float hw = caster.getWidth()  > 0.001f ? caster.getWidth()  * 0.5f : caster.getRadius() * 0.5f;
            float hh = caster.getHeight() > 0.001f ? caster.getHeight() * 0.5f : caster.getRadius() * 0.5f;

            Vector3f n   = new Vector3f((float) d.x, (float) d.y, (float) d.z).normalize();
            Vector3f up0 = Math.abs(n.y) < 0.999f ? new Vector3f(0f, 1f, 0f) : new Vector3f(1f, 0f, 0f);
            Vector3f tRaw = new Vector3f(up0).cross(n).normalize();   // cross(up0, n)
            Vector3f bRaw = new Vector3f(n).cross(tRaw);              // cross(n, tRaw)
            float roll = (float) Math.toRadians(caster.getRoll());
            float cr = (float) Math.cos(roll), sr = (float) Math.sin(roll);
            Vector3f tangent   = new Vector3f(tRaw).mul(cr).add(new Vector3f(bRaw).mul(sr));
            Vector3f bitangent = new Vector3f(bRaw).mul(cr).sub(new Vector3f(tRaw).mul(sr));

            float lx = (float) lp.x, ly = (float) lp.y, lz = (float) lp.z;
            float tl = tangent.x * lx + tangent.y * ly + tangent.z * lz;
            float bl = bitangent.x * lx + bitangent.y * ly + bitangent.z * lz;
            float nl = n.x * lx + n.y * ly + n.z * lz;

            // World to panel space, built by hand from the same rolled basis as the shader, so the
            // map's x and y run along the panel's width and height. Row 2 is the negated normal:
            // the view looks down -z, as GL's ortho expects.
            lightView = new Matrix4f();
            lightView.setRow(0, new Vector4f(tangent.x,   tangent.y,   tangent.z,   -tl));
            lightView.setRow(1, new Vector4f(bitangent.x, bitangent.y, bitangent.z, -bl));
            lightView.setRow(2, new Vector4f(-n.x,        -n.y,        -n.z,         nl));
            lightView.setRow(3, new Vector4f(0f, 0f, 0f, 1f));
//? if >=26.1 {
            /*lightProj = new Matrix4f().ortho(-hw, hw, -hh, hh, near, far, depthZeroToOne);
*///?} else {
            lightProj = new Matrix4f().ortho(-hw, hw, -hh, hh, near, far);
//?}
        } else {
            // Perspective cone projection (spotlight / DIRECTIONAL).
            // MUST mirror the shader's clamp (0.01..1.55 rad): past ~88.8deg the fovy passes 180deg,
            // tan() flips sign and the projection inverts: the map fills with garbage depth that
            // shadows EVERYTHING, so the light blacks out when the Outer Cone slider crosses 90.
            float halfAngle = (float) Math.min(Math.max(Math.toRadians(caster.getAngle()), 0.01), 1.55);
            float upX = 0f, upY = 1f, upZ = 0f;
            if (Math.abs(d.y) > 0.99) { upX = 0f; upY = 0f; upZ = 1f; }
//? if >=26.1 {
            /*lightProj = new Matrix4f().perspective(2f * halfAngle, 1f, near, far, depthZeroToOne);
*///?} else {
            lightProj = new Matrix4f().perspective(2f * halfAngle, 1f, near, far);
//?}
            lightView = new Matrix4f().setLookAt(
                    (float) lp.x, (float) lp.y, (float) lp.z,
                    (float) (lp.x + d.x), (float) (lp.y + d.y), (float) (lp.z + d.z),
                    upX, upY, upZ);
        }

        SpotShadowMap.bindLayer(layer);
        GL11.glViewport(0, 0, res, res);
        GL11.glClearDepth(1.0);   // far, whatever the game's (reverse-Z on 26.2) clear value is
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
//? if <1.21.5 {
        RenderSystem.setProjectionMatrix(lightProj, sorter);
        mv.pushMatrix();
        mv.set(lightView);
//? if <1.21.2 {
        RenderSystem.applyModelViewMatrix();
//?}
//?}

//? if <1.21.5 {
        renderOccludersPass(world, caster, dispatcher, immediate, matrices, tickDelta, castEntities, castBlocks);
//?} else {

        /*Matrix4f mvp = new Matrix4f(lightProj).mul(lightView);
        if (caster.castsBlockShadows()) {
            BlockShadowRenderer.renderSolid(caster, mvp);
            BlockShadowRenderer.renderCutout(caster, mvp);
        }
        if (caster.castsEntityShadows()) EntityShadowRenderer.renderInto(caster, mvp);
*///?}

//? if <1.21.5 {
        mv.popMatrix();
//? if <1.21.2 {
        RenderSystem.applyModelViewMatrix();
//?}
//?}

        // Glass pass: ALWAYS clear this caster's glass layers on tiers with glass shadows, so the shader
        // samples a known state (white = no glass); render glass for block casters. Each glass face facing
        // the light multiplies in its (1 - alpha) share: tinted from Fancy up, plain on Fast. The panel
        // view is mirrored, so its faces facing the light wind the other way. Pre-1.21.5 this is a
        // raw-GL pass with an explicit MVP, independent of the RenderSystem matrices.
        ShadowQuality glassQuality = ShadowSettings.getQuality();
        if (glassQuality.glassShadows) {
            SpotShadowMap.bindTransLayer(layer);
            GL11.glViewport(0, 0, res, res);
            boolean mono = !glassQuality.coloredShadows;
            int front = glassFrontFace(caster.getType() == LuminaryLight.Type.AREA);
//? if <1.21.5 {
            if (castBlocks) {
                Matrix4f mvp = new Matrix4f(lightProj).mul(lightView);
                BlockShadowRenderer.renderTranslucent(caster, mvp, mono, front);
            }
//?} else {

            /*if (caster.castsBlockShadows()) BlockShadowRenderer.renderTranslucent(caster, mvp, mono, front);
*///?}
        }
        return true;
    }

    /** POINT: render the occluders into caster slot {@code slot}'s 6 cube faces (90deg perspective each). */
//? if <1.21.5 {
    private static boolean bakePoint(LuminaryLight caster, int slot, int res, ClientLevel world,
            EntityRenderDispatcher dispatcher, MultiBufferSource.BufferSource immediate, PoseStack matrices,
//? if <1.21.2 {
            Matrix4fStack mv, float tickDelta, VertexSorting sorter, boolean castEntities, boolean castBlocks) {
//?} else {

            /*Matrix4fStack mv, float tickDelta, com.mojang.blaze3d.ProjectionType sorter, boolean castEntities, boolean castBlocks) {
*///?}
//?} else {

    /*private static boolean bakePoint(LuminaryLight caster, int slot, int res) {
*///?}
        if (PointShadowMap.getGlTextureId() == 0 || slot >= PointShadowMap.getCasters()) return false;
        ShadowQuality glassQuality = ShadowSettings.getQuality();
        boolean mono = !glassQuality.coloredShadows;
        int front = glassFrontFace(false);

        // Entity-attached lights ride per frame (LightAim); a camera-relative one is placed where the light buffer puts it.
        Vec3 lp = ShadowManager.worldPosition(caster, caster.getRenderPosition());
        float near = 0.05f;
        float far  = Math.max(caster.getRadius(), near + 0.01f);
//? if >=26.1 {
        /*Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(90.0), 1f, near, far, depthZeroToOne);
*///?} else {
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(90.0), 1f, near, far);
//?}

        GL11.glViewport(0, 0, res, res);
//? if <1.21.5 {
        RenderSystem.setProjectionMatrix(proj, sorter);
//?}

        float lx = (float) lp.x, ly = (float) lp.y, lz = (float) lp.z;
        for (int face = 0; face < 6; face++) {
            PointShadowMap.bindFace(slot, face);
            GL11.glClearDepth(1.0);   // far, whatever the game's (reverse-Z on 26.2) clear value is
            GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
            Matrix4f view = new Matrix4f().setLookAt(
                    lx, ly, lz,
                    lx + FACE_DIR[face][0], ly + FACE_DIR[face][1], lz + FACE_DIR[face][2],
                    FACE_UP[face][0], FACE_UP[face][1], FACE_UP[face][2]);
//? if <1.21.5 {
            mv.pushMatrix();
            mv.set(view);
    //? if <1.21.2 {
        RenderSystem.applyModelViewMatrix();
//?}
//?}

//? if <1.21.5 {
            renderOccludersPass(world, caster, dispatcher, immediate, matrices, tickDelta, castEntities, castBlocks);
//?} else {

            /*Matrix4f mvp = new Matrix4f(proj).mul(view);
            if (caster.castsBlockShadows()) {
                BlockShadowRenderer.renderSolid(caster, mvp);
                BlockShadowRenderer.renderCutout(caster, mvp);
            }
            if (caster.castsEntityShadows()) EntityShadowRenderer.renderInto(caster, mvp);
*///?}

//? if <1.21.5 {
            mv.popMatrix();
//? if <1.21.2 {
            RenderSystem.applyModelViewMatrix();
//?}
//?}

            // Glass pass for this face: glass dims, and from Fancy up tints, the light passing
            // through. Pre-1.21.5 this is raw GL with an explicit MVP.
            if (glassQuality.glassShadows) {
                PointShadowMap.bindTransFace(slot, face);
                GL11.glViewport(0, 0, res, res);
//? if <1.21.5 {
                if (castBlocks) {
                    Matrix4f mvp = new Matrix4f(proj).mul(view);
                    BlockShadowRenderer.renderTranslucent(caster, mvp, mono, front);
                }
//?} else {

                /*if (caster.castsBlockShadows()) BlockShadowRenderer.renderTranslucent(caster, mvp, mono, front);
*///?}
            }
        }
        return true;
    }

    // Render the occluders (entities + blocks) once with the matrices currently on RenderSystem.
//? if <1.21.5 {
    private static void renderOccludersPass(ClientLevel world, LuminaryLight caster, EntityRenderDispatcher dispatcher,
            MultiBufferSource.BufferSource immediate, PoseStack matrices, float tickDelta,
            boolean castEntities, boolean castBlocks) {
        if (castEntities) {
            // The same rule as the 1.21.5 and later path (EntityShadowRenderer.inRange): living
            // entities within the light's block range, capped by the shadow quality, plus a margin.
            Vec3 lightPos = ShadowManager.worldPosition(caster, caster.getRenderPosition());
            double reach = Math.min(caster.getShadowBlockRange(), ShadowSettings.getQuality().blockRangeCap)
                    + ENTITY_REACH_MARGIN;
            AABB around = AABB.ofSize(lightPos, reach * 2, reach * 2, reach * 2);
            for (Entity entity : world.getEntities((Entity) null, around, e -> e instanceof LivingEntity)) {
                if (entity.position().distanceToSqr(lightPos) > reach * reach) continue;
                if (BROKEN_RENDERERS.contains(entity.getType())) continue;
                if (FlywheelCompat.skipEntity(entity)) continue;   // Flywheel owns these renderers

                // Drawn where the frame shows it, between its last two ticks, at full brightness:
                // only its depth goes into the map.
                Vec3 at = entity.getPosition(tickDelta);
                try {
//? if <1.21.2 {
                    dispatcher.render(entity, at.x, at.y, at.z, entity.getViewYRot(tickDelta), tickDelta, matrices,
                            immediate, LightTexture.FULL_BRIGHT);
//?} else {

                    /*dispatcher.render(entity, at.x, at.y, at.z, tickDelta, matrices, immediate, LightTexture.FULL_BRIGHT);
*///?}
                } catch (Throwable t) {
                    // A modded renderer that can't run outside the normal frame must not take down
                    // the pass (or the rest of the frame), so its type is skipped from now on.
                    if (BROKEN_RENDERERS.add(entity.getType())) {
                        net.luminary.LuminaryMod.LOGGER.warn(
                                "Luminary: entity type {} failed to render in the shadow pass, skipping it from now on",
                                entity.getType(), t);
                    }
                }
            }
        }

        if (castBlocks) {
            BlockShadowRenderer.renderCutout(world, caster, immediate, matrices);
            // Cut-out blocks are drawn on their own, with a nearest sampler with no mipmaps on texture
            // unit 0, so a leaf or a bar drawn small in the shadow map tests the same level 0 texels
            // as the colour pass. The atlas's own filter is not touched, so the game's record of it
            // stays right. Flushing the layer here keeps the draw order. Iris's batching buffer
            // ignores a one-layer flush; the blocks then draw below with the atlas's filter.
            int prevSampler = LuminaryTextures.bindNearestSampler();
            try {
                immediate.endBatch(RenderType.cutoutMipped());   // the layer BlockShadowRenderer.renderCutout fills
            } finally {
                LuminaryTextures.restoreSampler(prevSampler);
            }
        }
        immediate.endBatch();
        if (castBlocks) {
            BlockShadowRenderer.renderSolid(caster);
        }
    }
//?}
}
