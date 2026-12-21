package net.luminary.command.commands;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.luminary.light.LightManager;
import net.luminary.light.LuminaryLight;
import net.luminary.light.LuminaryLight.AnimKeyframe;
import net.luminary.light.LuminaryLight.AnimSequence;
import net.luminary.light.LuminaryLight.FalloffProfile.EaseCurve;
import net.luminary.util.ColorParser;
import net.luminary.util.Plural;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Random;
import java.util.TreeSet;

/**
 * /luminary light timeline: the Timeline window's keyframe editing. A keyframe is named by its
 * tick, so a function that sets the same key twice changes it instead of adding a second one.
 * Editing keys leaves a playing timeline running. clear and preset replace the whole timeline,
 * which stops it until /luminary light animation play starts it again.
 */
public final class TimelineCommands {

    private TimelineCommands() {}

    /** The Timeline window's tick and length boxes stop at 12000 ticks (ten minutes). */
    private static final int MAX_TICK = 12000;

    /** The Timeline window's preset buttons, in its order. */
    public static final List<String> PRESETS = List.of("candle", "fire", "neon", "lightning", "pulse", "strobe");

    private static final List<String> EASES = LightCommands.lowerNames(EaseCurve.values());

    /** Ticks that hold a keyframe on the light named earlier in the command. */
    private static final SuggestionProvider<CommandSourceStack> KEY_TICKS = CommandSupport.suggest((ctx, builder) -> {
        LightManager m = LightManager.get();
        String name;
        try {
            name = StringArgumentType.getString(ctx, "name");
        } catch (IllegalArgumentException notTypedYet) {
            return builder.buildFuture();
        }
        if (m != null) {
            m.getLightByName(name).map(LuminaryLight::getAnimSequence).ifPresent(seq -> {
                TreeSet<Integer> ticks = new TreeSet<>();
                for (AnimKeyframe kf : seq.keyframes) ticks.add(kf.tickOffset);
                ticks.forEach(builder::suggest);
            });
        }
        return builder.buildFuture();
    });

    static LiteralArgumentBuilder<CommandSourceStack> build() {
        return Commands.literal("timeline")
                .then(Commands.literal("list")
                        .then(CommandSupport.lightArg("name")
                                .executes(TimelineCommands::list)))
                .then(Commands.literal("clear")
                        .then(CommandSupport.lightArg("name")
                                .executes(CommandSupport.unlocked(TimelineCommands::clear))))
                .then(Commands.literal("loop")
                        .then(CommandSupport.lightArg("name")
                                .then(Commands.argument("value", BoolArgumentType.bool())
                                        .executes(CommandSupport.unlocked(TimelineCommands::loop)))))
                .then(Commands.literal("length")
                        .then(CommandSupport.lightArg("name")
                                .then(Commands.argument("ticks", IntegerArgumentType.integer(0, MAX_TICK))
                                        .executes(CommandSupport.unlocked(TimelineCommands::length)))))
                .then(Commands.literal("preset")
                        .then(CommandSupport.lightArg("name")
                                .then(Commands.argument("preset", StringArgumentType.word())
                                        .suggests(CommandSupport.words(PRESETS))
                                        .executes(CommandSupport.unlocked(TimelineCommands::preset)))))
                .then(Commands.literal("addkey")
                        .then(CommandSupport.lightArg("name")
                                .then(Commands.argument("tick", IntegerArgumentType.integer(0, MAX_TICK))
                                        .executes(CommandSupport.unlocked(ctx -> addKey(ctx, false, false)))
                                        .then(Commands.argument("brightness", FloatArgumentType.floatArg())
                                                .executes(CommandSupport.unlocked(ctx -> addKey(ctx, true, false)))
                                                .then(Commands.argument("color", StringArgumentType.greedyString())
                                                        .executes(CommandSupport.unlocked(ctx -> addKey(ctx, true, true))))))))
                .then(Commands.literal("removekey")
                        .then(CommandSupport.lightArg("name")
                                .then(keyTick()
                                        .executes(CommandSupport.unlocked(TimelineCommands::removeKey)))))
                .then(Commands.literal("setkey")
                        .then(CommandSupport.lightArg("name")
                                .then(keyTick()
                                        .then(Commands.literal("tick")
                                                .then(Commands.argument("newTick", IntegerArgumentType.integer(0, MAX_TICK))
                                                        .executes(CommandSupport.unlocked(TimelineCommands::moveKey))))
                                        .then(Commands.literal("brightness")
                                                .then(Commands.argument("value", FloatArgumentType.floatArg())
                                                        .executes(CommandSupport.unlocked(TimelineCommands::keyBrightness))))
                                        .then(Commands.literal("color")
                                                .then(Commands.argument("color", StringArgumentType.greedyString())
                                                        .executes(CommandSupport.unlocked(TimelineCommands::keyColor))))
                                        .then(Commands.literal("ease")
                                                .then(Commands.argument("ease", StringArgumentType.word())
                                                        .suggests(CommandSupport.words(EASES))
                                                        .executes(CommandSupport.unlocked(TimelineCommands::keyEase))))
                                        .then(track("position", true))
                                        .then(track("direction", false)))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, Integer> keyTick() {
        return Commands.argument("tick", IntegerArgumentType.integer(0, MAX_TICK)).suggests(KEY_TICKS);
    }

    /** A keyframe's optional position or direction: three numbers, fromlight, or clear. */
    private static LiteralArgumentBuilder<CommandSourceStack> track(String literal, boolean position) {
        return Commands.literal(literal)
                .then(Commands.literal("fromlight")
                        .executes(CommandSupport.unlocked(ctx -> keyTrackFromLight(ctx, position))))
                .then(Commands.literal("clear")
                        .executes(CommandSupport.unlocked(ctx -> keyTrackClear(ctx, position))))
                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                        .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                        .executes(CommandSupport.unlocked(ctx -> keyTrackSet(ctx, position))))));
    }

