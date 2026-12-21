package net.luminary.preset;

import net.luminary.light.LuminaryLight;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.world.phys.Vec3;

/**
 * A light's look saved under a name, to put on any light later: type, colour, brightness, radius,
 * aim, cone, falloff, multipliers, area size and roll, glass tint and gobo. The colour and brightness
 * are the light's base settings, never a frame of an animation. Position, name, group, animation,
 * shadows and FX are not part of it. {@link PresetManager} keeps them, and Gson reads and writes them
 * in {@code presets.json} by field name, so the public fields must not be renamed. The type and
 * falloff method are stored as enum ordinals.
 */
public class LightPreset {

    /** A light's glass tint when nothing set it: stained glass at its true colour. */
    public static final float DEFAULT_GLASS_TINT = 1f;

    public String name;
    public int    typeOrdinal;
    public float  r, g, b;
    public float  brightness;
    public float  radius;
    public float  dx, dy, dz;
    public float  angle;
    public float  innerAngle;
    public int    falloffMethodOrdinal;
    public float  hardness;
    public float  falloffExponent;
    public float  seedSpread;
    public float  surfaceMul;
    public float  brightR, brightG, brightB;
    public float  fogMul;
    public float  absoluteMul;
    public float  width, height, roll;
    /** Older presets.json files have no glassTint, so Gson leaves this at the light's default. */
    public float  glassTint = DEFAULT_GLASS_TINT;
    /** The built-in gobo: -1 for none, else 0..3 (blinds, window, leaves, dots). */
    public int    goboIndex = -1;
    /**
     * The gobo image file (.png or .gif), "" for none. Null in a preset saved before presets held
     * the gobo: applying one of those leaves the light's gobo as it is.
     */
    public String goboName = null;

    /** An empty preset for Gson to fill: every field 0 or null except the glass tint and gobo. */
    public LightPreset() {}

    /**
     * A preset named {@code name} holding {@code l}'s look now. The colour and brightness are its base
     * settings ({@link LuminaryLight#getBase}), so a flickering, pulsing or animated light gives the
     * level it is set to, not a frame. The light is not changed.
     */
    public static LightPreset from(String name, LuminaryLight l) {
        LightPreset p = new LightPreset();
        LuminaryLight.Base base = l.getBase();
        p.name               = name;
        p.typeOrdinal        = l.getType().ordinal();
        p.r = base.r(); p.g = base.g(); p.b = base.b();
        p.brightness         = base.brightness();
        p.radius             = l.getRadius();
        p.dx = (float) l.getDirection().x;
        p.dy = (float) l.getDirection().y;
        p.dz = (float) l.getDirection().z;
        p.angle              = l.getAngle();
        p.innerAngle         = l.getInnerAngle();
        p.falloffMethodOrdinal = l.getFalloffMethod().ordinal();
        p.hardness           = l.getHardness();
        p.falloffExponent    = l.getFalloffExponent();
        p.seedSpread         = l.getSeedSpread();
        p.surfaceMul         = l.getSurfaceMul();
        p.brightR = l.getBrightR(); p.brightG = l.getBrightG(); p.brightB = l.getBrightB();
        p.fogMul             = l.getFogMul();
        p.absoluteMul        = l.getAbsoluteMul();
        p.width = l.getWidth(); p.height = l.getHeight(); p.roll = l.getRoll();
        p.glassTint          = l.getGlassTint();
        p.goboIndex          = l.getGoboIndex();
        p.goboName           = l.getGoboName();
        return p;
    }

    /** True when the preset holds a gobo, which a preset saved before presets held one does not. */
    public boolean hasGobo() { return goboName != null; }

    /** The gobo image file this preset puts on a light, or "" for none or a built-in one. */
    public String goboFile() { return goboName == null ? "" : goboName; }

    /**
     * Puts this preset's look on {@code l}. The colour and brightness are set as the light's base
     * settings, as {@code /luminary light setbrightness} sets them
     * ({@link LuminaryLight#setBaseBrightness}): a running flicker or pulse carries on around the
     * level, below 0 around the absorber's level, 0 parks it and takes the light dark, and a fade in
     * flight stops. The gobo is set too, unless the preset was saved before presets held one. A type
     * or falloff method ordinal out of range (a hand-edited presets.json) keeps the light's current
     * one, and a gobo number out of range means none. Only the light object changes: the caller
     * syncs and saves it, and brings in a gobo image the server lacks first.
     */
    public void applyTo(LuminaryLight l) {
        LuminaryLight.Type type = LuminaryProtocol.enumAt(LuminaryLight.Type.class, typeOrdinal);
        if (type != null) l.setType(type);
        l.setBaseColor(r, g, b);
        l.setBaseBrightness(brightness);
        l.setRadius(radius);
        l.setDirection(new Vec3(dx, dy, dz));
        l.setAngle(angle);
        l.setInnerAngle(innerAngle);
        LuminaryLight.FalloffMethod falloffMethod =
                LuminaryProtocol.enumAt(LuminaryLight.FalloffMethod.class, falloffMethodOrdinal);
        if (falloffMethod != null) l.setFalloffMethod(falloffMethod);
        l.setHardness(hardness);
        l.setFalloffExponent(falloffExponent);
        l.setSeedSpread(seedSpread);
        l.setSurfaceMul(surfaceMul);
        l.setBrightR(brightR); l.setBrightG(brightG); l.setBrightB(brightB);
        l.setFogMul(fogMul);
        l.setAbsoluteMul(absoluteMul);
        l.setWidth(width); l.setHeight(height); l.setRoll(roll);
        // 0 is what a light reads as "never set", and NaN would get past setGlassTint's clamp.
        l.setGlassTint(Float.isFinite(glassTint) && glassTint > 0.001f ? glassTint : DEFAULT_GLASS_TINT);
        if (goboName != null) {
            l.setGoboIndex(goboIndex >= -1 && goboIndex <= 3 ? goboIndex : -1);
            String file = goboName.length() > LuminaryProtocol.MAX_NAME
                    ? goboName.substring(0, LuminaryProtocol.MAX_NAME) : goboName;
            l.setGoboName(file);
        }
    }
}
