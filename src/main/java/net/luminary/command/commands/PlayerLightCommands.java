package net.luminary.command.commands;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.luminary.light.LightManager;
import net.luminary.light.LuminaryLight;
import net.luminary.util.Plural;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * /luminary plight sets per-player, per-light render overrides: recolor, re-brighten, or hide a
 * light for specific players only, leaving everyone else's view untouched. Command-only and
 * transient by design (cutscene / command-block / datapack machinery re-applies its own state);
 * selectors work, so {@code /luminary plight @a horror_reveal hide} does what it says.
 */
public class PlayerLightCommands {

    private static final SuggestionProvider<CommandSourceStack> LIGHT_NAMES = CommandSupport.suggest((ctx, builder) -> {
        LightManager m = LightManager.get();
        if (m != null) m.getAllLights().forEach(l -> builder.suggest(StringArgumentType.escapeIfRequired(l.getName())));
        return builder.buildFuture();
    });

    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("plight")
                .then(Commands.literal("list")
                        .executes(PlayerLightCommands::list))
                // 'clearall' sits BEFORE the targets argument: as a sibling of a free-form
                // light-name argument, brigadier would let the literal shadow a light actually
                // named "clearall", and win destructively (wiping the player's overrides).
                .then(Commands.literal("clearall")
                        .then(Commands.argument("targets", EntityArgument.players())
                                .executes(PlayerLightCommands::clearAll)))
                .then(Commands.argument("targets", EntityArgument.players())
                        .then(Commands.argument("light", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .then(Commands.literal("setcolor")
                                        .then(Commands.argument("r", FloatArgumentType.floatArg(0f, 1f))
                                                .then(Commands.argument("g", FloatArgumentType.floatArg(0f, 1f))
                                                        .then(Commands.argument("b", FloatArgumentType.floatArg(0f, 1f))
                                                                .executes(PlayerLightCommands::setColor)))))
                                .then(Commands.literal("setbrightness")
                                        .then(Commands.argument("value", FloatArgumentType.floatArg())
                                                .executes(PlayerLightCommands::setBrightness)))
                                .then(Commands.literal("hide")
                                        .executes(ctx -> setHidden(ctx, true)))
                                .then(Commands.literal("show")
                                        .executes(ctx -> setHidden(ctx, false)))
                                .then(Commands.literal("clear")
                                        .executes(PlayerLightCommands::clear)))));
    }

    /** Shared prologue: manager + light-by-name + targets, with errors already sent. */
    private record Resolved(LightManager m, LuminaryLight light, Collection<ServerPlayer> targets) {}

    private static Resolved resolve(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        LightManager m = LightManager.get();
        if (m == null) {
            ctx.getSource().sendFailure(Component.literal("Light manager not available."));
            return null;
        }
        String name = StringArgumentType.getString(ctx, "light");
        Optional<LuminaryLight> opt = m.getLightByName(name);
        if (opt.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No light named '" + name + "'."));
            return null;
        }
        return new Resolved(m, opt.get(), EntityArgument.getPlayers(ctx, "targets"));
    }

    private static int setColor(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        Resolved r = resolve(ctx);
        if (r == null) return 0;
        float cr = FloatArgumentType.getFloat(ctx, "r");
        float cg = FloatArgumentType.getFloat(ctx, "g");
        float cb = FloatArgumentType.getFloat(ctx, "b");
        for (ServerPlayer p : r.targets()) {
            r.m().setPlayerLightColor(p.getUUID(), r.light().getId(), cr, cg, cb);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + r.light().getName() + "' shows as " + cr + "/" + cg + "/" + cb
                        + " for " + Plural.of(r.targets().size(), "player") + "."), true);
        return r.targets().size();
    }

    private static int setBrightness(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        Resolved r = resolve(ctx);
        if (r == null) return 0;
        float v = FloatArgumentType.getFloat(ctx, "value");
        for (ServerPlayer p : r.targets()) {
            r.m().setPlayerLightBrightness(p.getUUID(), r.light().getId(), v);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + r.light().getName() + "' brightness is " + v
                        + " for " + Plural.of(r.targets().size(), "player") + "."), true);
        return r.targets().size();
    }

    private static int setHidden(CommandContext<CommandSourceStack> ctx, boolean hidden)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        Resolved r = resolve(ctx);
        if (r == null) return 0;
        for (ServerPlayer p : r.targets()) {
            r.m().setPlayerLightHidden(p.getUUID(), r.light().getId(), hidden);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "'" + r.light().getName() + "' is now " + (hidden ? "hidden from " : "shown to ")
                        + Plural.of(r.targets().size(), "player") + "."), true);
        return r.targets().size();
    }

    private static int clear(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        Resolved r = resolve(ctx);
        if (r == null) return 0;
        int cleared = 0;
        for (ServerPlayer p : r.targets()) {
            if (r.m().clearPlayerLight(p.getUUID(), r.light().getId())) cleared++;
        }
        final int done = cleared;
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Cleared '" + r.light().getName() + "' overrides for " + Plural.of(done, "player") + "."), true);
        return cleared;
    }

    private static int clearAll(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        LightManager m = LightManager.get();
        if (m == null) {
            ctx.getSource().sendFailure(Component.literal("Light manager not available."));
            return 0;
        }
        int cleared = 0;
        for (ServerPlayer p : EntityArgument.getPlayers(ctx, "targets")) {
            if (m.clearPlayerLights(p.getUUID())) cleared++;
        }
        final int done = cleared;
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Cleared all per-player light overrides for " + Plural.of(done, "player") + "."), true);
        return cleared;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        LightManager m = LightManager.get();
        if (m == null) {
            ctx.getSource().sendFailure(Component.literal("Light manager not available."));
            return 0;
        }
        Map<UUID, Map<UUID, LightManager.PlayerLight>> all = m.getAllPlayerLights();
        if (all.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No per-player light overrides."), false);
            return 0;
        }
        int rows = 0;
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (Map.Entry<UUID, Map<UUID, LightManager.PlayerLight>> pe : all.entrySet()) {
            ServerPlayer p = ctx.getSource().getServer().getPlayerList().getPlayer(pe.getKey());
            String who = p != null ? p.getName().getString() : pe.getKey().toString();
            for (Map.Entry<UUID, LightManager.PlayerLight> le : pe.getValue().entrySet()) {
                String lightName = m.getLight(le.getKey()).map(LuminaryLight::getName)
                        .orElse(le.getKey().toString());
                LightManager.PlayerLight o = le.getValue();
                StringBuilder desc = new StringBuilder();
                if (o.r() != null) desc.append("color ").append(o.r()).append("/").append(o.g()).append("/").append(o.b());
                if (o.brightness() != null) {
                    if (desc.length() > 0) desc.append(", ");
                    desc.append("brightness ").append(o.brightness());
                }
                if (o.hidden()) {
                    if (desc.length() > 0) desc.append(", ");
                    desc.append("hidden");
                }
                lines.add("  " + who + " / '" + lightName + "': " + desc);
                rows++;
            }
        }
        CommandSupport.sendLines(ctx.getSource(), lines);
        return rows;
    }
}
