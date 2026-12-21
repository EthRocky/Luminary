package net.luminary.command.commands;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.luminary.light.LightManager;
import net.luminary.light.LuminaryLight;
import net.luminary.network.LuminaryPackets;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Commands for the settings and windows that live on one player's own computer: the editor, its
 * layout and the light selected in it, undo and redo, shadow quality, global glass tint, the visualiser,
 * range rings, the cone visualiser, the solo view, the gizmo mode, the scene HUD, the timeline window,
 * the patcher, the gobo designer and its canvas, the gobo folder, the free-mouse key and the shadow
 * slots in use. They are server commands like every other {@code /luminary} command,
 * so a function can use them with {@code execute as <player> run luminary ...}; the server asks that
 * player's client to make the change (see {@code net.luminary.ui.ClientActions}). Each needs a player
 * whose client runs the same Luminary as the server.
 * <p>
 * With no value they say the player's current setting, as their client last reported it, and return
 * it for {@code execute store}: on, open, a selected light and a free mouse are 1 and their opposites
 * 0, shadow quality is 0 (off) to 4 (extreme), the gizmo mode is 0 (translate) to 2 (scale), the
 * editor layout is 0 (vertical) or 1 (horizontal), glass tint is the value times 100 and the shadow
 * slots give how many lights got no slot. A shadow quality, gizmo mode or layout the client hasn't
 * reported fails and returns 0. A change returns 1.
 * <p>
 * {@code patcher patch} and {@code patcher patchselected} write shader packs on the player's computer,
 * so only the player may start one. Typed by that player, they run at once. Sent any other way (a
 * function, an advancement reward, a command block, {@code execute as}, another operator), the
 * player's game asks them to confirm it in chat first.
 */
public final class ClientCommands {

    private ClientCommands() {}

    private static final List<String> QUALITIES = List.of("off", "fast", "fancy", "ultra", "extreme");
    private static final List<String> GIZMO_MODES = List.of("translate", "rotate", "scale");
    private static final List<String> LAYOUTS = List.of("vertical", "horizontal");

    /** Adds these commands under {@code root}, the {@code /luminary} command. */
    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        // The editor: bare opens it, as the editor key does but without ever closing it.
        root.then(Commands.literal("editor")
                .executes(ctx -> action(ctx, "editor", "open", "Opened the editor"))
                .then(Commands.literal("open").executes(ctx -> action(ctx, "editor", "open", "Opened the editor")))
                .then(Commands.literal("close").executes(ctx -> action(ctx, "editor", "close", "Closed the editor")))
                .then(Commands.literal("toggle").executes(ctx -> action(ctx, "editor", "toggle",
                        "Toggled the editor, as the editor keys do")))
                .then(Commands.literal("horizontal").executes(ctx -> action(ctx, "editor", "horizontal",
                        "Opened the editor in the horizontal layout")))
                .then(Commands.literal("vertical").executes(ctx -> action(ctx, "editor", "vertical",
                        "Opened the editor in the vertical layout")))
                // The layout alone: bare it says which, and a set leaves the editor open or shut.
                .then(Commands.literal("layout")
                        .executes(ctx -> get(ctx, "layout", "Editor layout", LAYOUTS))
                        .then(Commands.literal("horizontal").executes(ctx -> set(ctx, "editor", "layout:horizontal",
                                "layout", "horizontal", "editor layout to horizontal")))
                        .then(Commands.literal("vertical").executes(ctx -> set(ctx, "editor", "layout:vertical",
                                "layout", "vertical", "editor layout to vertical"))))
                .then(Commands.literal("isopen").executes(ctx -> getOpen(ctx, "editor", "The editor")))
                // The Lights list's selection. Bare it says which light is selected. A light called
                // none, all or add is reached in quotes, as the words are taken first.
                .then(Commands.literal("select")
                        .executes(ClientCommands::getSelected)
                        .then(Commands.literal("none").executes(ctx -> selectAllOrNone(ctx, false)))
                        .then(Commands.literal("all").executes(ctx -> selectAllOrNone(ctx, true)))
                        .then(Commands.literal("add")
                                .then(CommandSupport.lightArg("light").executes(ctx -> select(ctx, true))))
                        .then(CommandSupport.lightArg("light").executes(ctx -> select(ctx, false))))
                .then(Commands.literal("undo").executes(ctx -> action(ctx, "editor", "undo", "Undid the last editor change")))
                .then(Commands.literal("redo").executes(ctx -> action(ctx, "editor", "redo", "Redid the last undone editor change"))));

