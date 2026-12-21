package net.luminary;

//? if fabric {
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
//?}
//? if fabric && <26.1 {
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
//?} else if fabric {

/*import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
*///?}
import net.luminary.config.LuminaryConfig;
import net.luminary.light.LuminaryLight;
import net.luminary.network.packets.AddLightS2CPacket;
import net.luminary.network.packets.RemoveLightS2CPacket;
import net.luminary.network.packets.SyncLightsS2CPacket;
import net.luminary.network.packets.SyncScenesS2CPacket;
import net.luminary.network.packets.SetAmbientC2SPacket;
import net.luminary.network.packets.SetPostProcessC2SPacket;
import net.luminary.network.packets.SyncAmbientS2CPacket;
import net.luminary.network.packets.SyncBlendOverridesS2CPacket;
import net.luminary.network.packets.SyncPostProcessS2CPacket;
import net.luminary.network.packets.SyncPlayerPostProcessS2CPacket;
import net.luminary.network.packets.SyncPlayerLightsS2CPacket;
import net.luminary.network.packets.SyncGroupDataS2CPacket;
import net.luminary.network.packets.SyncPresetsS2CPacket;
import net.luminary.network.packets.SyncSoloLightS2CPacket;
import net.luminary.preset.LightPreset;
import net.luminary.render.PostProcessUploader;
import net.luminary.network.packets.UpdateLightAnimationC2SPacket;
import net.luminary.network.packets.UpdateLightS2CPacket;
import net.luminary.scene.LuminaryScene;
import net.luminary.render.LuminaryGizmo;
import net.luminary.render.SsboUploader;
import net.luminary.render.WireframeRenderer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Luminary's client side. On Fabric it is the client initialiser; on NeoForge
 * {@code LuminaryNeoForgeClient} calls the same static methods. It keeps this client's copy of what
 * the server syncs (lights, scenes, presets, group tints, parents and exclusive sets, ambient,
 * post-processing, the soloed light, blend weights and this player's light overrides), along with
 * view toggles that never leave this client. It registers the packet handlers, key binds and frame
 * hooks that upload the lights each frame while the shader pack in use reads them, and draws the HUD. The state belongs to
 * the render thread and is cleared whenever the player leaves or joins a world or server.
 */
public class LuminaryModClient
//? if fabric {
        implements ClientModInitializer
//?}
{

    private static final Map<UUID, LuminaryLight>  CLIENT_LIGHTS   = new LinkedHashMap<>();
    private static final Map<UUID, LuminaryScene>  CLIENT_SCENES   = new LinkedHashMap<>();
    private static final Map<String, LightPreset>  CLIENT_PRESETS  = new LinkedHashMap<>();
    private static UUID previewSceneId = null;
    private static final Map<String, float[]>     GROUP_TINTS     = new java.util.HashMap<>();
    private static final Map<String, String>      GROUP_PARENTS   = new java.util.HashMap<>();
    private static final Map<String, java.util.Set<String>> GROUP_XSETS = new java.util.LinkedHashMap<>();
    // Ownership-independent keybinds (created on first tick, after LuminaryConfig.register()).
    private static net.luminary.config.RobustKeybind visualiserBind;
    private static net.luminary.config.RobustKeybind editorBind;
    private static net.luminary.config.RobustKeybind animationBind;
    private static net.luminary.config.RobustKeybind sceneHudBind;
    private static net.luminary.config.RobustKeybind patchBind;
    // The scene HUD key toggles the panel, so it can be read without holding a key down.
    private static boolean sceneHudShown = false;

    private static UUID soloedLightId = null;
    /** The solo was set on this client (the editor's Solo box or viewsolo), not by the server. Such a
     *  solo ends when its light is removed, or every light would stay hidden with nothing to say why. */
    private static boolean soloLocal = false;
    private static final Map<UUID, Float> blendWeights = new HashMap<>();
    private static final Set<UUID> rangeRingsOn = new HashSet<>();
    private static final Set<UUID> coneVizOn    = new HashSet<>();
    private static float ambientOverride  = 0f;
    private static float ppExposureBias   = 0f;
    private static float ppSaturation     = 1f;
    private static float ppContrast       = 1f;
    private static float ppBloom          = 1f;

    /** The light selected in the editor, or null for none. */
    public static UUID getSelectedId() { return net.luminary.ui.LuminaryPaneEditor.selectedLightId(); }
    /** The one light this client shows, set here or by the server; null for no solo. */
    public static UUID getSoloedId() { return soloedLightId; }
    /**
     * Solos a light on this client only, in place of any solo already on; null ends the solo. A solo
     * set here ends when its light is removed.
     */
    public static void setSoloed(UUID id) { soloedLightId = id; soloLocal = id != null; }
    /** Ends the solo on this client, whichever side set it. The server's own solo does not change. */
    public static void clearSolo() { soloedLightId = null; soloLocal = false; }

    /** Ends this client's own solo when its light is no longer here. The server's solo is left alone. */
    private static void dropLocalSoloIfGone() {
        if (soloLocal && soloedLightId != null && !CLIENT_LIGHTS.containsKey(soloedLightId)) clearSolo();
    }
    /** The light's brightness multiplier in the scene blend, or null when no blend covers it. */
    public static Float getBlendWeight(UUID id) { return blendWeights.get(id); }
    /** Replaces every scene blend weight on this client; the map (by light id) is copied. */
    public static void setBlendWeights(Map<UUID, Float> weights) { blendWeights.clear(); blendWeights.putAll(weights); }
    /** Drops every scene blend weight on this client, as when the server ends a blend. */
    public static void clearBlendWeights() { blendWeights.clear(); }
    /** Whether range rings are on; the gizmo draws them on the selected light unless it is directional. */
    public static boolean isRangeRingsOn(UUID id) { return rangeRingsOn.contains(id); }
    /** Turns a light's range rings on or off, on this client only. Not saved. */
    public static void setRangeRings(UUID id, boolean on) { if (on) rangeRingsOn.add(id); else rangeRingsOn.remove(id); }
    /** Whether the cone visualiser is on; the gizmo draws it on the selected light if it is directional. */
    public static boolean isConeVizOn(UUID id) { return coneVizOn.contains(id); }
    /** Light ids with range rings or the cone visualiser on, for the client settings report. */
    public static Set<UUID> rangeRingsView() { return java.util.Collections.unmodifiableSet(rangeRingsOn); }
    /** Read-only live view of the light ids with the cone visualiser on. */
    public static Set<UUID> coneVizView() { return java.util.Collections.unmodifiableSet(coneVizOn); }
    /** The scene HUD (its key is H): shown or not. Starts hidden on every join. */
    public static boolean isSceneHudShown() { return sceneHudShown; }
    /** Shows or hides the scene HUD, which only draws for operators (permission level 2). */
    public static void setSceneHudShown(boolean shown) { sceneHudShown = shown; }
    /** Turns a light's cone visualiser on or off, on this client only. Not saved. */
    public static void setConeViz(UUID id, boolean on) { if (on) coneVizOn.add(id); else coneVizOn.remove(id); }
    /** This client's copy of the world's ambient light, normally 0 (off) to 4. */
    public static float getAmbientOverride() { return ambientOverride; }
    /** Sets this client's copy only, as given; the next sync from the server replaces it. */
    public static void setAmbientOverride(float v) { ambientOverride = v; }
    /** The global exposure bias in EV; 0 changes nothing. */
    public static float getPpExposureBias() { return ppExposureBias; }
    /** The global saturation multiplier; 1 changes nothing. */
    public static float getPpSaturation()   { return ppSaturation; }
    /** The global contrast multiplier; 1 changes nothing. */
    public static float getPpContrast()     { return ppContrast; }
    /** The global bloom multiplier; 1 changes nothing. */
    public static float getPpBloom()        { return ppBloom; }
    /**
     * Sets this client's copy of the global grade, as given: exposure bias in EV, then the saturation,
     * contrast and bloom multipliers. Sends nothing; the next sync from the server replaces it.
     */
    public static void setPostProcess(float exp, float sat, float con, float blm) {
        ppExposureBias = exp; ppSaturation = sat; ppContrast = con; ppBloom = blm;
    }

    /** One row of the per-player post-processing override table (synced for the editor UI). */
    public record PlayerPpEntry(String name, float exposureBias, float saturation, float contrast, float bloom) {}
    private static final Map<UUID, PlayerPpEntry> PLAYER_PP = new LinkedHashMap<>();
    /** Read-only live view of every player's grade override as last synced, by player id. */
    public static Map<UUID, PlayerPpEntry> getPlayerPpTable() { return Collections.unmodifiableMap(PLAYER_PP); }

    /** This client's OWN per-light render overrides (lightId -> override), server-pushed.
     *  Applied at SSBO pack time only; wireframes and the editor keep showing the true light. */
    public record PlayerLightOverride(Float r, Float g, Float b, Float brightness, boolean hidden) {}
    private static final Map<UUID, PlayerLightOverride> MY_LIGHT_OVERRIDES = new LinkedHashMap<>();
    /** This player's override of the light, or null for none; a null field keeps the light's value. */
    public static PlayerLightOverride getMyLightOverride(UUID lightId) { return MY_LIGHT_OVERRIDES.get(lightId); }

    /** Lights minus the ones hidden for this client. The shadow pick doesn't read it: it takes
     *  ShownLight.all(), which also follows solo, so a light this client doesn't draw neither claims
     *  a caster slot nor burns bake time on this machine. */
    public static java.util.List<LuminaryLight> getLightsVisibleToMe() {
        java.util.List<LuminaryLight> out = new ArrayList<>(CLIENT_LIGHTS.size());
        for (LuminaryLight l : CLIENT_LIGHTS.values()) {
            PlayerLightOverride o = MY_LIGHT_OVERRIDES.get(l.getId());
            if (o == null || !o.hidden()) out.add(l);
        }
        return out;
    }

    /** This client's EFFECTIVE grade: its own override from the synced table, else the globals.
     *  The pp* fields above always hold the GLOBAL values: the editor depends on that. */
    public static float[] getEffectivePp() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null) {
            PlayerPpEntry mine = PLAYER_PP.get(mc.player.getUUID());
            if (mine != null) {
                return new float[]{mine.exposureBias(), mine.saturation(), mine.contrast(), mine.bloom()};
            }
        }
        return new float[]{ppExposureBias, ppSaturation, ppContrast, ppBloom};
    }

    // Latches so a mismatched server doesn't repeat the chat warning on every payload: one line a
    // connection, whichever payload gave it away.
    private static boolean protocolWarned = false;
    /** Set off the render thread by a disconnect; the next client tick runs {@link #clearClientState}. */
    private static volatile boolean clearPending = false;

    private static boolean protocolLogged = false;

    /** True when the server tells a mismatched player so itself: it takes a hello, and its stamp is from
     *  a build that answers one. The stamp counts too, because a proxy can leave an earlier server's
     *  hello channel known on a server that has none. */
    private static boolean serverSaysSo(int stamp) {
        return net.luminary.network.ClientNet.serverHasHello()
                && net.luminary.network.LuminaryProtocol.protocolOf(stamp) >= net.luminary.network.LuminaryProtocol.C2S_STAMPED_SINCE;
    }

    // The light list's line when it came before the player existed: said on the first tick with one.
    private static boolean protocolChatPending = false;
    private static int protocolChatStamp = 0;

    /** The connection's one chat line for a server on another protocol: which side is older, with both
     *  protocol numbers. Logged once as well. Not said when the server says it itself. */
    private static void warnProtocolMismatch(net.minecraft.client.Minecraft client, int stamp) {
        if (protocolWarned) return;
        String msg = "Luminary: " + net.luminary.network.LuminaryProtocol.clientLine(
                stamp, net.luminary.util.Env.modVersion("luminary"));
        if (!protocolLogged) {   // the join flood can deliver many payloads before the player exists
            LuminaryMod.LOGGER.warn("{}", msg);
            protocolLogged = true;
        }
        if (serverSaysSo(stamp)) return;
        if (client.player == null) {
            protocolChatPending = true;
            protocolChatStamp = stamp;
            return;
        }
        protocolChatPending = false;
//? if <26.1 {
        client.player.displayClientMessage(net.minecraft.network.chat.Component.literal(msg), false);
//?} else {
        /*client.player.sendSystemMessage(net.minecraft.network.chat.Component.literal(msg));
*///?}
        protocolWarned = true;
    }

    /** A light payload the decoder skipped: logs a version mismatch, and tells the player unless the
     *  server does. */
    private static void lightPayloadSkipped(int stamp) {
        if (stamp != net.luminary.network.LuminaryProtocol.VERSION) {
            warnProtocolMismatch(net.minecraft.client.Minecraft.getInstance(), stamp);
        }
    }

    // The same for the preset list: one log line, and the connection's one chat line if neither the
    // light list nor the server has given it. That line waits for a tick with a player if the list
    // lands before there is one.
    private static int presetMismatchStamp = 0;
    private static boolean presetMismatchLogged = false;
    private static boolean presetMismatchChatPending = false;
    private static boolean presetMismatchChatShown = false;

    private static void presetProtocolMismatch(int stamp) {
        if (!presetMismatchLogged) {
            LuminaryMod.LOGGER.warn("Skipped the server's preset list: the server sent {} and this client speaks "
                            + "protocol {}. Client and server Luminary versions don't match.",
                    net.luminary.network.LuminaryProtocol.describeStamp(
                            stamp, net.luminary.network.LuminaryProtocol.PRESETS_STAMPED_SINCE),
                    net.luminary.network.LuminaryProtocol.protocolOf(net.luminary.network.LuminaryProtocol.VERSION));
            presetMismatchLogged = true;
        }
        presetMismatchStamp = stamp;
        if (!presetMismatchChatShown) presetMismatchChatPending = true;
        showPresetMismatch(net.minecraft.client.Minecraft.getInstance());
    }

    private static void showPresetMismatch(net.minecraft.client.Minecraft client) {
        if (!presetMismatchChatPending || client.player == null) return;
        presetMismatchChatPending = false;
        presetMismatchChatShown = true;
        // The server has said it, or the light list's line has or is waiting for the player.
        if (protocolWarned || protocolChatPending || serverSaysSo(presetMismatchStamp)) return;
        protocolWarned = true;
        String msg = "Luminary: client and server versions don't match, so the server's presets were not loaded. "
                + "Use the same Luminary version on both.";
//? if <26.1 {
        client.player.displayClientMessage(net.minecraft.network.chat.Component.literal(msg), false);
//?} else {
        /*client.player.sendSystemMessage(net.minecraft.network.chat.Component.literal(msg));
*///?}
    }

    /**
     * Read-only live view of this client's copies of every light, as the server last sent them,
     * hidden ones included. Render thread only.
     */
    public static Collection<LuminaryLight> getLights() {
        return Collections.unmodifiableCollection(CLIENT_LIGHTS.values());
    }

    /** This client's copy of the light with this id, or null when the server has not sent one. */
    public static LuminaryLight getLight(UUID id) {
        return CLIENT_LIGHTS.get(id);
    }

    /**
     * Read-only live view of the scenes as the server last sent them. These copies carry names,
     * flags, fade-in, time trigger and light ids, but no stored looks.
     */
    public static Collection<LuminaryScene> getScenes() {
        return Collections.unmodifiableCollection(CLIENT_SCENES.values());
    }

    /** Read-only live view of the server's presets as last sent; empty after a version mismatch. */
    public static Collection<LightPreset> getPresets() {
        return Collections.unmodifiableCollection(CLIENT_PRESETS.values());
    }

    /** The scene whose lights the wireframe visualiser outlines a second time, brighter; null for none. */
    public static UUID  getPreviewSceneId()     { return previewSceneId; }
    /** Sets the scene to preview in the visualiser, on this client only; null for none. */
    public static void  setPreviewScene(UUID id){ previewSceneId = id; }
    /** Ends the scene preview in the visualiser. */
    public static void  clearPreviewScene()     { previewSceneId = null; }

    /**
     * The group's tint as last synced, red, green and blue multipliers, or null for none. The name
     * must match in case too. The array is not a copy.
     */
    public static float[] getGroupTint(String group) { return GROUP_TINTS.get(group); }
    /** Read-only live view of each child group's parent group, as last synced. */
    public static Map<String, String> getAllGroupParents() { return java.util.Collections.unmodifiableMap(GROUP_PARENTS); }
    /** Read-only live view of the exclusive sets as last synced: set name to the groups in it. */
    public static Map<String, java.util.Set<String>> getAllGroupXSets() { return java.util.Collections.unmodifiableMap(GROUP_XSETS); }

