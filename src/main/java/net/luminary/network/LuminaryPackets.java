package net.luminary.network;

//? if fabric {
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
//?}
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import java.util.ArrayList;
import net.luminary.group.LightGroupManager;
import net.luminary.light.LightManager;
import net.luminary.light.LightNames;
import net.luminary.light.LuminaryLight;
import net.luminary.network.packets.*;
import net.luminary.preset.LightPreset;
import net.luminary.preset.PresetManager;
import net.luminary.projector.ProjectorAssets;
import java.util.Map;
import net.luminary.scene.SceneManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.UUID;

/**
 * Registers Luminary's payloads, holds the server's handler for every client payload, and gates
 * everything the server sends and receives on what each client's hello said.
 * <p>
 * {@link #register} lists every payload once, at mod init on both sides; Fabric registers them
 * there and NeoForge from {@code registerNeoForge}. Client payload handlers always run on the
 * server thread. Every handler apart from the hello's and the client settings report's checks
 * operator permission itself; the settings report only records what a client says about itself,
 * so any matched player may send it. The send helpers go through {@link #sendTo} for each player
 * whose hello matched. {@link ClientNet} is the client half.
 * <p>
 * A joining player gets only the stamped light list (see {@link #onPlayerJoin}). Their client then
 * sends a {@link HelloC2SPacket} with its protocol stamp: a match gets the full state, a mismatch
 * gets one chat line and nothing more. Until a matching hello arrives the player is sent nothing
 * else, and everything they send apart from the hello is ignored, so a client on another version
 * is never sent a payload it cannot read and never changes anything on the server.
 * <p>
 * A light goes only to the players in its own level ({@link #sees}); the wire carries no dimension.
 * A light that moves to another level is dropped by the players of the old one with a RemoveLight,
 * and a player who changes level is sent that level's whole light list ({@link #resyncDimensions}).
 */
public class LuminaryPackets {

    /** A server-bound packet's handler; always invoked on the server thread. */
    public interface ServerHandler<T extends CustomPacketPayload> {
        /** Handles one payload from {@code player}, who may not be an operator: a handler that changes
         *  anything on the server checks permission itself. */
        void handle(T packet, ServerPlayer player);
    }

    /**
     * One server-to-client payload as {@link #register} lists it: its type and codec, for the loader
     * to register.
     */
    public record S2CEntry<T extends CustomPacketPayload>(
            CustomPacketPayload.Type<T> id,
            StreamCodec<? super RegistryFriendlyByteBuf, T> codec) {}

    /**
     * One client-to-server payload as {@link #register} lists it: its type, codec and handler. The
     * handler already holds the protocol gate, so the loader only has to call it on the server thread.
     */
    public record C2SEntry<T extends CustomPacketPayload>(
            CustomPacketPayload.Type<T> id,
            StreamCodec<? super RegistryFriendlyByteBuf, T> codec,
            ServerHandler<T> handler) {}

    // register() fills these; each loader replays them into its own plumbing: Fabric right away
    // below, NeoForge from RegisterPayloadHandlersEvent.
    public static final java.util.List<S2CEntry<?>> S2C = new ArrayList<>();
    public static final java.util.List<C2SEntry<?>> C2S = new ArrayList<>();

    private static <T extends CustomPacketPayload> void s2c(
            CustomPacketPayload.Type<T> id, StreamCodec<? super RegistryFriendlyByteBuf, T> codec) {
        S2C.add(new S2CEntry<>(id, codec));
    }

    /**
     * Registers a client-to-server payload behind the gate: a payload stamped with another protocol,
     * or one that failed its bounds checks, is refused, and anything from a player whose hello has not
     * matched is ignored. The handler only sees good payloads from matched players.
     */
    private static <T extends CustomPacketPayload> void c2s(
            CustomPacketPayload.Type<T> id, StreamCodec<? super RegistryFriendlyByteBuf, T> codec,
            ServerHandler<T> handler) {
        C2S.add(new C2SEntry<>(id, codec, (packet, player) -> {
            if (packet instanceof LuminaryProtocol.Stamped stamped
                    && stamped.protocol() != LuminaryProtocol.VERSION) {
                refuseMismatched(player, packet, stamped.protocol());
                return;
            }
            if (isMatched(player)) handler.handle(packet, player);
        }));
    }

    /** What the server knows of one connection's protocol. */
    private enum PeerState { UNKNOWN, MATCHED, MISMATCHED }

    private static final class Peer {
        volatile PeerState state = PeerState.UNKNOWN;
        boolean refusalLogged;
        /** The player has been told in chat that their edits are ignored here. */
        boolean refusalTold;
        /** The client's own settings as it last reported them (ClientSettingsC2SPacket), or null. */
        volatile java.util.Map<String, String> clientSettings;
        /** The level whose lights the client was last sent as a whole list, or null before the first.
         *  {@link #resyncDimensions} sends the list again when the player is in another level. */
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> syncedDimension;
    }

    /**
     * The player's client-only settings as their client last reported them (shadow quality, layout,
     * visualiser and so on; see {@code net.luminary.ui.ClientActions}), or null when it has not
     * reported yet or its hello did not match. Read-only.
     */
    public static java.util.Map<String, String> clientSettings(ServerPlayer player) {
        Peer peer = peer(player, false);
        if (peer == null || peer.state != PeerState.MATCHED) return null;
        java.util.Map<String, String> s = peer.clientSettings;
        return s == null ? null : java.util.Collections.unmodifiableMap(s);
    }

    /** Records one setting the server has just asked the client to change, so a "get" straight
     *  afterwards already says the new value; the client's next report confirms it. */
    public static void noteClientSetting(ServerPlayer player, String key, String value) {
        Peer peer = peer(player, false);
        if (peer == null || peer.clientSettings == null) return;
        java.util.Map<String, String> copy = new java.util.LinkedHashMap<>(peer.clientSettings);
        copy.put(key, value);
        peer.clientSettings = copy;
    }

    /** Asks a matched player's client to change one of its own settings or open a window. */
    public static void sendClientAction(ServerPlayer player, String action, String value) {
        sendTo(player, new ClientActionS2CPacket(action, value == null ? "" : value));
    }

    private static final java.util.concurrent.atomic.AtomicInteger CLIPBOARD_TRANSFERS =
            new java.util.concurrent.atomic.AtomicInteger();

    /** Sends {@code text} to a matched player's clipboard in pieces of at most 512 KiB, never through
     *  chat. {@code label} names it in the client's chat line. False when it is too big to send. */
    public static boolean sendClipboard(ServerPlayer player, String text, String label) {
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int size = LuminaryProtocol.MAX_CLIPBOARD_CHUNK_BYTES;
        int count = Math.max(1, (bytes.length + size - 1) / size);
        if (count > LuminaryProtocol.MAX_CLIPBOARD_CHUNKS) return false;
        int transfer = CLIPBOARD_TRANSFERS.incrementAndGet();
        for (int i = 0; i < count; i++) {
            int from = i * size;
            int to = Math.min(bytes.length, from + size);
            sendTo(player, new ClipboardChunkS2CPacket(transfer, i, count, label,
                    java.util.Arrays.copyOfRange(bytes, from, to)));
        }
        return true;
    }

    // Keyed by the player's connection, which lasts through respawns and is new for every login, so
    // each join starts UNKNOWN. Weak, so a closed connection's entry goes with it.
    private static final java.util.Map<ServerGamePacketListenerImpl, Peer> PEERS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static Peer peer(ServerPlayer player, boolean create) {
        ServerGamePacketListenerImpl connection = player.connection;
        if (connection == null) return null;
        synchronized (PEERS) {
            Peer peer = PEERS.get(connection);
            if (peer == null && create) {
                peer = new Peer();
                PEERS.put(connection, peer);
            }
            return peer;
        }
    }

    /** True once this player's client has said hello with this build's protocol. */
    public static boolean isMatched(ServerPlayer player) {
        Peer peer = peer(player, false);
        return peer != null && peer.state == PeerState.MATCHED;
    }

    /**
     * Sends to one player through whichever loader is underneath, once their client has said hello
     * with this build's protocol; before that, or for a client on another protocol, nothing is sent.
     * Every Luminary payload to a client goes through here except the light list sent on joining.
     */
    public static void sendTo(ServerPlayer player, CustomPacketPayload payload) {
        if (isMatched(player)) sendRaw(player, payload);
    }

    private static void sendRaw(ServerPlayer player, CustomPacketPayload payload) {
//? if fabric {
        ServerPlayNetworking.send(player, payload);
//?} else {
        /*// NeoForge throws rather than send a payload to a client without its channel, such as one
        // without Luminary.
        if (player.connection == null || !player.connection.hasChannel(payload.type())) return;
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, payload);
*///?}
    }

