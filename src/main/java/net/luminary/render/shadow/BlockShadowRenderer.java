package net.luminary.render.shadow;

// 26.x rebuilt block model drawing: BlockRenderDispatcher and ItemBlockRenderTypes are gone. There
// the occluders read each block's baked quads straight from its model instead (captureBlock and
// isTranslucentModel below). Everything else in this file is shared by every version.
//? if <1.21.5 {
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
//?}
import net.luminary.LuminaryMod;
import net.luminary.light.LuminaryLight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
//? if <1.21.5 {
import net.minecraft.client.renderer.GameRenderer;
//?}
//? if <26.1 {
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.MultiBufferSource;
//?}
//? if <1.21.11 {
import net.minecraft.client.renderer.RenderType;
//?}
//? if <26.1 {
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
//?}
//? if >=1.21.6 && <26.1 {

/*import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
*///?}
//? if >=1.21.11 && <26.1 {

/*import net.minecraft.client.renderer.rendertype.RenderType;
*///?}
//? if <26.1 {
import net.minecraft.client.renderer.texture.OverlayTexture;
//?}
//? if >=26.1 {

/*import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.util.RandomSource;
import org.joml.Vector3fc;
*///?}
//? if <1.21.5 {
import net.minecraft.client.resources.model.BakedModel;
//?}
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
//? if <1.21.5 {
import net.minecraft.util.RandomSource;
//?}
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
//? if <1.21.5 {
import org.lwjgl.opengl.GL11;
//?}
import org.joml.Matrix4f;

//? if >=1.21.5 {

/*import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
*///?}
import java.util.ArrayList;
import java.util.List;

/**
 * Collects the world blocks around a shadow-casting light and draws them into the bound shadow depth
 * FBO, so blocks cast shadows. A spot light keeps only the blocks near its cone; point and panel
 * lights keep everything in range and the bake's projection clips the rest. The scan is cached per
 * light and redone when the light moves half a block, its type, range or cone changes, a spot light
 * turns past its scan's margin, or the world in its range changes: a block changes or a chunk arrives
 * (see ClientLevelBlockChangeMixin). Changes that come close together make one rescan, at most
 * LATEST_NANOS after the first. Every timer here runs on real time, not game ticks, so all of this
 * works with the clock frozen. Every two to three seconds a scan is redone anyway (longer for a long
 * range), in case a change came another way; each light's timer is offset at random and only one such
 * rescan runs a frame, so many lights don't all rescan in the same frame. A light that casts no block
 * shadows for a while loses its scan, and past MAX_CACHES scans the one used longest ago goes.
 * Each scan carries a stamp ({@link #scanStamp}) that changes only when what it found changed, so the
 * baker draws a light's map again only when its blocks really changed.
 * Render thread only, which is also where the game applies block changes.
 *
 * <p>Two paths:
 * <ul>
 *   <li><b>Solid full cubes</b> (stone, dirt, ...): cheap 1x1x1 depth cubes via the position shader.</li>
 *   <li><b>Cutout blocks</b> (iron bars, fences, glass, leaves, stairs, slabs, ...): their real baked
 *       model rendered through the cutout render layer, which alpha-discards transparent texels. Light
 *       therefore passes through both model gaps (no geometry) and texture gaps (transparent pixels).</li>
 *   <li><b>Translucent blocks</b> (stained and tinted glass, ice, slime, honey), on every tier: drawn
 *       into the shadow maps' glass layers, where each texel lets through (1 - alpha) of the light. From
 *       Fancy up that share is tinted by the texel's colour; on Fast it is plain, with no colour. They
 *       never go into the depth map, so glass dims light rather than blocking it. A block the light sits
 *       in, such as a stained glass lamp, acts on the light where it leaves the block.</li>
 * </ul>
 *
 * <p>From 1.21.5 a translucent block is captured as the world draws it, with its neighbours known, so a
 * connected-texture mod's joined sprites shade the light as they show; the same capture gives its glass
 * depth, its glass colour and the texture edges read for stacked panes.
 */
public final class BlockShadowRenderer {

    private static final long   REBUILD_NANOS   = 2_000_000_000L;   // a scan is redone this often anyway, 2 s
    private static final long   SETTLE_NANOS    = 150_000_000L;     // a run of world changes has ended after 0.15 s without one
    private static final long   LATEST_NANOS    = 600_000_000L;     // but no rescan waits longer than 0.6 s after the first
    private static final double MOVE_THRESHOLD2 = 0.25;   // rescan when the light moves > 0.5 block
    private static final int    MAX_CACHES      = 96;     // scans kept, above Extreme's 64 casters; the least recently used goes
    private static final long   IDLE_NANOS      = 10_000_000_000L;  // a scan unused for 10 s is freed
    private static final double CONE_MARGIN     = 0.2;    // cone cull keeps blocks this far (in cosine) outside the cone

    /** One cached occluder scan per shadow-casting light. */
    private static final class Cache {
        final List<BlockPos> solid       = new ArrayList<>();
        final List<BlockPos> cutout      = new ArrayList<>();
        final List<BlockPos> translucent = new ArrayList<>();
        Vec3 pos = null;
        int scanRadius = 0;       // how far the last scan reached from pos, in blocks
        boolean built = false;    // scanned at least once
        long builtAt;             // System.nanoTime() of the last scan
        long usedAt;              // when the light last cast block shadows
        boolean changed = false;  // the world in range changed since the last scan
        long firstChange;         // when the first of those changes came
        long lastChange;          // and the latest
        String paramSig = null;   // shadow-shaping params (range/angle/type) at last scan
        Vec3 scanDir = null;      // the aim the last scan was culled with
        long jitter;              // this scan's random share added to the periodic rescan time
        long contentHash;         // what the last scan found: positions and states of every kept block
        long stamp;               // changes only when contentHash does; see scanStamp

        void worldChanged(long now) {
            if (!changed) firstChange = now;
            changed = true;
            lastChange = now;
        }
//? if >=1.21.5 {

        /*int vbo = 0;
        int vertexCount = 0;
        int cutoutVbo = 0;
        int cutoutVertexCount = 0;
*///?}
        int transVbo = 0;
        int transVertexCount = 0;   // every glass face, after the shown ones: the nearest-glass depth pass
        int transShownCount = 0;    // all but faces hidden behind the same glass, first: the colour pass
        // Each glass block in the buffer, in buffer order: its x, y and z, and its colour first vertex and
        // count, then its depth first vertex and count. Null with no buffer. See holdingLight.
        int[] transBlocks = null;
        int[] transRanges = null;
        // The last holdingLight answer, for the light position and block list it was worked out for.
        Vec3 insideAt = null;
        int[] insideFor = null;
        int[] insideRanges = null;

//? if <1.21.5 {
        void deleteTransVbo() {
//?} else {

        /*void deleteVbo() {
            LuminaryDepthProgram.deleteVbo(vbo);
            LuminaryCutoutDepthProgram.deleteVbo(cutoutVbo);
*///?}
            LuminaryColorDepthProgram.deleteVbo(transVbo);
//? if >=1.21.5 {

            /*vbo = 0;
            vertexCount = 0;
            cutoutVbo = 0;
            cutoutVertexCount = 0;
*///?}
            transVbo = 0;
            transVertexCount = 0;
            transShownCount = 0;
            transBlocks = null;
            transRanges = null;
        }
    }

    private static final java.util.Map<java.util.UUID, Cache> CACHES = new java.util.HashMap<>();
    // Rescans for a world change made this frame. One a frame per eight cached scans is allowed (at
    // least one), so a change near many lights at once spreads their rescans over a few frames, nearest
    // light first, without the last waiting a second. forgetIdle starts each frame.
    private static int changeRescans = 0;
    private static int changeRescanRoom = 1;
    // Periodic rescans made this frame, also one a frame.
    private static int periodicRescans = 0;
    // Source of scan stamps: each scan whose blocks differ from its last takes the next one.
    private static long nextStamp = 1;
//? if <1.21.5 {
    private static final RandomSource RANDOM = RandomSource.create();
//?}
//? if >=26.1 {

    /*// Reused by captureBlock on 26.x. Rescans run on the render thread only, so sharing is safe.
    private static final RandomSource CAPTURE_RANDOM = RandomSource.create();
    private static final List<BlockStateModelPart> CAPTURE_PARTS = new ArrayList<>();
*///?}