        root.then(Commands.literal("shadowquality")
                .executes(ctx -> get(ctx, "shadowquality", "Shadow quality", QUALITIES))
                .then(Commands.argument("level", StringArgumentType.word())
                        .suggests(CommandSupport.words(QUALITIES))
                        .executes(ClientCommands::setShadowQuality)));

        root.then(Commands.literal("glasstint")
                .executes(ClientCommands::getGlassTint)
                .then(Commands.argument("value", FloatArgumentType.floatArg(0f, 3f))
                        .executes(ctx -> {
                            float v = FloatArgumentType.getFloat(ctx, "value");
                            String value = String.format(Locale.ROOT, "%.3f", v);
                            return set(ctx, "glasstint", value, "glasstint", value,
                                    String.format(Locale.ROOT, "global glass tint to %.2f", v));
                        })));

        root.then(onOff("visualiser", "visualiser", "The visualiser (wireframes and gizmo)"));
        root.then(onOff("scenehud", "scenehud", "The scene HUD"));

        root.then(Commands.literal("timeline")
                .executes(ctx -> action(ctx, "timeline", "open", "Opened the timeline window"))
                .then(Commands.literal("open").executes(ctx -> action(ctx, "timeline", "open", "Opened the timeline window")))
                .then(Commands.literal("close").executes(ctx -> action(ctx, "timeline", "close", "Closed the timeline window")))
                .then(Commands.literal("toggle").executes(ctx -> action(ctx, "timeline", "toggle", "Toggled the timeline window")))
                .then(Commands.literal("isopen").executes(ctx -> getOpen(ctx, "timeline", "The timeline window"))));

        root.then(perLight("rangerings", "Range rings"));
        root.then(perLight("conevisualiser", "The cone visualiser"));

        root.then(Commands.literal("viewsolo")
                .executes(ClientCommands::getViewSolo)
                .then(Commands.literal("off").executes(ctx -> set(ctx, "viewsolo", "", "viewsolo", "",
                        "solo view to off: every light shows again")))
                .then(CommandSupport.lightArg("light").executes(ctx -> {
                    ServerPlayer player = player(ctx);
                    if (player == null) return 0;
                    Optional<LuminaryLight> l = CommandSupport.light(ctx, StringArgumentType.getString(ctx, "light"));
                    // Their game holds only the lights of their own dimension, and a solo of one it
                    // doesn't hold would hide every light.
                    if (l.isEmpty() || inOtherDimension(ctx, player, l.get())) return 0;
                    String id = l.get().getId().toString();
                    return set(ctx, "viewsolo", id, "viewsolo", id, "solo view to '" + l.get().getName()
                            + "': only it shows, on their screen only");
                })));

        root.then(Commands.literal("gizmo")
                .executes(ctx -> get(ctx, "gizmo", "Gizmo mode", GIZMO_MODES))
                // The cycle gizmo mode key. The word is taken before the mode argument.
                .then(Commands.literal("cycle").executes(ClientCommands::cycleGizmo))
                .then(Commands.argument("mode", StringArgumentType.word())
                        .suggests(CommandSupport.words(GIZMO_MODES))
                        .executes(ctx -> {
                            String mode = StringArgumentType.getString(ctx, "mode").toLowerCase(Locale.ROOT);
                            if (!GIZMO_MODES.contains(mode)) {
                                ctx.getSource().sendFailure(Component.literal("Unknown gizmo mode '" + mode
                                        + "'. Use translate, rotate or scale."));
                                return 0;
                            }
                            return set(ctx, "gizmo", mode, "gizmo", mode, "gizmo mode to " + mode);
                        })));

