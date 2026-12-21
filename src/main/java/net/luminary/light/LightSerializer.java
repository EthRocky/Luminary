package net.luminary.light;

import com.google.gson.*;
import net.luminary.LuminaryMod;
import net.luminary.io.SafeJsonFile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;

/**
 * Reads and writes {@code world/luminary/lights.json}, which holds the persistent lights, and
 * {@code world/luminary/config.json}, which holds the world's ambient override and post-processing
 * settings. File access goes through {@link SafeJsonFile}, so a damaged file is kept, not saved over.
 * The single-light JSON form here is also used by scenes, import and export.
 */
public class LightSerializer {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** The lights in this world's {@code lights.json}; an empty list on a first run. */
    public static List<LuminaryLight> load(MinecraftServer server) {
        return load(lightsFile(server));
    }

    /**
     * Each light is read on its own, so one bad light is left out with a WARN and the rest load. A file
     * that can't be read at all is left as it is and not saved over, see {@link SafeJsonFile}.
     */
    public static List<LuminaryLight> load(Path file) {
        return SafeJsonFile.readList(file, "lights", "light", "id", el -> deserialize(el.getAsJsonObject()));
    }

    /** Writes this world's {@code lights.json}; see {@link #save(Path, Collection)}. */
    public static void save(MinecraftServer server, Collection<LuminaryLight> lights) {
        save(lightsFile(server), lights);
    }

    /**
     * Writes the persistent lights among {@code lights} to {@code file}, replacing what is there; the
     * rest are left out. A failure is logged, not thrown.
     */
    public static void save(Path file, Collection<LuminaryLight> lights) {
        try {
            JsonArray arr = new JsonArray();
            for (LuminaryLight l : lights) {
                if (l.isPersistent()) arr.add(serialize(l));
            }
            SafeJsonFile.save(file, GSON.toJson(arr));
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to save lights.json", e);
        }
    }

    /**
     * Loads this world's {@code config.json} (ambient override and post-processing) into {@code m}
     * without syncing; a missing file leaves the defaults.
     */
    public static void loadConfig(MinecraftServer server, net.luminary.light.LightManager m) {
        loadConfig(configFile(server), m);
    }

    /** A setting that can't be read is left out with a WARN and keeps its default; the others load. */
    public static void loadConfig(Path file, net.luminary.light.LightManager m) {
        JsonObject obj = SafeJsonFile.readObject(file, "world settings");
        if (obj == null) return;
        float ambientRead = 0f;
        boolean ambientClamped = false;
        if (obj.has("ambientOverride")) {
            try {
                ambientRead = obj.get("ambientOverride").getAsFloat();
                m.setAmbientOverrideQuiet(ambientRead);
                ambientClamped = ambientRead != m.getAmbientOverride();   // NaN never equals, so it counts
            } catch (Exception e) {
                SafeJsonFile.skipped(file, "setting ambientOverride", e);
            }
        }
        float exp  = configFloat(file, obj, "ppExposureBias", 0f);
        float sat  = configFloat(file, obj, "ppSaturation",   1f);
        float con  = configFloat(file, obj, "ppContrast",     1f);
        float blm  = configFloat(file, obj, "ppBloom",        1f);
        m.setPostProcessQuiet(exp, sat, con, blm);
        if (obj.has("playerPp")) {
            if (!obj.get("playerPp").isJsonObject()) {
                SafeJsonFile.skipped(file, "setting playerPp", new IllegalStateException("not a JSON object"));
            } else {
                JsonObject players = obj.getAsJsonObject("playerPp");
                for (String key : players.keySet()) {
                    try {
                        JsonObject po = players.getAsJsonObject(key);
                        m.setPlayerPpQuiet(java.util.UUID.fromString(key), new LightManager.PlayerPp(
                                po.has("name")         ? po.get("name").getAsString()         : key,
                                finiteOr(po, "exposureBias", 0f),
                                finiteOr(po, "saturation", 1f),
                                finiteOr(po, "contrast", 1f),
                                finiteOr(po, "bloom", 1f)));
                    } catch (Exception e) {
                        SafeJsonFile.skipped(file, "playerPp entry " + key, e);
                    }
                }
            }
        }
        // A world saved with ambient outside 0 to 4 (a negative one would turn the frame black) gets
        // the kept value written back straight away, so a jar from before the clamp opening this
        // world later reads that and not the old one. Written the same way the save at server stop
        // writes it. Nothing is written when the value was in range.
        if (ambientClamped) {
            LuminaryMod.LOGGER.info("config.json had ambient override {}, outside 0 to {}, so {} was saved in its place",
                    ambientRead, LightManager.AMBIENT_MAX, m.getAmbientOverride());
            saveConfig(file, m);
        }
    }