    private BlockShadowRenderer() {}

    /** Force the next updateCache() to rescan every caster (e.g. after a quality/range change). */
    public static void invalidateCache() {
//? if <1.21.5 {
        for (Cache c : CACHES.values()) c.deleteTransVbo();
//?} else {

        /*for (Cache c : CACHES.values()) c.deleteVbo();
*///?}
        CACHES.clear();
    }

    // The world the cached scans belong to. Held weakly, so a world that was left can still be freed.
    private static java.lang.ref.WeakReference<ClientLevel> cacheWorld = new java.lang.ref.WeakReference<>(null);
    // The block atlas the cached scans took their texture coordinates and glass edges from (see
    // GlassEdges.atlasMap). Held weakly too.
    private static java.lang.ref.WeakReference<Object> cacheAtlas = new java.lang.ref.WeakReference<>(null);

    /**
     * Frees the scans, and their buffers, of lights that have cast no block shadows for ten
     * seconds: deleted lights, lights with shadows turned off and lights out of range. Every scan
     * goes when the world changes. The bake calls it once a frame. Render thread only.
     */
    public static void forgetIdle(ClientLevel world) {
        changeRescans = 0;
        changeRescanRoom = Math.max(1, CACHES.size() / 8);
        periodicRescans = 0;
        // A resource reload makes the block atlas again: every scan is taken again, with the new
        // textures, and every map drawn again from it (new scans take new stamps).
        Object atlas = GlassEdges.atlasMap();
        if (atlas != null && atlas != cacheAtlas.get()) {
            if (cacheAtlas.get() != null && !CACHES.isEmpty()) invalidateCache();
            cacheAtlas = new java.lang.ref.WeakReference<>(atlas);
        }
        if (world == null || world != cacheWorld.get()) {
            if (!CACHES.isEmpty()) invalidateCache();
            cacheWorld = new java.lang.ref.WeakReference<>(world);
            return;
        }
        long now = System.nanoTime();
        java.util.Iterator<Cache> it = CACHES.values().iterator();
        while (it.hasNext()) {
            Cache c = it.next();
            if (now - c.usedAt <= IDLE_NANOS) continue;
//? if <1.21.5 {
            c.deleteTransVbo();
//?} else {

            /*c.deleteVbo();
*///?}
            it.remove();
        }
    }

    /**
     * A block changed on this client. Every scan whose range holds it, or holds a block next to it, is
     * redone once the changes stop for a moment (see updateCache). A change that can't alter what a
     * scan keeps is ignored: between two states that draw nothing (air to water), or from one full
     * solid cube to another. Called from ClientLevelBlockChangeMixin.
     */
    public static void onBlockChanged(ClientLevel world, BlockPos pos, BlockState before, BlockState after) {
        if (CACHES.isEmpty() || world != cacheWorld.get() || before == after) return;
        if (!drawn(before) && !drawn(after)) return;
        if (solid(world, pos, before) && solid(world, pos, after)) return;
        long now = System.nanoTime();
        double x = pos.getX() + 0.5, y = pos.getY() + 0.5, z = pos.getZ() + 0.5;
        for (Cache c : CACHES.values()) {
            if (c.pos == null) continue;
            // One block more than the scan's range: a neighbour's change can uncover a buried cube.
            double reach = c.scanRadius + 2.0;
            if (c.pos.distanceToSqr(x, y, z) <= reach * reach) c.worldChanged(now);
        }
    }

    /** A chunk arrived on this client, as it does while a world loads: every scan that reaches into it
     *  is redone, as it may have been made before the chunk was there. */
    public static void onChunkLoaded(ClientLevel world, net.minecraft.world.level.ChunkPos chunk) {
        if (CACHES.isEmpty() || world != cacheWorld.get()) return;
        long now = System.nanoTime();
        double x0 = chunk.getMinBlockX(), x1 = x0 + 16, z0 = chunk.getMinBlockZ(), z1 = z0 + 16;
        for (Cache c : CACHES.values()) {
            if (c.pos == null) continue;
            double reach = c.scanRadius + 2.0;
            if (c.pos.x + reach >= x0 && c.pos.x - reach <= x1 && c.pos.z + reach >= z0 && c.pos.z - reach <= z1) {
                c.worldChanged(now);
            }
        }
    }

    /** True when a scan keeps a block in this state. */
    private static boolean drawn(BlockState state) {
        return !state.isAir() && state.getRenderShape() == RenderShape.MODEL;
    }

    private static boolean solid(ClientLevel world, BlockPos pos, BlockState state) {
//? if <1.21.2 {
        return state.isSolidRender(world, pos);
//?} else {
        /*return state.isSolidRender();
*///?}
    }

    /** Rebuild a caster's cached occluder lists only when the light moved, its shadow settings or the
     *  world in its range changed, or the periodic timer elapsed (the world scan is the costly part;
     *  the per-frame draws reuse the cache). */
    public static void updateCache(ClientLevel world, LuminaryLight light) {
        Cache cache = CACHES.get(light.getId());
        if (cache == null) {
            if (CACHES.size() >= MAX_CACHES) evictLeastRecentlyUsed();
            cache = new Cache();
            CACHES.put(light.getId(), cache);
        }
        long now = System.nanoTime();
        cache.usedAt = now;

        Vec3 lp = ShadowManager.worldPosition(light, light.getPosition());
        // Shadow-shaping params that change WHICH blocks are collected. A GUI edit to any of these
        // must refresh the occluder set immediately, not on the next periodic tick. The aim is
        // checked on its own, as only a spot light's scan depends on it and a tracking spot turns
        // a little on every sync.
        String sig = light.getType() + "|" + light.getShadowBlockRange() + "|" + light.getAngle();
        Vec3 dir = light.getDirection().normalize();
        boolean paramsChanged = !sig.equals(cache.paramSig) || turnedPastScan(light, cache.scanDir, dir);
        boolean moved = cache.pos == null || cache.pos.distanceToSqr(lp) > MOVE_THRESHOLD2;
        // The scan is cubic in range, so a long-throw light must not re-walk its volume on the
        // same cadence as a small one. Stretch the periodic rescan with the volume, normalised so
        // ULTRA and below keep 2 s and the stretch is capped at 8x. World changes, moves and GUI
        // edits rescan on their own, so this is only the fallback.
        int scanRange = (int) Math.ceil(Math.min(light.getShadowBlockRange(),
                ShadowSettings.getQuality().blockRangeCap));
        double volumeRatio = Math.pow(Math.max(1, scanRange) / 48.0, 3);
        long rebuildNanos = REBUILD_NANOS * (long) Math.max(1.0, Math.min(8.0, volumeRatio));
        boolean periodic = cache.built && now - cache.builtAt >= rebuildNanos + cache.jitter;
        // A world change waits for the changes to stop, or LATEST_NANOS after the first, and for
        // LATEST_NANOS since the last scan, so a clock or a crop next to a light rescans it at most
        // that often. Only a few lights a frame rescan for a world change (changeRescanRoom), and one for its timer.
        boolean edited = cache.changed && now - cache.builtAt >= LATEST_NANOS
                && (now - cache.lastChange >= SETTLE_NANOS || now - cache.firstChange >= LATEST_NANOS);
        if (cache.built && !moved && !paramsChanged) {
            if (edited && changeRescans < changeRescanRoom) changeRescans++;
            else if (periodic && periodicRescans == 0) periodicRescans++;
            else return;
        }

//? if <1.21.5 {
        List<BlockPos> solidBlocks  = cache.solid;
        List<BlockPos> cutoutBlocks = cache.cutout;
//?} else {

        /*List<BlockPos> solidBlocks = cache.solid;
*///?}
        solidBlocks.clear();
//? if <1.21.5 {
        cutoutBlocks.clear();
//?} else {

        /*cache.cutout.clear();
*///?}
        cache.translucent.clear();
        cache.pos = lp;
        cache.built = true;
        cache.builtAt = now;
        cache.changed = false;   // a change from here on comes after this scan
        cache.paramSig = sig;
        cache.scanDir = dir;
        cache.jitter = (long) (java.util.concurrent.ThreadLocalRandom.current().nextDouble() * rebuildNanos * 0.5);

        ShadowQuality q = ShadowSettings.getQuality();
        // Glass applies to every caster type: spot and area share the 2D glass arrays; point lights
        // use their own six-face ones. Every tier with shadows collects it (see glassShadows).
        boolean glassCaster = q.glassShadows;
//? if <1.21.5 {
        boolean allowCutout = q.cutout;
        int maxCutout = q.maxCutout;
//?}
        // Per-light range, capped by the client quality tier for performance.
        int r = (int) Math.ceil(Math.min(light.getShadowBlockRange(), q.blockRangeCap));
        cache.scanRadius = r;
        double r2 = (double) r * r;
        // Cone cull only applies to spotlights; area lights are a box-beam (the ortho bake clips them).
        boolean coneCull = light.getType() == LuminaryLight.Type.DIRECTIONAL;
        double cosOuter = Math.cos(Math.toRadians(light.getAngle()));
        int cx = (int) Math.floor(lp.x), cy = (int) Math.floor(lp.y), cz = (int) Math.floor(lp.z);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dy * dy + dz * dz > r2) continue;

