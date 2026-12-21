package net.luminary.command.commands;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.luminary.light.LightManager;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * /luminary pp: per-player post-processing overrides. A player with an override gets those
 * four values instead of the global grade; everyone else follows Global. Single-property
 * subcommands start from the player's current override (or the globals) so they compose.
 * Targets resolve through game profiles, so a logged-off player's override can still be
 * edited or reset from the console.
 */
public class PlayerPpCommands {

    private enum Field { EXPOSURE, SATURATION, CONTRAST, BLOOM }

    /** Online names plus every name already holding an override (they may be offline). */
    private static final SuggestionProvider<CommandSourceStack> PP_TARGETS = CommandSupport.suggest((ctx, builder) -> {
        //? if >=26.4 {
        /*for (String name : ctx.getSource().getServer().getPlayerNames()) {
*///?} else {
        for (String name : ctx.getSource().getOnlinePlayerNames()) {
//?}
            builder.suggest(name);
        }
        LightManager m = LightManager.get();
        if (m != null) {
            for (LightManager.PlayerPp pp : m.getAllPlayerPp().values()) builder.suggest(pp.name());
        }
        return builder.buildFuture();
    });

    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("pp")
                .then(Commands.literal("list")
                        .executes(PlayerPpCommands::list))
                // The game-profile argument refuses @s on every version, as vanilla /op does,
                // because @s can be any entity. A bare @s gets its own branch: the player running
                // the command. Everything else, @s[type=player] included, parses as a game profile.
                .then(actions(Commands.literal("@s"), PlayerPpCommands::self))
                .then(actions(Commands.argument("player", GameProfileArgument.gameProfile())
                        .suggests(PP_TARGETS), PlayerPpCommands::profiles)));
    }

    /** Who a /luminary pp command acts on. */
    @FunctionalInterface
    private interface Targets {
        Collection<Target> resolve(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException;
    }

    /** The subcommands under a target, the same for @s and for a player name or selector. */
    private static <T extends ArgumentBuilder<CommandSourceStack, T>> T actions(T target, Targets targets) {
        return target
                .then(Commands.literal("set")
                        .then(Commands.argument("exposure", FloatArgumentType.floatArg(-10f, 10f))
                                .then(Commands.argument("saturation", FloatArgumentType.floatArg(0f, 10f))
                                        .then(Commands.argument("contrast", FloatArgumentType.floatArg(0f, 10f))
                                                .then(Commands.argument("bloom", FloatArgumentType.floatArg(0f, 10f))
                                                        .executes(ctx -> setAll(ctx, targets)))))))
                .then(Commands.literal("exposure")
                        .then(Commands.argument("value", FloatArgumentType.floatArg(-10f, 10f))
                                .executes(ctx -> setOne(ctx, targets, Field.EXPOSURE))))
                .then(Commands.literal("saturation")
                        .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 10f))
                                .executes(ctx -> setOne(ctx, targets, Field.SATURATION))))
                .then(Commands.literal("contrast")
                        .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 10f))
                                .executes(ctx -> setOne(ctx, targets, Field.CONTRAST))))
                .then(Commands.literal("bloom")
                        .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 10f))
                                .executes(ctx -> setOne(ctx, targets, Field.BLOOM))))
                .then(Commands.literal("reset")
                        .executes(ctx -> reset(ctx, targets)));
    }

    /** Loader- and version-neutral resolved target. The argument's result type changed at
     *  1.21.9 (authlib GameProfile -> vanilla NameAndId), so both convert to this. */
    private record Target(UUID id, String name) {}

    /** @s: the player running the command, also under /execute as. The console or a command
     *  block gets the game's own "a player is required" error. */
    private static Collection<Target> self(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        net.minecraft.server.level.ServerPlayer player = ctx.getSource().getPlayerOrException();
        return java.util.List.of(new Target(player.getUUID(), player.getScoreboardName()));
    }

    private static Collection<Target> profiles(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        java.util.List<Target> out = new java.util.ArrayList<>();
//? if <1.21.9 {
        for (com.mojang.authlib.GameProfile p : GameProfileArgument.getGameProfiles(ctx, "player")) {
            out.add(new Target(p.getId(), p.getName()));
        }
//?} else {

        /*for (net.minecraft.server.players.NameAndId p : GameProfileArgument.getGameProfiles(ctx, "player")) {
            out.add(new Target(p.id(), p.name()));
        }
*///?}
        return out;
    }

    private static String nameOf(Target profile) {
        return profile.name() != null && !profile.name().isEmpty()
                ? profile.name() : profile.id().toString();
    }

    /**
     * A name that resolves to a profile but has never played here would otherwise get an override
     * that nobody can use. Accept players who are online, already have an override, or have a
     * saved player-data file in this world (the folder moved in 26.1, so go through LevelResource).
     */
    private static boolean hasJoined(CommandSourceStack src, LightManager m, Target profile) {
        UUID id = profile.id();
        boolean known = id != null && (src.getServer().getPlayerList().getPlayer(id) != null
                || m.getPlayerPp(id) != null
                || java.nio.file.Files.exists(src.getServer()
                        .getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR)
                        .resolve(id + ".dat")));
        if (!known) {
            String name = profile.name() != null && !profile.name().isEmpty() ? profile.name() : String.valueOf(id);
            src.sendFailure(Component.literal("No player called '" + name + "' has joined this server."));
        }
        return known;
    }

    private static int setAll(CommandContext<CommandSourceStack> ctx, Targets targets) throws CommandSyntaxException {
        LightManager m = LightManager.get();
        if (m == null) {
            ctx.getSource().sendFailure(Component.literal("Light manager not available."));
            return 0;
        }
        float e = FloatArgumentType.getFloat(ctx, "exposure");
        float s = FloatArgumentType.getFloat(ctx, "saturation");
        float c = FloatArgumentType.getFloat(ctx, "contrast");
        float b = FloatArgumentType.getFloat(ctx, "bloom");
        int count = 0;
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (Target profile : targets.resolve(ctx)) {
            if (!hasJoined(ctx.getSource(), m, profile)) continue;
            String name = nameOf(profile);
            m.setPlayerPp(profile.id(), name, e, s, c, b);
            lines.add("Post-processing for " + name
                    + ": " + PostProcessCommands.describeValues(e, s, c, b) + ".");
            count++;
        }
        CommandSupport.sendLines(ctx.getSource(), lines, true);
        return count;
    }

    private static int setOne(CommandContext<CommandSourceStack> ctx, Targets targets, Field field)
            throws CommandSyntaxException {
        LightManager m = LightManager.get();
        if (m == null) {
            ctx.getSource().sendFailure(Component.literal("Light manager not available."));
            return 0;
        }
        float value = FloatArgumentType.getFloat(ctx, "value");
        int count = 0;
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (Target profile : targets.resolve(ctx)) {
            if (!hasJoined(ctx.getSource(), m, profile)) continue;
            LightManager.PlayerPp cur = m.getPlayerPp(profile.id());
            float e = cur != null ? cur.exposureBias() : m.getPpExposureBias();
            float s = cur != null ? cur.saturation()   : m.getPpSaturation();
            float c = cur != null ? cur.contrast()     : m.getPpContrast();
            float b = cur != null ? cur.bloom()        : m.getPpBloom();
            switch (field) {
                case EXPOSURE   -> e = value;
                case SATURATION -> s = value;
                case CONTRAST   -> c = value;
                case BLOOM      -> b = value;
            }
            String name = nameOf(profile);
            m.setPlayerPp(profile.id(), name, e, s, c, b);
            String fieldName = field.name().toLowerCase(java.util.Locale.ROOT);
            lines.add(name + "'s " + fieldName + " set to " + value + ".");
            count++;
        }
        CommandSupport.sendLines(ctx.getSource(), lines, true);
        return count;
    }

    private static int reset(CommandContext<CommandSourceStack> ctx, Targets targets) throws CommandSyntaxException {
        LightManager m = LightManager.get();
        if (m == null) {
            ctx.getSource().sendFailure(Component.literal("Light manager not available."));
            return 0;
        }
        int count = 0;
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (Target profile : targets.resolve(ctx)) {
            String name = nameOf(profile);
            if (m.getPlayerPp(profile.id()) == null) {
                ctx.getSource().sendFailure(Component.literal(name + " has no post-processing override."));
                continue;
            }
            m.clearPlayerPp(profile.id());
            lines.add(name + " now follows the global post-processing.");
            count++;
        }
        CommandSupport.sendLines(ctx.getSource(), lines, true);
        return count;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        LightManager m = LightManager.get();
        if (m == null) {
            ctx.getSource().sendFailure(Component.literal("Light manager not available."));
            return 0;
        }
        Map<UUID, LightManager.PlayerPp> table = m.getAllPlayerPp();
        if (table.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal(
                    "No per-player post-processing overrides: everyone follows Global."), false);
            return 0;
        }
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add("Per-player post-processing overrides (" + table.size() + "):");
        for (LightManager.PlayerPp pp : table.values()) {
            lines.add("  " + pp.name() + ": " + PostProcessCommands.describeValues(
                    pp.exposureBias(), pp.saturation(), pp.contrast(), pp.bloom()));
        }
        CommandSupport.sendLines(ctx.getSource(), lines);
        return table.size();
    }
}

