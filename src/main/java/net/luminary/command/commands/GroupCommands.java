package net.luminary.command.commands;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.luminary.group.LightGroupManager;
import net.luminary.light.LightManager;
import net.luminary.light.LightNames;
import net.luminary.light.LuminaryLight;
import net.luminary.network.LuminaryPackets;
import net.luminary.util.ColorParser;
import net.luminary.util.KelvinConverter;
import net.luminary.util.Plural;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * /luminary group - bulk changes to every light carrying a group name: toggle, on and off,
 * brightness, colour and colour temperature, fades, flicker, pulse and stopping animations, plus
 * info, rename, delete, tints, parent groups and exclusive sets. Group names are matched ignoring
 * case. Bulk changes leave locked lights as they are and name them in the reply; rename and delete
 * change membership, so they reach locked lights too. Light changes sync and save through
 * {@code LightManager}.
 */
public class GroupCommands {

    private static final SuggestionProvider<CommandSourceStack> GROUP_NAMES =
            CommandSupport.suggest((ctx, builder) -> {
                LightGroupManager gm = LightGroupManager.get();
                if (gm != null) gm.listGroups().forEach(g -> builder.suggest(StringArgumentType.escapeIfRequired(g)));
                return builder.buildFuture();
            });

    /** Adds the {@code group} branch, which needs permission level 2, to {@code root}. */
    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        var group = Commands.literal("group")
//? if <1.21.11 {
                .requires(src -> src.hasPermission(2));
//?} else if >=26.4 {
                /*.requires(Commands.hasPermission(net.minecraft.commands.CommandPermissionLevels.LEVEL_GAMEMASTERS));
*///?} else {
                /*.requires(src -> src.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER));
*///?}

