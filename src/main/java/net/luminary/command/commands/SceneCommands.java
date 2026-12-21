package net.luminary.command.commands;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.luminary.io.ImportExportManager;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.luminary.light.LightManager;
import net.luminary.light.LightNames;
import net.luminary.light.LuminaryLight;
import net.luminary.network.LuminaryPackets;
import net.luminary.scene.LuminaryScene;
import net.luminary.scene.SceneManager;
import net.luminary.util.Plural;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * /luminary scene - named scenes: create, delete, rename, copy, list and describe them (new names
 * follow the light name rule, {@code LightNames}), add and remove lights, capture
 * their look, activate, deactivate and crossfade them, fade or animate their lights, set a fade-in
 * and a time-of-day trigger, blend two scenes, step through a sequence, and export or import a scene
 * as a template. Scene names are matched ignoring case. Adding a light stores how it looks then, and
 * capture updates it; activating a scene brings that look back. Changes that touch the lights leave
 * locked lights as they are and name them in the reply. The sequence is saved with the scenes.
 */
public class SceneCommands {

    private static final SuggestionProvider<CommandSourceStack> SCENE_NAMES =
            CommandSupport.suggest((ctx, builder) -> {
                SceneManager sm = SceneManager.get();
                if (sm != null) sm.getAll().forEach(s -> builder.suggest(StringArgumentType.escapeIfRequired(s.getName())));
                return builder.buildFuture();
            });

    private static final SuggestionProvider<CommandSourceStack> LIGHT_NAMES =
            CommandSupport.suggest((ctx, builder) -> {
                LightManager m = LightManager.get();
                if (m != null) m.getAllLights().forEach(l -> builder.suggest(StringArgumentType.escapeIfRequired(l.getName())));
                return builder.buildFuture();
            });

    /** The names of the scenes restore can bring back, newest first, each once. */
    private static final SuggestionProvider<CommandSourceStack> RESTORE_NAMES =
            CommandSupport.suggest((ctx, builder) -> {
                SceneManager sm = SceneManager.get();
                if (sm != null) {
                    java.util.Set<String> seen = new java.util.HashSet<>();
                    for (SceneManager.Snapshot s : sm.getSnapshots()) {
                        if (seen.add(s.name().toLowerCase(Locale.ROOT))) builder.suggest(StringArgumentType.escapeIfRequired(s.name()));
                    }
                }
                return builder.buildFuture();
            });

    /** Adds the {@code scene} branch, which needs permission level 2, to {@code root}. */
    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        var scene = Commands.literal("scene")
//? if <1.21.11 {
                .requires(src -> src.hasPermission(2));
//?} else if >=26.4 {
                /*.requires(Commands.hasPermission(net.minecraft.commands.CommandPermissionLevels.LEVEL_GAMEMASTERS));
*///?} else {
                /*.requires(src -> src.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER));
*///?}

        scene.then(Commands.literal("create")
                .then(Commands.argument("name", StringArgumentType.string())
                        .executes(SceneCommands::create)));

