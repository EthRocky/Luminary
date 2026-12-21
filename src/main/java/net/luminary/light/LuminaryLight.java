package net.luminary.light;

import java.util.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.phys.Vec3;

/**
 * One scenic light: where it is, how it looks, how it animates and what it is rigged to.
 * <p>
 * The server holds the real lights in {@link LightManager}, saves the persistent ones to
 * {@code world/luminary/lights.json} through {@link LightSerializer}, and ticks their animations in
 * {@link LightFalloffHandler}. Each client keeps its own copies, decoded from the sync packets by
 * {@link #read}, and renders from them. A light belongs to one level ({@link #getDimension}), and a
 * client holds only the lights of the level its player is in.
 * <p>
 * Setters change this object only. On the server, follow a change with
 * {@link LightManager#markUpdated}, which syncs the light to the clients in its level and marks it
 * for saving.
 * Not thread-safe: change server lights on the server thread and client copies on the client thread.
 * Fields marked {@code transient} are runtime state that is never saved; the few that clients need
 * still go over the wire in {@link #write}.
 * <p>
 * Setters never check {@link #isLocked}; commands, packet handlers and the API do. On the client,
 * {@code LightAim} sets the render position ({@link #getRenderPosition}) each frame for a light
 * that rides an entity, and the render direction ({@link #getRenderDirection}) for every light:
 * the rig's or the tracked entity's aim, or an ease towards the synced direction. The renderers
 * read those two, not {@link #getPosition} and {@link #getDirection}, which are the synced values
 * and what the two fall back to. A camera-relative light's position is an offset from each
 * player's camera.
 */
public class LuminaryLight {

    /** The light's shape. Saved by name and sent by ordinal, so constants must not be renamed or reordered. */
    public enum Type {
        /** Shines every way out to {@link LuminaryLight#getRadius() radius}. */
        POINT,
        /**
         * A rectangular panel ({@link LuminaryLight#getWidth() width} by
         * {@link LuminaryLight#getHeight() height}, turned by {@link LuminaryLight#getRoll() roll})
         * shining a parallel beam along {@link LuminaryLight#getDirection() direction}.
         */
        AREA,
        /**
         * A spotlight: a cone along {@link LuminaryLight#getDirection() direction} with the half angle
         * {@link LuminaryLight#getAngle() angle}. The API calls it SPOT; the editor and commands call
         * it directional.
         */
        DIRECTIONAL
    }

    /** Where the falloff curve and seed spread come from. Saved by name and sent by ordinal. */
    public enum FalloffMethod {
        /**
         * {@link LuminaryLight#getHardness() Hardness} alone sets both: exponent
         * {@code 0.5 + 2.5 * hardness} and seed spread {@code 2 * (1 - hardness)} blocks.
         */
        RECOMMENDED,
        /**
         * {@link LuminaryLight#getFalloffExponent()} and {@link LuminaryLight#getSeedSpread()} are used
         * as set; hardness has no effect on the lighting.
         */
        CUSTOM
    }

    /**
     * What a light casts shadows from: ENTITIES and BLOCKS each cast from one kind of occluder, BOTH
     * from both. NONE casts none and skips the block scan, so a light without shadows never pays for it.
     * Saved by name and sent by ordinal.
     */
    public enum ShadowMode {/** No shadows, and no block scan. */ NONE,/** Shadows from entities only. */ ENTITIES,/** Shadows from blocks only. */ BLOCKS,/** Shadows from entities and blocks. */ BOTH }

    /**
     * A light's brightness animation and the style it plays with. {@link Mode} says what is running;
     * waveform, phase and ease belong to the light rather than to one animation. The methods on
     * {@link LuminaryLight} that start a flicker, pulse or fade, stop one, or park one carry them
     * across to the new profile, so they change only when something sets them: the setwaveform,
     * setphase and setease commands, {@code light animate brightness} with an ease word, the API, or
     * the editor's animation packet, which sends its own. A flicker or pulse parked while the light
     * is dark keeps its own copy of them, and whatever one of those setters sets goes to that copy
     * too, through {@link LuminaryLight#setStyle} or
     * {@link LuminaryLight#startFade(float, int, FalloffProfile.EaseCurve)}, so it comes back with
     * what was set last. Nothing copies the idle profile's style onto it when it resumes, so a
     * light parked by an older version keeps its parked style for any part not set since.
     * Ticked on the server by {@link LightFalloffHandler}, 20 ticks a second. Mutable: on a live light,
     * change it on the server thread and follow with {@link LightManager#markUpdated}.
     */
    public static class FalloffProfile {
        /** What is driving the brightness. Saved by name and sent by ordinal. */
        public enum Mode {
            /** Nothing; the brightness stays where it is set. */
            NONE,
            /**
             * A fade in flight from the brightness it started at to {@code targetBrightness} over
             * {@code durationTicks}, shaped by the ease. It goes back to NONE when it lands.
             */
            TRIGGERED,
            /** A random level within {@code amplitude} of the base every tick. */
            FLICKER,
            /**
             * The waveform, one cycle every {@code periodTicks}, swinging {@code amplitude} either side
             * of the base.
             */
            PULSE
        }
        /** The shape of one PULSE cycle. RANDOM_STEP picks a new random level every tick. */
        public enum WaveformType {/** A smooth sine wave. */ SINE,/** The top of the swing for the first half of the cycle, the bottom for the second. */ SQUARE,/** A steady climb from the bottom of the swing to the top, then a drop straight back. */ SAWTOOTH,/** A steady climb from the bottom to the top over the first half of the cycle, and back down over the second. */ TRIANGLE,/** A new random level within the swing every tick, whatever the period. */ RANDOM_STEP }
        /** How a fade, a timed aim swing or a stretch between timeline keys speeds up and slows down. */
        public enum EaseCurve {/** A steady rate from start to end. */ LINEAR,/** Starts slowly and speeds up. */ EASE_IN,/** Starts quickly and slows to a stop. */ EASE_OUT,/** Slow at both ends, quickest in the middle. */ EASE_IN_OUT }

        // The setters below store what they are given unless noted.
        /** What is running; see {@link Mode}. */
        private Mode mode;
        /** Fade length in ticks. */
        private int durationTicks;
        /**
         * TRIGGERED: the level the fade ends at, any number. FLICKER and PULSE: the base level they swing
         * around, never crossing 0; below 0 an absorber's level, and 0 means a base of 1.
         */
        private float targetBrightness;
        /**
         * How far FLICKER and PULSE swing either side of the base, in brightness units; default 0.2,
         * commands accept 0 to 2. The animated brightness never goes below 0.
         */
        private float amplitude;
        /** PULSE cycle length in ticks, default 40; below 1 plays as 1. */
        private int periodTicks;
        /** Never null: the getter and setter turn null into SINE. */
        private WaveformType waveformType = WaveformType.SINE;
        /**
         * Shifts a PULSE along its cycle, as a fraction of a period: 0..1, clamped by the setter. Lets
         * lights pulse out of step.
         */
        private float phaseOffset = 0f;
        /** The ease fades use. Never null: the getter and setter turn null into LINEAR. */
        private EaseCurve easeCurve = EaseCurve.LINEAR;

        /** Idle: NONE, amplitude 0.2, a 40 tick period, SINE, phase 0 and LINEAR. */
        public FalloffProfile() {
            this.mode = Mode.NONE;
            this.durationTicks = 0;
            this.targetBrightness = 0f;
            this.amplitude = 0.2f;
            this.periodTicks = 40;
        }

        /**
         * Stores the values as given, with SINE, phase 0 and LINEAR. To start a flicker or pulse on a
         * light with its own waveform, phase and ease, use {@link LuminaryLight#startFlicker} or
         * {@link LuminaryLight#startPulse} instead.
         */
        public FalloffProfile(Mode mode, int durationTicks, float targetBrightness, float amplitude, int periodTicks) {
            this.mode = mode;
            this.durationTicks = durationTicks;
            this.targetBrightness = targetBrightness;
            this.amplitude = amplitude;
            this.periodTicks = periodTicks;
        }

        /** What is driving the brightness. */
        public Mode getMode() { return mode; }
        /** Stores the mode only. The start and stop methods on {@link LuminaryLight} set up the rest. */
        public void setMode(Mode m) { this.mode = m; }
        /** Fade length in ticks; only TRIGGERED uses it. */
        public int getDurationTicks() { return durationTicks; }
        /** Fade length in ticks, stored as given. */
        public void setDurationTicks(int v) { this.durationTicks = v; }
        /** Where a fade ends, or the base a FLICKER or PULSE swings around (0 plays as 1). */
        public float getTargetBrightness() { return targetBrightness; }
        /** Any number, stored as given; below 0 is an absorber's level. Not a number or infinity is
         *  ignored, as it would play as a broken light and go to the save file as non-standard JSON. */
        public void setTargetBrightness(float v) { if (Float.isFinite(v)) this.targetBrightness = v; }
        /** How far FLICKER and PULSE swing either side of the base, in brightness units. */
        public float getAmplitude() { return amplitude; }
        /** Brightness units, stored as given; commands accept 0 to 2. Not a number or infinity is
         *  ignored. */
        public void setAmplitude(float v) { if (Float.isFinite(v)) this.amplitude = v; }
        /** PULSE cycle length in ticks; below 1 plays as 1. */
        public int getPeriodTicks() { return periodTicks; }
        /** PULSE cycle length in ticks, stored as given. */
        public void setPeriodTicks(int v) { this.periodTicks = v; }
        /** The shape of a PULSE cycle; never null. */
        public WaveformType getWaveformType() { return waveformType != null ? waveformType : WaveformType.SINE; }
        /** Null means SINE. This profile only; {@link LuminaryLight#setStyle} sets a parked one too. */
        public void setWaveformType(WaveformType v) { this.waveformType = v != null ? v : WaveformType.SINE; }
        /** How far a PULSE is shifted along its cycle, as a fraction of a period, 0..1. */
        public float getPhaseOffset() { return phaseOffset; }
        /** Fraction of a period, clamped to 0..1; not a number or infinity is ignored. This profile
         *  only, as {@link #setWaveformType}. */
        public void setPhaseOffset(float v) { if (Float.isFinite(v)) this.phaseOffset = Math.max(0f, Math.min(1f, v)); }
        /** The ease fades use; never null. */
        public EaseCurve getEaseCurve() { return easeCurve != null ? easeCurve : EaseCurve.LINEAR; }
        /** Null means LINEAR. This profile only, as {@link #setWaveformType}. */
        public void setEaseCurve(EaseCurve v) { this.easeCurve = v != null ? v : EaseCurve.LINEAR; }

        /**
         * Part of the light's wire shape ({@link LuminaryLight#write}); a change here must bump
         * {@code LuminaryProtocol.VERSION}.
         */
        public static void write(FalloffProfile p, RegistryFriendlyByteBuf buf) {
            buf.writeInt(p.mode.ordinal());
            buf.writeInt(p.durationTicks);
            buf.writeFloat(p.targetBrightness);
            buf.writeFloat(p.amplitude);
            buf.writeInt(p.periodTicks);
            buf.writeInt(p.getWaveformType().ordinal());
            buf.writeFloat(p.phaseOffset);
            buf.writeInt(p.getEaseCurve().ordinal());
        }

        /**
         * Reads what {@link #write} wrote. An ordinal out of range throws
         * {@link net.luminary.network.LuminaryProtocol.BadPayload}; numbers are taken as sent.
         */
        public static FalloffProfile read(RegistryFriendlyByteBuf buf) {
            Mode mode = net.luminary.network.LuminaryProtocol.readEnum(buf, Mode.class);
            int duration = buf.readInt();
            float target = buf.readFloat();
            float amplitude = buf.readFloat();
            int period = buf.readInt();
            FalloffProfile fp = new FalloffProfile(mode, duration, target, amplitude, period);
            fp.waveformType = net.luminary.network.LuminaryProtocol.readEnum(buf, WaveformType.class);
            fp.phaseOffset = buf.readFloat();
            fp.easeCurve = net.luminary.network.LuminaryProtocol.readEnum(buf, EaseCurve.class);
            return fp;
        }
    }

    /**
     * One key on a light's timeline. The fields are public and nothing here checks them; the Timeline
     * window and the timeline commands keep ticks to 0..12000.
     */
    public static class AnimKeyframe {
        /** Ticks from the start of the timeline. */
        public int   tickOffset;
        /** The light's brightness at this key, any number. */
        public float brightness;
        /** The light's colour at this key, each channel 0..1. */
        public float r, g, b;
        /**
         * Shapes playback over the stretch from this key to the next one. Never null when built through
         * the constructor, which turns null into LINEAR.
         */
        public FalloffProfile.EaseCurve ease;

        /**
         * World position in blocks at this key, or NaN when this key leaves the position alone. The
         * position track only plays once two or more keys carry one.
         */
        public float posX = Float.NaN, posY = Float.NaN, posZ = Float.NaN;
        /** Aim at this key, normalised on playback, or NaN when this key leaves the aim alone. Same two-key rule. */
        public float dirX = Float.NaN, dirY = Float.NaN, dirZ = Float.NaN;

        /** True when this key carries a position; only {@code posX} is checked. */
        public boolean hasPos() { return !Float.isNaN(posX); }
        /** True when this key carries an aim; only {@code dirX} is checked. */
        public boolean hasDir() { return !Float.isNaN(dirX); }

        /** A key with no position or aim; a null ease becomes LINEAR. */
        public AnimKeyframe(int tickOffset, float brightness, float r, float g, float b, FalloffProfile.EaseCurve ease) {
            this.tickOffset = tickOffset;
            this.brightness = brightness;
            this.r = r; this.g = g; this.b = b;
            this.ease = ease != null ? ease : FalloffProfile.EaseCurve.LINEAR;
        }
    }

    /**
     * A light's keyframe timeline: brightness and colour at every key, plus optional position and aim
     * tracks. Played on the server by {@link LightFalloffHandler}, one tick per server tick; while it
     * plays it takes over from a flicker or pulse. Whether it is playing, and where, is kept on the
     * light, not here. Saved with the light.
     */
    public static class AnimSequence {
        /** Start again from tick 0 after the end; otherwise playback stops there. */
        public boolean loop;
        /**
         * Length in ticks; 0 ends the timeline at its last key. The Timeline window and commands
         * accept 0 to 12000.
         */
        public int durationTicks = 0;
        /** The keys, in any order; {@link #getSorted()} gives them by tick. */
        public final List<AnimKeyframe> keyframes = new ArrayList<>();

