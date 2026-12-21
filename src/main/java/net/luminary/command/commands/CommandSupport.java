package net.luminary.command.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.luminary.light.LightFalloffHandler;
import net.luminary.light.LightManager;
import net.luminary.light.LuminaryLight;
import net.luminary.mixin.CommandSourceStackAccessor;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.rcon.RconConsoleSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Pieces the /luminary command files share. Public only for {@link #sendLines}, which export list
 *  in LuminaryCommand uses too. */
public final class CommandSupport {

    private CommandSupport() {}

    /**
     * Sends a reply of several lines to {@code src} only, never to other operators: one chat message
     * per line, so each line shows on its own in chat and in the log (the game's chat log writes a
     * line break inside one message as the two characters \n). A line that holds a line break of its
     * own, such as a name from a hand-edited file or an error's text, is split there too. RCON joins
     * every message with nothing between, so an RCON sender gets the lines as one message with real
     * line breaks instead. A command block keeps only the last message it was sent, so a list run
     * from one shows its last line; the return value is unaffected.
     */
    public static void sendLines(CommandSourceStack src, List<String> lines) {
        sendLines(src, lines, false);
    }

    /**
     * {@link #sendLines(CommandSourceStack, List)}, but with {@code broadcast} true each line also goes
     * to the other operators, as a one-line reply sent with {@code sendSuccess(..., true)} does. For a
     * command that changes several things in one run and replies with a line for each.
     */
    static void sendLines(CommandSourceStack src, List<String> lines, boolean broadcast) {
        List<String> parts = new ArrayList<>();
        for (String line : lines) {
            if (line == null) continue;
            for (String part : line.split("\\R")) parts.add(part);
        }
        if (parts.isEmpty()) return;
        if (((CommandSourceStackAccessor) src).luminary$source() instanceof RconConsoleSource) {
            // Only the copy RCON gets back is joined. The operators in game, when told, get one message
            // per line as from any other sender, through a stand-in that tells them and sends RCON nothing.
            String all = String.join("\n", parts);
            src.sendSuccess(() -> Component.literal(all), false);
            if (broadcast) {
                CommandSourceStack toOps = src.withSource(new net.minecraft.commands.CommandSource() {
                    @Override public void sendSystemMessage(Component message) {}
                    @Override public boolean acceptsSuccess() { return false; }
                    @Override public boolean acceptsFailure() { return false; }
                    @Override public boolean shouldInformAdmins() { return true; }
                });
                for (String part : parts) toOps.sendSuccess(() -> Component.literal(part), true);
            }
            return;
        }
        for (String part : parts) src.sendSuccess(() -> Component.literal(part), broadcast);
    }

    /** True when {@code player} sent the command themselves. {@code execute as} changes the entity but
     *  not the sender, so a player running it as someone else, or a function or a command block, is not.
     *  The sender of a player's own command is the player itself before 1.21.2, and from 1.21.2 the
     *  sender object the player keeps for it, {@code commandSource()}.
     *  <p>
     *  An advancement's reward function also runs with the player as its sender, so the command must
     *  not be silent either. Reward functions and {@code /function} run with their output suppressed,
     *  and a command typed in chat does not. A {@code /function} the player typed themselves therefore
     *  counts as not typed, so the patcher asks them in chat first, which is fine. */
    static boolean typedBy(CommandSourceStack source, ServerPlayer player) {
        if (source.isSilent()) return false;
        net.minecraft.commands.CommandSource sender = ((CommandSourceStackAccessor) source).luminary$source();
//? if <1.21.2 {
        return sender == player;
//?} else {
        /*return sender == player.commandSource();
*///?}
    }

    /** Wraps a server suggestion provider for MC 26.4's SuggestionBox, which rejects raw lambdas. */
    @SuppressWarnings("unchecked")
    public static SuggestionProvider<CommandSourceStack> suggest(SuggestionProvider<CommandSourceStack> provider) {
//? if >=26.4 {
        /*return net.minecraft.commands.suggestions.SuggestionProviders.serverOnly((server, ctx, builder) -> {
            com.mojang.brigadier.context.CommandContext<CommandSourceStack> serverCtx =
                    ((com.mojang.brigadier.context.CommandContext<CommandSourceStack>) (com.mojang.brigadier.context.CommandContext<?>) ctx)
                            .copyFor(server.createCommandSourceStack());
            return provider.getSuggestions(serverCtx, builder);
        });
*///?} else {
        return provider;
//?}
    }

    static final SuggestionProvider<CommandSourceStack> LIGHT_NAMES = suggest((ctx, builder) -> {
        LightManager m = LightManager.get();
        if (m != null) m.getAllLights().forEach(l -> builder.suggest(StringArgumentType.escapeIfRequired(l.getName())));
        return builder.buildFuture();
    });

    /** A fresh light-name argument with suggestions (a builder can only sit in one place in the tree).
     *  It takes a quoted name too, so an older name with a space can still be reached. */
    static RequiredArgumentBuilder<CommandSourceStack, String> lightArg(String argName) {
        return Commands.argument(argName, StringArgumentType.string()).suggests(LIGHT_NAMES);
    }

    /** Suggests fixed words, for arguments that take one of a few names. */
    static SuggestionProvider<CommandSourceStack> words(List<String> options) {
        return suggest((ctx, builder) -> {
            String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
            for (String o : options) if (o.startsWith(typed)) builder.suggest(o);
            return builder.buildFuture();
        });
    }

    /**
     * Wraps a command that changes one light, named by the {@code argName} argument, so that a locked
     * light refuses it with {@link #lockedMessage} and the command returns 0, as preset apply and the
     * editor refuse it. A name with no light passes through to the command, which reports that itself.
     */
    static Command<CommandSourceStack> unlocked(String argName, Command<CommandSourceStack> command) {
        return ctx -> refuseLocked(ctx, StringArgumentType.getString(ctx, argName)) ? 0 : command.run(ctx);
    }

    /** {@link #unlocked(String, Command)} for the usual {@code name} argument. */
    static Command<CommandSourceStack> unlocked(Command<CommandSourceStack> command) {
        return unlocked("name", command);
    }

    /** True, with the failure sent, when the light called {@code name} exists and is locked. */
    static boolean refuseLocked(CommandContext<CommandSourceStack> ctx, String name) {
        LightManager m = LightManager.get();
        if (m == null) return false;
        Optional<LuminaryLight> l = m.getLightByName(name);
        return l.isPresent() && refuseLocked(ctx, l.get());
    }

    /** True, with the failure sent, when {@code light} is locked. */
    static boolean refuseLocked(CommandContext<CommandSourceStack> ctx, LuminaryLight light) {
        if (!light.isLocked()) return false;
        ctx.getSource().sendFailure(lockedMessage(light.getName()));
        return true;
    }

    /**
     * For a change to many lights: a sentence, with a leading space, naming the locked lights it left
     * as they are, or "" when there were none. Up to five names, then how many more.
     */
    static String lockedNote(java.util.Collection<String> names) {
        if (names == null || names.isEmpty()) return "";
        List<String> list = new java.util.ArrayList<>(names);
        int n = list.size();
        String shown = String.join(", ", list.subList(0, Math.min(5, n)));
        if (n > 5) shown += " and " + (n - 5) + " more";
        return n == 1 ? " 1 locked light was left as it is: " + shown + "."
                : " " + n + " locked lights were left as they are: " + shown + ".";
    }

    /** The names of the locked lights among {@code lights}, in order. */
    static List<String> lockedNames(java.util.Collection<LuminaryLight> lights) {
        List<String> names = new java.util.ArrayList<>();
        for (LuminaryLight l : lights) if (l.isLocked()) names.add(l.getName());
        return names;
    }

    /** What a command that would change a locked light says instead. */
    static Component lockedMessage(String name) {
        return Component.literal("'" + name + "' is locked, so nothing was changed. "
                + "Unlock it with /luminary light unlock " + name + ".");
    }

    /** The light called {@code name}, or empty with the failure already sent. */
    static Optional<LuminaryLight> light(CommandContext<CommandSourceStack> ctx, String name) {
        LightManager m = LightManager.get();
        if (m == null) {
            ctx.getSource().sendFailure(Component.literal("Light manager not available."));
            return Optional.empty();
        }
        Optional<LuminaryLight> opt = m.getLightByName(name);
        if (opt.isEmpty()) ctx.getSource().sendFailure(Component.literal("No light named '" + name + "'."));
        return opt;
    }

    /**
     * Amplitude 0 means no animation: {@link LuminaryLight#stopLoopingAnim} on each light, which ends
     * a running flicker or pulse as animstop does (at its base level when that is above 0), drops
     * one a fade out, scene deactivate or group toggle paused, leaves fades and timelines alone and
     * never lights a dark light. {@code what} names the target in the feedback, for example "'lamp'" or
     * "group 'stage'". Group and scene commands pass {@code skipLocked}, as their other bulk
     * changes do; the one-light commands have refused a locked light before getting here. Returns
     * how many lights it went through, locked ones left out.
     */
    static int stopLooping(CommandContext<CommandSourceStack> ctx, String what,
                           List<LuminaryLight> lights, boolean skipLocked) {
        LightManager lm = LightManager.get();
        int changed = 0;
        for (LuminaryLight l : lights) {
            if (skipLocked && l.isLocked()) continue;
            l.stopLoopingAnim();
            lm.markUpdated(l);
            changed++;
        }
        String note = skipLocked ? lockedNote(lockedNames(lights)) : "";
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Amplitude 0: stopped any flicker or pulse on " + what
                        + ". A running one ends at its base level, and a paused one will not come back." + note), true);
        return changed;
    }

    /** How many of {@code lights} are not locked: what a bulk change that leaves locked lights alone
     *  returns. */
    static int unlockedCount(java.util.Collection<LuminaryLight> lights) {
        int n = 0;
        for (LuminaryLight l : lights) if (!l.isLocked()) n++;
        return n;
    }

    /**
     * Aims a light and syncs it. A light attached in Relative mode keeps its aim relative to the
     * entity, so that aim is captured again from the new direction, as the gizmo does; otherwise the
     * next tick would turn the light back.
     */
    static void aim(CommandSourceStack source, LuminaryLight light, Vec3 direction) {
        light.setDirection(direction);
        if (light.getAttachedEntityId() != null && light.getAttachRot() == LuminaryLight.AttachRot.RELATIVE) {
            Entity e = LightFalloffHandler.findEntity(source.getServer(), light.getAttachedEntityId());
            if (e != null) {
                light.setAttachRelDir(LightFalloffHandler.worldToYawLocal(light.getDirection(), e.getYRot()));
            }
        }
        LightManager.get().markUpdated(light);
    }
}
