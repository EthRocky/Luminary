package net.luminary.command.commands;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.luminary.light.LightManager;
import net.luminary.light.LuminaryLight;
import net.luminary.palette.ColourPalette;
import net.luminary.palette.PaletteManager;
import net.luminary.util.ColorParser;
import net.luminary.util.Plural;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import java.util.Locale;
import java.util.Optional;

/**
 * /luminary palette - the world's colour palettes: create, rename and delete them, add, change and
 * remove colours, list them, and apply a colour to a light. Palette and colour names are matched
 * ignoring case, and a
 * name with spaces, such as the built-in Golden Hour, is typed in double quotes. Applying to a
 * locked light is refused. Palettes live on the server only and are saved in
 * {@code world/luminary/palettes.json}.
 */
public class PaletteCommands {

    private static final SuggestionProvider<CommandSourceStack> PALETTE_NAMES =
            CommandSupport.suggest((ctx, builder) -> {
                PaletteManager pm = PaletteManager.get();
                if (pm != null) pm.getAll().forEach(p -> builder.suggest(StringArgumentType.escapeIfRequired(p.getName())));
                return builder.buildFuture();
            });

    /** The colours of the palette already given, quoted where a name needs it. */
    private static final SuggestionProvider<CommandSourceStack> ENTRY_NAMES =
            CommandSupport.suggest((ctx, builder) -> {
                PaletteManager pm = PaletteManager.get();
                String palette;
                try {
                    palette = ctx.getArgument("palette", String.class);
                } catch (IllegalArgumentException noPaletteYet) {
                    return builder.buildFuture();
                }
                if (pm != null) pm.find(palette).ifPresent(p -> p.getEntries()
                        .forEach(e -> builder.suggest(StringArgumentType.escapeIfRequired(e.getName()))));
                return builder.buildFuture();
            });

    private static final SuggestionProvider<CommandSourceStack> LIGHT_NAMES =
            CommandSupport.suggest((ctx, builder) -> {
                LightManager m = LightManager.get();
                if (m != null) m.getAllLights().forEach(l -> builder.suggest(StringArgumentType.escapeIfRequired(l.getName())));
                return builder.buildFuture();
            });

    /** Adds the {@code palette} branch, which needs permission level 2, to {@code root}. */
    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        var palette = Commands.literal("palette")
//? if <1.21.11 {
                .requires(src -> src.hasPermission(2));
//?} else if >=26.4 {
                /*.requires(Commands.hasPermission(net.minecraft.commands.CommandPermissionLevels.LEVEL_GAMEMASTERS));
*///?} else {
                /*.requires(src -> src.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER));
*///?}

        // Palette and colour names take one word, or "a name in quotes" with spaces.
        palette.then(Commands.literal("create")
                .then(Commands.argument("name", StringArgumentType.string())
                        .executes(PaletteCommands::create)));

