package net.luminary.command.commands;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.luminary.light.LightManager;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * /luminary postprocess - the Global tab's Post-Processing (Photon): exposure, saturation,
 * contrast and bloom for everyone without a per-player override (/luminary pp). It has its own
 * name rather than living under /luminary pp, where a word like "global" would hide a player of
 * that name. Ranges match /luminary pp.
 */
public class PostProcessCommands {

    private enum Field { EXPOSURE, SATURATION, CONTRAST, BLOOM }

    /** Exposure is a bias in stops (EV) added to the pack's own exposure, so 0 changes nothing. */
    static final float NEUTRAL_EXPOSURE_BIAS = 0f;
    /** Saturation, contrast and bloom multiply the pack's own values, so 1 changes nothing. */
    static final float NEUTRAL = 1f;

    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("postprocess")
                .executes(PostProcessCommands::show)
                .then(Commands.literal("set")
                        .then(Commands.argument("exposure", FloatArgumentType.floatArg(-10f, 10f))
                                .then(Commands.argument("saturation", FloatArgumentType.floatArg(0f, 10f))
                                        .then(Commands.argument("contrast", FloatArgumentType.floatArg(0f, 10f))
                                                .then(Commands.argument("bloom", FloatArgumentType.floatArg(0f, 10f))
                                                        .executes(PostProcessCommands::setAll))))))
                .then(Commands.literal("exposure")
                        .then(Commands.argument("value", FloatArgumentType.floatArg(-10f, 10f))
                                .executes(ctx -> setOne(ctx, Field.EXPOSURE))))
                .then(Commands.literal("saturation")
                        .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 10f))
                                .executes(ctx -> setOne(ctx, Field.SATURATION))))
                .then(Commands.literal("contrast")
                        .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 10f))
                                .executes(ctx -> setOne(ctx, Field.CONTRAST))))
                .then(Commands.literal("bloom")
                        .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 10f))
                                .executes(ctx -> setOne(ctx, Field.BLOOM))))
                // The Global tab's Reset All: every value back to neutral, the shader pack's own look.
                .then(Commands.literal("reset")
                        .executes(ctx -> apply(ctx, NEUTRAL_EXPOSURE_BIAS, NEUTRAL, NEUTRAL, NEUTRAL))));
    }

    private static LightManager manager(CommandContext<CommandSourceStack> ctx) {
        LightManager m = LightManager.get();
        if (m == null) ctx.getSource().sendFailure(Component.literal("Light manager not available."));
        return m;
    }

    private static int show(CommandContext<CommandSourceStack> ctx) {
        LightManager m = manager(ctx);
        if (m == null) return 0;
        ctx.getSource().sendSuccess(() -> Component.literal(describe(m.getPpExposureBias(), m.getPpSaturation(),
                m.getPpContrast(), m.getPpBloom())), false);
        return 1;
    }

    private static int setAll(CommandContext<CommandSourceStack> ctx) {
        return apply(ctx,
                FloatArgumentType.getFloat(ctx, "exposure"),
                FloatArgumentType.getFloat(ctx, "saturation"),
                FloatArgumentType.getFloat(ctx, "contrast"),
                FloatArgumentType.getFloat(ctx, "bloom"));
    }

    /** One value changed, the other three kept as they are. */
    private static int setOne(CommandContext<CommandSourceStack> ctx, Field field) {
        LightManager m = manager(ctx);
        if (m == null) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        return apply(ctx,
                field == Field.EXPOSURE ? v : m.getPpExposureBias(),
                field == Field.SATURATION ? v : m.getPpSaturation(),
                field == Field.CONTRAST ? v : m.getPpContrast(),
                field == Field.BLOOM ? v : m.getPpBloom());
    }

    private static int apply(CommandContext<CommandSourceStack> ctx, float e, float s, float c, float b) {
        LightManager m = manager(ctx);
        if (m == null) return 0;
        m.setPostProcess(e, s, c, b);   // saved with the world and sent to every player
        ctx.getSource().sendSuccess(() -> Component.literal(describe(e, s, c, b)), true);
        return 1;
    }

    private static String describe(float e, float s, float c, float b) {
        return "Global post-processing: " + describeValues(e, s, c, b) + ".";
    }

    /** The four values as players read them: exposure as a bias in EV, where 0 is neutral, and the
     *  others as multipliers, where 1 is neutral. "(all neutral)" when nothing is changed. */
    static String describeValues(float e, float s, float c, float b) {
        String text = String.format(Locale.ROOT, "exposure bias %+.2f EV, saturation %.2f, contrast %.2f, bloom %.2f",
                e, s, c, b);
        boolean neutral = e == NEUTRAL_EXPOSURE_BIAS && s == NEUTRAL && c == NEUTRAL && b == NEUTRAL;
        return neutral ? text + " (all neutral, the shader pack's own look)" : text;
    }
}
