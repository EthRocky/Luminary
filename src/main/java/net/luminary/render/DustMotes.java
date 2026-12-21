package net.luminary.render;

import java.util.List;
import net.luminary.light.LightFx;
import net.luminary.light.LuminaryLight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/**
 * Floating dust in the air a light reaches, for lights that have it turned on. Each tick picks random
 * points around the camera and keeps those the light reaches with a clear line. Points further than
 * RANGE would be smaller than a pixel. The game's Particles setting applies: Minimal turns dust off and
 * Decreased halves it.
 */
public final class DustMotes {

    private static final double RANGE = 16.0;
    /** Points tried per tick for a light at density 1. With a mote's life of 4 to 8 seconds this leaves about one mote per 6 cubic blocks. */
    private static final int TRIES_PER_TICK = 24;
    /** All lights together share about this many each tick. */
    private static final int MAX_TRIES_PER_TICK = 240;
    /** No new dust past this many specks, however many lights have it on, and half this on Decreased. A big light in open air reaches this at about density 1. */
    private static final int MAX_MOTES = 2048;
    /** How many blocks of line checks a tick may walk, so a very large light can't hold up the client. */
    private static final int MAX_LINE_BLOCKS_PER_TICK = 8192;
    /**
     * A density typed past the slider's top raises the two limits above in step with the densest light, or
     * past density 10 a single light would get no more dust at all. These are as far as they go. 12288 specks
     * leaves the game's own particles room in a layer that holds 16384, and is where 26.3 starts thinning new
     * ones. The line budget doesn't grow, so the time a tick can spend here stays the same.
     */
    private static final int MOTES_CEILING = 12288;
    private static final int TRIES_CEILING = MAX_TRIES_PER_TICK * 16;

    private static final RandomSource RANDOM = RandomSource.create();

    private DustMotes() {}

    /** Adds this tick's new dust specks as particles. Call once per client tick on the client thread.
     *  Does nothing with no world, while paused or frozen, with Particles on Minimal, or when no shown
     *  light has dust on. */
    public static void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        int live = MoteParticle.tickedLastTick();
        if (level == null || mc.player == null || mc.isPaused() || !level.tickRateManager().runsNormally()
                || !ShownLight.anyHas(l -> l.getFx().dust())) return;

        int particles = mc.options.particles().get().ordinal();   // 0 all, 1 decreased, 2 minimal
        if (particles >= 2) return;

        Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
        List<LuminaryLight> lights = new java.util.ArrayList<>();
        float wanted = 0f, densest = 0f;
        for (LuminaryLight l : ShownLight.all()) {
            LightFx fx = l.getFx();
            if (!fx.dust() || ShownLight.brightness(l) <= 0f || ShownLight.colourStrength(l) <= 0f) continue;
            if (ShownLight.position(l, camera).distanceTo(camera) > RANGE + ShownLight.outerReach(l)) continue;
            lights.add(l);
            wanted += fx.dustDensity() * TRIES_PER_TICK;
            densest = Math.max(densest, fx.dustDensity());
        }
        if (lights.isEmpty()) return;
        // 1 for any density the slider can reach, so there the limits are MAX_MOTES and MAX_TRIES_PER_TICK.
        float boost = Math.max(1f, densest / LightFx.DENSITY_MAX);
        int maxMotes = Math.min(MOTES_CEILING, Math.round(MAX_MOTES * boost));
        if (live >= (particles == 1 ? maxMotes / 2 : maxMotes)) return;
        // Past the limit every light gives up the same share. A share under one try a tick becomes a chance of
        // one, so with many lights the total stays near the limit and none is left with no dust at all.
        float share = Math.min(1f, Math.min(TRIES_CEILING, MAX_TRIES_PER_TICK * boost) / wanted) * (particles == 1 ? 0.5f : 1f);
        TextureAtlasSprite sprite = moteSprite(mc);

        int lineBlocks = MAX_LINE_BLOCKS_PER_TICK;
        int first = RANDOM.nextInt(lights.size());   // so the line budget doesn't always favour the same lights
        for (int i = 0; i < lights.size(); i++) {
            LuminaryLight l = lights.get((first + i) % lights.size());
            LightFx fx = l.getFx();
            Vec3 pos = ShownLight.position(l, camera);
            float want = fx.dustDensity() * TRIES_PER_TICK * share;
            int tries = (int) want + (RANDOM.nextFloat() < want - (int) want ? 1 : 0);
            for (int t = 0; t < tries; t++) {
                Vec3 point = randomAround(camera);
                if (ShownLight.reach(l, pos, point) < 0.02f) continue;
                if (!level.getBlockState(BlockPos.containing(point.x, point.y, point.z)).isAir()) continue;
                Vec3 end = ShownLight.lineEnd(l, pos, point);
                lineBlocks -= (int) point.distanceTo(end) + 1;
                if (lineBlocks < 0) return;
                if (!ShownLight.clearLine(level, point, end, mc.player)) continue;
                mc.particleEngine.add(new MoteParticle(level, point.x, point.y, point.z, sprite, l.getId(), fx.dustSize()));
            }
        }
    }

    /** Uniform inside the sphere, so density doesn't bunch up at the camera. */
    private static Vec3 randomAround(Vec3 camera) {
        double x, y, z, d2;
        do {
            x = RANDOM.nextDouble() * 2.0 - 1.0;
            y = RANDOM.nextDouble() * 2.0 - 1.0;
            z = RANDOM.nextDouble() * 2.0 - 1.0;
            d2 = x * x + y * y + z * z;
        } while (d2 > 1.0 || d2 < 1.0e-4);
        return new Vec3(camera.x + x * RANGE, camera.y + y * RANGE, camera.z + z * RANGE);
    }

    /** The game's own soft round dot. Using it means no particle type has to be registered, on either loader. */
    private static TextureAtlasSprite moteSprite(Minecraft mc) {
        TextureAtlas atlas = (TextureAtlas) mc.getTextureManager().getTexture(TextureAtlas.LOCATION_PARTICLES);
        return atlas.getSprite(ResourceLocation.withDefaultNamespace("flash"));
    }
}
