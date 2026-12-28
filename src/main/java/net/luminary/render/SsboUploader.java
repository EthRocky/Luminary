package net.luminary.render;

import net.luminary.LuminaryMod;
import net.luminary.LuminaryModClient;
import net.luminary.light.LuminaryLight;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Collection;

/**
 * Fills the shader storage buffer the patched shader pack reads its lights from (LuminaryLightBuffer
 * in luminary.glsl and luminary_lights.glsl), at binding point {@link ShaderBuffers#LIGHTS}. The
 * layout is std430 and has to match the GLSL byte for byte: a 16-byte header, then 112 bytes per
 * light. Every method needs the render thread with the game's GL context current. The buffer only
 * exists while a pack that reads it is in use (see {@link ShaderBuffers}).
 *
 * <p>Header: int light count (markers included), float ambient (0 to 4), int index of the gobo
 * projector in the array (-1 for none), float global glass tint. Each light is seven rows of four
 * 4-byte values, all floats except the type: 0 world position xyz as drawn this frame (for a
 * camera-relative light, its offset plus the camera position), radius; 1 colour rgb (after the
 * player's override, Bright R/G/B and the group tint), brightness (after the player's override
 * and the blend weight); 2 type as an int (0 point, 1 area, 2 spot, the order of
 * {@link LuminaryLight.Type}), aim xyz as a unit vector; 3 outer half angle in radians, falloff
 * exponent, seed spread, inner half angle in radians; 4 surface multiplier, width, height, roll in
 * radians; 5 fog multiplier, absolute multiplier, block shadows (1 or 0), shadow slot (-1 for
 * none, see {@code ShadowManager}); 6 glass tint, subsurface amount (0 is off), lpvClear, and in the
 * first light only, 2 plus the index of the last light below 0, or 1 with none: the shaders look for
 * lights below 0 at every pixel, and stop there.
 *
 * <p>A light that lit the light volume and has left the upload (deleted, hidden, culled or not the
 * soloed one) is sent for {@link #LPV_CLEAR_FRAMES} more uploads as a marker, after the lights that
 * are on: brightness, surface, fog and subsurface 0, shadow slot -1 and lpvClear
 * {@link #LPV_CLEAR_MARGIN}, so the pack can clear what it put in the volume.
 */
public class SsboUploader {

    // Header: int count, float ambient, int gobo owner index, float glass tint. With only 4-byte
    // members the light array that follows starts straight after it, at byte 16.
    private static final int HEADER_BYTES = 16;
    private static final int BYTES_PER_LIGHT = 112;   // 7 rows of 16 bytes (row 6: glass tint, subsurface, lpvClear, where the lights below 0 end)

    private static int ssboId = -1;

    // Byte offsets inside one light's 112 bytes, for the rows a gone light's marker changes.
    private static final int AT_BRIGHTNESS = 28;
    private static final int AT_SURFACE = 64;
    private static final int AT_FOG = 80;
    private static final int AT_SHADOW_INDEX = 92;
    private static final int AT_SSS = 100;
    private static final int AT_LPV_CLEAR = 104;
    private static final int AT_DARK_END = 108;

    /** How far past its reach a gone light's light volume share is dropped, in blocks: what it put in
     *  keeps spreading outwards while it is lit. */
    static final float LPV_CLEAR_MARGIN = 4f;
    /** How many uploads a gone light's marker stays for: floodfill alternates between two volumes, so
     *  two frames drop it from both whichever of them a frame starts on. */
    static final int LPV_CLEAR_FRAMES = 2;

    /** Each light of the last upload that lit the light volume, as the bytes it was written with. */
    private static java.util.Map<java.util.UUID, byte[]> lastRows = new java.util.HashMap<>();
    /** Lights that left the upload while lit: their last bytes, and the uploads their marker has left. */
    private static final java.util.Map<java.util.UUID, byte[]> gone = new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Integer> goneFrames = new java.util.HashMap<>();
    private static java.lang.ref.WeakReference<Object> lastLevel = new java.lang.ref.WeakReference<>(null);

    /** Checks once what the driver offers ({@link ShaderBuffers#init}). Makes no buffer: that waits
     *  for a pack that reads it. Call once, after the GL context exists. */
    public static void init() {
        ShaderBuffers.init();
    }

