package net.luminary.command.commands;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.luminary.light.LightManager;
import net.luminary.light.LuminaryLight;
import net.luminary.projector.ProjectorAssets;
import net.luminary.util.Plural;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * /luminary projector - projectors from commands and datapacks. A projector is a spotlight with
 * a gobo, created where the command runs and aimed the way it faces: a player's look, or the
 * rotation given by /execute rotated. edit changes its gobo or aim; any light can be given a
 * gobo this way, which makes it a projector. removegobo takes a custom gobo image off the server.
 */
public class ProjectorCommands {

    /** Lights that carry a gobo. */
    private static final SuggestionProvider<CommandSourceStack> PROJECTOR_NAMES = CommandSupport.suggest((ctx, builder) -> {
        LightManager m = LightManager.get();
        if (m != null) {
            for (LuminaryLight l : m.getAllLights()) if (l.isProjector()) builder.suggest(StringArgumentType.escapeIfRequired(l.getName()));
        }
        return builder.buildFuture();
    });

    /** The custom gobo images the server holds, by file name. */
    private static final SuggestionProvider<CommandSourceStack> GOBO_IMAGES = CommandSupport.suggest((ctx, builder) -> {
        ProjectorAssets.getAll().keySet().forEach(builder::suggest);
        return builder.buildFuture();
    });