        scene.then(Commands.literal("delete")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .executes(SceneCommands::delete)));

        // Puts a scene back as it was before it was last deleted or captured, by name or id.
        scene.then(Commands.literal("restore")
                .then(Commands.argument("scene", StringArgumentType.string())
                        .suggests(RESTORE_NAMES)
                        .executes(SceneCommands::restore)));

        scene.then(Commands.literal("rename")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("newName", StringArgumentType.string())
                                .executes(SceneCommands::rename))));

        // Reads the scene only.
        scene.then(Commands.literal("info")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .executes(SceneCommands::info)));

        // Stores how the scene's lights look now, so activating it brings that look back.
        scene.then(Commands.literal("capture")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .executes(SceneCommands::capture)
                        .then(Commands.argument("light", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(SceneCommands::captureOne))));

        scene.then(Commands.literal("activate")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .executes(SceneCommands::activate)
                        .then(Commands.argument("ticks", IntegerArgumentType.integer(0))
                                .executes(SceneCommands::activateWithTicks))));

        scene.then(Commands.literal("deactivate")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .executes(SceneCommands::deactivate)
                        .then(Commands.argument("ticks", IntegerArgumentType.integer(0))
                                .executes(SceneCommands::deactivateWithTicks))));

        scene.then(Commands.literal("list")
                .executes(SceneCommands::list));

        scene.then(Commands.literal("setfade")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("ticks", IntegerArgumentType.integer(0))
                                .executes(SceneCommands::setFade))));

        scene.then(Commands.literal("addlight")
                .then(Commands.argument("scene", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("light", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(SceneCommands::addLight))));

        scene.then(Commands.literal("removelight")
                .then(Commands.argument("scene", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("light", StringArgumentType.string())
                                .suggests(LIGHT_NAMES)
                                .executes(SceneCommands::removeLight))));

        scene.then(Commands.literal("fadein")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                .executes(SceneCommands::fadeIn))));

        scene.then(Commands.literal("fadeout")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                .executes(SceneCommands::fadeOut))));

        scene.then(Commands.literal("flicker")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("amplitude", FloatArgumentType.floatArg(0f, 1f))
                                .executes(SceneCommands::flicker))));

        scene.then(Commands.literal("pulse")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("amplitude", FloatArgumentType.floatArg(0f, 1f))
                                .then(Commands.argument("periodTicks", IntegerArgumentType.integer(1))
                                        .executes(SceneCommands::pulse)))));

        scene.then(Commands.literal("animstop")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .executes(SceneCommands::animStop)));

        scene.then(Commands.literal("settime")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("ticks", IntegerArgumentType.integer(0, 23999))
                                .executes(SceneCommands::setTime))));

        scene.then(Commands.literal("cleartime")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .executes(SceneCommands::clearTime)));

        scene.then(Commands.literal("export")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("filename", StringArgumentType.word())
                                .executes(SceneCommands::exportTemplate))));

        scene.then(Commands.literal("import")
                .then(Commands.argument("filename", StringArgumentType.word())
                        .executes(SceneCommands::importTemplate)
                        .then(Commands.argument("asName", StringArgumentType.string())
                                .executes(SceneCommands::importTemplateAs))));

        // Without a new name the copy is called name_copy, name_copy2 and so on.
        scene.then(Commands.literal("copy")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .executes(ctx -> copy(ctx, null))
                        .then(Commands.argument("newName", StringArgumentType.string())
                                .executes(ctx -> copy(ctx, StringArgumentType.getString(ctx, "newName"))))));

        scene.then(Commands.literal("crossfade")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                .executes(SceneCommands::crossfade))));

        scene.then(Commands.literal("blend")
                .executes(SceneCommands::blendShow)
                .then(Commands.literal("clear")
                        .executes(SceneCommands::blendClear))
                .then(Commands.argument("sceneA", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .then(Commands.argument("weightA", FloatArgumentType.floatArg(0f, 1f))
                                .then(Commands.argument("sceneB", StringArgumentType.string())
                                        .suggests(SCENE_NAMES)
                                        .then(Commands.argument("weightB", FloatArgumentType.floatArg(0f, 1f))
                                                .executes(SceneCommands::blend))))));

        var sequence = Commands.literal("sequence");
        sequence.then(Commands.literal("add")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .executes(SceneCommands::sequenceAdd)));
        sequence.then(Commands.literal("remove")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(SCENE_NAMES)
                        .executes(SceneCommands::sequenceRemove)));
        sequence.then(Commands.literal("next").executes(SceneCommands::sequenceNext));
        sequence.then(Commands.literal("prev").executes(SceneCommands::sequencePrev));
        sequence.then(Commands.literal("list").executes(SceneCommands::sequenceList));
        sequence.then(Commands.literal("clear").executes(SceneCommands::sequenceClear));
        scene.then(sequence);

        root.then(scene);
    }

    private static int create(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        SceneManager sm = SceneManager.get();
        if (sm == null) { ctx.getSource().sendFailure(Component.literal("Scene manager not ready.")); return 0; }

        // The rule light create uses, so the API (SceneHandle.rename and the rest) can take the name too.
        String problem = LightNames.problem(name);
        if (problem != null) {
            ctx.getSource().sendFailure(Component.literal(problem));
            return 0;
        }
        if (sm.findByName(name).isPresent()) {
            ctx.getSource().sendFailure(Component.literal("A scene named '" + name + "' already exists."));
            return 0;
        }
        sm.create(name);
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Created scene '" + name + "'."), true);
        return 1;
    }

    private static int delete(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        // Each light keeps its own scene list too (HUD label, light info, lights.json).
        UUID sceneId = opt.get().getId();
        LightManager lm = LightManager.get();
        if (lm != null) {
            for (LuminaryLight l : new ArrayList<>(lm.getAllLights())) {   // a listener may add or remove one
                if (l.getSceneIds().remove(sceneId)) lm.markUpdated(l);
            }
        }
        SceneManager.get().delete(sceneId);
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Deleted scene '" + name + "'."), true);
        return 1;
    }

    /** Puts a scene back as it was before it was last deleted or captured since the server started,
     *  named by its name or id: the newest such snapshot. Fails when there is none. */
    private static int restore(CommandContext<CommandSourceStack> ctx) {
        String key = StringArgumentType.getString(ctx, "scene");
        SceneManager sm = SceneManager.get();
        Optional<SceneManager.Snapshot> found = sm == null ? Optional.empty() : sm.findSnapshot(key);
        if (found.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No scene called '" + key
                    + "' has been deleted or captured since the server started."));
            return 0;
        }
        SceneManager.Snapshot snapshot = found.get();
        boolean existed = sm.findById(snapshot.id()).isPresent();
        LuminaryScene scene = sm.restore(snapshot, LightManager.get());
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        String now = scene.getName();
        ctx.getSource().sendSuccess(() -> Component.literal(existed
                ? "Put scene '" + now + "' back as it was before its last capture."
                : now.equalsIgnoreCase(snapshot.name())
                        ? "Restored scene '" + now + "'."
                        : "Restored scene '" + snapshot.name() + "' as '" + now + "', as another scene has its name."), true);
        return 1;
    }

    /** The new name follows the light name rule, as create checks it. The scene keeps its id, so its
     *  place in the sequence, a blend and each light's scene list all stay as they are. */
    private static int rename(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        String newName = StringArgumentType.getString(ctx, "newName");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        String problem = LightNames.problem(newName);
        if (problem != null) {
            ctx.getSource().sendFailure(Component.literal(problem));
            return 0;
        }
        String oldName = opt.get().getName();
        // Names match ignoring case, so a rename that only changes the case finds the scene itself.
        if (!SceneManager.get().rename(opt.get(), newName)) {
            ctx.getSource().sendFailure(Component.literal("A scene named '" + newName + "' already exists."));
            return 0;
        }
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Renamed scene '" + oldName + "' to '" + newName + "'."), true);
        return 1;
    }

    /**
     * One line for the scene (active or not, default fade-in, time trigger, place in the sequence and
     * how many members have a stored look), then a line for each member light. A member whose light
     * is gone shows as missing, with the name its stored look kept when it has one. Returns how many
     * members the scene lists, missing ones included.
     */
    private static int info(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryScene s = opt.get();
        SceneManager sm = SceneManager.get();
        LightManager lm = LightManager.get();
        List<UUID> members = new ArrayList<>(s.getLightIds());
        int looks = 0;
        for (UUID id : members) if (s.getLook(id) != null) looks++;
        int tick = s.getTimeTriggerTick();
        String trigger = tick < 0 ? "no time trigger"
                : String.format(Locale.ROOT, "time trigger %02d:%02d (%d)", (tick / 1000 + 6) % 24, (tick % 1000) * 60 / 1000, tick);
        int place = sm.sequencePosition(s.getId());
        String inSequence = place < 0 ? "not in the sequence"
                : "place " + (place + 1) + " of " + sm.getSequence().size() + " in the sequence"
                        + (place == sm.getSequenceIndex() ? ", the current one" : "");
        String head = String.format(Locale.ROOT, "Scene '%s': %s, fade-in %s, %s, %s. %s, %d with a stored look.",
                s.getName(), s.isActive() ? "active" : "inactive", Plural.of(s.getFadeInTicks(), "tick"), trigger, inSequence,
                Plural.of(members.size(), "light"), looks);
        List<String> lines = new ArrayList<>();
        lines.add(head);
        for (UUID id : members) {
            Optional<LuminaryLight> light = lm == null ? Optional.empty() : lm.getLight(id);
            LuminaryLight look = s.getLook(id);
            String lookNote = look != null ? "stored look" : "no stored look";
            lines.add(light.isPresent()
                    ? "  " + light.get().getName() + " (" + lookNote + (light.get().isLocked() ? ", locked" : "") + ")"
                    : "  missing light" + (look != null ? " '" + look.getName() + "'" : "")
                            + " (id " + id.toString().substring(0, 8) + ", " + lookNote + ")");
        }
        CommandSupport.sendLines(ctx.getSource(), lines);
        return members.size();
    }

    private static int activate(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        SceneManager.get().clearLockedSkipped();
        SceneManager.get().activateWithFade(opt.get(), LightManager.get());
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        String note = CommandSupport.lockedNote(SceneManager.get().takeLockedSkipped());
        ctx.getSource().sendSuccess(() -> Component.literal("Scene '" + name + "' activated." + note), true);
        return 1;
    }

    private static int setFade(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        opt.get().setFadeInTicks(ticks);
        SceneManager.get().setDirty();
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(
                "Scene '%s' will fade in over %s on activate.", name, Plural.of(ticks, "tick"))), true);
        return 1;
    }

    private static int deactivate(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        SceneManager.get().clearLockedSkipped();
        SceneManager.get().deactivate(opt.get(), LightManager.get());
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        String note = CommandSupport.lockedNote(SceneManager.get().takeLockedSkipped());
        ctx.getSource().sendSuccess(() -> Component.literal("Scene '" + name + "' deactivated." + note), true);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        SceneManager sm = SceneManager.get();
        if (sm == null) return 0;
        var scenes = sm.getAll();
        if (scenes.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No scenes."), false);
            return 0;
        }
        List<String> lines = new ArrayList<>();
        lines.add("Scenes:");
        for (LuminaryScene s : scenes) {
            lines.add("  " + s.getName() + " [" + (s.isActive() ? "active" : "inactive") + "]: "
                    + Plural.of(s.getLightIds().size(), "light"));
        }
        CommandSupport.sendLines(ctx.getSource(), lines);
        return scenes.size();
    }

    private static int addLight(CommandContext<CommandSourceStack> ctx) {
        String sceneName = StringArgumentType.getString(ctx, "scene");
        String lightName = StringArgumentType.getString(ctx, "light");

        Optional<LuminaryScene> sceneOpt = resolveScene(ctx, sceneName);
        if (sceneOpt.isEmpty()) return 0;

        LightManager lm = LightManager.get();
        if (lm == null) return 0;
        Optional<LuminaryLight> lightOpt = lm.getLightByName(lightName);
        if (lightOpt.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No light named '" + lightName + "'."));
            return 0;
        }

        LuminaryScene scene = sceneOpt.get();
        LuminaryLight light = lightOpt.get();

        if (!SceneManager.get().addLight(scene, light.getId())) {
            ctx.getSource().sendFailure(Component.literal("'" + lightName + "' is already in scene '" + sceneName + "'."));
            return 0;
        }
        if (!light.getSceneIds().contains(scene.getId())) {
            light.getSceneIds().add(scene.getId());
            lm.markUpdated(light);
        }
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() ->
                Component.literal("Added '" + lightName + "' to scene '" + sceneName
                        + "' and stored how it looks now; activating the scene brings that look back."), true);
        return 1;
    }

    /** Every member's look, as it is now. Returns how many lights were captured. */
    private static int capture(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        int n = SceneManager.get().capture(opt.get(), LightManager.get());
        if (n == 0) {
            ctx.getSource().sendFailure(Component.literal("Scene '" + name + "' has no lights to capture. Add some with /luminary scene addlight."));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal("Stored how " + Plural.of(n, "light")
                + " in scene '" + name + "' " + Plural.word(n, "looks", "look") + " now. Activating the scene brings that look back."), true);
        return n;
    }

    /** One light's look, adding it to the scene if it isn't in it yet. */
    private static int captureOne(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        String lightName = StringArgumentType.getString(ctx, "light");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        LightManager lm = LightManager.get();
        Optional<LuminaryLight> light = lm == null ? Optional.empty() : lm.getLightByName(lightName);
        if (light.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No light named '" + lightName + "'."));
            return 0;
        }
        LuminaryScene scene = opt.get();
        LuminaryLight l = light.get();
        boolean wasMember = scene.getLightIds().contains(l.getId());
        SceneManager.get().captureLook(scene, l);
        if (!l.getSceneIds().contains(scene.getId())) {
            l.getSceneIds().add(scene.getId());
            lm.markUpdated(l);
        }
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Stored how '" + l.getName() + "' looks now in scene '" + name + "'"
                + (wasMember ? "." : ", and added it to the scene.")), true);
        return 1;
    }

    private static int removeLight(CommandContext<CommandSourceStack> ctx) {
        String sceneName = StringArgumentType.getString(ctx, "scene");
        String lightName = StringArgumentType.getString(ctx, "light");

        Optional<LuminaryScene> sceneOpt = resolveScene(ctx, sceneName);
        if (sceneOpt.isEmpty()) return 0;

        LightManager lm = LightManager.get();
        if (lm == null) return 0;
        Optional<LuminaryLight> lightOpt = lm.getLightByName(lightName);
        if (lightOpt.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No light named '" + lightName + "'."));
            return 0;
        }

        LuminaryScene scene = sceneOpt.get();
        LuminaryLight light = lightOpt.get();

        boolean wasMember = SceneManager.get().removeLight(scene, light.getId());
        boolean listed = light.getSceneIds().remove(scene.getId());
        if (!wasMember && !listed) {
            ctx.getSource().sendFailure(Component.literal("'" + lightName + "' isn't in scene '" + sceneName + "'."));
            return 0;
        }
        lm.markUpdated(light);
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() ->
                Component.literal("Removed '" + lightName + "' from scene '" + sceneName + "'."), true);
        return 1;
    }

    private static int setTime(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int ticks   = IntegerArgumentType.getInteger(ctx, "ticks");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        opt.get().setTimeTriggerTick(ticks);
        SceneManager.get().setDirty();
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        int h = (ticks / 1000 + 6) % 24, m = (ticks % 1000) * 60 / 1000;
        ctx.getSource().sendSuccess(() -> Component.literal(
                String.format("Scene '%s' will auto-activate at %02d:%02d (%d t/day).", name, h, m, ticks)), true);
        return 1;
    }

    private static int clearTime(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        opt.get().setTimeTriggerTick(-1);
        SceneManager.get().setDirty();
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Time trigger cleared for scene '" + name + "'."), true);
        return 1;
    }

    private static int exportTemplate(CommandContext<CommandSourceStack> ctx) {
        String name     = StringArgumentType.getString(ctx, "name");
        String filename = StringArgumentType.getString(ctx, "filename");
        if (resolveScene(ctx, name).isEmpty()) return 0;
        boolean ok = ImportExportManager.exportSceneTemplate(ctx.getSource().getServer(), name, filename);
        if (!ok) { ctx.getSource().sendFailure(Component.literal("Export of scene '" + name + "' failed. Check the server log.")); return 0; }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Exported scene '" + name + "' to exports/" + ImportExportManager.templateBase(filename) + ".lscene.json"), true);
        return 1;
    }

    private static int importTemplate(CommandContext<CommandSourceStack> ctx) {
        return doImportTemplate(ctx, StringArgumentType.getString(ctx, "filename"), null);
    }

    private static int importTemplateAs(CommandContext<CommandSourceStack> ctx) {
        return doImportTemplate(ctx,
                StringArgumentType.getString(ctx, "filename"),
                StringArgumentType.getString(ctx, "asName"));
    }

    private static int doImportTemplate(CommandContext<CommandSourceStack> ctx, String filename, String asName) {
        ImportExportManager.TemplateImportResult result =
                ImportExportManager.importSceneTemplate(ctx.getSource().getServer(), filename, asName);
        if (result.error() != null) {
            ctx.getSource().sendFailure(Component.literal("Import failed: " + result.error())); return 0;
        }
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        String sceneName = result.sceneName();
        int lights = result.lightsImported();
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Imported scene '" + sceneName + "' with " + Plural.of(lights, "light") + "."), true);
        return 1;
    }

    /** {@code given} null names the copy name_copy, name_copy2 and so on; a name given is checked as
     *  rename checks one, and refused when any scene has it. */
    private static int copy(CommandContext<CommandSourceStack> ctx, String given) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        SceneManager sm = SceneManager.get();
        String newName;
        if (given != null) {
            String problem = LightNames.problem(given);
            if (problem != null) {
                ctx.getSource().sendFailure(Component.literal(problem));
                return 0;
            }
            if (sm.findByName(given).isPresent()) {
                ctx.getSource().sendFailure(Component.literal("A scene named '" + given + "' already exists."));
                return 0;
            }
            newName = given;
        } else {
            String base = name + "_copy";
            newName = base;
            int i = 2;
            while (sm.findByName(newName).isPresent()) newName = base + i++;
        }
        LuminaryScene copy = sm.copy(name, newName);
        if (copy == null) return 0;
        // Each member light lists the new scene too, as addlight keeps both lists in step.
        LightManager lm = LightManager.get();
        if (lm != null) {
            for (UUID id : new ArrayList<>(copy.getLightIds())) {
                lm.getLight(id).ifPresent(l -> {
                    if (!l.getSceneIds().contains(copy.getId())) {
                        l.getSceneIds().add(copy.getId());
                        lm.markUpdated(l);
                    }
                });
            }
        }
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        String finalName = newName;
        ctx.getSource().sendSuccess(() ->
                Component.literal("Copied scene '" + name + "' as '" + finalName + "'."), true);
        return 1;
    }

    private static int crossfade(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        SceneManager.get().clearLockedSkipped();
        SceneManager.get().crossfade(opt.get(), LightManager.get(), ticks);
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        String note = CommandSupport.lockedNote(SceneManager.get().takeLockedSkipped());
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Crossfading to '" + name + "' over " + Plural.of(ticks, "tick") + "." + note), true);
        return 1;
    }

    private static int fadeIn(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        List<LuminaryLight> lights = sceneLights(ctx, name);
        if (lights == null) return 0;
        LightManager lm = LightManager.get();
        for (LuminaryLight l : lights) {
            if (l.isLocked()) continue;
            l.restoreRemembering(ticks, l.fadeInFallback());   // back to the level Fade Out remembered
            lm.markUpdated(l);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Fading in scene '" + name + "' over " + Plural.of(ticks, "tick") + " (" + Plural.of(lights.size(), "light") + ")." + CommandSupport.lockedNote(CommandSupport.lockedNames(lights))), true);
        return CommandSupport.unlockedCount(lights);
    }

    private static int fadeOut(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        List<LuminaryLight> lights = sceneLights(ctx, name);
        if (lights == null) return 0;
        LightManager lm = LightManager.get();
        for (LuminaryLight l : lights) {
            if (l.isLocked()) continue;
            l.darkenRemembering(ticks);
            lm.markUpdated(l);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Fading out scene '" + name + "' over " + Plural.of(ticks, "tick") + " (" + Plural.of(lights.size(), "light") + ")." + CommandSupport.lockedNote(CommandSupport.lockedNames(lights))), true);
        return CommandSupport.unlockedCount(lights);
    }

    private static int flicker(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        float amplitude = FloatArgumentType.getFloat(ctx, "amplitude");
        List<LuminaryLight> lights = sceneLights(ctx, name);
        if (lights == null) return 0;
        LightManager lm = LightManager.get();
        if (amplitude <= 0f) return CommandSupport.stopLooping(ctx, "scene '" + name + "'", lights, true);
        for (LuminaryLight l : lights) {
            if (l.isLocked()) continue;
            l.startFlicker(l.getStableAnimBase(), amplitude);   // each light keeps its waveform, phase and ease
            lm.markUpdated(l);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Scene '" + name + "' is now flickering (amplitude " + amplitude + ")." + CommandSupport.lockedNote(CommandSupport.lockedNames(lights))), true);
        return CommandSupport.unlockedCount(lights);
    }

    private static int pulse(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        float amplitude = FloatArgumentType.getFloat(ctx, "amplitude");
        int period = IntegerArgumentType.getInteger(ctx, "periodTicks");
        List<LuminaryLight> lights = sceneLights(ctx, name);
        if (lights == null) return 0;
        LightManager lm = LightManager.get();
        if (amplitude <= 0f) return CommandSupport.stopLooping(ctx, "scene '" + name + "'", lights, true);
        for (LuminaryLight l : lights) {
            if (l.isLocked()) continue;
            l.startPulse(l.getStableAnimBase(), amplitude, period);   // each light keeps its waveform, phase and ease
            lm.markUpdated(l);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Scene '" + name + "' is now pulsing (amplitude " + amplitude + ", period " + Plural.of(period, "tick") + ")." + CommandSupport.lockedNote(CommandSupport.lockedNames(lights))), true);
        return CommandSupport.unlockedCount(lights);
    }

    private static int animStop(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        List<LuminaryLight> lights = sceneLights(ctx, name);
        if (lights == null) return 0;
        LightManager lm = LightManager.get();
        for (LuminaryLight l : lights) {
            if (l.isLocked()) continue;
            l.stopFalloffAnim();
            lm.markUpdated(l);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Stopped animations on scene '" + name + "' (" + Plural.of(lights.size(), "light") + ")." + CommandSupport.lockedNote(CommandSupport.lockedNames(lights))), true);
        return CommandSupport.unlockedCount(lights);
    }

    private static int activateWithTicks(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        SceneManager.get().clearLockedSkipped();
        SceneManager.get().activateWithFade(opt.get(), LightManager.get(), ticks);
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        String note = CommandSupport.lockedNote(SceneManager.get().takeLockedSkipped());
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Scene '" + name + "' activated with " + ticks + "-tick fade." + note), true);
        return 1;
    }

    private static int deactivateWithTicks(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        SceneManager.get().clearLockedSkipped();
        SceneManager.get().deactivateWithFade(opt.get(), LightManager.get(), ticks);
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        String note = CommandSupport.lockedNote(SceneManager.get().takeLockedSkipped());
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Scene '" + name + "' deactivating over " + Plural.of(ticks, "tick") + "." + note), true);
        return 1;
    }

    private static int blend(CommandContext<CommandSourceStack> ctx) {
        String nameA = StringArgumentType.getString(ctx, "sceneA");
        float weightA = FloatArgumentType.getFloat(ctx, "weightA");
        String nameB = StringArgumentType.getString(ctx, "sceneB");
        float weightB = FloatArgumentType.getFloat(ctx, "weightB");
        SceneManager sm = SceneManager.get();
        if (sm == null) return 0;
        Optional<LuminaryScene> a = sm.findByName(nameA), b = sm.findByName(nameB);
        if (a.isEmpty()) { ctx.getSource().sendFailure(Component.literal("No scene '" + nameA + "'.")); return 0; }
        if (b.isEmpty()) { ctx.getSource().sendFailure(Component.literal("No scene '" + nameB + "'.")); return 0; }
        Map<UUID, Float> overrides = sm.setBlend(a.get(), weightA, b.get(), weightB);   // remembered for players who join later
        LuminaryPackets.sendBlendOverrides(ctx.getSource().getServer(), overrides);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(
                "Blending '%s' (%.0f%%) + '%s' (%.0f%%): %s.",
                nameA, weightA * 100, nameB, weightB * 100, Plural.of(overrides.size(), "light"))), true);
        return 1;
    }

    private static int blendClear(CommandContext<CommandSourceStack> ctx) {
        SceneManager sm = SceneManager.get();
        if (sm != null) sm.clearBlend();
        LuminaryPackets.sendBlendOverrides(ctx.getSource().getServer(), new java.util.HashMap<>());
        ctx.getSource().sendSuccess(() -> Component.literal("Blend cleared."), true);
        return 1;
    }

    /** {@code scene blend} on its own: the blend in effect, which a player joining now is sent too.
     *  Returns how many lights it weights, 0 with no blend. */
    private static int blendShow(CommandContext<CommandSourceStack> ctx) {
        SceneManager sm = SceneManager.get();
        if (sm == null) return 0;
        Optional<SceneManager.Blend> blend = sm.getBlend();
        if (blend.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No blend in effect."), false);
            return 0;
        }
        SceneManager.Blend b = blend.get();
        String nameA = sm.findById(b.sceneA()).map(LuminaryScene::getName).orElse("(deleted scene)");
        String nameB = sm.findById(b.sceneB()).map(LuminaryScene::getName).orElse("(deleted scene)");
        int lights = b.weights().size();
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Blend in effect: '%s' at %.0f%% and '%s' at %.0f%%, on %d light%s.",
                nameA, b.weightA() * 100, nameB, b.weightB() * 100, lights, lights == 1 ? "" : "s")), false);
        return lights;
    }

    private static int sequenceAdd(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        boolean added = SceneManager.get().addToSequence(opt.get().getId());
        if (!added) { ctx.getSource().sendFailure(Component.literal("'" + name + "' is already in the sequence.")); return 0; }
        ctx.getSource().sendSuccess(() -> Component.literal("Added '" + name + "' to sequence."), true);
        return 1;
    }

    private static int sequenceRemove(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryScene> opt = resolveScene(ctx, name);
        if (opt.isEmpty()) return 0;
        if (!SceneManager.get().removeFromSequence(opt.get().getId())) {
            ctx.getSource().sendFailure(Component.literal("'" + name + "' isn't in the sequence."));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal("Removed '" + name + "' from sequence."), true);
        return 1;
    }

    private static int sequenceNext(CommandContext<CommandSourceStack> ctx) {
        SceneManager sm = SceneManager.get();
        if (sm == null) return 0;
        sm.clearLockedSkipped();
        LuminaryScene next = sm.sequenceNext(LightManager.get());
        String note = CommandSupport.lockedNote(sm.takeLockedSkipped());
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        if (next == null) { ctx.getSource().sendFailure(Component.literal("Sequence is empty.")); return 0; }
        String nextName = next.getName();
        ctx.getSource().sendSuccess(() -> Component.literal("Sequence forward to '" + nextName + "' (" + (sm.getSequenceIndex() + 1) + "/" + sm.getSequence().size() + ")." + note), true);
        return 1;
    }

    private static int sequencePrev(CommandContext<CommandSourceStack> ctx) {
        SceneManager sm = SceneManager.get();
        if (sm == null) return 0;
        sm.clearLockedSkipped();
        LuminaryScene prev = sm.sequencePrev(LightManager.get());
        String note = CommandSupport.lockedNote(sm.takeLockedSkipped());
        LuminaryPackets.sendSyncScenes(ctx.getSource().getServer());
        if (prev == null) { ctx.getSource().sendFailure(Component.literal("Sequence is empty.")); return 0; }
        String prevName = prev.getName();
        ctx.getSource().sendSuccess(() -> Component.literal("Sequence back to '" + prevName + "' (" + (sm.getSequenceIndex() + 1) + "/" + sm.getSequence().size() + ")." + note), true);
        return 1;
    }

    private static int sequenceList(CommandContext<CommandSourceStack> ctx) {
        SceneManager sm = SceneManager.get();
        if (sm == null) return 0;
        List<UUID> seq = sm.getSequence();
        if (seq.isEmpty()) { ctx.getSource().sendSuccess(() -> Component.literal("Sequence is empty."), false); return 0; }
        List<String> lines = new ArrayList<>();
        lines.add("Sequence (" + seq.size() + "):");
        int current = sm.getSequenceIndex();
        for (int i = 0; i < seq.size(); i++) {
            UUID id = seq.get(i);
            String sceneName = sm.findById(id).map(LuminaryScene::getName).orElse("?");
            lines.add("  " + (i + 1) + ". " + sceneName + (i == current ? " (current)" : ""));
        }
        CommandSupport.sendLines(ctx.getSource(), lines);
        return seq.size();
    }

    private static int sequenceClear(CommandContext<CommandSourceStack> ctx) {
        SceneManager sm = SceneManager.get();
        if (sm == null) return 0;
        sm.clearSequence();
        ctx.getSource().sendSuccess(() -> Component.literal("Sequence cleared."), true);
        return 1;
    }

    private static List<LuminaryLight> sceneLights(CommandContext<CommandSourceStack> ctx, String sceneName) {
        Optional<LuminaryScene> opt = resolveScene(ctx, sceneName);
        if (opt.isEmpty()) return null;
        LightManager lm = LightManager.get();
        if (lm == null) return null;
        List<LuminaryLight> result = new ArrayList<>();
        for (UUID id : opt.get().getLightIds()) {
            lm.getLight(id).ifPresent(result::add);
        }
        if (result.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("Scene '" + sceneName + "' has no lights."));
            return null;
        }
        return result;
    }

    private static Optional<LuminaryScene> resolveScene(CommandContext<CommandSourceStack> ctx, String name) {
        SceneManager sm = SceneManager.get();
        if (sm == null) {
            ctx.getSource().sendFailure(Component.literal("Scene manager not ready."));
            return Optional.empty();
        }
        Optional<LuminaryScene> opt = sm.findByName(name);
        if (opt.isEmpty()) ctx.getSource().sendFailure(Component.literal("No scene named '" + name + "'."));
        return opt;
    }
}
