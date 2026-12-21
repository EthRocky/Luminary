package net.luminary.command;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
//? if fabric {
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
//?}
import net.luminary.command.commands.GroupCommands;
import net.luminary.command.commands.LightCommands;
import net.luminary.command.commands.PaletteCommands;
import net.luminary.command.commands.ProjectorCommands;
import net.luminary.command.commands.PlayerPpCommands;
import net.luminary.command.commands.PlayerLightCommands;
import net.luminary.command.commands.PostProcessCommands;
import net.luminary.command.commands.PresetCommands;
import net.luminary.command.commands.SceneCommands;
import net.luminary.io.ImportExportManager;
import net.luminary.light.LightManager;
import net.luminary.util.Plural;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Builds the {@code /luminary} command tree. The whole tree needs permission level 2 (an operator).
 * Each domain (lights, scenes, groups, palettes, projectors, presets, post-processing, per-player
 * overrides, client settings and help) adds its own branch from its own class in
 * {@code net.luminary.command.commands}; ambient, export and import are added here.
 */
public class LuminaryCommand {

    /**
     * On Fabric, hooks {@link #registerTo} to the command registration event. Does nothing on
     * NeoForge, where {@code LuminaryNeoForge} calls {@link #registerTo} itself.
     */
    public static void register() {
//? if fabric {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> registerTo(dispatcher));
//?}
    }

    /** Builds and attaches the /luminary tree; each loader's command event calls this. */
    public static void registerTo(com.mojang.brigadier.CommandDispatcher<CommandSourceStack> dispatcher) {
        {
            LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("luminary")
//? if <1.21.11 {
                    .requires(source -> source.hasPermission(2));
//?} else if >=26.4 {
                    /*.requires(Commands.hasPermission(net.minecraft.commands.CommandPermissionLevels.LEVEL_GAMEMASTERS));
*///?} else {

                    /*.requires(source -> source.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER));
*///?}

            LightCommands.register(root);
            SceneCommands.register(root);
            GroupCommands.register(root);
            PaletteCommands.register(root);
            ProjectorCommands.register(root);
            PlayerPpCommands.register(root);
            PlayerLightCommands.register(root);
            PresetCommands.register(root);
            PostProcessCommands.register(root);
            net.luminary.command.commands.HelpCommands.register(root);

            root.then(Commands.literal("ambient")
                    // Without a value it says what the ambient is now.
                    .executes(ctx -> {
                        LightManager m = LightManager.get();
                        if (m == null) return 0;
                        float value = m.getAmbientOverride();
                        ctx.getSource().sendSuccess(() -> Component.literal("Ambient override is " + value), false);
                        return 1;
                    })
                    .then(Commands.argument("value", FloatArgumentType.floatArg(0f, LightManager.AMBIENT_MAX))
                            .executes(ctx -> {
                                float value = FloatArgumentType.getFloat(ctx, "value");
                                LightManager m = LightManager.get();
                                if (m == null) return 0;
                                m.setAmbientOverride(value);
                                ctx.getSource().sendSuccess(() ->
                                        Component.literal("Ambient override set to " + value), true);
                                return 1;
                            })));

            // The editor and the other settings that live on one player's screen.
            net.luminary.command.commands.ClientCommands.register(root);

            // list and delete are words export can't write to, as clipboard is: each is its own subcommand.
            root.then(Commands.literal("export")
                    .then(Commands.literal("list")
                            .executes(LuminaryCommand::exportList))
                    .then(Commands.literal("delete")
                            .then(Commands.argument("file", StringArgumentType.word())
                                    .suggests(net.luminary.command.commands.CommandSupport.suggest(LuminaryCommand::suggestExportFiles))
                                    .executes(LuminaryCommand::exportDelete)))
                    .then(Commands.argument("filename", StringArgumentType.word())
                            .executes(ctx -> {
                                String filename = StringArgumentType.getString(ctx, "filename");
                                boolean ok = ImportExportManager.export(ctx.getSource().getServer(), filename);
                                if (ok) {
                                    ctx.getSource().sendSuccess(() ->
                                            Component.literal("Exported to exports/" + ImportExportManager.baseName(filename) + ".json"), true);
                                    return 1;
                                } else {
                                    ctx.getSource().sendFailure(Component.literal("Export failed. Check the server log."));
                                    return 0;
                                }
                            }))
                    .then(Commands.literal("clipboard")
                            .executes(ctx -> {
                                String base64 = ImportExportManager.exportToClipboardString(
                                        ctx.getSource().getServer());
                                if (base64 == null) {
                                    ctx.getSource().sendFailure(Component.literal("Export failed."));
                                    return 0;
                                }
                                return net.luminary.command.commands.ClipboardExport.deliver(ctx, base64, "full setup",
                                        file -> ImportExportManager.export(ctx.getSource().getServer(), file));
                            })));

            root.then(Commands.literal("import")
                    .then(Commands.argument("filename", StringArgumentType.word())
                            .executes(ctx -> {
                                String filename = StringArgumentType.getString(ctx, "filename");
                                ImportExportManager.ImportResult result =
                                        ImportExportManager.importFile(ctx.getSource().getServer(), filename);
                                if (result.success()) {
                                    net.luminary.network.LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
                                    ctx.getSource().sendSuccess(() ->
                                            Component.literal("Imported " + Plural.of(result.lights(), "light") + " and "
                                                    + Plural.of(result.scenes(), "scene") + " from " + ImportExportManager.baseName(filename) + ".json"
                                                    + result.scenesKeptNote() + result.lockedKeptNote()), true);
                                    return result.lights() + result.scenes();
                                } else {
                                    ctx.getSource().sendFailure(Component.literal("Import failed: " + result.error()));
                                    return 0;
                                }
                            }))
                    .then(Commands.literal("clipboard")
                            .then(Commands.argument("data", StringArgumentType.greedyString())
                                    .executes(ctx -> {
                                        String data = StringArgumentType.getString(ctx, "data");
                                        ImportExportManager.ImportResult result =
                                                ImportExportManager.importFromString(
                                                        ctx.getSource().getServer(), data);
                                        if (result.success()) {
                                            net.luminary.network.LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
                                            ctx.getSource().sendSuccess(() ->
                                                    Component.literal("Imported " + Plural.of(result.lights(), "light") + " and "
                                                            + Plural.of(result.scenes(), "scene") + result.scenesKeptNote()
                                                            + result.lockedKeptNote() + "."), true);
                                            return result.lights() + result.scenes();
                                        } else {
                                            ctx.getSource().sendFailure(Component.literal("Import failed: " + result.error()));
                                            return 0;
                                        }
                                    }))));

            dispatcher.register(root);
        }
    }