        root.then(Commands.literal("refreshgobos").executes(ctx -> action(ctx, "refreshgobos", "",
                "Reloaded the gobo images in config/luminary/projectors")));
        // The patcher works on the player's own shaderpacks folder, so what it finds and makes is
        // reported in their patcher window, not here.
        root.then(Commands.literal("patcher")
                .executes(ctx -> action(ctx, "patcher", "open", "Opened the shader pack patcher"))
                .then(Commands.literal("open").executes(ctx -> action(ctx, "patcher", "open", "Opened the shader pack patcher")))
                .then(Commands.literal("close").executes(ctx -> action(ctx, "patcher", "close", "Closed the shader pack patcher")))
                .then(Commands.literal("toggle").executes(ctx -> action(ctx, "patcher", "toggle", "Toggled the shader pack patcher")))
                .then(Commands.literal("refresh").executes(ctx -> action(ctx, "patcher", "refresh",
                        "Refreshed the shader pack patcher (its folder, and the online patch list unless that is off)")))
                // The pack is the rest of the line, quotes optional, with "replace" read off its end.
                .then(Commands.literal("patch")
                        .then(Commands.argument("pack", StringArgumentType.greedyString())
                                .executes(ClientCommands::patch)))
                // The Patch Shader Pack key: the pack selected in the shader pack options, without the
                // editor; the result comes back as a line in the player's chat.
                .then(Commands.literal("patchselected").executes(ctx -> patcherAction(ctx, "patchselected",
                        "Asked to patch the shader pack selected in the shader pack options (the result shows in chat)"))));

        root.then(Commands.literal("gobodesigner")
                .executes(ctx -> action(ctx, "gobodesigner", "open", "Opened the gobo designer"))
                .then(Commands.literal("open").executes(ctx -> action(ctx, "gobodesigner", "open", "Opened the gobo designer")))
                .then(Commands.literal("close").executes(ctx -> action(ctx, "gobodesigner", "close", "Closed the gobo designer")))
                .then(Commands.literal("toggle").executes(ctx -> action(ctx, "gobodesigner", "toggle", "Toggled the gobo designer")))
                // The canvas's Clear and Fill buttons; fill picks the colour as the paint colour first.
                .then(Commands.literal("clear").executes(ctx -> action(ctx, "gobodesigner", "clear",
                        "Opened the gobo designer and cleared its canvas to black (no light)")))
                .then(Commands.literal("fill")
                        .then(Commands.argument("color", StringArgumentType.greedyString())
                                .executes(ClientCommands::fillGobo)))
                .then(Commands.literal("save")
                        .then(Commands.argument("file", StringArgumentType.word())
                                .executes(ctx -> saveGobo(ctx, null))
                                .then(CommandSupport.lightArg("light")
                                        .executes(ctx -> saveGobo(ctx, StringArgumentType.getString(ctx, "light")))))));

        // The free-mouse key. The game acts on it once no screen, such as the chat a player typed it
        // in, is open.
        root.then(Commands.literal("mouse")
                .executes(ClientCommands::getMouse)
                .then(Commands.literal("free").executes(ctx -> mouse(ctx, "free")))
                .then(Commands.literal("lock").executes(ctx -> mouse(ctx, "lock")))
                .then(Commands.literal("toggle").executes(ctx -> mouse(ctx, "toggle"))));

