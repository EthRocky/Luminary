package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, from any player (no permission needed): the client's protocol stamp. Sent once a
 * connection, on joining a server that has this channel, or when the first light payload arrives if
 * joining could not send it. It is the one client payload outside the gate: a matching stamp lets
 * the player through and the server sends its full state, and any other stamp gets one chat line
 * and nothing more for the rest of the connection (see {@link net.luminary.network.LuminaryPackets}).
 * The client in turn holds back every other payload until a light payload from the server carries
 * this build's stamp (see {@link net.luminary.network.ClientNet}).
 * <p>
 * Its id and its leading stamp must never change, so any two builds from protocol 6 on can read each
 * other's hello. A later build may append fields after the stamp; the decoder skips anything past it.
 */
public record HelloC2SPacket(int protocol) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<HelloC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "hello"));

    public static final StreamCodec<RegistryFriendlyByteBuf, HelloC2SPacket> CODEC =
            StreamCodec.ofMember(HelloC2SPacket::encode, HelloC2SPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public HelloC2SPacket() {
        this(LuminaryProtocol.VERSION);
    }

    private static void encode(HelloC2SPacket p, RegistryFriendlyByteBuf buf) {
        buf.writeInt(p.protocol());
    }

    private static HelloC2SPacket decode(RegistryFriendlyByteBuf buf) {
        // A payload too short for a stamp reads as 0, which never matches.
        int stamp = buf.readableBytes() >= Integer.BYTES ? buf.readInt() : 0;
        buf.skipBytes(buf.readableBytes());
        return new HelloC2SPacket(stamp);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