    /** The files directly in world/luminary/exports, sorted by name; empty when the folder isn't there. */
    private static List<Path> exportFiles(MinecraftServer server) throws IOException {
        Path dir = ImportExportManager.exportsDir(server);
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .toList();
        }
    }

    /** What an export file holds, from its name, as export list marks it. */
    private static String exportKind(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".lscene.json")) return " [scene template]";
        if (lower.startsWith("clipboard-") && lower.endsWith(".json")) return " [clipboard fallback]";
        return "";
    }

    /**
     * {@code export list}: one line per file in world/luminary/exports, scene templates and clipboard
     * fallbacks marked, each with its size. Changes nothing. Returns how many files there are.
     */
    private static int exportList(CommandContext<CommandSourceStack> ctx) {
        List<Path> files;
        try {
            files = exportFiles(ctx.getSource().getServer());
        } catch (IOException e) {
            ctx.getSource().sendFailure(Component.literal("Could not read world/luminary/exports. Check the server log."));
            net.luminary.LuminaryMod.LOGGER.warn("Luminary: failed to list the exports folder", e);
            return 0;
        }
        if (files.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No files in world/luminary/exports."), false);
            return 0;
        }
        int n = files.size();
        List<String> lines = new java.util.ArrayList<>();
        lines.add(Plural.of(n, "file") + " in world/luminary/exports. "
                + "/luminary import <file> reads a whole setup, /luminary scene import <file> a scene template:");
        for (Path p : files) {
            String fileName = p.getFileName().toString();
            String size;
            try {
                size = String.format(Locale.ROOT, "%.1f KB", Files.size(p) / 1024.0);
            } catch (IOException e) {
                size = "size unknown";
            }
            lines.add("  " + fileName + exportKind(fileName) + "  " + size);
        }
        net.luminary.command.commands.CommandSupport.sendLines(ctx.getSource(), lines);
        return n;
    }

    /** Names allowed for export delete: letters, digits, '_', '-' and '.', and not only dots. */
    private static boolean deletableName(String name) {
        return name.matches("[A-Za-z0-9_.\\-]+") && !name.matches("\\.+");
    }

    /**
     * {@code export delete <file>}: deletes one file directly in world/luminary/exports. The name is a
     * file name as export list shows it; one that names no file there is read as a bare name, the
     * whole-setup export {@code import <file>} would read. Nothing outside that folder can be named.
     */
    private static int exportDelete(CommandContext<CommandSourceStack> ctx) {
        String given = StringArgumentType.getString(ctx, "file");
        if (!deletableName(given)) {
            ctx.getSource().sendFailure(Component.literal("A file name here can only use letters, digits, _, - and ., "
                    + "as /luminary export list shows it."));
            return 0;
        }
        Path dir = ImportExportManager.exportsDir(ctx.getSource().getServer()).toAbsolutePath().normalize();
        Path file = inExports(dir, given);
        if (file == null) file = inExports(dir, ImportExportManager.baseName(given) + ".json");
        if (file == null) {
            ctx.getSource().sendFailure(Component.literal("No file '" + given
                    + "' in world/luminary/exports. /luminary export list shows the files there."));
            return 0;
        }
        try {
            Files.delete(file);
        } catch (IOException e) {
            net.luminary.LuminaryMod.LOGGER.warn("Luminary: failed to delete {}", file, e);
            ctx.getSource().sendFailure(Component.literal("Could not delete " + file.getFileName() + ". Check the server log."));
            return 0;
        }
        String deleted = file.getFileName().toString();
        ctx.getSource().sendSuccess(() -> Component.literal("Deleted world/luminary/exports/" + deleted + "."), true);
        return 1;
    }

    /** The regular file called {@code name} directly in {@code dir}, or null when there is none. */
    private static Path inExports(Path dir, String name) {
        Path p = dir.resolve(name).normalize();
        if (!dir.equals(p.getParent())) return null;   // never outside the folder, nor in a folder under it
        return Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) ? p : null;
    }

    /** The file names export list shows, for export delete. */
    private static CompletableFuture<Suggestions> suggestExportFiles(CommandContext<CommandSourceStack> ctx,
                                                                     SuggestionsBuilder builder) {
        try {
            String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
            for (Path p : exportFiles(ctx.getSource().getServer())) {
                String fileName = p.getFileName().toString();
                if (deletableName(fileName) && fileName.toLowerCase(Locale.ROOT).startsWith(typed)) builder.suggest(fileName);
            }
        } catch (IOException ignored) {
            // No suggestions when the folder can't be read; the command itself says why.
        }
        return builder.buildFuture();
    }
}