    /** Adds the {@code projector} branch to {@code root}, which already needs permission level 2. */
    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("projector")
                .then(Commands.literal("create")
                        .executes(ctx -> create(ctx, null))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> create(ctx, StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("list")
                        .executes(ProjectorCommands::list))
                .then(Commands.literal("edit")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(PROJECTOR_NAMES)
                                .then(Commands.literal("gobo")
                                        .then(Commands.argument("pattern", StringArgumentType.greedyString())
                                                .suggests(LightCommands.GOBO_PATTERNS)
                                                .executes(CommandSupport.unlocked(ProjectorCommands::editGobo))))
                                .then(Commands.literal("aim")
                                        .executes(CommandSupport.unlocked(ctx -> aim(ctx, null)))
                                        .then(Commands.argument("target", Vec3Argument.vec3())
                                                .executes(CommandSupport.unlocked(ctx -> aim(ctx, Vec3Argument.getVec3(ctx, "target"))))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .suggests(PROJECTOR_NAMES)
                                .executes(ProjectorCommands::remove)))
                // The rest of the line, as setgobo takes a gobo, so a file name with a space needs no quotes.
                .then(Commands.literal("removegobo")
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .suggests(GOBO_IMAGES)
                                .executes(ProjectorCommands::removeGobo))));
    }

    private static int create(CommandContext<CommandSourceStack> ctx, String name) {
        LightManager m = LightManager.get();
        if (m == null) return 0;
        if (name != null && net.luminary.light.LightNames.problem(name) != null) {
            ctx.getSource().sendFailure(Component.literal(net.luminary.light.LightNames.problem(name)));
            return 0;
        }
        if (name != null && m.getLightByName(name).isPresent()) {
            ctx.getSource().sendFailure(Component.literal("A light named '" + name + "' already exists."));
            return 0;
        }
        CommandSourceStack src = ctx.getSource();
        Vec3 dir = facing(src);
        // In the dimension the command runs in, as light create does.
        LuminaryLight l = m.createLight(name != null ? name : m.generateName("proj"), src.getPosition(),
                net.luminary.util.Dimensions.of(src));
        l.setType(LuminaryLight.Type.DIRECTIONAL);
        l.setDirection(dir);
        l.setGoboIndex(0);   // default gobo (Blinds)
        m.markUpdated(l);
        String aimed = aimedWords(src, dir);
        Vec3 d = l.getDirection();
        // Rounded first, so straight down reads 0.00 rather than -0.00.
        String along = String.format(Locale.ROOT, " (%.2f, %.2f, %.2f)", hundredths(d.x), hundredths(d.y), hundredths(d.z));
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Created projector '" + l.getName() + "' " + aimed + along + "."), true);
        return 1;
    }

    /**
     * How create's reply says where the projector points. "You" only when the player who typed the
     * command is its entity and the command still has that player's own look; under
     * {@code execute rotated} or {@code execute facing}, from a command block or the console, the aim
     * is the command's rotation. When the entity is someone else whose look the command kept
     * ({@code execute as <player> at <player>}), it names them.
     */
    private static String aimedWords(CommandSourceStack src, Vec3 dir) {
        Entity e = src.getEntity();
        // Directions, not angles, are compared, so a yaw past 360 or a pitch past 90 still matches.
        boolean own = e != null && LuminaryLight.dirFromAngles(e.getXRot(), e.getYRot()).distanceToSqr(dir) < 1e-6;
        if (own && e instanceof ServerPlayer p && CommandSupport.typedBy(src, p)) return "aimed where you're looking";
        if (own) return "aimed the way " + e.getName().getString() + " is facing";
        return "aimed along the command's rotation";
    }

    /** {@code v} rounded to two places, with no negative zero. */
    private static double hundredths(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        LightManager m = LightManager.get();
        if (m == null) {
            ctx.getSource().sendFailure(Component.literal("Light manager not available."));
            return 0;
        }
        List<LuminaryLight> projectors = new ArrayList<>();
        for (LuminaryLight l : m.getAllLights()) if (l.isProjector()) projectors.add(l);
        List<String> lines = new ArrayList<>();
        lines.add(projectors.isEmpty() ? "No projectors." : Plural.of(projectors.size(), "projector") + ":");
        for (LuminaryLight l : projectors) {
            Vec3 p = l.getPosition();
            Vec3 d = l.getDirection();
            lines.add(String.format(Locale.ROOT, "  %s  gobo=%s  pos=(%.1f, %.1f, %.1f)  dim=%s  aim=(%.2f, %.2f, %.2f)",
                    l.getName(), goboOf(l), p.x, p.y, p.z, net.luminary.util.Dimensions.shortName(l.getDimension()),
                    d.x, d.y, d.z));
        }
        List<String> images = new ArrayList<>(ProjectorAssets.getAll().keySet());
        lines.add("Gobo images on the server: " + (images.isEmpty() ? "none" : String.join(", ", images)));
        CommandSupport.sendLines(ctx.getSource(), lines);
        return projectors.size();
    }

    private static int editGobo(CommandContext<CommandSourceStack> ctx) {
        Optional<LuminaryLight> opt = CommandSupport.light(ctx, StringArgumentType.getString(ctx, "name"));
        if (opt.isEmpty()) return 0;
        return LightCommands.applyGobo(ctx, opt.get(), StringArgumentType.getString(ctx, "pattern"));
    }

    /** At a point when one is given, otherwise the way the command faces, as create aims. */
    private static int aim(CommandContext<CommandSourceStack> ctx, Vec3 target) {
        Optional<LuminaryLight> opt = CommandSupport.light(ctx, StringArgumentType.getString(ctx, "name"));
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        Vec3 dir = target != null ? target.subtract(l.getPosition()) : facing(ctx.getSource());
        if (dir.lengthSqr() < 1e-8) {
            ctx.getSource().sendFailure(Component.literal("That point is where '" + l.getName() + "' is, so there is no way to aim."));
            return 0;
        }
        CommandSupport.aim(ctx.getSource(), l, dir);
        Vec3 d = l.getDirection();
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Aimed '%s' along (%.2f, %.2f, %.2f).", l.getName(), d.x, d.y, d.z)), true);
        return 1;
    }

    /** Deletes a projector. A light without a gobo is refused, so a typo can't delete a plain light. */
    private static int remove(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        Optional<LuminaryLight> opt = CommandSupport.light(ctx, name);
        if (opt.isEmpty()) return 0;
        LuminaryLight l = opt.get();
        if (!l.isProjector()) {
            ctx.getSource().sendFailure(Component.literal("'" + l.getName() + "' is not a projector (it has no gobo). "
                    + "Delete it with /luminary light delete " + l.getName() + "."));
            return 0;
        }
        LightManager.get().removeLight(l.getId());
        ctx.getSource().sendSuccess(() -> Component.literal("Removed projector '" + l.getName() + "'."), true);
        return 1;
    }

    /**
     * Takes a custom gobo image off the server, from memory and from world/luminary/projectors. The
     * name is matched as given or as an upload would store it ({@code logo} finds {@code logo.png}),
     * and the reply names the file removed and counts the lights that still name that file. The
     * built-in patterns are drawn by each game and are not files, so they are refused. Players who
     * have the image keep it until they leave, and lights still naming it are not changed: players
     * who join later see them plain white. A file that can't be deleted is reported as such, and the
     * image stays held. Quotes around the whole name are taken off.
     */
    private static int removeGobo(CommandContext<CommandSourceStack> ctx) {
        String name = LightCommands.tagValue(StringArgumentType.getString(ctx, "name"));
        if (name.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("Name the gobo image to remove, as projector list shows it."));
            return 0;
        }
        if (LightCommands.BUILTIN_GOBOS.contains(name.toLowerCase(Locale.ROOT))) {
            ctx.getSource().sendFailure(Component.literal("'" + name + "' is a built-in gobo, which every game draws itself, "
                    + "so it can't be removed. Only images the server holds can."));
            return 0;
        }
        ProjectorAssets.Removal removal = ProjectorAssets.remove(ctx.getSource().getServer(), name);
        String file = removal.file();
        if (file == null) {
            ctx.getSource().sendFailure(Component.literal("The server holds no gobo image named '" + name
                    + "'. /luminary projector list names the ones it has."));
            return 0;
        }
        if (!removal.removed()) {
            ctx.getSource().sendFailure(Component.literal("Could not delete gobo image '" + file
                    + "' from world/luminary/projectors, so the server still holds it. Check the server log."));
            return 0;
        }
        // Lights name the image by its stored file name, which can differ from what was typed.
        int using = 0;
        LightManager m = LightManager.get();
        if (m != null) for (LuminaryLight l : m.getAllLights()) if (file.equals(l.getGoboName())) using++;
        String lightsNote = using == 0 ? ""
                : " " + using + (using == 1 ? " light still names it and shows" : " lights still name it and show")
                        + " plain white to players who join from now on.";
        ctx.getSource().sendSuccess(() -> Component.literal("Removed gobo image '" + file
                + "' from the server. Players who already have it keep it until they leave." + lightsNote), true);
        return 1;
    }

    /** The way the command faces: a player's look, or the rotation from /execute rotated. */
    private static Vec3 facing(CommandSourceStack src) {
        Vec2 rot = src.getRotation();   // x is pitch, y is yaw
        return LuminaryLight.dirFromAngles(rot.x, rot.y);
    }

    private static String goboOf(LuminaryLight l) {
        String file = l.getGoboName();
        if (!file.isEmpty()) return ProjectorAssets.has(file) ? file : file + " (not on the server yet)";
        int i = l.getGoboIndex();
        return i >= 0 && i < LightCommands.BUILTIN_GOBOS.size() ? LightCommands.BUILTIN_GOBOS.get(i) : "built-in " + i;
    }
}
