package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): creates a light with
 * the next free name at the sender's position, sent by the editor's + Add button. The server sends
 * the new light to every client. The server acts on it only from a player whose hello matched and
 * only with this build's stamp, see {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record CreateLightC2SPacket(int protocol) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<CreateLightC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "create_light"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateLightC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> LuminaryProtocol.writeStamp(buf),
                    buf -> LuminaryProtocol.readStamped(buf, CreateLightC2SPacket.ID,
                            CreateLightC2SPacket::new, b -> new CreateLightC2SPacket()));

    /** For senders: stamped with this build's protocol. */
    public CreateLightC2SPacket() {
        this(LuminaryProtocol.VERSION);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