        palette.then(Commands.literal("delete")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(PALETTE_NAMES)
                        .executes(PaletteCommands::delete)));

        palette.then(Commands.literal("addcolor")
                .then(Commands.argument("palette", StringArgumentType.string())
                        .suggests(PALETTE_NAMES)
                        .then(Commands.argument("entryName", StringArgumentType.string())
                                .then(Commands.argument("color", StringArgumentType.greedyString())
                                        .executes(PaletteCommands::addColor)))));

        palette.then(Commands.literal("removecolor")
                .then(Commands.argument("palette", StringArgumentType.string())
                        .suggests(PALETTE_NAMES)
                        .then(Commands.argument("entryName", StringArgumentType.string())
                                .suggests(ENTRY_NAMES)
                                .executes(PaletteCommands::removeColor))));

        palette.then(Commands.literal("setcolor")
                .then(Commands.argument("palette", StringArgumentType.string())
                        .suggests(PALETTE_NAMES)
                        .then(Commands.argument("entryName", StringArgumentType.string())
                                .suggests(ENTRY_NAMES)
                                .then(Commands.argument("color", StringArgumentType.greedyString())
                                        .executes(PaletteCommands::setColor)))));

        palette.then(Commands.literal("rename")
                .then(Commands.argument("palette", StringArgumentType.string())
                        .suggests(PALETTE_NAMES)
                        .then(Commands.argument("newName", StringArgumentType.string())
                                .executes(PaletteCommands::rename))));

        palette.then(Commands.literal("list")
                .executes(PaletteCommands::list));

        palette.then(Commands.literal("apply")
                .then(Commands.argument("palette", StringArgumentType.string())
                        .suggests(PALETTE_NAMES)
                        .then(Commands.argument("entryName", StringArgumentType.string())
                                .suggests(ENTRY_NAMES)
                                .then(Commands.argument("light", StringArgumentType.string())
                                        .suggests(LIGHT_NAMES)
                                        .executes(CommandSupport.unlocked("light", PaletteCommands::apply))))));

        root.then(palette);
    }

    private static int create(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        PaletteManager pm = PaletteManager.get();
        if (pm == null) return 0;
        if (name.isBlank()) {   // "" in quotes
            ctx.getSource().sendFailure(Component.literal("A palette needs a name."));
            return 0;
        }
        if (!pm.create(name)) {
            ctx.getSource().sendFailure(Component.literal("A palette named '" + name + "' already exists."));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal("Created palette '" + name + "'."), true);
        return 1;
    }

    private static int delete(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        PaletteManager pm = PaletteManager.get();
        if (pm == null) return 0;
        if (!pm.delete(name)) {
            ctx.getSource().sendFailure(Component.literal("No palette named '" + name + "'."));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal("Deleted palette '" + name + "'."), true);
        return 1;
    }

    private static int addColor(CommandContext<CommandSourceStack> ctx) {
        String paletteName = StringArgumentType.getString(ctx, "palette");
        String entryName = StringArgumentType.getString(ctx, "entryName");
        if (entryName.isBlank()) {   // "" in quotes
            ctx.getSource().sendFailure(Component.literal("A colour needs a name."));
            return 0;
        }
        float[] rgb = ColorParser.parse(StringArgumentType.getString(ctx, "color"));
        if (rgb == null) {
            ctx.getSource().sendFailure(Component.literal("Invalid colour. Use #RRGGBB, 255 136 0, or 1.0 0.53 0.0."));
            return 0;
        }
        PaletteManager pm = PaletteManager.get();
        if (pm == null) return 0;
        if (!pm.addColor(paletteName, entryName, rgb[0], rgb[1], rgb[2])) {
            ctx.getSource().sendFailure(Component.literal("Palette '" + paletteName + "' not found or entry already exists."));
            return 0;
        }
        ctx.getSource().sendSuccess(() ->
                Component.literal("Added '" + entryName + "' to palette '" + paletteName + "'."), true);
        return 1;
    }

    private static int removeColor(CommandContext<CommandSourceStack> ctx) {
        String paletteName = StringArgumentType.getString(ctx, "palette");
        String entryName = StringArgumentType.getString(ctx, "entryName");
        PaletteManager pm = PaletteManager.get();
        if (pm == null) return 0;
        if (!pm.removeColor(paletteName, entryName)) {
            ctx.getSource().sendFailure(Component.literal("Entry '" + entryName + "' not found in palette '" + paletteName + "'."));
            return 0;
        }
        ctx.getSource().sendSuccess(() ->
                Component.literal("Removed '" + entryName + "' from palette '" + paletteName + "'."), true);
        return 1;
    }

    /** A new colour for a colour already in the palette, which keeps its place. */
    private static int setColor(CommandContext<CommandSourceStack> ctx) {
        String paletteName = StringArgumentType.getString(ctx, "palette");
        String entryName = StringArgumentType.getString(ctx, "entryName");
        float[] rgb = ColorParser.parse(StringArgumentType.getString(ctx, "color"));
        if (rgb == null) {
            ctx.getSource().sendFailure(Component.literal("Invalid colour. Use #RRGGBB, 255 136 0, or 1.0 0.53 0.0."));
            return 0;
        }
        PaletteManager pm = PaletteManager.get();
        if (pm == null) return 0;
        Optional<ColourPalette> palette = pm.find(paletteName);
        if (palette.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No palette named '" + paletteName + "'."));
            return 0;
        }
        Optional<ColourPalette.Entry> entry = palette.get().getEntry(entryName);
        if (entry.isEmpty() || !pm.setColor(paletteName, entryName, rgb[0], rgb[1], rgb[2])) {
            ctx.getSource().sendFailure(Component.literal("No entry '" + entryName + "' in palette '" + paletteName + "'."));
            return 0;
        }
        String shownEntry = entry.get().getName(), shownPalette = palette.get().getName();
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Set '%s' in palette '%s' to %.2f, %.2f, %.2f.", shownEntry, shownPalette, rgb[0], rgb[1], rgb[2])), true);
        return 1;
    }

    /**
     * The new name is checked as create checks one: not blank, and not a name another palette has,
     * case ignored. A rename that only changes the case works. The colours keep their order.
     */
    private static int rename(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "palette");
        String newName = StringArgumentType.getString(ctx, "newName");
        PaletteManager pm = PaletteManager.get();
        if (pm == null) return 0;
        Optional<ColourPalette> palette = pm.find(name);
        if (palette.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No palette named '" + name + "'."));
            return 0;
        }
        if (newName.isBlank()) {   // "" in quotes
            ctx.getSource().sendFailure(Component.literal("A palette needs a name."));
            return 0;
        }
        String oldName = palette.get().getName();
        if (!pm.rename(oldName, newName)) {
            ctx.getSource().sendFailure(Component.literal("A palette named '" + newName + "' already exists."));
            return 0;
        }
        // seedDefaults adds a missing built-in palette back on the next load.
        String builtinNote = PaletteManager.isBuiltin(oldName) && !oldName.equalsIgnoreCase(newName)
                ? " '" + oldName + "' is built in, so it comes back with its colours the next time the server starts."
                : "";
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Renamed palette '" + oldName + "' to '" + newName + "'." + builtinNote), true);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        PaletteManager pm = PaletteManager.get();
        if (pm == null) return 0;
        var palettes = pm.getAll();
        if (palettes.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No palettes."), false);
            return 0;
        }
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add("Palettes:");
        for (ColourPalette p : palettes) {
            lines.add("  " + p.getName() + " (" + Plural.of(p.getEntries().size(), "colour") + "):");
            for (ColourPalette.Entry e : p.getEntries()) {
                lines.add("    " + e.getName()
                        + String.format(Locale.ROOT, ": %.2f, %.2f, %.2f", e.getR(), e.getG(), e.getB()));
            }
        }
        CommandSupport.sendLines(ctx.getSource(), lines);
        return palettes.size();
    }

    private static int apply(CommandContext<CommandSourceStack> ctx) {
        String paletteName = StringArgumentType.getString(ctx, "palette");
        String entryName = StringArgumentType.getString(ctx, "entryName");
        String lightName = StringArgumentType.getString(ctx, "light");

        PaletteManager pm = PaletteManager.get();
        LightManager lm = LightManager.get();
        if (pm == null || lm == null) return 0;

        Optional<ColourPalette> paletteOpt = pm.find(paletteName);
        if (paletteOpt.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No palette named '" + paletteName + "'."));
            return 0;
        }
        Optional<ColourPalette.Entry> entryOpt = paletteOpt.get().getEntry(entryName);
        if (entryOpt.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No entry '" + entryName + "' in palette '" + paletteName + "'."));
            return 0;
        }
        Optional<LuminaryLight> lightOpt = lm.getLightByName(lightName);
        if (lightOpt.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No light named '" + lightName + "'."));
            return 0;
        }

        ColourPalette.Entry entry = entryOpt.get();
        LuminaryLight light = lightOpt.get();
        light.setBaseColor(entry.getR(), entry.getG(), entry.getB());   // the own colour, as setcolor sets it
        lm.markUpdated(light);

        String note = LightCommands.underTimelineNote(light, false);
        ctx.getSource().sendSuccess(() ->
                Component.literal(String.format("Applied '%s/%s' to '%s'.", paletteName, entryName, lightName) + note), true);
        return 1;
    }
}