    /** A per-player post-processing value, or {@code fallback} when it is missing or not finite. */
    private static float finiteOr(JsonObject po, String key, float fallback) {
        if (!po.has(key)) return fallback;
        float v = po.get(key).getAsFloat();
        return Float.isFinite(v) ? v : fallback;
    }

    private static float configFloat(Path file, JsonObject obj, String key, float fallback) {
        if (!obj.has(key)) return fallback;
        try {
            float v = obj.get(key).getAsFloat();
            if (Float.isFinite(v)) return v;
            SafeJsonFile.skipped(file, "setting " + key, new IllegalStateException("not a finite number"));
            return fallback;
        } catch (Exception e) {
            SafeJsonFile.skipped(file, "setting " + key, e);
            return fallback;
        }
    }

    /** Writes this world's {@code config.json}; see {@link #saveConfig(Path, LightManager)}. */
    public static void saveConfig(MinecraftServer server, net.luminary.light.LightManager m) {
        saveConfig(configFile(server), m);
    }

    /**
     * Writes the ambient override, the world post-processing and every player's post-processing
     * override from {@code m} to {@code file}. A failure is logged, not thrown.
     */
    public static void saveConfig(Path file, net.luminary.light.LightManager m) {
        try {
            JsonObject obj = new JsonObject();
            obj.addProperty("ambientOverride", m.getAmbientOverride());
            obj.addProperty("ppExposureBias", m.getPpExposureBias());
            obj.addProperty("ppSaturation",   m.getPpSaturation());
            obj.addProperty("ppContrast",      m.getPpContrast());
            obj.addProperty("ppBloom",         m.getPpBloom());
            JsonObject players = new JsonObject();
            for (java.util.Map.Entry<java.util.UUID, LightManager.PlayerPp> e : m.getAllPlayerPp().entrySet()) {
                LightManager.PlayerPp pp = e.getValue();
                JsonObject po = new JsonObject();
                po.addProperty("name", pp.name());
                po.addProperty("exposureBias", pp.exposureBias());
                po.addProperty("saturation",   pp.saturation());
                po.addProperty("contrast",     pp.contrast());
                po.addProperty("bloom",        pp.bloom());
                players.add(e.getKey().toString(), po);
            }
            obj.add("playerPp", players);
            SafeJsonFile.save(file, GSON.toJson(obj));
        } catch (Exception e) {
            LuminaryMod.LOGGER.error("Failed to save config.json", e);
        }
    }

    private static Path configFile(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("luminary").resolve("config.json");
    }

    private static Path lightsFile(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("luminary").resolve("lights.json");
    }

    private static JsonObject writeFalloff(LuminaryLight.FalloffProfile fp) {
        JsonObject falloff = new JsonObject();
        falloff.addProperty("mode", fp.getMode().name());
        falloff.addProperty("durationTicks", fp.getDurationTicks());
        falloff.addProperty("targetBrightness", fp.getTargetBrightness());
        falloff.addProperty("amplitude", fp.getAmplitude());
        falloff.addProperty("periodTicks", fp.getPeriodTicks());
        falloff.addProperty("waveformType", fp.getWaveformType().name());
        falloff.addProperty("phaseOffset", fp.getPhaseOffset());
        falloff.addProperty("easeCurve", fp.getEaseCurve().name());
        return falloff;
    }