    /** True when the player's client has the channel the light list goes on, so it has Luminary. */
    private static boolean hasLightChannel(ServerPlayer player) {
//? if fabric {
        return ServerPlayNetworking.canSend(player, SyncLightsS2CPacket.ID);
//?} else {
        /*return player.connection != null && player.connection.hasChannel(SyncLightsS2CPacket.ID);
*///?}
    }

//? if fabric {
    private static <T extends CustomPacketPayload> void replayS2C(S2CEntry<T> e) {
        PayloadTypeRegistry.playS2C().register(e.id(), e.codec());
    }

    private static <T extends CustomPacketPayload> void replayC2S(C2SEntry<T> e) {
        PayloadTypeRegistry.playC2S().register(e.id(), e.codec());
        ServerPlayNetworking.registerGlobalReceiver(e.id(), (packet, context) ->
                context.server().execute(() -> e.handler().handle(packet, context.player())));
    }
//?}

//? if neoforge {
    /*/^* NeoForge only: registers the payloads {@link #register} listed, from an event on the mod bus.
     *  Handlers are queued onto the client thread or the server thread, whichever side received it. ^/
    public static void registerNeoForge(net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent event) {
        // Optional, so a client or server without Luminary can still join: the hello gate keeps
        // Luminary off on such a connection. The version never changes, so two Luminary builds
        // always get past NeoForge, and the hello tells a mismatched one in plain words.
        var registrar = event.registrar(LuminaryProtocol.NEOFORGE_CHANNEL_VERSION).optional();
        for (S2CEntry<?> e : S2C) replayS2C(registrar, e);
        for (C2SEntry<?> e : C2S) replayC2S(registrar, e);
    }

    private static <T extends CustomPacketPayload> void replayS2C(
            net.neoforged.neoforge.network.registration.PayloadRegistrar r, S2CEntry<T> e) {
        r.playToClient(e.id(), e.codec(), (payload, ctx) ->
                ctx.enqueueWork(() -> ClientNet.dispatch(payload)));
    }

    private static <T extends CustomPacketPayload> void replayC2S(
            net.neoforged.neoforge.network.registration.PayloadRegistrar r, C2SEntry<T> e) {
        r.playToServer(e.id(), e.codec(), (payload, ctx) ->
                ctx.enqueueWork(() -> e.handler().handle(payload, (ServerPlayer) ctx.player())));
    }
*///?}

    /**
     * Lists every payload in {@link #S2C} and {@link #C2S}. {@code LuminaryMod.init} calls it once while
     * the game starts, on both loaders and both sides. On Fabric it also registers the payloads and the
     * join and leave events here; NeoForge does that from its own events.
     */
    public static void register() {
        s2c(SyncLightsS2CPacket.ID, SyncLightsS2CPacket.CODEC);
        s2c(AddLightS2CPacket.ID, AddLightS2CPacket.CODEC);
        s2c(UpdateLightS2CPacket.ID, UpdateLightS2CPacket.CODEC);
        s2c(RemoveLightS2CPacket.ID, RemoveLightS2CPacket.CODEC);
        s2c(GoboChunkS2CPacket.ID, GoboChunkS2CPacket.CODEC);
        s2c(SyncScenesS2CPacket.ID, SyncScenesS2CPacket.CODEC);
        s2c(SyncAmbientS2CPacket.ID, SyncAmbientS2CPacket.CODEC);
        s2c(SyncPostProcessS2CPacket.ID, SyncPostProcessS2CPacket.CODEC);
        s2c(SyncPlayerPostProcessS2CPacket.ID, SyncPlayerPostProcessS2CPacket.CODEC);
        s2c(SyncPlayerLightsS2CPacket.ID, SyncPlayerLightsS2CPacket.CODEC);
        s2c(SyncSoloLightS2CPacket.ID, SyncSoloLightS2CPacket.CODEC);
        s2c(SyncBlendOverridesS2CPacket.ID, SyncBlendOverridesS2CPacket.CODEC);
        s2c(SyncPresetsS2CPacket.ID, SyncPresetsS2CPacket.CODEC);
        s2c(SyncGroupDataS2CPacket.ID, SyncGroupDataS2CPacket.CODEC);
        s2c(OpenEditorS2CPacket.ID, OpenEditorS2CPacket.CODEC);
        s2c(ClipboardChunkS2CPacket.ID, ClipboardChunkS2CPacket.CODEC);
        s2c(ClientActionS2CPacket.ID, ClientActionS2CPacket.CODEC);

        // The one payload outside the gate: it is how a client gets through it.
        C2S.add(new C2SEntry<>(HelloC2SPacket.ID, HelloC2SPacket.CODEC,
                (packet, player) -> onHello(player, packet.protocol())));

        // Any matched player, op or not: it only records what their own client says about itself.
        c2s(ClientSettingsC2SPacket.ID, ClientSettingsC2SPacket.CODEC, (packet, player) -> {
            if (packet.settings() == null) return;
            Peer peer = peer(player, false);
            if (peer != null) peer.clientSettings = new java.util.LinkedHashMap<>(packet.settings());
        });

        c2s(SetPostProcessC2SPacket.ID, SetPostProcessC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    float[] grade = grade(packet.exposureBias(), packet.saturation(), packet.contrast(), packet.bloom());
                    if (m == null || grade == null) return;
                    m.setPostProcess(grade[0], grade[1], grade[2], grade[3]);
        });