                    // Cone cull: keep only blocks roughly inside the spotlight cone (with a margin
                    // so edge blocks aren't dropped). Blocks behind the light never occlude it. The
                    // block the light is in always stays: all its light leaves through it.
                    double bx = cx + dx + 0.5 - lp.x;
                    double by = cy + dy + 0.5 - lp.y;
                    double bz = cz + dz + 0.5 - lp.z;
                    double len = Math.sqrt(bx * bx + by * by + bz * bz);
                    if (coneCull && len > 1e-4 && (dx != 0 || dy != 0 || dz != 0)) {
                        double cosA = (bx * dir.x + by * dir.y + bz * dir.z) / len;
                        if (cosA < cosOuter - CONE_MARGIN) continue;
                    }

                    pos.set(cx + dx, cy + dy, cz + dz);
                    BlockState state = world.getBlockState(pos);
                    if (state.isAir() || state.getRenderShape() != RenderShape.MODEL) continue;

//? if <1.21.2 {
                    if (state.isSolidRender(world, pos)) {
                        // Solid path: cull buried blocks. The 6-neighbour check runs ONLY here, not
                        // for the abundant cutout blocks: leaves are never buried, so checking them
                        // would be wasted work thousands of times over and cause a hitch.
//?} else {

                    /*if (state.isSolidRender()) {
                        // Cull buried blocks: only surface cubes matter for occlusion.
*///?}
                        if (isFullySurrounded(world, pos)) continue;
                        solidBlocks.add(pos.immutable());
                    } else if (glassCaster
//? if <1.21.5 {
                            && ItemBlockRenderTypes.getChunkRenderType(state) == RenderType.translucent()
                            && cache.translucent.size() < q.maxTranslucent) {
                        // Stained/tinted glass, ice, slime, honey: rendered into the glass layers so
//?} else if <1.21.6 {
/*
                            && ItemBlockRenderTypes.getChunkRenderType(state) == RenderType.translucent()
                            && cache.translucent.size() < q.maxTranslucent) {
                        // Stained/tinted glass, ice, slime, honey: rendered into the glass layers so the
*///?} else if <26.1 {

                            /*&& ItemBlockRenderTypes.getChunkRenderType(state) == ChunkSectionLayer.TRANSLUCENT
                            && cache.translucent.size() < q.maxTranslucent) {
                        // Stained/tinted glass, ice, slime, honey: rendered into the glass layers so the
*///?} else {

                            /*&& isTranslucentModel(state)
                            && cache.translucent.size() < q.maxTranslucent) {
                        // Stained/tinted glass, ice, slime, honey: rendered into the glass layers so the
*///?}
                        // light passing through is dimmed (and from Fancy up tinted) rather than blocked.
                        cache.translucent.add(pos.immutable());
//? if <1.21.5 {
                    } else if (allowCutout && cutoutBlocks.size() < maxCutout) {
                        // Cutout path re-renders each block's model per frame, so cap the count.
                        cutoutBlocks.add(pos.immutable());
//?} else {

                    /*} else if (q.cutout && cache.cutout.size() < q.maxCutout) {
                        // Non-full-cube model blocks (leaves, bars, fences, clear glass, foliage):
                        // captured as their real model and alpha-discarded so transparent texels cast
                        // nothing. Translucent glass never comes here: it went to the glass layers.
                        cache.cutout.add(pos.immutable());
*///?}
                    }
//? if <1.21.5 {
                    if (solidBlocks.size() + cutoutBlocks.size() + cache.translucent.size() >= q.maxOccluders) {
//?} else {

                    /*if (solidBlocks.size() + cache.cutout.size() + cache.translucent.size() >= q.maxOccluders) {
                        buildVbo(cache);
                        buildCutoutVbo(world, cache);
*///?}
                        buildTransVbo(world, cache);
                        stampScan(world, cache);
                        LuminaryMod.LOGGER.debug("Luminary block-shadow rescan: {} solid, {} cutout, {} translucent (capped)",
//? if <1.21.5 {
                                solidBlocks.size(), cutoutBlocks.size(), cache.translucent.size());
//?} else {

                                /*solidBlocks.size(), cache.cutout.size(), cache.translucent.size());
*///?}
                        return;
                    }
                }
            }
        }
//? if >=1.21.5 {

        /*buildVbo(cache);
        buildCutoutVbo(world, cache);
*///?}
        buildTransVbo(world, cache);
        stampScan(world, cache);
        LuminaryMod.LOGGER.debug("Luminary block-shadow rescan: {} solid, {} cutout, {} translucent",
//? if <1.21.5 {
                solidBlocks.size(), cutoutBlocks.size(), cache.translucent.size());
//?} else {

                /*solidBlocks.size(), cache.cutout.size(), cache.translucent.size());
*///?}
    }

    /**
     * The stamp of the light's current scan: it changes whenever a rescan finds other blocks, or the same
     * blocks in other states, than the scan before. 0 while the light has no scan. The baker compares it
     * with the stamp its last bake of the light used.
     */
    public static long scanStamp(LuminaryLight light) {
        Cache cache = CACHES.get(light.getId());
        return cache == null || !cache.built ? 0L : cache.stamp;
    }

    /** Hashes what the scan kept, each block's position and state in each list, and gives the scan a new
     *  stamp when that differs from the scan before. States are shared objects, so their identity names them. */
    private static void stampScan(ClientLevel world, Cache cache) {
        long h = 1;
        int list = 0;
        for (List<BlockPos> blocks : List.of(cache.solid, cache.cutout, cache.translucent)) {
            h = h * 31 + (++list);
            for (BlockPos p : blocks) {
                h = h * 31 + p.asLong();
                h = h * 31 + System.identityHashCode(world.getBlockState(p));
            }
        }
        if (cache.stamp == 0 || h != cache.contentHash) cache.stamp = nextStamp++;
        cache.contentHash = h;
    }

    /** Frees the scan used longest ago, and its buffers, to make room for a new one. */
    private static void evictLeastRecentlyUsed() {
        java.util.UUID oldest = null;
        long oldestAt = Long.MAX_VALUE;
        for (java.util.Map.Entry<java.util.UUID, Cache> e : CACHES.entrySet()) {
            if (e.getValue().usedAt < oldestAt) {
                oldestAt = e.getValue().usedAt;
                oldest = e.getKey();
            }
        }
        if (oldest == null) return;
//? if <1.21.5 {
        CACHES.remove(oldest).deleteTransVbo();
//?} else {

        /*CACHES.remove(oldest).deleteVbo();
*///?}
    }

    /**
     * True when a spot light has turned so far from the aim its scan was culled with that blocks now
     * inside its cone could be missing. Half the cull margin may be used up by turning; the rest is
     * kept for blocks that only reach into the cone by a corner. Point and panel scans keep every
     * block in range, so their aim never matters here.
     */
    private static boolean turnedPastScan(LuminaryLight light, Vec3 scanned, Vec3 dir) {
        if (light.getType() != LuminaryLight.Type.DIRECTIONAL) return false;
        if (scanned == null) return true;
        if (scanned.equals(dir)) return false;
        double outer = Math.toRadians(light.getAngle());
        double floor = Math.cos(outer) - CONE_MARGIN;
        if (floor <= -1.0) return false;   // the margin already keeps every block in range
        double slack = Math.acos(floor) - outer;
        double turned = Math.acos(Math.max(-1.0, Math.min(1.0, scanned.dot(dir))));
        return turned > slack * 0.5;
    }

    private static boolean isFullySurrounded(ClientLevel world, BlockPos pos) {
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
//? if <1.21.2 {
            if (!world.getBlockState(n).isSolidRender(world, n)) return false;
//?} else {

            /*if (!world.getBlockState(n).isSolidRender()) return false;
*///?}
        }
        return true;
    }

