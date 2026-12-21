package net.luminary.network;

//? if fabric {
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
//?}
import net.luminary.network.packets.CreateLightC2SPacket;
import net.luminary.network.packets.HelloC2SPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Loader-neutral client networking: S2C handler registration and C2S sends. Handlers
 * always run on the client thread. On fabric each handler registers directly; on
 * NeoForge they collect here and LuminaryPackets' registrar dispatches back through
 * {@code dispatch}, which only exists there.
 * <p>
 * Sends are gated on the server's protocol: nothing but the hello goes out until a light payload
 * with this build's stamp has come from the server, and nothing at all once one with another stamp
 * has, so a server on another version is never sent a payload it cannot read. A send the gate drops
 * tells the player why (see {@link #toServer}), so a send not made by the player, such as
 * {@code ClientActions}' settings report, must check {@link #serverMatched} first.
 */
public final class ClientNet {

    private ClientNet() {}

    // What this client has seen of the server's protocol on the current connection.
    private enum ServerState { UNKNOWN, MATCHED, MISMATCHED }

    private static volatile ServerState serverState = ServerState.UNKNOWN;
    private static volatile boolean helloSent = false;
    // The stamp on the mismatched light payload, or 0 while none has come.
    private static volatile int serverStamp = 0;

    /** True once a light payload with this build's stamp has come from the current server, so
     *  sends go through. */
    public static boolean serverMatched() {
        return serverState == ServerState.MATCHED;
    }

    /** True once a light payload with another build's stamp has come from the current server: its
     *  lights are off for this client and nothing is sent to it for the rest of the connection. */
    public static boolean serverMismatched() {
        return serverState == ServerState.MISMATCHED;
    }

    /** The stamp on the current server's mismatched light payload, for {@link LuminaryProtocol#protocolOf}
     *  and the mismatch lines there, or 0 while none has come. */
    public static int serverStamp() {
        return serverStamp;
    }

    /** Forgets the last server's protocol; called on joining and on leaving a server. */
    public static void reset() {
        serverState = ServerState.UNKNOWN;
        serverStamp = 0;
        helloSent = false;
    }

    /**
     * Records the stamp on a light payload from the server. The first matching one lets sends through,
     * a mismatched one stops them for the rest of the connection, and either way the hello goes out
     * here if joining could not send it.
     */
    public static void onServerStamp(int stamp) {
        if (stamp != LuminaryProtocol.VERSION) {
            serverStamp = stamp;
            serverState = ServerState.MISMATCHED;
        } else if (serverState == ServerState.UNKNOWN) {
            serverState = ServerState.MATCHED;
        }
        sayHello();
    }

    /**
     * Sends this client's hello once per connection, and only to a server that has the channel for it,
     * so a server without Luminary, or with a build from before the hello, never receives it.
     */
    public static void sayHello() {
        if (helloSent || !serverHasHello()) return;
        helloSent = true;
        send(new HelloC2SPacket());
    }

    /** True when the server takes a hello. It then answers one that doesn't match with a chat line of
     *  its own, so this client doesn't need to say it as well. */
    public static boolean serverHasHello() {
//? if fabric {
        return ClientPlayNetworking.canSend(HelloC2SPacket.ID);
//?} else {
        /*net.minecraft.client.multiplayer.ClientPacketListener connection =
                net.minecraft.client.Minecraft.getInstance().getConnection();
        return connection != null && connection.hasChannel(HelloC2SPacket.ID);
*///?}
    }

    /** True when the server has Luminary at all, of any version: it takes the create_light payload,
     *  which 0.18.6 and every later build have. False on a server without Luminary. */
    public static boolean serverHasLuminary() {
//? if fabric {
        return ClientPlayNetworking.canSend(CreateLightC2SPacket.ID);
//?} else {
        /*net.minecraft.client.multiplayer.ClientPacketListener connection =
                net.minecraft.client.Minecraft.getInstance().getConnection();
        return connection != null && connection.hasChannel(CreateLightC2SPacket.ID);
*///?}
    }

//? if neoforge {
    /*private static final Map<CustomPacketPayload.Type<?>, Consumer<? extends CustomPacketPayload>> HANDLERS =
            new HashMap<>();
*///?}

    /**
     * Registers this client's handler for one server to client payload; it runs on the client thread.
     * On Fabric it registers with Fabric's networking at once, so the payload type must already be
     * registered ({@link LuminaryPackets#register} does that first). On NeoForge it is kept here for
     * {@code dispatch}. Call once per payload, at client start.
     */
    public static <T extends CustomPacketPayload> void on(CustomPacketPayload.Type<T> id, Consumer<T> handler) {
//? if fabric {
        ClientPlayNetworking.registerGlobalReceiver(id, (packet, context) ->
                context.client().execute(() -> handler.accept(packet)));
//?} else {
        /*HANDLERS.put(id, handler);
*///?}
    }

//? if neoforge {
    /*/^* NeoForge only: hands a payload to the handler {@link #on} registered for its type, and drops
     *  one with no handler. {@code LuminaryPackets} calls it on the client thread. ^/
    @SuppressWarnings("unchecked")
    public static <T extends CustomPacketPayload> void dispatch(T payload) {
        Consumer<T> handler = (Consumer<T>) HANDLERS.get(payload.type());
        if (handler != null) handler.accept(payload);
    }
*///?}

    /**
     * Sends a payload to the server once a light payload with this build's stamp has come from it, and
     * returns true. Before that, or for a server on another protocol, the payload is dropped, the player
     * is told why ({@code LuminaryModClient.editNotSent}) and this returns false. Callers may ignore the
     * result. A send not made by the player must check {@link #serverMatched} first, as
     * {@code ClientActions.tick} does, or the player is told about a send they never made.
     */
    public static boolean toServer(CustomPacketPayload payload) {
        if (serverState == ServerState.MATCHED) {
            send(payload);
            return true;
        }
        net.luminary.LuminaryModClient.editNotSent();
        return false;
    }

    private static void send(CustomPacketPayload payload) {
//? if fabric {
        ClientPlayNetworking.send(payload);
//?} else if <1.21.7 {
        /*net.neoforged.neoforge.network.PacketDistributor.sendToServer(payload);
*///?} else {
        /*net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(payload);
*///?}
    }
}
