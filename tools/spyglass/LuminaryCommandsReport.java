import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.brigadier.tree.RootCommandNode;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;

/**
 * Writes Luminary's /luminary and /luminarypack command trees in the format of Minecraft's own
 * reports/commands.json, so Spyglass can merge them into its vanilla command tree and lint
 * datapack functions that use them.
 *
 * It runs against Luminary's built classes and the Mojang-mapped Minecraft jar without starting
 * the game: it builds a command dispatcher, calls Luminary's command registration, and writes
 * the tree. Argument types are written from their own classes, so no game bootstrap is needed.
 *
 * Arguments: the output file, then optionally --server-only, which leaves out /luminarypack (it
 * runs on the client, so a function can't use it). The classpath is a version's dev run classpath
 * plus this class; run.sh in this folder finds it and runs this from the repository root.
 */
public final class LuminaryCommandsReport {

    private LuminaryCommandsReport() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("usage: LuminaryCommandsReport <out.json> [--server-only]");
            System.exit(2);
        }
        Path out = Path.of(args[0]);
        boolean serverOnly = args.length > 1 && args[1].equals("--server-only");

        CommandDispatcher<Object> dispatcher = new CommandDispatcher<>();
        // registerTo takes a CommandDispatcher<CommandSourceStack>; the source type only matters
        // when a command runs, so a dispatcher of anything builds the same tree.
        Class.forName("net.luminary.command.LuminaryCommand")
                .getMethod("registerTo", CommandDispatcher.class).invoke(null, dispatcher);
        if (!serverOnly) {
            Class.forName("net.luminary.patcher.PackRequestCommand")
                    .getMethod("register", CommandDispatcher.class).invoke(null, dispatcher);
        }

        JsonObject root = node(dispatcher, dispatcher.getRoot());
        String json = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root) + "\n";
        if (out.getParent() != null) Files.createDirectories(out.getParent());
        Files.writeString(out, json, StandardCharsets.UTF_8);

        int[] counts = new int[2];
        count(dispatcher.getRoot(), counts);
        System.out.println("Wrote " + out.toAbsolutePath() + ": " + counts[0] + " nodes, "
                + counts[1] + " runnable commands, roots " + root.getAsJsonObject("children").keySet());
    }

    /**
     * True for a word that a sibling word spells the same apart from case, when the sibling is the
     * lowercase one: light fadeOrigin beside light fadeorigin. The game takes both, but two keys that
     * differ only by case are refused by JSON readers that ignore case, so the file keeps the lowercase
     * word every command uses and leaves the older spelling out. Two such words with neither in
     * lowercase stop the run, as there is no rule to pick one.
     */
    private static boolean caseTwin(CommandNode<Object> parent, CommandNode<Object> child) {
        if (!(child instanceof LiteralCommandNode)) return false;
        String lower = child.getName().toLowerCase(java.util.Locale.ROOT);
        boolean twin = false, lowerThere = false;
        for (CommandNode<Object> other : parent.getChildren()) {
            if (other == child || !(other instanceof LiteralCommandNode)) continue;
            if (other.getName().equalsIgnoreCase(child.getName())) {
                twin = true;
                if (other.getName().equals(lower)) lowerThere = true;
            }
        }
        if (twin && !lowerThere && !child.getName().equals(lower)) {
            throw new IllegalStateException("Words differing only by case, none in lowercase, beside '" + child.getName() + "'");
        }
        return twin && lowerThere;
    }

    /** One node as ArgumentUtils.serializeNodeToJson writes it: type, parser, properties, children, executable, redirect. */
    private static JsonObject node(CommandDispatcher<Object> dispatcher, CommandNode<Object> node) {
        JsonObject json = new JsonObject();
        if (node instanceof RootCommandNode) {
            json.addProperty("type", "root");
        } else if (node instanceof LiteralCommandNode) {
            json.addProperty("type", "literal");
        } else if (node instanceof ArgumentCommandNode<Object, ?> arg) {
            json.addProperty("type", "argument");
            parser(json, arg.getType(), arg.getName());
        } else {
            throw new IllegalStateException("Unknown command node " + node.getClass().getName() + " (" + node.getName() + ")");
        }
        JsonObject children = new JsonObject();
        for (CommandNode<Object> child : node.getChildren()) {
            if (caseTwin(node, child)) {
                System.out.println("Left out '" + child.getName() + "', an older spelling of '"
                        + child.getName().toLowerCase(java.util.Locale.ROOT) + "' that differs only by case");
                continue;
            }
            children.add(child.getName(), node(dispatcher, child));
        }
        if (children.size() > 0) json.add("children", children);
        if (node.getCommand() != null) json.addProperty("executable", true);
        if (node.getRedirect() != null) {
            Collection<String> path = dispatcher.getPath(node.getRedirect());
            if (!path.isEmpty()) {
                JsonArray redirect = new JsonArray();
                path.forEach(redirect::add);
                json.add("redirect", redirect);
            }
        }
        return json;
    }

    /** The argument's registry id and properties, as each vanilla ArgumentTypeInfo writes them. */
    private static void parser(JsonObject json, ArgumentType<?> type, String argName) {
        JsonObject props = new JsonObject();
        String id;
        if (type instanceof BoolArgumentType) {
            id = "brigadier:bool";
        } else if (type instanceof FloatArgumentType f) {
            id = "brigadier:float";
            if (f.getMinimum() != -Float.MAX_VALUE) props.addProperty("min", f.getMinimum());
            if (f.getMaximum() != Float.MAX_VALUE) props.addProperty("max", f.getMaximum());
        } else if (type instanceof DoubleArgumentType d) {
            id = "brigadier:double";
            if (d.getMinimum() != -Double.MAX_VALUE) props.addProperty("min", d.getMinimum());
            if (d.getMaximum() != Double.MAX_VALUE) props.addProperty("max", d.getMaximum());
        } else if (type instanceof IntegerArgumentType i) {
            id = "brigadier:integer";
            if (i.getMinimum() != Integer.MIN_VALUE) props.addProperty("min", i.getMinimum());
            if (i.getMaximum() != Integer.MAX_VALUE) props.addProperty("max", i.getMaximum());
        } else if (type instanceof LongArgumentType l) {
            id = "brigadier:long";
            if (l.getMinimum() != Long.MIN_VALUE) props.addProperty("min", l.getMinimum());
            if (l.getMaximum() != Long.MAX_VALUE) props.addProperty("max", l.getMaximum());
        } else if (type instanceof StringArgumentType s) {
            id = "brigadier:string";
            props.addProperty("type", switch (s.getType()) {
                case SINGLE_WORD -> "word";
                case QUOTABLE_PHRASE -> "phrase";
                case GREEDY_PHRASE -> "greedy";
            });
        } else {
            id = minecraftParser(type, props, argName);
        }
        json.addProperty("parser", id);
        if (props.size() > 0) json.add("properties", props);
    }

    /** Vanilla argument types Luminary uses, by class name, so this compiles against brigadier alone. */
    private static final Map<String, String> MINECRAFT_PARSERS = Map.of(
            "net.minecraft.commands.arguments.EntityArgument", "minecraft:entity",
            "net.minecraft.commands.arguments.GameProfileArgument", "minecraft:game_profile",
            "net.minecraft.commands.arguments.DimensionArgument", "minecraft:dimension",
            "net.minecraft.commands.arguments.coordinates.Vec3Argument", "minecraft:vec3",
            "net.minecraft.commands.arguments.coordinates.Vec2Argument", "minecraft:vec2",
            "net.minecraft.commands.arguments.coordinates.BlockPosArgument", "minecraft:block_pos",
            "net.minecraft.commands.arguments.coordinates.RotationArgument", "minecraft:rotation");

    private static String minecraftParser(ArgumentType<?> type, JsonObject props, String argName) {
        String cls = type.getClass().getName();
        String id = MINECRAFT_PARSERS.get(cls);
        if (id == null) {
            throw new IllegalStateException("No parser id known for argument '" + argName + "' of type " + cls
                    + ". Add it to MINECRAFT_PARSERS with the properties its ArgumentTypeInfo writes.");
        }
        if (id.equals("minecraft:entity")) {
            // EntityArgument.Info writes amount, then type.
            props.addProperty("amount", flag(type, "single") ? "single" : "multiple");
            props.addProperty("type", flag(type, "playersOnly") ? "players" : "entities");
        }
        return id;
    }

    private static boolean flag(Object owner, String field) {
        try {
            Field f = owner.getClass().getDeclaredField(field);
            f.setAccessible(true);
            return f.getBoolean(owner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Can't read " + owner.getClass().getName() + "." + field
                    + "; run this against the Mojang-mapped (dev) Minecraft jar.", e);
        }
    }

    private static void count(CommandNode<Object> node, int[] counts) {
        counts[0]++;
        if (node.getCommand() != null) counts[1]++;
        for (CommandNode<Object> child : node.getChildren()) if (!caseTwin(node, child)) count(child, counts);
    }
}