    private static LuminaryLight.FalloffProfile readFalloff(JsonObject fo) {
        LuminaryLight.FalloffProfile fp = new LuminaryLight.FalloffProfile(
                LuminaryLight.FalloffProfile.Mode.valueOf(fo.get("mode").getAsString()),
                fo.get("durationTicks").getAsInt(),
                fo.get("targetBrightness").getAsFloat(),
                fo.get("amplitude").getAsFloat(),
                fo.get("periodTicks").getAsInt());
        if (fo.has("waveformType")) fp.setWaveformType(
                LuminaryLight.FalloffProfile.WaveformType.valueOf(fo.get("waveformType").getAsString()));
        if (fo.has("phaseOffset")) fp.setPhaseOffset(fo.get("phaseOffset").getAsFloat());
        if (fo.has("easeCurve")) fp.setEaseCurve(
                LuminaryLight.FalloffProfile.EaseCurve.valueOf(fo.get("easeCurve").getAsString()));
        return fp;
    }

    /**
     * One light as JSON, keyed by field name, with enums saved by name. The persistent flag is
     * written but not acted on here. Runtime state such as tracking, a playing timeline or a timed
     * move is not saved. The dimension goes in as its full id, {@code "dimension": "minecraft:the_nether"};
     * older builds ignore the key.
     */
    public static JsonObject serialize(LuminaryLight l) {
        JsonObject obj = new JsonObject();
        obj.addProperty("id", l.getId().toString());
        obj.addProperty("name", l.getName());
        obj.addProperty("x", l.getPosition().x);
        obj.addProperty("y", l.getPosition().y);
        obj.addProperty("z", l.getPosition().z);
        obj.addProperty("dimension", net.luminary.util.Dimensions.id(l.getDimension()));
        obj.addProperty("type", l.getType().name());
        obj.addProperty("r", l.getR());
        obj.addProperty("g", l.getG());
        obj.addProperty("b", l.getB());
        obj.addProperty("brightness", l.getBrightness());
        obj.addProperty("radius", l.getRadius());
        obj.addProperty("group", l.getGroup());
        obj.addProperty("persistent", l.isPersistent());

        LuminaryLight.FalloffProfile fp = l.getFalloff();
        JsonObject falloff = new JsonObject();
        falloff.addProperty("mode", fp.getMode().name());
        falloff.addProperty("durationTicks", fp.getDurationTicks());
        falloff.addProperty("targetBrightness", fp.getTargetBrightness());
        falloff.addProperty("amplitude", fp.getAmplitude());
        falloff.addProperty("periodTicks", fp.getPeriodTicks());
        falloff.addProperty("waveformType", fp.getWaveformType().name());
        falloff.addProperty("phaseOffset", fp.getPhaseOffset());
        falloff.addProperty("easeCurve", fp.getEaseCurve().name());
        obj.add("falloff", falloff);

        if (l.getAnimSequence() != null) {
            LuminaryLight.AnimSequence seq = l.getAnimSequence();
            JsonObject seqObj = new JsonObject();
            seqObj.addProperty("loop", seq.loop);
            seqObj.addProperty("durationTicks", seq.durationTicks);
            JsonArray kfArr = new JsonArray();
            for (LuminaryLight.AnimKeyframe kf : seq.keyframes) {
                JsonObject kfObj = new JsonObject();
                kfObj.addProperty("tickOffset", kf.tickOffset);
                kfObj.addProperty("brightness", kf.brightness);
                kfObj.addProperty("r", kf.r); kfObj.addProperty("g", kf.g); kfObj.addProperty("b", kf.b);
                kfObj.addProperty("ease", kf.ease.name());
                if (kf.hasPos()) {
                    kfObj.addProperty("posX", kf.posX); kfObj.addProperty("posY", kf.posY); kfObj.addProperty("posZ", kf.posZ);
                }
                if (kf.hasDir()) {
                    kfObj.addProperty("dirX", kf.dirX); kfObj.addProperty("dirY", kf.dirY); kfObj.addProperty("dirZ", kf.dirZ);
                }
                kfArr.add(kfObj);
            }
            seqObj.add("keyframes", kfArr);
            obj.add("animSequence", seqObj);
        }

        JsonArray scenes = new JsonArray();
        for (UUID sid : l.getSceneIds()) scenes.add(sid.toString());
        obj.add("sceneIds", scenes);

        obj.addProperty("dirX", l.getDirection().x);
        obj.addProperty("dirY", l.getDirection().y);
        obj.addProperty("dirZ", l.getDirection().z);
        obj.addProperty("angle", l.getAngle());
        obj.addProperty("hardness", l.getHardness());
        obj.addProperty("falloffMethod", l.getFalloffMethod().name());
        obj.addProperty("falloffExponent", l.getFalloffExponent());
        obj.addProperty("seedSpread", l.getSeedSpread());
        obj.addProperty("innerAngle", l.getInnerAngle());
        obj.addProperty("surfaceMul", l.getSurfaceMul());
        obj.addProperty("brightR", l.getBrightR());
        obj.addProperty("brightG", l.getBrightG());
        obj.addProperty("brightB", l.getBrightB());
        obj.addProperty("fogMul", l.getFogMul());
        obj.addProperty("absoluteMul", l.getAbsoluteMul());
        obj.addProperty("width",  l.getWidth());
        obj.addProperty("height", l.getHeight());
        obj.addProperty("roll",   l.getRoll());
        obj.addProperty("locked", l.isLocked());
        obj.addProperty("notes",  l.getNotes());
        if (l.getLinkedLightId() != null) obj.addProperty("linkedLightId", l.getLinkedLightId().toString());
        obj.addProperty("cameraRelative", l.isCameraRelative());
        obj.addProperty("blockShadows", l.isBlockShadows());
        obj.addProperty("shadowMode", l.getShadowMode().name());
        obj.addProperty("shadowBlockRange", l.getShadowBlockRange());
        obj.addProperty("glassTint", l.getGlassTint());
        obj.addProperty("goboIndex", l.getGoboIndex());
        obj.addProperty("goboName", l.getGoboName());
        l.getFx().addTo(obj);
        if (!l.getTags().isEmpty()) {
            JsonObject tags = new JsonObject();
            for (java.util.Map.Entry<String, String> e : l.getTags().entrySet()) tags.addProperty(e.getKey(), e.getValue());
            obj.add("tags", tags);
        }
        if (l.hasParkedAnimation() || l.hasRememberedBrightness()) {
            JsonObject parked = new JsonObject();
            parked.addProperty("sequencePlaying", l.isPausedSequencePlaying());
            if (l.getPausedFalloff() != null) parked.add("falloff", writeFalloff(l.getPausedFalloff()));
            // A scene that is off must come back to the right level after a restart.
            if (l.hasRememberedBrightness()) parked.addProperty("rememberedBrightness", l.getRememberedBrightness());
            obj.add("parkedAnimation", parked);
        }
        if (l.hasOwnLook()) {
            // The light's own level and colour under a playing or parked timeline.
            JsonObject own = new JsonObject();
            float[] c = l.getOwnColor();
            own.addProperty("brightness", l.getOwnBrightness());
            own.addProperty("r", c[0]);
            own.addProperty("g", c[1]);
            own.addProperty("b", c[2]);
            obj.add("ownLook", own);
        }

        if (l.getAttachedEntityId() != null) {
            JsonObject att = new JsonObject();
            att.addProperty("entityId", l.getAttachedEntityId().toString());
            att.addProperty("offX", l.getAttachOffset().x);
            att.addProperty("offY", l.getAttachOffset().y);
            att.addProperty("offZ", l.getAttachOffset().z);
            att.addProperty("local", l.isAttachLocalOffset());
            att.addProperty("rot", l.getAttachRot().name());
            att.addProperty("yawOff", l.getAttachYawOff());
            att.addProperty("pitchOff", l.getAttachPitchOff());
            if (l.getAttachRelDir() != null) {
                att.addProperty("relX", l.getAttachRelDir().x);
                att.addProperty("relY", l.getAttachRelDir().y);
                att.addProperty("relZ", l.getAttachRelDir().z);
            }
            obj.add("attach", att);
        }

        return obj;
    }

