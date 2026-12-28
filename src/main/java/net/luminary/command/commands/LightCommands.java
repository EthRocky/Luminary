package net.luminary.command.commands;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.luminary.io.ImportExportManager;
import net.luminary.util.ColorParser;
import net.luminary.util.Dimensions;
import net.luminary.util.KelvinConverter;
import net.luminary.util.Plural;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.luminary.light.LightFx;
import net.luminary.light.LightManager;
import net.luminary.light.LightNames;
import net.luminary.light.LuminaryLight;
import java.util.Locale;

import java.util.Optional;

/**
 * /luminary light - everything about one light: create, delete, copy and list it, set its look,
 * shape, falloff, shadows, gobo and FX, start fades, flickers, pulses and timed moves, track or ride
 * an entity, link it to a partner, lock it, solo it, tag it, play its timeline, and export or import
 * it. Lights are named and matched ignoring case; tag keys and values are matched exactly. A locked
 * light refuses every change made here except lock, unlock, notes and tags; it can still be copied,
 * deleted, soloed, exported and teleported to. Each change syncs and saves through
 * {@code LightManager}. A light belongs to one dimension: create puts it in the one the command runs
 * in, list shows each light's, and setdimension moves it to another.
 */
public class LightCommands {

    private static final SuggestionProvider<CommandSourceStack> LIGHT_NAMES = CommandSupport.suggest((ctx, builder) -> {
        LightManager m = LightManager.get();
        if (m != null) m.getAllLights().forEach(l -> builder.suggest(StringArgumentType.escapeIfRequired(l.getName())));
        return builder.buildFuture();
    });

    /** The names of the lights deleted since the server started that restore can bring back. */
    private static final SuggestionProvider<CommandSourceStack> DELETED_NAMES = CommandSupport.suggest((ctx, builder) -> {
        LightManager m = LightManager.get();
        if (m != null) m.getDeleted().forEach(d -> builder.suggest(StringArgumentType.escapeIfRequired(d.name())));
        return builder.buildFuture();
    });

    /** Built-in gobo names in the client gobo library's order: index 0 is blinds. */
    static final java.util.List<String> BUILTIN_GOBOS = java.util.List.of("blinds", "window", "leaves", "dots");

    /** none, the built-in gobos, and every gobo image the server holds. */
    static final SuggestionProvider<CommandSourceStack> GOBO_PATTERNS = CommandSupport.suggest((ctx, builder) -> {
        builder.suggest("none");
        BUILTIN_GOBOS.forEach(builder::suggest);
        net.luminary.projector.ProjectorAssets.getAll().keySet().forEach(builder::suggest);
        return builder.buildFuture();
    });

    /** Existing group names, and "none" for no group. */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestGroups(
            CommandContext<CommandSourceStack> ctx, com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        builder.suggest(LightNames.NO_GROUP);
        net.luminary.group.LightGroupManager gm = net.luminary.group.LightGroupManager.get();
        if (gm != null) gm.listGroups().forEach(g -> builder.suggest(StringArgumentType.escapeIfRequired(g)));
        return builder.buildFuture();
    }

    /** Every tag key some light carries. */
    private static final SuggestionProvider<CommandSourceStack> TAG_KEYS = CommandSupport.suggest((ctx, builder) -> {
        LightManager m = LightManager.get();
        if (m == null) return builder.buildFuture();
        java.util.Set<String> keys = new java.util.TreeSet<>();
        for (LuminaryLight l : m.getAllLights()) keys.addAll(l.getTags().keySet());
        keys.forEach(k -> builder.suggest(StringArgumentType.escapeIfRequired(k)));
        return builder.buildFuture();
    });

    /** The tag keys of the light named earlier in the command. */
    private static final SuggestionProvider<CommandSourceStack> OWN_TAG_KEYS = CommandSupport.suggest((ctx, builder) -> {
        LightManager m = LightManager.get();
        String name = typedBefore(ctx, "name");
        if (m != null && name != null) m.getLightByName(name).ifPresent(l ->
                new java.util.TreeSet<>(l.getTags().keySet())
                        .forEach(k -> builder.suggest(StringArgumentType.escapeIfRequired(k))));
        return builder.buildFuture();
    });

    /** Every value some light's tag of the key named earlier in the command has, in quotes where it would
     *  read back as something else without them. */
    private static final SuggestionProvider<CommandSourceStack> TAG_VALUES = CommandSupport.suggest((ctx, builder) -> {
        LightManager m = LightManager.get();
        String key = typedBefore(ctx, "key");
        if (m == null || key == null) return builder.buildFuture();
        java.util.Set<String> values = new java.util.TreeSet<>();
        for (LuminaryLight l : m.getAllLights()) if (l.getTag(key) != null) values.add(l.getTag(key));
        values.forEach(v -> builder.suggest(tagValue(v).equals(v) ? v : StringArgumentType.escapeIfRequired(v)));
        return builder.buildFuture();
    });

    /** A string argument typed earlier in the command, also under {@code /execute ... run}, where it is not
     *  in the context Tab is given but in its last child. Null when it isn't there. */
    private static String typedBefore(CommandContext<CommandSourceStack> ctx, String argument) {
        try {
            return StringArgumentType.getString(ctx.getLastChild(), argument);
        } catch (IllegalArgumentException notThere) {
            return null;
        }
    }