//? if <1.21.5 {
    /**
     * Renders a caster's cutout occluder blocks (their real models, alpha-discarded) into the entity
     * Immediate's cutout layer. MUST be called before that layer is flushed: {@link SpotlightShadowBaker}
     * flushes it on its own, with a nearest sampler on texture unit 0, before the rest. Assumes the
     * light view/projection are already on RenderSystem (set by {@link SpotlightShadowBaker}). A block
     * whose model can't be drawn here casts no shadow.
     */
    public static void renderCutout(ClientLevel world, LuminaryLight light,
            MultiBufferSource.BufferSource immediate, PoseStack matrices) {
//?} else {

    /*/^** Pack the cached cubes into a triangle VBO (36 vertices per cube). *^/
    private static void buildVbo(Cache cache) {
        cache.deleteVbo();
        if (cache.solid.isEmpty()) return;

        float[] verts = new float[cache.solid.size() * 36 * 3];
        int i = 0;
        for (BlockPos p : cache.solid) {
            i = emitCube(verts, i, p.getX(), p.getY(), p.getZ());
        }
        cache.vbo = LuminaryDepthProgram.uploadVbo(verts);
        cache.vertexCount = cache.solid.size() * 36;
    }

    /^** Draw the cached solid-cube occluders into the currently bound depth FBO with {@code mvp}. *^/
    public static void renderSolid(LuminaryLight light, Matrix4f mvp) {
*///?}
        Cache cache = CACHES.get(light.getId());
//? if <1.21.5 {
        if (cache == null || cache.cutout.isEmpty()) return;
//?} else {

        /*if (cache == null) return;
        LuminaryDepthProgram.draw(cache.vbo, cache.vertexCount, mvp);
    }
*///?}

//? if >=1.21.5 {

    /*/^** Capture each cutout block's real model (pos+UV) into an atlas-textured VBO for the caster. *^/
    private static void buildCutoutVbo(ClientLevel world, Cache cache) {
        LuminaryCutoutDepthProgram.deleteVbo(cache.cutoutVbo);
        cache.cutoutVbo = 0;
        cache.cutoutVertexCount = 0;
        if (cache.cutout.isEmpty()) return;

        BlockCapture cap = new BlockCapture();
*///?}
//? if <1.21.5 {
        BlockRenderDispatcher brm = Minecraft.getInstance().getBlockRenderer();
        VertexConsumer vc = immediate.getBuffer(RenderType.cutoutMipped());
//?}

        for (BlockPos p : cache.cutout) {
            BlockState state = world.getBlockState(p);
            if (state.isAir() || state.getRenderShape() != RenderShape.MODEL) continue;
//? if <1.21.5 {
            BakedModel model = brm.getBlockModel(state);
//?} else {

            /*try {
                captureBlock(cap, state, p);   // absolute world coords, matches the light's MVP
            } catch (Throwable ignored) {
                // A block renderer that can't run outside the normal frame just casts no shadow.
            }
        }
        if (cap.triFloats >= 15) {
            cache.cutoutVbo = LuminaryCutoutDepthProgram.uploadVbo(java.util.Arrays.copyOf(cap.tris, cap.triFloats));
            cache.cutoutVertexCount = cap.triFloats / 5;
        }
    }
*///?}

//? if <1.21.5 {
            matrices.pushPose();
            try {
                matrices.translate(p.getX(), p.getY(), p.getZ());   // absolute world (modelview = light view)
//? if neoforge {
                /*// NeoForge: the block's model data from the world, as the section compiler takes it, so a
                // connected-texture model draws the joined sprite the world shows.
                net.neoforged.neoforge.client.model.data.ModelData data = model.getModelData(world, p, state, world.getModelData(p));
                brm.getModelRenderer().tesselateBlock(world, model, state, p, matrices, vc, false,
                        RANDOM, state.getSeed(p), OverlayTexture.NO_OVERLAY, data, null);
*///?} else {
                brm.getModelRenderer().tesselateBlock(world, model, state, p, matrices, vc, false,
                        RANDOM, state.getSeed(p), OverlayTexture.NO_OVERLAY);
//?}
            } catch (Throwable ignored) {
                // A block renderer that can't run outside the normal frame just casts no shadow.
            } finally {
                matrices.popPose();
            }
        }
//?} else {

    /*/^** Draw a caster's cutout occluders (block atlas, alpha-discarded) into the bound depth FBO. *^/
    public static void renderCutout(LuminaryLight light, Matrix4f mvp) {
        Cache cache = CACHES.get(light.getId());
        if (cache == null || cache.cutoutVbo <= 0) return;
        LuminaryCutoutDepthProgram.draw(cache.cutoutVbo, cache.cutoutVertexCount,
                LuminaryTextures.blockAtlas(), mvp, 0.1f);
*///?}
    }

    /**
     * Capture each translucent block's model (pos+UV) into an atlas-textured VBO for the caster. Every face
     * goes in for the nearest-glass depth. In front of them goes a copy of the same capture for the glass
     * colour, less each face hidden behind the same glass (see hiddenFaces). The colour multiplies in at
     * every face a ray crosses, so the hidden faces between touching blocks of one glass, if kept, would
     * colour the light again at their own heights: a stack or a wall would throw darker copies of itself
     * along the beam. Red glass against blue keeps both faces, and so does a face against an opaque block,
     * as light leaving the glass there is still coloured by it. Being a copy, the colour is always drawn
     * from the same faces as the depth, whichever renderer drew the block's model.
     *
     * <p>Stacked panes are the one case the game's cull lists don't cover: it draws a pane's top and bottom
     * even on the same pane. Those stay in the colour unless neither pane's texture has a border along the
     * shared edge (see seamOpen), so a vanilla pane keeps its faint line and a borderless one loses it.
     *
     * <p>From 1.21.5 each block is captured as the world draws it (drawnQuads), so a connected-texture
     * mod's joined sprites are what the light passes through, and the sides the world culls on come from
     * that same draw. A block that can't be drawn with the world is captured on its own instead.
     */
    private static void buildTransVbo(ClientLevel world, Cache cache) {
//? if <1.21.5 {
        cache.deleteTransVbo();
//?} else {

        /*LuminaryColorDepthProgram.deleteVbo(cache.transVbo);
        cache.transVbo = 0;
        cache.transVertexCount = 0;
        cache.transShownCount = 0;
*///?}
        cache.transBlocks = null;
        cache.transRanges = null;
        if (cache.translucent.isEmpty()) return;

        BlockCapture cap = new BlockCapture();     // every face: the nearest-glass depth
        BlockCapture shown = new BlockCapture();   // the same, less faces hidden behind the same glass: the colour
        java.util.Set<BlockPos> captured = new java.util.HashSet<>(cache.translucent);
        java.util.Map<BlockPos, int[]> ranges = new java.util.HashMap<>();   // each block's capture: from, to, cull sides
//? if <1.21.5 {
        BlockRenderDispatcher brm = Minecraft.getInstance().getBlockRenderer();
        PoseStack ms = new PoseStack();
//?}
        for (BlockPos p : cache.translucent) {
            BlockState state = world.getBlockState(p);
            if (state.isAir() || state.getRenderShape() != RenderShape.MODEL) continue;
//? if <1.21.5 {
            BakedModel model = brm.getBlockModel(state);
            ms.pushPose();
            ms.translate(p.getX(), p.getY(), p.getZ());   // absolute world coords, matches light MVP
//?}
            int from = cap.triFloats;
            int sides = -1;   // read from the model below unless the world's draw gave them
            try {
//? if <1.21.5 {
//? if neoforge {
                /*// NeoForge: the block's model data from the world, as the section compiler takes it, so a
                // connected-texture model gives the joined sprite the world shows.
                net.neoforged.neoforge.client.model.data.ModelData data = model.getModelData(world, p, state, world.getModelData(p));
                brm.getModelRenderer().tesselateBlock(world, model, state, p, ms, cap, false,
                        RANDOM, state.getSeed(p), OverlayTexture.NO_OVERLAY, data, null);
*///?} else {
                brm.getModelRenderer().tesselateBlock(world, model, state, p, ms, cap, false,
                        RANDOM, state.getSeed(p), OverlayTexture.NO_OVERLAY);
//?}
//?} else {

                /*sides = drawnQuads(cap, world, state, p);   // absolute world coords, matches the light's MVP
*///?}
            } catch (Throwable ignored) {
                // A block model that can't render outside the normal frame casts no tint. From 1.21.5 one that
                // can't be drawn with the world is drawn on its own instead, without its neighbours.
//? if >=1.21.5 {
                /*cap.rollback(from);
                try {
                    captureBlock(cap, state, p);
                } catch (Throwable ignoredToo) {
                    cap.rollback(from);
                }
*///?}
            }
//? if <1.21.5 {
            ms.popPose();
//?}
            if (sides < 0) {
                try {
//? if <1.21.5 {
                    sides = cullSides(model, state, p);
//?} else {
                    /*sides = cullSides(state, p);
*///?}
                } catch (Throwable ignored) {
                    sides = 0;   // a model that can't be read here keeps every face
                }
            }
            ranges.put(p, new int[] {from, cap.triFloats, sides});
        }
        // The colour copy, once every block is captured: a pane's top or bottom needs the pane beside it.
        java.util.Map<Long, Boolean> joints = new java.util.HashMap<>();   // each pane joint's answer, once a scan
        java.util.Map<Long, int[]> edges = new java.util.HashMap<>();      // each pane's bottom and top edge, once a scan
        // Each block's place and ranges, for holdingLight: x, y, z, then colour from and count, depth from and
        // count, in vertices. The depth range is moved past the colour copy once that is done.
        int[] blocks = new int[ranges.size() * 3];
        int[] spans = new int[ranges.size() * 4];
        int n = 0;
        for (BlockPos p : cache.translucent) {
            int[] r = ranges.get(p);
            if (r == null) continue;
            BlockState state = world.getBlockState(p);
            int hidden = hiddenFaces(world, captured, state, p);
            float[][] seams = null;
            for (Direction face : new Direction[] {Direction.DOWN, Direction.UP}) {
                int bit = 1 << face.ordinal();
                if ((hidden & bit) == 0 || (r[2] & bit) != 0) continue;   // not hidden, or the cull lists already have it
                int[] rn = ranges.get(p.relative(face));
                if (rn == null) continue;
                // The pane below's top and the pane above's bottom are one joint, with one answer.
                long joint = (face == Direction.UP ? p : p.below()).asLong();
                Boolean open = joints.get(joint);
                if (open == null) {
                    open = seamOpen(world, cap, r, rn, p, face, state, edges);
                    joints.put(joint, open);
                }
                if (!open) continue;
                if (seams == null) seams = new float[2][];
                seams[face == Direction.UP ? 1 : 0] = planeTriangles(cap.tris, rn[0], rn[1], face == Direction.UP ? p.getY() + 1 : p.getY());
            }
            int shownFrom = shown.triFloats;
            copyShown(cap, r[0], r[1], shown, hidden & r[2], p, seams);
            if (n < ranges.size()) {
                blocks[n * 3] = p.getX();
                blocks[n * 3 + 1] = p.getY();
                blocks[n * 3 + 2] = p.getZ();
                spans[n * 4] = shownFrom / 5;
                spans[n * 4 + 1] = (shown.triFloats - shownFrom) / 5;
                spans[n * 4 + 2] = r[0] / 5;
                spans[n * 4 + 3] = (r[1] - r[0]) / 5;
                n++;
            }
        }
        if (cap.triFloats >= 15) {
            float[] both = java.util.Arrays.copyOf(shown.tris, shown.triFloats + cap.triFloats);
            System.arraycopy(cap.tris, 0, both, shown.triFloats, cap.triFloats);
            cache.transVbo = LuminaryColorDepthProgram.uploadVbo(both);
            cache.transShownCount = shown.triFloats / 5;
            cache.transVertexCount = cap.triFloats / 5;
            for (int i = 0; i < n; i++) spans[i * 4 + 2] += cache.transShownCount;
            cache.transBlocks = java.util.Arrays.copyOf(blocks, n * 3);
            cache.transRanges = java.util.Arrays.copyOf(spans, n * 4);
        }
    }

    /**
     * The faces of this glass block that are hidden behind the same glass in the scan, one bit for each
     * Direction (by ordinal): the block on that side was captured too, and the world hides the face against
     * it (skipRendering, which stained glass answers yes to for the same glass only; the caller keeps only
     * the sides the model has faces the world culls on, see cullSides). A face against other
     * glass, an opaque block or a block the scan left out stays, so it still colours the light that leaves
     * through it.
     */
    private static int hiddenFaces(ClientLevel world, java.util.Set<BlockPos> captured, BlockState state, BlockPos p) {
        int hidden = 0;
        for (Direction face : Direction.values()) {
            BlockPos n = p.relative(face);
            if (captured.contains(n) && state.skipRendering(world.getBlockState(n), face)) hidden |= 1 << face.ordinal();
        }
        return hidden;
    }

    /**
     * The sides on which this block's model has faces the world culls against a neighbour, one bit for each
     * Direction (by ordinal). Only those can be hidden: a face with no cull side, like the top and bottom of
     * a glass pane, is always drawn by the world, so it keeps colouring the light too. The faces themselves
     * still come from the capture; this only says which sides may lose theirs. From 1.21.5 the world's own
     * draw (drawnQuads) gives these, with the neighbours known; this reads the model alone, for a block
     * that draw failed on.
     */
