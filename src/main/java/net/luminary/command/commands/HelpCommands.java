package net.luminary.command.commands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.CommandNode;
import net.luminary.util.Plural;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /luminary help}: one line for each subcommand, and {@code /luminary help <sub>} (or a longer
 * path such as {@code help light setcolor}) for every form of it. The forms come from the live command
 * tree, so the list always matches what the server accepts. Returns how many lines it printed.
 */
public final class HelpCommands {

    private HelpCommands() {}

    /** One line per subcommand, in the order the list shows them. A subcommand missing here still
     *  shows, with its forms' count instead of a line. */
    private static final Map<String, String> SUMMARY = new LinkedHashMap<>();
    static {
        SUMMARY.put("light", "make, change, tag, remove and restore lights, one light at a time");
        SUMMARY.put("scene", "named sets of lights switched on and off together, with stored looks; a deleted scene can be restored");
        SUMMARY.put("group", "lights that share a group name: toggle, on, off, brightness, colour, tint, fades, info, delete");
        SUMMARY.put("projector", "spotlights that project a gobo image: create, list, edit, remove, and remove gobo images");
        SUMMARY.put("preset", "saved light looks shared by everyone: list, info, save, apply, rename, delete");
        SUMMARY.put("palette", "named colour palettes, and putting one of their colours on a light");
        SUMMARY.put("ambient", "the world's ambient light, 0 to 4");
        SUMMARY.put("postprocess", "the world's exposure bias, saturation, contrast and bloom");
        SUMMARY.put("pp", "post-processing for one player, over the world's");
        SUMMARY.put("plight", "how one light looks to one player only");
        SUMMARY.put("export", "write the lights and scenes to a file or to your clipboard, or list and delete export files");
        SUMMARY.put("import", "read lights and scenes back from a file or a clipboard string");
        SUMMARY.put("editor", "open, close or lay out a player's editor, select lights in it, and undo or redo in it");
        SUMMARY.put("shadowquality", "a player's own shadow quality: off, fast, fancy, ultra or extreme");
        SUMMARY.put("glasstint", "a player's own global glass tint, 0 to 3");
        SUMMARY.put("visualiser", "a player's light wireframes and gizmo: on, off or toggle");
        SUMMARY.put("scenehud", "a player's scene HUD: on, off or toggle");
        SUMMARY.put("timeline", "a player's timeline window: open, close, toggle, or whether it is open");
        SUMMARY.put("rangerings", "a player's range rings on one light");
        SUMMARY.put("conevisualiser", "a player's cone wireframes on one light");
        SUMMARY.put("viewsolo", "show only one light on a player's own screen, or every light again");
        SUMMARY.put("gizmo", "a player's gizmo mode: translate, rotate or scale, or cycle it");
        SUMMARY.put("refreshgobos", "reload a player's gobo images from config/luminary/projectors");
        SUMMARY.put("patcher", "a player's shader pack patcher: open, close, refresh, patch a pack, or patch the selected pack");
        SUMMARY.put("gobodesigner", "a player's gobo designer: open, close, clear or fill the canvas, or save it onto a light");
        SUMMARY.put("mouse", "free a player's mouse for Luminary's windows, or give it back to the game");
        SUMMARY.put("shadowslots", "how many shadow slots a player's game has in use, and how many lights got none");
        SUMMARY.put("help", "this list, or every form of one subcommand");
    }

