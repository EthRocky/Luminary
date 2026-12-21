package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): creates a projector,
 * a spotlight named proj1, proj2 and so on, at the sender's position, aimed where they look, with
 * the first built-in gobo. Sent by the editor's + Proj button. The server sends the new light to
 * every client. The server acts on it only from a player whose hello matched and only with this
 * build's stamp, see {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record CreateProjectorC2SPacket(int protocol) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<CreateProjectorC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "create_projector"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateProjectorC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> LuminaryProtocol.writeStamp(buf),
                    buf -> LuminaryProtocol.readStamped(buf, CreateProjectorC2SPacket.ID,
                            CreateProjectorC2SPacket::new, b -> new CreateProjectorC2SPacket()));

    /** For senders: stamped with this build's protocol. */
    public CreateProjectorC2SPacket() {
        this(LuminaryProtocol.VERSION);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