    /** Lights read with a group named none or -, words for no group, gathered while a world or an import
     *  is read (see {@link #beginNoGroupNotes}), so the log names each such group once. */
    private static final class NoGroupNotes {
        int depth;
        /** The first spelling seen, by the name in lower case: none, None and NONE are one group. */
        final Map<String, String> spelling = new LinkedHashMap<>();
        /** By group, each light's id and the first name read for it. A scene's stored look keeps the
         *  name the light had when the look was taken, and lights.json is read before the scenes, so
         *  the light's current name is the one kept. */
        final Map<String, Map<UUID, String>> lights = new LinkedHashMap<>();
    }

    private static final ThreadLocal<NoGroupNotes> NO_GROUP_NOTES = new ThreadLocal<>();

    /** The most light names one log line lists; the rest are given as a count. */
    private static final int NO_GROUP_NAMES = 10;

    /**
     * Starts gathering, on this thread, the lights read with a group named none or -, which an earlier
     * build could make. Until the matching {@link #endNoGroupNotes}, called in a finally, each such
     * group gets one log line however many lights, and scenes' stored looks of them, name it. Calls
     * nest, and the outermost end logs.
     */
    public static void beginNoGroupNotes() {
        NoGroupNotes notes = NO_GROUP_NOTES.get();
        if (notes == null) NO_GROUP_NOTES.set(notes = new NoGroupNotes());
        notes.depth++;
    }