        c2s(SetPlayerPostProcessC2SPacket.ID, SetPlayerPostProcessC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    if (packet.clear()) {
                        m.clearPlayerPp(packet.target());
                        return;
                    }
                    float[] grade = grade(packet.exposureBias(), packet.saturation(), packet.contrast(), packet.bloom());
                    if (grade == null) return;
                    // Only a player who has joined, as the command takes: an override for any other
                    // id would sit in config.json with nobody to use it.
                    if (!hasJoined(player.level().getServer(), m, packet.target())) return;
                    ServerPlayer target = player.level().getServer().getPlayerList().getPlayer(packet.target());
                    LightManager.PlayerPp prev = m.getPlayerPp(packet.target());
                    // Name for the table: live player first, then whatever the old entry knew.
                    String name = target != null ? target.getName().getString()
                            : prev != null ? prev.name() : packet.target().toString();
                    m.setPlayerPp(packet.target(), name, grade[0], grade[1], grade[2], grade[3]);
        });

        c2s(SetAmbientC2SPacket.ID, SetAmbientC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    // NaN or infinity leaves the ambient as it was, as the FX values do.
                    if (m == null || !Float.isFinite(packet.value())) return;
                    m.setAmbientOverride(packet.value());
        });

        c2s(UpdateLightPositionC2SPacket.ID, UpdateLightPositionC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    m.getLight(packet.id()).ifPresent(light -> {
                        // Refused, but the sender may already show the change (the gizmo moves its
                        // copy before sending), so put that player's copy back. A position that is
                        // not a number or is infinite is refused the same way, and so is a move of a
                        // light in another level, which only a client that has not had its new
                        // level's lights yet can send.
                        if (light.isLocked() || !sees(player, light) || !Double.isFinite(packet.x())
                                || !Double.isFinite(packet.y()) || !Double.isFinite(packet.z())) {
                            sendLightTo(player, light);
                            return;
                        }
                        light.setPosition(new net.minecraft.world.phys.Vec3(packet.x(), packet.y(), packet.z()));
                        m.markUpdated(light);
                    });
        });

        c2s(SetGoboC2SPacket.ID, SetGoboC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    m.getLight(packet.id()).ifPresent(light -> {
                        // Refused, but the sender may already show the change, so put that
                        // player's copy back.
                        if (light.isLocked()) {
                            sendLightTo(player, light);
                            return;
                        }
                        light.setGoboIndex(packet.goboIndex());
                        light.setGoboName(packet.goboName());
                        m.markUpdated(light);
                    });
        });

        c2s(GoboChunkC2SPacket.ID, GoboChunkC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    byte[] full = ProjectorAssets.receiveChunk(player.getUUID(),
                            packet.name(), packet.index(), packet.count(), packet.data());
                    if (full == null) return;   // still assembling, or rejected
                    String stored = ProjectorAssets.store(player.level().getServer(), packet.name(), full);
                    if (stored == null) return;
                    for (ServerPlayer p : player.level().getServer().getPlayerList().getPlayers()) {
                        sendGoboTo(p, stored, full);
                    }
        });

        c2s(UpdateLightPropertiesC2SPacket.ID, UpdateLightPropertiesC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    LuminaryLight.Type type = LuminaryProtocol.enumAt(LuminaryLight.Type.class, packet.typeOrdinal());
                    LuminaryLight.FalloffMethod falloffMethod = LuminaryProtocol.enumAt(
                            LuminaryLight.FalloffMethod.class, packet.falloffMethodOrdinal());
                    LuminaryLight.ShadowMode shadowMode = LuminaryProtocol.enumAt(
                            LuminaryLight.ShadowMode.class, packet.shadowModeOrdinal());
                    if (type == null || falloffMethod == null || shadowMode == null) return;
                    m.getLight(packet.id()).ifPresent(light -> {
                        // Allow lock toggling on a locked light, but reject all other edits.
                        // Notes are exempt from the lock, so only they are taken from the packet.
                        if (light.isLocked() && packet.locked()) {
                            if (!java.util.Objects.equals(light.getNotes(), packet.notes())) {
                                light.setNotes(packet.notes());
                                m.markUpdated(light);
                            } else {
                                sendLightTo(player, light);   // undo a local-only edit
                            }
                            return;
                        }
                        // Not a number or infinity in any value refuses the whole edit; put the
                        // sender's copy back.
                        if (!finiteProperties(packet)) {
                            sendLightTo(player, light);
                            return;
                        }
                        // A name commands can't take, or one another light has in any case, keeps
                        // the old name and the rest still applies. The update sent below puts the
                        // sender's copy right, and a name another light has is named to the sender.
                        if (nameAllowed(m, light, packet.name())) light.setName(packet.name());
                        else tellNameTaken(player, m, light, packet.name());
                        light.setType(type);
                        // Every edit, undo, paste and gizmo move sends the whole set, brightness and
                        // colour included, as the light's base settings. Only one the sender changed
                        // (brightnessEdited, colorEdited) and that differs from the light's base is an
                        // edit: setting it anyway would end a fade or park the light on an unrelated
                        // change, a packet built before a timeline's end, fade or toggle reached the
                        // sender would undo it, and a flicker, pulse or timeline keeps playing on top
                        // of a new base.
                        if (packet.brightnessEdited()
                                && Float.compare(packet.brightness(), light.getBaseBrightness()) != 0) {
                            light.setBaseBrightness(packet.brightness());
                        }
                        if (packet.colorEdited()
                                && (Float.compare(packet.r(), light.getBaseR()) != 0
                                        || Float.compare(packet.g(), light.getBaseG()) != 0
                                        || Float.compare(packet.b(), light.getBaseB()) != 0)) {
                            light.setBaseColor(packet.r(), packet.g(), packet.b());
                        }
                        light.setRadius(packet.radius());
                        light.setGroup(groupFromPacket(light, packet.group()));
                        light.setPersistent(packet.persistent());
                        float dLen = (float) Math.sqrt(packet.dx()*packet.dx() + packet.dy()*packet.dy() + packet.dz()*packet.dz());
                        if (dLen > 1e-6f) {
                            light.setDirection(new net.minecraft.world.phys.Vec3(packet.dx(), packet.dy(), packet.dz()));
                        }
                        light.setAngle(packet.angle());
                        light.setHardness(packet.hardness());
                        light.setFalloffMethod(falloffMethod);
                        light.setFalloffExponent(packet.falloffExponent());
                        light.setSeedSpread(packet.seedSpread());
                        light.setInnerAngle(packet.innerAngle());
                        light.setSurfaceMul(packet.surfaceMul());
                        light.setBrightR(packet.brightR());
                        light.setBrightG(packet.brightG());
                        light.setBrightB(packet.brightB());
                        light.setFogMul(packet.fogMul());
                        light.setAbsoluteMul(packet.absoluteMul());
                        light.setWidth(packet.width());
                        light.setHeight(packet.height());
                        light.setRoll(packet.roll());
                        light.setLocked(packet.locked());
                        light.setNotes(packet.notes());
                        light.setCameraRelative(packet.cameraRelative());
                        light.setBlockShadows(packet.blockShadows());
                        light.setShadowMode(shadowMode);
                        light.setShadowBlockRange(packet.shadowBlockRange());
                        light.setGlassTint(packet.glassTint());
                        light.setFx(packet.fx());
                        m.markUpdated(light);
                        // Mirror render properties to linked partner, unless it is locked
                        if (light.getLinkedLightId() != null) {
                            m.getLight(light.getLinkedLightId()).filter(partner -> !partner.isLocked()).ifPresent(partner -> {
                                mirrorRenderProps(light, partner);
                                m.markUpdated(partner);
                            });
                        }
                    });
        });

        c2s(CreateLightC2SPacket.ID, CreateLightC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    // In the level the player is in, as their client shows only that level's lights.
                    m.createLight(player.position(), net.luminary.util.Dimensions.of(player));
        });

        c2s(CreateProjectorC2SPacket.ID, CreateProjectorC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    LuminaryLight l = m.createLight(m.generateName("proj"), player.position(),
                            net.luminary.util.Dimensions.of(player));
                    l.setType(LuminaryLight.Type.DIRECTIONAL);              // projectors are spotlights
                    l.setDirection(player.getLookAngle());   // aim where the player looks
                    l.setGoboIndex(0);                                      // default gobo (Blinds)
                    m.markUpdated(l);
        });

        c2s(UpdateLightDirectionC2SPacket.ID, UpdateLightDirectionC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    m.getLight(packet.id()).ifPresent(light -> {
                        // Refused, but the sender may already show the change (the gizmo moves its
                        // copy before sending), so put that player's copy back. An aim that is not a
                        // number or is infinite is refused the same way.
                        if (light.isLocked() || !finiteVec(packet.dx(), packet.dy(), packet.dz())) {
                            sendLightTo(player, light);
                            return;
                        }
                        net.minecraft.world.phys.Vec3 dir =
                                new net.minecraft.world.phys.Vec3(packet.dx(), packet.dy(), packet.dz());
                        light.setDirection(dir);
                        // Attached in RELATIVE mode: the edit is meant relative to the entity, so
                        // recapture the entity-local aim; otherwise the next tick snaps it back.
                        if (light.getAttachedEntityId() != null
                                && light.getAttachRot() == net.luminary.light.LuminaryLight.AttachRot.RELATIVE) {
                            net.minecraft.world.entity.Entity e = net.luminary.light.LightFalloffHandler
                                    .findEntity(player.level().getServer(), light.getAttachedEntityId());
                            if (e != null) {
                                light.setAttachRelDir(
                                        net.luminary.light.LightFalloffHandler.worldToYawLocal(dir, e.getYRot()));
                            }
                        }
                        m.markUpdated(light);
                    });
        });

        c2s(UpdateLightDimensionsC2SPacket.ID, UpdateLightDimensionsC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    m.getLight(packet.id()).ifPresent(light -> {
                        // Refused, but the sender may already show the change (the gizmo moves its
                        // copy before sending), so put that player's copy back. A size that is not a
                        // number or is infinite is refused the same way.
                        if (light.isLocked() || !allFinite(packet.width(), packet.height())) {
                            sendLightTo(player, light);
                            return;
                        }
                        light.setWidth(packet.width());
                        light.setHeight(packet.height());
                        m.markUpdated(light);
                    });
        });

        c2s(SetGroupTintC2SPacket.ID, SetGroupTintC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightGroupManager gm = LightGroupManager.get();
                    if (gm == null) return;
                    if (packet.clear()) gm.clearTint(packet.groupName());
                    else {
                        float[] tint = tint(packet.groupName(), packet.r(), packet.g(), packet.b());
                        if (tint == null) return;
                        gm.setTint(packet.groupName(), tint[0], tint[1], tint[2]);
                    }
                    sendSyncGroupData(player.level().getServer());
        });

        c2s(SavePresetC2SPacket.ID, SavePresetC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    PresetManager pm = PresetManager.get();
                    if (pm == null || packet.presetName().isBlank()) return;
                    // Stored as ordinals, so check them here: applying the preset indexes by them.
                    if (LuminaryProtocol.enumAt(LuminaryLight.Type.class, packet.typeOrdinal()) == null
                            || LuminaryProtocol.enumAt(LuminaryLight.FalloffMethod.class,
                                    packet.falloffMethodOrdinal()) == null) return;
                    LightPreset preset = presetFrom(packet);
                    if (preset == null) {
                        // A value that is not a number would stop presets.json saving at all.
                        player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                                "Luminary: the preset was not saved, as one of its values is not a number."));
                        return;
                    }
                    pm.putPreset(preset);
                    sendSyncPresets(player.level().getServer());
        });

        c2s(ApplyPresetC2SPacket.ID, ApplyPresetC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    PresetManager pm = PresetManager.get();
                    LightManager lm  = LightManager.get();
                    if (pm == null || lm == null) return;
                    pm.find(packet.presetName()).ifPresent(preset ->
                            lm.getLight(packet.lightId()).ifPresent(light -> {
                                if (light.isLocked()) return;
                                // A gobo image in this machine's own projectors folder is stored and
                                // sent before the light update, as /luminary light setgobo does.
                                if (!preset.goboFile().isEmpty()) {
                                    ProjectorAssets.importFromConfig(player.level().getServer(), preset.goboFile());
                                }
                                preset.applyTo(light);
                                lm.markUpdated(light);
                            }));
        });

        c2s(DeletePresetC2SPacket.ID, DeletePresetC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    PresetManager pm = PresetManager.get();
                    if (pm == null) return;
                    pm.delete(packet.presetName());
                    sendSyncPresets(player.level().getServer());
        });


        c2s(UpdateLightAnimationC2SPacket.ID, UpdateLightAnimationC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    LuminaryLight.FalloffProfile.Mode newMode = LuminaryProtocol.enumAt(
                            LuminaryLight.FalloffProfile.Mode.class, packet.modeOrdinal());
                    LuminaryLight.FalloffProfile.WaveformType waveform = LuminaryProtocol.enumAt(
                            LuminaryLight.FalloffProfile.WaveformType.class, packet.waveformOrdinal());
                    LuminaryLight.FalloffProfile.EaseCurve easeCurve = LuminaryProtocol.enumAt(
                            LuminaryLight.FalloffProfile.EaseCurve.class, packet.easeCurveOrdinal());
                    if (newMode == null || waveform == null || easeCurve == null) return;
                    m.getLight(packet.id()).ifPresent(light -> {
                        // Refused, but the sender may already show the change, so put that
                        // player's copy back. An amplitude or phase that is not a number or is
                        // infinite is refused the same way.
                        if (light.isLocked() || !allFinite(packet.amplitude(), packet.phaseOffset())) {
                            sendLightTo(player, light);
                            return;
                        }
                        LuminaryLight.FalloffProfile fp = light.getFalloff();
                        // Base must be read BEFORE the mode changes: mid-loop the current brightness
                        // is wave-shifted, and re-capturing it stacks the wave into the base.
                        float stableBase = light.getStableAnimBase();
                        LuminaryLight.FalloffProfile.Mode oldMode = fp.getMode();
                        boolean wasLooping = oldMode == LuminaryLight.FalloffProfile.Mode.FLICKER
                                || oldMode == LuminaryLight.FalloffProfile.Mode.PULSE;
                        float oldBase = fp.getTargetBrightness();
                        LuminaryLight.FalloffProfile.WaveformType oldWave = fp.getWaveformType();
                        float oldPhase = fp.getPhaseOffset();
                        LuminaryLight.FalloffProfile.EaseCurve oldEase = fp.getEaseCurve();
                        // TRIGGERED here is the editor's copy of a fade, sent with a waveform, phase or
                        // ease change. Only the server starts a fade, and this one may have landed by
                        // now, so it changes the style only: the light keeps the mode, amplitude and
                        // period it has here. Set as a mode, it would leave a fade with no ticks or no
                        // length, which never ends or divides by 0.
                        boolean styleOnly = newMode == LuminaryLight.FalloffProfile.Mode.TRIGGERED;
                        if (!styleOnly) {
                            // A preset that turns a fade in flight into a flicker or pulse replaces what
                            // the fade was carrying, as the flicker and pulse commands do.
                            if (oldMode == LuminaryLight.FalloffProfile.Mode.TRIGGERED
                                    && (newMode == LuminaryLight.FalloffProfile.Mode.FLICKER || newMode == LuminaryLight.FalloffProfile.Mode.PULSE)) {
                                light.setPausedFalloff(null);
                            }
                            float oldAmplitude = fp.getAmplitude();
                            fp.setMode(newMode);
                            // The fade is over, so its ticks must not wait for a later TRIGGERED.
                            if (oldMode == LuminaryLight.FalloffProfile.Mode.TRIGGERED) light.setFadeRemainingTicks(0);
                            // Only an amplitude this packet changes is held to 0..2. A waveform, phase
                            // or ease change sends the light's own amplitude back, which the API may
                            // have set past 2 or below 0 (an inverted pulse), and that is kept.
                            if (Float.compare(packet.amplitude(), oldAmplitude) != 0) {
                                fp.setAmplitude(clamp(packet.amplitude(), 0f, AMPLITUDE_MAX));
                            }
                            fp.setPeriodTicks(packet.periodTicks());
                        }
                        fp.setWaveformType(waveform);
                        fp.setPhaseOffset(packet.phaseOffset());
                        fp.setEaseCurve(easeCurve);
                        // A flicker or pulse parked while the light is dark (scene off, group toggled
                        // off, faded out) takes the parts of the style this packet changed, so it
                        // comes back with what the Anim tab shows. Parts left alone stay as they are
                        // there.
                        if (light.getPausedFalloff() != null) light.setStyle(
                                fp.getWaveformType() != oldWave ? fp.getWaveformType() : null,
                                Float.compare(fp.getPhaseOffset(), oldPhase) != 0 ? fp.getPhaseOffset() : Float.NaN,
                                fp.getEaseCurve() != oldEase ? fp.getEaseCurve() : null);
                        LuminaryLight.FalloffProfile.Mode mode = fp.getMode();
                        boolean looping = mode == LuminaryLight.FalloffProfile.Mode.FLICKER
                                || mode == LuminaryLight.FalloffProfile.Mode.PULSE;
                        if (!styleOnly && looping) {
                            fp.setTargetBrightness(stableBase);
                            // It lights the light, so a level a darken remembered is stale, as the
                            // flicker and pulse commands treat it.
                            light.forgetRememberedBrightness();
                        } else if (!styleOnly && wasLooping && oldBase != 0f) {
                            light.setBrightness(oldBase);   // stopping from the editor: un-freeze mid-wave brightness
                        }
                        m.markUpdated(light);
                        if (light.getLinkedLightId() != null) {
                            m.getLight(light.getLinkedLightId()).filter(partner -> !partner.isLocked()).ifPresent(partner -> {
                                LuminaryLight.FalloffProfile pf = partner.getFalloff();
                                LuminaryLight.FalloffProfile.WaveformType partnerWave = pf.getWaveformType();
                                float partnerPhase = pf.getPhaseOffset();
                                LuminaryLight.FalloffProfile.EaseCurve partnerEase = pf.getEaseCurve();
                                // The mode goes across only when this packet set one. A fade is never
                                // copied: the partner has no fade of its own to run, so a TRIGGERED
                                // there would never end. A style-only change stays style only.
                                if (!styleOnly) {
                                    LuminaryLight.FalloffProfile.Mode partnerOld = pf.getMode();
                                    boolean partnerLooped = partnerOld == LuminaryLight.FalloffProfile.Mode.FLICKER
                                            || partnerOld == LuminaryLight.FalloffProfile.Mode.PULSE;
                                    float partnerLevel = partner.steadyLevel();   // before its mode changes
                                    if (partnerOld == LuminaryLight.FalloffProfile.Mode.TRIGGERED && looping) {
                                        partner.setPausedFalloff(null);
                                    }
                                    pf.setMode(mode);
                                    if (partnerOld == LuminaryLight.FalloffProfile.Mode.TRIGGERED) partner.setFadeRemainingTicks(0);
                                    pf.setAmplitude(fp.getAmplitude());   // what the light ended up with, not the packet's

                                    pf.setPeriodTicks(fp.getPeriodTicks());
                                    pf.setTargetBrightness(fp.getTargetBrightness());
                                    if (looping) {
                                        partner.forgetRememberedBrightness();
                                    } else if (partnerLooped) {
                                        // Out of its flicker or pulse at its steady level, not wherever
                                        // the wave had it this tick.
                                        partner.applyLevel(partnerLevel);
                                    }
                                }
                                pf.setWaveformType(fp.getWaveformType());
                                pf.setPhaseOffset(fp.getPhaseOffset());
                                pf.setEaseCurve(fp.getEaseCurve());
                                // The partner's parked flicker or pulse follows the same way.
                                if (partner.getPausedFalloff() != null) partner.setStyle(
                                        pf.getWaveformType() != partnerWave ? pf.getWaveformType() : null,
                                        Float.compare(pf.getPhaseOffset(), partnerPhase) != 0 ? pf.getPhaseOffset() : Float.NaN,
                                        pf.getEaseCurve() != partnerEase ? pf.getEaseCurve() : null);
                                m.markUpdated(partner);
                            });
                        }
                    });
        });

        c2s(AnimateDirectionC2SPacket.ID, AnimateDirectionC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    LuminaryLight.FalloffProfile.EaseCurve ease = LuminaryProtocol.enumAt(
                            LuminaryLight.FalloffProfile.EaseCurve.class, packet.easeCurveOrdinal());
                    // An aim that is not a number or is infinite would turn the light to one.
                    if (m == null || ease == null || !finiteVec(packet.targetX(), packet.targetY(), packet.targetZ())) return;
                    m.getLight(packet.id()).filter(light -> !light.isLocked()).ifPresent(light ->
                            light.startDirectionAnim(new Vec3(packet.targetX(), packet.targetY(), packet.targetZ()),
                                    packet.ticks(), ease));
        });

        c2s(AnimateConeC2SPacket.ID, AnimateConeC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    // An angle that is not a number passes the 1..179 clamp as it is.
                    if (m == null || !allFinite(packet.targetAngle())) return;
                    m.getLight(packet.id()).filter(light -> !light.isLocked()).ifPresent(light ->
                            light.startConeAnim(packet.targetAngle(), packet.ticks()));
        });

        c2s(SetAnimSequenceC2SPacket.ID, SetAnimSequenceC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    m.getLight(packet.id()).ifPresent(light -> {
                        // The timeline window reloads from this copy. A key with a value that is not
                        // a number or is infinite refuses the whole timeline the same way: it would
                        // play as one, and go to lights.json as non-standard JSON.
                        if (light.isLocked() || !packet.valuesFinite()) {
                            sendLightTo(player, light);
                            return;
                        }
                        light.setAnimSequence(packet.toAnimSequence());
                        m.markUpdated(light);
                    });
        });

        c2s(PlayAnimSeqC2SPacket.ID, PlayAnimSeqC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    m.getLight(packet.id()).ifPresent(light -> {
                        if (light.isLocked()) {
                            sendLightTo(player, light);
                            return;
                        }
                        if (packet.play()) light.startAnimSeq();
                        else light.stopAnimSeq();
                        m.markUpdated(light);
                    });
        });

        c2s(SetLightLinkC2SPacket.ID, SetLightLinkC2SPacket.CODEC, (packet, player) -> {
//? if <1.21.11 {
                    if (!player.hasPermissions(2)) return;
//?} else {

                    /*if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return;
*///?}
                    LightManager m = LightManager.get();
                    if (m == null) return;
                    // A light linked to itself would mirror every edit onto itself; the API refuses it too.
                    if (packet.linking() && java.util.Objects.equals(packet.lightId(), packet.targetId())) return;
                    m.getLight(packet.lightId()).ifPresent(light -> {
                        // A locked light, or a locked partner whose link would be cleared, refuses
                        // it. The editor refuses it first, so nothing local needs putting back.
                        LuminaryLight other = packet.linking() ? m.getLight(packet.targetId()).orElse(null) : null;
                        if (lockedInLinkChange(light, other, m) != null) return;
                        if (packet.linking()) {
                            m.getLight(packet.targetId()).ifPresent(target -> {
                                // Break any existing links first
                                clearLinkOf(light, m);
                                clearLinkOf(target, m);
                                light.setLinkedLightId(target.getId());
                                target.setLinkedLightId(light.getId());
                                m.markUpdated(light);
                                m.markUpdated(target);
                            });
                        } else {
                            clearLinkOf(light, m);
                            m.markUpdated(light);
                        }
                    });
        });

