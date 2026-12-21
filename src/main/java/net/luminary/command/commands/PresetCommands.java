package net.luminary.command.commands;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.luminary.light.LightManager;
import net.luminary.light.LuminaryLight;
import net.luminary.network.LuminaryPackets;
import net.luminary.network.LuminaryProtocol;
import net.luminary.preset.LightPreset;
import net.luminary.preset.PresetManager;
import net.luminary.util.Plural;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import java.util.Collection;
import java.util.Locale;
import java.util.Optional;

/**
 * /luminary preset - the Adv tab's Light Presets. A preset is a light's look (type, colour,
 * brightness, radius, aim, cone, falloff, multipliers, area size, roll, glass tint and gobo) saved
 * under a name for the whole world. The colour and brightness saved are the light's base settings,
 * never a frame of a flicker, pulse or timeline; a preset saved before presets held the gobo leaves
 * a light's gobo alone. Names are case-sensitive and can hold spaces when quoted, as the
 * editor allows. Saving under an existing name replaces that preset. Applying one to a locked
 * light is refused, as the editor and the API refuse it. Rename has no editor button; it keeps the
 * preset's values under the new name. Info prints every value a preset holds.
 */
public class PresetCommands {

    private static final SuggestionProvider<CommandSourceStack> PRESET_NAMES = CommandSupport.suggest((ctx, builder) -> {
        PresetManager pm = PresetManager.get();
        if (pm != null) {
            for (LightPreset p : pm.getAll()) builder.suggest(StringArgumentType.escapeIfRequired(p.name));
        }
        return builder.buildFuture();
    });

