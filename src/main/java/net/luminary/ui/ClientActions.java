package net.luminary.ui;

import net.luminary.LuminaryMod;
import net.luminary.LuminaryModClient;
import net.luminary.network.ClientNet;
import net.luminary.network.LuminaryProtocol;
import net.luminary.network.packets.ClientActionS2CPacket;
import net.luminary.network.packets.ClientSettingsC2SPacket;
import net.luminary.network.packets.ClipboardChunkS2CPacket;
import net.luminary.render.LuminaryGizmo;
import net.luminary.render.WireframeRenderer;
import net.luminary.render.shadow.ShadowQuality;
import net.luminary.render.shadow.ShadowSettings;
import net.luminary.util.Plural;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The client half of the commands that reach one player's own screen ({@code /luminary editor},
 * {@code shadowquality}, {@code visualiser} and the rest, see
 * {@code net.luminary.command.commands.ClientCommands}), and of clipboard exports.
 * <p>
 * The server sends an action ({@link ClientActionS2CPacket}); this applies it the way the matching
 * editor control or key does. The one exception is a shader pack patch the player didn't type
 * themselves: it comes with "ask:" in front and is only offered in chat, for the player to confirm
 * (see {@link #askToPatch}). In return this reports the player's own settings to the server
 * ({@link ClientSettingsC2SPacket}) once the server's protocol matched and whenever one changes, so a
 * command can say what they are. Everything here runs on the client thread.
 */
public final class ClientActions {

    private ClientActions() {}

    // The clipboard export being received: its transfer number and the pieces so far.
    private static int transfer = -1;
    private static byte[][] parts;
    private static int received;

    /** The settings last reported to this server, or null before the first report. */
    private static Map<String, String> lastSent;
    private static int ticks;

    /** A {@code /luminarypack patch} waiting for the next tick (see {@link #patchNextTick}): the pack's
     *  file name, null for the pack selected in the shader pack options, and whether it may replace an
     *  earlier patch. */
    private record PatchRequest(String pack, boolean replace) {}
    private static PatchRequest pendingPatch;
    /** A {@code /luminarypack repatch} waiting for the next tick (see {@link #repatchNextTick}), and the
     *  pack it names, null for the pack selected in the shader pack options. */
    private static boolean pendingRepatch;
    private static String pendingRepatchPack;

    /** The {@code /luminary editor select} requests waiting for tick(), each "only", "add", "all" or
     *  "none" with the light for the first two. They apply in the order they came, so a function's
     *  "none" then "add" steps all apply, in that order. */
    private record SelectRequest(String how, UUID id) {}
    private static final java.util.ArrayDeque<SelectRequest> pendingSelect = new java.util.ArrayDeque<>();
    /** The {@code /luminary mouse} requests waiting for the screen (the chat it was typed in) to close,
     *  in the order they came, and the ticks since a screen was last open. */
    private static final java.util.ArrayDeque<String> pendingMouse = new java.util.ArrayDeque<>();
    private static int ticksWithoutScreen;
    /** The most requests of each kind kept waiting; past it the oldest is dropped. */
    private static final int MAX_WAITING = 256;
    /** A {@code /luminary editor layout} the open editor isn't free to rebuild for yet: true for
     *  horizontal, null for none. The newest one replaces it. */
    private static Boolean pendingLayout;

    /** The prefix on a "patcher" value someone other than the player sent: see {@link #askToPatch}. */
    private static final String ASK = "ask:";

    /** Registers the two payload handlers; the client entry calls it once. */
    public static void register() {
        ClientNet.on(ClientActionS2CPacket.ID, packet -> {
            if (packet.action() != null) apply(packet.action(), packet.value());
        });
        ClientNet.on(ClipboardChunkS2CPacket.ID, ClientActions::onClipboardChunk);
    }

    /** Leaving a world: a half-received export is dropped and the next server gets a fresh report. */
    public static void reset() {
        transfer = -1;
        parts = null;
        received = 0;
        lastSent = null;
        pendingPatch = null;
        pendingRepatch = false;
        pendingRepatchPack = null;
        pendingSelect.clear();
        pendingMouse.clear();
        pendingLayout = null;
        ticksWithoutScreen = 0;
    }

    /** Every client tick in a world: runs a waiting {@code /luminarypack patch} or
     *  {@code /luminarypack repatch}, and sends the settings report when it changed (checked twice a
     *  second).
     *  <p>
     *  The patch runs at once, also when a [Patch] or [Patch again] clicked in chat left the chat open:
     *  it opens no window, so there is nothing that needs the mouse, and its result is a chat line. */
    public static void tick() {
        PatchRequest patch = pendingPatch;
        if (patch != null) {
            pendingPatch = null;
            LuminaryPanePatcher.patchPack(patch.pack(), patch.replace(), LuminaryModClient::chat);
        }
        if (pendingRepatch) {
            pendingRepatch = false;
            String pack = pendingRepatchPack;
            pendingRepatchPack = null;
            LuminaryPanePatcher.repatchInUse(pack, LuminaryModClient::chat);
        }
        // Selections apply in the order they came, up to the first the editor isn't free to take.
        while (!pendingSelect.isEmpty()) {
            SelectRequest select = pendingSelect.peekFirst();
            if (!LuminaryPaneEditor.selectFromCommand(select.how(), select.id())) break;
            pendingSelect.pollFirst();
        }
        applyLayout();
        // The mouse waits a tick past the screen closing, so the editor has put back the free mouse a
        // screen took first and this lands after it. Each request then applies in turn.
        ticksWithoutScreen = Minecraft.getInstance().screen != null ? 0 : ticksWithoutScreen + 1;
        while (!pendingMouse.isEmpty() && ticksWithoutScreen >= 2) {
            FreeMouseKey.command(pendingMouse.pollFirst());
        }
        if (!ClientNet.serverMatched()) return;
        if (lastSent != null && ++ticks % 10 != 0) return;
        Map<String, String> now = settings();
        if (now.equals(lastSent)) return;
        lastSent = now;
        ClientNet.toServer(new ClientSettingsC2SPacket(now));
    }

    /** The player's own settings as the commands name them. */
    static Map<String, String> settings() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("shadowquality", ShadowSettings.getQuality().name().toLowerCase(Locale.ROOT));
        m.put("layout", LuminaryPaneEditor.isHorizontal() ? "horizontal" : "vertical");
        m.put("glasstint", String.format(Locale.ROOT, "%.3f", ShadowSettings.getGlassTint()));
        m.put("visualiser", WireframeRenderer.isEnabled() ? "on" : "off");
        m.put("scenehud", LuminaryModClient.isSceneHudShown() ? "on" : "off");
        m.put("editor", LuminaryPaneEditor.isOpen() ? "open" : "closed");
        m.put("timeline", LuminaryPaneTimeline.isShown() ? "open" : "closed");
        UUID solo = LuminaryModClient.getSoloedId();
        m.put("viewsolo", solo == null ? "" : solo.toString());
        m.put("rangerings", ids(LuminaryModClient.rangeRingsView()));
        m.put("conevisualiser", ids(LuminaryModClient.coneVizView()));
        m.put("gizmo", LuminaryGizmo.getMode().name().toLowerCase(Locale.ROOT));
        UUID selected = LuminaryPaneEditor.selectedLightId();
        m.put("selected", selected == null ? "" : selected.toString());
        m.put("ticked", Integer.toString(LuminaryPaneEditor.tickedCount()));
        m.put("mouse", FreeMouseKey.isFree() ? "free" : "locked");
        shadowSlots(m);
        return m;
    }

    /** The Shadow tab's slot line as numbers, from the last shadow pick: per pool "in use/slots/left
     *  out", and the selected light's id when that pick left it without a slot. */
    private static void shadowSlots(Map<String, String> m) {
        int point = 0, spot = 0;
        for (net.luminary.light.LuminaryLight l : LuminaryModClient.getLights()) {
            if (net.luminary.render.shadow.ShadowManager.getPointSlot(l.getId()) != null) point++;
            if (net.luminary.render.shadow.ShadowManager.getSpotSlot(l.getId()) != null) spot++;
        }
        m.put("pointslots", point + "/" + net.luminary.render.shadow.ShadowManager.pointCap()
                + "/" + net.luminary.render.shadow.ShadowManager.pointLeftOut());
        m.put("spotslots", spot + "/" + net.luminary.render.shadow.ShadowManager.spotCap()
                + "/" + net.luminary.render.shadow.ShadowManager.spotLeftOut());
        UUID out = net.luminary.render.shadow.ShadowManager.selectedLeftOut();
        m.put("slotleftout", out == null ? "" : out.toString());
    }

    private static String ids(Collection<UUID> ids) {
        StringBuilder sb = new StringBuilder();
        for (UUID id : ids) {
            String next = (sb.length() == 0 ? "" : ",") + id;
            if (sb.length() + next.length() > LuminaryProtocol.MAX_SETTING_VALUE) break;
            sb.append(next);
        }
        return sb.toString();
    }

    /** Applies one action from the server as the editor control or key would. An unknown action or
     *  value is ignored, so a client on the same protocol from before that action or value was added
     *  does nothing with it. */
    static void apply(String action, String value) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        switch (action) {
            case "editor" -> {
                switch (value) {
                    case "open" -> LuminaryPaneEditor.open();
                    case "close" -> LuminaryPaneEditor.close();
                    case "toggle" -> LuminaryPaneEditor.toggle();
                    case "horizontal", "vertical" -> {
                        pendingLayout = null;   // this newer layout replaces one still waiting
                        LuminaryPaneEditor.setHorizontal(value.equals("horizontal"));
                        LuminaryPaneEditor.open();
                    }
                    case "undo" -> LuminaryPaneEditor.undo();
                    case "redo" -> LuminaryPaneEditor.redo();
                    // The layout alone, the editor left open or shut and the mouse where it was. On
                    // an open editor it waits in tick() until the editor is free to rebuild.
                    case "layout:horizontal", "layout:vertical" -> {
                        pendingLayout = value.equals("layout:horizontal");
                        applyLayout();
                    }
                    // A selection waits in tick() until the editor is free to take it.
                    case "selectall" -> select("all", null);
                    case "selectnone" -> select("none", null);
                    default -> {
                        if (value.startsWith("select:")) select("only", uuid(value.substring(7)));
                        else if (value.startsWith("selectadd:")) select("add", uuid(value.substring(10)));
                    }
                }
            }
            // The free-mouse key, once no screen is open (see tick()).
            case "mouse" -> {
                if (value.equals("free") || value.equals("lock") || value.equals("toggle")) {
                    if (pendingMouse.size() >= MAX_WAITING) pendingMouse.pollFirst();
                    pendingMouse.addLast(value);
                }
            }
            case "shadowquality" -> {
                for (ShadowQuality q : ShadowQuality.values()) {
                    if (q.name().equalsIgnoreCase(value)) ShadowSettings.setQuality(q);
                }
            }
            case "glasstint" -> {
                try {
                    float v = Float.parseFloat(value);
                    if (Float.isFinite(v)) {
                        ShadowSettings.setGlassTint(v);
                        ShadowSettings.persist();
                    }
                } catch (NumberFormatException ignored) {
                    // not a number: nothing to apply
                }
            }
            case "visualiser" -> {
                boolean on = value.equals("on");
                if (on != WireframeRenderer.isEnabled()) WireframeRenderer.toggle();
            }
            case "scenehud" -> LuminaryModClient.setSceneHudShown(value.equals("on"));
            case "timeline" -> {
                // As for the editor: open never closes, and on an open window it frees the mouse.
                boolean shown = LuminaryPaneTimeline.isShown();
                if (value.equals("close") || (value.equals("toggle") && shown)) LuminaryPaneTimeline.close();
                else if (value.equals("open")) LuminaryPaneTimeline.open();
                else if (value.equals("toggle")) LuminaryPaneTimeline.toggle();
            }
            case "rangerings", "conevisualiser" -> {
                int colon = value.lastIndexOf(':');
                UUID id = uuid(colon < 0 ? value : value.substring(0, colon));
                if (id == null) return;
                boolean on = colon >= 0 && value.substring(colon + 1).equals("on");
                if (action.equals("rangerings")) LuminaryModClient.setRangeRings(id, on);
                else LuminaryModClient.setConeViz(id, on);
            }
            case "viewsolo" -> {
                UUID id = value.isEmpty() ? null : uuid(value);
                if (id == null) LuminaryModClient.clearSolo();
                // A light this client doesn't hold, such as one in another dimension, is left alone:
                // soloing it would hide every light.
                else if (LuminaryModClient.getLight(id) != null) LuminaryModClient.setSoloed(id);
            }
            case "gizmo" -> {
                if (value.equals("cycle")) LuminaryGizmo.cycleMode();
                for (LuminaryGizmo.GizmoMode m : LuminaryGizmo.GizmoMode.values()) {
                    if (m.name().equalsIgnoreCase(value)) LuminaryGizmo.setMode(m);
                }
            }
            case "refreshgobos" -> LuminaryPaneEditor.refreshGobos();
            // A patch someone else asked for is never run here: the player confirms it in chat.
            case "patcher" -> {
                if (value.startsWith(ASK)) askToPatch(value.substring(ASK.length()));
                else patcher(value);
            }
            // The designer closes with the editor, so the editor opens first.
            case "gobodesigner" -> {
                if (value.equals("close") || (value.equals("toggle") && LuminaryPaneGobo.isShown())) {
                    LuminaryPaneGobo.close();
                } else {
                    LuminaryPaneEditor.open();
                    LuminaryPaneGobo.show();
                    if (value.equals("clear")) {
                        LuminaryPaneGobo.clearCanvas();
                    } else if (value.startsWith("fill:")) {
                        try {
                            LuminaryPaneGobo.fillCanvas(Integer.parseInt(value.substring(5), 16));
                        } catch (NumberFormatException ignored) {
                            // not RRGGBB: the canvas stays as it is
                        }
                    } else if (value.startsWith("save:")) {
                        String rest = value.substring(5);
                        int colon = rest.indexOf(':');
                        LuminaryPaneGobo.saveAs(colon < 0 ? rest : rest.substring(0, colon),
                                colon < 0 ? null : uuid(rest.substring(colon + 1)), colon >= 0);
                    }
                }
            }
            default -> LuminaryMod.LOGGER.debug("Luminary: unknown client action '{}'", action);
        }
        LuminaryPaneEditor.refreshGlobals();
    }

    /**
     * The "patcher" action for a value the player asked for themselves with their own {@code /luminary
     * patcher} command. "patchselected" patches the pack selected in the shader pack options with the
     * result in chat, as the Patch Shader Pack key does. Every other value but "close" opens the editor
     * and the patcher first, as both close together: "refresh" presses Refresh, and "patch:" or
     * "replace:" before a file name picks that pack and presses Patch, "replace:" replacing an earlier
     * patch without asking, with the result in the window. {@code /luminarypack patch} doesn't come
     * here: it patches with no window (see {@link #patchNextTick}).
     */
    static void patcher(String value) {
        if (value.equals("patchselected")) {
            LuminaryPanePatcher.patchSelectedPack(net.luminary.LuminaryModClient::chat);   // no editor
        } else if (value.equals("close") || (value.equals("toggle") && LuminaryPanePatcher.isShown())) {
            LuminaryPanePatcher.close();
        } else {
            LuminaryPaneEditor.open();
            LuminaryPanePatcher.show();
            if (value.equals("refresh")) LuminaryPanePatcher.refreshNow();
            else if (value.startsWith("patch:")) LuminaryPanePatcher.patchByName(value.substring(6), false);
            else if (value.startsWith("replace:")) LuminaryPanePatcher.patchByName(value.substring(8), true);
        }
    }

    /** {@code /luminarypack patch}: patches on the next client tick, through the Patch Shader Pack
     *  key's path (LuminaryPanePatcher.patchPack), which opens neither the editor nor the patcher and
     *  says how it went in chat. {@code pack}: the pack's file name, null for the pack selected in the
     *  shader pack options. {@code replace}: an earlier patch under the same name may be replaced. A
     *  second call before it runs replaces the first. */
    public static void patchNextTick(String pack, boolean replace) {
        pendingPatch = new PatchRequest(pack, replace);
    }

    /** {@code /luminarypack repatch}: patches the pack selected in the shader pack options again on the
     *  next client tick, with the patches Luminary already has and no online check (see
     *  LuminaryPanePatcher.repatchInUse). The result is a line in chat. */
    public static void repatchNextTick() {
        repatchNextTick(null);
    }

    /** {@code /luminarypack repatch <pack>}, as [Patch again] runs it: {@link #repatchNextTick()} for
     *  {@code pack} only while it is still the pack selected in the shader pack options; null for the
     *  pack selected, whatever it is. A second call before it runs replaces the first. */
    public static void repatchNextTick(String pack) {
        pendingRepatchPack = pack;
        pendingRepatch = true;
    }

    /**
     * A chat button: {@code label} in aqua, underlined, that runs {@code command} when clicked and shows
     * {@code hover} under the mouse. The click and hover events changed shape in 1.21.5, so every chat
     * line with a button builds it here.
     */
    public static net.minecraft.network.chat.MutableComponent commandButton(String label, String command, String hover) {
        return Component.literal(label)
                .withStyle(s -> s.withColor(0x55FFFF).withUnderlined(true)
//? if <1.21.5 {
                        .withClickEvent(new net.minecraft.network.chat.ClickEvent(
                                net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, command))
                        .withHoverEvent(new net.minecraft.network.chat.HoverEvent(
                                net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
//?} else {
                        /*.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand(command))
                        .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(Component.literal(hover))));
*///?}
    }

    /**
     * A patch requested by someone other than the player: a function, a command block, {@code execute
     * as} or another operator. Nothing is patched here. One chat line says what was asked, with a
     * [Patch] the player can click to run {@code /luminarypack patch} with the same pack, and names
     * that command so it can be typed instead. A value that isn't a patch request, or a pack name that
     * can't be a file name, is ignored.
     */
    private static void askToPatch(String value) {
        String command;
        String what;
        String hover;
        if (value.equals("patchselected")) {
            command = "/luminarypack patch";
            what = "your selected shader pack";
            hover = "Patches the shader pack selected in your shader pack options, on this computer only.";
        } else {
            boolean replace = value.startsWith("replace:");
            String pack = replace ? value.substring(8) : value.startsWith("patch:") ? value.substring(6) : null;
            if (pack == null || !net.luminary.patcher.ShaderPackPatcher.validPackFile(pack)) {
                LuminaryMod.LOGGER.debug("Luminary: patch request '{}' ignored", value);
                return;
            }
            command = "/luminarypack patch " + com.mojang.brigadier.arguments.StringArgumentType.escapeIfRequired(pack)
                    + (replace ? " replace" : "");
            what = "'" + pack + "'";
            hover = "Patches '" + pack + "' in your shaderpacks folder, on this computer only"
                    + (replace ? ", replacing an earlier patch of it." : ".");
        }
        net.minecraft.network.chat.MutableComponent line =
                Component.literal("Luminary: an operator asked to patch " + what + ". ");
        line.append(commandButton("[Patch]", command, hover)).append(Component.literal(" Click it, or type " + command
                + " to patch. Nothing changes until you do."));
        chat(Minecraft.getInstance(), line);
    }

    /** Queues a selection for tick(), after any already waiting; "only" and "add" with no readable
     *  light id are dropped. */
    private static void select(String how, UUID id) {
        if ((how.equals("only") || how.equals("add")) && id == null) return;
        if (pendingSelect.size() >= MAX_WAITING) pendingSelect.pollFirst();
        pendingSelect.addLast(new SelectRequest(how, id));
    }

    /** Applies a waiting {@code /luminary editor layout} once the editor is free to take it. */
    private static void applyLayout() {
        Boolean horizontal = pendingLayout;
        if (horizontal != null && LuminaryPaneEditor.layoutFromCommand(horizontal)) pendingLayout = null;
    }

    private static UUID uuid(String s) {
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Joins the pieces of one clipboard export and puts it on the clipboard once all have come. Only
     * a copy that worked is reported as copied; when the clipboard refuses it, the export is saved to
     * a file instead and the reply names it.
     */
    private static void onClipboardChunk(ClipboardChunkS2CPacket p) {
        if (p.data() == null) return;
        if (p.transfer() != transfer || parts == null || parts.length != p.count()) {
            transfer = p.transfer();
            parts = new byte[p.count()][];
            received = 0;
        }
        if (p.index() >= parts.length || parts[p.index()] != null) return;
        parts[p.index()] = p.data();
        received++;
        if (received < parts.length) return;
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (byte[] part : parts) joined.writeBytes(part);
        String text = joined.toString(StandardCharsets.UTF_8);
        String label = p.label();
        transfer = -1;
        parts = null;
        received = 0;
        Minecraft mc = Minecraft.getInstance();
        boolean light = label.startsWith("light");
        String size = String.format(Locale.ROOT, "%,d %s, %.1f KB", text.length(),
                Plural.word(text.length(), "character", "characters"), text.length() / 1024.0);
        if (copyToClipboard(mc, text)) {
            chat(mc, "Copied the " + label + " to your clipboard (" + size + "). "
                    + net.luminary.command.commands.ClipboardExport.afterCopyHint(light, text.length()));
        } else {
            saveInstead(mc, text, label, light, size);
        }
    }

    /** Puts {@code text} on the system clipboard. False when that failed, with the reason logged. */
    private static boolean copyToClipboard(Minecraft mc, String text) {
        try {
//? if >=26.3 {
            /*// 26.3's own setClipboard hands the text to SDL through LWJGL's stack, which holds 64 KiB,
            // so a bigger export would throw OutOfMemoryError and copy nothing. The text goes in a
            // buffer of its own instead, and SDL says whether it took it.
            java.nio.ByteBuffer utf8 = org.lwjgl.system.MemoryUtil.memUTF8(text, true);
            try {
                if (org.lwjgl.sdl.SDLClipboard.SDL_SetClipboardText(utf8)) return true;
                LuminaryMod.LOGGER.warn("The clipboard refused {}: {}", Plural.of(text.length(), "character"),
                        org.lwjgl.sdl.SDLError.SDL_GetError());
                return false;
            } finally {
                org.lwjgl.system.MemoryUtil.memFree(utf8);
            }
*///?} else {
            mc.keyboardHandler.setClipboard(text);
            return true;
//?}
        } catch (RuntimeException | OutOfMemoryError e) {
            LuminaryMod.LOGGER.warn("Couldn't put {} on the clipboard", Plural.of(text.length(), "character"), e);
            return false;
        }
    }

    /**
     * The clipboard refused an export: saves it as an export file and names the file. In single
     * player that is the world's own exports folder, so it imports straight back; on a server it is
     * this computer's {@code luminary/exports} folder, as the client can't write the server's.
     */
    private static void saveInstead(Minecraft mc, String base64, String label, boolean light, String size) {
        String name = net.luminary.command.commands.ClipboardExport.fileName();
        net.minecraft.server.MinecraftServer local = mc.getSingleplayerServer();
        java.nio.file.Path dir = local != null ? net.luminary.io.ImportExportManager.exportsDir(local)
                : net.luminary.util.Env.gameDir().resolve("luminary").resolve("exports");
        String why = "Your clipboard couldn't take the " + label + " (" + size + ")";
        if (!net.luminary.io.ImportExportManager.writeClipboardString(dir, name, base64)) {
            chat(mc, why + ", and it couldn't be saved to a file either. Use "
                    + (light ? "/luminary light export <light> <file>" : "/luminary export <file>") + " instead.");
            return;
        }
        String importIt = "/luminary import " + name + (light ? " or /luminary light importlight " + name : "");
        if (local != null) {
            chat(mc, why + ", so it was saved to world/luminary/exports/" + name + ".json instead. Read it back with "
                    + importIt + ".");
        } else {
            chat(mc, why + ", so it was saved on this computer to " + dir.resolve(name + ".json").toAbsolutePath()
                    + " instead. To read it back, put that file in the server's world/luminary/exports folder and run "
                    + importIt + ".");
        }
    }

    private static void chat(Minecraft mc, String msg) {
        chat(mc, Component.literal(msg));
    }

    /** One line in this player's own chat. Does nothing with no player. */
    private static void chat(Minecraft mc, Component line) {
        if (mc.player == null) return;
//? if <26.1 {
        mc.player.displayClientMessage(line, false);
//?} else {
        /*mc.player.sendSystemMessage(line);
*///?}
    }
}