    // ---- whole timeline ----

    private static int list(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        AnimSequence seq = l.getAnimSequence();
        if (seq == null) {
            ctx.getSource().sendSuccess(() -> Component.literal("'" + l.getName() + "' has no timeline."), false);
            return 0;
        }
        List<AnimKeyframe> keys = seq.getSorted();
        List<String> lines = new java.util.ArrayList<>();
        lines.add(String.format(Locale.ROOT,
                "'%s' timeline: %s, %s, %s long%s%s",
                l.getName(), Plural.of(keys.size(), "keyframe"), seq.loop ? "loops" : "plays once", Plural.of(seq.getTotalTicks(), "tick"),
                seq.durationTicks > 0 ? "" : " (ends at its last keyframe)",
                l.isAnimSeqPlaying() ? ", playing" : ""));
        for (AnimKeyframe kf : keys) {
            // Position and direction stay on their keyframe's line.
            StringBuilder row = new StringBuilder(String.format(Locale.ROOT, "  tick %d: brightness %.2f, colour (%.2f, %.2f, %.2f), %s",
                    kf.tickOffset, kf.brightness, kf.r, kf.g, kf.b, kf.ease.name().toLowerCase(Locale.ROOT)));
            if (kf.hasPos()) row.append(String.format(Locale.ROOT, ", position (%.2f, %.2f, %.2f)", kf.posX, kf.posY, kf.posZ));
            if (kf.hasDir()) row.append(String.format(Locale.ROOT, ", direction (%.2f, %.2f, %.2f)", kf.dirX, kf.dirY, kf.dirZ));
            lines.add(row.toString());
        }
        CommandSupport.sendLines(ctx.getSource(), lines);
        return keys.size();
    }

    private static int clear(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        if (l.getAnimSequence() == null) {
            ctx.getSource().sendSuccess(() -> Component.literal("'" + l.getName() + "' has no timeline."), false);
            return 1;
        }
        l.setAnimSequence(null);
        return changed(ctx, l, "Cleared the timeline on '" + l.getName() + "'.");
    }

    private static int loop(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        boolean v = BoolArgumentType.getBool(ctx, "value");
        sequenceOf(l).loop = v;
        return changed(ctx, l, "'" + l.getName() + "' timeline now " + (v ? "loops." : "plays once."));
    }