        group.then(Commands.literal("toggle")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .executes(GroupCommands::toggle)));

        group.then(Commands.literal("setbrightness")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .then(Commands.argument("value", FloatArgumentType.floatArg())
                                .executes(GroupCommands::setBrightness))));

        group.then(Commands.literal("setcolor")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .then(Commands.argument("color", StringArgumentType.greedyString())
                                .executes(GroupCommands::setColor))));

        group.then(Commands.literal("setkelvin")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .then(Commands.argument("kelvin", IntegerArgumentType.integer(1000, 12000))
                                .executes(GroupCommands::setKelvin))));

        group.then(Commands.literal("list")
                .executes(GroupCommands::list));

        // Reads the group only.
        group.then(Commands.literal("info")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .executes(GroupCommands::info)));

        // toggle that only goes one way: a group already in that state is left as it is.
        group.then(Commands.literal("on")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .executes(ctx -> switchTo(ctx, true))));

        group.then(Commands.literal("off")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .executes(ctx -> switchTo(ctx, false))));

        group.then(Commands.literal("delete")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .executes(GroupCommands::delete)));

        group.then(Commands.literal("fadein")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                .executes(GroupCommands::fadeIn))));

        group.then(Commands.literal("fadeout")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                .executes(GroupCommands::fadeOut))));

        group.then(Commands.literal("flicker")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .then(Commands.argument("amplitude", FloatArgumentType.floatArg(0f, 1f))
                                .executes(GroupCommands::flicker))));

        group.then(Commands.literal("pulse")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .then(Commands.argument("amplitude", FloatArgumentType.floatArg(0f, 1f))
                                .then(Commands.argument("periodTicks", IntegerArgumentType.integer(1))
                                        .executes(GroupCommands::pulse)))));

        group.then(Commands.literal("animstop")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .executes(GroupCommands::animStop)));

        group.then(Commands.literal("rename")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .then(Commands.argument("newName", StringArgumentType.string())
                                .executes(GroupCommands::rename))));

        group.then(Commands.literal("settint")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .then(Commands.argument("color", StringArgumentType.greedyString())
                                .executes(GroupCommands::setTint))));

        group.then(Commands.literal("cleartint")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .executes(GroupCommands::clearTint)));

        group.then(Commands.literal("setparent")
                .then(Commands.argument("child", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .then(Commands.argument("parent", StringArgumentType.string())
                                .suggests(GROUP_NAMES)
                                .executes(GroupCommands::setParent))));

        group.then(Commands.literal("unparent")
                .then(Commands.argument("name", StringArgumentType.string())
                        .suggests(GROUP_NAMES)
                        .executes(GroupCommands::unparent)));

        var exclusive = Commands.literal("exclusive");
        exclusive.then(Commands.literal("create")
                .then(Commands.argument("setName", StringArgumentType.string())
                        .executes(GroupCommands::exclusiveCreate)));
        exclusive.then(Commands.literal("delete")
                .then(Commands.argument("setName", StringArgumentType.string())
                        .executes(GroupCommands::exclusiveDelete)));
        exclusive.then(Commands.literal("add")
                .then(Commands.argument("setName", StringArgumentType.string())
                        .then(Commands.argument("groupName", StringArgumentType.string())
                                .suggests(GROUP_NAMES)
                                .executes(GroupCommands::exclusiveAdd))));
        exclusive.then(Commands.literal("remove")
                .then(Commands.argument("setName", StringArgumentType.string())
                        .then(Commands.argument("groupName", StringArgumentType.string())
                                .suggests(GROUP_NAMES)
                                .executes(GroupCommands::exclusiveRemove))));
        exclusive.then(Commands.literal("list").executes(GroupCommands::exclusiveList));
        group.then(exclusive);

        root.then(group);
    }

    private static int toggle(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null || !requireGroup(ctx, gm, name)) return 0;
        String note = CommandSupport.lockedNote(gm.lockedLightNames(name, true));
        gm.toggle(name, ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Toggled group '" + name + "'." + note), true);
        return 1;
    }

    private static int setBrightness(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        float value = FloatArgumentType.getFloat(ctx, "value");
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null || !requireGroupLights(ctx, gm, name)) return 0;
        gm.setGroupBrightness(name, value, ctx.getSource().getServer());
        String note = CommandSupport.lockedNote(gm.lockedLightNames(name, false)) + timelineNote(gm, name, true);
        ctx.getSource().sendSuccess(() ->
                Component.literal(String.format(Locale.ROOT, "Set brightness of group '%s' to %.2f.", name, value) + note), true);
        return 1;
    }

    private static int setColor(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        float[] rgb = ColorParser.parse(StringArgumentType.getString(ctx, "color"));
        if (rgb == null) {
            ctx.getSource().sendFailure(Component.literal("Invalid colour. Use #RRGGBB, 255 136 0, or 1.0 0.53 0.0."));
            return 0;
        }
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null || !requireGroupLights(ctx, gm, name)) return 0;
        gm.setGroupColor(name, rgb[0], rgb[1], rgb[2], ctx.getSource().getServer());
        String note = CommandSupport.lockedNote(gm.lockedLightNames(name, false)) + timelineNote(gm, name, false);
        ctx.getSource().sendSuccess(() ->
                Component.literal(String.format(Locale.ROOT, "Set color of group '%s' to %.2f, %.2f, %.2f.", name, rgb[0], rgb[1], rgb[2]) + note), true);
        return 1;
    }

    /**
     * For a group's level ({@code level}) or colour set while a timeline plays over any of its
     * unlocked lights: there it is the light's own, which light info shows, while the timeline's
     * own keep showing. When it shows is light setbrightness and setcolor's to say, per light, as
     * it depends on the timeline. Empty when no timeline plays there.
     */
    private static String timelineNote(LightGroupManager gm, String name, boolean level) {
        for (LuminaryLight l : gm.getLightsInGroup(name)) {
            if (!l.isLocked() && l.isAnimSeqPlaying() && l.getAnimSequence() != null) {
                String what = level ? "level" : "colour";
                return " On lights playing a timeline it is their own " + what + ", shown by light info;"
                        + " the timeline's " + what + "s keep showing while it plays.";
            }
        }
        return "";
    }

    /** setcolor with the colour from a temperature, as light setkelvin works it out. */
    private static int setKelvin(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int kelvin = IntegerArgumentType.getInteger(ctx, "kelvin");
        float[] rgb = KelvinConverter.toRgb(kelvin);
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null || !requireGroupLights(ctx, gm, name)) return 0;
        gm.setGroupColor(name, rgb[0], rgb[1], rgb[2], ctx.getSource().getServer());
        String note = CommandSupport.lockedNote(gm.lockedLightNames(name, false)) + timelineNote(gm, name, false);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Set color of group '%s' to %dK (%.2f, %.2f, %.2f).", name, kelvin, rgb[0], rgb[1], rgb[2]) + note), true);
        return 1;
    }

    /** At most this many member names go on one line of group info, so no line gets too long for chat. */
    private static final int NAMES_PER_LINE = 20;
    /** At most this many member names are shown in all; the rest are counted. */
    private static final int MAX_NAMES = 200;

    /**
     * The group's state (on or off, as a toggle would judge it), its own lights with the locked ones
     * marked, its tint, parent, child groups and exclusive sets. Returns 1 when the group is on, 0
     * when it is off or there is no such group.
     */
    private static int info(CommandContext<CommandSourceStack> ctx) {
        String given = StringArgumentType.getString(ctx, "name");
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null || !requireKnown(ctx, gm, given)) return 0;
        String spelt = keyFor(gm.listGroups(), given);
        String name = spelt != null ? spelt : given;
        boolean on = gm.isOn(name);
        List<LuminaryLight> lights = gm.getLightsInGroup(name);
        int locked = CommandSupport.lockedNames(lights).size();
        String tintKey = keyFor(gm.getAllTints().keySet(), name);
        float[] tint = tintKey != null ? gm.getAllTints().get(tintKey) : null;
        String parentKey = keyFor(gm.getAllParents().keySet(), name);
        String parent = parentKey != null ? gm.getAllParents().get(parentKey) : null;
        List<String> children = gm.getChildren(name);
        List<String> sets = gm.exclusiveSetsOf(name);
        String head = String.format(Locale.ROOT, "Group '%s': %s, %s of its own%s.",
                name, on ? "on" : "off", Plural.of(lights.size(), "light"), locked > 0 ? ", " + locked + " locked" : "");
        String tintText = tint == null ? "none"
                : String.format(Locale.ROOT, "%.2f, %.2f, %.2f", tint[0], tint[1], tint[2])
                        + (tintKey.equals(name) ? "" : " (stored as '" + tintKey + "')");
        String links = "  tint: " + tintText
                + "; parent: " + (parent != null ? parent : "none, top level")
                + "; children: " + (children.isEmpty() ? "none" : String.join(", ", children))
                + "; exclusive sets: " + (sets.isEmpty() ? "none" : String.join(", ", sets));
        List<String> lines = new java.util.ArrayList<>();
        lines.add(head);
        lines.add(links);
        List<String> names = new java.util.ArrayList<>();
        for (LuminaryLight l : lights) {
            if (names.size() == MAX_NAMES) break;
            names.add(l.getName() + (l.isLocked() ? " (locked)" : ""));
        }
        for (int i = 0; i < names.size(); i += NAMES_PER_LINE) {
            lines.add((i == 0 ? "  lights: " : "    ") + String.join(", ", names.subList(i, Math.min(names.size(), i + NAMES_PER_LINE))));
        }
        if (lights.size() > MAX_NAMES) lines.add("    and " + (lights.size() - MAX_NAMES) + " more");
        CommandSupport.sendLines(ctx.getSource(), lines);
        return on ? 1 : 0;
    }

    /**
     * group on and group off: a toggle that only goes the one way, with the same lock, child group
     * and exclusive set rules and the same note on locked lights. A group already in that state is
     * left as it is and still returns 1. A group with no unlocked light in it or the groups under it
     * (one known only by a parent link, or one whose lights are all locked) has nothing to switch:
     * nothing changes, its exclusive sets included, and it fails with 0.
     */
    private static int switchTo(CommandContext<CommandSourceStack> ctx, boolean on) {
        String name = StringArgumentType.getString(ctx, "name");
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null || !requireGroup(ctx, gm, name)) return 0;
        String note = CommandSupport.lockedNote(gm.lockedLightNames(name, true));
        if (gm.isOn(name) == on) {
            ctx.getSource().sendSuccess(() -> Component.literal(
                    "Group '" + name + "' is already " + (on ? "on" : "off") + ", so nothing changed."), false);
            return 1;
        }
        if (!gm.setOn(name, on)) {
            ctx.getSource().sendFailure(Component.literal(
                    "Group '" + name + "' has no " + (note.isEmpty() ? "" : "unlocked ") + "lights to switch "
                            + (on ? "on" : "off") + ", so nothing changed." + note));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Turned group '" + name + "' " + (on ? "on" : "off") + "." + note), true);
        return 1;
    }

    /**
     * Ends the group: every member light loses it, locked ones too as rename changes them, and its
     * tint, its parent link, its children's links to it and its exclusive set entries go. The lights
     * keep their look.
     */
    private static int delete(CommandContext<CommandSourceStack> ctx) {
        String given = StringArgumentType.getString(ctx, "name");
        LightGroupManager gm = LightGroupManager.get();
        LightManager lm = LightManager.get();
        if (gm == null || lm == null || !requireKnown(ctx, gm, given)) return 0;
        String spelt = keyFor(gm.listGroups(), given);
        String name = spelt != null ? spelt : given;
        List<String> children = gm.getChildren(name);
        int lights = gm.deleteGroup(name, lm);
        LuminaryPackets.sendSyncGroupData(ctx.getSource().getServer());
        String childNote = children.isEmpty() ? ""
                : " Its child group" + (children.size() == 1 ? " " : "s ") + String.join(", ", children)
                        + (children.size() == 1 ? " is" : " are") + " now top level.";
        ctx.getSource().sendSuccess(() -> Component.literal("Deleted group '" + name + "': " + lights
                + " light" + (lights == 1 ? " has" : "s have") + " no group now." + childNote), true);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null) return 0;
        Set<String> groups = gm.listGroups();
        if (groups.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No groups defined. Use /luminary light setgroup <name> <group>."), false);
            return 0;
        }
        StringBuilder sb = new StringBuilder("Groups: ");
        sb.append(String.join(", ", groups));
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return groups.size();
    }

    private static int fadeIn(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        List<LuminaryLight> lights = groupLights(ctx, name);
        if (lights == null) return 0;
        LightManager lm = LightManager.get();
        for (LuminaryLight l : lights) {
            if (l.isLocked()) continue;
            l.restoreRemembering(ticks, l.fadeInFallback());   // back to the level Fade Out remembered
            lm.markUpdated(l);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Fading in group '" + name + "' over " + Plural.of(ticks, "tick") + " (" + Plural.of(lights.size(), "light") + ")." + CommandSupport.lockedNote(CommandSupport.lockedNames(lights))), true);
        return CommandSupport.unlockedCount(lights);
    }

    private static int fadeOut(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        List<LuminaryLight> lights = groupLights(ctx, name);
        if (lights == null) return 0;
        LightManager lm = LightManager.get();
        for (LuminaryLight l : lights) {
            if (l.isLocked()) continue;
            l.darkenRemembering(ticks);
            lm.markUpdated(l);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Fading out group '" + name + "' over " + Plural.of(ticks, "tick") + " (" + Plural.of(lights.size(), "light") + ")." + CommandSupport.lockedNote(CommandSupport.lockedNames(lights))), true);
        return CommandSupport.unlockedCount(lights);
    }

    private static int flicker(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        float amplitude = FloatArgumentType.getFloat(ctx, "amplitude");
        List<LuminaryLight> lights = groupLights(ctx, name);
        if (lights == null) return 0;
        LightManager lm = LightManager.get();
        if (amplitude <= 0f) return CommandSupport.stopLooping(ctx, "group '" + name + "'", lights, true);
        for (LuminaryLight l : lights) {
            if (l.isLocked()) continue;
            l.startFlicker(l.getStableAnimBase(), amplitude);   // each light keeps its waveform, phase and ease
            lm.markUpdated(l);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Group '" + name + "' is now flickering (amplitude " + amplitude + ")." + CommandSupport.lockedNote(CommandSupport.lockedNames(lights))), true);
        return CommandSupport.unlockedCount(lights);
    }

    private static int pulse(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        float amplitude = FloatArgumentType.getFloat(ctx, "amplitude");
        int period = IntegerArgumentType.getInteger(ctx, "periodTicks");
        List<LuminaryLight> lights = groupLights(ctx, name);
        if (lights == null) return 0;
        LightManager lm = LightManager.get();
        if (amplitude <= 0f) return CommandSupport.stopLooping(ctx, "group '" + name + "'", lights, true);
        for (LuminaryLight l : lights) {
            if (l.isLocked()) continue;
            l.startPulse(l.getStableAnimBase(), amplitude, period);   // each light keeps its waveform, phase and ease
            lm.markUpdated(l);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Group '" + name + "' is now pulsing (amplitude " + amplitude + ", period " + Plural.of(period, "tick") + ")." + CommandSupport.lockedNote(CommandSupport.lockedNames(lights))), true);
        return CommandSupport.unlockedCount(lights);
    }

    private static int animStop(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        List<LuminaryLight> lights = groupLights(ctx, name);
        if (lights == null) return 0;
        LightManager lm = LightManager.get();
        for (LuminaryLight l : lights) {
            if (l.isLocked()) continue;
            l.stopFalloffAnim();
            lm.markUpdated(l);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Stopped animations on group '" + name + "' (" + Plural.of(lights.size(), "light") + ")." + CommandSupport.lockedNote(CommandSupport.lockedNames(lights))), true);
        return CommandSupport.unlockedCount(lights);
    }

    private static int rename(CommandContext<CommandSourceStack> ctx) {
        String name    = StringArgumentType.getString(ctx, "name");
        String newName = StringArgumentType.getString(ctx, "newName");
        LightGroupManager gm = LightGroupManager.get();
        LightManager lm = LightManager.get();
        if (gm == null || lm == null || !requireKnown(ctx, gm, name)) return 0;
        String problem = LightNames.groupProblem(newName);
        if (problem != null) {
            ctx.getSource().sendFailure(Component.literal(problem));
            return 0;
        }
        if (!gm.renameGroup(name, newName, lm)) {
            ctx.getSource().sendFailure(Component.literal("Rename failed: the groups may be the same.")); return 0;
        }
        LuminaryPackets.sendSyncGroupData(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Renamed group '" + name + "' to '" + newName + "'."), true);
        return 1;
    }

    /** A tint reaches only the lights whose group is spelt exactly like its name, so it is stored
     *  under the spelling a light carries (the one given, when a light has it). */
    private static int setTint(CommandContext<CommandSourceStack> ctx) {
        String given = StringArgumentType.getString(ctx, "name");
        float[] rgb = ColorParser.parse(StringArgumentType.getString(ctx, "color"));
        if (rgb == null) { ctx.getSource().sendFailure(Component.literal("Invalid colour.")); return 0; }
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null || !requireKnown(ctx, gm, given)) return 0;
        String spelt = keyFor(gm.listGroups(), given);
        String name = spelt != null ? spelt : given;
        gm.setTint(name, rgb[0], rgb[1], rgb[2]);
        LuminaryPackets.sendSyncGroupData(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal(
                String.format(Locale.ROOT, "Tint for group '%s' set to %.2f, %.2f, %.2f.", name, rgb[0], rgb[1], rgb[2])), true);
        return 1;
    }

    private static int clearTint(CommandContext<CommandSourceStack> ctx) {
        String given = StringArgumentType.getString(ctx, "name");
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null || !requireKnown(ctx, gm, given)) return 0;
        String name = keyFor(gm.getAllTints().keySet(), given);
        if (name == null) {
            ctx.getSource().sendFailure(Component.literal("Group '" + given + "' has no tint."));
            return 0;
        }
        gm.clearTint(name);
        LuminaryPackets.sendSyncGroupData(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Tint cleared for group '" + name + "'."), true);
        return 1;
    }

    /** The child must be a group already; the parent may be new, as a parent of child groups needs
     *  no lights of its own. */
    private static int setParent(CommandContext<CommandSourceStack> ctx) {
        String child  = StringArgumentType.getString(ctx, "child");
        String parent = StringArgumentType.getString(ctx, "parent");
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null || !requireKnown(ctx, gm, child)) return 0;
        // A new parent becomes a group, so it follows the group name rule, and none or - never can.
        if (LightNames.meansNoGroup(parent) || (!gm.groupExists(parent) && LightNames.groupProblem(parent) != null)) {
            ctx.getSource().sendFailure(Component.literal(LightNames.groupProblem(parent)));
            return 0;
        }
        if (!gm.setParent(child, parent)) {
            ctx.getSource().sendFailure(Component.literal("Can't parent '" + child + "' under '" + parent + "' - that would make a loop."));
            return 0;
        }
        LuminaryPackets.sendSyncGroupData(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Group '" + child + "' is now a child of '" + parent + "'."), true);
        return 1;
    }

    private static int unparent(CommandContext<CommandSourceStack> ctx) {
        String given = StringArgumentType.getString(ctx, "name");
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null || !requireKnown(ctx, gm, given)) return 0;
        String name = keyFor(gm.getAllParents().keySet(), given);
        if (name == null) {
            ctx.getSource().sendFailure(Component.literal("Group '" + given + "' has no parent, so it is already top-level."));
            return 0;
        }
        gm.unparent(name);
        LuminaryPackets.sendSyncGroupData(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Group '" + name + "' is now top-level."), true);
        return 1;
    }

    private static int exclusiveCreate(CommandContext<CommandSourceStack> ctx) {
        String setName = StringArgumentType.getString(ctx, "setName");
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null) return 0;
        if (!gm.createExclusiveSet(setName)) {
            ctx.getSource().sendFailure(Component.literal("Exclusive set '" + setName + "' already exists.")); return 0;
        }
        LuminaryPackets.sendSyncGroupData(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Created exclusive set '" + setName + "'."), true);
        return 1;
    }

    private static int exclusiveDelete(CommandContext<CommandSourceStack> ctx) {
        String setName = StringArgumentType.getString(ctx, "setName");
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null) return 0;
        if (!gm.deleteExclusiveSet(setName)) {
            ctx.getSource().sendFailure(Component.literal("No exclusive set named '" + setName + "'.")); return 0;
        }
        LuminaryPackets.sendSyncGroupData(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Deleted exclusive set '" + setName + "'."), true);
        return 1;
    }

    /** Creates the set when there is none of that name. */
    private static int exclusiveAdd(CommandContext<CommandSourceStack> ctx) {
        String given     = StringArgumentType.getString(ctx, "setName");
        String groupName = StringArgumentType.getString(ctx, "groupName");
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null || !requireKnown(ctx, gm, groupName)) return 0;
        String found = keyFor(gm.getAllExclusiveSets().keySet(), given);
        String setName = found != null ? found : given;
        if (found != null && keyFor(gm.getAllExclusiveSets().get(found), groupName) != null) {
            ctx.getSource().sendFailure(Component.literal("'" + groupName + "' is already in exclusive set '" + setName + "'."));
            return 0;
        }
        gm.addToExclusiveSet(setName, groupName);
        LuminaryPackets.sendSyncGroupData(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Added '" + groupName + "' to exclusive set '" + setName + "'."), true);
        return 1;
    }

    private static int exclusiveRemove(CommandContext<CommandSourceStack> ctx) {
        String given     = StringArgumentType.getString(ctx, "setName");
        String groupName = StringArgumentType.getString(ctx, "groupName");
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null) return 0;
        String setName = keyFor(gm.getAllExclusiveSets().keySet(), given);
        if (setName == null) {
            ctx.getSource().sendFailure(Component.literal("No exclusive set named '" + given + "'."));
            return 0;
        }
        if (keyFor(gm.getAllExclusiveSets().get(setName), groupName) == null) {
            ctx.getSource().sendFailure(Component.literal("'" + groupName + "' isn't in exclusive set '" + setName + "'."));
            return 0;
        }
        gm.removeFromExclusiveSet(setName, groupName);
        LuminaryPackets.sendSyncGroupData(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Removed '" + groupName + "' from exclusive set '" + setName + "'."), true);
        return 1;
    }

    private static int exclusiveList(CommandContext<CommandSourceStack> ctx) {
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null) return 0;
        var sets = gm.getAllExclusiveSets();
        if (sets.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No exclusive sets defined."), false); return 0;
        }
        List<String> lines = new java.util.ArrayList<>();
        lines.add("Exclusive sets:");
        for (var e : sets.entrySet()) lines.add("  " + e.getKey() + ": " + String.join(", ", e.getValue()));
        CommandSupport.sendLines(ctx.getSource(), lines);
        return sets.size();
    }

    /** Group names are free text, so a typo must fail loudly rather than "succeed" on nothing. */
    private static boolean requireGroup(CommandContext<CommandSourceStack> ctx, LightGroupManager gm, String name) {
        if (gm.groupExists(name)) return true;
        ctx.getSource().sendFailure(Component.literal("No group named '" + name + "'."));
        return false;
    }

    /** A group exists when a light carries it or it has stored data: a tint, a parent link, or a
     *  place in an exclusive set. Names match ignoring case. Sends the failure when it doesn't. */
    private static boolean requireKnown(CommandContext<CommandSourceStack> ctx, LightGroupManager gm, String name) {
        if (gm.groupExists(name) || keyFor(gm.getAllTints().keySet(), name) != null) return true;
        for (Set<String> members : gm.getAllExclusiveSets().values()) {
            if (keyFor(members, name) != null) return true;
        }
        ctx.getSource().sendFailure(Component.literal("No group named '" + name + "'."));
        return false;
    }

    /** The entry of {@code names} that is {@code name} ignoring case, the exact spelling first; null
     *  for none. */
    private static String keyFor(java.util.Collection<String> names, String name) {
        if (names.contains(name)) return name;
        for (String n : names) if (n.equalsIgnoreCase(name)) return n;
        return null;
    }

    /** For commands that only change the group's own lights: a parent of child groups alone
     *  would report success while changing nothing. */
    private static boolean requireGroupLights(CommandContext<CommandSourceStack> ctx, LightGroupManager gm, String name) {
        if (!requireGroup(ctx, gm, name)) return false;
        if (!gm.getLightsInGroup(name).isEmpty()) return true;
        ctx.getSource().sendFailure(Component.literal("Group '" + name + "' has no lights of its own."));
        return false;
    }

    private static List<LuminaryLight> groupLights(CommandContext<CommandSourceStack> ctx, String name) {
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null) return null;
        List<LuminaryLight> lights = gm.getLightsInGroup(name);
        if (lights.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("No lights in group '" + name + "'."));
            return null;
        }
        return lights;
    }
}