    /** Enum constants as command words: EASE_IN_OUT reads ease_in_out. */
    static java.util.List<String> lowerNames(Enum<?>[] values) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (Enum<?> v : values) out.add(v.name().toLowerCase(Locale.ROOT));
        return out;
    }

    /** The constant a command word names, ignoring case, or null. */
    static <E extends Enum<E>> E parseEnum(Class<E> type, String given) {
        try {
            return Enum.valueOf(type, given.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }


    /** Adds the {@code light} branch to {@code root}, which already needs permission level 2. */
    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("light")
                .then(Commands.literal("list")
                        .executes(LightCommands::list)
                        // Only the lights of the dimension the command runs in, or of the one named.
                        .then(Commands.literal("here")
                                .executes(ctx -> listIn(ctx, Dimensions.of(ctx.getSource()))))
                        .then(Commands.literal("in")
                                .then(Commands.argument("dimension", DimensionArgument.dimension())
                                        .executes(ctx -> listIn(ctx,
                                                DimensionArgument.getDimension(ctx, "dimension").dimension()))))
                        .then(Commands.literal("tag")
                                .then(Commands.argument("key", StringArgumentType.string())
                                        .suggests(TAG_KEYS)
                                        .executes(ctx -> listTagged(ctx, null))
                                        .then(Commands.argument("value", StringArgumentType.greedyString())
                                                .suggests(TAG_VALUES)
                                                .executes(ctx -> listTagged(ctx,
                                                        tagValue(StringArgumentType.getString(ctx, "value"))))))))

                // Without a name the light gets the next free "lightN" name, as + Add does.
                .then(Commands.literal("create")
                        .executes(ctx -> create(ctx, null))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> create(ctx, StringArgumentType.getString(ctx, "name")))))

                // A light's id works too, so the editor's undo can name the light it made. remove is
                // the same command under another word.
                .then(deleteNode("delete"))
                .then(deleteNode("remove"))

                // Brings back a light deleted since the server started, by name or id.
                .then(Commands.literal("restore")
                        .then(Commands.argument("light", StringArgumentType.string())
                                .suggests(DELETED_NAMES)
                                .executes(LightCommands::restore)))

                .then(Commands.literal("rename")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("newName", StringArgumentType.string())
                                        .executes(CommandSupport.unlocked(LightCommands::rename)))))

                .then(Commands.literal("setcolor")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("color", StringArgumentType.greedyString())
                                        .executes(CommandSupport.unlocked(LightCommands::setColor)))))

                .then(Commands.literal("setkelvin")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("kelvin", IntegerArgumentType.integer(1000, 12000))
                                        .executes(CommandSupport.unlocked(LightCommands::setKelvin)))))

                .then(Commands.literal("setbrightness")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", FloatArgumentType.floatArg())
                                        .executes(CommandSupport.unlocked(LightCommands::setBrightness)))))

                .then(Commands.literal("setradius")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 256f))
                                        .executes(CommandSupport.unlocked(LightCommands::setRadius)))))

                .then(Commands.literal("setglasstint")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", FloatArgumentType.floatArg(0.01f, 3f))
                                        .executes(CommandSupport.unlocked(LightCommands::setGlassTint)))))

                .then(Commands.literal("setsurfacemul")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 10f))
                                        .executes(CommandSupport.unlocked(LightCommands::setSurfaceMul)))))

                .then(Commands.literal("setfogmul")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 10f))
                                        .executes(CommandSupport.unlocked(LightCommands::setFogMul)))))

                .then(Commands.literal("setbrightrgb")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("r", FloatArgumentType.floatArg(0f, 10f))
                                        .then(Commands.argument("g", FloatArgumentType.floatArg(0f, 10f))
                                                .then(Commands.argument("b", FloatArgumentType.floatArg(0f, 10f))
                                                        .executes(CommandSupport.unlocked(LightCommands::setBrightRgb)))))))

                // FX values go past the editor slider's top here too, up to LightFx's safety caps.
                .then(fxBool("setflare", LightFx::withFlare, "lens flare"))
                .then(fxFloat("setflarescale", LightFx.SCALE_MIN, LightFx.SCALE_CAP, LightFx::withFlareScale, "flare scale"))
                .then(fxFloat("setflarelength", LightFx.STRETCH_MIN, LightFx.STRETCH_CAP, LightFx::withFlareLength, "flare length"))
                .then(fxFloat("setflarewidth", LightFx.STRETCH_MIN, LightFx.STRETCH_CAP, LightFx::withFlareWidth, "flare width"))
                .then(Commands.literal("setflarerays")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", IntegerArgumentType.integer(0, LightFx.RAYS_CAP))
                                        .executes(ctx -> {
                                            int v = IntegerArgumentType.getInteger(ctx, "value");
                                            return setFx(ctx, fx -> fx.withFlareRays(v), "flare rays", String.valueOf(v));
                                        }))))
                .then(fxBool("setdust", LightFx::withDust, "dust"))
                .then(fxFloat("setdustdensity", LightFx.DENSITY_MIN, LightFx.DENSITY_CAP, LightFx::withDustDensity, "dust density"))
                .then(fxFloat("setdustsize", LightFx.SIZE_MIN, LightFx.SIZE_CAP, LightFx::withDustSize, "dust size"))
                .then(fxBool("setsss", LightFx::withSss, "subsurface"))
                .then(fxFloat("setsssamount", 0f, LightFx.AMOUNT_CAP, LightFx::withSssAmount, "subsurface amount"))

                .then(Commands.literal("setabsolutemul")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 1f))
                                        .executes(CommandSupport.unlocked(LightCommands::setAbsoluteMul)))))

                .then(Commands.literal("setposition")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                // Where the command runs from, in its dimension: the player's feet,
                                // or any place execute positioned or execute in gives it.
                                .then(Commands.literal("here")
                                        .executes(CommandSupport.unlocked(LightCommands::setPositionHere)))
                                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                        .executes(CommandSupport.unlocked(LightCommands::setPosition)))))))

                // Moves the light to another dimension at the same x, y and z.
                .then(Commands.literal("setdimension")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("dimension", DimensionArgument.dimension())
                                        .executes(CommandSupport.unlocked(LightCommands::setDimension)))))

                .then(Commands.literal("setpersistent")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", BoolArgumentType.bool())
                                        .executes(CommandSupport.unlocked(LightCommands::setPersistent)))))

                .then(Commands.literal("setblockshadows")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", BoolArgumentType.bool())
                                        .executes(CommandSupport.unlocked(LightCommands::setBlockShadows)))))

                .then(Commands.literal("setshadowmode")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("mode", StringArgumentType.word())
                                        .suggests(CommandSupport.suggest((c, b) -> { b.suggest("none"); b.suggest("entities"); b.suggest("blocks"); b.suggest("both"); return b.buildFuture(); }))
                                        .executes(CommandSupport.unlocked(LightCommands::setShadowMode)))))

                .then(Commands.literal("setgroup")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("group", StringArgumentType.string())
                                        .suggests(CommandSupport.suggest(LightCommands::suggestGroups))
                                        .executes(CommandSupport.unlocked(LightCommands::setGroup)))))

                .then(Commands.literal("cleargroup")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(CommandSupport.unlocked(LightCommands::clearGroup))))

                .then(Commands.literal("fadein")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                        .executes(CommandSupport.unlocked(LightCommands::fadeIn)))))

                .then(Commands.literal("fadeout")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                        .executes(CommandSupport.unlocked(LightCommands::fadeOut)))))

                .then(Commands.literal("fadeto")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("targetBrightness", FloatArgumentType.floatArg())
                                        .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                                .executes(CommandSupport.unlocked(LightCommands::fadeTo))))))

                // fadeorigin is the lowercase form, like every other command word. fadeOrigin works too,
                // so functions written for it still load; both run the same handler and lock check.
                .then(fadeOriginNode("fadeOrigin"))
                .then(fadeOriginNode("fadeorigin"))

                .then(Commands.literal("flicker")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("amplitude", FloatArgumentType.floatArg(0f, 2f))
                                        .executes(CommandSupport.unlocked(LightCommands::flicker)))))

                .then(Commands.literal("pulse")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("amplitude", FloatArgumentType.floatArg(0f, 2f))
                                        .then(Commands.argument("periodTicks", IntegerArgumentType.integer(1))
                                                .executes(CommandSupport.unlocked(LightCommands::pulse))))))

                .then(Commands.literal("animstop")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(CommandSupport.unlocked(LightCommands::animStop))))

                // Waveform, phase and ease belong to the light and carry across its flicker, pulse
                // and fades (an ease given to animate brightness replaces the ease), as the Anim
                // tab's controls do. A paused flicker or pulse, such as one a scene deactivate or
                // group toggle took dark, takes them too.
                .then(Commands.literal("setwaveform")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("waveform", StringArgumentType.word())
                                        .suggests(CommandSupport.words(lowerNames(LuminaryLight.FalloffProfile.WaveformType.values())))
                                        .executes(CommandSupport.unlocked(LightCommands::setWaveform)))))

                .then(Commands.literal("setphase")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 1f))
                                        .executes(CommandSupport.unlocked(LightCommands::setPhase)))))

                .then(Commands.literal("setease")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("ease", StringArgumentType.word())
                                        .suggests(CommandSupport.words(lowerNames(LuminaryLight.FalloffProfile.EaseCurve.values())))
                                        .executes(CommandSupport.unlocked(LightCommands::setEase)))))

                .then(Commands.literal("settype")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("type", StringArgumentType.word())
                                        .suggests(CommandSupport.words(lowerNames(LuminaryLight.Type.values())))
                                        .executes(CommandSupport.unlocked(LightCommands::setType)))))

                .then(Commands.literal("setdirection")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                        .executes(CommandSupport.unlocked(LightCommands::setDirection)))))))

                // The Shape tab's Yaw and Pitch: Minecraft's own convention, yaw 0 faces south,
                // pitch -90 straight up.
                .then(Commands.literal("setaim")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("yaw", FloatArgumentType.floatArg(-180f, 180f))
                                        .then(Commands.argument("pitch", FloatArgumentType.floatArg(-90f, 90f))
                                                .executes(CommandSupport.unlocked(LightCommands::setAim))))))

                .then(Commands.literal("setangle")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("degrees", FloatArgumentType.floatArg(1f, 179f))
                                        .executes(CommandSupport.unlocked(LightCommands::setAngle)))))

                .then(Commands.literal("setinnerangle")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("degrees", FloatArgumentType.floatArg(0f, 179f))
                                        .executes(CommandSupport.unlocked(LightCommands::setInnerAngle)))))

                .then(Commands.literal("sethardness")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 1f))
                                        .executes(CommandSupport.unlocked(LightCommands::setHardness)))))

                .then(Commands.literal("setfalloffexp")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", FloatArgumentType.floatArg(0.1f, 10f))
                                        .executes(CommandSupport.unlocked(LightCommands::setFalloffExp)))))

                .then(Commands.literal("setfalloffmethod")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("method", StringArgumentType.word())
                                        .suggests(CommandSupport.suggest((c, b) -> { b.suggest("recommended"); b.suggest("custom"); return b.buildFuture(); }))
                                        .executes(CommandSupport.unlocked(LightCommands::setFalloffMethod)))))

                .then(Commands.literal("setspread")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 32f))
                                        .executes(CommandSupport.unlocked(LightCommands::setSpread)))))

                .then(Commands.literal("resetfalloff")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(CommandSupport.unlocked(LightCommands::resetFalloff))))

                .then(Commands.literal("setsize")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("width", FloatArgumentType.floatArg(0f, 256f))
                                        .then(Commands.argument("height", FloatArgumentType.floatArg(0f, 256f))
                                                .executes(CommandSupport.unlocked(LightCommands::setSize))))))

                .then(Commands.literal("setroll")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("degrees", FloatArgumentType.floatArg(-180f, 180f))
                                        .executes(CommandSupport.unlocked(LightCommands::setRoll)))))

                .then(Commands.literal("setcamerarelative")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", BoolArgumentType.bool())
                                        .executes(CommandSupport.unlocked(LightCommands::setCameraRelative)))))

                .then(Commands.literal("setshadowblockrange")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 64f))
                                        .executes(CommandSupport.unlocked(LightCommands::setShadowBlockRange)))))

                .then(Commands.literal("setgobo")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("pattern", StringArgumentType.greedyString())
                                        .suggests(GOBO_PATTERNS)
                                        .executes(CommandSupport.unlocked(LightCommands::setGobo)))))

                .then(Commands.literal("trackentity")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("entity", EntityArgument.entity())
                                        .executes(CommandSupport.unlocked(LightCommands::trackEntity)))))

                .then(Commands.literal("trackstop")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(CommandSupport.unlocked(LightCommands::trackStop))))

                .then(Commands.literal("attach")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("entity", EntityArgument.entity())
                                        .executes(CommandSupport.unlocked(LightCommands::attach))
                                        .then(Commands.argument("ox", FloatArgumentType.floatArg())
                                                .then(Commands.argument("oy", FloatArgumentType.floatArg())
                                                        .then(Commands.argument("oz", FloatArgumentType.floatArg())
                                                                .executes(CommandSupport.unlocked(LightCommands::attach))))))))

                .then(Commands.literal("attachoffset")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("ox", FloatArgumentType.floatArg())
                                        .then(Commands.argument("oy", FloatArgumentType.floatArg())
                                                .then(Commands.argument("oz", FloatArgumentType.floatArg())
                                                        .executes(ctx -> attachOffset(ctx, null))
                                                        .then(Commands.literal("local")
                                                                .executes(ctx -> attachOffset(ctx, true)))
                                                        .then(Commands.literal("world")
                                                                .executes(ctx -> attachOffset(ctx, false))))))))

                .then(Commands.literal("attachmode")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("mode", StringArgumentType.word())
                                        .suggests(CommandSupport.suggest((c, b) -> { b.suggest("fixed"); b.suggest("relative"); b.suggest("headlamp"); return b.buildFuture(); }))
                                        .executes(CommandSupport.unlocked(LightCommands::attachMode)))))

                .then(Commands.literal("attachangles")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("yawOff", FloatArgumentType.floatArg(-180f, 180f))
                                        .then(Commands.argument("pitchOff", FloatArgumentType.floatArg(-90f, 90f))
                                                .executes(CommandSupport.unlocked(LightCommands::attachAngles))))))

                .then(Commands.literal("detach")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(CommandSupport.unlocked(LightCommands::detach))))

                .then(Commands.literal("copy")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(LightCommands::copy)))

                // The editor's Copy Props and Paste in one step.
                .then(Commands.literal("copyprops")
                        .then(Commands.argument("source", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("target", StringArgumentType.string())
                                        .suggests(LIGHT_NAMES)
                                        .executes(CommandSupport.unlocked("target", LightCommands::copyProps)))))

                // "all" adds the lines with what the one-line info leaves out.
                .then(Commands.literal("info")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(ctx -> info(ctx, false))
                                .then(Commands.literal("all")
                                        .executes(ctx -> info(ctx, true)))))

                .then(Commands.literal("link")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("target", StringArgumentType.string())
                                        .suggests(LIGHT_NAMES)
                                        .executes(LightCommands::link))))

                .then(Commands.literal("unlink")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(LightCommands::unlink)))

                // The editor copies each edit on a linked light to its partner; a command changes only
                // the light it names, and this copies the same settings across afterwards.
                .then(Commands.literal("syncpartner")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(LightCommands::syncPartner)))

                // The editor's TP button: to the light, in the light's dimension.
                .then(Commands.literal("tp")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(ctx -> teleport(ctx, null))
                                .then(Commands.argument("targets", EntityArgument.entities())
                                        .executes(ctx -> teleport(ctx, EntityArgument.getEntities(ctx, "targets"))))))

                .then(Commands.literal("lock")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(LightCommands::lock)))

                .then(Commands.literal("unlock")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(LightCommands::unlock)))

                .then(Commands.literal("setnotes")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("text", StringArgumentType.greedyString())
                                        .executes(ctx -> setNotes(ctx, StringArgumentType.getString(ctx, "text"))))))

                .then(Commands.literal("clearnotes")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(ctx -> setNotes(ctx, ""))))

                // One more line at the end of the notes. Notes are no edit to the light itself, so a
                // locked light takes it, as it takes setnotes.
                .then(Commands.literal("addnote")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("text", StringArgumentType.greedyString())
                                        .executes(LightCommands::addNote))))

                // Tags label a light, as notes do, so a locked light takes them too. The API agrees.
                .then(Commands.literal("settag")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("key", StringArgumentType.string())
                                        .suggests(TAG_KEYS)
                                        .then(Commands.argument("value", StringArgumentType.greedyString())
                                                .suggests(TAG_VALUES)
                                                .executes(LightCommands::setTag)))))

                .then(Commands.literal("cleartag")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.argument("key", StringArgumentType.string())
                                        .suggests(OWN_TAG_KEYS)
                                        .executes(LightCommands::clearTag))))

                // Without a light it says which light is soloed for everyone.
                .then(Commands.literal("solo")
                        .executes(LightCommands::soloShow)
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(LightCommands::solo)))

                .then(Commands.literal("unsolo")
                        .executes(LightCommands::unsolo))

                // animate <subcommand>
                .then(Commands.literal("animate")
                        .then(Commands.literal("position")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .suggests(LIGHT_NAMES)
                                        .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                                        .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                                .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                                                        .executes(ctx -> animatePosition(ctx, "LINEAR"))
                                                                        .then(Commands.argument("ease", StringArgumentType.word())
                                                                                .suggests(CommandSupport.words(lowerNames(LuminaryLight.FalloffProfile.EaseCurve.values())))
                                                                                .executes(ctx -> animatePosition(ctx,
                                                                                        StringArgumentType.getString(ctx, "ease"))))))))))
                        .then(Commands.literal("direction")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .suggests(LIGHT_NAMES)
                                        .then(Commands.argument("dx", DoubleArgumentType.doubleArg(-1, 1))
                                                .then(Commands.argument("dy", DoubleArgumentType.doubleArg(-1, 1))
                                                        .then(Commands.argument("dz", DoubleArgumentType.doubleArg(-1, 1))
                                                                .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                                                        .executes(ctx -> animateDirection(ctx, "LINEAR"))
                                                                        .then(Commands.argument("ease", StringArgumentType.word())
                                                                                .suggests(CommandSupport.words(lowerNames(LuminaryLight.FalloffProfile.EaseCurve.values())))
                                                                                .executes(ctx -> animateDirection(ctx,
                                                                                        StringArgumentType.getString(ctx, "ease"))))))))))
                        .then(Commands.literal("cone")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .suggests(LIGHT_NAMES)
                                        .then(Commands.argument("degrees", FloatArgumentType.floatArg(1f, 179f))
                                                .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                                        .executes(CommandSupport.unlocked(LightCommands::animateCone))))))
                        .then(Commands.literal("brightness")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .suggests(LIGHT_NAMES)
                                        .then(Commands.argument("target", FloatArgumentType.floatArg())
                                                .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                                        .executes(ctx -> animateBrightness(ctx, null))
                                                        .then(Commands.argument("ease", StringArgumentType.word())
                                                                .suggests(CommandSupport.words(lowerNames(LuminaryLight.FalloffProfile.EaseCurve.values())))
                                                                .executes(ctx -> animateBrightness(ctx,
                                                                        StringArgumentType.getString(ctx, "ease")))))))))

                // animation play/stop
                .then(Commands.literal("animation")
                        .then(Commands.literal("play")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .suggests(LIGHT_NAMES)
                                        .executes(CommandSupport.unlocked(LightCommands::animationPlay))))
                        .then(Commands.literal("stop")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .suggests(LIGHT_NAMES)
                                        .executes(CommandSupport.unlocked(LightCommands::animationStop)))))

                // keyframe timeline editing: timeline <subcommand> <name> ...
                .then(TimelineCommands.build())

                // per-light export: clipboard (no filename) or file
                .then(Commands.literal("export")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(LightCommands::exportLightClipboard)
                                .then(Commands.argument("filename", StringArgumentType.word())
                                        .executes(LightCommands::exportLightFile))))

                // per-light import from file
                .then(Commands.literal("importlight")
                        .then(Commands.argument("filename", StringArgumentType.word())
                                .executes(LightCommands::importLightFile))));
    }


    private static int list(CommandContext<CommandSourceStack> ctx) {
        LightManager m = LightManager.get();
        if (m == null) { ctx.getSource().sendFailure(Component.literal("Light manager not available.")); return 0; }

        var lights = m.getAllLights();
        if (lights.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No lights."), false);
            return 0;
        }
        net.minecraft.server.MinecraftServer server = ctx.getSource().getServer();
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(Plural.of(lights.size(), "light") + " (" + dimCounts(server, m, lights) + "):");
        for (LuminaryLight l : lights) lines.add(listRow(l, server));
        CommandSupport.sendLines(ctx.getSource(), lines);
        return lights.size();
    }

    /** The lights of one dimension, for {@code list here} and {@code list in}. Returns how many. */
    private static int listIn(CommandContext<CommandSourceStack> ctx, ResourceKey<Level> dimension) {
        LightManager m = LightManager.get();
        if (m == null) { ctx.getSource().sendFailure(Component.literal("Light manager not available.")); return 0; }

        net.minecraft.server.MinecraftServer server = ctx.getSource().getServer();
        String where = Dimensions.shortName(dimension);
        java.util.List<LuminaryLight> found = m.lightsIn(dimension);
        if (found.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No lights in " + where + "."), false);
            return 0;
        }
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(Plural.of(found.size(), "light") + " in " + where + ":");
        for (LuminaryLight l : found) lines.add(listRow(l, server));
        CommandSupport.sendLines(ctx.getSource(), lines);
        return found.size();
    }

    /** One light as a row of a list, with its dimension after its position. */
    private static String listRow(LuminaryLight l, net.minecraft.server.MinecraftServer server) {
        Vec3 p = l.getPosition();
        return String.format(Locale.ROOT,
                "  %s  [%s]  pos=(%.1f, %.1f, %.1f)  dim=%s  rgb=(%.2f, %.2f, %.2f)  brightness=%.2f  r=%.1f%s",
                l.getName(), l.getType().name(),
                p.x, p.y, p.z, dimLabel(server, l.getDimension()),
                l.getR(), l.getG(), l.getB(),
                l.getBrightness(), l.getRadius(),
                l.isPersistent() ? "  [persistent]" : "");
    }

    /** The dimension's short name ({@link Dimensions#shortName}), with "(not on this server)" when
     *  this server has no such level, so a light there reaches no one until setdimension moves it. */
    private static String dimLabel(net.minecraft.server.MinecraftServer server, ResourceKey<Level> dimension) {
        String name = Dimensions.shortName(dimension);
        return server != null && server.getLevel(dimension) == null ? name + " (not on this server)" : name;
    }

    /** How many of {@code lights} each dimension holds, as "overworld 3, the_nether 1". */
    private static String dimCounts(net.minecraft.server.MinecraftServer server, LightManager m,
                                    java.util.Collection<LuminaryLight> lights) {
        java.util.StringJoiner parts = new java.util.StringJoiner(", ");
        m.countByDimension(lights).forEach((dim, n) -> {
            boolean missing = server != null && server.getLevel(dim) == null;
            parts.add(Dimensions.shortName(dim) + " " + n + (missing ? " (not on this server)" : ""));
        });
        return parts.toString();
    }

    /** The lights carrying the tag {@code key}, or only those whose value is {@code value} when that is
     *  not null, each with the tag at the end of its row. Returns how many. */
    private static int listTagged(CommandContext<CommandSourceStack> ctx, String value) {
        LightManager m = LightManager.get();
        if (m == null) { ctx.getSource().sendFailure(Component.literal("Light manager not available.")); return 0; }

        String key = StringArgumentType.getString(ctx, "key");
        String what = "the tag " + oneLine(key) + (value == null ? "" : "=" + oneLine(value));
        java.util.List<LuminaryLight> found = new java.util.ArrayList<>();
        for (LuminaryLight l : m.getAllLights()) {
            String v = l.getTag(key);
            if (v != null && (value == null || v.equals(value))) found.add(l);
        }
        if (found.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No lights with " + what + "."), false);
            return 0;
        }
        net.minecraft.server.MinecraftServer server = ctx.getSource().getServer();
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(Plural.of(found.size(), "light") + " with " + what + " (" + dimCounts(server, m, found) + "):");
        for (LuminaryLight l : found) {
            lines.add(listRow(l, server) + "  " + oneLine(key) + "=" + oneLine(String.valueOf(l.getTag(key))));
        }
        CommandSupport.sendLines(ctx.getSource(), lines);
        return found.size();
    }

    private static int create(CommandContext<CommandSourceStack> ctx, String name) {
        LightManager m = LightManager.get();
        if (m == null) { ctx.getSource().sendFailure(Component.literal("Light manager not available.")); return 0; }

        if (name != null && LightNames.problem(name) != null) {
            ctx.getSource().sendFailure(Component.literal(LightNames.problem(name)));
            return 0;
        }
        if (name != null && m.getLightByName(name).isPresent()) {
            ctx.getSource().sendFailure(Component.literal("A light named '" + name + "' already exists."));
            return 0;
        }

        // Where the command runs: execute in and execute positioned change both, and the console
        // runs in the overworld.
        Vec3 pos = ctx.getSource().getPosition();
        ResourceKey<Level> dim = Dimensions.of(ctx.getSource());
        LuminaryLight light = name != null ? m.createLight(name, pos, dim) : m.createLight(pos, dim);
        ctx.getSource().sendSuccess(() -> Component.literal("Created light '" + light.getName() + "' at " +
                String.format(Locale.ROOT, "(%.1f, %.1f, %.1f)", pos.x, pos.y, pos.z)
                + " in " + Dimensions.shortName(dim) + "."), true);
        return 1;
    }

    /** {@code light delete <name>}, or {@code light remove <name>} with {@code literal} "remove": the
     *  same argument, suggestions and handler under either word. */
    private static LiteralArgumentBuilder<CommandSourceStack> deleteNode(String literal) {
        return Commands.literal(literal)
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(LIGHT_NAMES)
                        .executes(LightCommands::delete));
    }

    /** By name first; a light's id (as text) works too, when no light has it as its name. */
    private static int delete(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        LightManager m = LightManager.get();
        java.util.UUID asId = m == null || m.getLightByName(name).isPresent() ? null : parseUuid(name);
        Optional<LuminaryLight> opt = asId != null && m.getLight(asId).isPresent() ? m.getLight(asId) : resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        String deleted = opt.get().getName();
        LightManager.get().removeLight(opt.get().getId());
        ctx.getSource().sendSuccess(() -> Component.literal("Deleted light '" + deleted + "'."), true);
        return 1;
    }

    /** A UUID in its usual text form, or null. */
    private static java.util.UUID parseUuid(String text) {
        if (text.length() != 36) return null;
        try {
            return java.util.UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Brings back a light deleted since the server started, named by its name or id; the newest
     *  deleted light with that name. Fails when nothing in the trash matches or a light with that id
     *  exists. */
    private static int restore(CommandContext<CommandSourceStack> ctx) {
        String key = StringArgumentType.getString(ctx, "light");
        LightManager m = LightManager.get();
        if (m == null) {
            ctx.getSource().sendFailure(Component.literal("Light manager not available."));
            return 0;
        }
        Optional<LightManager.Deleted> found = m.findDeleted(key);
        if (found.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No light called '" + key
                    + "' has been deleted since the server started."));
            return 0;
        }
        LightManager.Deleted d = found.get();
        if (m.getLight(d.id()).isPresent()) {
            ctx.getSource().sendFailure(Component.literal("'" + d.name() + "' can't be restored: a light with its id exists."));
            return 0;
        }
        LightManager.Restored restored = m.restoreLight(d);
        if (restored == null) {
            ctx.getSource().sendFailure(Component.literal("'" + d.name() + "' could not be restored. The server log says why."));
            return 0;
        }
        if (restored.scenesChanged()) net.luminary.network.LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        String now = restored.light().getName();
        ctx.getSource().sendSuccess(() -> Component.literal(now.equals(d.name())
                ? "Restored light '" + now + "'."
                : "Restored light '" + d.name() + "' as '" + now + "', as another light has its name."), true);
        return 1;
    }

    private static int rename(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        String newName = StringArgumentType.getString(ctx, "newName");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LightManager m = LightManager.get();
        String problem = LightNames.problem(newName);
        if (problem != null) {
            ctx.getSource().sendFailure(Component.literal(problem));
            return 0;
        }
        LuminaryLight l = opt.get();
        // Names match ignoring case, so a rename that only changes case finds the light itself.
        Optional<LuminaryLight> taken = m.getLightByName(newName);
        if (taken.isPresent() && !taken.get().getId().equals(l.getId())) {
            ctx.getSource().sendFailure(Component.literal("A light named '" + newName + "' already exists."));
            return 0;
        }
        l.setName(newName);
        m.markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal("Renamed '" + name + "' to '" + newName + "'."), true);
        return 1;
    }

    private static int setColor(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float[] rgb = ColorParser.parse(StringArgumentType.getString(ctx, "color"));
        if (rgb == null) {
            ctx.getSource().sendFailure(Component.literal("Invalid colour. Use #RRGGBB, 255 136 0, or 1.0 0.53 0.0."));
            return 0;
        }
        LuminaryLight l = opt.get();
        // The light's own colour: under a playing timeline it shows again when the timeline stops.
        l.setBaseColor(rgb[0], rgb[1], rgb[2]);
        LightManager.get().markUpdated(l);
        String note = underTimelineNote(l, false);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Set '%s' color to (%.2f, %.2f, %.2f).", name, rgb[0], rgb[1], rgb[2]) + note), true);
        return 1;
    }

    /**
     * For a brightness ({@code level}) or colour set by hand while a timeline plays over the light:
     * the timeline's levels or colours keep showing, and the value set shows when the timeline is
     * stopped. A timeline that plays once keeps its last frame at its end, so there only a stop
     * before then shows it; but a flicker or pulse running beside it takes the level back at the
     * end, so a level shows then too. Empty when no timeline plays. Also used by palette apply.
     */
    static String underTimelineNote(LuminaryLight l, boolean level) {
        LuminaryLight.AnimSequence seq = l.getAnimSequence();
        if (!l.isAnimSeqPlaying() || seq == null) return "";
        String what = level ? "levels" : "colours";
        LuminaryLight.FalloffProfile.Mode m = l.getFalloff().getMode();
        boolean loopBeside = m == LuminaryLight.FalloffProfile.Mode.FLICKER || m == LuminaryLight.FalloffProfile.Mode.PULSE;
        if (seq.loop) return " Its timeline keeps its own " + what + " while it plays; this one shows when it stops.";
        if (level && loopBeside) {
            return " Its timeline keeps its own levels while it plays; this one shows when it stops or reaches its end.";
        }
        return " Its timeline keeps its own " + what + " while it plays and keeps its last frame at its end;"
                + " this one shows if it is stopped before then.";
    }

    private static int setBrightness(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        LuminaryLight l = opt.get();
        // The one rule for a level set by hand, shared with the editor and presets: a fade in flight
        // stops so the level holds, and a running flicker or pulse moves to swing around it (below 0
        // around the absorber's level). 0 parks a flicker, pulse or timeline, as a group toggle does,
        // and any other level brings back what is parked, unless a newer flicker, pulse or timeline
        // runs in its place.
        boolean resumed = l.setBaseBrightness(v);
        LightManager.get().markUpdated(l);
        String note;
        if (v == 0f && l.hasResumableAnimation()) note = " Its animation is parked; any brightness but 0 brings it back.";
        else note = (resumed ? " Its parked animation plays again." : "") + underTimelineNote(l, true);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' brightness to " + v + "." + note), true);
        return 1;
    }

    private static int setRadius(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        LuminaryLight l = opt.get();
        l.setRadius(v);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' radius to " + v + "."), true);
        return 1;
    }

    private static int setKelvin(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        int kelvin = IntegerArgumentType.getInteger(ctx, "kelvin");
        float[] rgb = KelvinConverter.toRgb(kelvin);
        LuminaryLight l = opt.get();
        l.setBaseColor(rgb[0], rgb[1], rgb[2]);   // the own colour, as setcolor sets it
        LightManager.get().markUpdated(l);
        String note = underTimelineNote(l, false);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Set '%s' colour to %dK (%.2f, %.2f, %.2f).", name, kelvin, rgb[0], rgb[1], rgb[2]) + note), true);
        return 1;
    }

    /** How strongly the light colours stained glass it shines through: 1 is the glass's own colour. */
    private static int setGlassTint(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        LuminaryLight l = opt.get();
        l.setGlassTint(v);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' glass tint to " + v + "."), true);
        return 1;
    }

    /** The Adv tab's Bright R, G and B: a gain on each colour channel of the light. */
    private static int setBrightRgb(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float r = FloatArgumentType.getFloat(ctx, "r");
        float g = FloatArgumentType.getFloat(ctx, "g");
        float b = FloatArgumentType.getFloat(ctx, "b");
        LuminaryLight l = opt.get();
        l.setBrightR(r);
        l.setBrightG(g);
        l.setBrightB(b);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Set '%s' channel gain to %.2f, %.2f, %.2f.", name, r, g, b)), true);
        return 1;
    }

    /** A fadeOrigin node under {@code literal}: a builder can only sit in one place in the tree, so
     *  each spelling gets its own. */
    private static LiteralArgumentBuilder<CommandSourceStack> fadeOriginNode(String literal) {
        return Commands.literal(literal)
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(LIGHT_NAMES)
                        .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                                        .executes(CommandSupport.unlocked(LightCommands::fadeOrigin)))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> fxBool(String literal,
            java.util.function.BiFunction<LightFx, Boolean, LightFx> edit, String what) {
        return Commands.literal(literal)
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(LIGHT_NAMES)
                        .then(Commands.argument("value", BoolArgumentType.bool())
                                .executes(ctx -> {
                                    boolean v = BoolArgumentType.getBool(ctx, "value");
                                    return setFx(ctx, fx -> edit.apply(fx, v), what, v ? "on" : "off");
                                })));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> fxFloat(String literal, float min, float max,
            java.util.function.BiFunction<LightFx, Float, LightFx> edit, String what) {
        return Commands.literal(literal)
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(LIGHT_NAMES)
                        .then(Commands.argument("value", FloatArgumentType.floatArg(min, max))
                                .executes(ctx -> {
                                    float v = FloatArgumentType.getFloat(ctx, "value");
                                    return setFx(ctx, fx -> edit.apply(fx, v), what, String.valueOf(v));
                                })));
    }

    private static int setFx(CommandContext<CommandSourceStack> ctx, java.util.function.UnaryOperator<LightFx> edit,
                             String what, String value) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        if (CommandSupport.refuseLocked(ctx, opt.get())) return 0;
        LuminaryLight l = opt.get();
        l.setFx(edit.apply(l.getFx()));
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal("Set '" + name + "' " + what + " to " + value + "."), true);
        return 1;
    }

    private static int setSurfaceMul(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        LuminaryLight l = opt.get();
        l.setSurfaceMul(v);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' surface multiplier to " + v + "."), true);
        return 1;
    }

    private static int setFogMul(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        LuminaryLight l = opt.get();
        l.setFogMul(v);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' fog multiplier to " + v + "."), true);
        return 1;
    }

    private static int setAbsoluteMul(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        LuminaryLight l = opt.get();
        l.setAbsoluteMul(v);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' absolute mul to " + v + "."), true);
        return 1;
    }

    private static int setPosition(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        double x = DoubleArgumentType.getDouble(ctx, "x");
        double y = DoubleArgumentType.getDouble(ctx, "y");
        double z = DoubleArgumentType.getDouble(ctx, "z");
        LuminaryLight l = opt.get();
        l.setPosition(new Vec3(x, y, z));
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Moved '%s' to (%.1f, %.1f, %.1f).", name, x, y, z)), true);
        return 1;
    }

    /**
     * {@code setposition <light> here}: moves the light to where the command runs from and into that
     * dimension, as picking it up with the gizmo and putting it down does. A camera-relative light keeps
     * its place as an offset from the camera, so it is put there as seen from the eyes of the player
     * running it, and refused with no player, as {@code tp} refuses it. A light attached to an entity
     * goes wherever the entity goes, so it is refused when the place is in another dimension. Returns
     * 1, or 0 if refused.
     */
    private static int setPositionHere(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        String lightName = l.getName();
        Vec3 here = ctx.getSource().getPosition();
        ResourceKey<Level> dim = Dimensions.of(ctx.getSource());
        String where = Dimensions.shortName(dim);
        boolean otherDim = !l.getDimension().equals(dim);
        if (otherDim && l.getAttachedEntityId() != null) {
            ctx.getSource().sendFailure(Component.literal("'" + lightName + "' is attached to an entity in "
                    + Dimensions.shortName(l.getDimension()) + ", so it goes wherever the entity goes. Detach it first."));
            return 0;
        }
        net.minecraft.server.level.ServerPlayer player = ctx.getSource().getPlayer();
        if (l.isCameraRelative()) {
            if (player == null) {
                ctx.getSource().sendFailure(Component.literal("'" + lightName + "' is camera relative: it follows "
                        + "each player's camera, so with no player running this there is no camera to place it from."));
                return 0;
            }
            Vec3 offset = here.subtract(player.getEyePosition());
            l.setPosition(offset);
            l.setDimension(dim);
            LightManager.get().markUpdated(l);
            String who = player.getName().getString();
            ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                    "Moved '%s' to (%.1f, %.1f, %.1f) in %s as seen from %s's eyes. It is camera relative, so it "
                            + "stays %.1f, %.1f, %.1f from each player's camera.",
                    lightName, here.x, here.y, here.z, where, who, offset.x, offset.y, offset.z)), true);
            return 1;
        }
        l.setPosition(here);
        l.setDimension(dim);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Moved '%s' to (%.1f, %.1f, %.1f) in %s.", lightName, here.x, here.y, here.z, where)), true);
        return 1;
    }

    /** Moves the light to another dimension, keeping its x, y and z. Players there get it and players
     *  in the old one drop it. Refused for a light attached to an entity, which goes wherever the
     *  entity goes. Returns 1, also when the light is already there; 0 if refused. */
    private static int setDimension(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        ResourceKey<Level> dim = DimensionArgument.getDimension(ctx, "dimension").dimension();
        LuminaryLight l = opt.get();
        String where = Dimensions.shortName(dim);
        if (l.getDimension().equals(dim)) {
            ctx.getSource().sendSuccess(() -> Component.literal("'" + name + "' is already in " + where + "."), false);
            return 1;
        }
        if (l.getAttachedEntityId() != null) {
            ctx.getSource().sendFailure(Component.literal("'" + name
                    + "' is attached to an entity, so it goes wherever the entity goes. Detach it first."));
            return 0;
        }
        l.setDimension(dim);
        LightManager.get().markUpdated(l);
        Vec3 p = l.getPosition();
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Moved '%s' to %s, still at (%.1f, %.1f, %.1f).", name, where, p.x, p.y, p.z)), true);
        return 1;
    }

    private static int setPersistent(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        boolean v = BoolArgumentType.getBool(ctx, "value");
        LuminaryLight l = opt.get();
        l.setPersistent(v);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' persistent=" + v + "."), true);
        return 1;
    }

    private static int setBlockShadows(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        boolean v = BoolArgumentType.getBool(ctx, "value");
        LuminaryLight l = opt.get();
        l.setBlockShadows(v);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' block shadows=" + v + "."), true);
        return 1;
    }

    private static int setShadowMode(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        String modeStr = StringArgumentType.getString(ctx, "mode").toUpperCase(Locale.ROOT);
        LuminaryLight.ShadowMode mode;
        try {
            mode = LuminaryLight.ShadowMode.valueOf(modeStr);
        } catch (IllegalArgumentException e) {
            ctx.getSource().sendFailure(Component.literal("Unknown mode '" + modeStr + "'. Use: none, entities, blocks, both"));
            return 0;
        }
        LuminaryLight l = opt.get();
        l.setShadowMode(mode);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' shadow mode to " + mode.name() + "."), true);
        return 1;
    }

    private static int setGroup(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        String group = StringArgumentType.getString(ctx, "group");
        // "none", in any case, and the older "-" take the light out of its group.
        if (LightNames.meansNoGroup(group)) return clearGroup(ctx, opt.get());
        if (LightNames.groupProblem(group) != null) {
            ctx.getSource().sendFailure(Component.literal(LightNames.groupProblem(group)));
            return 0;
        }
        LuminaryLight l = opt.get();
        l.setGroup(group);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' group to '" + group + "'."), true);
        return 1;
    }

    /** light cleargroup: takes the light out of its group, as setgroup with none does. */
    private static int clearGroup(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = resolve(ctx, StringArgumentType.getString(ctx, "name"));
        if (opt.isEmpty()) return 0;
        return clearGroup(ctx, opt.get());
    }

    private static int clearGroup(CommandContext<CommandSourceStack> ctx, LuminaryLight l) {
        String was = l.getGroup();
        l.setGroup(null);
        LightManager.get().markUpdated(l);
        String name = l.getName();
        ctx.getSource().sendSuccess(() -> Component.literal(was == null
                ? "Cleared the group of '" + name + "' (it had none)."
                : "Cleared the group of '" + name + "' (it was '" + was + "')."), true);
        return 1;
    }

    private static int fadeIn(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        LuminaryLight l = opt.get();
        // A remembered 0 means "was dark before" to a scene or group restore; asked by name, the
        // light comes up anyway.
        if (l.hasRememberedBrightness() && l.getRememberedBrightness() == 0f) l.forgetRememberedBrightness();
        // Back to the level fadeout remembered, with a flicker or pulse it paused running again.
        // A lit light rises from dark to its own level.
        l.restoreRemembering(ticks, l.fadeInFallback());
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Fading in '" + name + "' over " + Plural.of(ticks, "tick") + "."), true);
        return 1;
    }

    private static int fadeOut(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        LuminaryLight l = opt.get();
        if (!l.isLit()) {   // lit covers a fade in that hasn't left 0 yet, and light absorbers
            // Nothing to fade, and remembering this 0 would make the next fadein do nothing.
            ctx.getSource().sendSuccess(() -> Component.literal("'" + name + "' is already dark."), false);
            return 1;
        }
        l.darkenRemembering(ticks);   // remembers the level (a flicker's base, not mid-wave) for fadein
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Fading out '" + name + "' over " + Plural.of(ticks, "tick") + "."), true);
        return 1;
    }

    private static int fadeTo(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float target = FloatArgumentType.getFloat(ctx, "targetBrightness");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        LuminaryLight l = opt.get();
        l.startFade(target, ticks);   // the light's stored ease, as fadein/fadeout use
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Fading '%s' to brightness %.2f over %s.", name, target, Plural.of(ticks, "tick"))), true);
        return 1;
    }

    private static int fadeOrigin(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        double x = DoubleArgumentType.getDouble(ctx, "x");
        double y = DoubleArgumentType.getDouble(ctx, "y");
        double z = DoubleArgumentType.getDouble(ctx, "z");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        LuminaryLight l = opt.get();
        l.startPositionFade(new Vec3(x, y, z), ticks);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Moving '" + name + "' to (" + x + ", " + y + ", " + z + ") over " + Plural.of(ticks, "tick") + "."), true);
        return 1;
    }

    private static int flicker(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float amplitude = FloatArgumentType.getFloat(ctx, "amplitude");
        LuminaryLight l = opt.get();
        if (amplitude <= 0f) return CommandSupport.stopLooping(ctx, "'" + name + "'", java.util.List.of(l), false);
        l.startFlicker(l.getStableAnimBase(), amplitude);   // keeps the light's waveform, phase and ease
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + name + "' is now flickering (amplitude " + amplitude + ")."), true);
        return 1;
    }

    private static int pulse(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float amplitude = FloatArgumentType.getFloat(ctx, "amplitude");
        int period = IntegerArgumentType.getInteger(ctx, "periodTicks");
        LuminaryLight l = opt.get();
        if (amplitude <= 0f) return CommandSupport.stopLooping(ctx, "'" + name + "'", java.util.List.of(l), false);
        l.startPulse(l.getStableAnimBase(), amplitude, period);   // keeps the light's waveform, phase and ease
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + name + "' is now pulsing (amplitude " + amplitude + ", period " + Plural.of(period, "tick") + ")."), true);
        return 1;
    }

    private static int setWaveform(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        String given = StringArgumentType.getString(ctx, "waveform");
        LuminaryLight.FalloffProfile.WaveformType wave = parseEnum(LuminaryLight.FalloffProfile.WaveformType.class, given);
        if (wave == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown waveform '" + given + "'. Use: "
                    + String.join(", ", lowerNames(LuminaryLight.FalloffProfile.WaveformType.values()))));
            return 0;
        }
        LuminaryLight l = opt.get();
        l.setStyle(wave, Float.NaN, null);   // a paused flicker or pulse takes it too
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' waveform to " + wave.name().toLowerCase(Locale.ROOT) + "."), true);
        return 1;
    }

    private static int setPhase(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        LuminaryLight l = opt.get();
        l.setStyle(null, v, null);   // a paused flicker or pulse takes it too
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' phase offset to " + v + "."), true);
        return 1;
    }

    private static int setEase(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        String given = StringArgumentType.getString(ctx, "ease");
        LuminaryLight.FalloffProfile.EaseCurve ease = parseEnum(LuminaryLight.FalloffProfile.EaseCurve.class, given);
        if (ease == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown ease '" + given + "'. Use: "
                    + String.join(", ", lowerNames(LuminaryLight.FalloffProfile.EaseCurve.values()))));
            return 0;
        }
        LuminaryLight l = opt.get();
        l.setStyle(null, Float.NaN, ease);   // a paused flicker or pulse takes it too
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' ease to " + ease.name().toLowerCase(Locale.ROOT) + "."), true);
        return 1;
    }

    private static int animStop(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        l.stopFalloffAnim();
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Stopped animation on '" + name + "'."), true);
        return 1;
    }

    private static int setInnerAngle(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        float deg = Math.min(FloatArgumentType.getFloat(ctx, "degrees"), l.getAngle());
        l.setInnerAngle(deg);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' inner angle to " + deg + " deg."), true);
        return 1;
    }

    private static int setHardness(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        LuminaryLight l = opt.get();
        l.setHardness(v);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' hardness to " + v + "."), true);
        return 1;
    }

    private static int setFalloffExp(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        LuminaryLight l = opt.get();
        l.setFalloffExponent(v);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' falloff exponent to " + v + "."), true);
        return 1;
    }

    private static int setFalloffMethod(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        String methodStr = StringArgumentType.getString(ctx, "method").toUpperCase(Locale.ROOT);
        LuminaryLight.FalloffMethod method;
        try {
            method = LuminaryLight.FalloffMethod.valueOf(methodStr);
        } catch (IllegalArgumentException e) {
            ctx.getSource().sendFailure(Component.literal("Unknown method '" + methodStr + "'. Use: RECOMMENDED, CUSTOM"));
            return 0;
        }
        LuminaryLight l = opt.get();
        l.setFalloffMethod(method);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' falloff method to " + method.name() + "."), true);
        return 1;
    }

    private static int setSpread(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        LuminaryLight l = opt.get();
        l.setSeedSpread(v);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' spread to " + v + "."), true);
        return 1;
    }

    /** The Shape tab's Reset Falloff: the values a new light starts with. */
    private static int resetFalloff(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        l.setHardness(0.5f);
        l.setFalloffMethod(LuminaryLight.FalloffMethod.RECOMMENDED);
        l.setFalloffExponent(1.5f);
        l.setSeedSpread(0f);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Reset '" + name + "' falloff: hardness 0.5, recommended, exponent 1.5, spread 0."), true);
        return 1;
    }

    private static int setSize(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float w = FloatArgumentType.getFloat(ctx, "width");
        float h = FloatArgumentType.getFloat(ctx, "height");
        LuminaryLight l = opt.get();
        l.setWidth(w);
        l.setHeight(h);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' size to " + w + " x " + h + "."), true);
        return 1;
    }

    private static int setRoll(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float deg = FloatArgumentType.getFloat(ctx, "degrees");
        LuminaryLight l = opt.get();
        l.setRoll(deg);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' roll to " + deg + " deg."), true);
        return 1;
    }

    /** Copies the linked partner the settings an editor edit would: colour, brightness (the steady
     *  level), radius, falloff, outer and inner cone, multipliers, channel gains, size, roll and the
     *  flicker or pulse, never a fade in flight. Returns 1, or 0 when the light has no partner or the
     *  partner is locked. */
    private static int syncPartner(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        LightManager m = LightManager.get();
        Optional<LuminaryLight> partner = l.getLinkedLightId() == null ? Optional.empty() : m.getLight(l.getLinkedLightId());
        if (partner.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("'" + name
                    + "' isn't linked to another light. /luminary light link <light> <other> links two."));
            return 0;
        }
        LuminaryLight p = partner.get();
        if (CommandSupport.refuseLocked(ctx, p)) return 0;
        net.luminary.network.LuminaryPackets.mirrorRenderProps(l, p);
        m.markUpdated(p);
        ctx.getSource().sendSuccess(() -> Component.literal("Copied '" + name + "''s colour, brightness, radius, "
                + "falloff, outer and inner cone, multipliers, channel gains, size, roll and flicker or pulse "
                + "to its linked light '" + p.getName() + "'."), true);
        return 1;
    }

    /** Teleports {@code targets}, or the entity running it when null, to the light, into the light's
     *  dimension. Returns how many were moved. A camera-relative light follows each player's camera,
     *  so it has no place to go to, and a light in a dimension this server doesn't have has nowhere
     *  to go to either. */
    private static int teleport(CommandContext<CommandSourceStack> ctx,
                                java.util.Collection<? extends Entity> targets) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        if (l.isCameraRelative()) {
            ctx.getSource().sendFailure(Component.literal("'" + name
                    + "' is camera relative: it follows each player's camera, so there is nowhere to go to."));
            return 0;
        }
        ServerLevel level = ctx.getSource().getServer().getLevel(l.getDimension());
        if (level == null) {
            ctx.getSource().sendFailure(Component.literal("'" + name + "' is in " + Dimensions.id(l.getDimension())
                    + ", which this server doesn't have. /luminary light setdimension moves it to one it has."));
            return 0;
        }
        java.util.Collection<? extends Entity> who = targets != null ? targets
                : java.util.List.of(ctx.getSource().getEntityOrException());
        Vec3 pos = l.getPosition();
        int n = 0;
        String first = null;
        for (Entity e : who) {
            String entityName = e.getName().getString();
            // As vanilla /tp does: off any mount and out of bed first, or the move does not hold.
            e.stopRiding();
            if (e instanceof net.minecraft.server.level.ServerPlayer sp && sp.isSleeping()) sp.stopSleepInBed(true, true);
            boolean moved = true;
            if (e.level().dimension().equals(l.getDimension())) {
                e.teleportTo(pos.x, pos.y, pos.z);
            } else {
                // Into the light's dimension, keeping the entity's facing, as vanilla /tp does with
                // execute in. Another entity than a player arrives there as a new entity.
//? if <1.21.2 {
                moved = e.teleportTo(level, pos.x, pos.y, pos.z, java.util.Set.of(), e.getYRot(), e.getXRot());
//?} else {
                /*moved = e.teleportTo(level, pos.x, pos.y, pos.z, java.util.Set.of(), e.getYRot(), e.getXRot(), true);
*///?}
            }
            if (!moved) continue;
            if (first == null) first = entityName;
            n++;
        }
        if (n == 0) {
            ctx.getSource().sendFailure(Component.literal("Nothing could be teleported to '" + name + "'."));
            return 0;
        }
        String what = n == 1 ? first : n + " entities";
        String where = Dimensions.shortName(l.getDimension());
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Teleported %s to '%s' at %.2f %.2f %.2f in %s.", what, name, pos.x, pos.y, pos.z, where)), true);
        return n;
    }

    private static int setCameraRelative(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        boolean v = BoolArgumentType.getBool(ctx, "value");
        LuminaryLight l = opt.get();
        if (l.isCameraRelative() == v) {
            ctx.getSource().sendSuccess(() -> Component.literal(
                    "'" + name + "' is already " + (v ? "" : "not ") + "camera relative."), false);
            return 1;
        }
        // An attached light gets a world position from its entity every tick, which a camera-relative
        // light would read as an offset from the camera.
        if (v && l.getAttachedEntityId() != null) {
            ctx.getSource().sendFailure(Component.literal("'" + name
                    + "' is attached to an entity, so it can't be camera relative. Detach it first."));
            return 0;
        }
        // A camera-relative light keeps its position as an offset from the camera. Rebased against the
        // player running this, as the editor does against its own camera, the light stays where it is.
        // With no player, or a player in another dimension than the light, there is no camera there to
        // measure from, so the stored numbers are kept as they are.
        net.minecraft.server.level.ServerPlayer player = ctx.getSource().getPlayer();
        boolean elsewhere = player != null && !player.level().dimension().equals(l.getDimension());
        if (player != null && !elsewhere) {
            net.minecraft.world.phys.Vec3 eye = player.getEyePosition();
            l.setPosition(v ? l.getPosition().subtract(eye) : l.getPosition().add(eye));
        }
        l.setCameraRelative(v);
        LightManager.get().markUpdated(l);
        String how = player == null
                ? " With no player running it, the position numbers were kept, so the light moves."
                : elsewhere
                ? " " + player.getName().getString() + " is in " + Dimensions.shortName(player.level().dimension())
                        + ", not " + Dimensions.shortName(l.getDimension()) + " where the light is, so the position "
                        + "numbers were kept and the light moves."
                : " It stays where it is, measured from " + player.getName().getString() + "'s eyes.";
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' camera relative to " + v + "." + how), true);
        return 1;
    }

    private static int setShadowBlockRange(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        LuminaryLight l = opt.get();
        l.setShadowBlockRange(v);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' shadow block range to " + v + " blocks."), true);
        return 1;
    }

    private static int setGobo(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        return applyGobo(ctx, opt.get(), StringArgumentType.getString(ctx, "pattern"));
    }

    /** Puts a gobo on a light: none, a built-in name, or a .png/.gif file name. Shared with /luminary projector edit. */
    static int applyGobo(CommandContext<CommandSourceStack> ctx, LuminaryLight l, String given) {
        String name = l.getName();
        String pattern = given.trim();
        String lower = pattern.toLowerCase(Locale.ROOT);
        int idx = BUILTIN_GOBOS.indexOf(lower);
        String goboName = "";
        if (idx < 0 && !lower.equals("none")) {
            if (!lower.endsWith(".png") && !lower.endsWith(".gif")) {
                ctx.getSource().sendFailure(Component.literal(
                        "Unknown pattern '" + pattern + "'. Use none, blinds, window, leaves, dots, or a .png/.gif filename."));
                return 0;
            }
            goboName = pattern;
        }
        net.minecraft.server.MinecraftServer server = ctx.getSource().getServer();
        // In single player the file sits in this machine's own projectors folder: store and send
        // it before the light update, so no client waits on a share.
        if (!goboName.isEmpty()) net.luminary.projector.ProjectorAssets.importFromConfig(server, goboName);
        l.setGoboIndex(idx);
        l.setGoboName(goboName);
        LightManager.get().markUpdated(l);
        String desc = goboName.isEmpty() ? (idx < 0 ? "none" : lower) : goboName;
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' projector gobo to " + desc + "."), true);
        // An op who has it shares it once this update reaches them, so only say something if
        // nobody has a few seconds from now.
        if (!goboName.isEmpty() && !net.luminary.projector.ProjectorAssets.has(goboName)) {
            net.luminary.projector.ProjectorAssets.expectShare(ctx.getSource(), goboName, server.getTickCount() + 60);
        }
        return 1;
    }

    private static int setType(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        String typeName = StringArgumentType.getString(ctx, "type").toUpperCase(Locale.ROOT);
        LuminaryLight.Type type;
        try {
            type = LuminaryLight.Type.valueOf(typeName);
        } catch (IllegalArgumentException e) {
            ctx.getSource().sendFailure(Component.literal("Unknown type '" + typeName + "'. Use: POINT, AREA, DIRECTIONAL"));
            return 0;
        }
        LuminaryLight l = opt.get();
        l.setType(type);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' type to " + type.name() + "."), true);
        return 1;
    }

    private static int setDirection(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        double x = DoubleArgumentType.getDouble(ctx, "x");
        double y = DoubleArgumentType.getDouble(ctx, "y");
        double z = DoubleArgumentType.getDouble(ctx, "z");
        // Vec3.normalize gives zero below a length of 0.0001, which would store no aim at all.
        if (x * x + y * y + z * z < 1e-8) {
            ctx.getSource().sendFailure(Component.literal("A direction needs at least one non-zero part, and a length of at least 0.0001."));
            return 0;
        }
        LuminaryLight l = opt.get();
        CommandSupport.aim(ctx.getSource(), l, new Vec3(x, y, z));
        Vec3 d = l.getDirection();
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Set '%s' direction to (%.3f, %.3f, %.3f).", name, d.x, d.y, d.z)), true);
        return 1;
    }

    private static int setAim(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float yaw = FloatArgumentType.getFloat(ctx, "yaw");
        float pitch = FloatArgumentType.getFloat(ctx, "pitch");
        LuminaryLight l = opt.get();
        CommandSupport.aim(ctx.getSource(), l, LuminaryLight.dirFromAngles(pitch, yaw));
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Aimed '" + name + "' at yaw " + yaw + " deg, pitch " + pitch + " deg."), true);
        return 1;
    }

    private static int setAngle(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float degrees = FloatArgumentType.getFloat(ctx, "degrees");
        LuminaryLight l = opt.get();
        l.setAngle(degrees);
        // The inner cone never reaches past the outer one, as in the editor.
        boolean innerLowered = l.getInnerAngle() > l.getAngle();
        if (innerLowered) l.setInnerAngle(l.getAngle());
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Set '" + name + "' angle to " + degrees + " deg."
                        + (innerLowered ? " The inner angle came down with it." : "")), true);
        return 1;
    }

    private static int trackEntity(CommandContext<CommandSourceStack> ctx) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;

        Entity target = EntityArgument.getEntity(ctx, "entity");
        LuminaryLight l = opt.get();
        l.startTracking(target.getUUID());
        String targetName = target.getName().getString();
        // Tracking only looks for the entity in the light's own dimension.
        String elsewhere = Dimensions.of(target).equals(l.getDimension()) ? ""
                : " It is in another dimension, so the light aims at it only while both are in the same one.";
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + name + "' is now tracking '" + targetName + "'." + elsewhere), true);
        return 1;
    }

    private static int trackStop(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        opt.get().stopTracking();
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + name + "' stopped tracking."), true);
        return 1;
    }

    private static int attach(CommandContext<CommandSourceStack> ctx) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;

        Entity target = EntityArgument.getEntity(ctx, "entity");
        LuminaryLight l = opt.get();
        l.startAttach(target.getUUID());
        // Attached lights are positioned in world space by the rig. Camera-relative would fight
        // it, and a camera-relative position is a camera OFFSET, useless as a world distance.
        boolean wasCameraRelative = l.isCameraRelative();
        l.setCameraRelative(false);
        // An entity in another dimension takes the light with it. The light's coordinates belong to
        // its old dimension, so they say nothing about where it should sit by the entity.
        boolean otherDimension = !Dimensions.of(target).equals(l.getDimension());
        try {
            l.setAttachOffset(new net.minecraft.world.phys.Vec3(
                    FloatArgumentType.getFloat(ctx, "ox"),
                    FloatArgumentType.getFloat(ctx, "oy"),
                    FloatArgumentType.getFloat(ctx, "oz")));
        } catch (IllegalArgumentException noOffsetGiven) {
            // no offset args: keep the light's distance from the entity as it stands
            // (camera-relative lights, and lights in another dimension, snap to the entity)
            l.setAttachOffset(wasCameraRelative || otherDimension
                    ? net.minecraft.world.phys.Vec3.ZERO
                    : l.getPosition().subtract(target.position()));
            // The captured delta is world-space, so never inherit a stale local flag.
            l.setAttachLocalOffset(false);
            // In headlamp mode the offset turns with the entity, so take it into the entity's axes.
            if (l.getAttachRot() == LuminaryLight.AttachRot.HEADLAMP) {
                net.luminary.light.LightFalloffHandler.setHeadlamp(l, ctx.getSource().getServer());
            }
        }
        if (otherDimension) {
            l.setDimension(Dimensions.of(target));
            l.setPosition(target.position().add(
                    net.luminary.light.LightFalloffHandler.attachWorldOffset(l,
                            net.luminary.light.LightFalloffHandler.offsetYaw(target))));
        }
        if (l.getAttachRot() == LuminaryLight.AttachRot.RELATIVE) {
            l.setAttachRelDir(net.luminary.light.LightFalloffHandler.worldToYawLocal(
                    l.getDirection(), target.getYRot()));
        }
        LightManager.get().markUpdated(l);
        String targetName = target.getName().getString();
        String moved = otherDimension ? " It moved with it to " + Dimensions.shortName(l.getDimension()) + "." : "";
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + name + "' attached to '" + targetName + "'." + moved), true);
        return 1;
    }

    private static int attachOffset(CommandContext<CommandSourceStack> ctx, Boolean local) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        if (CommandSupport.refuseLocked(ctx, opt.get())) return 0;
        LuminaryLight l = opt.get();
        l.setAttachOffset(new net.minecraft.world.phys.Vec3(
                FloatArgumentType.getFloat(ctx, "ox"),
                FloatArgumentType.getFloat(ctx, "oy"),
                FloatArgumentType.getFloat(ctx, "oz")));
        if (local != null) l.setAttachLocalOffset(local);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + name + "' attach offset set" + (local == null ? "" : (local ? " (entity-local)" : " (world)")) + "."), true);
        return 1;
    }

    private static int attachMode(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;

        String mode = StringArgumentType.getString(ctx, "mode").toLowerCase(Locale.ROOT);
        LuminaryLight.AttachRot rot = switch (mode) {
            case "fixed"    -> LuminaryLight.AttachRot.FIXED;
            case "relative" -> LuminaryLight.AttachRot.RELATIVE;
            case "headlamp" -> LuminaryLight.AttachRot.HEADLAMP;
            default -> null;
        };
        if (rot == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown mode '" + mode + "'. Use fixed, relative or headlamp."));
            return 0;
        }
        LuminaryLight l = opt.get();
        l.setAttachRot(rot);
        boolean offsetLeft = rot == LuminaryLight.AttachRot.HEADLAMP
                && !net.luminary.light.LightFalloffHandler.setHeadlamp(l, ctx.getSource().getServer());
        // RELATIVE captures the current aim as the entity-relative aim, using the entity's yaw now.
        if (rot == LuminaryLight.AttachRot.RELATIVE && l.getAttachedEntityId() != null) {
            Entity e = net.luminary.light.LightFalloffHandler.findEntity(
                    ctx.getSource().getServer(), l.getAttachedEntityId());
            if (e != null) {
                l.setAttachRelDir(net.luminary.light.LightFalloffHandler.worldToYawLocal(
                        l.getDirection(), e.getYRot()));
            }
        }
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + name + "' attach rotation mode: " + mode + "."
                        + (offsetLeft ? " Its entity isn't loaded, so the offset stays fixed in the world: "
                                + "run this again once it is." : "")), true);
        return 1;
    }

    private static int detach(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        opt.get().stopAttach();
        LightManager.get().markUpdated(opt.get());
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + name + "' detached (light stays where it is)."), true);
        return 1;
    }

    private static int attachAngles(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        float yawOff = FloatArgumentType.getFloat(ctx, "yawOff");
        float pitchOff = FloatArgumentType.getFloat(ctx, "pitchOff");
        l.setAttachAngleOffsets(yawOff, pitchOff);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + name + "' aim offset: yaw " + yawOff + " deg, pitch " + pitchOff + " deg."), true);
        return 1;
    }

    private static int copy(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight src = opt.get();
        LightManager m = LightManager.get();
        // Blender-style: "beam", then "beam.1", then "beam.2", so copies read as a family. A name that would
        // come out too long, or from a source name commands can't type, takes the next lightN instead.
        String copyName = m.generateCopyName(src.getName());
        if (!LightNames.isValid(copyName)) copyName = m.nextName();
        LuminaryLight copy = m.createLight(copyName, src.getPosition(), src.getDimension());
        copy.copyPropertiesFrom(src);
        m.markUpdated(copy);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Copied '" + name + "' as '" + copy.getName() + "'."), true);
        return 1;
    }

    /** One line about the light; with {@code all}, then {@link #infoAll} lines with the rest. */
    private static int info(CommandContext<CommandSourceStack> ctx, boolean all) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        Vec3 p = l.getPosition();
        Vec3 d = l.getDirection();
        // Tags and notes last, as they can be long.
        String notes = l.getNotes().isEmpty() ? "-" : oneLine(l.getNotes());
        java.util.List<String> lines = new java.util.ArrayList<>();
        // The full dimension id after the position, marked when this server has no such level.
        boolean missingLevel = ctx.getSource().getServer().getLevel(l.getDimension()) == null;
        lines.add(String.format(Locale.ROOT,
                "%s  id=%s  type=%s  pos=(%.2f,%.2f,%.2f)  dim=%s  rgb=(%.3f,%.3f,%.3f)" +
                "  brightness=%.3f  radius=%.2f  dir=(%.2f,%.2f,%.2f)  angle=%.1f deg" +
                "  group=%s  persistent=%b  scenes=%d  animation=%s  gobo=%s  flare=%s  dust=%s  sss=%s  glassTint=%.2f  locked=%b  tags=%s  notes=%s",
                l.getName(), l.getId().toString().substring(0, 8),
                l.getType().name(), p.x, p.y, p.z,
                Dimensions.id(l.getDimension()) + (missingLevel ? " (not on this server)" : ""),
                l.getR(), l.getG(), l.getB(),
                l.getBrightness(), l.getRadius(),
                d.x, d.y, d.z, l.getAngle(),
                l.getGroup() != null ? l.getGroup() : "-",
                l.isPersistent(), l.getSceneIds().size(), describeAnimation(l), describeGobo(l),
                l.getFx().flare() ? String.format(Locale.ROOT, "%.2f,%.2f,%.2f,%d", l.getFx().flareScale(), l.getFx().flareLength(), l.getFx().flareWidth(), l.getFx().flareRays()) : "off",
                l.getFx().dust() ? String.format(Locale.ROOT, "%.2f,%.2f", l.getFx().dustDensity(), l.getFx().dustSize()) : "off",
                l.getFx().sss() ? String.format(Locale.ROOT, "%.2f", l.getFx().sssAmount()) : "off",
                l.getGlassTint(), l.isLocked(), describeTags(l), notes));
        if (all) lines.addAll(infoAll(ctx.getSource().getServer(), l));
        CommandSupport.sendLines(ctx.getSource(), lines);
        return 1;
    }

    /** At most this many scene names on the scenes line of info all; the rest are counted. */
    private static final int MAX_INFO_SCENES = 32;

    /**
     * What the one-line info leaves out, by topic, one line each. Each line is made of short parts
     * with cut names and a capped scene list, so it stays far under the chat line limit noted at
     * {@link #describeTags}.
     */
    private static java.util.List<String> infoAll(net.minecraft.server.MinecraftServer server, LuminaryLight l) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(String.format(Locale.ROOT,
                "  shape: inner angle %.1f deg, hardness %.2f, falloff %s, exponent %.2f, seed spread %.2f, width %.2f, height %.2f, roll %.1f deg",
                l.getInnerAngle(), l.getHardness(), l.getFalloffMethod().name().toLowerCase(Locale.ROOT),
                l.getFalloffExponent(), l.getSeedSpread(), l.getWidth(), l.getHeight(), l.getRoll()));
        lines.add(String.format(Locale.ROOT,
                "  multipliers: surface %.2f, fog %.2f, absolute %.2f, Bright R/G/B %.2f, %.2f, %.2f",
                l.getSurfaceMul(), l.getFogMul(), l.getAbsoluteMul(), l.getBrightR(), l.getBrightG(), l.getBrightB()));
        lines.add(String.format(Locale.ROOT,
                "  shadows: mode %s, block range %.1f, soft block dimming %s",
                l.getShadowMode().name().toLowerCase(Locale.ROOT), l.getShadowBlockRange(), l.isBlockShadows() ? "on" : "off"));

        LightManager m = LightManager.get();
        String link = "-";
        if (l.getLinkedLightId() != null) {
            Optional<LuminaryLight> partner = m.getLight(l.getLinkedLightId());
            link = partner.isPresent() ? cut(partner.get().getName())
                    : "a light that is gone (" + l.getLinkedLightId().toString().substring(0, 8) + ")";
        }
        lines.add("  camera relative " + (l.isCameraRelative() ? "on" : "off") + ", linked to " + link
                + ", tracking " + describeEntity(server, l.getTrackedEntityId()));
        if (l.getAttachedEntityId() == null) {
            lines.add("  attached: no");
        } else {
            Vec3 o = l.getAttachOffset();
            lines.add(String.format(Locale.ROOT,
                    "  attached to %s, offset %.2f, %.2f, %.2f (%s), mode %s, aim offset yaw %.1f deg, pitch %.1f deg",
                    describeEntity(server, l.getAttachedEntityId()), o.x, o.y, o.z,
                    l.isAttachLocalOffset() ? "local" : "world", l.getAttachRot().name().toLowerCase(Locale.ROOT),
                    l.getAttachYawOff(), l.getAttachPitchOff()));
        }

        LuminaryLight.FalloffProfile fp = l.getFalloff();
        lines.add(String.format(Locale.ROOT, "  style: waveform %s, phase %.2f, ease %s",
                fp.getWaveformType().name().toLowerCase(Locale.ROOT), fp.getPhaseOffset(),
                fp.getEaseCurve().name().toLowerCase(Locale.ROOT)));
        LuminaryLight.AnimSequence seq = l.getAnimSequence();
        lines.add(seq == null ? "  timeline: none" : String.format(Locale.ROOT,
                "  timeline: %s, %s, %s long%s, %s",
                Plural.of(seq.keyframes.size(), "key"), seq.loop ? "loops" : "plays once", Plural.of(seq.getTotalTicks(), "tick"),
                seq.durationTicks > 0 ? "" : " (ends at its last key)", l.isAnimSeqPlaying() ? "playing" : "stopped"));

        net.luminary.scene.SceneManager sm = net.luminary.scene.SceneManager.get();
        java.util.List<String> scenes = new java.util.ArrayList<>();
        for (java.util.UUID id : l.getSceneIds()) {
            if (scenes.size() == MAX_INFO_SCENES) break;
            scenes.add(sm == null ? id.toString().substring(0, 8)
                    : sm.findById(id).map(s -> cut(s.getName())).orElse("(deleted scene)"));
        }
        int more = l.getSceneIds().size() - scenes.size();
        lines.add("  scenes: " + (scenes.isEmpty() ? "none" : String.join(", ", scenes)
                + (more > 0 ? ", and " + more + " more" : "")));
        return lines;
    }

    /** A loaded entity's name with the start of its id, the id alone when it is not loaded, "-" for none. */
    private static String describeEntity(net.minecraft.server.MinecraftServer server, java.util.UUID id) {
        if (id == null) return "-";
        String shortId = id.toString().substring(0, 8);
        Entity e = net.luminary.light.LightFalloffHandler.findEntity(server, id);
        return e != null ? cut(e.getName().getString()) + " (" + shortId + ")" : "an entity not loaded now (" + shortId + ")";
    }

    /** The light's tags as info shows them, {@code key=value} in key order with a comma between, or "-".
     *  Long ones are cut and only the first 32 shown: a chat line has a limit, and past it nothing arrives. */
    private static String describeTags(LuminaryLight l) {
        java.util.Map<String, String> tags = new java.util.TreeMap<>(l.getTags());
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, String> t : tags.entrySet()) {
            if (parts.size() == 32) break;
            parts.add(cut(oneLine(t.getKey())) + "=" + cut(oneLine(t.getValue())));
        }
        if (parts.isEmpty()) return "-";
        return String.join(", ", parts) + (tags.size() > 32 ? ", and " + (tags.size() - 32) + " more" : "");
    }

    /** The first 100 characters, with "..." when there were more. */
    private static String cut(String text) {
        return text.length() <= 100 ? text : text.substring(0, 100) + "...";
    }

    /** {@code text} on one line of chat: a line break shows as " / ". */
    private static String oneLine(String text) {
        return String.join(" / ", text.split("\\R"));
    }

    /** The gobo as setgobo takes it: a built-in pattern's name, a custom image's file name, or "-"
     *  for none. */
    private static String describeGobo(LuminaryLight l) {
        if (!l.getGoboName().isEmpty()) return l.getGoboName();
        int i = l.getGoboIndex();
        if (i < 0) return "-";
        return i < BUILTIN_GOBOS.size() ? BUILTIN_GOBOS.get(i) : "built-in " + i;
    }

    /** What is driving the light's brightness, so info explains a value that keeps changing. */
    private static String describeAnimation(LuminaryLight l) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        LuminaryLight.FalloffProfile fp = l.getFalloff();
        switch (fp.getMode()) {
            case FLICKER -> parts.add(String.format(Locale.ROOT, "flicker (base %.3f, amplitude %.3f)",
                    fp.getTargetBrightness(), fp.getAmplitude()));
            case PULSE -> parts.add(String.format(Locale.ROOT, "pulse (base %.3f, amplitude %.3f, period %s, %s)",
                    fp.getTargetBrightness(), fp.getAmplitude(), Plural.of(fp.getPeriodTicks(), "tick"),
                    fp.getWaveformType().name().toLowerCase(Locale.ROOT)));
            case TRIGGERED -> {
                if (l.getFadeRemainingTicks() > 0) parts.add(String.format(Locale.ROOT,
                        "fading to %.3f (%s left)", fp.getTargetBrightness(), Plural.of(l.getFadeRemainingTicks(), "tick")));
            }
            default -> { }
        }
        if (l.getAnimSequence() != null && l.isAnimSeqPlaying()) {
            // The light's own settings, which it goes back to when the timeline is stopped.
            parts.add(l.hasOwnLook()
                    ? String.format(Locale.ROOT, "timeline playing (own brightness %.3f, colour %.2f %.2f %.2f)",
                            l.getBaseBrightness(), l.getBaseR(), l.getBaseG(), l.getBaseB())
                    : "timeline playing");
        }
        if (l.hasParkedAnimation()) {
            LuminaryLight.FalloffProfile pf = l.getPausedFalloff();
            String what = pf != null ? pf.getMode().name().toLowerCase(Locale.ROOT) : "";
            if (l.isPausedSequencePlaying()) what = what.isEmpty() ? "timeline" : what + " and timeline";
            parts.add("parked " + what);
        }
        return parts.isEmpty() ? "none" : String.join(", ", parts);
    }

    private static int link(CommandContext<CommandSourceStack> ctx) {
        String name   = StringArgumentType.getString(ctx, "name");
        String target = StringArgumentType.getString(ctx, "target");
        LightManager m = LightManager.get();
        if (m == null) return 0;
        Optional<LuminaryLight> optA = m.getLightByName(name);
        Optional<LuminaryLight> optB = m.getLightByName(target);
        if (optA.isEmpty()) { ctx.getSource().sendFailure(Component.literal("Light '" + name + "' not found.")); return 0; }
        if (optB.isEmpty()) { ctx.getSource().sendFailure(Component.literal("Light '" + target + "' not found.")); return 0; }
        if (optA.get().getId().equals(optB.get().getId())) {
            ctx.getSource().sendFailure(Component.literal("Cannot link a light to itself.")); return 0;
        }
        LuminaryLight a = optA.get(), b = optB.get();
        // Either light, or a partner whose link this clears, being locked refuses it.
        LuminaryLight locked = net.luminary.network.LuminaryPackets.lockedInLinkChange(a, b, m);
        if (locked != null) { ctx.getSource().sendFailure(CommandSupport.lockedMessage(locked.getName())); return 0; }
        net.luminary.network.LuminaryPackets.clearLinkPublic(a, m);
        net.luminary.network.LuminaryPackets.clearLinkPublic(b, m);
        a.setLinkedLightId(b.getId());
        b.setLinkedLightId(a.getId());
        m.markUpdated(a); m.markUpdated(b);
        ctx.getSource().sendSuccess(() -> Component.literal("Linked '" + name + "' and '" + target + "'."), true);
        return 1;
    }

    private static int unlink(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LightManager m = LightManager.get();
        // The light or its partner being locked refuses it: unlinking clears both.
        LuminaryLight locked = net.luminary.network.LuminaryPackets.lockedInLinkChange(opt.get(), null, m);
        if (locked != null) { ctx.getSource().sendFailure(CommandSupport.lockedMessage(locked.getName())); return 0; }
        net.luminary.network.LuminaryPackets.clearLinkPublic(opt.get(), m);
        m.markUpdated(opt.get());
        ctx.getSource().sendSuccess(() -> Component.literal("Unlinked '" + name + "'."), true);
        return 1;
    }

    private static int lock(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        l.setLocked(true);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal("Locked '" + name + "'."), true);
        return 1;
    }

    private static int unlock(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        l.setLocked(false);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal("Unlocked '" + name + "'."), true);
        return 1;
    }

    /** {@code addnote <light> <text>}: the text as a new line at the end of the notes, or as the notes
     *  when there are none. Refused when the notes would grow past what a light can carry. */
    private static int addNote(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        String line = StringArgumentType.getString(ctx, "text");
        String before = l.getNotes() == null ? "" : l.getNotes();
        String after = before.isEmpty() ? line : before + "\n" + line;
        if (after.length() > net.luminary.network.LuminaryProtocol.MAX_TEXT) {
            ctx.getSource().sendFailure(Component.literal("The notes on '" + l.getName() + "' would be longer than "
                    + net.luminary.network.LuminaryProtocol.MAX_TEXT + " characters. Shorten them with setnotes first."));
            return 0;
        }
        l.setNotes(after);
        LightManager.get().markUpdated(l);
        String lightName = l.getName();
        ctx.getSource().sendSuccess(() -> Component.literal("Added a line to the notes on '" + lightName + "'."), true);
        return 1;
    }

    /** Production notes; the editor lets them be changed on a locked light too. */
    private static int setNotes(CommandContext<CommandSourceStack> ctx, String text) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        l.setNotes(text);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(text.isEmpty()
                ? "Cleared the notes on '" + name + "'."
                : "Set the notes on '" + name + "'."), true);
        return 1;
    }

    /** The most characters a tag's key or value can have; LuminaryLight cuts anything past it. */
    private static final int MAX_TAG = net.luminary.network.LuminaryProtocol.MAX_TAG;

    /** The most tags settag leaves on one light, so a command loop can't make a light too big to send. */
    private static final int MAX_TAGS = 256;

    /** A tag value as typed: the rest of the line, without spaces at either end. Quotes around all of it are
     *  taken off, as they are for names, so {@code act 2} and {@code "act 2"} are the same value. */
    static String tagValue(String typed) {
        typed = typed.strip();
        com.mojang.brigadier.StringReader reader = new com.mojang.brigadier.StringReader(typed);
        if (reader.canRead() && com.mojang.brigadier.StringReader.isQuotedStringStart(reader.peek())) {
            try {
                String inside = reader.readQuotedString();
                if (!reader.canRead()) return inside;
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ignored) {
                // Not one quoted string after all, so it is the value as typed.
            }
        }
        return typed;
    }

    private static int setTag(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = resolve(ctx, StringArgumentType.getString(ctx, "name"));
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        String key = StringArgumentType.getString(ctx, "key");
        String value = tagValue(StringArgumentType.getString(ctx, "value"));
        if (key.isEmpty() || value.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("A tag needs a key and a value. Use "
                    + "/luminary light cleartag to remove one."));
            return 0;
        }
        if (key.length() > MAX_TAG || value.length() > MAX_TAG) {
            ctx.getSource().sendFailure(Component.literal("A tag's key and value can each have up to " + MAX_TAG + " characters."));
            return 0;
        }
        if (l.getTag(key) == null && l.getTags().size() >= MAX_TAGS) {
            ctx.getSource().sendFailure(Component.literal("'" + l.getName() + "' already has " + MAX_TAGS
                    + " tags. Clear one first."));
            return 0;
        }
        l.setTag(key, value);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal("Set the tag " + oneLine(key) + "=" + oneLine(value)
                + " on '" + l.getName() + "'."), true);
        return 1;
    }

    private static int clearTag(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = resolve(ctx, StringArgumentType.getString(ctx, "name"));
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        String key = StringArgumentType.getString(ctx, "key");
        if (l.getTag(key) == null) {
            ctx.getSource().sendFailure(Component.literal("'" + l.getName() + "' has no tag '" + oneLine(key) + "'."));
            return 0;
        }
        l.setTag(key, null);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal("Cleared the tag '" + oneLine(key) + "' on '" + l.getName() + "'."), true);
        return 1;
    }

    /**
     * The editor's Copy Props and Paste: the source's colour, shape, falloff, shadows, glass tint
     * and FX, with its type, group, persistence and camera-relative setting, and its brightness by
     * the one rule: the source's steady level and its flicker or pulse (one it has parked included),
     * never a mid-wave sample or a fade in flight. The target keeps its own name, position, lock,
     * notes, gobo, links and timeline. Its position is rebased when the camera-relative setting
     * changes, as setcamerarelative does; with no player running it, a player in another dimension
     * than the target, or onto an attached light, the target keeps its own camera-relative setting.
     */
    private static int copyProps(CommandContext<CommandSourceStack> ctx) {
        String sourceName = StringArgumentType.getString(ctx, "source");
        String targetName = StringArgumentType.getString(ctx, "target");
        Optional<LuminaryLight> from = resolve(ctx, sourceName);
        if (from.isEmpty()) return 0;
        Optional<LuminaryLight> to = resolve(ctx, targetName);
        if (to.isEmpty()) return 0;
        LuminaryLight s = from.get(), t = to.get();
        if (s.getId().equals(t.getId())) {
            ctx.getSource().sendFailure(Component.literal("Name two different lights."));
            return 0;
        }
        float level = s.steadyLevel();
        LuminaryLight.FalloffProfile effect = s.steadyEffect();
        // Whether the source's effect runs or waits parked, decided as mirrorRenderProps does: a
        // parked one (a toggle or a scene put it away) stays parked on the target.
        LuminaryLight.FalloffProfile.Mode srcMode = s.getFalloff().getMode();
        boolean runs = srcMode == LuminaryLight.FalloffProfile.Mode.FLICKER
                || srcMode == LuminaryLight.FalloffProfile.Mode.PULSE
                || (srcMode == LuminaryLight.FalloffProfile.Mode.TRIGGERED && s.getFadeRemainingTicks() > 0
                        && s.getPausedFalloff() != null && level != 0f);
        t.setType(s.getType());
        t.setBaseColor(s.getBaseR(), s.getBaseG(), s.getBaseB());   // the source's own colour, not a timeline frame
        t.setRadius(s.getRadius());
        t.setGroup(s.getGroup());
        t.setPersistent(s.isPersistent());
        t.setDirection(s.getDirection());
        t.setAngle(s.getAngle());
        t.setHardness(s.getHardness());
        t.setFalloffMethod(s.getFalloffMethod());
        t.setFalloffExponent(s.getFalloffExponent());
        t.setSeedSpread(s.getSeedSpread());
        t.setInnerAngle(s.getInnerAngle());
        t.setSurfaceMul(s.getSurfaceMul());
        t.setBrightR(s.getBrightR());
        t.setBrightG(s.getBrightG());
        t.setBrightB(s.getBrightB());
        t.setFogMul(s.getFogMul());
        t.setAbsoluteMul(s.getAbsoluteMul());
        t.setWidth(s.getWidth());
        t.setHeight(s.getHeight());
        t.setRoll(s.getRoll());
        // A camera-relative position is an offset from the camera, so a change of setting rebases the
        // target against the player's eyes, as setcamerarelative does, and the light stays put.
        String camNote = "";
        if (t.isCameraRelative() != s.isCameraRelative()) {
            boolean on = s.isCameraRelative();
            net.minecraft.server.level.ServerPlayer player = ctx.getSource().getPlayer();
            if (on && t.getAttachedEntityId() != null) {
                camNote = " '" + t.getName() + "' is attached to an entity, so it can't be camera relative and kept its own setting.";
            } else if (player == null) {
                camNote = " With no player running it, '" + t.getName() + "' kept its own camera-relative setting.";
            } else if (!player.level().dimension().equals(t.getDimension())) {
                // The player's eyes are in another level, so they can't measure the target's position.
                camNote = " " + player.getName().getString() + " is in " + Dimensions.shortName(player.level().dimension())
                        + ", not " + Dimensions.shortName(t.getDimension()) + " where '" + t.getName()
                        + "' is, so it kept its own camera-relative setting.";
            } else {
                Vec3 eye = player.getEyePosition();
                t.setPosition(on ? t.getPosition().subtract(eye) : t.getPosition().add(eye));
                t.setCameraRelative(on);
            }
        }
        t.setBlockShadows(s.isBlockShadows());
        t.setShadowMode(s.getShadowMode());
        t.setShadowBlockRange(s.getShadowBlockRange());
        t.setGlassTint(s.getGlassTint());
        t.setFx(s.getFx());
        // Brightness last: the target's own flicker, pulse or fade stops, its steady level is set the
        // way an explicit set is, then the source's flicker or pulse goes on, running or parked as it
        // is on the source.
        t.stopFalloffAnim();
        t.setFadeRemainingTicks(0);
        LuminaryLight.FalloffProfile idle = new LuminaryLight.FalloffProfile();
        idle.setWaveformType(s.getFalloff().getWaveformType());
        idle.setPhaseOffset(s.getFalloff().getPhaseOffset());
        idle.setEaseCurve(s.getFalloff().getEaseCurve());
        t.setFalloff(idle);
        t.applyLevel(level);
        LuminaryLight.FalloffProfile.Mode mode = effect == null ? null : effect.getMode();
        if (mode == LuminaryLight.FalloffProfile.Mode.FLICKER || mode == LuminaryLight.FalloffProfile.Mode.PULSE) {
            if (runs) {
                if (level != 0f) effect.setTargetBrightness(level);
                t.setFalloff(effect);
            } else {
                t.setPausedFalloff(effect);
            }
        }
        LightManager.get().markUpdated(t);
        String note = camNote;
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Copied the settings of '" + s.getName() + "' onto '" + t.getName() + "'." + note), true);
        return 1;
    }

    /** The ease shapes the move as it does for direction and brightness; a word it does not know
     *  counts as linear. */
    private static int animatePosition(CommandContext<CommandSourceStack> ctx, String easeStr) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        if (CommandSupport.refuseLocked(ctx, opt.get())) return 0;
        double x = DoubleArgumentType.getDouble(ctx, "x");
        double y = DoubleArgumentType.getDouble(ctx, "y");
        double z = DoubleArgumentType.getDouble(ctx, "z");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        LuminaryLight.FalloffProfile.EaseCurve ease = parseEase(easeStr);
        LuminaryLight l = opt.get();
        l.startPositionFade(new Vec3(x, y, z), ticks, ease);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Animating '%s' position to (%.2f, %.2f, %.2f) over %s [%s].", name, x, y, z, Plural.of(ticks, "tick"), ease.name())), true);
        return 1;
    }

    private static int solo(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LightManager m = LightManager.get();
        m.setSoloedLightId(opt.get().getId());
        net.luminary.network.LuminaryPackets.sendSoloLight(ctx.getSource().getServer(), opt.get().getId());
        ctx.getSource().sendSuccess(() -> Component.literal("Soloed '" + name + "'."), true);
        return 1;
    }

    /** {@code light solo} with no light: which light every player sees alone. 1 when one is, 0 when none. */
    private static int soloShow(CommandContext<CommandSourceStack> ctx) {
        LightManager m = LightManager.get();
        if (m == null) { ctx.getSource().sendFailure(Component.literal("Light manager not available.")); return 0; }
        java.util.UUID id = m.getSoloedLightId();
        if (id == null) {
            ctx.getSource().sendSuccess(() -> Component.literal("No light is soloed."), false);
            return 0;
        }
        // Deleting the soloed light ends the solo, so a missing one is only a safety net.
        String shown = m.getLight(id).map(l -> "'" + l.getName() + "'").orElse("a light that is gone");
        ctx.getSource().sendSuccess(() -> Component.literal(shown
                + " is soloed: every player sees only that light. /luminary light unsolo ends it."), false);
        return 1;
    }

    private static int unsolo(CommandContext<CommandSourceStack> ctx) {
        LightManager m = LightManager.get();
        if (m == null) return 0;
        m.setSoloedLightId(null);
        net.luminary.network.LuminaryPackets.sendSoloLight(ctx.getSource().getServer(), null);
        ctx.getSource().sendSuccess(() -> Component.literal("Solo cleared."), true);
        return 1;
    }

    private static int animateDirection(CommandContext<CommandSourceStack> ctx, String easeStr) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        if (CommandSupport.refuseLocked(ctx, opt.get())) return 0;
        double dx = DoubleArgumentType.getDouble(ctx, "dx");
        double dy = DoubleArgumentType.getDouble(ctx, "dy");
        double dz = DoubleArgumentType.getDouble(ctx, "dz");
        // Below a length of 0.0001 the aim normalises to zero, as in setDirection.
        if (dx * dx + dy * dy + dz * dz < 1e-8) {
            ctx.getSource().sendFailure(Component.literal("A direction needs at least one non-zero part, and a length of at least 0.0001."));
            return 0;
        }
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        LuminaryLight.FalloffProfile.EaseCurve ease = parseEase(easeStr);
        LuminaryLight l = opt.get();
        l.startDirectionAnim(new Vec3(dx, dy, dz), ticks, ease);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Animating '%s' direction to (%.3f, %.3f, %.3f) over %s [%s].",
                name, dx, dy, dz, Plural.of(ticks, "tick"), ease.name())), true);
        return 1;
    }

    private static int animateCone(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        float degrees = FloatArgumentType.getFloat(ctx, "degrees");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        opt.get().startConeAnim(degrees, ticks);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Animating '%s' cone to %.1f deg over %s.", name, degrees, Plural.of(ticks, "tick"))), true);
        return 1;
    }

    /**
     * A null {@code easeStr} fades with the light's stored ease and leaves it as it is, as fadeto
     * does; an ease word (one it does not know counts as linear) becomes the light's stored ease.
     */
    private static int animateBrightness(CommandContext<CommandSourceStack> ctx, String easeStr) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        if (CommandSupport.refuseLocked(ctx, opt.get())) return 0;
        float target = FloatArgumentType.getFloat(ctx, "target");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        LuminaryLight l = opt.get();
        if (easeStr == null) l.startFade(target, ticks);
        else l.startFade(target, ticks, parseEase(easeStr));
        LuminaryLight.FalloffProfile.EaseCurve ease = l.getFalloff().getEaseCurve();
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Animating '%s' brightness to %.2f over %s [%s].",
                name, target, Plural.of(ticks, "tick"), ease.name())), true);
        return 1;
    }

    private static int animationPlay(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        if (l.getAnimSequence() == null || l.getAnimSequence().keyframes.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("'" + name + "' has no keyframe sequence set."));
            return 0;
        }
        l.startAnimSeq();
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal("Playing keyframe sequence on '" + name + "'."), true);
        return 1;
    }

    private static int animationStop(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = resolve(ctx, name);
        if (opt.isEmpty()) return 0;
        opt.get().stopAnimSeq();
        // Every client's copy says whether the timeline plays, so tell them it stopped.
        LightManager.get().markUpdated(opt.get());
        ctx.getSource().sendSuccess(() -> Component.literal("Stopped keyframe sequence on '" + name + "'."), true);
        return 1;
    }

    private static LuminaryLight.FalloffProfile.EaseCurve parseEase(String s) {
        try {
            return LuminaryLight.FalloffProfile.EaseCurve.valueOf(s.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return LuminaryLight.FalloffProfile.EaseCurve.LINEAR;
        }
    }


    private static Optional<LuminaryLight> resolve(CommandContext<CommandSourceStack> ctx, String name) {
        LightManager m = LightManager.get();
        if (m == null) {
            ctx.getSource().sendFailure(Component.literal("Light manager not available."));
            return Optional.empty();
        }
        Optional<LuminaryLight> opt = m.getLightByName(name);
        if (opt.isEmpty()) ctx.getSource().sendFailure(Component.literal("No light named '" + name + "'."));
        return opt;
    }

    private static int exportLightClipboard(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        String base64 = ImportExportManager.exportLightToClipboardString(
                ctx.getSource().getServer(), name);
        if (base64 == null) {
            ctx.getSource().sendFailure(Component.literal("No light named '" + name + "'."));
            return 0;
        }
        return ClipboardExport.deliver(ctx, base64, "light '" + name + "'",
                file -> ImportExportManager.exportLight(ctx.getSource().getServer(), name, file));
    }

    private static int exportLightFile(CommandContext<CommandSourceStack> ctx) {
        String name     = StringArgumentType.getString(ctx, "name");
        String filename = StringArgumentType.getString(ctx, "filename");
        if (resolve(ctx, name).isEmpty()) return 0;
        boolean ok = ImportExportManager.exportLight(ctx.getSource().getServer(), name, filename);
        if (ok) {
            ctx.getSource().sendSuccess(() ->
                    Component.literal("Light '" + name + "' exported to exports/" + ImportExportManager.baseName(filename) + ".json"), true);
            return 1;
        }
        ctx.getSource().sendFailure(Component.literal("Export of light '" + name + "' failed. Check the server log."));
        return 0;
    }

    private static int importLightFile(CommandContext<CommandSourceStack> ctx) {
        String filename = StringArgumentType.getString(ctx, "filename");
        ImportExportManager.ImportResult result =
                ImportExportManager.importFile(ctx.getSource().getServer(), filename);
        if (result.success()) {
            // The file can carry scenes too, and importing creates them.
            net.luminary.network.LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
            ctx.getSource().sendSuccess(() ->
                    Component.literal("Imported " + Plural.of(result.lights(), "light") + " from " + ImportExportManager.baseName(filename) + ".json"
                            + result.lockedKeptNote()), true);
            return result.lights();
        }
        ctx.getSource().sendFailure(Component.literal("Import failed: " + result.error()));
        return 0;
    }
}