    /** Adds the {@code help} branch to {@code root}, which already needs permission level 2. */
    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("help")
                .executes(HelpCommands::list)
                .then(Commands.argument("command", StringArgumentType.greedyString())
                        .suggests(CommandSupport.suggest((ctx, builder) -> {
                            CommandNode<CommandSourceStack> lum = luminary(ctx);
                            if (lum != null) {
                                String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
                                for (CommandNode<CommandSourceStack> c : lum.getChildren()) {
                                    if (c.getName().startsWith(typed)) builder.suggest(c.getName());
                                }
                            }
                            return builder.buildFuture();
                        }))
                        .executes(HelpCommands::detail)));
    }

    private static CommandNode<CommandSourceStack> luminary(CommandContext<CommandSourceStack> ctx) {
        return dispatcher(ctx).getRoot().getChild("luminary");
    }

    /** The command tree this command was parsed against, as a dispatcher for its usage strings. */
    @SuppressWarnings("unchecked")
    private static CommandDispatcher<CommandSourceStack> dispatcher(CommandContext<CommandSourceStack> ctx) {
        return new CommandDispatcher<>((com.mojang.brigadier.tree.RootCommandNode<CommandSourceStack>) ctx.getRootNode());
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        CommandNode<CommandSourceStack> lum = luminary(ctx);
        if (lum == null) return 0;
        List<String> names = new ArrayList<>();
        for (String known : SUMMARY.keySet()) if (lum.getChild(known) != null) names.add(known);
        for (CommandNode<CommandSourceStack> c : lum.getChildren()) if (!names.contains(c.getName())) names.add(c.getName());
        List<String> out = new ArrayList<>();
        out.add("Luminary commands (operators only). /luminary help <command> lists every form of one:");
        int lines = 0;
        for (String name : names) {
            CommandNode<CommandSourceStack> node = lum.getChild(name);
            String text = SUMMARY.getOrDefault(name,
                    Plural.of(dispatcher(ctx).getAllUsage(node, ctx.getSource(), true).length, "form"));
            out.add("  /luminary " + name + " - " + text);
            lines++;
        }
        out.add("  /luminarypack request - ask for a shader pack the patcher can't patch yet (your own game only)");
        out.add("  /luminarypack patch - patch a shader pack on your own game: the selected one, or one by file name");
        out.add("  /luminarypack repatch - patch the selected pack again, offline, after another Luminary build patched it");
        CommandSupport.sendLines(ctx.getSource(), out);
        return lines;
    }

    private static int detail(CommandContext<CommandSourceStack> ctx) {
        // Words keep their case: a few names in the tree have capitals, such as fadeOrigin and newName.
        String path = StringArgumentType.getString(ctx, "command").trim();
        if (path.startsWith("/")) path = path.substring(1);
        if (path.toLowerCase(Locale.ROOT).startsWith("luminary ")) path = path.substring("luminary ".length()).trim();
        CommandNode<CommandSourceStack> node = luminary(ctx);
        StringBuilder walked = new StringBuilder("/luminary");
        for (String word : path.split("\\s+")) {
            if (word.isEmpty() || node == null) continue;
            CommandNode<CommandSourceStack> next = child(node, word);
            if (next == null) {
                ctx.getSource().sendFailure(Component.literal("No '" + word + "' under " + walked
                        + ". /luminary help lists the commands."));
                return 0;
            }
            node = next;
            walked.append(' ').append(next.getName());
        }
        if (node == null) return 0;
        String[] usages = dispatcher(ctx).getAllUsage(node, ctx.getSource(), true);
        String head = walked.toString();
        String first = path.split("\\s+")[0].toLowerCase(Locale.ROOT);
        String summary = SUMMARY.get(first);
        String intro = head + (summary != null && !path.contains(" ") ? " - " + summary : "")
                + ". <value> must be given, [value] can be left out:";
        List<String> out = new ArrayList<>();
        out.add(intro);
        if (node.getCommand() != null) out.add("  " + head);
        int lines = node.getCommand() != null ? 1 : 0;
        for (String usage : usages) {
            if (usage.isEmpty()) continue;   // the node itself, already printed above
            out.add("  " + head + " " + usage);
            lines++;
        }
        CommandSupport.sendLines(ctx.getSource(), out);
        return lines;
    }

    /** The child called {@code word}: spelt exactly, else ignoring case. Null for none. */
    private static CommandNode<CommandSourceStack> child(CommandNode<CommandSourceStack> node, String word) {
        CommandNode<CommandSourceStack> exact = node.getChild(word);
        if (exact != null) return exact;
        for (CommandNode<CommandSourceStack> c : node.getChildren()) {
            if (c.getName().equalsIgnoreCase(word)) return c;
        }
        return null;
    }
}
