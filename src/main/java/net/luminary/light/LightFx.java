package net.luminary.light;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.network.FriendlyByteBuf;

/**
 * The optional looks a light can add to a shot: a lens flare, dust in its air and light through thin
 * surfaces. All three are off by default, and a light left on the defaults saves nothing extra.
 * Plain immutable data, safe on any thread; this class is also loaded on a dedicated server.
 * <p>
 * Part of the API: {@code LightHandle#fx()} returns it. A light's value is replaced with
 * {@link LuminaryLight#setFx}, which like every light setter neither syncs nor saves on its own.
 * The constructor clamps every number into range, so an instance never holds a value the renderer
 * can't take.
 *
 * @param flare       whether the light draws a lens flare on screen
 * @param flareScale  flare size, 1 = normal; {@link #SCALE_MIN} to {@link #SCALE_CAP}
 * @param flareLength sideways stretch of the whole flare, 1 = none; {@link #STRETCH_MIN} to
 *                    {@link #STRETCH_CAP}
 * @param flareWidth  up-and-down stretch of the whole flare, 1 = none; {@link #STRETCH_MIN} to
 *                    {@link #STRETCH_CAP}
 * @param flareRays   number of rays spaced evenly round the flare, 0 to {@link #RAYS_CAP}; 6 by default
 * @param dust        whether dust motes drift in the light's air (client particles)
 * @param dustDensity how much dust, 1 = normal; {@link #DENSITY_MIN} to {@link #DENSITY_CAP}
 * @param dustSize    size of each speck, 1 = normal; {@link #SIZE_MIN} to {@link #SIZE_CAP}
 * @param sss         whether light shows through thin surfaces (subsurface scattering); drawn by a
 *                    patched Photon, Complementary, BSL, Super Duper Vanilla, Solas, Bliss, MakeUp
 *                    or Mellow
 * @param sssAmount   subsurface strength, 1 = normal; 0 to {@link #AMOUNT_CAP}
 */
