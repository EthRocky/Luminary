package net.luminary.render.shadow;

/**
 * Client-side shadow quality tiers, like Minecraft's Fast/Fancy. Each tier sets the knobs that
 * trade performance for fidelity: shadow-map resolution, block-shadow scan range, whether cutout
 * blocks (bars/fences/glass/leaves) are rendered, the per-frame cutout cap, how many lights may
 * cast shadows at the same time, how much video memory the maps may take and how many maps may be
 * redrawn in one frame. OFF disables shadows entirely.
 * <p>
 * Plain data only: dedicated-server game tests read it, so nothing here touches the client or GL.
 */
public enum ShadowQuality {
    /** No Luminary shadows: no maps are made and no blocks are scanned. */
    OFF    (0,    0,   false, 0,     0,  0,  false, 0,     false, 0,     0,    0),
    /** 512 pixel maps, blocks scanned to 16, full blocks only, four spot or panel casters and two
     *  point casters. Glass casts a plain shadow that lets through (1 - alpha) of the light, with no
     *  colour. The maps may take 16 MiB between them. */
    FAST   (512,  16,  false, 0,     4,  2,  false, 8000,  true,  1000,  16,   8),
    /** The default. 1024 pixel maps, blocks scanned to 32, up to 4000 cutout blocks a frame, twelve spot
     *  or panel casters and four point casters, and stained glass tints the light that passes through it.
     *  The tint costs one more small pass per shadow-casting light when its map is redrawn (the glass
     *  only) and a little more work when a light rescans. The maps may take 128 MiB between them. */
    FANCY  (1024, 32,  true,  4000,  12, 4,  true,  12000, true,  4000,  128,  16),
    /** 2048 pixel maps, blocks scanned to 48, up to 12000 cutout blocks, 24 spot or panel casters and
     *  eight point casters; stained glass tints the light as on Fancy. The maps may take 512 MiB. */
    ULTRA  (2048, 48,  true,  12000, 24, 8,  true,  20000, true,  12000, 512,  24),
    /** Long-throw shadows for cinematic set-ups: 2048 pixel maps scanned far enough that a light can
     *  shadow a subject about 128 blocks away, 48 spot or panel casters and 16 point casters, and up to
     *  1 GiB for the maps. The occluder scan is cubic in range, so rescans are heavier; the rescan
     *  interval scales with range to keep that off the frame budget. */
    EXTREME(2048, 128, true,  12000, 48, 16, true,  60000, true,  12000, 1024, 32);

    /** Shadow-map texture size in pixels (0 = shadows off). The maps are made smaller than this when
     *  the casters in use would need more than {@link #vramBudgetMiB}. */
    public final int resolution;
    /** Per-client CAP on each light's block-shadow range (blocks). Effective range =
     *  min(the light's own range, this cap), so a weak PC stays bounded while a strong PC
     *  allows the long per-light ranges the artist set. */
    public final int blockRangeCap;
    /** Whether cutout blocks (their real alpha-tested models) are rendered as occluders. */
    public final boolean cutout;
    /** Cap on cutout occluders rendered per frame (bounds leaf-heavy scenes). */
    public final int maxCutout;
    /** Max simultaneous SPOT/AREA shadow casters (one 2D array layer each). */
    public final int maxSpotCasters;
    /** Max simultaneous POINT shadow casters (six array layers each, one per cube face). */
    public final int maxPointCasters;
    /** Whether translucent occluders (stained glass) tint the light that passes through them (FANCY and up).
     *  Below that, glass still casts a plain shadow when {@link #glassShadows} is set. */
    public final boolean coloredShadows;
    /** Safety ceiling on total occluders collected per light. Scales with range, since a bigger
     *  scan sphere legitimately contains more surface blocks; too low and distant shadows are
     *  silently truncated mid-scan. */
    public final int maxOccluders;
    /** Whether translucent blocks (glass, ice, slime) cast a shadow at all. Each texel lets through
     *  (1 - alpha) of the light: tinted by the texel's colour when {@link #coloredShadows} is set, plain
     *  otherwise. */
    public final boolean glassShadows;
    /** Cap on translucent occluders collected per light. */
    public final int maxTranslucent;
    /** Video memory the spot and point maps may take between them, in MiB. Over it, the larger
     *  array is drawn at half the size until it fits, down to 256 pixels. */
    public final int vramBudgetMiB;
    /** Map redraws allowed in one frame, counted in faces: a spot or panel map is one, a point light six.
     *  The first light that needs a redraw is always drawn, so one point light is never held back. */
    public final int bakeBudget;

    ShadowQuality(int resolution, int blockRangeCap, boolean cutout, int maxCutout,
                  int maxSpotCasters, int maxPointCasters, boolean coloredShadows, int maxOccluders,
                  boolean glassShadows, int maxTranslucent, int vramBudgetMiB, int bakeBudget) {
        this.resolution = resolution;
        this.blockRangeCap = blockRangeCap;
        this.cutout = cutout;
        this.maxCutout = maxCutout;
        this.maxSpotCasters = maxSpotCasters;
        this.maxPointCasters = maxPointCasters;
        this.coloredShadows = coloredShadows;
        this.maxOccluders = maxOccluders;
        this.glassShadows = glassShadows;
        this.maxTranslucent = maxTranslucent;
        this.vramBudgetMiB = vramBudgetMiB;
        this.bakeBudget = bakeBudget;
    }

    /** Point cube faces render at the tier's full resolution from Fancy up. Fast keeps them at half
     *  (256 pixels), as six faces per caster add up within its small budget. */
    public int pointResolution() {
        if (resolution == 0) return 0;
        return this == FAST ? Math.max(256, resolution / 2) : resolution;
    }
}