    /** Ends what {@link #beginNoGroupNotes} started and logs one line for each group gathered. */
    public static void endNoGroupNotes() {
        NoGroupNotes notes = NO_GROUP_NOTES.get();
        if (notes == null || --notes.depth > 0) return;
        NO_GROUP_NOTES.remove();
        for (Map.Entry<String, Map<UUID, String>> e : notes.lights.entrySet()) {
            logNoGroup(notes.spelling.get(e.getKey()), e.getValue().values());
        }
    }

    /** A light read with a group named none or -, a word for no group: gathered, or logged now when
     *  nothing gathers. */
    private static void noteNoGroup(String group, UUID id, String light) {
        NoGroupNotes notes = NO_GROUP_NOTES.get();
        if (notes == null) {
            logNoGroup(group, List.of(light));
            return;
        }
        String key = group.toLowerCase(Locale.ROOT);
        notes.spelling.putIfAbsent(key, group);
        notes.lights.computeIfAbsent(key, k -> new LinkedHashMap<>()).putIfAbsent(id, light);
    }

    private static void logNoGroup(String group, Collection<String> lights) {
        if (lights.size() == 1) {
            LuminaryMod.LOGGER.info("Luminary: light '{}' was in a group named '{}', which now means no group",
                    lights.iterator().next(), group);
            return;
        }
        StringJoiner names = new StringJoiner(", ");
        int shown = 0;
        for (String light : lights) {
            if (shown++ == NO_GROUP_NAMES) break;
            names.add("'" + light + "'");
        }
        String more = lights.size() > NO_GROUP_NAMES ? " and " + (lights.size() - NO_GROUP_NAMES) + " more" : "";
        LuminaryMod.LOGGER.info("Luminary: {} lights were in a group named '{}', which now means no group: {}{}",
                lights.size(), group, names, more);
    }