//? if <1.21.5 {
    private static int cullSides(BakedModel model, BlockState state, BlockPos p) {
        int sides = 0;
        long seed = state.getSeed(p);
        for (Direction face : Direction.values()) {
            RANDOM.setSeed(seed);
            if (!model.getQuads(state, face, RANDOM).isEmpty()) sides |= 1 << face.ordinal();
        }
        return sides;
    }
//?} else if <26.1 {
    /*private static int cullSides(BlockState state, BlockPos p) {
        int sides = 0;
        for (net.minecraft.client.renderer.block.model.BlockModelPart part : Minecraft.getInstance().getBlockRenderer()
                .getBlockModel(state).collectParts(net.minecraft.util.RandomSource.create(42L))) {
            for (Direction face : Direction.values()) {
                if (!part.getQuads(face).isEmpty()) sides |= 1 << face.ordinal();
            }
        }
        return sides;
    }
*///?} else {
    /*private static int cullSides(BlockState state, BlockPos p) {
        BlockStateModel model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state);
        CAPTURE_PARTS.clear();
        CAPTURE_RANDOM.setSeed(state.getSeed(p));
        model.collectParts(CAPTURE_RANDOM, CAPTURE_PARTS);
        int sides = 0;
        for (BlockStateModelPart part : CAPTURE_PARTS) {
            for (Direction face : Direction.values()) {
                if (!part.getQuads(face).isEmpty()) sides |= 1 << face.ordinal();
            }
        }
        CAPTURE_PARTS.clear();
        return sides;
    }
*///?}

    /**
     * Copies one block's triangles, those {@code cap} holds in {@code [from, to)}, into {@code shown}, less
     * each triangle that lies flat on one of the block's {@code hidden} faces: the quads the world leaves
     * out between touching glass. {@code seams}, when not null, holds for the bottom (0) and the top (1) the
     * triangles the pane below or above has on that plane, where neither pane's texture has a border there:
     * this block's triangles on that plane that they cover are left out too.
     */
    private static void copyShown(BlockCapture cap, int from, int to, BlockCapture shown, int hidden, BlockPos p,
                                  float[][] seams) {
        // Below 2^20 a block edge and every point on the 1/16 grid are exact floats, on every renderer.
        // Further out a face set in from the edge (honey's and slime's inner cube) can round onto it, so
        // there all faces stay.
        int far = Math.max(Math.abs(p.getX()), Math.max(Math.abs(p.getY()), Math.abs(p.getZ())));
        if ((hidden == 0 && seams == null) || far >= (1 << 20) - 1) {
            shown.append(cap.tris, from, to - from);
            return;
        }
        for (int t = from; t + 15 <= to; t += 15) {
            if (hidden != 0 && onHiddenFace(cap.tris, t, p, hidden)) continue;
            if (seams != null && (covered(cap.tris, t, p.getY(), seams[0]) || covered(cap.tris, t, p.getY() + 1, seams[1]))) continue;
            shown.append(cap.tris, t, 15);
        }
    }

    /**
     * True when this pane's top or bottom against the same pane may leave the glass colour: the game hides it
     * there (the caller has checked), and the side quads of both panes show no border along the shared edge,
     * read from their textures (GlassEdges) as the world draws them (see drawnQuads). Otherwise the faces stay:
     * a vanilla pane's frame, a texture that can't be read, or a model with no side quads there. Logged once for
     * each block, side and answer.
     */
    private static boolean seamOpen(ClientLevel world, BlockCapture cap, int[] r, int[] rn, BlockPos p, Direction face,
                                    BlockState state, java.util.Map<Long, int[]> edges) {
        BlockPos n = p.relative(face);
        int mine = drawnEdges(world, cap, r, p, state, face == Direction.UP, edges);
        int theirs = drawnEdges(world, cap, rn, n, world.getBlockState(n), face != Direction.UP, edges);
        boolean open = mine == GlassEdges.CLEAR && theirs == GlassEdges.CLEAR;
        String key = state.getBlock() + " " + face + " " + mine + " " + theirs;
        if (SEAMS_LOGGED.add(key)) {
            LuminaryMod.LOGGER.info("Luminary glass seam: {} {} against the same block: this side {}, the other {}: faces {}",
                    state.getBlock(), face == Direction.UP ? "top" : "bottom", seamWord(mine), seamWord(theirs),
                    open ? "left out of the glass colour" : "kept");
        }
        return open;
    }

    private static final java.util.Set<String> SEAMS_LOGGED = new java.util.HashSet<>();

    /** GlassEdges.sideEdges along this block's top ({@code top}) or bottom, on its captured quads, which are
     *  the world's own draw on every version (below 1.21.5 the capture draws through the world, from 1.21.5
     *  drawnQuads does), unless that draw failed and the block was captured on its own. Each block is read at
     *  most once a scan: both its edges are kept in {@code edges}. */
    private static int drawnEdges(ClientLevel world, BlockCapture cap, int[] r, BlockPos p, BlockState state, boolean top,
                                  java.util.Map<Long, int[]> edges) {
        int[] v = edges.get(p.asLong());
        if (v == null) {
            v = new int[] {GlassEdges.sideEdges(cap.tris, r[0], r[1], p.getY()), GlassEdges.sideEdges(cap.tris, r[0], r[1], p.getY() + 1)};
            edges.put(p.asLong(), v);
        }
        return top ? v[1] : v[0];
    }

    /**
     * Writes one block's quads into {@code into} as the world draws them, with its neighbours known, as
     * world-space triangles with block atlas UVs, and returns the sides the world culls its faces on, one bit
     * for each Direction (by ordinal). A connected-texture mod (Connected Glass) picks a joined sprite next to
     * the same block, so this is what the light passes through. From 1.21.5: through Fabric's renderer API, or
     * NeoForge's collectParts with the level. Below 1.21.5 the capture already draws through the world, so
     * this is never called there and returns -1.
     */
    private static int drawnQuads(BlockCapture into, ClientLevel world, BlockState state, BlockPos p) {
//? if <1.21.5 {
        return -1;
//?} else if fabric && <26.1 {
        /*net.fabricmc.fabric.api.renderer.v1.mesh.MutableMesh mesh = net.fabricmc.fabric.api.renderer.v1.Renderer.get().mutableMesh();
        Object model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
        ((net.fabricmc.fabric.api.renderer.v1.model.FabricBlockStateModel) model).emitQuads(mesh.emitter(), world, p, state,
                net.minecraft.util.RandomSource.create(state.getSeed(p)), face -> false);
        int[] sides = {0};
        mesh.forEach(quad -> {
            for (int i = 0; i < 4; i++) {
                into.addVertex(p.getX() + quad.x(i), p.getY() + quad.y(i), p.getZ() + quad.z(i));
                into.setUv(quad.u(i), quad.v(i));
            }
            Direction cull = quad.cullFace();
            if (cull != null) sides[0] |= 1 << cull.ordinal();
        });
        return sides[0];
*///?} else if fabric {
        /*net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableMesh mesh = net.fabricmc.fabric.api.client.renderer.v1.Renderer.get().mutableMesh();
        Object model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state);
        ((net.fabricmc.fabric.api.client.renderer.v1.model.FabricBlockStateModel) model).emitQuads(mesh.emitter(), world, p, state,
                net.minecraft.util.RandomSource.create(state.getSeed(p)), face -> false);
        int[] sides = {0};
        mesh.forEach(quad -> {
            for (int i = 0; i < 4; i++) {
                into.addVertex(p.getX() + quad.x(i), p.getY() + quad.y(i), p.getZ() + quad.z(i));
                into.setUv(quad.u(i), quad.v(i));
            }
            Direction cull = quad.cullFace();
            if (cull != null) sides[0] |= 1 << cull.ordinal();
        });
        return sides[0];
*///?} else if <26.1 {
        /*PoseStack ms = new PoseStack();
        ms.translate(p.getX(), p.getY(), p.getZ());
        int sides = 0;
        for (net.minecraft.client.renderer.block.model.BlockModelPart part : Minecraft.getInstance().getBlockRenderer()
                .getBlockModel(state).collectParts(world, p, state, net.minecraft.util.RandomSource.create(state.getSeed(p)))) {
            for (Direction face : Direction.values()) {
                for (net.minecraft.client.renderer.block.model.BakedQuad quad : part.getQuads(face)) {
                    into.putBulkData(ms.last(), quad, 1f, 1f, 1f, 1f, 0xF000F0, OverlayTexture.NO_OVERLAY);
                    sides |= 1 << face.ordinal();
                }
            }
            for (net.minecraft.client.renderer.block.model.BakedQuad quad : part.getQuads(null)) {
                into.putBulkData(ms.last(), quad, 1f, 1f, 1f, 1f, 0xF000F0, OverlayTexture.NO_OVERLAY);
            }
        }
        return sides;
*///?} else {
        /*BlockStateModel model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state);
        List<BlockStateModelPart> parts = new ArrayList<>();
        model.collectParts(world, p, state, RandomSource.create(state.getSeed(p)), parts);
        Vec3 offset = state.getOffset(p);
        float ox = (float) (p.getX() + offset.x), oy = (float) (p.getY() + offset.y), oz = (float) (p.getZ() + offset.z);
        int sides = 0;
        for (BlockStateModelPart part : parts) {
            for (Direction face : Direction.values()) {
                for (BakedQuad quad : part.getQuads(face)) {
                    into.addQuad(quad, ox, oy, oz);
                    sides |= 1 << face.ordinal();
                }
            }
            for (BakedQuad quad : part.getQuads(null)) into.addQuad(quad, ox, oy, oz);
        }
        return sides;
*///?}
    }

    private static String seamWord(int v) {
        return v == GlassEdges.CLEAR ? "no border" : v == GlassEdges.BORDER ? "border" : "not read";
    }

    /** The (x, z) corners of the triangles in {@code tris[from, to)} that lie flat on the plane y = {@code y}. */
    private static float[] planeTriangles(float[] tris, int from, int to, float y) {
        float[] out = new float[0];
        int n = 0;
        for (int t = from; t + 15 <= to; t += 15) {
            if (Math.abs(tris[t + 1] - y) > 1e-3f || Math.abs(tris[t + 6] - y) > 1e-3f || Math.abs(tris[t + 11] - y) > 1e-3f) continue;
            if (n + 6 > out.length) out = java.util.Arrays.copyOf(out, Math.max(12, out.length * 2));
            for (int k = 0; k < 3; k++) {
                out[n++] = tris[t + 5 * k];
                out[n++] = tris[t + 5 * k + 2];
            }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /** True when the triangle at {@code t} lies flat on the plane y = {@code y} and its centre is inside one
     *  of {@code cover}'s triangles. */
    private static boolean covered(float[] tris, int t, float y, float[] cover) {
        if (cover == null || cover.length == 0) return false;
        if (Math.abs(tris[t + 1] - y) > 1e-3f || Math.abs(tris[t + 6] - y) > 1e-3f || Math.abs(tris[t + 11] - y) > 1e-3f) return false;
        float cx = (tris[t] + tris[t + 5] + tris[t + 10]) / 3, cz = (tris[t + 2] + tris[t + 7] + tris[t + 12]) / 3;
        for (int i = 0; i + 6 <= cover.length; i += 6) {
            if (inside(cx, cz, cover[i], cover[i + 1], cover[i + 2], cover[i + 3], cover[i + 4], cover[i + 5])) return true;
        }
        return false;
    }

    private static boolean inside(float px, float pz, float ax, float az, float bx, float bz, float cx, float cz) {
        float d1 = (px - bx) * (az - bz) - (ax - bx) * (pz - bz);
        float d2 = (px - cx) * (bz - cz) - (bx - cx) * (pz - cz);
        float d3 = (px - ax) * (cz - az) - (cx - ax) * (pz - az);
        boolean neg = d1 < -1e-6f || d2 < -1e-6f || d3 < -1e-6f, pos = d1 > 1e-6f || d2 > 1e-6f || d3 > 1e-6f;
        return !(neg && pos);
    }

    /** True when all three corners of the triangle at {@code t} lie on the plane of one of the block's
     *  {@code hidden} faces. Corners are world positions (x, y, z, u, v each). */
    private static boolean onHiddenFace(float[] tris, int t, BlockPos p, int hidden) {
        for (Direction face : Direction.values()) {
            if ((hidden & (1 << face.ordinal())) == 0) continue;
            int axis = face.getStepX() != 0 ? 0 : face.getStepY() != 0 ? 1 : 2;
            int side = face.getStepX() + face.getStepY() + face.getStepZ() > 0 ? 1 : 0;
            float plane = (axis == 0 ? p.getX() : axis == 1 ? p.getY() : p.getZ()) + side;
            if (Math.abs(tris[t + axis] - plane) <= 1e-3f && Math.abs(tris[t + 5 + axis] - plane) <= 1e-3f
                    && Math.abs(tris[t + 10 + axis] - plane) <= 1e-3f) return true;
        }
        return false;
    }

    /** Draw a caster's translucent occluders (transmission + depth) into the currently bound MRT, using the
     *  light's cached scan, tinted, for a counter-clockwise front face. Does nothing when the light has no
     *  translucent blocks cached. */
    public static void renderTranslucent(LuminaryLight light, Matrix4f mvp) {
        renderTranslucent(light, mvp, false, org.lwjgl.opengl.GL11.GL_CCW);
    }

    /** Draw a caster's translucent occluders into the currently bound MRT: the glass faces facing the light
     *  ({@code frontFace} is their winding in this projection, see LuminaryColorDepthProgram.draw) multiply
     *  their (1 - alpha) share into the colour, tinted or, with {@code mono}, plain. Texels under 0.5/255
     *  alpha are skipped. Does nothing when the light has no translucent blocks cached. */
    public static void renderTranslucent(LuminaryLight light, Matrix4f mvp, boolean mono, int frontFace) {
        Cache cache = CACHES.get(light.getId());
        if (cache == null || cache.transVbo <= 0) return;
        int[] inside = holdingLight(cache, ShadowManager.worldPosition(light, light.getRenderPosition()));
        LuminaryColorDepthProgram.draw(cache.transVbo, 0, cache.transShownCount,
                cache.transShownCount, cache.transVertexCount, LuminaryTextures.blockAtlas(), mvp,
                LuminaryColorDepthProgram.GLASS_CUTOFF, mono, frontFace, inside);
    }

    /** How near a glass block's faces a light may be, outside it, and still count as in it, in blocks: a
     *  little more than the bake's 0.05 near plane, which clips faces nearer than that. */
    private static final double HOLD_MARGIN = 0.06;

    /**
     * The glass blocks the light at {@code lp} sits in, or is within HOLD_MARGIN of, as
     * LuminaryColorDepthProgram.draw takes them: four numbers each, in buffer order; null when there are
     * none. From inside a block every face of it is turned away from the light, so the glass pass draws
     * these the other way (a stained glass lamp). Worked out from where the light is drawn this frame,
     * so it holds between rescans; the last answer is kept for the same position and scan.
     */
    private static int[] holdingLight(Cache cache, Vec3 lp) {
        int[] blocks = cache.transBlocks, spans = cache.transRanges;
        if (blocks == null || spans == null || lp == null) return null;
        if (cache.insideFor == blocks && lp.equals(cache.insideAt)) return cache.insideRanges;
        int x0 = (int) Math.floor(lp.x - HOLD_MARGIN), x1 = (int) Math.floor(lp.x + HOLD_MARGIN);
        int y0 = (int) Math.floor(lp.y - HOLD_MARGIN), y1 = (int) Math.floor(lp.y + HOLD_MARGIN);
        int z0 = (int) Math.floor(lp.z - HOLD_MARGIN), z1 = (int) Math.floor(lp.z + HOLD_MARGIN);
        int[] out = null;
        int n = 0;
        for (int i = 0; i * 3 + 2 < blocks.length && i * 4 + 3 < spans.length; i++) {
            int x = blocks[i * 3], y = blocks[i * 3 + 1], z = blocks[i * 3 + 2];
            if (x < x0 || x > x1 || y < y0 || y > y1 || z < z0 || z > z1) continue;
            if (out == null) out = new int[32];   // at most the 8 blocks around a corner
            if (n + 4 > out.length) break;
            System.arraycopy(spans, i * 4, out, n, 4);
            n += 4;
        }
        int[] answer = out == null ? null : java.util.Arrays.copyOf(out, n);
        cache.insideFor = blocks;
        cache.insideAt = lp;
        cache.insideRanges = answer;
        return answer;
    }

    // Position+UV capture consumer (quads -> triangles). Block models write each vertex as
     //  vertex(x,y,z) THEN texture(u,v), so the position is staged with a placeholder UV and
     //  patched when the paired texture() call arrives (including the just-flushed 4th vertex).
//? if >=1.21.5 && <26.1 {

    /*/^** Routes every block-model render layer into one atlas cutout bucket. *^/
    private static final class BlockCaptureProvider implements MultiBufferSource {
        private final BlockCapture cap;
        BlockCaptureProvider(BlockCapture cap) { this.cap = cap; }
        @Override public VertexConsumer getBuffer(RenderType layer) { return cap; }
    }
*///?}
//? if >=26.1 {

    /*/^*
     * 26.x: true when any of the block's quads draw in the translucent layer (stained and tinted
     * glass, ice, slime, honey). This stands in for the old ItemBlockRenderTypes lookup. The model
     * already keeps a summary of its quads' material flags, so this costs one map lookup.
     *^/
    private static boolean isTranslucentModel(BlockState state) {
        return Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state)
                .hasMaterialFlag(BakedQuad.FLAG_TRANSLUCENT);
    }
*///?}
//? if >=1.21.5 {

    /*/^*
     * Writes one block's model into {@code cap} as world-space triangles with block atlas UVs.
     *
     * <p>Up to 1.21.11 the block renderer does the work and the capture consumer stages its
     * vertices. 26.x has no single-block renderer any more, so there we do what its section
     * compiler does: pick the model parts with the block's own random seed, then read every quad
     * straight off them. That includes the off-centre offset grass and flowers get. Faces are not
     * culled against neighbours, the same as the single-block path above.
     *^/
    private static void captureBlock(BlockCapture cap, BlockState state, BlockPos p) {
//? if <26.1 {
        PoseStack ms = new PoseStack();
        ms.translate(p.getX(), p.getY(), p.getZ());
        Minecraft.getInstance().getBlockRenderer().renderSingleBlock(state, ms, new BlockCaptureProvider(cap),
                0xF000F0, OverlayTexture.NO_OVERLAY);
//?} else {
        /^BlockStateModel model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state);
        CAPTURE_PARTS.clear();
        CAPTURE_RANDOM.setSeed(state.getSeed(p));
        model.collectParts(CAPTURE_RANDOM, CAPTURE_PARTS);
        Vec3 offset = state.getOffset(p);
        float ox = (float) (p.getX() + offset.x);
        float oy = (float) (p.getY() + offset.y);
        float oz = (float) (p.getZ() + offset.z);
        for (BlockStateModelPart part : CAPTURE_PARTS) {
            for (Direction face : Direction.values()) {
                for (BakedQuad quad : part.getQuads(face)) cap.addQuad(quad, ox, oy, oz);
            }
            // Quads with no cull face (cross plants, inner faces of stairs and the like).
            for (BakedQuad quad : part.getQuads(null)) cap.addQuad(quad, ox, oy, oz);
        }
        CAPTURE_PARTS.clear();
^///?}
    }

    /^** Position+UV capture consumer (quads -> triangles); UV is patched onto the paired vertex. *^/
*///?}
    private static final class BlockCapture implements VertexConsumer {
        float[] tris = new float[5 * 6 * 1024];
        int triFloats = 0;
        private final float[] quad = new float[20];
        private int qv = 0;

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            int b = qv * 5;
            quad[b] = x; quad[b + 1] = y; quad[b + 2] = z; quad[b + 3] = 0f; quad[b + 4] = 0f;
            if (++qv == 4) { emit(0, 1, 2); emit(0, 2, 3); qv = 0; }
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) {
            if (qv > 0) { int b = (qv - 1) * 5; quad[b + 3] = u; quad[b + 4] = v; }
            else { int base = triFloats - 5; if (base >= 0) { tris[base + 3] = u; tris[base + 4] = v; } }
            return this;
        }

//? if >=26.1 {

        /*// 26.x hands over whole baked quads (see captureBlock), so nothing is staged vertex by vertex.
        // Each corner is the quad's block-local position plus the block origin, and its UV unpacks
        // straight from the quad.
        void addQuad(BakedQuad q, float ox, float oy, float oz) {
            for (int i = 0; i < 4; i++) {
                Vector3fc v = q.position(i);
                long uv = q.packedUV(i);
                int b = i * 5;
                quad[b] = ox + v.x(); quad[b + 1] = oy + v.y(); quad[b + 2] = oz + v.z();
                quad[b + 3] = UVPair.unpackU(uv); quad[b + 4] = UVPair.unpackV(uv);
            }
            emit(0, 1, 2);
            emit(0, 2, 3);
            qv = 0;
        }

*///?}
        /** Empties the capture for reuse. */
        BlockCapture reset() {
            triFloats = 0;
            qv = 0;
            return this;
        }

        /** Drops everything written after {@code to} floats, and any quad half staged. */
        void rollback(int to) {
            triFloats = Math.min(triFloats, Math.max(0, to));
            qv = 0;
        }

        /** Adds {@code n} floats of whole triangles from {@code src}, starting at {@code at}. */
        void append(float[] src, int at, int n) {
            if (n <= 0) return;
            if (triFloats + n > tris.length) tris = java.util.Arrays.copyOf(tris, Math.max(tris.length * 2, triFloats + n));
            System.arraycopy(src, at, tris, triFloats, n);
            triFloats += n;
        }

        private void emit(int a, int b, int c) {
            if (triFloats + 15 > tris.length) tris = java.util.Arrays.copyOf(tris, tris.length * 2);
            put(a); put(b); put(c);
        }

        private void put(int i) {
            int b = i * 5;
            tris[triFloats++] = quad[b];     tris[triFloats++] = quad[b + 1]; tris[triFloats++] = quad[b + 2];
            tris[triFloats++] = quad[b + 3]; tris[triFloats++] = quad[b + 4];
        }

        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
//? if >=1.21.5 {

        /*@Override public VertexConsumer setColor(int argb)                   { return this; }
*///?}
        @Override public VertexConsumer setUv1(int u, int v)             { return this; }
        @Override public VertexConsumer setUv2(int u, int v)               { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
//? if >=1.21.11 {

        /*@Override public VertexConsumer setLineWidth(float w)                { return this; }
*///?}
    }

//? if <1.21.5 {
    /** Draws a caster's cached solid-cube occluders into the currently bound depth FBO. Call after the
     *  {@code immediate.draw()} that flushed entities and cutout blocks. */
    public static void renderSolid(LuminaryLight light) {
        Cache cache = CACHES.get(light.getId());
        if (cache == null || cache.solid.isEmpty()) return;

        Tesselator tess = Tesselator.getInstance();
        BufferBuilder bb = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        for (BlockPos p : cache.solid) emitCube(bb, p.getX(), p.getY(), p.getZ());
        MeshData built = bb.build();
        if (built == null) return;

        // Entity/cutout rendering (run just before) can leave depth-write disabled, so re-assert
        // depth state explicitly before drawing the cubes.
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        // Draw all faces (no cull) so the nearest face always writes depth regardless of winding.
        RenderSystem.disableCull();
//? if <1.21.2 {
        RenderSystem.setShader(GameRenderer::getPositionShader);
//?} else {

        /*RenderSystem.setShader(net.minecraft.client.renderer.CoreShaders.POSITION);
*///?}
        BufferUploader.drawWithShader(built);
        RenderSystem.enableCull();
//?} else {

    /*/^** Emit one cube as 12 triangles (two per face) into {@code out} starting at {@code i}. *^/
    private static int emitCube(float[] out, int i, int ix, int iy, int iz) {
        float x0 = ix, y0 = iy, z0 = iz, x1 = ix + 1, y1 = iy + 1, z1 = iz + 1;
        // Each face: two triangles from the quad corners a-b-c-d.
        i = quad(out, i, x0,y0,z0,  x0,y0,z1,  x1,y0,z1,  x1,y0,z0);   // -Y
        i = quad(out, i, x0,y1,z0,  x1,y1,z0,  x1,y1,z1,  x0,y1,z1);   // +Y
        i = quad(out, i, x0,y0,z0,  x1,y0,z0,  x1,y1,z0,  x0,y1,z0);   // -Z
        i = quad(out, i, x0,y0,z1,  x0,y1,z1,  x1,y1,z1,  x1,y0,z1);   // +Z
        i = quad(out, i, x0,y0,z0,  x0,y1,z0,  x0,y1,z1,  x0,y0,z1);   // -X
        i = quad(out, i, x1,y0,z0,  x1,y0,z1,  x1,y1,z1,  x1,y1,z0);   // +X
        return i;
*///?}
    }

//? if <1.21.5 {
    private static void emitCube(BufferBuilder bb, int ix, int iy, int iz) {
        float x0 = ix, y0 = iy, z0 = iz, x1 = ix + 1, y1 = iy + 1, z1 = iz + 1;
        // -Y
        bb.addVertex(x0, y0, z0); bb.addVertex(x0, y0, z1); bb.addVertex(x1, y0, z1); bb.addVertex(x1, y0, z0);
        // +Y
        bb.addVertex(x0, y1, z0); bb.addVertex(x1, y1, z0); bb.addVertex(x1, y1, z1); bb.addVertex(x0, y1, z1);
        // -Z
        bb.addVertex(x0, y0, z0); bb.addVertex(x1, y0, z0); bb.addVertex(x1, y1, z0); bb.addVertex(x0, y1, z0);
        // +Z
        bb.addVertex(x0, y0, z1); bb.addVertex(x0, y1, z1); bb.addVertex(x1, y1, z1); bb.addVertex(x1, y0, z1);
        // -X
        bb.addVertex(x0, y0, z0); bb.addVertex(x0, y1, z0); bb.addVertex(x0, y1, z1); bb.addVertex(x0, y0, z1);
        // +X
        bb.addVertex(x1, y0, z0); bb.addVertex(x1, y0, z1); bb.addVertex(x1, y1, z1); bb.addVertex(x1, y1, z0);
//?} else {

    /*private static int quad(float[] out, int i,
            float ax, float ay, float az, float bx, float by, float bz,
            float cx, float cy, float cz, float dx, float dy, float dz) {
        // tri 1: a b c
        out[i++] = ax; out[i++] = ay; out[i++] = az;
        out[i++] = bx; out[i++] = by; out[i++] = bz;
        out[i++] = cx; out[i++] = cy; out[i++] = cz;
        // tri 2: a c d
        out[i++] = ax; out[i++] = ay; out[i++] = az;
        out[i++] = cx; out[i++] = cy; out[i++] = cz;
        out[i++] = dx; out[i++] = dy; out[i++] = dz;
        return i;
*///?}
    }
}