public record LightFx(
        boolean flare, float flareScale, float flareLength, float flareWidth, int flareRays,
        boolean dust, float dustDensity, float dustSize,
        boolean sss, float sssAmount) {

    // MIN and MAX are the editor sliders' ranges. A value typed into the editor's box, given to a command or
    // set through the API may go past MAX, up to CAP. The caps are only there so a slip of the keyboard can't
    // bury the screen in dust or flare geometry; MIN is a hard floor everywhere. Rays and subsurface amount
    // have no MIN constant: their floor is 0.

    /** {@code flareScale}: slider 0.1 to 4, typed values up to 64. */
    public static final float SCALE_MIN = 0.1f, SCALE_MAX = 4f, SCALE_CAP = 64f;
    /** {@code flareLength} and {@code flareWidth}: slider 0.1 to 8, typed values up to 64. */
    public static final float STRETCH_MIN = 0.1f, STRETCH_MAX = 8f, STRETCH_CAP = 64f;
    /** {@code flareRays}: slider 0 to 16, typed values up to 128. */
    public static final int RAYS_MAX = 16, RAYS_CAP = 128;
    /**
     * {@code dustDensity}: slider 0.1 to 4, typed values up to 64. Past {@code DENSITY_MAX} the client's
     * mote and spawn limits grow in proportion, up to fixed ceilings, so the extra density still shows.
     */
    public static final float DENSITY_MIN = 0.1f, DENSITY_MAX = 4f, DENSITY_CAP = 64f;
    /**
     * {@code dustSize}: slider 0.25 to 4, typed values up to 16. Specks keep growing past {@code SIZE_MAX},
     * but the distance over which they fade out near the camera stops growing there, so big specks
     * still show wherever dust is made.
     */
    public static final float SIZE_MIN = 0.25f, SIZE_MAX = 4f, SIZE_CAP = 16f;
    /** {@code sssAmount}: slider 0 to 4, typed values up to 64. */
    public static final float AMOUNT_MAX = 4f, AMOUNT_CAP = 64f;

    /**
     * The defaults: every effect off, every number 1 and 6 rays. A light whose FX equal this saves no
     * "fx" entry.
     */
    public static final LightFx OFF = new LightFx(false, 1f, 1f, 1f, 6, false, 1f, 1f, false, 1f);

    /**
     * Clamps each float to its MIN..CAP range ({@code sssAmount} to 0..{@link #AMOUNT_CAP}) and
     * {@code flareRays} to 0..{@link #RAYS_CAP}. A float that is NaN or infinite becomes 1.
     */
    public LightFx {
        flareScale = clamp(flareScale, SCALE_MIN, SCALE_CAP, 1f);
        flareLength = clamp(flareLength, STRETCH_MIN, STRETCH_CAP, 1f);
        flareWidth = clamp(flareWidth, STRETCH_MIN, STRETCH_CAP, 1f);
        flareRays = Math.max(0, Math.min(RAYS_CAP, flareRays));
        dustDensity = clamp(dustDensity, DENSITY_MIN, DENSITY_CAP, 1f);
        dustSize = clamp(dustSize, SIZE_MIN, SIZE_CAP, 1f);
        sssAmount = clamp(sssAmount, 0f, AMOUNT_CAP, 1f);
    }

    /**
     * {@code v} limited to min..max. NaN or infinity, which only a bad packet or code building a LightFx
     * directly can pass, gets the fallback.
     */
    private static float clamp(float v, float min, float max, float fallback) {
        return Float.isFinite(v) ? Math.max(min, Math.min(max, v)) : fallback;
    }

    // Each with method returns a new LightFx with one value changed; this one is never modified. The new
    // value goes through the constructor, so it is clamped to the range on that field's constant. The float
    // ones refuse NaN and infinity outright and return this unchanged.

    /** A copy with the flare on or off. */
    public LightFx withFlare(boolean v) { return new LightFx(v, flareScale, flareLength, flareWidth, flareRays, dust, dustDensity, dustSize, sss, sssAmount); }
    /** A copy with this flare scale, clamped to {@link #SCALE_MIN}..{@link #SCALE_CAP}. */
    public LightFx withFlareScale(float v) { return !Float.isFinite(v) ? this : new LightFx(flare, v, flareLength, flareWidth, flareRays, dust, dustDensity, dustSize, sss, sssAmount); }
    /** A copy with this sideways stretch, clamped to {@link #STRETCH_MIN}..{@link #STRETCH_CAP}. */
    public LightFx withFlareLength(float v) { return !Float.isFinite(v) ? this : new LightFx(flare, flareScale, v, flareWidth, flareRays, dust, dustDensity, dustSize, sss, sssAmount); }
    /** A copy with this up-and-down stretch, clamped to {@link #STRETCH_MIN}..{@link #STRETCH_CAP}. */
    public LightFx withFlareWidth(float v) { return !Float.isFinite(v) ? this : new LightFx(flare, flareScale, flareLength, v, flareRays, dust, dustDensity, dustSize, sss, sssAmount); }
    /** A copy with this many rays, clamped to 0..{@link #RAYS_CAP}. */
    public LightFx withFlareRays(int v) { return new LightFx(flare, flareScale, flareLength, flareWidth, v, dust, dustDensity, dustSize, sss, sssAmount); }
    /** A copy with dust on or off. */
    public LightFx withDust(boolean v) { return new LightFx(flare, flareScale, flareLength, flareWidth, flareRays, v, dustDensity, dustSize, sss, sssAmount); }
    /** A copy with this dust density, clamped to {@link #DENSITY_MIN}..{@link #DENSITY_CAP}. */
    public LightFx withDustDensity(float v) { return !Float.isFinite(v) ? this : new LightFx(flare, flareScale, flareLength, flareWidth, flareRays, dust, v, dustSize, sss, sssAmount); }
    /** A copy with this speck size, clamped to {@link #SIZE_MIN}..{@link #SIZE_CAP}. */
    public LightFx withDustSize(float v) { return !Float.isFinite(v) ? this : new LightFx(flare, flareScale, flareLength, flareWidth, flareRays, dust, dustDensity, v, sss, sssAmount); }
    /** A copy with subsurface on or off. */
    public LightFx withSss(boolean v) { return new LightFx(flare, flareScale, flareLength, flareWidth, flareRays, dust, dustDensity, dustSize, v, sssAmount); }
    /** A copy with this subsurface amount, clamped to 0..{@link #AMOUNT_CAP}. */
    public LightFx withSssAmount(float v) { return !Float.isFinite(v) ? this : new LightFx(flare, flareScale, flareLength, flareWidth, flareRays, dust, dustDensity, dustSize, sss, v); }

    /**
     * Writes the ten values in component order. Part of the light's wire shape
     * ({@link LuminaryLight#write}), so a change here must bump {@code LuminaryProtocol.VERSION}.
     */
    public static void write(LightFx fx, FriendlyByteBuf buf) {
        buf.writeBoolean(fx.flare);
        buf.writeFloat(fx.flareScale);
        buf.writeFloat(fx.flareLength);
        buf.writeFloat(fx.flareWidth);
        buf.writeInt(fx.flareRays);
        buf.writeBoolean(fx.dust);
        buf.writeFloat(fx.dustDensity);
        buf.writeFloat(fx.dustSize);
        buf.writeBoolean(fx.sss);
        buf.writeFloat(fx.sssAmount);
    }

    /** Reads what {@link #write} wrote; the constructor clamps whatever arrives. */
    public static LightFx read(FriendlyByteBuf buf) {
        return new LightFx(
                buf.readBoolean(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readInt(),
                buf.readBoolean(), buf.readFloat(), buf.readFloat(),
                buf.readBoolean(), buf.readFloat());
    }

    /**
     * Adds these settings to a light's saved JSON as an "fx" object. Nothing is written for a light on
     * the defaults, so saves of untouched lights stay as they were.
     */
    public void addTo(JsonObject light) {
        if (equals(OFF)) return;
        JsonObject o = new JsonObject();
        o.addProperty("flare", flare);
        o.addProperty("flareScale", flareScale);
        o.addProperty("flareLength", flareLength);
        o.addProperty("flareWidth", flareWidth);
        o.addProperty("flareRays", flareRays);
        o.addProperty("dust", dust);
        o.addProperty("dustDensity", dustDensity);
        o.addProperty("dustSize", dustSize);
        o.addProperty("sss", sss);
        o.addProperty("sssAmount", sssAmount);
        light.add("fx", o);
    }

    /**
     * Reads the "fx" object from a light's saved JSON. No entry, or one that is not an object, gives
     * {@link #OFF}; a missing or unreadable value inside it takes its default, and the constructor
     * clamps the rest. Never throws.
     */
    public static LightFx readFrom(JsonObject light) {
        if (!light.has("fx") || !light.get("fx").isJsonObject()) return OFF;
        JsonObject o = light.getAsJsonObject("fx");
        return new LightFx(
                bool(o, "flare", OFF.flare), num(o, "flareScale", OFF.flareScale), num(o, "flareLength", OFF.flareLength),
                num(o, "flareWidth", OFF.flareWidth), Math.round(num(o, "flareRays", OFF.flareRays)),
                bool(o, "dust", OFF.dust), num(o, "dustDensity", OFF.dustDensity), num(o, "dustSize", OFF.dustSize),
                bool(o, "sss", OFF.sss), num(o, "sssAmount", OFF.sssAmount));
    }

    // A value of the wrong kind, such as "yes" for a switch or text for a number, reads as the default
    // so a hand-edited save can't cost the light or the file.
    private static boolean bool(JsonObject o, String key, boolean fallback) {
        JsonElement v = o.get(key);
        if (v == null || !v.isJsonPrimitive()) return fallback;
        JsonPrimitive p = v.getAsJsonPrimitive();
        if (p.isBoolean()) return p.getAsBoolean();
        if (p.isString()) {
            String s = p.getAsString().trim();
            if (s.equalsIgnoreCase("true")) return true;
            if (s.equalsIgnoreCase("false")) return false;
        }
        return fallback;
    }

    private static float num(JsonObject o, String key, float fallback) {
        JsonElement v = o.get(key);
        if (v == null || !v.isJsonPrimitive() || v.getAsJsonPrimitive().isBoolean()) return fallback;
        try {
            float f = v.getAsFloat();
            return Float.isFinite(f) ? f : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