    /** Makes the buffer with an empty header (count 0), so a pack that reads it before the first
     *  upload sees no lights. */
    private static void create() {
        ssboId = GL15.glGenBuffers();
        ByteBuffer zeroBuf = MemoryUtil.memCalloc(HEADER_BYTES);
        try {
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, ssboId);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, zeroBuf, GL15.GL_DYNAMIC_DRAW);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        } finally {
            MemoryUtil.memFree(zeroBuf);
        }
        LuminaryMod.LOGGER.info("Luminary SSBO initialised at binding {}.", ShaderBuffers.LIGHTS);
    }

    /**
     * Writes {@code lights} into the buffer, replacing everything in it. The caller passes the lights
     * already culled to what this client can see (or only the soloed one); lights hidden for this
     * player are dropped here. Per-player colour and brightness overrides, group tints and scene
     * blend weights are applied, so the pack gets the final values. Called once per frame. Does
     * nothing while the buffer doesn't exist ({@link ShaderBuffers#prepare}), unless Iris holds it
     * ({@link ShaderBuffers#irisHolds}).
     */
    public static void upload(Collection<LuminaryLight> lights) {
        if (ssboId == -1 && !ShaderBuffers.irisHolds()) return;

        // Per-player overrides: lights hidden for THIS client drop out of its upload entirely
        // (no LPV seeding, no shadow sampling). Other clients upload their own view.
        java.util.List<LuminaryLight> mine = new java.util.ArrayList<>(lights.size());
        for (LuminaryLight l : lights) {
            LuminaryModClient.PlayerLightOverride o = LuminaryModClient.getMyLightOverride(l.getId());
            if (o == null || !o.hidden()) mine.add(l);
        }
        lights = mine;

        // A light that lit the light volume and has left the upload since (deleted, hidden from this player,
        // out of range, or another light soloed) is sent on for two more frames as a marker, so floodfill
        // drops what it put in. A light that stays but goes to 0 is left in the upload to fade: a flicker or
        // pulse can touch 0 on its way round, and dropping its light there would change how it looks.
        Minecraft game = Minecraft.getInstance();
        if (game == null || game.level != lastLevel.get()) {
            lastRows.clear();
            gone.clear();
            goneFrames.clear();
            lastLevel = new java.lang.ref.WeakReference<>(game == null ? null : game.level);
        }
        java.util.Set<java.util.UUID> now = new java.util.HashSet<>();
        for (LuminaryLight l : lights) now.add(l.getId());
        for (java.util.Map.Entry<java.util.UUID, byte[]> e : lastRows.entrySet()) {
            if (!now.contains(e.getKey())) {
                gone.put(e.getKey(), e.getValue());
                goneFrames.put(e.getKey(), LPV_CLEAR_FRAMES);
            }
        }
        gone.keySet().removeIf(now::contains);   // back on before its marker ran out
        goneFrames.keySet().retainAll(gone.keySet());

        int count = lights.size() + gone.size();
        int bufferSize = HEADER_BYTES + count * BYTES_PER_LIGHT;
        java.util.Map<java.util.UUID, byte[]> rows = new java.util.HashMap<>();

        ByteBuffer buf = MemoryUtil.memAlloc(bufferSize);
        try {
            // Header, bytes 0 to 15. MemoryUtil buffers are in native byte order, as the GPU reads them.
            buf.putInt(count);
            // Clamped here too, as a server on an older build can still send a negative ambient.
            buf.putFloat(net.luminary.light.LightManager.clampAmbient(LuminaryModClient.getAmbientOverride()));
            buf.putInt(-1);   // luminary_goboOwner: light-array index of the gobo projector, patched below
            // Glass tint strength (Beer-Lambert exponent): how strongly stained glass filters
            // spotlight colour. The header's fourth value, bytes 12 to 15.
            buf.putFloat(net.luminary.render.shadow.ShadowSettings.getGlassTint());

            Minecraft mc = Minecraft.getInstance();
            Vec3 camPos = (mc != null && mc.gameRenderer != null)
                    ? mc.gameRenderer.getMainCamera().getPosition() : Vec3.ZERO;

            java.util.UUID goboOwnerId = net.luminary.render.shadow.ShadowManager.getGoboOwnerId();
            int lightIndex = 0;
            int goboOwnerIndex = -1;
            int lastBelowZero = -1;

            for (LuminaryLight l : lights) {
                if (goboOwnerId != null && goboOwnerId.equals(l.getId())) goboOwnerIndex = lightIndex;
                lightIndex++;
                int start = buf.position();
                // row 0: world position, radius. A camera-relative light stores an offset from the
                // camera, so it is turned into a world position here.
                Vec3 pos = l.isCameraRelative()
                        ? camPos.add(l.getRenderPosition())
                        : l.getRenderPosition();   // entity-attached lights ride per frame (LightAim)
                buf.putFloat((float) pos.x);
                buf.putFloat((float) pos.y);
                buf.putFloat((float) pos.z);
                buf.putFloat(l.getRadius());

                // row 1: colour, brightness.
                // Per-player recolor/re-brightness replace the light's BASE values; the rest of
                // the chain (per-channel bright, group tints, blend weights) still applies.
                LuminaryModClient.PlayerLightOverride ovr = LuminaryModClient.getMyLightOverride(l.getId());
                float cr = (ovr != null && ovr.r() != null ? ovr.r() : l.getR()) * l.getBrightR();
                float cg = (ovr != null && ovr.g() != null ? ovr.g() : l.getG()) * l.getBrightG();
                float cb = (ovr != null && ovr.b() != null ? ovr.b() : l.getB()) * l.getBrightB();
                if (l.getGroup() != null) {
                    float[] tint = LuminaryModClient.getGroupTint(l.getGroup());
                    if (tint != null) { cr *= tint[0]; cg *= tint[1]; cb *= tint[2]; }
                }
                buf.putFloat(cr);
                buf.putFloat(cg);
                buf.putFloat(cb);
                float baseBrightness = ovr != null && ovr.brightness() != null
                        ? ovr.brightness() : l.getBrightness();
                Float blendWeight = LuminaryModClient.getBlendWeight(l.getId());
                if (blendWeight != null) baseBrightness *= blendWeight;
                buf.putFloat(baseBrightness);
                if (baseBrightness < 0f) lastBelowZero = lightIndex - 1;

                // row 2: type as an int (the enum order POINT, AREA, DIRECTIONAL is the shader's 0, 1, 2),
                // then the direction.
                buf.putInt(l.getType().ordinal());
                // The shader's cone test dots against this vector RAW: a short/zero direction
                // shrinks or kills the cone entirely (spot light goes invisible). Guarantee a unit
                // vector no matter what path stored the value (packets, gizmo, deserialisation).
                Vec3 rawDir = l.getRenderDirection();   // smoothed / entity-tracked aim (see LightAim)
                double dirLen = rawDir.length();
                Vec3 dir = dirLen > 1.0e-4 ? rawDir.scale(1.0 / dirLen) : new Vec3(0, -1, 0);
                buf.putFloat((float) dir.x);
                buf.putFloat((float) dir.y);
                buf.putFloat((float) dir.z);

                float falloffExp = l.getFalloffMethod() == LuminaryLight.FalloffMethod.CUSTOM
                        ? l.getFalloffExponent()
                        : 0.5f + l.getHardness() * 2.5f;
                float seedSpread = l.getFalloffMethod() == LuminaryLight.FalloffMethod.CUSTOM
                        ? l.getSeedSpread()
                        : (1f - l.getHardness()) * 2f;

                // row 3: outer half-angle (radians), falloff exponent, seed spread, inner half-angle (radians)
                buf.putFloat((float) Math.toRadians(l.getAngle()));
                buf.putFloat(falloffExp);
                buf.putFloat(seedSpread);
                buf.putFloat((float) Math.toRadians(l.getInnerAngle()));

                // row 4: surfaceMul, width, height, roll (radians)
                buf.putFloat(l.getSurfaceMul());
                buf.putFloat(l.getWidth());
                buf.putFloat(l.getHeight());
                buf.putFloat((float) Math.toRadians(l.getRoll()));

                // row 5: fogMul + absoluteMul + blockShadows + shadowIndex
                buf.putFloat(l.getFogMul());
                buf.putFloat(l.getAbsoluteMul());
                buf.putFloat(l.isBlockShadows() ? 1f : 0f);
                // Spot/area lights carry their 2D-array layer; point lights their cube slot
                // (the shader multiplies by 6 and adds the face). -1 = not casting this frame.
                Integer slot = net.luminary.render.shadow.ShadowManager.getSpotSlot(l.getId());
                if (slot == null) slot = net.luminary.render.shadow.ShadowManager.getPointSlot(l.getId());
                buf.putFloat(slot != null ? slot : -1f);

                // row 6: per-light stained-glass filter strength, subsurface amount (0 = off) + 2 more.
                // Only packs whose patch calls luminary_sss read the second one.
                buf.putFloat(l.getGlassTint());
                buf.putFloat(l.getFx().sss() ? l.getFx().sssAmount() : 0f);
                buf.putFloat(0f);   // lpvClear: 0 for a light that is on
                buf.putFloat(0f);   // where the lights below 0 end: the first light only, patched below

                // Only a light that put something into the light volume needs clearing when it goes. An
                // absorber (below 0) only took light away, which comes back by itself, and the gobo
                // projector puts none in as a spot or a Soft Block Dimming light (get_luminary_emission).
                boolean projectorOnly = goboOwnerId != null && goboOwnerId.equals(l.getId())
                        && (l.isBlockShadows() || l.getType() == LuminaryLight.Type.DIRECTIONAL);
                if (baseBrightness > 0f && l.getSurfaceMul() > 0f && !projectorOnly) {
                    byte[] row = new byte[BYTES_PER_LIGHT];
                    buf.get(start, row);
                    rows.put(l.getId(), row);
                }
            }
            // The markers go after every light that is on, so the gobo owner's index stays the same. All
            // they keep is where the light was and how far it reached: nothing else lights, fogs or
            // shadows with brightness, surface and fog at 0.
            java.util.Iterator<java.util.Map.Entry<java.util.UUID, byte[]>> it = gone.entrySet().iterator();
            while (it.hasNext()) {
                java.util.Map.Entry<java.util.UUID, byte[]> e = it.next();
                int start = buf.position();
                buf.put(e.getValue());
                buf.putFloat(start + AT_BRIGHTNESS, 0f);
                buf.putFloat(start + AT_SURFACE, 0f);
                buf.putFloat(start + AT_FOG, 0f);
                buf.putFloat(start + AT_SHADOW_INDEX, -1f);
                buf.putFloat(start + AT_SSS, 0f);
                buf.putFloat(start + AT_LPV_CLEAR, LPV_CLEAR_MARGIN);
                int left = goneFrames.merge(e.getKey(), -1, Integer::sum);
                if (left <= 0) {
                    it.remove();
                    goneFrames.remove(e.getKey());
                }
            }
            lastRows = rows;
            buf.putInt(8, goboOwnerIndex);   // patch the header now that the owner's index is known
            if (count > 0) buf.putFloat(HEADER_BYTES + AT_DARK_END, lastBelowZero + 2f);
            buf.flip();

            if (!ShaderBuffers.irisUpload(ShaderBuffers.LIGHTS, buf)) {
                // glBufferData replaces the whole store, so the size can follow the light count and the
                // driver can hand over fresh memory rather than wait for last frame's reads. The general
                // binding is set back to 0; the indexed binding point still points at this buffer.
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, ssboId);
                GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, buf, GL15.GL_DYNAMIC_DRAW);
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            }
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    /** Binds the buffer to its point, making it first if there is none. Called at the start of each
     *  world render, because anything else that binds a buffer there would otherwise leave its own.
     *  Only {@link ShaderBuffers#prepare} calls this, once it knows the pack in use reads it. */
    static void ensureBound() {
        if (ssboId == -1) create();
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, ShaderBuffers.LIGHTS, ssboId);
    }

    /** Deletes the buffer, if there is one, which also unbinds it. Uploads do nothing afterwards until
     *  it is bound again. */
    static void cleanup() {
        if (ssboId != -1) {
            GL15.glDeleteBuffers(ssboId);
            ssboId = -1;
        }
        lastRows.clear();
        gone.clear();
        goneFrames.clear();
    }
}
