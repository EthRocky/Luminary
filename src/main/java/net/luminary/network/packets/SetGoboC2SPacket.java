package net.luminary.network.packets;

import java.util.UUID;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): sets a light's
 * projector gobo. {@code goboIndex} selects a built-in pattern (-1 = none); {@code goboName} selects
 * a custom PNG by filename ("" = use the built-in index). Sent by the editor's gobo picker and the
 * gobo window. On a locked light the server refuses it and sends the sender the light as it is;
 * otherwise it sends the changed light to every client and saves it with the world if it is
 * persistent. The server acts on it only from a player whose hello matched and only with this
 * build's stamp, see {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record SetGoboC2SPacket(int protocol, UUID id, int goboIndex, String goboName)
        implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<SetGoboC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "set_gobo"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetGoboC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        LuminaryProtocol.writeStamp(buf);
                        buf.writeUUID(packet.id());
                        buf.writeInt(packet.goboIndex());
                        LuminaryProtocol.writeUtf(buf, packet.goboName() == null ? "" : packet.goboName(),
                                LuminaryProtocol.MAX_NAME);
                    },
                    buf -> LuminaryProtocol.readStamped(buf, SetGoboC2SPacket.ID,
                            stamp -> new SetGoboC2SPacket(stamp, LuminaryProtocol.NO_ID, -1, ""),
                            b -> new SetGoboC2SPacket(b.readUUID(), b.readInt(), b.readUtf(LuminaryProtocol.MAX_NAME)))
            );

    /** For senders: stamped with this build's protocol. */
    public SetGoboC2SPacket(UUID id, int goboIndex, String goboName) {
        this(LuminaryProtocol.VERSION, id, goboIndex, goboName);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
