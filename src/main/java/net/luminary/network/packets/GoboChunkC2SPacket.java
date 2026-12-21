package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): one numbered piece of
 * a custom gobo image. A client to server payload cannot pass 32767 bytes, so the client sends the
 * file in 28,000-byte pieces. Sent when an operator picks or saves a custom gobo in the editor, and
 * once a session when a light update names a custom gobo this client holds in
 * {@code config/luminary/projectors} and the server has not sent. The server joins each player's
 * pieces, drops an image over {@code maxGoboUploadBytes} from {@code config/luminary-server.json},
 * saves the rest in the world's {@code luminary/projectors} folder and sends it to every client as
 * {@link GoboChunkS2CPacket}s. The server acts on it only from a player whose hello matched and only
 * with this build's stamp, see {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record GoboChunkC2SPacket(int protocol, String name, int index, int count, byte[] data)
        implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<GoboChunkC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "gobo_chunk_up"));

    public static final StreamCodec<RegistryFriendlyByteBuf, GoboChunkC2SPacket> CODEC =
            StreamCodec.ofMember(GoboChunkC2SPacket::encode, GoboChunkC2SPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public GoboChunkC2SPacket(String name, int index, int count, byte[] data) {
        this(LuminaryProtocol.VERSION, name, index, count, data);
    }

    private static void encode(GoboChunkC2SPacket p, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        LuminaryProtocol.writeUtf(buf, p.name(), LuminaryProtocol.MAX_NAME);
        buf.writeVarInt(p.index());
        buf.writeVarInt(p.count());
        buf.writeByteArray(p.data());
    }

    private static GoboChunkC2SPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.readStamped(buf, ID,
                stamp -> new GoboChunkC2SPacket(stamp, "", 0, 0, new byte[0]),
                b -> {
                    String name = b.readUtf(LuminaryProtocol.MAX_NAME);
                    int index = b.readVarInt();
                    int count = b.readVarInt();
                    if (count < 1 || count > LuminaryProtocol.MAX_GOBO_CHUNKS || index < 0 || index >= count) {
                        throw new LuminaryProtocol.BadPayload("chunk " + index + " of " + count);
                    }
                    return new GoboChunkC2SPacket(name, index, count,
                            LuminaryProtocol.readBytes(b, LuminaryProtocol.MAX_C2S_BYTES));
                });
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