    private static int length(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        sequenceOf(l).durationTicks = ticks;
        return changed(ctx, l, ticks > 0
                ? "'" + l.getName() + "' timeline is now " + Plural.of(ticks, "tick") + " long."
                : "'" + l.getName() + "' timeline now ends at its last keyframe.");
    }

    private static int preset(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        String preset = StringArgumentType.getString(ctx, "preset").toLowerCase(Locale.ROOT);
        // Built around the light's own colour, not a frame of a timeline playing now.
        AnimSequence seq = presetSequence(preset, l.getBaseR(), l.getBaseG(), l.getBaseB());
        if (seq == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown preset '" + preset + "'. Use: " + String.join(", ", PRESETS)));
            return 0;
        }
        l.setAnimSequence(seq);
        return changed(ctx, l, "Put the " + preset + " timeline on '" + l.getName() + "', in its current colour. "
                + "Start it with /luminary light animation play " + l.getName() + ".");
    }

    // ---- keyframes ----

    private static int addKey(CommandContext<CommandSourceStack> ctx, boolean hasBrightness, boolean hasColor) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        int tick = IntegerArgumentType.getInteger(ctx, "tick");
        // Like + Key in the window, a value not given is the light's base setting: the level and
        // colour it is set to, not a frame of a flicker, pulse or timeline playing now.
        LuminaryLight.Base base = l.getBase();
        float brightness = hasBrightness ? FloatArgumentType.getFloat(ctx, "brightness") : base.brightness();
        float[] rgb = {base.r(), base.g(), base.b()};
        if (hasColor) {
            rgb = ColorParser.parse(StringArgumentType.getString(ctx, "color"));
            if (rgb == null) {
                ctx.getSource().sendFailure(Component.literal("Invalid colour. Use #RRGGBB, 255 136 0, or 1.0 0.53 0.0."));
                return 0;
            }
        }
        String values = String.format(Locale.ROOT, "brightness %.2f, colour (%.2f, %.2f, %.2f)",
                brightness, rgb[0], rgb[1], rgb[2]);
        AnimKeyframe existing = keyAt(l, tick);
        if (existing != null) {
            existing.brightness = brightness;
            existing.r = rgb[0];
            existing.g = rgb[1];
            existing.b = rgb[2];
            return changed(ctx, l, "Updated the keyframe at tick " + tick + " on '" + l.getName() + "': " + values + ".");
        }
        sequenceOf(l).keyframes.add(new AnimKeyframe(tick, brightness, rgb[0], rgb[1], rgb[2], EaseCurve.LINEAR));
        return changed(ctx, l, "Added a keyframe at tick " + tick + " on '" + l.getName() + "': " + values + ".");
    }

    private static int removeKey(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        AnimKeyframe kf = key(ctx, l);
        if (kf == null) return 0;
        AnimSequence seq = l.getAnimSequence();
        seq.keyframes.remove(kf);
        if (seq.keyframes.isEmpty()) l.stopAnimSeq();   // nothing left to play
        return changed(ctx, l, "Removed the keyframe at tick " + kf.tickOffset + " from '" + l.getName() + "'.");
    }

    private static int moveKey(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        AnimKeyframe kf = key(ctx, l);
        if (kf == null) return 0;
        int from = kf.tickOffset;
        int to = IntegerArgumentType.getInteger(ctx, "newTick");
        if (to != from && keyAt(l, to) != null) {
            ctx.getSource().sendFailure(Component.literal(
                    "'" + l.getName() + "' already has a keyframe at tick " + to + "."));
            return 0;
        }
        kf.tickOffset = to;
        return changed(ctx, l, "Moved the keyframe at tick " + from + " on '" + l.getName() + "' to tick " + to + ".");
    }

    private static int keyBrightness(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        AnimKeyframe kf = key(ctx, l);
        if (kf == null) return 0;
        kf.brightness = FloatArgumentType.getFloat(ctx, "value");
        return changed(ctx, l, String.format(Locale.ROOT, "Keyframe at tick %d on '%s' now has brightness %.2f.",
                kf.tickOffset, l.getName(), kf.brightness));
    }

    private static int keyColor(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        AnimKeyframe kf = key(ctx, l);
        if (kf == null) return 0;
        float[] rgb = ColorParser.parse(StringArgumentType.getString(ctx, "color"));
        if (rgb == null) {
            ctx.getSource().sendFailure(Component.literal("Invalid colour. Use #RRGGBB, 255 136 0, or 1.0 0.53 0.0."));
            return 0;
        }
        kf.r = rgb[0];
        kf.g = rgb[1];
        kf.b = rgb[2];
        return changed(ctx, l, String.format(Locale.ROOT, "Keyframe at tick %d on '%s' now has colour (%.2f, %.2f, %.2f).",
                kf.tickOffset, l.getName(), kf.r, kf.g, kf.b));
    }

    /** The ease used on the way from this keyframe to the next one. */
    private static int keyEase(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        AnimKeyframe kf = key(ctx, l);
        if (kf == null) return 0;
        String given = StringArgumentType.getString(ctx, "ease");
        EaseCurve ease = LightCommands.parseEnum(EaseCurve.class, given);
        if (ease == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown ease '" + given + "'. Use: " + String.join(", ", EASES)));
            return 0;
        }
        kf.ease = ease;
        return changed(ctx, l, "Keyframe at tick " + kf.tickOffset + " on '" + l.getName() + "' now eases "
                + ease.name().toLowerCase(Locale.ROOT) + ".");
    }

    private static int keyTrackSet(CommandContext<CommandSourceStack> ctx, boolean position) {
        double x = DoubleArgumentType.getDouble(ctx, "x");
        double y = DoubleArgumentType.getDouble(ctx, "y");
        double z = DoubleArgumentType.getDouble(ctx, "z");
        // The same rule as setdirection and animate direction: too short a vector has no direction.
        if (!position && x * x + y * y + z * z < 1e-8) {
            ctx.getSource().sendFailure(Component.literal("A direction needs at least one non-zero part, and a length of at least 0.0001."));
            return 0;
        }
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        return setTrack(ctx, opt.get(), position, new Vec3(x, y, z));
    }

    /** The window's Set from Light: the light's position or aim as it is now. */
    private static int keyTrackFromLight(CommandContext<CommandSourceStack> ctx, boolean position) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        return setTrack(ctx, l, position, position ? l.getPosition() : l.getDirection());
    }

    private static int setTrack(CommandContext<CommandSourceStack> ctx, LuminaryLight l, boolean position, Vec3 v) {
        AnimKeyframe kf = key(ctx, l);
        if (kf == null) return 0;
        if (position) {
            kf.posX = (float) v.x;
            kf.posY = (float) v.y;
            kf.posZ = (float) v.z;
        } else {
            kf.dirX = (float) v.x;
            kf.dirY = (float) v.y;
            kf.dirZ = (float) v.z;
        }
        return changed(ctx, l, String.format(Locale.ROOT, "Keyframe at tick %d on '%s' now %s (%.2f, %.2f, %.2f).",
                kf.tickOffset, l.getName(), position ? "moves the light to" : "aims the light along", v.x, v.y, v.z));
    }

    private static int keyTrackClear(CommandContext<CommandSourceStack> ctx, boolean position) {
        Optional<LuminaryLight> opt = light(ctx);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        AnimKeyframe kf = key(ctx, l);
        if (kf == null) return 0;
        if (position) {
            kf.posX = Float.NaN;
            kf.posY = Float.NaN;
            kf.posZ = Float.NaN;
        } else {
            kf.dirX = Float.NaN;
            kf.dirY = Float.NaN;
            kf.dirZ = Float.NaN;
        }
        return changed(ctx, l, "Keyframe at tick " + kf.tickOffset + " on '" + l.getName() + "' no longer "
                + (position ? "moves" : "aims") + " the light.");
    }

    // ---- helpers ----

    private static Optional<LuminaryLight> light(CommandContext<CommandSourceStack> ctx) {
        return CommandSupport.light(ctx, StringArgumentType.getString(ctx, "name"));
    }

    private static AnimKeyframe keyAt(LuminaryLight l, int tick) {
        AnimSequence seq = l.getAnimSequence();
        if (seq == null) return null;
        for (AnimKeyframe kf : seq.keyframes) {
            if (kf.tickOffset == tick) return kf;
        }
        return null;
    }

    /** The keyframe at the command's tick, or null with the failure already sent. */
    private static AnimKeyframe key(CommandContext<CommandSourceStack> ctx, LuminaryLight l) {
        int tick = IntegerArgumentType.getInteger(ctx, "tick");
        AnimKeyframe kf = keyAt(l, tick);
        if (kf == null) {
            ctx.getSource().sendFailure(Component.literal("'" + l.getName() + "' has no keyframe at tick " + tick
                    + ". /luminary light timeline list " + l.getName() + " shows them."));
        }
        return kf;
    }

    /** The light's timeline, made when it has none. A new one loops, as in the Timeline window. */
    private static AnimSequence sequenceOf(LuminaryLight l) {
        if (l.getAnimSequence() == null) l.setAnimSequence(new AnimSequence(true));
        return l.getAnimSequence();
    }

    private static int changed(CommandContext<CommandSourceStack> ctx, LuminaryLight l, String message) {
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(message), true);
        return 1;
    }

    /**
     * The Timeline window's preset sequences, built around a light's colour, or null for a name
     * not in {@link #PRESETS}. Fire uses a fixed seed, so it comes out the same every time.
     */
    public static AnimSequence presetSequence(String preset, float br, float bg, float bb) {
        AnimSequence seq = new AnimSequence(true);
        switch (preset) {
            case "candle" -> {
                seq.durationTicks = 80;
                int[][] pts = {{0,90},{8,70},{16,100},{24,60},{32,85},{40,75},{48,100},{56,80},{64,65},{72,90},{80,90}};
                for (int[] p : pts) {
                    float f = p[1] / 100f;
                    seq.keyframes.add(new AnimKeyframe(p[0], f * 1.2f, br * f, bg * f * 0.9f, bb * f * 0.5f, EaseCurve.EASE_IN_OUT));
                }
            }
            case "fire" -> {
                seq.durationTicks = 40;
                Random rng = new Random(7);
                for (int t = 0; t <= 40; t += 4) {
                    float f = 0.5f + rng.nextFloat() * 0.5f;
                    seq.keyframes.add(new AnimKeyframe(t, f * 1.6f,
                            br * (0.88f + rng.nextFloat() * 0.12f), bg * (0.6f + rng.nextFloat() * 0.3f), bb * 0.2f,
                            EaseCurve.LINEAR));
                }
            }
            case "neon" -> {
                seq.durationTicks = 30;
                int[][] pts = {{0,100},{3,20},{4,100},{7,80},{10,95},{13,10},{14,100},{17,90},{20,100},{23,30},{24,100},{27,90},{30,100}};
                for (int[] p : pts) {
                    float f = p[1] / 100f;
                    seq.keyframes.add(new AnimKeyframe(p[0], f * 2f, br, bg, bb, EaseCurve.LINEAR));
                }
            }
            case "lightning" -> {
                seq.loop = false;
                seq.durationTicks = 200;
                int[][] pts = {{0,0},{60,100},{62,0},{63,80},{65,0},{120,0},{122,100},{124,0},{200,0}};
                for (int[] p : pts) {
                    float f = p[1] / 100f;
                    seq.keyframes.add(new AnimKeyframe(p[0], f * 4f, br, bg * 0.95f, bb * 0.8f, EaseCurve.LINEAR));
                }
            }
            case "pulse" -> {
                seq.durationTicks = 60;
                for (int t = 0; t <= 60; t += 5) {
                    float f = 0.5f + 0.5f * (float) Math.sin((t / 60.0) * Math.PI * 2);
                    seq.keyframes.add(new AnimKeyframe(t, f * 2f, br, bg, bb, EaseCurve.EASE_IN_OUT));
                }
            }
            case "strobe" -> {
                seq.durationTicks = 20;
                for (int t = 0; t <= 20; t += 2) {
                    seq.keyframes.add(new AnimKeyframe(t, (t % 4 == 0) ? 2f : 0f, br, bg, bb, EaseCurve.LINEAR));
                }
            }
            default -> {
                return null;
            }
        }
        return seq;
    }
}