//? if fabric {
        for (S2CEntry<?> e : S2C) replayS2C(e);
        for (C2SEntry<?> e : C2S) replayC2S(e);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> onPlayerJoin(handler.player));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> onPlayerLeave(handler.player));
//?}
    }

    /**
     * Both loaders call this when a player joins. Only the stamped light list goes out now, past the
     * gate: every Luminary client reads that stamp first, so an older one reports the version mismatch
     * and skips the rest, and one of this build gets its lights at once. Everything else waits for the
     * client's hello. A client without the channel, so without Luminary, is sent nothing: it could only
     * drop the list, and one over 1 MiB would disconnect it. A list too big for one payload sends as
     * many lights as fit, as the hello's reply carries them all. The list holds the lights of the level
     * the player joins in.
     */
    public static void onPlayerJoin(ServerPlayer joined) {
        if (!hasLightChannel(joined)) return;
        LightManager manager = LightManager.get();
        List<LuminaryLight> lights = manager != null ? manager.lightsIn(joined.level().dimension()) : new ArrayList<>();
        int fit = lightsThatFit(lights, joined.level().registryAccess(), SYNC_LIGHTS_BYTES);
        sendRaw(joined, new SyncLightsS2CPacket(fit == lights.size() ? lights : new ArrayList<>(lights.subList(0, fit))));
    }

    /** Leaves no unfinished gobo upload of the player's in memory. Both loaders call this when a
     *  player leaves. */
    public static void onPlayerLeave(ServerPlayer player) {
        ProjectorAssets.dropUploads(player.getUUID());
    }

    /**
     * A client's hello. A matching one opens the gate and gets the full state; any other is logged
     * once, the gate stays shut for the rest of the connection, and the player stays, without
     * Luminary, and is told in chat. The same on both loaders: a player turned away while still
     * logging in only sees a bare "Disconnected". Only the first hello of a connection counts: a
     * client sends one, so any later one is ignored, whatever its stamp.
     */
    private static void onHello(ServerPlayer player, int stamp) {
        Peer peer = peer(player, true);
        if (peer == null) return;
        // Settled for good by the first hello, so hellos sent over and over can't make the server
        // resend its whole state or fill the log.
        if (peer.state != PeerState.UNKNOWN) return;
        if (stamp == LuminaryProtocol.VERSION) {
            peer.state = PeerState.MATCHED;
            sendFullState(player);
            return;
        }
        peer.state = PeerState.MISMATCHED;
        // Which side is older, with both numbers. Every build that says hello stamps it, so a hello
        // without a readable stamp is from a build that can't be named, not an older one. The log and
        // the chat line say the same.
        int theirs = LuminaryProtocol.protocolOf(stamp);
        net.luminary.LuminaryMod.LOGGER.warn(
                "{}'s client speaks {} and this server speaks protocol {}, so Luminary is off for "
                        + "that connection. Client and server Luminary versions don't match.",
                player.getName().getString(),
                theirs >= 0 ? "Luminary protocol " + theirs : "a Luminary build that can't be identified",
                LuminaryProtocol.protocolOf(LuminaryProtocol.VERSION));
        player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Luminary: "
                + LuminaryProtocol.serverLine(stamp, LuminaryProtocol.ALWAYS_STAMPED,
                        net.luminary.util.Env.modVersion("luminary"), "Luminary is off for you here")));
    }

    /** Everything a client of this build is sent once its hello matches, the lights of its player's
     *  level included. */
    private static void sendFullState(ServerPlayer player) {
        LightManager manager = LightManager.get();
        List<LuminaryLight> overflow = List.of();
        if (manager != null) {
            overflow = sendFittingLights(player, manager.lightsIn(player.level().dimension()));
            sendTo(player, new SyncAmbientS2CPacket(manager.getAmbientOverride()));
            sendTo(player, new SyncPostProcessS2CPacket(
                    manager.getPpExposureBias(), manager.getPpSaturation(),
                    manager.getPpContrast(), manager.getPpBloom()));
            sendTo(player, buildPlayerPpPacket(manager));
            // Unconditional: an empty table is an authoritative CLEAR. The client map is
            // static and survives reconnects, so a restarted (transient) server must be able
            // to flush a stale hidden/recolor left over from the previous session.
            sendPlayerLightsTo(player);
            sendTo(player, new SyncSoloLightS2CPacket(manager.getSoloedLightId()));
        }
        SceneManager sm = SceneManager.get();
        if (sm != null) {
            sendTo(player, SyncScenesS2CPacket.from(sm.getAll()));
            // The blend in effect, so a player joining mid-blend sees what everyone else does.
            // Unconditional, as the solo is: an empty map is an authoritative clear.
            sendTo(player, new SyncBlendOverridesS2CPacket(new java.util.HashMap<>(sm.getBlendWeights())));
        }
        PresetManager pm = PresetManager.get();
        if (pm != null) sendTo(player, SyncPresetsS2CPacket.from(pm.getAll()));
        LightGroupManager gm = LightGroupManager.get();
        if (gm != null) sendTo(player, buildGroupDataPacket(gm));
        // Gobos go after the rest of the state, so a big gobo doesn't hold it up, and before the
        // lights that didn't fit in the light list. An op client shares any gobo such a light uses
        // that the server hasn't sent it yet, so sent after them, the op's own copies would be
        // uploaded over the server's on every join.
        for (Map.Entry<String, byte[]> e : ProjectorAssets.getAll().entrySet()) {
            sendGoboTo(player, e.getKey(), e.getValue());
        }
        for (LuminaryLight l : overflow) sendTo(player, new UpdateLightS2CPacket(l));
    }

    /**
     * Most bytes of lights one SyncLights payload carries. A packet can hold 8 MiB before compression
     * and 2 MiB after it, so this leaves plenty of room.
     */
    static final int SYNC_LIGHTS_BYTES = 1 << 20;

    /**
     * Sends a matched player the whole light list, which replaces every light their client holds: those
     * of {@code lights} in the level the player is in, the rest left out. A list too big for one
     * payload goes as a SyncLights with as many lights as fit, then one UpdateLight for each of the
     * rest, which the client adds to the list it has just been sent.
     */
    public static void sendSyncLights(ServerPlayer player, List<LuminaryLight> lights) {
        List<LuminaryLight> shown = new ArrayList<>();
        for (LuminaryLight l : lights) if (sees(player, l)) shown.add(l);
        for (LuminaryLight l : sendFittingLights(player, shown)) sendTo(player, new UpdateLightS2CPacket(l));
    }

    /** Sends a matched player a SyncLights holding as many of {@code lights} as fit, and returns the
     *  rest, for the caller to send as UpdateLight. Records the player's level as the one their client
     *  holds the lights of. Nothing for a player whose hello didn't match. */
    private static List<LuminaryLight> sendFittingLights(ServerPlayer player, List<LuminaryLight> lights) {
        if (!isMatched(player)) return List.of();
        Peer peer = peer(player, false);
        if (peer != null) peer.syncedDimension = player.level().dimension();
        int fit = lightsThatFit(lights, player.level().registryAccess(), SYNC_LIGHTS_BYTES);
        if (fit == lights.size()) {
            sendTo(player, new SyncLightsS2CPacket(lights));
            return List.of();
        }
        sendTo(player, new SyncLightsS2CPacket(new ArrayList<>(lights.subList(0, fit))));
        return new ArrayList<>(lights.subList(fit, lights.size()));
    }

    /**
     * How many lights from the start of {@code lights} fit in {@code budget} bytes as the light list
     * writes them. Always at least one, so a single light bigger than that still goes.
     */
    static int lightsThatFit(List<LuminaryLight> lights, net.minecraft.core.RegistryAccess registries, int budget) {
        RegistryFriendlyByteBuf scratch = new RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), registries);
        try {
            long used = 0;
            for (int i = 0; i < lights.size(); i++) {
                scratch.clear();
                LuminaryLight.write(lights.get(i), scratch);
                used += scratch.writerIndex();
                if (used > budget && i > 0) return i;
            }
            return lights.size();
        } finally {
            scratch.release();
        }
    }

    /** S2C payloads allow ~1MB; split a shared gobo into chunks under that. */
    private static final int GOBO_S2C_CHUNK = 900_000;

    /**
     * Sends one player, if their hello matched, a gobo image: the file's bytes under its stored file
     * name, in pieces of at most 900,000 bytes. Stores and saves nothing. Call on the server thread.
     */
    public static void sendGoboTo(ServerPlayer player, String name, byte[] data) {
        int count = (data.length + GOBO_S2C_CHUNK - 1) / GOBO_S2C_CHUNK;
        for (int i = 0; i < count; i++) {
            int off = i * GOBO_S2C_CHUNK;
            int len = Math.min(GOBO_S2C_CHUNK, data.length - off);
            byte[] part = new byte[len];
            System.arraycopy(data, off, part, 0, len);
            sendTo(player, new GoboChunkS2CPacket(name, i, count, part));
        }
    }

    /**
     * True when {@code player} is in the level {@code light} belongs to, so their client should hold
     * it. Read at the time of sending; a client whose player has just changed level gets the new
     * level's list from {@link #resyncDimensions}.
     * <p>
     * A player asked about while in another level than the one their client was last sent the list of
     * has that record cleared, so the next {@link #resyncDimensions} sends their level's whole list even
     * when they are back in the old level by then: a light sent to them on the way through, from a level
     * they have left, is then dropped.
     */
    public static boolean sees(ServerPlayer player, LuminaryLight light) {
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> now = player.level().dimension();
        Peer peer = peer(player, false);
        if (peer != null && peer.syncedDimension != null && !now.equals(peer.syncedDimension)) peer.syncedDimension = null;
        return now.equals(light.getDimension());
    }

    /**
     * Sends one player one light: its full state when they are in its level, or, for a client that
     * holds a light from the level it has just left, a RemoveLight. Puts a sender's copy right after
     * a refused edit. Nothing for a player whose hello didn't match.
     */
    public static void sendLightTo(ServerPlayer player, LuminaryLight light) {
        if (sees(player, light)) sendTo(player, new UpdateLightS2CPacket(light));
        else sendTo(player, new RemoveLightS2CPacket(light.getId()));
    }

    /**
     * When the light is in another level than the one clients were last sent it in, tells every
     * matched player outside its new level to drop it (a client that never had it ignores that), then
     * records the new level. Every add and update goes through here, so a light moved by a command,
     * the API, its entity or a scene leaves the old level's clients on its next sync.
     */
    private static void announce(MinecraftServer server, LuminaryLight light) {
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> was = light.getAnnouncedDimension();
        if (was != null && !was.equals(light.getDimension())) {
            RemoveLightS2CPacket remove = new RemoveLightS2CPacket(light.getId());
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (!sees(player, light)) sendTo(player, remove);
            }
        }
        light.setAnnouncedDimension(light.getDimension());
    }

    /**
     * Sends a new light to every player whose hello matched and who is in its level. Only sends:
     * {@link LightManager#addLight} stores it and marks it to be saved. Server thread only.
     */
    public static void sendAddLight(MinecraftServer server, LuminaryLight light) {
        announce(server, light);
        AddLightS2CPacket packet = new AddLightS2CPacket(light);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (sees(player, light)) sendTo(player, packet);
        }
    }

    /**
     * Sends one light's full state to every player whose hello matched and who is in its level,
     * replacing their copy; a client without it adds it. When the light has moved to another level,
     * the players outside it are told to drop it first. Only sends: after an edit call
     * {@link LightManager#markUpdated}, which also marks it to be saved and tells API listeners.
     * Server thread only.
     */
    public static void sendUpdateLight(MinecraftServer server, LuminaryLight light) {
        announce(server, light);
        UpdateLightS2CPacket packet = new UpdateLightS2CPacket(light);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (sees(player, light)) sendTo(player, packet);
        }
    }

    /**
     * Sends each matched player whose level is not the one their client holds the lights of that
     * level's whole light list. {@code LuminaryMod.onServerTick} calls it at the start of every
     * server tick, which catches every way a player changes level (portals, teleports, respawns, the
     * End credits, other mods) on both loaders. A client leaving a level already drops its own
     * shadow and buffer state. Server thread only.
     */
    public static void resyncDimensions(MinecraftServer server) {
        LightManager manager = LightManager.get();
        if (manager == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Peer peer = peer(player, false);
            if (peer == null || peer.state != PeerState.MATCHED) continue;
            net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> now = player.level().dimension();
            if (now.equals(peer.syncedDimension)) continue;
            sendSyncLights(player, manager.lightsIn(now));
        }
    }

    /**
     * Tells every player whose hello matched to drop a light. Only sends:
     * {@link LightManager#removeLight} deletes it. Server thread only.
     */
    public static void sendRemoveLight(MinecraftServer server, UUID id) {
        RemoveLightS2CPacket packet = new RemoveLightS2CPacket(id);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sendTo(player, packet);
        }
    }

    /**
     * Sends the global grade (exposure bias, saturation, contrast, bloom) to every player whose hello
     * matched. Only sends: {@link LightManager#setPostProcess} stores it and marks it to be saved.
     * Server thread only.
     */
    public static void sendSyncPostProcess(MinecraftServer server, float exp, float sat, float con, float blm) {
        // ALWAYS the global grade, to everyone. Each client applies its own override (from the
        // synced table) on top locally. Keeping this channel pure globals means the editor's
        // Global tab can never mistake someone's override for the global values.
        SyncPostProcessS2CPacket packet = new SyncPostProcessS2CPacket(exp, sat, con, blm);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sendTo(player, packet);
        }
    }

    private static SyncPlayerPostProcessS2CPacket buildPlayerPpPacket(LightManager m) {
        List<SyncPlayerPostProcessS2CPacket.Entry> entries = new java.util.ArrayList<>();
        for (Map.Entry<UUID, LightManager.PlayerPp> e : m.getAllPlayerPp().entrySet()) {
            LightManager.PlayerPp pp = e.getValue();
            entries.add(new SyncPlayerPostProcessS2CPacket.Entry(e.getKey(), pp.name(),
                    pp.exposureBias(), pp.saturation(), pp.contrast(), pp.bloom()));
        }
        return new SyncPlayerPostProcessS2CPacket(entries);
    }

    /** Sends one player their per-light render overrides (their complete table, every time). */
    public static void sendPlayerLightsTo(MinecraftServer server, UUID playerId) {
        if (server == null) return;
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player == null) return;   // offline: the table is sent in full when their hello next matches
        sendPlayerLightsTo(player);
    }

    /**
     * Sends one player, if their hello matched, their own whole table of per-light overrides; an empty
     * one clears what they had. The table is held in memory and never saved. Server thread only.
     */
    public static void sendPlayerLightsTo(ServerPlayer player) {
        LightManager m = LightManager.get();
        if (m == null) return;
        List<SyncPlayerLightsS2CPacket.Entry> entries = new java.util.ArrayList<>();
        for (Map.Entry<UUID, LightManager.PlayerLight> e : m.getPlayerLights(player.getUUID()).entrySet()) {
            LightManager.PlayerLight o = e.getValue();
            entries.add(new SyncPlayerLightsS2CPacket.Entry(e.getKey(),
                    o.r() != null, o.r() != null ? o.r() : 0f,
                    o.g() != null ? o.g() : 0f, o.b() != null ? o.b() : 0f,
                    o.brightness() != null, o.brightness() != null ? o.brightness() : 0f,
                    o.hidden()));
        }
        sendTo(player, new SyncPlayerLightsS2CPacket(entries));
    }

    /** Broadcasts the whole override table so every open editor lists it. */
    public static void sendSyncPlayerPostProcess(MinecraftServer server) {
        if (server == null) return;
        LightManager m = LightManager.get();
        if (m == null) return;
        SyncPlayerPostProcessS2CPacket packet = buildPlayerPpPacket(m);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sendTo(player, packet);
        }
    }

    /**
     * Sends the world's ambient, as given, to every player whose hello matched. Only sends:
     * {@link LightManager#setAmbientOverride} clamps it, stores it and marks it to be saved. Server
     * thread only.
     */
    public static void sendSyncAmbient(MinecraftServer server, float value) {
        SyncAmbientS2CPacket packet = new SyncAmbientS2CPacket(value);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sendTo(player, packet);
        }
    }

    /**
     * Sends every scene to every player whose hello matched, replacing their list; callers send it after
     * a scene changes. Does not save, and does nothing with no server running. Server thread only.
     */
    public static void sendSyncScenes(MinecraftServer server) {
        SceneManager sm = SceneManager.get();
        if (sm == null) return;
        SyncScenesS2CPacket packet = SyncScenesS2CPacket.from(sm.getAll());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sendTo(player, packet);
        }
    }

    /**
     * Tells every player whose hello matched which light is soloed, or with null that none is. Only
     * sends: callers also use {@link LightManager#setSoloedLightId}. Never saved. Server thread only.
     */
    public static void sendSoloLight(MinecraftServer server, UUID soloedId) {
        SyncSoloLightS2CPacket packet = new SyncSoloLightS2CPacket(soloedId);
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            sendTo(player, packet);
    }

    /**
     * Sends a scene blend's brightness weights, keyed by light id, to every player whose hello matched;
     * an empty map ends the blend. Only sends and never saves: {@link SceneManager#setBlend} keeps the
     * blend for players who join later, and {@link SceneManager#clearBlend} drops it. Server thread only.
     */
    public static void sendBlendOverrides(MinecraftServer server, Map<UUID, Float> overrides) {
        SyncBlendOverridesS2CPacket packet = new SyncBlendOverridesS2CPacket(overrides);
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            sendTo(player, packet);
    }

    /**
     * Sends every group tint, group parent and exclusive set to every player whose hello matched,
     * replacing theirs; callers send it after one changes. Does not save, and does nothing with no
     * server running. Server thread only.
     */
    public static void sendSyncGroupData(MinecraftServer server) {
        LightGroupManager gm = LightGroupManager.get();
        if (gm == null) return;
        SyncGroupDataS2CPacket packet = buildGroupDataPacket(gm);
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            sendTo(player, packet);
    }

    private static SyncGroupDataS2CPacket buildGroupDataPacket(LightGroupManager gm) {
        return new SyncGroupDataS2CPacket(
                new java.util.LinkedHashMap<>(gm.getAllTints()),
                new java.util.LinkedHashMap<>(gm.getAllParents()),
                new java.util.LinkedHashMap<>(gm.getAllExclusiveSets()));
    }

    /**
     * A payload stamped with another protocol, or one that failed its bounds checks: skipped, never a
     * disconnect. A mismatch is logged once per connection so one client can't fill the log, and the
     * player is told once per connection that their edits are ignored, which side is older and both
     * protocol numbers. A preset save tells them on every press instead. In practice only clients from
     * before protocol 6 get here: later ones send nothing to a server whose light list didn't match.
     */
    private static void refuseMismatched(ServerPlayer player, CustomPacketPayload packet, int stamp) {
        if (stamp == LuminaryProtocol.MALFORMED) return;   // its decoder has already warned
        boolean presetSave = packet instanceof SavePresetC2SPacket;
        Peer peer = peer(player, true);
        if (peer != null && !peer.refusalLogged) {
            peer.refusalLogged = true;
            net.luminary.LuminaryMod.LOGGER.warn(
                    "Ignored a {} payload from {}: their client sent {} and this server speaks protocol {}. "
                            + "Client and server Luminary versions don't match.",
                    packet.type().id(), player.getName().getString(),
                    LuminaryProtocol.describeStamp(stamp, presetSave
                            ? LuminaryProtocol.PRESETS_STAMPED_SINCE : LuminaryProtocol.C2S_STAMPED_SINCE),
                    LuminaryProtocol.protocolOf(LuminaryProtocol.VERSION));
        }
        // Every time, since each one is the player pressing Save and seeing nothing happen. It stands
        // in for the line below, so the first refusal never gives two lines.
        if (presetSave) {
            if (peer != null) peer.refusalTold = true;
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Luminary: "
                    + LuminaryProtocol.serverLine(stamp, LuminaryProtocol.PRESETS_STAMPED_SINCE,
                            net.luminary.util.Env.modVersion("luminary"), "the preset was not saved")));
            return;
        }
        // Once a connection, so a slider drag can't fill the chat. A client whose hello didn't match
        // was told then.
        if (peer == null || peer.refusalTold || peer.state == PeerState.MISMATCHED) return;
        peer.refusalTold = true;
        player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Luminary: "
                + LuminaryProtocol.serverLine(stamp, LuminaryProtocol.C2S_STAMPED_SINCE,
                        net.luminary.util.Env.modVersion("luminary"), "your Luminary edits are ignored here")));
    }

    /**
     * Sends every preset to every player whose hello matched, replacing their list; callers send it
     * after one is saved, renamed or deleted. Does not save, and does nothing with no server running.
     * Server thread only.
     */
    public static void sendSyncPresets(MinecraftServer server) {
        PresetManager pm = PresetManager.get();
        if (pm == null) return;
        SyncPresetsS2CPacket packet = SyncPresetsS2CPacket.from(pm.getAll());
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            sendTo(player, packet);
    }

    /** True when every value is a number and not infinite. */
    static boolean allFinite(float... values) {
        for (float v : values) if (!Float.isFinite(v)) return false;
        return true;
    }

    /** True when all three parts of a vector are numbers and not infinite. */
    static boolean finiteVec(double x, double y, double z) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
    }

    /**
     * True when the player with this id has joined this server, as {@code /luminary pp} requires
     * before it keeps an override for them: online now, already holding an override, or with a
     * saved player file in this world.
     */
    static boolean hasJoined(MinecraftServer server, LightManager m, UUID id) {
        if (id == null || server == null) return false;
        return server.getPlayerList().getPlayer(id) != null
                || m.getPlayerPp(id) != null
                || java.nio.file.Files.exists(server
                        .getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR)
                        .resolve(id + ".dat"));
    }

    /** True when every float in a property packet is a number and not infinite. */
    static boolean finiteProperties(UpdateLightPropertiesC2SPacket p) {
        return allFinite(p.r(), p.g(), p.b(), p.brightness(), p.radius(), p.dx(), p.dy(), p.dz(), p.angle(),
                p.hardness(), p.falloffExponent(), p.seedSpread(), p.innerAngle(), p.surfaceMul(),
                p.brightR(), p.brightG(), p.brightB(), p.fogMul(), p.width(), p.height(), p.roll(),
                p.absoluteMul(), p.shadowBlockRange(), p.glassTint());
    }

    /**
     * True when a property packet may give {@code light} the name {@code name}: it is the light's own
     * name, or a valid one ({@link LightNames}) that no other light has in any case, as the rename
     * command checks. The light's own name in another case is allowed.
     */
    static boolean nameAllowed(LightManager m, LuminaryLight light, String name) {
        if (name == null) return false;
        if (name.equals(light.getName())) return true;
        if (!LightNames.isValid(name)) return false;
        for (LuminaryLight other : m.getAllLights()) {
            if (!other.getId().equals(light.getId()) && other.getName().equalsIgnoreCase(name)) return false;
        }
        return true;
    }

    /**
     * Tells the sender of a property packet that {@code name} is another light's, with that light's
     * dimension: their editor lists only the lights of their own, so it can't say so itself, and the
     * name field would just go back. Nothing for a name refused for another reason.
     */
    private static void tellNameTaken(ServerPlayer player, LightManager m, LuminaryLight light, String name) {
        if (name == null) return;
        for (LuminaryLight other : m.getAllLights()) {
            if (other.getId().equals(light.getId()) || !other.getName().equalsIgnoreCase(name)) continue;
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal("Luminary: a light named '"
                    + other.getName() + "' already exists (in " + net.luminary.util.Dimensions.shortName(other.getDimension())
                    + "), so '" + light.getName() + "' keeps its name."));
            return;
        }
    }

    /**
     * The group a property packet leaves {@code light} in: none for an empty name or a word for no
     * group ({@link LightNames#meansNoGroup}), the packet's group when it is the light's own or a valid
     * name ({@link LightNames}), else the group the light has.
     */
    static String groupFromPacket(LuminaryLight light, String group) {
        if (group == null || group.isEmpty() || LightNames.meansNoGroup(group)) return null;
        if (group.equals(light.getGroup()) || LightNames.isValid(group)) return group;
        return light.getGroup();
    }

    // The post-process commands' limits.
    private static final float EXPOSURE_LIMIT = 10f;
    private static final float GRADE_MAX = 10f;
    /** The flicker and pulse commands' largest amplitude. */
    private static final float AMPLITUDE_MAX = 2f;

    /**
     * A grade from a packet as {exposure, saturation, contrast, bloom}, clamped to the post-process
     * commands' limits, or null when any value is not a number or is infinite.
     */
    static float[] grade(float exposureBias, float saturation, float contrast, float bloom) {
        if (!allFinite(exposureBias, saturation, contrast, bloom)) return null;
        return new float[] {
                clamp(exposureBias, -EXPOSURE_LIMIT, EXPOSURE_LIMIT), clamp(saturation, 0f, GRADE_MAX),
                clamp(contrast, 0f, GRADE_MAX), clamp(bloom, 0f, GRADE_MAX)};
    }

    /**
     * A group tint from a packet, each channel clamped to 0..1 as the tint command reads colours, or
     * null when a value is not a number or is infinite, or the group name is neither valid
     * ({@link LightNames}) nor one a light already has.
     */
    static float[] tint(String group, float r, float g, float b) {
        if (!allFinite(r, g, b) || group == null) return null;
        if (LightNames.groupProblem(group) != null) {
            LightManager m = LightManager.get();
            if (m == null || m.getAllLights().stream().noneMatch(l -> group.equals(l.getGroup()))) return null;
        }
        return new float[] {clamp(r, 0f, 1f), clamp(g, 0f, 1f), clamp(b, 0f, 1f)};
    }

    /**
     * The preset a save packet describes, or null when any value is not a number or is infinite: it
     * would go to presets.json as a bare NaN or Infinity, which is not standard JSON, and a light
     * ignores it. Values are clamped to the ranges a light
     * keeps them in, so the preset holds what {@code /luminary preset save} would take from a light.
     * The caller checks the name and the ordinals.
     */
    static LightPreset presetFrom(SavePresetC2SPacket p) {
        if (!allFinite(p.r(), p.g(), p.b(), p.brightness(), p.radius(), p.dx(), p.dy(), p.dz(), p.angle(),
                p.innerAngle(), p.hardness(), p.falloffExponent(), p.seedSpread(), p.surfaceMul(),
                p.brightR(), p.brightG(), p.brightB(), p.fogMul(), p.absoluteMul(),
                p.width(), p.height(), p.roll(), p.glassTint())) return null;
        LightPreset preset = new LightPreset();
        preset.name = p.presetName().trim();
        preset.typeOrdinal = p.typeOrdinal();
        preset.r = p.r(); preset.g = p.g(); preset.b = p.b();
        preset.brightness = p.brightness();
        preset.radius = Math.max(0f, p.radius());
        preset.dx = p.dx(); preset.dy = p.dy(); preset.dz = p.dz();
        preset.angle = clamp(p.angle(), 1f, 179f);
        preset.innerAngle = clamp(p.innerAngle(), 0f, preset.angle);
        preset.falloffMethodOrdinal = p.falloffMethodOrdinal();
        preset.hardness = clamp(p.hardness(), 0f, 1f);
        preset.falloffExponent = Math.max(0.1f, p.falloffExponent());
        preset.seedSpread = Math.max(0f, p.seedSpread());
        preset.surfaceMul = Math.max(0f, p.surfaceMul());
        preset.brightR = Math.max(0f, p.brightR());
        preset.brightG = Math.max(0f, p.brightG());
        preset.brightB = Math.max(0f, p.brightB());
        preset.fogMul = Math.max(0f, p.fogMul());
        preset.absoluteMul = clamp(p.absoluteMul(), 0f, 1f);
        preset.width = Math.max(0f, p.width());
        preset.height = Math.max(0f, p.height());
        preset.roll = p.roll();
        // At 0 a light reads its glass tint as never set, which is the default.
        preset.glassTint = p.glassTint() <= 0.001f ? LightPreset.DEFAULT_GLASS_TINT : clamp(p.glassTint(), 0.01f, 3f);
        // A payload with no gobo saves a preset that leaves a light's gobo alone, as an old one does.
        if (p.goboName() != null) {
            preset.goboIndex = p.goboIndex() >= -1 && p.goboIndex() <= 3 ? p.goboIndex() : -1;
            preset.goboName = p.goboName();
        }
        return preset;
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    /**
     * Copies the render settings a linked pair shares from {@code src} to {@code dst}: colour, the
     * brightness, radius, falloff, both cones (the inner one kept inside the outer), the surface, fog
     * and absolute multipliers, bright RGB, size, roll and the flicker or pulse. Type, position, aim,
     * group and the rest stay as they are. The caller checks {@code dst} isn't locked.
     * <p>
     * The brightness is {@code src}'s steady level, never a sample from the middle of a wave or a
     * fade, and it is set on {@code dst} as an explicit set is, so a fade {@code dst} has in flight
     * stops. A fade is never copied. {@code dst} ends up with a copy of {@code src}'s flicker or pulse:
     * running around that level when it runs on {@code src}, or when a fade in flight on {@code src}
     * carries it and the level is not 0, as an explicit set on {@code src} would bring it back;
     * otherwise parked, as a group toggle or darken left it on {@code src}. With none on {@code src},
     * {@code dst} has none either.
     */
    public static void mirrorRenderProps(LuminaryLight src, LuminaryLight dst) {
        float level = src.steadyLevel();
        LuminaryLight.FalloffProfile effect = src.steadyEffect();   // a copy, or null
        LuminaryLight.FalloffProfile.Mode srcMode = src.getFalloff().getMode();
        boolean runs = srcMode == LuminaryLight.FalloffProfile.Mode.FLICKER
                || srcMode == LuminaryLight.FalloffProfile.Mode.PULSE
                || (srcMode == LuminaryLight.FalloffProfile.Mode.TRIGGERED && src.getFadeRemainingTicks() > 0
                        && src.getPausedFalloff() != null && level != 0f);
        dst.setBaseColor(src.getBaseR(), src.getBaseG(), src.getBaseB());
        dst.applyLevel(level);
        dst.setRadius(src.getRadius());
        dst.setHardness(src.getHardness());
        dst.setFalloffMethod(src.getFalloffMethod());
        dst.setFalloffExponent(src.getFalloffExponent());
        dst.setSeedSpread(src.getSeedSpread());
        dst.setAngle(src.getAngle());
        dst.setInnerAngle(Math.min(src.getInnerAngle(), dst.getAngle()));
        dst.setSurfaceMul(src.getSurfaceMul());
        dst.setBrightR(src.getBrightR());
        dst.setBrightG(src.getBrightG());
        dst.setBrightB(src.getBrightB());
        dst.setFogMul(src.getFogMul());
        dst.setAbsoluteMul(src.getAbsoluteMul());
        dst.setWidth(src.getWidth());
        dst.setHeight(src.getHeight());
        dst.setRoll(src.getRoll());
        // dst's own flicker or pulse, running or parked, gives way to the copy. Its level stays the
        // one just set, as applyLevel moved a running one onto it.
        dst.stopFalloffAnim();
        LuminaryLight.FalloffProfile.Mode mode = effect == null ? null : effect.getMode();
        if (mode != LuminaryLight.FalloffProfile.Mode.FLICKER && mode != LuminaryLight.FalloffProfile.Mode.PULSE) return;
        if (runs) {
            if (level != 0f) effect.setTargetBrightness(level);
            dst.setFalloff(effect);
        } else {
            dst.setPausedFalloff(effect);
        }
    }

    /**
     * Clears a light's link and the link back on its partner. The partner is marked to be saved and sent
     * to every player whose hello matched; the caller does that for {@code light}. Locks are not checked
     * here: call {@link #lockedInLinkChange} first. Server thread only.
     */
    public static void clearLinkPublic(LuminaryLight light, LightManager m) { clearLinkOf(light, m); }

    /**
     * The first locked light a link or unlink would change: {@code light}, {@code other} (null for an
     * unlink) and the partner each is linked to now, whose link is cleared as well. Null when none is
     * locked. A locked light refuses a link change, as it refuses every other edit.
     */
    public static LuminaryLight lockedInLinkChange(LuminaryLight light, LuminaryLight other, LightManager m) {
        for (LuminaryLight l : new LuminaryLight[] { light, other }) {
            if (l == null) continue;
            if (l.isLocked()) return l;
            UUID partnerId = l.getLinkedLightId();
            if (partnerId == null) continue;
            java.util.Optional<LuminaryLight> partner = m.getLight(partnerId);
            if (partner.isPresent() && partner.get().isLocked()) return partner.get();
        }
        return null;
    }

    private static void clearLinkOf(LuminaryLight light, LightManager m) {
        UUID partnerId = light.getLinkedLightId();
        light.setLinkedLightId(null);
        if (partnerId != null) {
            m.getLight(partnerId).ifPresent(partner -> {
                partner.setLinkedLightId(null);
                m.markUpdated(partner);
            });
        }
    }
}