//? if fabric {
    /** Fabric's client entry point; only calls {@link #initClient}. */
    @Override
    public void onInitializeClient() {
        initClient();
    }
//?}

    /**
     * Drops everything the server owns when we leave a world or a server. Without this the next
     * world shows the previous one's lights until its join sync lands, and any state the join does
     * not resend (scene preview, blend weights, per-light view toggles) never goes away at all.
     */
    public static void clearClientState() {
        // Thread-safe, and needed at once: the next server must start with sends held back.
        net.luminary.network.ClientNet.reset();
        // Fabric can fire the disconnect event on the network thread, but Pane, the mouse and
        // these maps belong to the render thread (relocking the mouse from there calls setScreen
        // off-thread). A later client tick or the next join does the clear. Not Minecraft.execute:
        // disconnecting empties that queue straight afterwards, which would drop the clear.
        if (!net.minecraft.client.Minecraft.getInstance().isSameThread()) {
            clearPending = true;
            return;
        }
        clearPending = false;
        // Windows left open would sit on the title screen and swallow its clicks.
        net.luminary.ui.LuminaryPaneEditor.closeAll();
        CLIENT_LIGHTS.clear();
        CLIENT_SCENES.clear();
        CLIENT_PRESETS.clear();
        GROUP_TINTS.clear();
        GROUP_PARENTS.clear();
        GROUP_XSETS.clear();
        PLAYER_PP.clear();
        MY_LIGHT_OVERRIDES.clear();
        blendWeights.clear();
        rangeRingsOn.clear();
        coneVizOn.clear();
        previewSceneId = null;
        soloedLightId  = null;
        soloLocal = false;
        ambientOverride = 0f;
        ppExposureBias  = 0f;
        ppSaturation    = 1f;
        ppContrast      = 1f;
        ppBloom         = 1f;
        protocolWarned = false;
        protocolLogged = false;
        protocolChatPending = false;
        presetMismatchLogged = false;
        presetMismatchChatPending = false;
        presetMismatchChatShown = false;
        notSentChatShown = false;
        sceneHudShown = false;
        net.luminary.ui.ClientActions.reset();
        net.luminary.render.LensFlare.reset();
        net.luminary.render.shadow.GoboTexture.clearUploadedThisSession();
        net.luminary.render.shadow.BlockShadowRenderer.invalidateCache();
    }

    /** Loader-neutral client startup: each loader's client entry calls this once. */
    public static void initClient() {
        LuminaryConfig.register();
        net.luminary.render.shadow.ShadowSettings.load();

//? if fabric {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clearClientState());
        // Joining always starts clean, before the new server's own sync arrives. It covers a
        // disconnect seen on the network thread that no tick has cleared yet (see clientTick), and
        // a proxy moving the player to another server, which fires no disconnect at all. Then the
        // hello tells the server which protocol this client speaks.
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            clearClientState();
            net.luminary.network.ClientNet.sayHello();
        });