    /**
     * A new, unregistered light from what {@link #serialize} wrote. Fields that older versions did not
     * write keep their defaults, and a fade saved part way through is landed at its target. Throws
     * on a missing required field or an unknown enum name, so callers skip that light. A light with
     * no dimension, as older builds saved every light, is in the overworld; so is one whose dimension
     * is not a valid id, with a WARN. A valid id this server has no level for is kept as it is.
     */
    public static LuminaryLight deserialize(JsonObject obj) {
        UUID id = UUID.fromString(obj.get("id").getAsString());
        String name = obj.get("name").getAsString();
        double x = obj.get("x").getAsDouble();
        double y = obj.get("y").getAsDouble();
        double z = obj.get("z").getAsDouble();

        LuminaryLight l = new LuminaryLight(id, name, new Vec3(x, y, z));
        if (obj.has("dimension") && !obj.get("dimension").isJsonNull()) {
            JsonElement dim = obj.get("dimension");
            // Only text is an id: a number or true would otherwise read as minecraft:0 or minecraft:true.
            boolean text = dim.isJsonPrimitive() && dim.getAsJsonPrimitive().isString();
            String given = dim.isJsonPrimitive() ? dim.getAsString() : dim.toString();
            net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> key =
                    text ? net.luminary.util.Dimensions.parse(given) : null;
            if (key != null) {
                l.setDimension(key);
            } else {
                LuminaryMod.LOGGER.warn("Luminary: light '{}' names the dimension '{}', which is not a valid id, so it goes to the overworld",
                        name, given);
            }
        }
        l.setType(LuminaryLight.Type.valueOf(obj.get("type").getAsString()));
        l.setColor(obj.get("r").getAsFloat(), obj.get("g").getAsFloat(), obj.get("b").getAsFloat());
        l.setBrightness(obj.get("brightness").getAsFloat());
        l.setRadius(obj.get("radius").getAsFloat());

        String group = obj.has("group") && !obj.get("group").isJsonNull()
                ? obj.get("group").getAsString() : null;
        // A file from an older build can hold a group called "none" or "-". Both words are read as no
        // group, so the light loads with none. Noted at the end, once the light has been read.
        String noGroup = LightNames.meansNoGroup(group) ? group : null;
        if (noGroup != null) group = null;
        l.setGroup(group);
        l.setPersistent(obj.get("persistent").getAsBoolean());

        if (obj.has("falloff")) {
            JsonObject fo = obj.getAsJsonObject("falloff");
            LuminaryLight.FalloffProfile fp = new LuminaryLight.FalloffProfile(
                    LuminaryLight.FalloffProfile.Mode.valueOf(fo.get("mode").getAsString()),
                    fo.get("durationTicks").getAsInt(),
                    fo.get("targetBrightness").getAsFloat(),
                    fo.get("amplitude").getAsFloat(),
                    fo.get("periodTicks").getAsInt()
            );
            if (fo.has("waveformType")) fp.setWaveformType(
                    LuminaryLight.FalloffProfile.WaveformType.valueOf(fo.get("waveformType").getAsString()));
            if (fo.has("phaseOffset"))  fp.setPhaseOffset(fo.get("phaseOffset").getAsFloat());
            if (fo.has("easeCurve"))    fp.setEaseCurve(
                    LuminaryLight.FalloffProfile.EaseCurve.valueOf(fo.get("easeCurve").getAsString()));
            l.setFalloff(fp);
        }

        if (obj.has("animSequence")) {
            JsonObject seqObj = obj.getAsJsonObject("animSequence");
            LuminaryLight.AnimSequence seq = new LuminaryLight.AnimSequence(
                    seqObj.has("loop") && seqObj.get("loop").getAsBoolean());
            // 0..12000, as the timeline command and window allow, so a hand-edited or imported file
            // can't give the timeline ruler a range it never finishes drawing.
            if (seqObj.has("durationTicks")) seq.durationTicks = Math.max(0, Math.min(12_000, seqObj.get("durationTicks").getAsInt()));
            if (seqObj.has("keyframes")) {
                for (JsonElement el : seqObj.getAsJsonArray("keyframes")) {
                    JsonObject kfObj = el.getAsJsonObject();
                    LuminaryLight.FalloffProfile.EaseCurve ease = LuminaryLight.FalloffProfile.EaseCurve.LINEAR;
                    if (kfObj.has("ease")) ease = LuminaryLight.FalloffProfile.EaseCurve.valueOf(kfObj.get("ease").getAsString());
                    LuminaryLight.AnimKeyframe kf = new LuminaryLight.AnimKeyframe(
                            Math.max(0, Math.min(12_000, kfObj.get("tickOffset").getAsInt())),
                            kfObj.get("brightness").getAsFloat(),
                            kfObj.has("r") ? kfObj.get("r").getAsFloat() : 1f,
                            kfObj.has("g") ? kfObj.get("g").getAsFloat() : 1f,
                            kfObj.has("b") ? kfObj.get("b").getAsFloat() : 1f,
                            ease);
                    if (kfObj.has("posX")) {
                        kf.posX = kfObj.get("posX").getAsFloat();
                        kf.posY = kfObj.get("posY").getAsFloat();
                        kf.posZ = kfObj.get("posZ").getAsFloat();
                    }
                    if (kfObj.has("dirX")) {
                        kf.dirX = kfObj.get("dirX").getAsFloat();
                        kf.dirY = kfObj.get("dirY").getAsFloat();
                        kf.dirZ = kfObj.get("dirZ").getAsFloat();
                    }
                    seq.keyframes.add(kf);
                }
            }
            l.setAnimSequence(seq);
        }

        if (obj.has("sceneIds")) {
            for (JsonElement el : obj.getAsJsonArray("sceneIds")) {
                l.getSceneIds().add(UUID.fromString(el.getAsString()));
            }
        }

        if (obj.has("dirX")) {
            l.setDirection(new Vec3(
                    obj.get("dirX").getAsDouble(),
                    obj.get("dirY").getAsDouble(),
                    obj.get("dirZ").getAsDouble()));
        }
        if (obj.has("angle")) l.setAngle(obj.get("angle").getAsFloat());
        if (obj.has("hardness")) l.setHardness(obj.get("hardness").getAsFloat());
        if (obj.has("falloffMethod")) l.setFalloffMethod(
                LuminaryLight.FalloffMethod.valueOf(obj.get("falloffMethod").getAsString()));
        if (obj.has("falloffExponent")) l.setFalloffExponent(obj.get("falloffExponent").getAsFloat());
        if (obj.has("seedSpread"))  l.setSeedSpread(obj.get("seedSpread").getAsFloat());
        if (obj.has("innerAngle"))     l.setInnerAngle(obj.get("innerAngle").getAsFloat());
        if (obj.has("surfaceMul"))         l.setSurfaceMul(obj.get("surfaceMul").getAsFloat());
        else if (obj.has("volMultiplier")) l.setSurfaceMul(obj.get("volMultiplier").getAsFloat());
        if (obj.has("brightR"))    l.setBrightR(obj.get("brightR").getAsFloat());
        if (obj.has("brightG"))    l.setBrightG(obj.get("brightG").getAsFloat());
        if (obj.has("brightB"))    l.setBrightB(obj.get("brightB").getAsFloat());
        if (obj.has("fogMul"))             l.setFogMul(obj.get("fogMul").getAsFloat());
        else if (obj.has("shadowOnly") && obj.get("shadowOnly").getAsBoolean()) {
            // An older file's shadowOnly flag is read as fog light with nothing on surfaces.
            l.setFogMul(1f);
            l.setSurfaceMul(0f);
        }
        if (obj.has("absoluteMul")) l.setAbsoluteMul(obj.get("absoluteMul").getAsFloat());
        if (obj.has("width"))     l.setWidth(obj.get("width").getAsFloat());
        if (obj.has("height"))    l.setHeight(obj.get("height").getAsFloat());
        if (obj.has("roll"))      l.setRoll(obj.get("roll").getAsFloat());
        if (obj.has("locked"))    l.setLocked(obj.get("locked").getAsBoolean());
        if (obj.has("notes"))        l.setNotes(obj.get("notes").getAsString());
        if (obj.has("linkedLightId"))    l.setLinkedLightId(UUID.fromString(obj.get("linkedLightId").getAsString()));
        if (obj.has("cameraRelative"))   l.setCameraRelative(obj.get("cameraRelative").getAsBoolean());
        if (obj.has("blockShadows"))     l.setBlockShadows(obj.get("blockShadows").getAsBoolean());
        if (obj.has("shadowMode"))       l.setShadowMode(LuminaryLight.ShadowMode.valueOf(obj.get("shadowMode").getAsString()));
        if (obj.has("shadowBlockRange")) l.setShadowBlockRange(obj.get("shadowBlockRange").getAsFloat());
        if (obj.has("glassTint"))        l.setGlassTint(obj.get("glassTint").getAsFloat());   // older files have none: stays 1
        if (obj.has("goboIndex"))      l.setGoboIndex(obj.get("goboIndex").getAsInt());
        if (obj.has("goboName"))         l.setGoboName(obj.get("goboName").getAsString());
        l.setFx(LightFx.readFrom(obj));
        if (obj.has("tags") && obj.get("tags").isJsonObject()) {
            for (java.util.Map.Entry<String, JsonElement> e : obj.getAsJsonObject("tags").entrySet()) {
                if (e.getValue().isJsonPrimitive()) l.setTag(e.getKey(), e.getValue().getAsString());
            }
        }
        if (obj.has("parkedAnimation") && obj.get("parkedAnimation").isJsonObject()) {
            JsonObject parked = obj.getAsJsonObject("parkedAnimation");
            if (parked.has("sequencePlaying")) l.setPausedSequencePlaying(parked.get("sequencePlaying").getAsBoolean());
            if (parked.has("falloff") && parked.get("falloff").isJsonObject()) l.setPausedFalloff(readFalloff(parked.getAsJsonObject("falloff")));
            if (parked.has("rememberedBrightness")) l.setRememberedBrightness(parked.get("rememberedBrightness").getAsFloat());
        }
        if (obj.has("ownLook") && obj.get("ownLook").isJsonObject()) {
            JsonObject own = obj.getAsJsonObject("ownLook");
            if (own.has("brightness") && own.has("r") && own.has("g") && own.has("b")) {
                l.setOwnLook(own.get("brightness").getAsFloat(), own.get("r").getAsFloat(),
                        own.get("g").getAsFloat(), own.get("b").getAsFloat());
            }
        }
        l.settleLoadedOwnLook();   // a timeline that was playing is stopped after a load

        if (obj.has("attach")) {
            JsonObject att = obj.getAsJsonObject("attach");
            l.startAttach(UUID.fromString(att.get("entityId").getAsString()));
            l.setAttachOffset(new Vec3(
                    att.get("offX").getAsDouble(),
                    att.get("offY").getAsDouble(),
                    att.get("offZ").getAsDouble()));
            l.setAttachLocalOffset(att.has("local") && att.get("local").getAsBoolean());
            if (att.has("rot")) l.setAttachRot(LuminaryLight.AttachRot.valueOf(att.get("rot").getAsString()));
            if (att.has("yawOff")) l.setAttachAngleOffsets(
                    att.get("yawOff").getAsFloat(), att.get("pitchOff").getAsFloat());
            if (att.has("relX")) l.setAttachRelDir(new Vec3(
                    att.get("relX").getAsDouble(),
                    att.get("relY").getAsDouble(),
                    att.get("relZ").getAsDouble()));
        }

        l.landSavedFade();   // after the parked block, so a fade back up can resume what it parked
        if (noGroup != null) noteNoGroup(noGroup, l.getId(), l.getName());
        return l;
    }
}
