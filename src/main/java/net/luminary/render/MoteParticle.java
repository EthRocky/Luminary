package net.luminary.render;

import java.util.UUID;
import net.luminary.LuminaryModClient;
import net.luminary.light.LuminaryLight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * One speck of dust. It drifts slowly, fades in and out and twinkles as it turns. It stays tied to its
 * light: it dims along with the light, and turning the dust or the light off clears the air in under a
 * second. Added straight to the particle engine with the game's own sprite, so no particle type is
 * registered on either loader.
 */
//? if <1.21.9 {
final class MoteParticle extends net.minecraft.client.particle.TextureSheetParticle {
//?} else {
/*final class MoteParticle extends net.minecraft.client.particle.SingleQuadParticle {
*///?}

    /** Counted by the specks themselves as they tick, so one dropped from the engine's full queue simply stops counting. */
    private static int ticked;

    /** How many specks ticked since the last call. The engine ticks before the client tick that asks. */
    static int tickedLastTick() {
        int n = ticked;
        ticked = 0;
        return n;
    }

    private static final float DRIFT = 0.0035f;
    private static final float WANDER = 0.0007f;
    private static final float BASE_SIZE = 0.03f;
    /** Distances from the camera, for a speck of BASE_SIZE, at which it is gone and at full strength. A speck this close would be a large disc on screen. */
    private static final float NEAR_GONE = 0.6f;
    private static final float NEAR_FULL = 2.0f;

    private final UUID lightId;
    private final float twinklePhase;
    private final float twinkleSpeed;
    /** The speck's size against BASE_SIZE for its fade near the camera. */
    private final float nearScale;
    private float strength = 1f;

    MoteParticle(ClientLevel level, double x, double y, double z, TextureAtlasSprite sprite, UUID lightId, float size) {
//? if <1.21.9 {
        super(level, x, y, z);
        this.setSprite(sprite);
//?} else {
        /*super(level, x, y, z, sprite);
*///?}
        this.lightId = lightId;
        this.hasPhysics = false;
        this.gravity = 0f;
        this.friction = 0.99f;
        float spread = 0.6f + this.random.nextFloat() * 0.8f;
        this.quadSize = BASE_SIZE * size * spread;
        // A size typed past the slider's top makes the speck bigger, but its fade stops growing there. Left to grow,
        // a speck of size 20 would be close to invisible anywhere dust is made, so more size would show less dust.
        this.nearScale = Math.min(size, net.luminary.light.LightFx.SIZE_MAX) * spread;
        this.setLifetime(80 + this.random.nextInt(81));
        this.setParticleSpeed(
                (this.random.nextFloat() - 0.5f) * DRIFT * 2f,
                (this.random.nextFloat() - 0.5f) * DRIFT * 2f,
                (this.random.nextFloat() - 0.5f) * DRIFT * 2f);
        this.twinklePhase = this.random.nextFloat() * 6.283f;
        this.twinkleSpeed = 0.05f + this.random.nextFloat() * 0.10f;
        this.setAlpha(0f);
        refresh();
    }

    /** Moves the speck as any particle, then removes it once its block is anything but air, lets it
     *  wander a little and follows its light every fifth tick. Its alpha comes from its age (fading
     *  in and out), its twinkle, how strongly the light reaches it and how near the camera it is. */
    @Override
    public void tick() {
        super.tick();
        if (!this.isAlive()) return;
        ticked++;
        if (!this.level.getBlockState(BlockPos.containing(this.x, this.y, this.z)).isAir()) {
            this.remove();
            return;
        }
        this.xd += (this.random.nextFloat() - 0.5f) * WANDER;
        this.yd += (this.random.nextFloat() - 0.5f) * WANDER;
        this.zd += (this.random.nextFloat() - 0.5f) * WANDER;
        if (this.age % 5 == 0) refresh();

        float life = this.age / (float) Math.max(1, this.getLifetime());
        float envelope = Math.min(1f, Math.min(life / 0.2f, (1f - life) / 0.3f));
        float twinkle = 0.7f + 0.3f * (float) Math.sin(this.twinklePhase + this.age * this.twinkleSpeed);
        this.setAlpha(Math.max(0f, envelope) * twinkle * this.strength * nearCamera());
    }

    /** 0 up close to 1 further out, in proportion to the speck's size, so a bigger speck has to be further away to show in full. */
    private float nearCamera() {
        Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double dx = this.x - camera.x, dy = this.y - camera.y, dz = this.z - camera.z;
        float scale = this.nearScale;
        float t = ((float) Math.sqrt(dx * dx + dy * dy + dz * dz) - NEAR_GONE * scale) / ((NEAR_FULL - NEAR_GONE) * scale);
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    /** Follows the light: its colour and how strongly it reaches this spot. Gone or turned off, the speck fades out soon after. */
    private void refresh() {
        LuminaryLight l = LuminaryModClient.getLight(this.lightId);
        float colour = l != null ? ShownLight.colourStrength(l) : 0f;
        if (l == null || !l.getFx().dust() || colour <= 0f || !ShownLight.isShown(this.lightId)) {
            this.setLifetime(Math.min(this.getLifetime(), this.age + 10));
            return;
        }
        float brightness = ShownLight.brightness(l);
        if (brightness <= 0f) {
            // Dark for now. A flicker or pulse can touch zero on any tick and come back on the next, so the speck stays for the rest of its life.
            this.strength = 0f;
            return;
        }
        Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        float lit = ShownLight.reach(l, ShownLight.position(l, camera), new Vec3(this.x, this.y, this.z)) * Math.min(1f, brightness);
        // A lift so dust still reads at the edge of a light's reach, which itself goes to nothing with the light, so a fade has no pop at its end.
        this.strength = Math.min(1f, 0.35f * Math.min(1f, lit * 8f) + (float) Math.sqrt(lit)) * colour;
        // A shader pack shades the speck itself, in linear light, where a saturated tint comes out dark.
        // Mostly white there, so it reads as bright dust and the pack's own coloured light does the rest.
        float[] hue = ShownLight.hue(l);
        float white = net.luminary.render.shadow.SpotlightShadowBaker.shadersActive() ? 0.75f : 0f;
        this.setColor(hue[0] + (1f - hue[0]) * white, hue[1] + (1f - hue[1]) * white, hue[2] + (1f - hue[2]) * white);
    }

    /** Translucent, so a speck can fade in and out and dim with its light. */
//? if <1.21.9 {
    @Override
    public net.minecraft.client.particle.ParticleRenderType getRenderType() {
        return net.minecraft.client.particle.ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
    }
//?} else {
    /*@Override
    public net.minecraft.client.particle.SingleQuadParticle.Layer getLayer() {
        return net.minecraft.client.particle.SingleQuadParticle.Layer.TRANSLUCENT;
    }
*///?}

    /** Dust carries the light's colour and shows it at any hour, so it doesn't take the world's own light level. */
//? if <26.1 {
    @Override
    public int getLightColor(float partialTick) {
        return 0xF000F0;
    }
//?} else {
    /*@Override
    public int getLightCoords(float partialTick) {
        return 0xF000F0;
    }
*///?}
}