//?}

        // The three light payloads carry the server's stamp. A null light or list was skipped: from a
        // mismatched build when the stamp differs, otherwise because it failed its bounds checks.
        net.luminary.network.ClientNet.on(SyncLightsS2CPacket.ID, packet -> {
                    net.luminary.network.ClientNet.onServerStamp(packet.protocol());
                    if (packet.lights() == null) { lightPayloadSkipped(packet.protocol()); return; }
                    // A compatible server is talking, so re-arm.
                    protocolWarned = false; protocolLogged = false; protocolChatPending = false;
                    CLIENT_LIGHTS.clear();
                    for (LuminaryLight l : packet.lights()) CLIENT_LIGHTS.put(l.getId(), l);
                    dropLocalSoloIfGone();
                    // A create the editor still waits for was counted against the list just replaced.
                    net.luminary.ui.LuminaryPaneEditor.lightsReplaced();
                });

        net.luminary.network.ClientNet.on(AddLightS2CPacket.ID, packet -> {
                    net.luminary.network.ClientNet.onServerStamp(packet.protocol());
                    if (packet.light() == null) { lightPayloadSkipped(packet.protocol()); return; }
                    CLIENT_LIGHTS.put(packet.light().getId(), packet.light());
                    shareGoboIfNeeded(packet.light());
                });

        net.luminary.network.ClientNet.on(UpdateLightS2CPacket.ID, packet -> {
                    net.luminary.network.ClientNet.onServerStamp(packet.protocol());
                    if (packet.light() == null) { lightPayloadSkipped(packet.protocol()); return; }
                    CLIENT_LIGHTS.put(packet.light().getId(), packet.light());
                    shareGoboIfNeeded(packet.light());
                });

        net.luminary.network.ClientNet.on(RemoveLightS2CPacket.ID, packet -> {
                    CLIENT_LIGHTS.remove(packet.id());
                    dropLocalSoloIfGone();
                });

        net.luminary.network.ClientNet.on(net.luminary.network.packets.GoboChunkS2CPacket.ID, packet ->
                net.luminary.render.shadow.GoboTexture.receiveNetworkChunk(
                        packet.name(), packet.index(), packet.count(), packet.data()));

        // Ambient and grading count only from a server on this build's protocol, which says so in the
        // stamped light list it always sends first. An older server sends them to everyone, and they would
        // change the whole picture of a player for whom Luminary is off.
        net.luminary.network.ClientNet.on(SyncAmbientS2CPacket.ID, packet -> {
            if (net.luminary.network.ClientNet.serverMatched()) ambientOverride = packet.value();
        });

        net.luminary.network.ClientNet.on(SyncPostProcessS2CPacket.ID, packet -> {
            if (!net.luminary.network.ClientNet.serverMatched()) return;
            setPostProcess(packet.exposureBias(), packet.saturation(), packet.contrast(), packet.bloom());
        });

        // In the payloads below a null list or map means the payload failed its bounds checks.
        net.luminary.network.ClientNet.on(SyncPlayerPostProcessS2CPacket.ID, packet -> {
            if (packet.entries() == null || !net.luminary.network.ClientNet.serverMatched()) return;
            PLAYER_PP.clear();
            for (SyncPlayerPostProcessS2CPacket.Entry e : packet.entries()) {
                PLAYER_PP.put(e.player(), new PlayerPpEntry(
                        e.name(), e.exposureBias(), e.saturation(), e.contrast(), e.bloom()));
            }
        });

        net.luminary.network.ClientNet.on(SyncPlayerLightsS2CPacket.ID, packet -> {
            if (packet.entries() == null) return;
            MY_LIGHT_OVERRIDES.clear();
            for (SyncPlayerLightsS2CPacket.Entry e : packet.entries()) {
                MY_LIGHT_OVERRIDES.put(e.lightId(), new PlayerLightOverride(
                        e.hasColor() ? e.r() : null,
                        e.hasColor() ? e.g() : null,
                        e.hasColor() ? e.b() : null,
                        e.hasBrightness() ? e.brightness() : null,
                        e.hidden()));
            }
        });

        net.luminary.network.ClientNet.on(SyncScenesS2CPacket.ID, packet -> {
                    if (packet.scenes() == null) return;
                    CLIENT_SCENES.clear();
                    for (SyncScenesS2CPacket.SceneEntry e : packet.scenes()) {
                        LuminaryScene scene = new LuminaryScene(e.id(), e.name());
                        scene.setActive(e.active());
                        scene.setFadeInTicks(e.fadeInTicks());
                        scene.setTimeTriggerTick(e.timeTriggerTick());
                        e.lightIds().forEach(id -> scene.addLight(id));
                        CLIENT_SCENES.put(scene.getId(), scene);
                    }
                });

        net.luminary.network.ClientNet.on(SyncSoloLightS2CPacket.ID, packet -> {
                    soloedLightId = packet.soloedId();
                    soloLocal = false;
                });

        net.luminary.network.ClientNet.on(SyncBlendOverridesS2CPacket.ID, packet -> {
                    if (packet.overrides() == null) return;
                    if (packet.overrides().isEmpty()) clearBlendWeights();
                    else setBlendWeights(packet.overrides());
                });

        net.luminary.network.ClientNet.on(SyncPresetsS2CPacket.ID, packet -> {
                    if (packet.presets() == null) {
                        // A matching stamp with no list failed its bounds checks; nothing to tell the player.
                        if (packet.protocol() != net.luminary.network.LuminaryProtocol.VERSION) {
                            presetProtocolMismatch(packet.protocol());
                        }
                        return;
                    }
                    CLIENT_PRESETS.clear();
                    for (LightPreset p : packet.presets()) CLIENT_PRESETS.put(p.name, p);
                });

        net.luminary.network.ClientNet.on(SyncGroupDataS2CPacket.ID, packet -> {
                    if (packet.tints() == null) return;
                    GROUP_TINTS.clear();   GROUP_TINTS.putAll(packet.tints());
                    GROUP_PARENTS.clear(); GROUP_PARENTS.putAll(packet.parents());
                    GROUP_XSETS.clear();   GROUP_XSETS.putAll(packet.exclusiveSets());
                });

        net.luminary.network.ClientNet.on(net.luminary.network.packets.OpenEditorS2CPacket.ID, packet ->
                net.luminary.ui.LuminaryPaneEditor.open());
        net.luminary.ui.ClientActions.register();

        WireframeRenderer.register();
        LuminaryGizmo.register();

        // First thing each frame: advance every light's render direction. Tracked lights aim at
        // their entity's interpolated position (zero lag); the rest ease toward their synced
        // direction. Must run before the shadow baker and SSBO upload, which read the result.
        //? if fabric && <1.21.10 {
        WorldRenderEvents.START.register(context ->
                net.luminary.render.LightAim.advanceAll(
                        CLIENT_LIGHTS.values(), context.tickCounter().getGameTimeDeltaPartialTick(false)));
        //?} else if fabric && <26.1 {
        /*WorldRenderEvents.START.register(context ->
                net.luminary.render.LightAim.advanceAll(CLIENT_LIGHTS.values(),
                        net.minecraft.client.Minecraft.getInstance()
                                .getTimer().getGameTimeDeltaPartialTick(false)));
        *///?} else {
        /*net.luminary.render.FrameHooks.onStart(() ->
                net.luminary.render.LightAim.advanceAll(CLIENT_LIGHTS.values(),
                        net.minecraft.client.Minecraft.getInstance()
                                .getTimer().getGameTimeDeltaPartialTick(false)));
        *///?}

        // Put Luminary's buffers where the pack in use reads them at the very start of every world
        // render frame, before any Iris pipeline stages run. Iris resets indexed SSBO binding points
        // when it recreates its pipeline on world join, so without this the LPV compute shader reads
        // from an unbound slot and crashes. With no pack that reads them, nothing is made or bound.
        //? if fabric && <26.1 {
        WorldRenderEvents.START.register(context -> {
        //?} else {
        /*net.luminary.render.FrameHooks.onStart(() -> {
        *///?}
            net.luminary.render.ShaderBuffers.prepare();
        });

        net.luminary.render.shadow.SpotlightShadowBaker.register();

        // Registered after the shadow baker so the uploaded shadowIndex reflects this frame's bake.
        //? if fabric && <26.1 {
        WorldRenderEvents.START.register(context -> {
        //?} else {
        /*net.luminary.render.FrameHooks.onStart(() -> {
        *///?}
            if (!net.luminary.render.ShaderBuffers.active()) return;   // nothing reads them
            if (soloedLightId != null) {
                // Soloed lights bypass the cull: the user pointed at this one explicitly.
                LuminaryLight solo = CLIENT_LIGHTS.get(soloedLightId);
                SsboUploader.upload(solo != null ? Collections.singletonList(solo) : Collections.emptyList());
            } else {
                SsboUploader.upload(net.luminary.render.LightCuller.visible(CLIENT_LIGHTS.values()));
            }
            float[] effectivePp = getEffectivePp();
            PostProcessUploader.upload(effectivePp[0], effectivePp[1], effectivePp[2], effectivePp[3]);
            // The share of light each block texture lets through, for a pack's light volume: measured the first
            // time a program asks for it and again after a resource pack change.
            net.luminary.render.shadow.GlassShare.tick();
        });