        // The Shadow tab's slot line, as numbers.
        root.then(Commands.literal("shadowslots").executes(ClientCommands::getShadowSlots));
    }

    /** {@code patcher patch <pack file> [replace]}: picks the pack in the player's patcher and presses
     *  Patch. The rest of the line is read by ShaderPackPatcher.parsePackArg: quotes are optional, and a
     *  last word "replace" is taken off. The server can't see the player's shaderpacks folder, so a pack
     *  whose own name ends in " replace" needs quotes here. Without {@code replace} a patch already at
     *  the output name is asked about in their window, as the button does; with it, it is replaced.
     *  Unless the player typed it, they are asked to confirm it first (see {@link #patcherAction}). */
    private static int patch(CommandContext<CommandSourceStack> ctx) {
        net.luminary.patcher.ShaderPackPatcher.PackArg arg = net.luminary.patcher.ShaderPackPatcher.parsePackArg(
                StringArgumentType.getString(ctx, "pack"), name -> false, "/luminary patcher patch");
        if (!arg.ok()) {
            ctx.getSource().sendFailure(Component.literal(arg.error()));
            return 0;
        }
        String pack = arg.name();
        boolean replace = arg.replace();
        return patcherAction(ctx, (replace ? "replace:" : "patch:") + pack,
                "Asked the patcher to patch \"" + pack + "\"" + (replace ? ", replacing an earlier patch" : "")
                        + " (the result shows in the patcher window)");
    }

    /**
     * Sends a patch to the player's patcher. Patching writes shader packs on their computer, so it
     * goes straight through only when the player typed the command themselves: the command's sender
     * (kept through {@code execute as}) is that very player and its output isn't suppressed (see
     * {@link CommandSupport#typedBy}). Anything else sends the same value with
     * "ask:" in front, and the player's game asks them in chat, with a [Patch] to click, before
     * anything is patched. Returns 1 either way, as the request was sent.
     */
    private static int patcherAction(CommandContext<CommandSourceStack> ctx, String value, String done) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        if (CommandSupport.typedBy(ctx.getSource(), player)) {
            LuminaryPackets.sendClientAction(player, "patcher", value);
            ctx.getSource().sendSuccess(() -> Component.literal(done + " for " + player.getName().getString() + "."), false);
        } else {
            LuminaryPackets.sendClientAction(player, "patcher", "ask:" + value);
            ctx.getSource().sendSuccess(() -> Component.literal("Asked " + player.getName().getString()
                    + " to patch. Their game asks them to confirm it in chat, and nothing is patched until they do."), false);
        }
        return 1;
    }

    /** {@code gobodesigner save <file> [light]}: Save + Apply on the player's canvas, applied to the
     *  named light rather than to the editor's selection, or to no light. The file name takes only the
     *  characters the designer keeps, so the reply names the file it writes. */
    private static int saveGobo(CommandContext<CommandSourceStack> ctx, String lightName) {
        String file = StringArgumentType.getString(ctx, "file");
        if (!file.matches("[A-Za-z0-9_-]+")) {
            ctx.getSource().sendFailure(Component.literal("A gobo file name can only use letters, digits, _ and -, "
                    + "with no spaces or dots. .png is added for you."));
            return 0;
        }
        String value = "save:" + file;
        if (lightName != null) {
            Optional<LuminaryLight> l = CommandSupport.light(ctx, lightName);
            if (l.isEmpty() || CommandSupport.refuseLocked(ctx, l.get())) return 0;
            // The designer applies the gobo to a light the player's game holds, which is only the
            // lights of their own dimension.
            ServerPlayer player = player(ctx);
            if (player == null || inOtherDimension(ctx, player, l.get())) return 0;
            value += ":" + l.get().getId();
        }
        return action(ctx, "gobodesigner", value, "Saved the gobo designer's canvas as " + file
                + ".png" + (lightName != null ? " and applied it to '" + lightName + "'" : ""));
    }

    /** {@code gobodesigner fill <colour>}: the colour in any form a command takes, sent as RRGGBB. The
     *  designer makes it the paint colour and fills the canvas with it, as its Fill button does. */
    private static int fillGobo(CommandContext<CommandSourceStack> ctx) {
        float[] rgb = net.luminary.util.ColorParser.parse(StringArgumentType.getString(ctx, "color"));
        if (rgb == null) {
            ctx.getSource().sendFailure(Component.literal("Invalid colour. Use #RRGGBB, 255 136 0, or 1.0 0.53 0.0."));
            return 0;
        }
        String hex = String.format(Locale.ROOT, "%02X%02X%02X",
                Math.round(rgb[0] * 255f), Math.round(rgb[1] * 255f), Math.round(rgb[2] * 255f));
        return action(ctx, "gobodesigner", "fill:" + hex, "Opened the gobo designer and filled its canvas with #"
                + hex + (hex.equals("000000") ? " (black, no light)" : ""));
    }

    /** {@code editor select <light>} and {@code editor select add <light>}: picks the light in the
     *  player's Lights list, alone or with the rows already ticked. Their editor lists only the lights
     *  of their own dimension, so a light in another is refused. */
    private static int select(CommandContext<CommandSourceStack> ctx, boolean add) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        Optional<LuminaryLight> l = CommandSupport.light(ctx, StringArgumentType.getString(ctx, "light"));
        if (l.isEmpty()) return 0;
        LuminaryLight light = l.get();
        String who = player.getName().getString();
        if (inOtherDimension(ctx, player, light)) return 0;
        String id = light.getId().toString();
        LuminaryPackets.sendClientAction(player, "editor", (add ? "selectadd:" : "select:") + id);
        LuminaryPackets.noteClientSetting(player, "selected", id);
        String done = add ? "Ticked '" + light.getName() + "' with the lights already ticked in " + who
                + "'s editor and selected it" : "Selected '" + light.getName() + "' in " + who + "'s editor";
        ctx.getSource().sendSuccess(() -> Component.literal(done + ". It waits while they hold the mouse in a "
                + "Luminary window, drag the gizmo or type in a box."), false);
        return 1;
    }

    /** {@code editor select all}, the All button: ticks every row the Lights list shows. {@code editor
     *  select none}: nothing selected and nothing ticked. */
    private static int selectAllOrNone(CommandContext<CommandSourceStack> ctx, boolean all) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        String who = player.getName().getString();
        if (all) {
            LuminaryPackets.sendClientAction(player, "editor", "selectall");
            ctx.getSource().sendSuccess(() -> Component.literal("Ticked every light " + who
                    + "'s Lights list shows, as its All button does. The selected light stays as it was."), false);
        } else {
            LuminaryPackets.sendClientAction(player, "editor", "selectnone");
            LuminaryPackets.noteClientSetting(player, "selected", "");
            LuminaryPackets.noteClientSetting(player, "ticked", "0");
            ctx.getSource().sendSuccess(() -> Component.literal("Cleared the selection in " + who
                    + "'s editor: no light is selected or ticked."), false);
        }
        return 1;
    }

    /** {@code editor select}: the light selected in the player's editor, and how many rows are ticked.
     *  Returns 1 when a light is selected, 0 when none is. */
    private static int getSelected(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        Map<String, String> s = reported(ctx, player);
        if (s == null) return 0;
        String id = s.getOrDefault("selected", "");
        String name = id.isEmpty() ? null : lightName(id);
        int ticked;
        try {
            ticked = Integer.parseInt(s.getOrDefault("ticked", "0"));
        } catch (NumberFormatException e) {
            ticked = 0;
        }
        String who = player.getName().getString();
        String tickedNote = ticked > 0 ? " " + net.luminary.util.Plural.of(ticked, "light") + " ticked in the list." : "";
        ctx.getSource().sendSuccess(() -> Component.literal((name == null
                ? "No light is selected in " + who + "'s editor."
                : "Selected in " + who + "'s editor: '" + name + "'.") + tickedNote), false);
        return name == null ? 0 : 1;
    }

    /** {@code editor isopen} and {@code timeline isopen}: 1 while the window is on the player's screen. */
    private static int getOpen(CommandContext<CommandSourceStack> ctx, String key, String what) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        Map<String, String> s = reported(ctx, player);
        if (s == null) return 0;
        boolean open = "open".equals(s.get(key));
        ctx.getSource().sendSuccess(() -> Component.literal(what + " for " + player.getName().getString() + ": "
                + (open ? "open" : "closed") + "."), false);
        return open ? 1 : 0;
    }

    /** {@code gizmo cycle}: the cycle gizmo mode key. The reply names the mode it moves to, worked out
     *  from the last report as the player's game works it out: rotate is skipped while the visualiser
     *  is on and the selected light is a point light, which has no aim. */
    private static int cycleGizmo(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        LuminaryPackets.sendClientAction(player, "gizmo", "cycle");
        Map<String, String> s = LuminaryPackets.clientSettings(player);
        String who = player.getName().getString();
        int now = s == null ? -1 : GIZMO_MODES.indexOf(s.getOrDefault("gizmo", ""));
        if (now < 0) {
            ctx.getSource().sendSuccess(() -> Component.literal("Cycled " + who + "'s gizmo mode."), false);
            return 1;
        }
        boolean rotates = true;
        if ("on".equals(s.get("visualiser"))) {
            LuminaryLight selected = light(s.getOrDefault("selected", ""));
            if (selected != null) rotates = selected.getType() == LuminaryLight.Type.AREA
                    || selected.getType() == LuminaryLight.Type.DIRECTIONAL;
        }
        if (now == 1 && !rotates) now = 0;   // a point light's rotate has already gone back to translate
        String mode = GIZMO_MODES.get(now == 0 ? (rotates ? 1 : 2) : now == 1 ? 2 : 0);
        LuminaryPackets.noteClientSetting(player, "gizmo", mode);
        ctx.getSource().sendSuccess(() -> Component.literal("Cycled " + who + "'s gizmo mode to " + mode + "."), false);
        return 1;
    }

    /** {@code mouse free|lock|toggle}: the free-mouse key, acted on by the player's game once no screen is
     *  open, so typed in chat it waits for the chat to close. */
    private static int mouse(CommandContext<CommandSourceStack> ctx, String how) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        LuminaryPackets.sendClientAction(player, "mouse", how);
        String what = switch (how) {
            case "free" -> "free the mouse for Luminary's windows. With no Luminary window on screen the game keeps it";
            case "lock" -> "give the mouse back to the game";
            default -> "free or lock the mouse, as the free-mouse key does";
        };
        String who = player.getName().getString();
        ctx.getSource().sendSuccess(() -> Component.literal("Asked " + who + "'s game to " + what
                + ". It does so once no screen, such as chat, is open."), false);
        return 1;
    }

    /** {@code mouse}: 1 while Pane holds the player's mouse for Luminary's windows, 0 while the game has it. */
    private static int getMouse(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        Map<String, String> s = reported(ctx, player);
        if (s == null) return 0;
        boolean free = "free".equals(s.get("mouse"));
        ctx.getSource().sendSuccess(() -> Component.literal("The mouse for " + player.getName().getString() + ": "
                + (free ? "free for Luminary's windows" : "with the game") + "."), false);
        return free ? 1 : 0;
    }

    /**
     * {@code shadowslots}: the numbers behind the Shadow tab's slot line, from the player's last report.
     * For point lights, and for directional and area lights, how many cast a shadow now, the slots the
     * last pick had, and how many more wanted one and got none; and whether the light selected in their
     * editor is one of those. Returns how many lights got no slot.
     */
    private static int getShadowSlots(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        Map<String, String> s = reported(ctx, player);
        if (s == null) return 0;
        int[] point = slots(s.get("pointslots")), spot = slots(s.get("spotslots"));
        String who = player.getName().getString();
        if (point == null || spot == null) {
            ctx.getSource().sendFailure(Component.literal(who + "'s client hasn't reported its shadow slots. Try again in a moment."));
            return 0;
        }
        String leftOut = s.getOrDefault("slotleftout", "");
        String selected = leftOut.isEmpty() ? null : lightName(leftOut);
        String text = "Shadow slots for " + who + " at " + s.getOrDefault("shadowquality", "an unknown quality")
                + ": point lights " + pool(point) + "; directional and area lights " + pool(spot) + "."
                + (selected != null ? " The selected light '" + selected + "' has no slot." : "");
        ctx.getSource().sendSuccess(() -> Component.literal(text), false);
        return point[2] + spot[2];
    }

    /** One pool for {@link #getShadowSlots}: "3 of 4 in use" and how many got none. */
    private static String pool(int[] v) {
        return v[0] + " of " + v[1] + " in use, " + (v[2] == 0 ? "none" : String.valueOf(v[2]))
                + " left without one";
    }

    /** A pool as the client reports it, "in use/slots/left out", or null when it can't be read. */
    private static int[] slots(String value) {
        if (value == null) return null;
        String[] p = value.split("/");
        if (p.length != 3) return null;
        try {
            return new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The light with this id as text, or null. */
    private static LuminaryLight light(String id) {
        LightManager m = LightManager.get();
        if (m == null || id.isEmpty()) return null;
        try {
            return m.getLight(java.util.UUID.fromString(id)).orElse(null);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** {@code <name> [on|off|toggle]} for a setting with two states. */
    private static LiteralArgumentBuilder<CommandSourceStack> onOff(String name, String key, String what) {
        return Commands.literal(name)
                .executes(ctx -> getOnOff(ctx, key, what))
                .then(Commands.literal("on").executes(ctx -> set(ctx, key, "on", key, "on", setting(what) + " to on")))
                .then(Commands.literal("off").executes(ctx -> set(ctx, key, "off", key, "off", setting(what) + " to off")))
                .then(Commands.literal("toggle").executes(ctx -> {
                    ServerPlayer p = player(ctx);
                    if (p == null) return 0;
                    Map<String, String> s = LuminaryPackets.clientSettings(p);
                    String next = s != null && "on".equals(s.get(key)) ? "off" : "on";
                    return set(ctx, key, next, key, next, setting(what) + " to " + next);
                }));
    }

    /** {@code <name> <light> [on|off|toggle]} for a view toggle kept per light. */
    private static LiteralArgumentBuilder<CommandSourceStack> perLight(String name, String what) {
        return Commands.literal(name)
                .then(CommandSupport.lightArg("light")
                        .executes(ctx -> getPerLight(ctx, name, what))
                        .then(Commands.literal("on").executes(ctx -> setPerLight(ctx, name, what, "on")))
                        .then(Commands.literal("off").executes(ctx -> setPerLight(ctx, name, what, "off")))
                        .then(Commands.literal("toggle").executes(ctx -> setPerLight(ctx, name, what, "toggle"))));
    }

    // ---- the player and their client

    /** The player whose screen this changes, or null with the failure sent. */
    private static ServerPlayer player(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            ctx.getSource().sendFailure(Component.literal("This changes one player's own screen, so it needs a player. "
                    + "From a function or command block, run it as one: execute as <player> run luminary ..."));
            return null;
        }
        if (!LuminaryPackets.isMatched(player)) {
            ctx.getSource().sendFailure(Component.literal(player.getName().getString()
                    + "'s Luminary version doesn't match the server's, or Luminary isn't installed, so their screen can't be changed."));
            return null;
        }
        return player;
    }

    /** True, with the failure sent, when the light is in a dimension other than the player's. Their
     *  game holds only the lights of their own dimension, so their editor lists only those. */
    private static boolean inOtherDimension(CommandContext<CommandSourceStack> ctx, ServerPlayer player,
                                            LuminaryLight light) {
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> here = player.level().dimension();
        if (light.getDimension().equals(here)) return false;
        ctx.getSource().sendFailure(Component.literal("'" + light.getName() + "' is in "
                + net.luminary.util.Dimensions.shortName(light.getDimension()) + ", and " + player.getName().getString()
                + "'s editor only lists the lights in " + net.luminary.util.Dimensions.shortName(here) + "."));
        return true;
    }

    /** What the player's client last reported, or null with the failure sent. */
    private static Map<String, String> reported(CommandContext<CommandSourceStack> ctx, ServerPlayer player) {
        Map<String, String> s = LuminaryPackets.clientSettings(player);
        if (s == null) {
            ctx.getSource().sendFailure(Component.literal(player.getName().getString()
                    + "'s client hasn't reported its settings yet. Try again in a moment."));
        }
        return s;
    }

    private static int action(CommandContext<CommandSourceStack> ctx, String action, String value, String done) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        LuminaryPackets.sendClientAction(player, action, value);
        ctx.getSource().sendSuccess(() -> Component.literal(done + " for " + player.getName().getString() + "."), false);
        return 1;
    }

    private static int set(CommandContext<CommandSourceStack> ctx, String action, String value,
                           String key, String reportedValue, String what) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        LuminaryPackets.sendClientAction(player, action, value);
        LuminaryPackets.noteClientSetting(player, key, reportedValue);
        ctx.getSource().sendSuccess(() -> Component.literal("Set " + player.getName().getString() + "'s " + what + "."), false);
        return 1;
    }

    private static int setShadowQuality(CommandContext<CommandSourceStack> ctx) {
        String level = StringArgumentType.getString(ctx, "level").toLowerCase(Locale.ROOT);
        if (!QUALITIES.contains(level)) {
            ctx.getSource().sendFailure(Component.literal("Unknown shadow quality '" + level
                    + "'. Use off, fast, fancy, ultra or extreme, the editor's levels."));
            return 0;
        }
        return set(ctx, "shadowquality", level, "shadowquality", level, "shadow quality to " + level);
    }

    /** A setting with named levels; returns the level's index. A level the client hasn't reported
     *  fails, so a 0 that is a real level can be told apart. */
    private static int get(CommandContext<CommandSourceStack> ctx, String key, String what, List<String> levels) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        Map<String, String> s = reported(ctx, player);
        if (s == null) return 0;
        String value = s.getOrDefault(key, "");
        int index = levels.indexOf(value);
        if (index < 0) {
            ctx.getSource().sendFailure(Component.literal(what + " for " + player.getName().getString()
                    + " is unknown: their client hasn't reported it."));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal(what + " for " + player.getName().getString() + ": "
                + value + "."), false);
        return index;
    }

    private static int getOnOff(CommandContext<CommandSourceStack> ctx, String key, String what) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        Map<String, String> s = reported(ctx, player);
        if (s == null) return 0;
        boolean on = "on".equals(s.get(key));
        ctx.getSource().sendSuccess(() -> Component.literal(what + " for " + player.getName().getString()
                + ": " + (on ? "on" : "off") + "."), false);
        return on ? 1 : 0;
    }

    private static int getGlassTint(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        Map<String, String> s = reported(ctx, player);
        if (s == null) return 0;
        float v;
        try {
            v = Float.parseFloat(s.getOrDefault("glasstint", "1"));
        } catch (NumberFormatException e) {
            v = 1f;
        }
        float shown = v;
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Global glass tint for %s: %.2f.", player.getName().getString(), shown)), false);
        return Math.round(v * 100f);
    }

    private static int getViewSolo(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        Map<String, String> s = reported(ctx, player);
        if (s == null) return 0;
        String id = s.getOrDefault("viewsolo", "");
        String name = id.isEmpty() ? null : lightName(id);
        ctx.getSource().sendSuccess(() -> Component.literal("Solo view for " + player.getName().getString() + ": "
                + (name == null ? "off" : "'" + name + "'") + "."), false);
        return name == null ? 0 : 1;
    }

    private static int getPerLight(CommandContext<CommandSourceStack> ctx, String key, String what) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        Optional<LuminaryLight> l = CommandSupport.light(ctx, StringArgumentType.getString(ctx, "light"));
        if (l.isEmpty()) return 0;
        Map<String, String> s = reported(ctx, player);
        if (s == null) return 0;
        boolean on = List.of(s.getOrDefault(key, "").split(",")).contains(l.get().getId().toString());
        ctx.getSource().sendSuccess(() -> Component.literal(what + " on '" + l.get().getName() + "' for "
                + player.getName().getString() + ": " + (on ? "on" : "off") + "."), false);
        return on ? 1 : 0;
    }

    private static int setPerLight(CommandContext<CommandSourceStack> ctx, String key, String what, String state) {
        ServerPlayer player = player(ctx);
        if (player == null) return 0;
        Optional<LuminaryLight> l = CommandSupport.light(ctx, StringArgumentType.getString(ctx, "light"));
        if (l.isEmpty()) return 0;
        String id = l.get().getId().toString();
        Map<String, String> s = LuminaryPackets.clientSettings(player);
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
        if (s != null && !s.getOrDefault(key, "").isEmpty()) ids.addAll(List.of(s.get(key).split(",")));
        boolean on = state.equals("toggle") ? !ids.contains(id) : state.equals("on");
        if (on) ids.add(id); else ids.remove(id);
        LuminaryPackets.sendClientAction(player, key, id + (on ? ":on" : ":off"));
        LuminaryPackets.noteClientSetting(player, key, String.join(",", ids));
        ctx.getSource().sendSuccess(() -> Component.literal(what + " on '" + l.get().getName() + "' for "
                + player.getName().getString() + ": " + (on ? "on" : "off") + "."), false);
        return 1;
    }

    private static String lightName(String id) {
        LightManager m = LightManager.get();
        if (m == null) return null;
        try {
            return m.getLight(java.util.UUID.fromString(id)).map(LuminaryLight::getName).orElse(null);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String lower(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    /** A setting's name after a possessive: "The visualiser (wireframes and gizmo)" reads
     *  "visualiser (wireframes and gizmo)", for "Set Alex's visualiser ... to on". */
    private static String setting(String what) {
        String s = lower(what);
        return s.startsWith("the ") ? s.substring(4) : s;
    }
}