        /** An empty timeline with no keys and a length of 0, so it would end at its last key. */
        public AnimSequence(boolean loop) { this.loop = loop; }

        /** The length in ticks: {@link #durationTicks} when above 0, else the last key's tick (0 with no keys). */
        public int getTotalTicks() {
            int last = keyframes.stream().mapToInt(k -> k.tickOffset).max().orElse(0);
            return durationTicks > 0 ? durationTicks : last;
        }

        /** A new list of the same key objects in tick order; {@link #keyframes} is left as it is. */
        public List<AnimKeyframe> getSorted() {
            List<AnimKeyframe> copy = new ArrayList<>(keyframes);
            copy.sort(Comparator.comparingInt(k -> k.tickOffset));
            return copy;
        }
    }

    /** Packet codec over {@link #write} and {@link #read}. */
    public static final StreamCodec<RegistryFriendlyByteBuf, LuminaryLight> PACKET_CODEC =
            StreamCodec.ofMember(LuminaryLight::write, LuminaryLight::read);

    // Saved and synced properties. Each comment gives the unit, the range and what the setter does with
    // a value out of range; a setter not mentioned stores what it is given. Commands and the editor
    // often accept a narrower range than the setter, noted where it matters.

    /** Fixed for the light's life; the key in every save file and packet. */
    private final UUID id;
    /**
     * Shown in the editor and used by commands. {@link #setName} does not check that the name is
     * free; its callers do.
     */
    private String name;
    /**
     * World position in blocks. For a camera-relative light it is an offset from each player's camera
     * instead. An attached light has it rewritten every server tick while its entity is loaded.
     */
    private Vec3 position;
    /**
     * The level the light belongs to, the overworld unless set. Only players in that level are sent
     * the light, so it shows, casts shadows and draws its flare and dust there alone. Saved, but not
     * part of the wire shape: a client's copy always holds the overworld, and a client only ever holds
     * the lights of the level it is in. An attached light takes its entity's level every tick.
     */
    private net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension =
            net.minecraft.world.level.Level.OVERWORLD;
    /**
     * Server only: the level clients were last sent this light in, or null before it was first sent.
     * {@code LuminaryPackets} compares it with {@link #dimension} to tell the players of the old level
     * to drop a light that has moved to another one.
     */
    private transient net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> announcedDimension;
    private Type type;
    /** Colour, each channel 0..1; {@link #setColor} does not clamp. */
    private float r, g, b;
    /** Intensity, default 1. Not clamped: below 0 the light takes light away (an absorber). */
    private float brightness;
    /** Reach in blocks, default 16. The setter floors it at 0; commands accept 0 to 256. */
    private float radius;
    /** The brightness animation and its style. */
    private FalloffProfile falloff;
    /** Group name, or null for none. */
    private String group;
    /** Saved to {@code lights.json} when true (the default); a light with false is gone after a restart. */
    private boolean persistent;
    /** Ids of the scenes this light belongs to. The list is live: callers add and remove ids on it directly. */
    private final List<UUID> sceneIds;
    /**
     * Aim as a unit vector: a spotlight's axis or an area panel's normal; point lights don't use it.
     * Default straight down. {@link #setDirection} normalises; a zero vector stays zero, which the
     * renderer treats as straight down.
     */
    private Vec3 direction;
    /** Spotlight cone half angle in degrees, axis to edge, default 45; the setter clamps to 1..179. */
    private float angle;
    /** 0..1 (clamped), default 0.5. Drives the falloff curve and spread under {@link FalloffMethod#RECOMMENDED}. */
    private float hardness = 0.5f;
    private FalloffMethod falloffMethod = FalloffMethod.RECOMMENDED;
    /**
     * CUSTOM falloff curve exponent, default 1.5: higher drops off sooner toward the radius. The
     * setter floors it at 0.1; commands accept 0.1 to 10.
     */
    private float falloffExponent = 1.5f;
    /**
     * CUSTOM falloff spread in blocks, default 0: the distance falloff starts this far from the light
     * and the voxel light is seeded over this distance, so the source acts larger than a point.
     * Floor 0; commands accept 0 to 32.
     */
    private float seedSpread = 0f;
    /**
     * Spotlight inner cone half angle in degrees: full strength inside it, fading out to the outer
     * cone. 0 (the default) gives a soft default edge. Floor 0; commands keep it 0 to 179 and no wider
     * than {@link #angle}.
     */
    private float innerAngle = 0f;
    /**
     * Multiplier on the light reaching surfaces and the voxel light, default 1; 0 makes a fog-only
     * light. Floor 0; commands accept 0 to 10.
     */
    private float surfaceMul = 1f;
    /** Gain on each colour channel, 1 = neutral. Floor 0; commands accept 0 to 10. */
    private float brightR = 1f, brightG = 1f, brightB = 1f;
    /** Multiplier on the light's volumetric fog, default 1, 0 = none. Floor 0; commands accept 0 to 10. */
    private float fogMul = 1f;
    /**
     * How much of the distance fade to drop, 0..1 (clamped), default 0: at 0 the light fades to
     * nothing at its radius, at 1 it stays at full strength out to the radius.
     */
    private float absoluteMul = 0.0f;
    /**
     * Soft Block Dimming: blocks in the beam dim the light softly instead of cutting it. Separate
     * from {@link #shadowMode}.
     */
    private boolean blockShadows = false;
    /** What the light casts shadows from; NONE by default, so shadows are opt-in per light. */
    private ShadowMode shadowMode = ShadowMode.NONE;
    /**
     * How far the light's shadow scan reaches, in blocks, default 20; the setter clamps to 0..64.
     * Each client caps it further by its shadow quality.
     */
    private float shadowBlockRange = 20f;
    /**
     * How strongly this light takes on the colour of stained glass it passes through: 0.01 to 3
     * (clamped), 1 = the glass's own colour. See {@link #getGlassTint()} for how 0 reads.
     */
    private float glassTint = 1f;
    /**
     * Lens flare, dust and subsurface, all off by default. Never null: the setter turns null into
     * {@link LightFx#OFF}.
     */
    private LightFx fx = LightFx.OFF;
    /** Built-in projector pattern: 0 to 3 (blinds, window, leaves, dots), or -1 for none. Not range checked here. */
    private int goboIndex = -1;
    /**
     * File name of a custom projector image (.png or .gif); "" for none. When the image is found it
     * is used in place of {@link #goboIndex}. Never null.
     */
    private String goboName = "";
    /**
     * Area panel size in blocks; 0 (the default) takes the size from the radius. Floor 0; commands
     * accept 0 to 256.
     */
    private float width = 0f;
    private float height = 0f;
    /** Area panel roll about its normal, in degrees. Not clamped; commands accept -180 to 180. */
    private float roll = 0f;
    /**
     * A locked light refuses every edit, from the editor, the gizmo, presets, commands and the API,
     * except its lock, notes and tags, and group and scene bulk changes skip it. The callers check
     * this, not the setters.
     */
    private boolean locked = false;
    /** Free production notes. Never null. */
    private String notes = "";
    /**
     * The light this one is linked to, or null. Linked lights mirror each other's edits in the
     * editor; commands change only the light they name.
     */
    private UUID linkedLightId = null;
    /**
     * When true, {@link #position} is read as an offset from each player's camera, so the light
     * moves with the view.
     */
    private boolean cameraRelative = false;
    /**
     * Addon data: free-form string tags, saved with the light and sent to clients. Keys and values are
     * clipped to 1024 characters so a runaway addon cannot bloat the sync packet. Concurrent so the
     * encoder can copy it off the server thread.
     */
    private final java.util.Map<String, String> tags = new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * Where {@link #parkAnimation} puts a running flicker or pulse, with whether the timeline was
     * playing, so a group toggle, scene deactivate or fade out can take the light dark and
     * {@link #resumeParkedAnimation} can bring it back. Saved with the light, so it survives a restart
     * while dark.
     */
    private FalloffProfile pausedFalloff = null;
    private boolean pausedSequencePlaying = false;
    /**
     * The brightness a scene deactivate or a scene/group fade out took the light from, so the
     * matching activate or fade in returns it there. Saved with the light; NaN = nothing remembered
     * (a light absorber remembers its negative level, so no negative number can mean "none").
     */
    private float rememberedBrightness = Float.NaN;
    /**
     * The light's own level and colour, held while its timeline plays over them: taken when the
     * timeline starts, put back when it is stopped or replaced, and kept while a group toggle or a
     * darken has parked it. A timeline that plays once and reaches its end keeps its last frame
     * instead. See {@link #getBase}. NaN brightness = none held. Saved and synced.
     */
    private float ownBrightness = Float.NaN;
    private float ownR, ownG, ownB;

    /** The keyframe timeline, or null for none. */
    private AnimSequence animSequence = null;

    // Runtime state from here down is never saved. Only trackedEntityNetId, attachedEntityNetId and
    // animSeqPlaying are sent to clients.

    /** Ticks left in a brightness fade, and the brightness it started from. */
    private transient int fadeRemainingTicks;
    private transient float fadeStartBrightness;
    /** The base of the flicker or pulse the fade in flight parked and carries, NaN when it carries
     *  none: the level a fade to dark should be brought back to if it is interrupted. */
    private transient float fadeParkedBase = Float.NaN;
    /** The light's steady level when the fade in flight started: the base of a flicker or pulse that
     *  was running, where an earlier fade was going, else the brightness. Unlike
     *  {@link #fadeStartBrightness} it is never a mid-wave sample. */
    private transient float fadeFromLevel;
    /** A timed move ({@link #startPositionFade}): ticks left, total ticks, start and end in blocks,
     *  and ease. */
    private transient int posFadeRemainingTicks;
    private transient int posFadeDurationTicks;
    private transient Vec3 posFadeStartPos;
    private transient Vec3 posFadeTargetPos;
    private transient FalloffProfile.EaseCurve posFadeEase;
    /** The entity this light aims at every server tick, or null. Tracking is not saved. */
    private transient UUID trackedEntityId;
    /**
     * Network id of the tracked entity, resolved on the server and sent to clients so each client can
     * aim the light at the entity's interpolated position every frame rather than in 20 Hz steps.
     * -1 = not tracking, or the entity is not loaded.
     */
    private transient int trackedEntityNetId = -1;

    // --- Entity attachment (parenting) -----------------------------------------------------------
    // The light rides an entity: position = entity position + offset, and its aim can follow the
    // entity's facing. Saved by entity UUID, so rigs survive restarts; while the entity is not loaded
    // the light stays where it was.

    /** How an attached light aims. Saved by name and sent by ordinal. */
    public enum AttachRot {
        /** The rig leaves the aim alone: it is set by hand, by a command or by entity tracking. */
        FIXED,
        /** The aim is kept in entity-local space ({@code attachRelDir}) and turns with the entity's yaw. */
        RELATIVE,
        /** The aim is the entity's look vector, yaw and pitch. */
        HEADLAMP
    }
    /** The entity the light rides, or null when not attached. */
    private UUID attachedEntityId = null;
    /** Offset from the entity's position in blocks. Never null: the setter turns null into zero. */
    private Vec3 attachOffset = Vec3.ZERO;
    /** True: the offset turns with the entity's yaw (+Z = the way it faces). False: fixed in world axes. */
    private boolean attachLocalOffset = false;
    /** Never null: the setter turns null into FIXED. */
    private AttachRot attachRot = AttachRot.FIXED;
    /** RELATIVE only: the aim in entity-local space (+Z = forward); null otherwise. */
    private Vec3 attachRelDir = null;
    /**
     * Extra aim in degrees, applied after the rig aim in RELATIVE and HEADLAMP: yaw swings the beam
     * left or right, pitch tilts it up or down. Not clamped here; commands accept yaw -180 to 180 and
     * pitch -90 to 90, and the final pitch stops just short of straight up or down.
     */
    private float attachYawOff = 0f;
    private float attachPitchOff = 0f;
    /**
     * Network id of the attached entity, sent so clients can rig the light every frame; -1 when not
     * attached or the entity is not loaded.
     */
    private transient int attachedEntityNetId = -1;
    /**
     * Client only: the smoothed or entity-tracked aim used to render this frame. Advanced once per
     * frame by {@code LightAim}; {@link #direction} stands in until then.
     */
    private transient Vec3 renderDir;
    /**
     * Client only: this frame's position for an entity-attached light, riding the entity's
     * interpolated position.
     */
    private transient Vec3 renderPos;

    /**
     * A timed aim swing ({@link #startDirectionAnim}): running flag, start and end aims, ticks left,
     * total ticks and ease.
     */
    private transient boolean dirAnimActive;
    private transient Vec3 dirAnimStart;
    private transient Vec3 dirAnimTarget;
    private transient int dirAnimTicksRemaining;
    private transient int dirAnimDuration;
    private transient FalloffProfile.EaseCurve dirAnimEase;

    /**
     * A timed cone change ({@link #startConeAnim}): running flag, start and end half angles in
     * degrees, ticks left and total ticks.
     */
    private transient boolean coneAnimActive;
    private transient float coneAnimStart;
    private transient float coneAnimTarget;
    private transient int coneAnimTicksRemaining;
    private transient int coneAnimDuration;

    /**
     * Whether the timeline is playing, and its current tick. Playing is synced but not saved, so a
     * timeline is stopped after a restart.
     */
    private transient boolean animSeqPlaying;
    private transient int animSeqTick;

    /**
     * An extra 0..1 share of a period added to the profile's phase offset; 0 unless something sets
     * it. Nothing sets it on load, so lights pulsing in step, or in a pattern set with the phase,
     * still do after a restart.
     */
    private transient float randPhaseOffset = 0f;

    /**
     * A white point light: brightness 1, radius 16 blocks, aimed straight down with a 45 degree half
     * angle, persistent, in no group or scene. Not registered anywhere: on the server, hand it to
     * {@link LightManager#addLight}.
     */
    public LuminaryLight(UUID id, String name, Vec3 position) {
        this.id = id;
        this.name = name;
        this.position = position;
        this.type = Type.POINT;
        this.r = 1f;
        this.g = 1f;
        this.b = 1f;
        this.brightness = 1f;
        this.radius = 16f;
        this.falloff = new FalloffProfile();
        this.group = null;
        this.persistent = true;
        this.sceneIds = new ArrayList<>();
        this.direction = new Vec3(0.0, -1.0, 0.0);
        this.angle = 45f;
    }

    /**
     * Writes the whole light for the sync packets, including the runtime state clients need: the
     * tracked and attached entities' network ids and whether the timeline is playing. Any change to
     * this wire shape must bump {@code LuminaryProtocol.VERSION}. Strings are clipped to the lengths
     * {@link #read} accepts. The encoder may run on a network thread while the server thread changes
     * the light, so each field is read once and the lists and tags are copied before they are counted.
     */
    public static void write(LuminaryLight l, RegistryFriendlyByteBuf buf) {
        Vec3 position = l.position;
        String group = l.group;
        List<UUID> sceneIds = copyForWire(l.sceneIds);
        Vec3 direction = l.direction;
        UUID linked = l.linkedLightId;
        String goboName = l.goboName;
        AnimSequence seq = l.animSequence;
        UUID attached = l.attachedEntityId;

        buf.writeUUID(l.id);
        net.luminary.network.LuminaryProtocol.writeUtf(buf, l.name, net.luminary.network.LuminaryProtocol.MAX_NAME);
        buf.writeDouble(position.x);
        buf.writeDouble(position.y);
        buf.writeDouble(position.z);
        buf.writeInt(l.type.ordinal());
        buf.writeFloat(l.r);
        buf.writeFloat(l.g);
        buf.writeFloat(l.b);
        buf.writeFloat(l.brightness);
        buf.writeFloat(l.radius);
        FalloffProfile.write(l.falloff, buf);
        net.luminary.network.LuminaryProtocol.writeUtf(buf, group != null ? group : "",
                net.luminary.network.LuminaryProtocol.MAX_NAME);
        buf.writeBoolean(l.persistent);
        buf.writeInt(sceneIds.size());
        for (UUID sid : sceneIds) buf.writeUUID(sid);
        buf.writeDouble(direction.x);
        buf.writeDouble(direction.y);
        buf.writeDouble(direction.z);
        buf.writeFloat(l.angle);
        buf.writeFloat(l.hardness);
        buf.writeInt(l.falloffMethod.ordinal());
        buf.writeFloat(l.falloffExponent);
        buf.writeFloat(l.seedSpread);
        buf.writeFloat(l.innerAngle);
        buf.writeFloat(l.surfaceMul);
        buf.writeFloat(l.brightR);
        buf.writeFloat(l.brightG);
        buf.writeFloat(l.brightB);
        buf.writeFloat(l.fogMul);
        buf.writeFloat(l.absoluteMul);
        buf.writeFloat(l.width);
        buf.writeFloat(l.height);
        buf.writeFloat(l.roll);
        buf.writeBoolean(l.locked);
        net.luminary.network.LuminaryProtocol.writeUtf(buf, l.notes, net.luminary.network.LuminaryProtocol.MAX_TEXT);
        buf.writeBoolean(linked != null);
        if (linked != null) buf.writeUUID(linked);
        buf.writeBoolean(l.cameraRelative);
        buf.writeBoolean(l.blockShadows);
        buf.writeInt(l.getShadowMode().ordinal());
        buf.writeFloat(l.shadowBlockRange);
        buf.writeFloat(l.getGlassTint());
        buf.writeInt(l.goboIndex);
        net.luminary.network.LuminaryProtocol.writeUtf(buf, goboName == null ? "" : goboName,
                net.luminary.network.LuminaryProtocol.MAX_NAME);
        LightFx.write(l.fx, buf);

        buf.writeBoolean(seq != null);
        if (seq != null) {
            List<AnimKeyframe> keys = copyForWire(seq.keyframes);
            buf.writeBoolean(seq.loop);
            buf.writeInt(seq.durationTicks);
            buf.writeInt(keys.size());
            for (AnimKeyframe kf : keys) {
                FalloffProfile.EaseCurve ease = kf.ease;
                buf.writeInt(kf.tickOffset);
                buf.writeFloat(kf.brightness);
                buf.writeFloat(kf.r); buf.writeFloat(kf.g); buf.writeFloat(kf.b);
                buf.writeInt(ease != null ? ease.ordinal() : FalloffProfile.EaseCurve.LINEAR.ordinal());
                buf.writeFloat(kf.posX); buf.writeFloat(kf.posY); buf.writeFloat(kf.posZ);
                buf.writeFloat(kf.dirX); buf.writeFloat(kf.dirY); buf.writeFloat(kf.dirZ);
            }
        }

        buf.writeInt(l.trackedEntityNetId);   // -1 unless this light is tracking a resolvable entity

        // Entity attachment rig.
        buf.writeBoolean(attached != null);
        if (attached != null) {
            Vec3 offset = l.attachOffset;
            Vec3 relDir = l.attachRelDir;
            buf.writeUUID(attached);
            buf.writeDouble(offset.x);
            buf.writeDouble(offset.y);
            buf.writeDouble(offset.z);
            buf.writeBoolean(l.attachLocalOffset);
            buf.writeInt(l.attachRot.ordinal());
            buf.writeBoolean(relDir != null);
            if (relDir != null) {
                buf.writeDouble(relDir.x);
                buf.writeDouble(relDir.y);
                buf.writeDouble(relDir.z);
            }
            buf.writeFloat(l.attachYawOff);
            buf.writeFloat(l.attachPitchOff);
            buf.writeInt(l.attachedEntityNetId);
        }

        // Snapshot first: the encoder may run on the netty thread while the server thread edits.
        java.util.List<java.util.Map.Entry<String, String>> tagSnapshot = new java.util.ArrayList<>(l.tags.entrySet());
        buf.writeInt(tagSnapshot.size());
        for (java.util.Map.Entry<String, String> e : tagSnapshot) {
            net.luminary.network.LuminaryProtocol.writeUtf(buf, e.getKey(), net.luminary.network.LuminaryProtocol.MAX_TAG);
            net.luminary.network.LuminaryProtocol.writeUtf(buf, e.getValue(), net.luminary.network.LuminaryProtocol.MAX_TAG);
        }
        buf.writeBoolean(l.animSeqPlaying);
        buf.writeFloat(l.ownBrightness);
        buf.writeFloat(l.ownR);
        buf.writeFloat(l.ownG);
        buf.writeFloat(l.ownB);
    }

    /**
     * A copy of a list the server thread may be changing while the encoder reads it. Copying an
     * ArrayList this way never throws; an entry caught part way through a change can come out empty,
     * and those are left out, so the count written always matches the entries.
     */
    @SuppressWarnings("unchecked")
    private static <T> List<T> copyForWire(List<T> list) {
        Object[] items = list.toArray();
        List<T> out = new ArrayList<>(items.length);
        for (Object item : items) if (item != null) out.add((T) item);
        return out;
    }

    /**
     * Reads what {@link #write} wrote into a new light that is not registered anywhere. A count, string
     * or ordinal out of bounds throws {@link net.luminary.network.LuminaryProtocol.BadPayload} for the
     * payload's decoder to catch. Numbers are stored as sent, past the setters' clamps, apart from the
     * FX, which {@link LightFx} clamps.
     */
    public static LuminaryLight read(RegistryFriendlyByteBuf buf) {
        UUID id = buf.readUUID();
        String name = buf.readUtf(net.luminary.network.LuminaryProtocol.MAX_NAME);
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        LuminaryLight l = new LuminaryLight(id, name, new Vec3(x, y, z));
        l.type = net.luminary.network.LuminaryProtocol.readEnum(buf, Type.class);
        l.r = buf.readFloat();
        l.g = buf.readFloat();
        l.b = buf.readFloat();
        l.brightness = buf.readFloat();
        l.radius = buf.readFloat();
        l.falloff = FalloffProfile.read(buf);
        String group = buf.readUtf(net.luminary.network.LuminaryProtocol.MAX_NAME);
        l.group = group.isEmpty() ? null : group;
        l.persistent = buf.readBoolean();
        int sceneCount = net.luminary.network.LuminaryProtocol.checkCount(buf, buf.readInt(),
                net.luminary.network.LuminaryProtocol.MAX_IDS, net.luminary.network.LuminaryProtocol.MIN_UUID_BYTES);
        for (int i = 0; i < sceneCount; i++) l.sceneIds.add(buf.readUUID());
        l.direction = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
        l.angle = buf.readFloat();
        l.hardness = buf.readFloat();
        l.falloffMethod = net.luminary.network.LuminaryProtocol.readEnum(buf, FalloffMethod.class);
        l.falloffExponent = buf.readFloat();
        l.seedSpread = buf.readFloat();
        l.innerAngle = buf.readFloat();
        l.surfaceMul = buf.readFloat();
        l.brightR = buf.readFloat();
        l.brightG = buf.readFloat();
        l.brightB = buf.readFloat();
        l.fogMul = buf.readFloat();
        l.absoluteMul = buf.readFloat();
        l.width = buf.readFloat();
        l.height = buf.readFloat();
        l.roll = buf.readFloat();
        l.locked = buf.readBoolean();
        l.notes = buf.readUtf(net.luminary.network.LuminaryProtocol.MAX_TEXT);
        if (buf.readBoolean()) l.linkedLightId = buf.readUUID();
        l.cameraRelative = buf.readBoolean();
        l.blockShadows   = buf.readBoolean();
        l.shadowMode     = net.luminary.network.LuminaryProtocol.readEnum(buf, ShadowMode.class);
        l.shadowBlockRange = buf.readFloat();
        l.glassTint      = buf.readFloat();
        l.goboIndex      = buf.readInt();
        l.goboName       = buf.readUtf(net.luminary.network.LuminaryProtocol.MAX_NAME);
        l.fx             = LightFx.read(buf);

        if (buf.readBoolean()) {
            AnimSequence seq = new AnimSequence(buf.readBoolean());
            seq.durationTicks = buf.readInt();
            int kfCount = net.luminary.network.LuminaryProtocol.checkCount(buf, buf.readInt(),
                    net.luminary.network.LuminaryProtocol.MAX_KEYFRAMES,
                    net.luminary.network.LuminaryProtocol.MIN_KEYFRAME_BYTES);
            for (int i = 0; i < kfCount; i++) {
                int tick = buf.readInt();
                float br = buf.readFloat();
                float kr = buf.readFloat();
                float kg = buf.readFloat();
                float kb = buf.readFloat();
                FalloffProfile.EaseCurve ease =
                        net.luminary.network.LuminaryProtocol.readEnum(buf, FalloffProfile.EaseCurve.class);
                AnimKeyframe kf = new AnimKeyframe(tick, br, kr, kg, kb, ease);
                kf.posX = buf.readFloat(); kf.posY = buf.readFloat(); kf.posZ = buf.readFloat();
                kf.dirX = buf.readFloat(); kf.dirY = buf.readFloat(); kf.dirZ = buf.readFloat();
                seq.keyframes.add(kf);
            }
            l.animSequence = seq;
        }

        l.trackedEntityNetId = buf.readInt();

        if (buf.readBoolean()) {
            l.attachedEntityId = buf.readUUID();
            l.attachOffset = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
            l.attachLocalOffset = buf.readBoolean();
            l.attachRot = net.luminary.network.LuminaryProtocol.readEnum(buf, AttachRot.class);
            if (buf.readBoolean()) {
                l.attachRelDir = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
            }
            l.attachYawOff = buf.readFloat();
            l.attachPitchOff = buf.readFloat();
            l.attachedEntityNetId = buf.readInt();
        }

        int tagCount = net.luminary.network.LuminaryProtocol.checkCount(buf, buf.readInt(),
                net.luminary.network.LuminaryProtocol.MAX_TAGS, net.luminary.network.LuminaryProtocol.MIN_TAG_BYTES);
        for (int i = 0; i < tagCount; i++) {
            String k = buf.readUtf(net.luminary.network.LuminaryProtocol.MAX_TAG);
            l.tags.put(k, buf.readUtf(net.luminary.network.LuminaryProtocol.MAX_TAG));
        }
        l.animSeqPlaying = buf.readBoolean();
        l.ownBrightness = buf.readFloat();
        l.ownR = buf.readFloat();
        l.ownG = buf.readFloat();
        l.ownB = buf.readFloat();
        return l;
    }


    // Getters. Defaults and fuller notes are on the fields.
    /** Fixed for the light's life; the key in every save file and packet. */
    public UUID getId() { return id; }
    /** The name shown in the editor and used by commands. */
    public String getName() { return name; }
    /** World position in blocks, or the offset from each player's camera on a camera-relative light. */
    public Vec3 getPosition() { return position; }
    /** The level the light belongs to; never null. Always the overworld on a client's copy, which the
     *  wire does not tell. */
    public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> getDimension() { return dimension; }
    /** Server only: the level clients were last sent the light in, or null before it was first sent. */
    public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> getAnnouncedDimension() { return announcedDimension; }
    /** The light's shape, which decides what aim, angle and panel size mean. */
    public Type getType() { return type; }
    /** Red, 0..1 but not clamped, before the {@link #getBrightR() red gain}. */
    public float getR() { return r; }
    /** Green, 0..1 but not clamped, before the {@link #getBrightG() green gain}. */
    public float getG() { return g; }
    /** Blue, 0..1 but not clamped, before the {@link #getBrightB() blue gain}. */
    public float getB() { return b; }
    /** Intensity right now, part way through any animation running; below 0 the light takes light away. */
    public float getBrightness() { return brightness; }

    /** A light's base settings: the level and colour it is set to, see {@link #getBase}. */
    public record Base(float brightness, float r, float g, float b) {}

    /**
     * The level and colour the light is set to, leaving aside what an animation is doing to them
     * right now. The editor, presets, timeline keys and the brightness and colour commands all read
     * this, so a flicker, pulse, fade or timeline never ends up baked in. It reads only synced values,
     * so a client's copy gives the same answer as the server.
     */
    public Base getBase() { return new Base(getBaseBrightness(), getBaseR(), getBaseG(), getBaseB()); }

    /**
     * The brightness part of {@link #getBase}: the base a flicker or pulse swings around (1 for a
     * base of 0), the light's own level while its timeline plays, where a fade in flight is going,
     * else the brightness. A light parked dark by a group toggle or a brightness of 0 gives 0.
     */
    public float getBaseBrightness() {
        FalloffProfile.Mode m = falloff.getMode();
        if (m == FalloffProfile.Mode.FLICKER || m == FalloffProfile.Mode.PULSE) {
            return falloff.getTargetBrightness() != 0f ? falloff.getTargetBrightness() : 1f;
        }
        if (animSeqPlaying && hasOwnLook()) return ownBrightness;
        if (m == FalloffProfile.Mode.TRIGGERED) return falloff.getTargetBrightness();
        return brightness;
    }
    /** Red the light is set to: its own while a timeline plays or is parked over it, else {@link #getR}. */
    public float getBaseR() { return hasOwnLook() ? ownR : r; }
    /** Green the light is set to: its own while a timeline plays or is parked over it, else {@link #getG}. */
    public float getBaseG() { return hasOwnLook() ? ownG : g; }
    /** Blue the light is set to: its own while a timeline plays or is parked over it, else {@link #getB}. */
    public float getBaseB() { return hasOwnLook() ? ownB : b; }
    /** True while a playing or parked timeline holds the light's own level and colour. */
    public boolean hasOwnLook() { return !Float.isNaN(ownBrightness); }

    /** Reach in blocks, 0 or more. */
    public float getRadius() { return radius; }
    /** The brightness animation and its style: the live profile, not a copy. */
    public FalloffProfile getFalloff() { return falloff; }
    /** The group's name, or null for none. */
    public String getGroup() { return group; }
    /** True when the light is saved to {@code lights.json}; otherwise it is gone after a restart. */
    public boolean isPersistent() { return persistent; }
    /** Ids of the scenes this light belongs to: the live list, so changing it changes the light. */
    public List<UUID> getSceneIds() { return sceneIds; }
    /** Ticks left in a brightness fade; only meaningful while the falloff mode is TRIGGERED. */
    public int getFadeRemainingTicks() { return fadeRemainingTicks; }
    /** The brightness the latest fade started from. */
    public float getFadeStartBrightness() { return fadeStartBrightness; }
    /** Ticks left in a timed move, 0 when none is running. */
    public int getPosFadeRemainingTicks() { return posFadeRemainingTicks; }
    /** Total ticks of the latest timed move. */
    public int getPosFadeDurationTicks() { return posFadeDurationTicks; }
    /** Where the latest timed move started, in blocks, or null before the first one. */
    public Vec3 getPosFadeStartPos() { return posFadeStartPos; }
    /** Where the latest timed move ends, in blocks, or null before the first one. */
    public Vec3 getPosFadeTargetPos() { return posFadeTargetPos; }
    /** The ease of the latest timed move; never null. */
    public FalloffProfile.EaseCurve getPosFadeEase() { return posFadeEase != null ? posFadeEase : FalloffProfile.EaseCurve.LINEAR; }
    /** Aim as a unit vector, unused by point lights. A zero vector draws as straight down. */
    public Vec3 getDirection() { return direction; }
    /** Spotlight cone half angle in degrees, axis to edge, 1..179. */
    public float getAngle() { return angle; }
    /** 0..1; sets the falloff curve and spread under {@link FalloffMethod#RECOMMENDED}. */
    public float getHardness() { return hardness; }
    /** Whether hardness, or the custom exponent and spread, set the falloff. */
    public FalloffMethod getFalloffMethod() { return falloffMethod; }
    /** Falloff curve exponent, 0.1 or more; used under {@link FalloffMethod#CUSTOM} only. */
    public float getFalloffExponent() { return falloffExponent; }
    /** Falloff spread in blocks, 0 or more; used under {@link FalloffMethod#CUSTOM} only. */
    public float getSeedSpread() { return seedSpread; }
    /** Spotlight inner cone half angle in degrees; 0 gives a soft default edge. */
    public float getInnerAngle() { return innerAngle; }
    /** Multiplier on the light reaching surfaces and the voxel light, 0 or more; 0 makes a fog-only light. */
    public float getSurfaceMul() { return surfaceMul; }
    /** Gain on red, 0 or more, 1 = neutral. */
    public float getBrightR() { return brightR; }
    /** Gain on green, 0 or more, 1 = neutral. */
    public float getBrightG() { return brightG; }
    /** Gain on blue, 0 or more, 1 = neutral. */
    public float getBrightB() { return brightB; }
    /** Multiplier on the light's volumetric fog, 0 or more; 0 = none. */
    public float getFogMul() { return fogMul; }
    /** Share of the distance fade to drop, 0..1; at 1 the light stays at full strength out to its radius. */
    public float getAbsoluteMul() { return absoluteMul; }
    /** True when Soft Block Dimming is on. This is separate from the {@link #getShadowMode() shadow mode}. */
    public boolean isBlockShadows() { return blockShadows; }
    /** Never null: a null mode reads as BOTH, as {@link #setShadowMode} stores for null. */
    public ShadowMode getShadowMode() { return shadowMode != null ? shadowMode : ShadowMode.BOTH; }
    /** True when the shadow mode is ENTITIES or BOTH. */
    public boolean castsEntityShadows() { return getShadowMode() == ShadowMode.ENTITIES || getShadowMode() == ShadowMode.BOTH; }
    /** True when the shadow mode is BLOCKS or BOTH. This is separate from Soft Block Dimming. */
    public boolean castsBlockShadows()  { return getShadowMode() == ShadowMode.BLOCKS   || getShadowMode() == ShadowMode.BOTH; }
    /** Reach of the shadow scan in blocks, 0..64; each client caps it further by its shadow quality. */
    public float getShadowBlockRange() { return shadowBlockRange; }
    /**
     * The glass tint to use. The setter never stores below 0.01, so a value of 0.001 or less can only
     * have come from a packet and reads as the default 1; anything above 3 reads as 3.
     */
    public float getGlassTint() { return glassTint <= 0.001f ? 1f : Math.min(3f, glassTint); }
    /** Lens flare, dust and subsurface settings; never null. */
    public LightFx getFx() { return fx; }
    /** Replaces the FX settings; null means {@link LightFx#OFF}. */
    public void setFx(LightFx fx) { this.fx = fx != null ? fx : LightFx.OFF; }
    /** Built-in projector pattern, 0 to 3, or -1 for none. */
    public int getGoboIndex() { return goboIndex; }
    /** File name of a custom projector image, or "" for none; never null. */
    public String getGoboName() { return goboName == null ? "" : goboName; }
    /** True when the light has a built-in or custom gobo, which makes it a projector. */
    public boolean isProjector() { return goboIndex >= 0 || (goboName != null && !goboName.isEmpty()); }
    /** Area panel width in blocks; 0 takes it from the radius. */
    public float getWidth()  { return width; }
    /** Area panel height in blocks; 0 takes it from the radius. */
    public float getHeight() { return height; }
    /** Area panel roll about its normal, in degrees. */
    public float getRoll()   { return roll; }
    /** True when callers should refuse edits to this light; nothing in this class checks it. */
    public boolean isLocked()        { return locked; }
    /** Free production notes; never null, "" for none. */
    public String getNotes()         { return notes; }
    /** The light this one is linked to, or null. */
    public UUID getLinkedLightId()   { return linkedLightId; }
    /** True when the position is an offset from each player's camera, so the light moves with the view. */
    public boolean isCameraRelative(){ return cameraRelative; }
    /** The live timeline, or null for none. */
    public AnimSequence getAnimSequence() { return animSequence; }
    /** Whether the timeline is playing. Synced to clients but not saved. */
    public boolean isAnimSeqPlaying() { return animSeqPlaying; }
    /** The timeline tick the server plays next. Neither synced nor saved. */
    public int getAnimSeqTick() { return animSeqTick; }
    /** Extra share of a period added to a pulse's phase offset. Neither synced nor saved. */
    public float getRandPhaseOffset() { return randPhaseOffset; }

    /** True while a timed aim swing is running. */
    public boolean isDirAnimActive() { return dirAnimActive; }
    /** The aim the latest swing started from, or null before the first one. */
    public Vec3 getDirAnimStart() { return dirAnimStart; }
    /** The aim the latest swing ends at, or null before the first one. */
    public Vec3 getDirAnimTarget() { return dirAnimTarget; }
    /** Ticks left in the aim swing. */
    public int getDirAnimTicksRemaining() { return dirAnimTicksRemaining; }
    /** Total ticks of the latest aim swing. */
    public int getDirAnimDuration() { return dirAnimDuration; }
    /** The ease of the latest aim swing; never null. */
    public FalloffProfile.EaseCurve getDirAnimEase() { return dirAnimEase != null ? dirAnimEase : FalloffProfile.EaseCurve.LINEAR; }

    /** True while a timed cone change is running. */
    public boolean isConeAnimActive() { return coneAnimActive; }
    /** The half angle the latest cone change started from, in degrees. */
    public float getConeAnimStart() { return coneAnimStart; }
    /** The half angle the latest cone change ends at, in degrees. */
    public float getConeAnimTarget() { return coneAnimTarget; }
    /** Ticks left in the cone change. */
    public int getConeAnimTicksRemaining() { return coneAnimTicksRemaining; }
    /** Total ticks of the latest cone change. */
    public int getConeAnimDuration() { return coneAnimDuration; }


    // Setters. They change this object only: on the server, follow with LightManager#markUpdated to sync
    // the light and mark it for saving. The clamp each one applies is on its field. A setter given a
    // value that is not a number or is infinite changes nothing: it would pass through the clamps and
    // play as a broken light, and Gson would write it to lights.json as a bare NaN or Infinity, which
    // is not standard JSON.

    /** True when {@code v} is a number and not infinite. Kept apart from the list form, so the
     *  setters a tick calls make no array. */
    private static boolean finite(float v) { return Float.isFinite(v); }

    /** True when every value is a number and not infinite. */
    private static boolean finite(float... values) {
        for (float v : values) if (!Float.isFinite(v)) return false;
        return true;
    }

    /** True when every part of {@code v} is a number and not infinite; false for null. */
    private static boolean finiteVec(Vec3 v) {
        return v != null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    /** Stored as given: callers check that the name is valid and free. */
    public void setName(String name) { this.name = name; }
    /** World blocks, or the camera offset on a camera-relative light. Must not be null; a position
     *  with a part that is not a number or is infinite is ignored. */
    public void setPosition(Vec3 position) { if (position == null || finiteVec(position)) this.position = position; }
    /** Moves the light to another level, keeping its position; null is ignored. The level need not
     *  exist on this server. The next sync tells the players of the old level to drop it. */
    public void setDimension(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension) {
        if (dimension != null) this.dimension = dimension;
    }
    /** Server only, for {@code LuminaryPackets} and {@link LightManager}: records the level clients
     *  have just been sent the light in. */
    public void setAnnouncedDimension(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension) {
        this.announcedDimension = dimension;
    }
    /** Changes the shape only; every other property is kept. Must not be null. */
    public void setType(Type type) { this.type = type; }
    /** Each channel 0..1, stored as given. Ignored when any channel is not a number or is infinite. */
    public void setColor(float r, float g, float b) {
        if (!finite(r, g, b)) return;
        this.r = r; this.g = g; this.b = b;
    }
    /** Stores the level only, not clamped; {@link #applyLevel} also deals with a running fade or
     *  effect. Not a number or infinity is ignored. */
    public void setBrightness(float brightness) { if (finite(brightness)) this.brightness = brightness; }

    /**
     * Sets the level the light is set to, the way the editor, presets and the brightness commands
     * do; {@link #getBaseBrightness} gives it back. 0 parks a running flicker, pulse or timeline, as
     * a group toggle does, and takes the light dark; a timeline parked so keeps its own level, which
     * a group toggle on or a fade back up brings back with it. Any other level is set with {@link #applyLevel},
     * so a flicker or pulse carries on around it, and brings back whatever is parked. While a
     * timeline plays, the level is its own level, the one a stop goes back to. Not a number or
     * infinity changes nothing. A flicker or pulse started since the park keeps running, and the
     * parked one stays parked; a timeline played since plays on. True when something parked came
     * back.
     */
    public boolean setBaseBrightness(float level) {
        if (!finite(level)) return false;
        if (level == 0f) {
            parkAnimation();
            // A timeline parked here keeps the own level it holds, as one a group toggle parks does,
            // so a group toggle on or a fade back up brings it back at that level, not dark.
            float held = ownBrightness;
            applyLevel(0f);
            if (pausedSequencePlaying && animSequence != null) ownBrightness = held;
            return false;
        }
        applyLevel(level);
        return resumeParkedUnlessReplaced();
    }

    /**
     * {@link #resumeParkedAnimation} for a level set by hand, leaving out a part something newer has
     * replaced since the park: a parked flicker or pulse stays parked while another runs, and a parked
     * timeline is not restarted over one that plays. True when something came back.
     */
    private boolean resumeParkedUnlessReplaced() {
        boolean loopRuns = falloff.getMode() == FalloffProfile.Mode.FLICKER || falloff.getMode() == FalloffProfile.Mode.PULSE;
        boolean resumed = false;
        if (pausedFalloff != null && !loopRuns) {
            if (brightness != 0f) pausedFalloff.setTargetBrightness(brightness);
            falloff = pausedFalloff;
            pausedFalloff = null;
            resumed = true;
        }
        if (pausedSequencePlaying && !animSeqPlaying) {
            if (animSequence != null) {
                holdOwnLook();
                animSeqPlaying = true;
                resumed = true;
            }
            pausedSequencePlaying = false;
        }
        return resumed;
    }

    /**
     * Sets the colour the light is set to; {@link #getBase} gives it back. While a timeline plays
     * over the light this is its own colour, which shows again when the timeline is stopped;
     * otherwise it is {@link #setColor}. Any channel not a number or infinite changes nothing.
     */
    public void setBaseColor(float r, float g, float b) {
        if (!finite(r, g, b)) return;
        if (hasOwnLook()) {
            ownR = r; ownG = g; ownB = b;
            if (animSeqPlaying) return;
        }
        this.r = r; this.g = g; this.b = b;
    }

    /** Takes the light's own level and colour before a timeline starts to play over them. */
    private void holdOwnLook() {
        if (hasOwnLook()) return;
        float level = getBaseBrightness();   // before the timeline counts as playing
        ownBrightness = level;
        ownR = r; ownG = g; ownB = b;
    }

    /**
     * Puts back the own colour a timeline held, and the own level when the timeline was playing
     * ({@code wasPlaying}) and no flicker, pulse or fade has the level, so a light a group toggle
     * or darken parked stays dark.
     */
    private void releaseOwnLook(boolean wasPlaying) {
        if (!hasOwnLook()) return;
        r = ownR; g = ownG; b = ownB;
        if (wasPlaying && falloff.getMode() == FalloffProfile.Mode.NONE) brightness = ownBrightness;
        ownBrightness = Float.NaN;
    }

    /**
     * For a light just loaded: a timeline that was playing when it was saved is stopped now, so the
     * own look it held is put back. One a group toggle or darken parked keeps it.
     */
    public void settleLoadedOwnLook() {
        if (hasOwnLook() && !pausedSequencePlaying) releaseOwnLook(true);
    }

    /** The held own level, or NaN for none; for saving. */
    public float getOwnBrightness() { return ownBrightness; }
    /** The held own colour, meaningful while {@link #hasOwnLook}; for saving. */
    public float[] getOwnColor() { return new float[] {ownR, ownG, ownB}; }
    /** Restores a saved own look; NaN brightness holds none. For loading. */
    public void setOwnLook(float level, float r, float g, float b) {
        if (Float.isNaN(level)) { ownBrightness = Float.NaN; return; }
        if (!finite(level) || !finite(r, g, b)) return;
        ownBrightness = level;
        ownR = r; ownG = g; ownB = b;
    }
    /** Blocks, floored at 0. */
    public void setRadius(float radius) { if (finite(radius)) this.radius = Math.max(0f, radius); }
    /** Replaces the profile, style included, and keeps the object given, not a copy. Must not be null.
     *  Any profile but a fade (TRIGGERED) also clears the ticks left of a fade, so a later fade can't
     *  pick them up. */
    public void setFalloff(FalloffProfile falloff) {
        this.falloff = falloff;
        if (falloff.getMode() != FalloffProfile.Mode.TRIGGERED) this.fadeRemainingTicks = 0;
    }
    /** Null for no group; the name is stored as given. */
    public void setGroup(String group) { this.group = group; }
    /** True saves the light to {@code lights.json} with the rest. */
    public void setPersistent(boolean persistent) { this.persistent = persistent; }
    /** Counted down by the server tick. Use {@link #startFade(float, int)} to start a fade. */
    public void setFadeRemainingTicks(int ticks) { this.fadeRemainingTicks = ticks; }
    /** Counted down by the server tick; 0 stops a timed move where it is. */
    public void setPosFadeRemainingTicks(int ticks) { this.posFadeRemainingTicks = ticks; }
    /** Normalised; a zero vector stays zero. Null, or a vector with a part that is not a number or
     *  is infinite, is ignored. */
    public void setDirection(Vec3 direction) { if (finiteVec(direction)) this.direction = direction.normalize(); }
    /** Half angle in degrees, clamped to 1..179. */
    public void setAngle(float degrees) { if (finite(degrees)) this.angle = Math.max(1f, Math.min(179f, degrees)); }
    /** Clamped to 0..1. */
    public void setHardness(float h) { if (finite(h)) this.hardness = Math.max(0f, Math.min(1f, h)); }
    /** Keeps the hardness, exponent and spread as they are. Must not be null. */
    public void setFalloffMethod(FalloffMethod m) { this.falloffMethod = m; }
    /** Floored at 0.1; does not switch the method to CUSTOM. */
    public void setFalloffExponent(float e) { if (finite(e)) this.falloffExponent = Math.max(0.1f, e); }
    /** Blocks, floored at 0; does not switch the method to CUSTOM. */
    public void setSeedSpread(float s) { if (finite(s)) this.seedSpread = Math.max(0f, s); }
    /** Half angle in degrees, floored at 0; not held within the outer cone here. */
    public void setInnerAngle(float degrees) { if (finite(degrees)) this.innerAngle = Math.max(0f, degrees); }
    /** Floored at 0; commands accept 0 to 10. */
    public void setSurfaceMul(float v) { if (finite(v)) this.surfaceMul = Math.max(0f, v); }
    /** Floored at 0; commands accept 0 to 10. */
    public void setBrightR(float v) { if (finite(v)) this.brightR = Math.max(0f, v); }
    /** Floored at 0; commands accept 0 to 10. */
    public void setBrightG(float v) { if (finite(v)) this.brightG = Math.max(0f, v); }
    /** Floored at 0; commands accept 0 to 10. */
    public void setBrightB(float v) { if (finite(v)) this.brightB = Math.max(0f, v); }
    /** Floored at 0; commands accept 0 to 10. */
    public void setFogMul(float v) { if (finite(v)) this.fogMul = Math.max(0f, v); }
    /** Clamped to 0..1. */
    public void setAbsoluteMul(float v) { if (finite(v)) this.absoluteMul = Math.max(0f, Math.min(1f, v)); }
    /** Turns Soft Block Dimming on or off; the shadow mode is not changed. */
    public void setBlockShadows(boolean v) { this.blockShadows = v; }
    /** Null means BOTH. */
    public void setShadowMode(ShadowMode m) { this.shadowMode = m != null ? m : ShadowMode.BOTH; }
    /** Blocks, clamped to 0..64. */
    public void setShadowBlockRange(float v) { if (finite(v)) this.shadowBlockRange = Math.max(0f, Math.min(64f, v)); }
    /**
     * Clamps to 0.01..3. The 0.01 floor, which shows no visible tint, keeps 0 free to mean "not set"
     * (see {@link #getGlassTint()}).
     */
    public void setGlassTint(float v) { if (finite(v)) this.glassTint = Math.max(0.01f, Math.min(3f, v)); }
    /** Built-in pattern 0 to 3, or -1 for none; stored as given. */
    public void setGoboIndex(int v) { this.goboIndex = v; }
    /** Custom image file name; null or "" for none. The file is not looked for here. */
    public void setGoboName(String v) { this.goboName = v == null ? "" : v; }
    /** Blocks, floored at 0; 0 takes the width from the radius. */
    public void setWidth(float w)  { if (finite(w)) this.width  = Math.max(0f, w); }
    /** Blocks, floored at 0; 0 takes the height from the radius. */
    public void setHeight(float h) { if (finite(h)) this.height = Math.max(0f, h); }
    /** Degrees, stored as given. */
    public void setRoll(float r)   { if (finite(r)) this.roll = r; }
    /** Sets the flag callers check before an edit; the setters here still work on a locked light. */
    public void setLocked(boolean locked)        { this.locked = locked; }
    /** Null means "". */
    public void setNotes(String notes)           { this.notes = notes != null ? notes : ""; }
    /** Sets this light's end of a link only, null for none; callers set the other light's end too. */
    public void setLinkedLightId(UUID id)        { this.linkedLightId = id; }
    /** Sets the flag only; the position is not converted between world and camera offset. */
    public void setCameraRelative(boolean v)     { this.cameraRelative = v; }

    /** Read-only live view of the addon tags on this light. */
    public java.util.Map<String, String> getTags() { return java.util.Collections.unmodifiableMap(tags); }
    /** The tag's value, or null when it is not set or the key is null. */
    public String getTag(String key) { return key == null ? null : tags.get(key); }

    /**
     * Sets one tag; a null or empty value removes it. A null or empty key does nothing. Keys and values
     * are clipped to 1024 characters. Like every setter, it neither syncs nor saves on its own.
     */
    public void setTag(String key, String value) {
        if (key == null || key.isEmpty()) return;
        key = clipTag(key);
        if (value == null || value.isEmpty()) tags.remove(key);
        else tags.put(key, clipTag(value));
    }

    private static String clipTag(String s) { return s.length() > 1024 ? s.substring(0, 1024) : s; }

    /** True while the light is emitting (or absorbing, below 0), an animation is driving it, or a
     *  fade is bringing it up. Instantaneous brightness alone misleads: a full-depth pulse or
     *  flicker, a timeline keyframe, or a fade in on its first tick can sit at exactly 0 while the
     *  light is very much on. */
    public boolean isLit() {
        if (brightness != 0f) return true;
        FalloffProfile.Mode m = falloff.getMode();
        if (m == FalloffProfile.Mode.FLICKER || m == FalloffProfile.Mode.PULSE) return true;
        if (m == FalloffProfile.Mode.TRIGGERED && fadeRemainingTicks > 0 && falloff.getTargetBrightness() != 0f) return true;
        return animSequence != null && animSeqPlaying;
    }

    // The parked animation, see pausedFalloff.
    /** True when a flicker, pulse or playing timeline is parked. */
    public boolean hasParkedAnimation()          { return pausedFalloff != null || pausedSequencePlaying; }
    /** True when a level other than 0 set by hand would have something parked to bring back: a parked
     *  flicker or pulse, or a parked timeline that is still there. */
    public boolean hasResumableAnimation() {
        return pausedFalloff != null || (pausedSequencePlaying && animSequence != null);
    }
    /** The parked flicker or pulse, live, or null for none. Saved with the light but not synced. */
    public FalloffProfile getPausedFalloff()     { return pausedFalloff; }
    /** True when the timeline was playing when it was parked. Saved with the light but not synced. */
    public boolean isPausedSequencePlaying()     { return pausedSequencePlaying; }
    /** Replaces the parked flicker or pulse, keeping the object given; null drops it. */
    public void setPausedFalloff(FalloffProfile fp)   { this.pausedFalloff = fp; }
    /** Whether {@link #resumeParkedAnimation} should play the timeline on. */
    public void setPausedSequencePlaying(boolean v)   { this.pausedSequencePlaying = v; }

    /**
     * The brightness a group toggle or a darken should bring this light back to: while a timeline
     * plays, its own level (1 for an own level of 0, so the timeline plays again), or the base of a
     * flicker or pulse running beside it; otherwise a fade's destination (if fading to dark, the
     * base of the flicker or pulse that fade parked, else the steady level it started from), an
     * absorber's own negative level, the base a flicker or pulse swings around, else the current
     * brightness (1 for a light at 0).
     */
    public float getRestoreBrightness() {
        // Under a playing timeline the light comes back at the timeline's own level, as a scene
        // keeps it: never a frame, and never a fade that waits under the timeline.
        if (animSeqPlaying && hasOwnLook()) return getStableAnimBase();
        FalloffProfile.Mode m = falloff.getMode();
        if (m == FalloffProfile.Mode.TRIGGERED) {
            if (falloff.getTargetBrightness() != 0f) return falloff.getTargetBrightness();
            // A fade to dark that parked a flicker or pulse comes back to the base it swings around,
            // not to the mid-wave level the fade happened to start from. One parked earlier, by a
            // toggle or another fade that has landed, doesn't count: the fade started from where it was.
            if (!Float.isNaN(fadeParkedBase) && pausedFalloff != null) return fadeParkedBase;
            return fadeFromLevel;
        }
        // A light absorber has no animation base to fall back on; its own level is the one.
        if (brightness < 0f && m != FalloffProfile.Mode.FLICKER && m != FalloffProfile.Mode.PULSE) return brightness;
        return getStableAnimBase();
    }

    /**
     * Parks a running flicker/pulse and a playing timeline so a group can go dark without the
     * tick handler writing the animation's brightness straight back; a fade in flight is
     * cancelled. Nothing already parked is disturbed when there is nothing new to park. The idle
     * profile left behind keeps the light's waveform, phase and ease. Used by group toggles, a
     * brightness of 0 ({@link #setBaseBrightness}), {@link #darkenRemembering} and
     * {@link #restoreRemembering}.
     */
    public void parkAnimation() {
        FalloffProfile.Mode m = falloff.getMode();
        boolean looping = m == FalloffProfile.Mode.FLICKER || m == FalloffProfile.Mode.PULSE;
        boolean sequence = animSequence != null && animSeqPlaying;
        if (looping) pausedFalloff = falloff;
        if (sequence) pausedSequencePlaying = true;
        if (m != FalloffProfile.Mode.NONE) {
            falloff = idleKeepingStyle();
            fadeRemainingTicks = 0;   // a cancelled fade leaves no ticks for a later TRIGGERED to pick up
        }
        if (sequence) animSeqPlaying = false;
    }

    /**
     * Puts back whatever {@link #parkAnimation} parked. A flicker or pulse is rebased on the current
     * brightness unless that is 0 (below 0 it swings around the absorber's level, never above 0) and
     * comes back with its own waveform, phase and ease: the ones it was parked with, changed by
     * whatever {@link #setStyle} or an ease given to
     * {@link #startFade(float, int, FalloffProfile.EaseCurve)} set since. A parked timeline plays on
     * from where it stopped, with the own level and colour it held.
     */
    public void resumeParkedAnimation() {
        if (pausedFalloff != null) {
            if (brightness != 0f) pausedFalloff.setTargetBrightness(brightness);
            falloff = pausedFalloff;
            pausedFalloff = null;
        }
        if (pausedSequencePlaying) {
            if (animSequence != null) {
                holdOwnLook();
                animSeqPlaying = true;
            }
            pausedSequencePlaying = false;
        }
    }

    // The remembered level, see rememberedBrightness.
    /** The level a darken took the light from, or NaN for none. Saved with the light but not synced. */
    public float getRememberedBrightness()          { return rememberedBrightness; }
    /** True when a level is remembered; 0 counts, for a light that was dark to begin with. */
    public boolean hasRememberedBrightness()        { return !Float.isNaN(rememberedBrightness); }
    /** Any number, stored as given; NaN means nothing remembered. */
    public void setRememberedBrightness(float v)    { this.rememberedBrightness = v; }
    /** Drops the remembered level; the brightness is not changed. */
    public void forgetRememberedBrightness()        { this.rememberedBrightness = Float.NaN; }

    /** What a fade in with nothing remembered rises to: where the last fade started (so a light
     *  faded to 0 by fadeto comes back, absorbers included), else 1. */
    public float fadeInFallback() { return fadeFromLevel != 0f ? fadeFromLevel : 1f; }

    /**
     * Takes the light dark for a scene deactivate or a scene/group fade out: remembers the level
     * it should come back to, parks a running flicker/pulse/timeline, then fades to 0 over
     * {@code ticks} (instantly when 0).
     */
    public void darkenRemembering(int ticks) {
        // A light that is already dark keeps what an earlier darken remembered; one that was dark
        // to begin with remembers 0, so it comes back dark. A second darken while a fade to dark
        // is running keeps the first value, as the restarted fade would remember a lower level.
        boolean darkening = falloff.getMode() == FalloffProfile.Mode.TRIGGERED && fadeRemainingTicks > 0
                && falloff.getTargetBrightness() == 0f;
        if (isLit() && !(darkening && hasRememberedBrightness())) rememberedBrightness = getRestoreBrightness();
        else if (!hasRememberedBrightness()) rememberedBrightness = 0f;
        float carried = loopBaseForFade();   // before parkAnimation turns the loop or fade idle
        parkAnimation();
        if (ticks > 0 && brightness != 0f) {
            startFade(0f, ticks);
            fadeParkedBase = carried;
        } else {
            brightness = 0f;
            fadeRemainingTicks = 0;
        }
    }

    /**
     * Undoes {@link #darkenRemembering}: back to the remembered level, instantly when
     * {@code ticks} is 0, else fading in; a parked flicker/pulse resumes once the light is back.
     * With nothing remembered an instant restore leaves the light alone, and a fade in rises
     * from dark to the light's own level ({@code fallback} if it has none).
     */
    public void restoreRemembering(int ticks, float fallback) {
        // Something has lit the light since it was darkened, so the remembered level is stale.
        // Keep it while the fade to dark is still running.
        boolean fadingDark = falloff.getMode() == FalloffProfile.Mode.TRIGGERED && falloff.getTargetBrightness() == 0f;
        if (hasRememberedBrightness() && isLit() && !fadingDark) rememberedBrightness = Float.NaN;
        boolean remembered = hasRememberedBrightness();
        if (!remembered && ticks <= 0) return;
        float target;
        if (remembered) target = rememberedBrightness;
        else if (isLit()) target = getRestoreBrightness();
        else if (pausedFalloff != null && pausedFalloff.getTargetBrightness() != 0f) target = pausedFalloff.getTargetBrightness();
        else target = fallback;
        rememberedBrightness = Float.NaN;

        if (target == 0f) {
            // It was dark before it was darkened: stay dark, anything parked stays parked.
            cancelFade();
            brightness = 0f;
            return;
        }
        if (ticks <= 0) {
            cancelFade();
            brightness = target;
            resumeParkedAnimation();
            return;
        }
        // Rise from where a fade in flight has got to, else from dark.
        boolean midFade = falloff.getMode() == FalloffProfile.Mode.TRIGGERED && fadeRemainingTicks > 0;
        float carried = loopBaseForFade();   // before parkAnimation turns the loop or fade idle
        parkAnimation();   // LightFalloffHandler resumes it when the fade lands
        if (!midFade) brightness = 0f;
        startFade(target, ticks);
        // A flicker or pulse parked while the light was dark still comes back with this fade, around
        // the level it rises to, so that is the base a darken part way up should bring back.
        fadeParkedBase = !Float.isNaN(carried) ? carried : (pausedFalloff != null ? target : Float.NaN);
    }

    /**
     * Ends a running flicker or pulse at its base unless that base is 0 (which plays around 1, so it
     * ends at the level its last tick set), keeping the light's waveform, phase and ease; a fade or timeline is left
     * alone. A parked flicker or pulse is dropped. Used when a flicker/pulse command or API call asks
     * for amplitude 0, which must not light a dark light.
     */
    public void stopLoopingAnim() {
        pausedFalloff = null;   // one a fade out paused would otherwise come back on the next fade in
        FalloffProfile.Mode m = falloff.getMode();
        if (m != FalloffProfile.Mode.FLICKER && m != FalloffProfile.Mode.PULSE) return;
        if (falloff.getTargetBrightness() != 0f) brightness = falloff.getTargetBrightness();
        falloff = idleKeepingStyle();
    }

    /**
     * Ends a running flicker or pulse and leaves the brightness where it is, for a caller that has
     * just set the level itself (a brightness of 0). Keeps the light's waveform, phase and
     * ease; anything parked stays parked, and a fade or timeline is left alone.
     */
    public void endLoopingAnimHere() {
        FalloffProfile.Mode m = falloff.getMode();
        if (m == FalloffProfile.Mode.FLICKER || m == FalloffProfile.Mode.PULSE) falloff = idleKeepingStyle();
    }

    /**
     * A fade saved part way through can't carry on, as its progress isn't saved, and left as it is
     * it would sit at the saved level forever. Load puts the light where the fade was going. A
     * TRIGGERED profile with no length is not a fade (a save from an older build can hold one on an
     * idle or looping light): it goes idle and keeps the saved level, so the light doesn't come back
     * dark.
     */
    public void landSavedFade() {
        if (falloff.getMode() != FalloffProfile.Mode.TRIGGERED) return;
        if (falloff.getDurationTicks() <= 0) {
            cancelFade();
            return;
        }
        float target = falloff.getTargetBrightness();
        cancelFade();
        brightness = target;
        if (target != 0f && hasParkedAnimation()) resumeParkedAnimation();
    }

    /** Stops a fade in flight where it is, keeping the light's waveform, phase and ease. */
    private void cancelFade() {
        if (falloff.getMode() != FalloffProfile.Mode.TRIGGERED) return;
        falloff = idleKeepingStyle();
        fadeRemainingTicks = 0;
    }

    /**
     * Sets the light's waveform, phase and ease, for the setwaveform, setphase and setease commands,
     * the API and the editor's animation packet: on the current profile and, when a flicker or pulse
     * is parked, on that one too, so it comes back with them. A null waveform or ease, or a NaN
     * phase, leaves that part as it is, on both; the phase is clamped to 0..1. A light parked by an
     * older version can hold a different style on the parked profile, and the parts not given here
     * stay as they are there. Like every setter, it neither syncs nor saves on its own.
     */
    public void setStyle(FalloffProfile.WaveformType waveform, float phaseOffset, FalloffProfile.EaseCurve ease) {
        applyStyle(falloff, waveform, phaseOffset, ease);
        if (pausedFalloff != null) applyStyle(pausedFalloff, waveform, phaseOffset, ease);
    }

    private static void applyStyle(FalloffProfile fp, FalloffProfile.WaveformType waveform, float phaseOffset,
                                   FalloffProfile.EaseCurve ease) {
        if (waveform != null) fp.setWaveformType(waveform);
        if (!Float.isNaN(phaseOffset)) fp.setPhaseOffset(phaseOffset);
        if (ease != null) fp.setEaseCurve(ease);
    }

    /**
     * Copies waveform, phase and ease from one profile to another. They belong to the light, so every
     * method here that swaps the profile for a new one carries them across through this.
     */
    private static void copyStyle(FalloffProfile from, FalloffProfile to) {
        to.setWaveformType(from.getWaveformType());
        to.setPhaseOffset(from.getPhaseOffset());
        to.setEaseCurve(from.getEaseCurve());
    }

    /** A new idle (NONE) profile with the light's current waveform, phase and ease. */
    private FalloffProfile idleKeepingStyle() {
        FalloffProfile idle = new FalloffProfile();
        copyStyle(falloff, idle);
        return idle;
    }

    // Runtime animation state, driven by LightFalloffHandler; see the transient fields.
    /** Extra share of a period, 0..1, stored as given; not a number or infinity is ignored. */
    public void setRandPhaseOffset(float v)      { if (finite(v)) this.randPhaseOffset = v; }
    /** The timeline tick to play next; past the end, a looping timeline starts again and any other stops. */
    public void setAnimSeqTick(int t)            { this.animSeqTick = t; }
    /**
     * Plays the timeline on from its current tick, or stops it there, keeping the frame it has
     * reached as the light's own look; {@link #startAnimSeq} plays from 0 and {@link #stopAnimSeq}
     * goes back to the own look.
     */
    public void setAnimSeqPlaying(boolean v) {
        if (v) holdOwnLook();
        else ownBrightness = Float.NaN;
        this.animSeqPlaying = v;
    }
    /** False stops a timed aim swing where it is; {@link #startDirectionAnim} starts one. */
    public void setDirAnimActive(boolean v)      { this.dirAnimActive = v; }
    /** Counted down by the server tick. */
    public void setDirAnimTicksRemaining(int v)  { this.dirAnimTicksRemaining = v; }
    /** False stops a timed cone change where it is; {@link #startConeAnim} starts one. */
    public void setConeAnimActive(boolean v)     { this.coneAnimActive = v; }
    /** Counted down by the server tick. */
    public void setConeAnimTicksRemaining(int v) { this.coneAnimTicksRemaining = v; }


    /**
     * The brightness to build a looping animation (flicker/pulse) or fade around. While one is
     * already running the current brightness is mid-wave, so the running animation's base is used
     * instead; otherwise re-issuing the command would bake the wave into the base and stack brighter.
     * While a timeline plays it is the light's own level, not a frame. A light at 0 gives 1, and an
     * absorber (below 0) its own level.
     */
    public float getStableAnimBase() {
        FalloffProfile.Mode m = falloff.getMode();
        if ((m == FalloffProfile.Mode.FLICKER || m == FalloffProfile.Mode.PULSE)
                && falloff.getTargetBrightness() != 0f) {
            return falloff.getTargetBrightness();
        }
        if (animSeqPlaying && hasOwnLook()) return ownBrightness != 0f ? ownBrightness : 1f;
        return brightness != 0f ? brightness : 1f;
    }

    /**
     * Stops any brightness animation. A flicker or pulse ends at its base rather than mid-wave; one
     * with a base of 0 (which plays around 1) ends at the level its last tick set. A fade stops where it has got to. A parked flicker or pulse is dropped, so a
     * later fade in does not bring it back. The light keeps its waveform, phase and ease. A playing
     * timeline is left alone.
     */
    public void stopFalloffAnim() {
        FalloffProfile.Mode m = falloff.getMode();
        if ((m == FalloffProfile.Mode.FLICKER || m == FalloffProfile.Mode.PULSE)
                && falloff.getTargetBrightness() != 0f) {
            this.brightness = falloff.getTargetBrightness();
        }
        this.falloff = idleKeepingStyle();
        this.fadeRemainingTicks = 0;
        this.pausedFalloff = null;   // a stopped animation stays stopped through a later fade in
    }

    /**
     * Starts a flicker: a random level within {@code amplitude} of {@code base} every tick (a base of
     * 0 plays around 1), never crossing 0: around a level above 0 it never goes below 0, and around
     * an absorber (below 0) never above 0. Replaces a running flicker, pulse or fade, which is
     * not parked. The light keeps its waveform, phase and ease. A parked animation and a playing
     * timeline are left alone, except a flicker or pulse that a replaced fade was carrying, which
     * goes with the fade. A level a darken remembered is forgotten, as the light is lit again.
     * Commands and the API pass {@link #getStableAnimBase()} or a caller's own base. A base or
     * amplitude that is not a number or is infinite changes nothing.
     */
    public void startFlicker(float base, float amplitude) {
        startLooping(FalloffProfile.Mode.FLICKER, base, amplitude, 0);
    }

    /**
     * Starts a pulse: the light's waveform, one cycle every {@code periodTicks} (below 1 plays as 1),
     * swinging {@code amplitude} either side of {@code base} (a base of 0 plays around 1), never
     * crossing 0 (around an absorber, below 0, it never goes above 0), shifted by the light's phase offset. Replaces a running flicker, pulse or fade,
     * which is not parked. The light keeps its waveform, phase and ease. A parked animation and a
     * playing timeline are left alone, except a flicker or pulse that a replaced fade was carrying,
     * which goes with the fade. A level a darken remembered is forgotten, as the light is lit again.
     * A base or amplitude that is not a number or is infinite changes nothing.
     */
    public void startPulse(float base, float amplitude, int periodTicks) {
        startLooping(FalloffProfile.Mode.PULSE, base, amplitude, periodTicks);
    }

    private void startLooping(FalloffProfile.Mode mode, float base, float amplitude, int periodTicks) {
        if (!finite(base, amplitude)) return;
        // A fade in flight was carrying the parked flicker or pulse back; the new one replaces the
        // fade, so it replaces that one too, or a later toggle or fade in would bring the old back.
        if (falloff.getMode() == FalloffProfile.Mode.TRIGGERED && fadeRemainingTicks > 0) pausedFalloff = null;
        // The new flicker or pulse lights the light, so a level a darken remembered is stale now, as
        // restoreRemembering already treats it when the light is lit. Forgetting it here keeps it from
        // coming back after a later fadeto 0 has made the light dark again.
        forgetRememberedBrightness();
        FalloffProfile fp = new FalloffProfile(mode, 0, base, amplitude, periodTicks);
        copyStyle(falloff, fp);
        this.falloff = fp;
        this.fadeRemainingTicks = 0;   // the replaced fade's ticks must not outlive it
    }

    /** Fade with the ease the profile already carries (the editor's Ease dropdown, or the API's
     *  {@code ease(...)}); LINEAR unless something set one. Otherwise as
     *  {@link #startFade(float, int, FalloffProfile.EaseCurve)}, except that a parked flicker or
     *  pulse keeps its own ease. */
    public void startFade(float targetBrightness, int durationTicks) {
        if (!finite(targetBrightness)) return;
        float from = steadyLevel();   // before parking turns a running loop idle
        float carried = targetBrightness == 0f ? Float.NaN : loopBaseForFade();   // a fade to 0 carries none
        parkLoopingForFade(targetBrightness);
        beginFade(targetBrightness, durationTicks, falloff.getEaseCurve());
        fadeParkedBase = carried;
        fadeFromLevel = from;
    }

    /**
     * Starts a fade from the current brightness to {@code targetBrightness} over {@code durationTicks}
     * server ticks with this ease (null is LINEAR), which becomes the light's stored ease, a parked
     * flicker or pulse's included, as {@link #setStyle} sets it. Keeps the light's waveform and phase.
     * A fade to any level but 0 keeps a running flicker or pulse: it waits while the brightness fades
     * and then carries on around the new level, with its own amplitude, period, waveform and phase;
     * below 0 the light is an absorber, and the flicker or pulse swings around that level, never
     * above 0. A fade to 0 ends it, and one an earlier fade in flight was carrying, as setting the
     * brightness to 0 does. A flicker or pulse started
     * before the fade lands replaces the fade and the waiting one. Use at least 1 tick: a 0 tick
     * fade only lands at its target on the next server tick, so callers set the brightness directly
     * for an instant change. A target that is not a number or is infinite changes nothing.
     */
    public void startFade(float targetBrightness, int durationTicks, FalloffProfile.EaseCurve ease) {
        if (!finite(targetBrightness)) return;
        float from = steadyLevel();   // before parking turns a running loop idle
        float carried = targetBrightness == 0f ? Float.NaN : loopBaseForFade();   // a fade to 0 carries none
        parkLoopingForFade(targetBrightness);
        beginFade(targetBrightness, durationTicks, ease);
        fadeParkedBase = carried;
        fadeFromLevel = from;
        setStyle(null, Float.NaN, falloff.getEaseCurve());
    }

    /**
     * The light's level leaving aside a running flicker or pulse, a playing timeline and a fade in
     * flight: the effect's base when one runs, the light's own level under a timeline, where a fade
     * in flight is going (or, for one to dark, the level it started from), else the brightness.
     */
    public float steadyLevel() {
        FalloffProfile.Mode m = falloff.getMode();
        if ((m == FalloffProfile.Mode.FLICKER || m == FalloffProfile.Mode.PULSE) && falloff.getTargetBrightness() != 0f) {
            return falloff.getTargetBrightness();
        }
        if (animSeqPlaying && hasOwnLook()) return ownBrightness;
        if (m == FalloffProfile.Mode.TRIGGERED && fadeRemainingTicks > 0) {
            if (falloff.getTargetBrightness() != 0f) return falloff.getTargetBrightness();
            if (!Float.isNaN(fadeParkedBase) && pausedFalloff != null) return fadeParkedBase;
            return fadeFromLevel;
        }
        return brightness;
    }

    /**
     * A copy of the light's flicker or pulse: the one running, else the one a fade, a group toggle or
     * a darken has parked. Null when there is none. Changing the copy leaves the light alone.
     */
    public FalloffProfile steadyEffect() {
        FalloffProfile.Mode m = falloff.getMode();
        FalloffProfile src = m == FalloffProfile.Mode.FLICKER || m == FalloffProfile.Mode.PULSE ? falloff : pausedFalloff;
        if (src == null) return null;
        FalloffProfile copy = new FalloffProfile(src.getMode(), src.getDurationTicks(), src.getTargetBrightness(),
                src.getAmplitude(), src.getPeriodTicks());
        copyStyle(src, copy);
        return copy;
    }

    /**
     * Sets the brightness the way an explicit set should, for commands, the editor, presets and group
     * changes. A fade in flight stops: a flicker or pulse it was carrying back comes back around
     * {@code level}, or is dropped when that is 0. Only exactly 0 ends a running flicker or pulse
     * ({@link #endLoopsAtZero}); at any other level it carries on around {@code level}. Below 0 the
     * light is an absorber, and a flicker or pulse swings around that level, never above 0. A level a darken remembered is forgotten when the light ends
     * up lit, as relighting it by hand makes that level stale. A flicker, pulse or timeline a group
     * toggle or darken parked with no fade in flight stays parked. Under a playing or parked timeline
     * the level is also the light's own level, the one a stop goes back to. Like every setter, it
     * neither syncs nor saves on its own, and a level that is not a number or is infinite changes
     * nothing.
     */
    public void applyLevel(float level) {
        if (!finite(level)) return;
        if (falloff.getMode() == FalloffProfile.Mode.TRIGGERED) {
            FalloffProfile carried = fadeRemainingTicks > 0 ? pausedFalloff : null;
            cancelFade();
            if (carried != null) {
                pausedFalloff = null;
                if (level != 0f) {
                    carried.setTargetBrightness(level);
                    falloff = carried;
                }
            }
        }
        if (level == 0f) {
            endLoopsAtZero();
        } else if (falloff.getMode() == FalloffProfile.Mode.FLICKER || falloff.getMode() == FalloffProfile.Mode.PULSE) {
            falloff.setTargetBrightness(level);
        }
        if (level != 0f) forgetRememberedBrightness();
        // Under a playing or parked timeline the level set is the light's own level too, the one
        // its stop goes back to.
        if (hasOwnLook()) ownBrightness = level;
        brightness = level;
    }

    /**
     * The base of the flicker or pulse a fade starting now carries: the one running now, or the one
     * the fade in flight is already carrying. NaN for none, and for a loop with a base of 0 (which
     * plays around 1). A fade that ends up parking nothing, because it goes to 0, sets NaN rather
     * than this.
     */
    private float loopBaseForFade() {
        FalloffProfile.Mode m = falloff.getMode();
        if ((m == FalloffProfile.Mode.FLICKER || m == FalloffProfile.Mode.PULSE) && falloff.getTargetBrightness() != 0f) {
            return falloff.getTargetBrightness();
        }
        if (m == FalloffProfile.Mode.TRIGGERED && fadeRemainingTicks > 0 && pausedFalloff != null) return fadeParkedBase;
        return Float.NaN;
    }

    /**
     * A running flicker or pulse waits through a fade to any level but 0 instead of being lost to it:
     * parked here, it is put back when the fade lands ({@code LightFalloffHandler}), around that level.
     * A fade to 0 ends it instead (the fade replaces it), and also ends one an earlier fade in flight
     * was carrying. The darken and restore paths have parked it already and have no fade
     * in flight by now, so for them this changes nothing.
     */
    private void parkLoopingForFade(float targetBrightness) {
        FalloffProfile.Mode m = falloff.getMode();
        if (targetBrightness == 0f) {
            if (m == FalloffProfile.Mode.TRIGGERED && fadeRemainingTicks > 0) pausedFalloff = null;
            return;
        }
        if (m != FalloffProfile.Mode.FLICKER && m != FalloffProfile.Mode.PULSE) return;
        pausedFalloff = falloff;
        falloff = idleKeepingStyle();
    }

    /**
     * For a brightness set to 0: ends a running flicker or pulse where it is, and one a fade in
     * flight was carrying back, keeping the light's waveform, phase and ease. A flicker or pulse
     * paused by a group toggle or a scene stays paused, and a playing timeline is left alone.
     */
    public void endLoopsAtZero() {
        if (falloff.getMode() == FalloffProfile.Mode.TRIGGERED && fadeRemainingTicks > 0) pausedFalloff = null;
        endLoopingAnimHere();
    }

    private void beginFade(float targetBrightness, int durationTicks, FalloffProfile.EaseCurve ease) {
        this.fadeFromLevel = steadyLevel();
        this.fadeStartBrightness = this.brightness;
        this.fadeRemainingTicks = durationTicks;
        FalloffProfile fp = new FalloffProfile(FalloffProfile.Mode.TRIGGERED, durationTicks, targetBrightness, 0f, 0);
        copyStyle(falloff, fp);
        fp.setEaseCurve(ease);
        this.falloff = fp;
    }

    /** As {@link #startPositionFade(Vec3, int, FalloffProfile.EaseCurve)} at a steady speed. */
    public void startPositionFade(Vec3 target, int durationTicks) {
        startPositionFade(target, durationTicks, FalloffProfile.EaseCurve.LINEAR);
    }

    /**
     * Glides the position to {@code target} over {@code durationTicks} server ticks, shaped by the
     * ease (null means LINEAR, a steady speed); 0 ticks does nothing. Not saved: a restart leaves the
     * light where the last save caught it. A null target, or one with a part that is not a number or
     * is infinite, changes nothing.
     */
    public void startPositionFade(Vec3 target, int durationTicks, FalloffProfile.EaseCurve ease) {
        if (!finiteVec(target)) return;
        this.posFadeStartPos = this.position;
        this.posFadeTargetPos = target;
        this.posFadeDurationTicks = durationTicks;
        this.posFadeRemainingTicks = durationTicks;
        this.posFadeEase = ease != null ? ease : FalloffProfile.EaseCurve.LINEAR;
    }

    /**
     * Swings the aim to {@code target} (normalised) over {@code ticks} server ticks along the shortest
     * arc, shaped by the ease (null means LINEAR). At 0 ticks the aim jumps on the next tick. Not saved.
     * A null target, or one with a part that is not a number or is infinite, changes nothing.
     */
    public void startDirectionAnim(Vec3 target, int ticks, FalloffProfile.EaseCurve ease) {
        if (!finiteVec(target)) return;
        this.dirAnimStart = this.direction;
        this.dirAnimTarget = target.normalize();
        this.dirAnimDuration = ticks;
        this.dirAnimTicksRemaining = ticks;
        this.dirAnimEase = ease != null ? ease : FalloffProfile.EaseCurve.LINEAR;
        this.dirAnimActive = true;
    }

    /**
     * Opens or closes the cone half angle to {@code targetAngle} degrees (clamped to 1..179) over
     * {@code ticks} server ticks at a steady rate. At 0 ticks it jumps on the next tick. Not saved.
     * A target that is not a number or is infinite changes nothing.
     */
    public void startConeAnim(float targetAngle, int ticks) {
        if (!finite(targetAngle)) return;
        this.coneAnimStart = this.angle;
        this.coneAnimTarget = Math.max(1f, Math.min(179f, targetAngle));
        this.coneAnimDuration = ticks;
        this.coneAnimTicksRemaining = ticks;
        this.coneAnimActive = true;
    }

    /**
     * Replaces the timeline (null removes it), stopped at tick 0; the light goes back to the own
     * look the old one held. A parked playing state is not cleared.
     */
    public void setAnimSequence(AnimSequence seq) {
        releaseOwnLook(animSeqPlaying);
        this.animSequence = seq;
        this.animSeqTick = 0;
        this.animSeqPlaying = false;
    }

    // ---- scene looks ----

    /**
     * A scene's copy of how {@code src} looks now, for {@code /luminary scene capture} and
     * {@code scene addlight}. It is a light object that is never registered: its look (everything
     * {@link #copyPropertiesFrom} copies, plus position and aim) and, as its brightness and
     * brightness animation, the level and effect the light should come back to. For a light a scene
     * or fade out has darkened, and nothing has lit since, that is the level it remembers and the
     * flicker or pulse it paused, not the dark it sits at now; for a light mid-fade it is where the
     * fade is going. The dimension is kept too, so {@code scenes.json} records it, but
     * {@link #applySceneLook} does not bring it back. The timeline,
     * notes and tags are not kept.
     */
    public static LuminaryLight sceneSnapshotOf(LuminaryLight src) {
        LuminaryLight snap = new LuminaryLight(src.id, src.name, src.position);
        snap.copyPropertiesFrom(src);
        snap.dimension = src.dimension;
        snap.direction = src.direction;
        snap.brightness = src.sceneLevel();
        FalloffProfile effect = src.sceneEffect();
        FalloffProfile kept;
        if (effect != null) {
            kept = new FalloffProfile(effect.getMode(), 0, effect.getTargetBrightness(), effect.getAmplitude(), effect.getPeriodTicks());
        } else {
            kept = new FalloffProfile();
        }
        copyStyle(effect != null ? effect : src.falloff, kept);
        snap.falloff = kept;
        snap.pausedFalloff = null;
        snap.pausedSequencePlaying = false;
        snap.rememberedBrightness = Float.NaN;
        snap.animSequence = null;
        snap.ownBrightness = Float.NaN;   // no timeline, so no own look held for one
        snap.notes = "";
        snap.tags.clear();
        return snap;
    }

    /**
     * True when the remembered level still stands: the light is dark, or still fading to dark. Once
     * something has lit it again the level is stale, as {@link #restoreRemembering} treats it.
     */
    private boolean rememberedStillStands() {
        if (!hasRememberedBrightness()) return false;
        boolean fadingDark = falloff.getMode() == FalloffProfile.Mode.TRIGGERED && falloff.getTargetBrightness() == 0f;
        return !isLit() || fadingDark;
    }

    /** The level a scene should bring this light back to (see {@link #sceneSnapshotOf}). */
    private float sceneLevel() {
        if (rememberedStillStands()) return rememberedBrightness;
        FalloffProfile.Mode m = falloff.getMode();
        if ((m == FalloffProfile.Mode.FLICKER || m == FalloffProfile.Mode.PULSE) && falloff.getTargetBrightness() != 0f) {
            return falloff.getTargetBrightness();
        }
        // Not a frame of the timeline. An own level of 0 under it gives 1: the timeline lights the
        // light, and a level of 0 would leave the timeline parked when the scene comes back.
        if (animSeqPlaying && hasOwnLook()) return ownBrightness != 0f ? ownBrightness : 1f;
        if (m == FalloffProfile.Mode.TRIGGERED && fadeRemainingTicks > 0) return falloff.getTargetBrightness();
        return brightness;
    }

    /** The flicker or pulse a scene should bring back with the light: the one running, else one a
     *  darken paused or a fade to any level but 0 is carrying. Null for none. */
    private FalloffProfile sceneEffect() {
        FalloffProfile.Mode m = falloff.getMode();
        if (m == FalloffProfile.Mode.FLICKER || m == FalloffProfile.Mode.PULSE) return falloff;
        if (pausedFalloff == null) return null;
        if (rememberedStillStands()) return pausedFalloff;
        if (m == FalloffProfile.Mode.TRIGGERED && fadeRemainingTicks > 0 && falloff.getTargetBrightness() != 0f) return pausedFalloff;
        return null;
    }

    /**
     * Puts a scene's stored look ({@link #sceneSnapshotOf}) on this light: colour, type, shape,
     * falloff, multipliers, shadows, glass tint, gobo, FX, area size and roll, camera-relative, and
     * position and aim. An attached light keeps the position and aim its entity gives it, and a
     * tracking light keeps its aim. A timed move, aim swing or cone change in progress stops. The
     * brightness and effect are left to {@link #restoreLook}. Group, name, persistence, notes, tags,
     * lock, links, the timeline and the dimension are not touched: the position goes back in the
     * level the light is in now, so a look stored before lights had a dimension can't move it.
     */
    public void applySceneLook(LuminaryLight look) {
        this.type = look.type;
        setBaseColor(look.r, look.g, look.b);   // under a timeline it is the own colour that changes
        this.radius = look.radius;
        this.angle = look.angle;
        this.hardness = look.hardness;
        this.falloffMethod = look.falloffMethod;
        this.falloffExponent = look.falloffExponent;
        this.seedSpread = look.seedSpread;
        this.innerAngle = look.innerAngle;
        this.surfaceMul = look.surfaceMul;
        this.brightR = look.brightR; this.brightG = look.brightG; this.brightB = look.brightB;
        this.fogMul = look.fogMul;
        this.absoluteMul = look.absoluteMul;
        this.blockShadows = look.blockShadows;
        this.shadowMode = look.shadowMode;
        this.shadowBlockRange = look.shadowBlockRange;
        this.glassTint = look.glassTint;
        this.goboIndex = look.goboIndex;
        this.goboName = look.goboName;
        this.fx = look.fx;
        this.width = look.width; this.height = look.height; this.roll = look.roll;
        this.cameraRelative = look.cameraRelative;
        this.posFadeRemainingTicks = 0;
        this.dirAnimActive = false;
        this.coneAnimActive = false;
        if (attachedEntityId == null) this.position = look.position;
        if (attachedEntityId == null && trackedEntityId == null && look.direction != null) this.direction = look.direction;
    }

    /**
     * Brings the light to a scene's stored level and effect over {@code ticks} (at once when 0 or
     * below), fading from where it is now, from dark if it is dark. The effect, a flicker or pulse
     * or none, replaces whatever ran or was paused; it starts when the light reaches the level, for
     * any level but 0 (below 0 it swings around the absorber's level). Its waveform, phase and ease become the light's. A remembered level
     * is forgotten. A timeline a darken paused plays on once the light is back.
     */
    public void restoreLook(float level, FalloffProfile effect, int ticks) {
        forgetRememberedBrightness();
        cancelFade();
        // Under a playing or parked timeline the scene's level is the light's own level too. A level
        // of 0 leaves a parked timeline parked, and it keeps the own level it holds, as it does for
        // a brightness of 0, so a group toggle on or a fade back up still brings it back at that level.
        boolean keepsParkedLevel = level == 0f && pausedSequencePlaying && !animSeqPlaying && animSequence != null;
        if (hasOwnLook() && !keepsParkedLevel) ownBrightness = level;
        if (falloff.getMode() == FalloffProfile.Mode.FLICKER || falloff.getMode() == FalloffProfile.Mode.PULSE) {
            falloff = idleKeepingStyle();
        }
        pausedFalloff = null;
        if (effect != null) applyStyle(falloff, effect.getWaveformType(), effect.getPhaseOffset(), effect.getEaseCurve());
        FalloffProfile loop = null;
        if (effect != null && level != 0f
                && (effect.getMode() == FalloffProfile.Mode.FLICKER || effect.getMode() == FalloffProfile.Mode.PULSE)) {
            loop = new FalloffProfile(effect.getMode(), 0, level, effect.getAmplitude(), effect.getPeriodTicks());
            copyStyle(effect, loop);
        }
        if (ticks <= 0 || brightness == level) {
            brightness = level;
            if (loop != null) falloff = loop;
            if (level != 0f && pausedSequencePlaying) {
                if (animSequence != null) {
                    holdOwnLook();
                    animSeqPlaying = true;
                }
                pausedSequencePlaying = false;
            }
            return;
        }
        if (loop != null) pausedFalloff = loop;   // LightFalloffHandler starts it when the fade lands
        beginFade(level, ticks, falloff.getEaseCurve());
        fadeParkedBase = loop != null ? level : Float.NaN;
    }

    /**
     * Copies every editable property from {@code src}: looks, shape, falloff, shadows, gobo, FX,
     * group, persistence, notes, camera-relative, tags, the brightness animation with its style, the
     * parked animation and remembered level, and a deep copy of the timeline (stopped at tick 0; a
     * parked one stays parked, holding the source's own level and colour). A
     * fade in flight is copied as idle, at the brightness it had reached. Left alone: id, name,
     * position, dimension, scenes, lock, link, entity tracking and attachment, and any timed move,
     * aim swing or cone change.
     */
    public void copyPropertiesFrom(LuminaryLight src) {
        this.type = src.type;
        // The source's own colour and level, not a frame of a timeline playing over them; the copy's
        // timeline is stopped. This light's own look is dropped, not put back over what is copied.
        this.ownBrightness = Float.NaN;
        this.r = src.getBaseR(); this.g = src.getBaseG(); this.b = src.getBaseB();
        this.brightness = src.animSeqPlaying && src.hasOwnLook() ? src.ownBrightness : src.brightness;
        this.radius = src.radius;
        this.group = src.group;
        this.persistent = src.persistent;
        this.direction = src.direction;
        this.angle = src.angle;
        this.hardness = src.hardness;
        this.falloffMethod = src.falloffMethod;
        this.falloffExponent = src.falloffExponent;
        this.seedSpread = src.seedSpread;
        this.innerAngle = src.innerAngle;
        this.surfaceMul = src.surfaceMul;
        this.brightR = src.brightR; this.brightG = src.brightG; this.brightB = src.brightB;
        this.fogMul = src.fogMul;
        this.absoluteMul = src.absoluteMul;
        this.blockShadows = src.blockShadows;
        this.shadowMode = src.shadowMode;
        this.shadowBlockRange = src.shadowBlockRange;
        this.glassTint = src.glassTint;
        this.goboIndex = src.goboIndex;
        this.goboName = src.goboName;
        this.fx = src.fx;
        this.width = src.width; this.height = src.height; this.roll = src.roll;
        this.notes = src.notes;
        this.cameraRelative = src.cameraRelative;
        this.tags.clear();
        this.tags.putAll(src.tags);
        this.pausedSequencePlaying = src.pausedSequencePlaying;
        this.rememberedBrightness = src.rememberedBrightness;
        if (src.pausedFalloff != null) {
            FalloffProfile pf = src.pausedFalloff;
            FalloffProfile np = new FalloffProfile(pf.getMode(), pf.getDurationTicks(),
                    pf.getTargetBrightness(), pf.getAmplitude(), pf.getPeriodTicks());
            copyStyle(pf, np);
            this.pausedFalloff = np;
        } else {
            this.pausedFalloff = null;
        }

        // A TRIGGERED profile is a one-shot fade mid-flight: copy it as idle.
        FalloffProfile sf = src.falloff;
        FalloffProfile.Mode mode = sf.getMode() == FalloffProfile.Mode.TRIGGERED
                ? FalloffProfile.Mode.NONE : sf.getMode();
        FalloffProfile nf = new FalloffProfile(mode, sf.getDurationTicks(),
                sf.getTargetBrightness(), sf.getAmplitude(), sf.getPeriodTicks());
        copyStyle(sf, nf);
        this.falloff = nf;

        if (src.animSequence != null) {
            AnimSequence ns = new AnimSequence(src.animSequence.loop);
            ns.durationTicks = src.animSequence.durationTicks;
            for (AnimKeyframe kf : src.animSequence.keyframes) {
                AnimKeyframe c = new AnimKeyframe(kf.tickOffset, kf.brightness, kf.r, kf.g, kf.b, kf.ease);
                c.posX = kf.posX; c.posY = kf.posY; c.posZ = kf.posZ;
                c.dirX = kf.dirX; c.dirY = kf.dirY; c.dirZ = kf.dirZ;
                ns.keyframes.add(c);
            }
            setAnimSequence(ns);
            // A parked timeline is copied parked, with the own level and colour it holds, so the copy
            // comes back as the light does.
            if (src.pausedSequencePlaying && !src.animSeqPlaying && src.hasOwnLook()) {
                ownBrightness = src.ownBrightness;
                ownR = src.ownR; ownG = src.ownG; ownB = src.ownB;
            }
        } else {
            setAnimSequence(null);
        }
    }

    /**
     * Plays the timeline from tick 0, holding the light's own level and colour first; does nothing
     * without a timeline or with no keys. A timeline a park stopped plays from 0 too, and the park is
     * used up: the own level becomes the parked level, so a stop leaves a parked light dark.
     */
    public void startAnimSeq() {
        if (animSequence != null && !animSequence.keyframes.isEmpty()) {
            // Played again from a park: the own colour held still stands, but the level is the one
            // the light was parked at (dark after a brightness of 0 or a group toggle), so a stop
            // doesn't light it. Playing it uses up the park.
            if (!animSeqPlaying && hasOwnLook()) ownBrightness = getBaseBrightness();
            holdOwnLook();
            pausedSequencePlaying = false;
            animSeqPlaying = true;
            animSeqTick = 0;
        }
    }

    /**
     * Stops the timeline and puts the light back to the own level and colour it held (a parked
     * light stays dark), and clears a parked playing state, so a group toggle won't restart it.
     */
    public void stopAnimSeq() {
        releaseOwnLook(animSeqPlaying);
        animSeqPlaying = false;
        pausedSequencePlaying = false;
    }

    // Entity tracking: startTracking aims the light at the entity every server tick until stopTracking.
    // Not saved. The network id is resolved by the server tick, see trackedEntityNetId.
    /** The entity this light aims at, or null. Server only: clients get the network id instead. */
    public UUID getTrackedEntityId() { return trackedEntityId; }
    /** Aims at this entity from the next server tick, replacing any entity tracked before. */
    public void startTracking(UUID entityId) { this.trackedEntityId = entityId; }
    /** Leaves the aim where it is; the next server tick clears the network id and tells clients. */
    public void stopTracking() { this.trackedEntityId = null; }

    /** Network id of the tracked entity, or -1 when not tracking or it is not loaded. Synced, not saved. */
    public int getTrackedEntityNetId() { return trackedEntityNetId; }
    /** For the server tick, which keeps it up to date; -1 for none. */
    public void setTrackedEntityNetId(int id) { this.trackedEntityNetId = id; }

    /** Direction to render this frame: the client-smoothed / entity-tracked aim if it has been
     *  advanced, otherwise the authoritative direction. Used by the SSBO, shadow baker and wireframe. */
    public Vec3 getRenderDirection() { return renderDir != null ? renderDir : direction; }
    /** Client only, set once a frame on the render thread; null goes back to the stored direction. */
    public void setRenderDirection(Vec3 v) { this.renderDir = v; }

    /** Position to render this frame: the per-frame entity-attached position if the light is
     *  rigged to an entity, otherwise the authoritative position. Same consumers as renderDir. */
    public Vec3 getRenderPosition() { return renderPos != null ? renderPos : position; }
    /** Client only, set once a frame on the render thread; null goes back to the stored position. */
    public void setRenderPosition(Vec3 v) { this.renderPos = v; }

    // Attachment rig; units, defaults and null handling are on the fields.
    /** The entity the light rides, or null when not attached. Saved with the light. */
    public UUID getAttachedEntityId() { return attachedEntityId; }
    /** Offset from the entity's position in blocks; never null. */
    public Vec3 getAttachOffset() { return attachOffset; }
    /** Blocks; null means no offset. One with a part that is not a number or is infinite is ignored. */
    public void setAttachOffset(Vec3 v) {
        if (v == null) this.attachOffset = Vec3.ZERO;
        else if (finiteVec(v)) this.attachOffset = v;
    }
    /** True when the offset turns with the entity's yaw, false when it is fixed in world axes. */
    public boolean isAttachLocalOffset() { return attachLocalOffset; }
    /** Sets the flag only; the offset is not converted. */
    public void setAttachLocalOffset(boolean v) { this.attachLocalOffset = v; }
    /** How the light aims while attached; never null. */
    public AttachRot getAttachRot() { return attachRot; }
    /** Null means FIXED. RELATIVE also needs {@link #setAttachRelDir}. */
    public void setAttachRot(AttachRot v) { this.attachRot = v == null ? AttachRot.FIXED : v; }
    /** The RELATIVE aim in entity-local space (+Z = forward), or null when not set. */
    public Vec3 getAttachRelDir() { return attachRelDir; }
    /** Entity-local (+Z = forward), stored as given; with null, RELATIVE leaves the aim alone. One
     *  with a part that is not a number or is infinite is ignored. */
    public void setAttachRelDir(Vec3 v) { if (v == null || finiteVec(v)) this.attachRelDir = v; }
    /** Network id of the attached entity, or -1 when not attached or it is not loaded. Synced, not saved. */
    public int getAttachedEntityNetId() { return attachedEntityNetId; }
    /** For the server tick, which keeps it up to date; -1 for none. */
    public void setAttachedEntityNetId(int id) { this.attachedEntityNetId = id; }

    /**
     * The light rides this entity from the next server tick. Only the entity is set; offset, offset
     * mode and aim mode have their own setters.
     */
    public void startAttach(UUID entityId) { this.attachedEntityId = entityId; }
    /**
     * Ends the attachment and leaves the light where it is. Clears the network id and relative aim;
     * offset, mode and angle offsets are kept.
     */
    public void stopAttach() {
        this.attachedEntityId = null;
        this.attachedEntityNetId = -1;
        this.attachRelDir = null;
    }

    /** Extra aim yaw in degrees for RELATIVE and HEADLAMP; positive swings the beam right. */
    public float getAttachYawOff() { return attachYawOff; }
    /** Extra aim pitch in degrees for RELATIVE and HEADLAMP; positive tilts the beam down. */
    public float getAttachPitchOff() { return attachPitchOff; }
    /** Degrees, stored as given; see the {@code attachYawOff} field. Ignored when either is not a
     *  number or is infinite. */
    public void setAttachAngleOffsets(float yawDeg, float pitchDeg) {
        if (!finite(yawDeg, pitchDeg)) return;
        this.attachYawOff = yawDeg;
        this.attachPitchOff = pitchDeg;
    }

    // --- shared rig maths (used by the server tick and the client per-frame rig) -----------------

    /**
     * Unit aim vector from pitch and yaw in degrees, Minecraft's convention: yaw 0 faces +Z (south)
     * and 90 faces -X (west); negative pitch looks up.
     */
    public static Vec3 dirFromAngles(float pitchDeg, float yawDeg) {
        double p = Math.toRadians(pitchDeg);
        double y = Math.toRadians(yawDeg);
        double cp = Math.cos(p);
        return new Vec3(-Math.sin(y) * cp, -Math.sin(p), Math.cos(y) * cp);
    }

    /** Swings an aim vector by extra yaw/pitch degrees and returns a unit vector. Pitch is clamped
     *  to 89.9 degrees either way so the beam can't flip over the top. Returns {@code dir} itself
     *  when both offsets are zero. */
    public static Vec3 applyAngleOffset(Vec3 dir, float yawOffDeg, float pitchOffDeg) {
        if (yawOffDeg == 0f && pitchOffDeg == 0f) return dir;
        double horiz = Math.sqrt(dir.x * dir.x + dir.z * dir.z);
        float yawDeg   = (float) Math.toDegrees(Math.atan2(-dir.x, dir.z));
        float pitchDeg = (float) Math.toDegrees(Math.atan2(-dir.y, horiz));
        float p = Math.max(-89.9f, Math.min(89.9f, pitchDeg + pitchOffDeg));
        return dirFromAngles(p, yawDeg + yawOffDeg);
    }
}
