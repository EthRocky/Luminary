package net.luminary.render.shadow;

/**
 * How big the spot and point shadow arrays are made for the casters in use, within a Shadow Quality's
 * video memory budget. Plain arithmetic, no GL and nothing from the client, so a test can call it.
 *
 * <p>The arrays hold only as many layers as they are asked for: spot and panel maps in steps of
 * {@link #SPOT_STEP}, point lights one at a time, never past the tier's caps or the GL layer limit. The
 * baker asks for a power of two at or above the casters in use, so the arrays are not made again for each
 * light more.
 * Each texel takes {@code bytesPerTexel} across a map's depth, glass depth and glass colour. While the
 * two arrays together would take more than the tier's budget, the one taking more is drawn at half the
 * size, never below {@link #MIN_RES}; a tier's caps all fit at that size, so the budget always holds.
 */
public final class ShadowMapBudget {

    /** The smallest map size the budget makes, in pixels. */
    public static final int MIN_RES = 256;
    /** Spot and panel layers are added this many at a time, so one more light doesn't remake the array. */
    public static final int SPOT_STEP = 2;

    private ShadowMapBudget() {}

    /** The sizes chosen: map size and layers for spot and panel lights, face size and lights for point
     *  lights (six layers each), and the bytes the arrays take together. */
    public record Plan(int spotRes, int spotLayers, int pointRes, int pointLights, long bytes) {
        /** True when the spot and panel maps are smaller than the tier's own size. */
        public boolean spotSmaller(ShadowQuality q) {
            return spotLayers > 0 && spotRes < q.resolution;
        }

        /** True when the point faces are smaller than the tier's own size. */
        public boolean pointSmaller(ShadowQuality q) {
            return pointLights > 0 && pointRes < q.pointResolution();
        }
    }

    /** Bytes {@code layers} layers of {@code res} x {@code res} take. */
    public static long bytes(int res, int layers, int bytesPerTexel) {
        return (long) res * res * layers * bytesPerTexel;
    }

    /**
     * The sizes for {@code spotNeed} spot and panel casters and {@code pointNeed} point casters at
     * quality {@code q}. {@code maxLayers} is GL_MAX_ARRAY_TEXTURE_LAYERS.
     */
    public static Plan plan(ShadowQuality q, int spotNeed, int pointNeed, int maxLayers, int bytesPerTexel) {
        int spotCap = Math.min(q.maxSpotCasters, maxLayers);
        int pointCap = Math.min(q.maxPointCasters, maxLayers / 6);
        int spot = Math.min(Math.max(0, spotNeed), spotCap);
        if (spot > 0) spot = Math.min(spotCap, (spot + SPOT_STEP - 1) / SPOT_STEP * SPOT_STEP);
        int point = Math.min(Math.max(0, pointNeed), pointCap);
        int sRes = spot > 0 ? q.resolution : 0;
        int pRes = point > 0 ? q.pointResolution() : 0;
        long budget = (long) q.vramBudgetMiB << 20;
        while (true) {
            long sb = bytes(sRes, spot, bytesPerTexel), pb = bytes(pRes, point * 6, bytesPerTexel);
            if (sb + pb <= budget) break;
            boolean canSpot = spot > 0 && sRes > MIN_RES, canPoint = point > 0 && pRes > MIN_RES;
            if (!canSpot && !canPoint) break;
            if (canSpot && (!canPoint || sb >= pb)) sRes = Math.max(MIN_RES, sRes / 2);
            else pRes = Math.max(MIN_RES, pRes / 2);
        }
        return new Plan(sRes, spot, pRes, point, bytes(sRes, spot, bytesPerTexel) + bytes(pRes, point * 6, bytesPerTexel));
    }
}