//? if fabric {
        //? if <26.1 {
        HudRenderCallback.EVENT.register((drawContext, tickCounter) -> hud1(drawContext));
        //?} else {
        /*HudElementRegistry.addLast(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("luminary", "hud1"), (drawContext, tickCounter) -> hud1(drawContext));
        *///?}
//?}

//? if fabric {
        //? if <26.1 {
        HudRenderCallback.EVENT.register((drawContext, tickCounter) -> hud2(drawContext));
        //?} else {
        /*HudElementRegistry.addLast(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("luminary", "hud2"), (drawContext, tickCounter) -> hud2(drawContext));
        *///?}
//?}

//? if fabric {
        //? if <26.1 {
        HudRenderCallback.EVENT.register((drawContext, tickCounter) -> hud3(drawContext));
        //?} else {
        /*HudElementRegistry.addLast(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("luminary", "hud3"), (drawContext, tickCounter) -> hud3(drawContext));
        *///?}
//?}

        wireEditor();
//? if fabric {
        ClientTickEvents.END_CLIENT_TICK.register(LuminaryModClient::clientTick);
        // /luminarypack request and patch: client-side, so any player can use them whatever the server runs.
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess) -> net.luminary.patcher.PackRequestCommand.register(dispatcher));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STARTED.register(
                client -> clientStarted());