    /** Adds the {@code preset} branch to {@code root}, which already needs permission level 2. */
    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("preset")
                .then(Commands.literal("list")
                        .executes(PresetCommands::list))
                .then(Commands.literal("info")
                        .then(Commands.argument("preset", StringArgumentType.string())
                                .suggests(PRESET_NAMES)
                                .executes(PresetCommands::info)))
                .then(Commands.literal("save")
                        .then(Commands.argument("preset", StringArgumentType.string())
                                .suggests(PRESET_NAMES)
                                .then(CommandSupport.lightArg("light")
                                        .executes(PresetCommands::save))))
                .then(Commands.literal("apply")
                        .then(Commands.argument("preset", StringArgumentType.string())
                                .suggests(PRESET_NAMES)
                                .then(CommandSupport.lightArg("light")
                                        .executes(PresetCommands::apply))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("preset", StringArgumentType.string())
                                .suggests(PRESET_NAMES)
                                .executes(PresetCommands::delete)))
                .then(Commands.literal("rename")
                        .then(Commands.argument("preset", StringArgumentType.string())
                                .suggests(PRESET_NAMES)
                                .then(Commands.argument("newName", StringArgumentType.string())
                                        .executes(PresetCommands::rename)))));
    }

    private static PresetManager manager(CommandContext<CommandSourceStack> ctx) {
        PresetManager pm = PresetManager.get();
        if (pm == null) ctx.getSource().sendFailure(Component.literal("Preset manager not ready."));
        return pm;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        PresetManager pm = manager(ctx);
        if (pm == null) return 0;
        Collection<LightPreset> presets = pm.getAll();
        if (presets.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No presets."), false);
            return 0;
        }
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(Plural.of(presets.size(), "preset") + ":");
        for (LightPreset p : presets) {
            LuminaryLight.Type[] types = LuminaryLight.Type.values();
            String type = p.typeOrdinal >= 0 && p.typeOrdinal < types.length ? types[p.typeOrdinal].name() : "?";
            lines.add(String.format(Locale.ROOT, "  %s  [%s]  rgb=(%.2f, %.2f, %.2f)  brightness=%.2f  r=%.1f  glassTint=%.2f  gobo=%s",
                    p.name, type, p.r, p.g, p.b, p.brightness, p.radius, p.glassTint, describeGobo(p)));
        }
        CommandSupport.sendLines(ctx.getSource(), lines);
        return presets.size();
    }

    /**
     * Every value the preset holds, over three lines so none gets too long for chat. The type and
     * falloff method are stored as numbers; one out of range (a hand-edited presets.json) shows as
     * "?" with the number. The name is trimmed, as apply trims it.
     */
    private static int info(CommandContext<CommandSourceStack> ctx) {
        PresetManager pm = manager(ctx);
        if (pm == null) return 0;
        String name = StringArgumentType.getString(ctx, "preset").trim();
        Optional<LightPreset> found = pm.find(name);
        if (found.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No preset named '" + name + "'."));
            return 0;
        }
        LightPreset p = found.get();
        LuminaryLight.Type type = LuminaryProtocol.enumAt(LuminaryLight.Type.class, p.typeOrdinal);
        LuminaryLight.FalloffMethod method = LuminaryProtocol.enumAt(LuminaryLight.FalloffMethod.class, p.falloffMethodOrdinal);
        String typeText = type != null ? type.name().toLowerCase(Locale.ROOT) : "? (" + p.typeOrdinal + ")";
        String methodText = method != null ? method.name().toLowerCase(Locale.ROOT) : "? (" + p.falloffMethodOrdinal + ")";
        String[] lines = {
                String.format(Locale.ROOT, "Preset '%s': type %s, colour %.3f, %.3f, %.3f, brightness %.3f, radius %.2f, glass tint %.2f, gobo %s",
                        p.name, typeText, p.r, p.g, p.b, p.brightness, p.radius, p.glassTint, describeGobo(p)),
                String.format(Locale.ROOT, "  aim %.3f, %.3f, %.3f, angle %.1f deg, inner angle %.1f deg, falloff %s, hardness %.2f, exponent %.2f, seed spread %.2f",
                        p.dx, p.dy, p.dz, p.angle, p.innerAngle, methodText, p.hardness, p.falloffExponent, p.seedSpread),
                String.format(Locale.ROOT, "  surface %.2f, fog %.2f, absolute %.2f, Bright R/G/B %.2f, %.2f, %.2f, width %.2f, height %.2f, roll %.1f deg",
                        p.surfaceMul, p.fogMul, p.absoluteMul, p.brightR, p.brightG, p.brightB, p.width, p.height, p.roll)
        };
        CommandSupport.sendLines(ctx.getSource(), java.util.List.of(lines));
        return 1;
    }

    private static int save(CommandContext<CommandSourceStack> ctx) {
        PresetManager pm = manager(ctx);
        if (pm == null) return 0;
        // The editor trims the name and refuses a blank one; so does this.
        String name = StringArgumentType.getString(ctx, "preset").trim();
        if (name.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("A preset needs a name."));
            return 0;
        }
        Optional<LuminaryLight> opt = CommandSupport.light(ctx, StringArgumentType.getString(ctx, "light"));
        if (opt.isEmpty()) return 0;
        boolean replacing = pm.find(name).isPresent();
        pm.savePreset(name, opt.get());
        LuminaryPackets.sendSyncPresets(ctx.getSource().getServer());
        String from = opt.get().getName();
        ctx.getSource().sendSuccess(() -> Component.literal(
                (replacing ? "Replaced preset '" : "Saved preset '") + name + "' from '" + from + "'."), true);
        return 1;
    }

    private static int apply(CommandContext<CommandSourceStack> ctx) {
        PresetManager pm = manager(ctx);
        if (pm == null) return 0;
        String name = StringArgumentType.getString(ctx, "preset").trim();
        Optional<LightPreset> preset = pm.find(name);
        if (preset.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No preset named '" + name + "'."));
            return 0;
        }
        Optional<LuminaryLight> opt = CommandSupport.light(ctx, StringArgumentType.getString(ctx, "light"));
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        if (l.isLocked()) {
            ctx.getSource().sendFailure(Component.literal("'" + l.getName() + "' is locked, so the preset was not applied. "
                    + "Unlock it with /luminary light unlock " + l.getName() + "."));
            return 0;
        }
        // A gobo image in this machine's own projectors folder is stored and sent before the light
        // update, as /luminary light setgobo does.
        String gobo = preset.get().goboFile();
        net.minecraft.server.MinecraftServer server = ctx.getSource().getServer();
        if (!gobo.isEmpty()) net.luminary.projector.ProjectorAssets.importFromConfig(server, gobo);
        preset.get().applyTo(l);
        LightManager.get().markUpdated(l);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Applied preset '" + name + "' to '" + l.getName() + "'."), true);
        // An op who has the image shares it once this update reaches them, so only say something
        // if nobody has a few seconds from now.
        if (!gobo.isEmpty() && !net.luminary.projector.ProjectorAssets.has(gobo)) {
            net.luminary.projector.ProjectorAssets.expectShare(ctx.getSource(), gobo, server.getTickCount() + 60);
        }
        return 1;
    }

    /** The preset's gobo as list and info show it: "-" for none, "not saved" for a preset from
     *  before presets held the gobo. */
    private static String describeGobo(LightPreset p) {
        if (!p.hasGobo()) return "not saved";
        if (!p.goboName.isEmpty()) return p.goboName;
        if (p.goboIndex < 0) return "-";
        return p.goboIndex < LightCommands.BUILTIN_GOBOS.size() ? LightCommands.BUILTIN_GOBOS.get(p.goboIndex) : "built-in " + p.goboIndex;
    }

    private static int delete(CommandContext<CommandSourceStack> ctx) {
        PresetManager pm = manager(ctx);
        if (pm == null) return 0;
        String name = StringArgumentType.getString(ctx, "preset").trim();
        if (!pm.delete(name)) {
            ctx.getSource().sendFailure(Component.literal("No preset named '" + name + "'."));
            return 0;
        }
        LuminaryPackets.sendSyncPresets(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Deleted preset '" + name + "'."), true);
        return 1;
    }

    /**
     * Gives a preset a new name and keeps every value it holds, through
     * {@link PresetManager#rename}, the same rename the API's {@code PresetHandle.rename} uses. The
     * typed preset name is trimmed, as apply and delete trim it. The new name is trimmed and a blank
     * one refused, as save does; an unknown preset and a name a preset already has (names are
     * case-sensitive) are refused too. On success the list is synced to every player's editor.
     */
    private static int rename(CommandContext<CommandSourceStack> ctx) {
        PresetManager pm = manager(ctx);
        if (pm == null) return 0;
        String name = StringArgumentType.getString(ctx, "preset").trim();
        PresetManager.RenameResult result = pm.rename(name, StringArgumentType.getString(ctx, "newName"));
        String newName = result.newName();
        String refusal = switch (result.outcome()) {
            case RENAMED -> null;
            case BLANK_NAME -> "A preset needs a name.";
            case UNKNOWN_PRESET -> "No preset named '" + name + "'.";
            case SAME_NAME -> "Preset '" + name + "' already has that name.";
            case NAME_TAKEN -> "A preset named '" + newName + "' already exists.";
        };
        if (refusal != null) {
            ctx.getSource().sendFailure(Component.literal(refusal));
            return 0;
        }
        LuminaryPackets.sendSyncPresets(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Renamed preset '" + name + "' to '" + newName + "'."), true);
        return 1;
    }
}
