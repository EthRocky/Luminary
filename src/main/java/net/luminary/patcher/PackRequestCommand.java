package net.luminary.patcher;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * The client command /luminarypack. It runs on the player's own game, so any player can use it and
 * the server is never involved. It has its own root because a client command under /luminary would
 * stop the server's /luminary commands from reaching the server.
 * <ul>
 *   <li>/luminarypack request "pack name" [version] [note...]: the same shader pack request the
 *       patcher window sends (see {@link PackRequests}). Use quotes around a name with spaces. ""
 *       or - for the version means not known.</li>
 *   <li>/luminarypack patch: patches the pack selected in the shader pack options, as the Patch
 *       Shader Pack key does. With shaders off it patches nothing and says to turn them on and pick a
 *       pack first.</li>
 *   <li>/luminarypack patch pack file [replace]: patches that pack from the shaderpacks folder. The
 *       name is the rest of the line, quoted or not, read by ShaderPackPatcher.parsePackArg. Without
 *       replace, a patch of it already there is left alone and chat says to add replace.</li>
 *   <li>/luminarypack repatch [pack]: patches the pack selected in the shader pack options again with
 *       the patches Luminary already has, and never checks online. With a pack named, only while that
 *       pack is still the one selected. The [Patch again] in the chat line about a pack another
 *       Luminary build patched runs it with that pack's name.</li>
 *   <li>/luminarypack autorepatch [on|off]: says or sets whether a pack in use that an older Luminary
 *       patched is patched again by itself (see LuminaryConfig.autoRepatch).</li>
 * </ul>
 * Both patch forms go through the key's path: the online patch list is fetched first, once a
 * session, every outcome is one line in chat (a refusal ends as the patcher's does, "request it in
 * the patcher."), and neither opens the editor or the patcher window. A patch an operator asks for
 * through the server is offered in chat with a [Patch] that runs one of these two, so the player
 * confirms it.
 */
public final class PackRequestCommand {

    private static List<String> knownNames = List.of();
    private static int namesGeneration = -1;

    /** The command's own words, for the examples in its lines. */
    private static final String PATCH_COMMAND = "/luminarypack patch";

    private PackRequestCommand() {}

    /** Registers /luminarypack. Generic over the source type, so Fabric's and NeoForge's client
     *  dispatchers both take it. The pack for {@code patch} is the rest of the line, so a name with
     *  spaces or brackets needs no quotes, and "replace" is read off its end (a greedy argument can have
     *  nothing after it in the tree). */
    public static <S> void register(CommandDispatcher<S> dispatcher) {
        dispatcher.register(LiteralArgumentBuilder.<S>literal("luminarypack")
                .executes(c -> usage())
                .then(LiteralArgumentBuilder.<S>literal("patch")
                        .executes(c -> patchSelected())
                        .then(RequiredArgumentBuilder.<S, String>argument("pack", StringArgumentType.greedyString())
                                .suggests(PackRequestCommand.<S>packFiles())
                                .executes(PackRequestCommand::patch)))
                .then(LiteralArgumentBuilder.<S>literal("repatch")
                        .executes(c -> repatch())
                        .then(RequiredArgumentBuilder.<S, String>argument("pack", StringArgumentType.greedyString())
                                .executes(PackRequestCommand::repatchNamed)))
                .then(LiteralArgumentBuilder.<S>literal("autorepatch")
                        .executes(c -> autoRepatch())
                        .then(LiteralArgumentBuilder.<S>literal("on").executes(c -> setAutoRepatch(true)))
                        .then(LiteralArgumentBuilder.<S>literal("off").executes(c -> setAutoRepatch(false))))
                .then(LiteralArgumentBuilder.<S>literal("request")
                        .executes(c -> requestUsage())
                        .then(RequiredArgumentBuilder.<S, String>argument("pack", StringArgumentType.string())
                                .suggests(PackRequestCommand.<S>knownPacks())
                                .executes(c -> run(c, false, false))
                                .then(RequiredArgumentBuilder.<S, String>argument("version", StringArgumentType.string())
                                        .executes(c -> run(c, true, false))
                                        .then(RequiredArgumentBuilder.<S, String>argument("note", StringArgumentType.greedyString())
                                                .executes(c -> run(c, true, true)))))));
    }

    /** The suggestions for {@code patch <pack>}: the packs in the shaderpacks folder. */
    private static <S> SuggestionProvider<S> packFiles() {
//? if neoforge && >=26.4 {
        /*return clientSuggestion(PackRequestCommand::suggestDownloads);
*///?} elif neoforge && >=1.21.6 {
        /*return NamedSuggestions.cast(NamedSuggestions.PACK_FILES);
*///?} else {
        return PackRequestCommand::suggestDownloads;
//?}
    }

    /** The suggestions for {@code request <pack>}: the packs the patch list knows. */
    private static <S> SuggestionProvider<S> knownPacks() {
//? if neoforge && >=26.4 {
        /*return clientSuggestion(PackRequestCommand::suggestPacks);
*///?} elif neoforge && >=1.21.6 {
        /*return NamedSuggestions.cast(NamedSuggestions.KNOWN_PACKS);
*///?} else {
        return PackRequestCommand::suggestPacks;
//?}
    }

//? if neoforge && >=26.4 {
    /*private static <S> SuggestionProvider<S> clientSuggestion(
            java.util.function.BiFunction<CommandContext<?>, SuggestionsBuilder, CompletableFuture<Suggestions>> fn) {
        return new ClientSuggestion(fn).toBrigadier();
    }

    private static final class ClientSuggestion implements net.minecraft.commands.suggestions.SerializableCustomSuggestion {
        private final java.util.function.BiFunction<CommandContext<?>, SuggestionsBuilder, CompletableFuture<Suggestions>> fn;
        private final net.minecraft.commands.suggestions.SerializableCustomSuggestion.Type<ClientSuggestion> type;

        ClientSuggestion(java.util.function.BiFunction<CommandContext<?>, SuggestionsBuilder, CompletableFuture<Suggestions>> fn) {
            this.fn = fn;
            this.type = net.minecraft.commands.suggestions.SerializableCustomSuggestion.singletonType(this);
        }

        @Override
        public CompletableFuture<Suggestions> generate(
                CommandContext<? extends net.minecraft.commands.suggestions.SuggestionContext> ctx,
                SuggestionsBuilder builder) {
            return fn.apply(ctx, builder);
        }

        @Override
        public net.minecraft.commands.suggestions.SerializableCustomSuggestion.Type<ClientSuggestion> type() {
            return type;
        }
    }
*///?}

//? if neoforge && >=1.21.6 && <26.4 {
    /*/^* The two suggestion lists as providers registered with the game by name, on NeoForge from 1.21.6.
     *  Some NeoForge builds, 21.6.20-beta, 21.7.25-beta and 21.9.16-beta among them, decide whether a
     *  client command's suggestions come from the server by looking its provider up by name and
     *  comparing the result with the game's ask-server provider. The game's table holds that provider
     *  bare while the field holds it wrapped, so the test never matches, and every client command
     *  argument with its own suggestions asked the server instead. The server has no /luminarypack, so
     *  no pack names came back. Before 1.21.6 NeoForge went through the game's safelySwap, which
     *  returned the field itself. Every NeoForge build hands a provider registered by name to the client
     *  command as it is, so the names come from this game, as on Fabric. A name can be registered only
     *  once, so this class holds them for the whole game. ^/
    private static final class NamedSuggestions {
        static final SuggestionProvider<net.minecraft.commands.SharedSuggestionProvider> PACK_FILES =
                net.minecraft.commands.synchronization.SuggestionProviders.register(
                        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("luminary", "shader_pack_files"),
                        PackRequestCommand::suggestDownloads);
        static final SuggestionProvider<net.minecraft.commands.SharedSuggestionProvider> KNOWN_PACKS =
                net.minecraft.commands.synchronization.SuggestionProviders.register(
                        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("luminary", "known_shader_packs"),
                        PackRequestCommand::suggestPacks);

        private NamedSuggestions() {}

        /^* The client dispatcher's source type is only known to the caller; the providers ignore it. ^/
        @SuppressWarnings("unchecked")
        static <S> SuggestionProvider<S> cast(SuggestionProvider<?> provider) {
            return (SuggestionProvider<S>) provider;
        }
    }
*///?}

    private static int usage() {
        // Says that shaders must be on, as the patch with no pack refuses while they are off.
        tell("Usage: /luminarypack patch [pack file [replace]]. Patches a shader pack on this computer, with "
                + "the result in chat: with no pack, the one selected in your shader pack options while shaders are on, "
                + "as the Patch Shader Pack key does; with one, that pack from your shaderpacks folder, its name typed "
                + "as it is, quotes optional. Add replace to patch over an earlier patch of it.");
        tell("Usage: /luminarypack repatch [pack]. Patches the selected pack again from its download with the patches "
                + "Luminary already has, without going online, as [Patch again] does. With a pack named, only while it "
                + "is still the selected pack.");
        tell("Usage: /luminarypack autorepatch [on|off]. Whether a pack in use that an older Luminary patched is "
                + "patched again by itself, once a session, from its download beside it. It is "
                + (net.luminary.config.LuminaryConfig.autoRepatch() ? "on" : "off") + ".");
        return requestUsage();
    }

    private static int requestUsage() {
        tell("Usage: /luminarypack request \"pack name\" [version] [note]. Use \"\" or - for an unknown "
                + "version. Asks for a shader pack to be supported by Luminary's patcher. Sends what you type, plus "
                + "your Luminary and Minecraft versions and your loader's name, to " + PackRequests.ISSUES_PAGE + ".");
        return 1;
    }

    /** {@code /luminarypack patch}: the Patch Shader Pack key, with the result in chat. */
    private static int patchSelected() {
        net.luminary.ui.ClientActions.patchNextTick(null, true);
        return 1;
    }

    /** {@code /luminarypack patch pack file [replace]}: patches that pack on this game alone, as the key
     *  does, with the result in chat and no window opened. The rest of the line is read by
     *  ShaderPackPatcher.parsePackArg, which looks in the shaderpacks folder first, so a pack whose own
     *  name ends in " replace" is still found. Without {@code replace} a patch of it already there is
     *  left alone. */
    private static <S> int patch(CommandContext<S> c) {
        java.nio.file.Path dir = ShaderPackPatcher.shaderpacksDir();
        ShaderPackPatcher.PackArg arg = ShaderPackPatcher.parsePackArg(StringArgumentType.getString(c, "pack"),
                name -> ShaderPackPatcher.inFolder(name, dir), PATCH_COMMAND);
        if (!arg.ok()) {
            net.luminary.LuminaryModClient.chat(arg.error());
            return 0;
        }
        net.luminary.ui.ClientActions.patchNextTick(arg.name(), arg.replace());
        return 1;
    }

    /** {@code /luminarypack repatch}: the selected pack patched again on the next tick, with the
     *  patches Luminary already has and no online check. The result is a line in chat. */
    private static int repatch() {
        net.luminary.ui.ClientActions.repatchNextTick();
        return 1;
    }

    /** {@code /luminarypack repatch <pack>}, which [Patch again] runs: the same for the pack it names,
     *  read by ShaderPackPatcher.repatchName, only while that pack is still the one selected in the
     *  shader pack options (see LuminaryPanePatcher.repatchInUse). */
    private static <S> int repatchNamed(CommandContext<S> c) {
        String pack = ShaderPackPatcher.repatchName(StringArgumentType.getString(c, "pack"));
        if (pack == null) {
            net.luminary.LuminaryModClient.chat("Give the pack's name as the line with [Patch again] shows it, "
                    + "or nothing for the pack selected in your shader pack options.");
            return 0;
        }
        net.luminary.ui.ClientActions.repatchNextTick(pack);
        return 1;
    }

    /** {@code /luminarypack autorepatch}: says whether the automatic repatch is on. Returns 1 for on. */
    private static int autoRepatch() {
        boolean on = net.luminary.config.LuminaryConfig.autoRepatch();
        tell("Luminary: patching a pack again by itself, when an older Luminary patched the pack in use, is "
                + (on ? "on" : "off") + ". Change it with /luminarypack autorepatch " + (on ? "off" : "on") + ".");
        return on ? 1 : 0;
    }

    /** {@code /luminarypack autorepatch on|off}: turns the automatic repatch on or off for this game folder. */
    private static int setAutoRepatch(boolean on) {
        boolean saved = net.luminary.config.LuminaryConfig.setAutoRepatch(on);
        tell("Luminary: patching a pack again by itself is now " + (on ? "on" : "off") + "."
                + (saved ? "" : " config/luminary-patcher.json couldn't be written, so this lasts until the game closes."));
        return 1;
    }

    /** {@link ShaderPackPatcher#validPackFile}, which lives there so the server's command can share it. */
    public static boolean validPackFile(String pack) {
        return ShaderPackPatcher.validPackFile(pack);
    }

    /** The packs in the shaderpacks folder that can be patched, by file name, then "replace" after a
     *  whole name. Only names are read. */
    private static CompletableFuture<Suggestions> suggestDownloads(CommandContext<?> c, SuggestionsBuilder b) {
        List<String> names = new ArrayList<>();
        for (java.nio.file.Path p : ShaderPackPatcher.downloads()) names.add(p.getFileName().toString());
        for (String s : ShaderPackPatcher.packSuggestions(b.getRemaining(), names)) b.suggest(s);
        return b.buildFuture();
    }

    private static <S> int run(CommandContext<S> c, boolean hasVersion, boolean hasNote) {
        String pack = StringArgumentType.getString(c, "pack");
        String version = hasVersion ? StringArgumentType.getString(c, "version") : "";
        String note = hasNote ? StringArgumentType.getString(c, "note") : "";
        PackRequests.Request r = new PackRequests.Request(pack, version, note, "command",
                PackRequests.knownPackId(pack), "", "", "");
        String problem = PackRequests.problem(r);
        if (problem != null) {
            tell(problem);
            return 0;
        }
        tell("Sending your request for " + PackRequests.clean(pack) + " to ethrocky.net...");
        PackRequests.send(r).thenAccept(o -> Minecraft.getInstance().execute(() ->
                tell(o.ok() ? o.message() + " " + o.url() : o.message())));
        return 1;
    }

    private static CompletableFuture<Suggestions> suggestPacks(CommandContext<?> c, SuggestionsBuilder b) {
        // A quote the player has opened is ignored when matching names.
        String typed = b.getRemaining().toLowerCase(Locale.ROOT).replace("\"", "");
        for (String name : packNames()) {
            if (name.toLowerCase(Locale.ROOT).startsWith(typed)) b.suggest(StringArgumentType.escapeIfRequired(name));
        }
        return b.buildFuture();
    }

    /** The known packs' names, worked out again only when the patch list in use changes, so typing
     *  doesn't go through the patch lists on every key. The generation is read first, so a list that
     *  arrives meanwhile is picked up on the next key. */
    private static synchronized List<String> packNames() {
        int generation = RemotePatchList.generation();
        if (generation != namesGeneration) {
            List<String> names = new ArrayList<>();
            for (PatchCatalog.Pack p : PatchCatalog.current()) names.add(p.name());
            knownNames = List.copyOf(names);
            namesGeneration = generation;
        }
        return knownNames;
    }

    /** Shows a line in this player's chat. Client thread only; does nothing without a player. */
    static void tell(String msg) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return;
//? if <26.1 {
        client.player.displayClientMessage(Component.literal(msg), false);
//?} else {
        /*client.player.sendSystemMessage(Component.literal(msg));
*///?}
    }
}