//?}
    }

    /** One end-of-tick pass: keybind drains + gizmo tick. NeoForge calls this from
     *  ClientTickEvent.Post; it also lazily runs the one-time GL init there. */
    public static void clientTick(net.minecraft.client.Minecraft client) {
        net.luminary.render.ShaderBuffers.tick(client);
        // Both act on the first tick only, when the game has read options.txt on both loaders.
        LuminaryConfig.moveEditorKeyOffI(client);
        LuminaryConfig.moveGrabKeyOffG(client);
        // A disconnect seen on the network thread. Wait until the world is gone: before that the old
        // connection's queued packets can still run and would put its state back.
        if (clearPending && client.level == null) clearClientState();
        {
            if (client.level == null) return;
            // The light list's line first, so the preset line sees it was said.
            if (protocolChatPending && client.player != null) warnProtocolMismatch(client, protocolChatStamp);
            showPresetMismatch(client);
            net.luminary.ui.ClientActions.tick();

            net.luminary.config.RobustKeybind.beginTick();
            if (visualiserBind == null) {
                visualiserBind = new net.luminary.config.RobustKeybind(LuminaryConfig.VISUALISER_KEY);
                editorBind     = new net.luminary.config.RobustKeybind(LuminaryConfig.EDITOR_KEY);
                animationBind  = new net.luminary.config.RobustKeybind(LuminaryConfig.ANIMATION_KEY);
                sceneHudBind   = new net.luminary.config.RobustKeybind(LuminaryConfig.SCENE_HUD_KEY);
                patchBind      = new net.luminary.config.RobustKeybind(LuminaryConfig.PATCH_KEY);
            }

            // Drain every bind each tick and only ACT when no Pane widget or dialog holds the
            // keyboard. Skipping consumePress would leave the frame pump's latch armed and
            // replay the press once focus is lost, and typing a letter that matches a
            // bind (a 'v' in a light name) must not toggle anything either.
            boolean typingInUi = net.ethrocky.pane.runtime.PaneOverlay.wantsKeyboard();
            boolean visualiserPressed = visualiserBind.consumePress(client);
            // Held down, the editor key and the timeline key count once: each frees or locks the
            // mouse as it opens or closes its window, so the game's key repeat would flip both back
            // and forth.
            boolean editorPressed     = editorBind.consumeFreshPress(client);
            boolean animationPressed  = animationBind.consumeFreshPress(client);
            boolean sceneHudPressed   = sceneHudBind.consumePress(client);
            boolean patchPressed      = patchBind.consumePress(client);
            if (!typingInUi && visualiserPressed) {
                WireframeRenderer.toggle();
            }
            if (!typingInUi && editorPressed) {
                net.luminary.ui.LuminaryPaneEditor.toggle();
            }
            if (!typingInUi && animationPressed) {
                net.luminary.ui.LuminaryPaneTimeline.toggle();
            }
            if (!typingInUi && sceneHudPressed) {
                sceneHudShown = !sceneHudShown;
            }
            if (!typingInUi && patchPressed) {
                net.luminary.ui.LuminaryPanePatcher.patchSelectedPack(LuminaryModClient::chat);
            }

            LuminaryGizmo.tick();
            net.luminary.render.DustMotes.tick(client);
        }
    }

    /** A custom gobo set by command never goes through the editor's upload, so the server may not
     *  hold it and other players would see plain white. An op client that has the image shares it. */
    private static void shareGoboIfNeeded(LuminaryLight light) {
        String gobo = light.getGoboName();
        if (gobo.isEmpty()) return;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        //? if <1.21.11 {
        if (!mc.player.hasPermissions(2)) return;
        //?} else {
        /*if (!mc.player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
        *///?}
        net.luminary.render.shadow.GoboTexture.shareIfServerLacks(gobo);
    }

    /** One line in the player's own chat, prefixed "Luminary: ", seen only by them. Does nothing with no
     *  player. */
    public static void chat(String msg) {
        net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
        if (client.player == null) return;
        net.minecraft.network.chat.Component line = net.minecraft.network.chat.Component.literal("Luminary: " + msg);
//? if <26.1 {
        client.player.displayClientMessage(line, false);
//?} else {
        /*client.player.sendSystemMessage(line);
*///?}
    }

    // A dropped send: one toast per toast lifetime, so a slider drag doesn't stack them, and one chat
    // line a connection when nothing in chat says why yet.
    private static long notSentToastAt = 0L;
    private static boolean notSentChatShown = false;

    /**
     * Called by {@code ClientNet.toServer} when it drops a send because the server is not on this
     * build's protocol. Says why in a toast, at most once per toast lifetime, and once a connection in
     * chat when nothing has said it yet: on a server without Luminary, or one whose light list hasn't
     * come. A server on another protocol already has its line in chat from joining. Client thread only.
     */
    public static void editNotSent() {
        boolean mismatched = net.luminary.network.ClientNet.serverMismatched();
        boolean hasLuminary = mismatched || net.luminary.network.ClientNet.serverHasLuminary();
        long now = System.currentTimeMillis();
        if (now - notSentToastAt >= net.ethrocky.pane.core.Toasts.TTL_MS) {
            notSentToastAt = now;
            String toast;
            if (mismatched) {
                int ours = net.luminary.network.LuminaryProtocol.ours();
                int theirs = net.luminary.network.LuminaryProtocol.protocolOf(
                        net.luminary.network.ClientNet.serverStamp());
                toast = theirs >= 0 ? "Not sent: server runs Luminary protocol " + theirs + ", you run " + ours
                        : "Not sent: server runs an older Luminary, you run protocol " + ours;
            } else if (!hasLuminary) {
                toast = "Not sent: this server does not have Luminary";
            } else {
                toast = "Not sent: no Luminary lights from this server yet";
            }
            net.ethrocky.pane.core.Toasts.show(toast);
        }
        if (mismatched || notSentChatShown) return;
        notSentChatShown = true;
        chat(hasLuminary
                ? "this server has not sent its Luminary lights yet, so the editor can't add or change lights here."
                : "this server does not have Luminary, so the editor can't add or change lights here.");
    }

    /** One-time GL-side init; fabric runs it on CLIENT_STARTED, NeoForge from the first tick. */
    public static void clientStarted() {
        net.luminary.compat.IrisHooks.reportAtStart();
        SsboUploader.init();
        net.luminary.render.shadow.SpotShadowMap.init();
        net.luminary.render.shadow.GoboTexture.init();
    }

    private static void wireEditor() {
        // The Pane editor owns light selection; the gizmo reads and writes it.
        net.luminary.ui.LuminaryPaneEditor.init();
        LuminaryGizmo.init(net.luminary.ui.LuminaryPaneEditor::selectedLightId,
                net.luminary.ui.LuminaryPaneEditor::setSelectedById);
    }

    /** HUD layer 1, registered per loader (fabric events above, RenderGuiEvent in the NeoForge entry). */
    public static void hud1(net.minecraft.client.gui.GuiGraphics drawContext) {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc.player == null || mc.level == null) return;
            //? if <1.21.11 {
            if (!mc.player.hasPermissions(2)) return;
            //?} else {
            /*if (!mc.player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
            *///?}
            if (!sceneHudShown) return;

            List<LuminaryScene> active = new ArrayList<>();
            for (LuminaryScene s : CLIENT_SCENES.values()) {
                if (s.isActive()) active.add(s);
            }

            java.util.Set<UUID> activeLightIds = new java.util.HashSet<>();
            for (LuminaryScene s : active) activeLightIds.addAll(s.getLightIds());
            int totalLights  = CLIENT_LIGHTS.size();
            int activeLights = (int) CLIENT_LIGHTS.keySet().stream().filter(activeLightIds::contains).count();
            int chunkX = mc.player.blockPosition().getX() >> 4;
            int chunkZ = mc.player.blockPosition().getZ() >> 4;
            int chunkLights = (int) CLIENT_LIGHTS.values().stream().filter(l -> {
                int lx = (int) Math.floor(l.getPosition().x) >> 4;
                int lz = (int) Math.floor(l.getPosition().z) >> 4;
                return lx == chunkX && lz == chunkZ;
            }).count();

            net.minecraft.client.gui.Font tr = mc.font;
            int lineH   = tr.lineHeight + 2;
            int padX    = 6;
            int padY    = 5;
            int sceneLines = 1 + Math.max(1, active.size());
            int totalLines = sceneLines + 1 + 3; // divider + 3 stat lines
            int boxW    = 180;
            int boxH    = padY * 2 + lineH * totalLines;
            int screenW = mc.getWindow().getGuiScaledWidth();
            int x       = screenW - boxW - 8;
            int y       = 8;

            drawContext.fill(x, y, x + boxW, y + boxH, 0xB0000000);
            drawContext.renderOutline(x, y, boxW, boxH, 0xFF444444);

            int tx = x + padX;
            int ty = y + padY;
            drawContext.drawString(tr, "ACTIVE SCENES", tx, ty, 0xFFFFFFFF, false);
            ty += lineH;

            if (active.isEmpty()) {
                drawContext.drawString(tr, "  none", tx, ty, 0xFF888888, false);
                ty += lineH;
            } else {
                for (LuminaryScene s : active) {
                    String label = "  - " + s.getName() + " (" + s.getLightIds().size() + ")";
                    drawContext.drawString(tr, label, tx, ty, 0xFF55FF55, false);
                    ty += lineH;
                }
            }

            drawContext.fill(x + padX, ty + 1, x + boxW - padX, ty + 2, 0xFF444444);
            ty += lineH;

            drawContext.drawString(tr, "LIGHTS", tx, ty, 0xFFFFFFFF, false);
            ty += lineH;
            drawContext.drawString(tr, "  Total:  " + totalLights,  tx, ty, 0xFFCCCCCC, false); ty += lineH;
            drawContext.drawString(tr, "  Active: " + activeLights, tx, ty, 0xFF55FF55, false); ty += lineH;
            drawContext.drawString(tr, "  Chunk:  " + chunkLights,  tx, ty, 0xFFAAAAFF, false);
    }

    /** HUD layer 2, registered per loader (fabric events above, RenderGuiEvent in the NeoForge entry). */
    public static void hud2(net.minecraft.client.gui.GuiGraphics drawContext) {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc.player == null || mc.level == null) return;
            //? if <1.21.11 {
            if (!mc.player.hasPermissions(2)) return;
            //?} else {
            /*if (!mc.player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
            *///?}
            if (!net.luminary.render.WireframeRenderer.isEnabled()) return;
            UUID selId = getSelectedId();
            if (selId == null) return;
            LuminaryLight light = CLIENT_LIGHTS.get(selId);
            if (light == null) return;

            net.minecraft.client.gui.Font tr = mc.font;
            int screenW = mc.getWindow().getGuiScaledWidth();
            int lineH   = tr.lineHeight;
            int padX    = 8;
            int padY    = 5;

            String typeName = switch (light.getType()) {
                case POINT       -> "POINT";
                case AREA        -> "AREA";
                case DIRECTIONAL -> "SPOT";
            };
            String name       = light.getName();
            String brightness = String.format("%.2f", light.getBrightness());
            String radius     = String.format("%.1f", light.getRadius());

            int nameW  = tr.width(name);
            int typeW  = tr.width(typeName);
            int sep    = 10;
            int swatchSz = lineH;
            // layout: [swatch] name  TYPE  Bright brightness  Radius radius
            String brightStr = "Bright " + brightness;
            String radiusStr = "Radius " + radius + "m";
            int bW = tr.width(brightStr);
            int rW = tr.width(radiusStr);

            int contentW = swatchSz + 4 + nameW + sep + typeW + sep + bW + sep + rW;
            int boxW     = contentW + padX * 2;
            int boxH     = lineH + padY * 2;
            int bx       = (screenW - boxW) / 2;
            int by       = 8;

            drawContext.fill(bx, by, bx + boxW, by + boxH, 0xB0000000);
            drawContext.renderOutline(bx, by, boxW, boxH, 0xFF444444);

            int tx = bx + padX;
            int ty = by + padY;

            int sr = (int)(light.getR() * 255);
            int sg = (int)(light.getG() * 255);
            int sb = (int)(light.getB() * 255);
            drawContext.fill(tx, ty, tx + swatchSz, ty + swatchSz, 0xFF000000 | (sr << 16) | (sg << 8) | sb);
            drawContext.renderOutline(tx, ty, swatchSz, swatchSz, 0xFF666666);
            tx += swatchSz + 4;

            int nameR = Math.max(80, sr), nameG = Math.max(80, sg), nameB = Math.max(80, sb);
            drawContext.drawString(tr, name, tx, ty, 0xFF000000 | (nameR << 16) | (nameG << 8) | nameB, false);
            tx += nameW + sep;
            drawContext.drawString(tr, typeName, tx, ty, 0xFF888888, false);
            tx += typeW + sep;
            drawContext.drawString(tr, brightStr, tx, ty, 0xFFFFDD55, false);
            tx += bW + sep;
            drawContext.drawString(tr, radiusStr, tx, ty, 0xFF88CCFF, false);
    }

    /** HUD layer 3, registered per loader (fabric events above, RenderGuiEvent in the NeoForge entry). */
    public static void hud3(net.minecraft.client.gui.GuiGraphics drawContext) {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc.player == null || mc.level == null) return;
            //? if <1.21.11 {
            if (!mc.player.hasPermissions(2)) return;
            //?} else {
            /*if (!mc.player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
            *///?}
            if (!net.luminary.render.WireframeRenderer.isEnabled()) return;

            net.minecraft.world.phys.Vec3 camPos  = mc.gameRenderer.getMainCamera().getPosition();
            net.minecraft.world.phys.Vec3 lookDir = mc.player.getViewVector(1.0f);

            LuminaryLight nearest = null;
            double bestDist = 2.5;
            for (LuminaryLight l : CLIENT_LIGHTS.values()) {
                net.minecraft.world.phys.Vec3 lp = l.getPosition();
                net.minecraft.world.phys.Vec3 toLight = lp.subtract(camPos);
                double along = toLight.dot(lookDir);
                if (along < 0 || along > 64) continue;
                net.minecraft.world.phys.Vec3 closest = camPos.add(lookDir.scale(along));
                double dist = closest.distanceTo(lp);
                if (dist < bestDist) { bestDist = dist; nearest = l; }
            }
            if (nearest == null) return;

            net.minecraft.client.gui.Font tr = mc.font;
            String nameLabel = nearest.getName();

            List<String> sceneNames = new ArrayList<>();
            for (java.util.UUID sid : nearest.getSceneIds()) {
                LuminaryScene sc = CLIENT_SCENES.get(sid);
                if (sc != null) sceneNames.add(sc.getName());
            }
            int sceneCount = sceneNames.size();
            String sceneLabel = sceneCount == 0 ? null
                    : "Scenes: " + String.join(", ", sceneNames) + "  (" + sceneCount + ")";
            String groupLabel = nearest.getGroup() != null ? "Group: " + nearest.getGroup() : null;

            int nameW  = tr.width(nameLabel);
            int sceneW = sceneLabel != null ? tr.width("Scenes: " + String.join(", ", sceneNames) + "  (" + sceneCount + ")") : 0;
            int groupW = groupLabel != null ? tr.width(groupLabel) : 0;
            int boxW   = Math.max(nameW, Math.max(sceneW, groupW));
            int lineH  = tr.lineHeight + 2;
            int extraLines = (sceneLabel != null ? 1 : 0) + (groupLabel != null ? 1 : 0);
            int boxH   = lineH + extraLines * lineH;

            int screenW = mc.getWindow().getGuiScaledWidth();
            int screenH = mc.getWindow().getGuiScaledHeight();
            int cx = screenW / 2;
            int y  = screenH / 2 + 16;

            int r = Math.max(80, (int)(nearest.getR() * 255));
            int g = Math.max(80, (int)(nearest.getG() * 255));
            int b = Math.max(80, (int)(nearest.getB() * 255));
            int textColor = 0xFF000000 | (r << 16) | (g << 8) | b;

            drawContext.fill(cx - boxW / 2 - 4, y - 2, cx + boxW / 2 + 4, y + boxH, 0x90000000);
            drawContext.drawString(tr, nameLabel, cx - nameW / 2, y, textColor, false);
            int ty = y + lineH;
            if (sceneLabel != null) {
                // Draw names part in grey, badge "(N)" in yellow-white accent
                String namesOnly  = "Scenes: " + String.join(", ", sceneNames) + "  ";
                String badgePart  = "(" + sceneCount + ")";
                int namesW = tr.width(namesOnly);
                int badgeW = tr.width(badgePart);
                int lineStartX = cx - (namesW + badgeW) / 2;
                drawContext.drawString(tr, namesOnly, lineStartX,           ty, 0xFFAAAAAA, false);
                drawContext.drawString(tr, badgePart, lineStartX + namesW,  ty, 0xFFFFDD88, false);
                ty += lineH;
            }
            if (groupLabel != null) {
                drawContext.drawString(tr, groupLabel, cx - groupW / 2, ty, 0xFFAAAAAA, false);
            }
    }
}
