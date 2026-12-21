package net.luminary.network.packets;

import java.util.UUID;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): links two lights,
 * dropping any link either had, or unlinks one when {@code linking} is false. Later edits to a
 * linked light's render properties and animation are copied to its partner. Sent by the editor's
 * link and unlink buttons. A light can't be linked to itself: the server ignores that. The server
 * sends the changed lights to every client and saves them with the world if they are persistent.
 * The server acts on it only from a player whose hello matched and only with this build's stamp,
 * see {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record SetLightLinkC2SPacket(
        int protocol,
        UUID lightId,
        boolean linking,
        UUID targetId   // only meaningful when linking=true
) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<SetLightLinkC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "set_light_link"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetLightLinkC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        LuminaryProtocol.writeStamp(buf);
                        buf.writeUUID(packet.lightId());
                        buf.writeBoolean(packet.linking());
                        buf.writeUUID(packet.targetId() != null ? packet.targetId() : LuminaryProtocol.NO_ID);
                    },
                    buf -> LuminaryProtocol.readStamped(buf, SetLightLinkC2SPacket.ID,
                            stamp -> new SetLightLinkC2SPacket(stamp, LuminaryProtocol.NO_ID, false, LuminaryProtocol.NO_ID),
                            b -> new SetLightLinkC2SPacket(b.readUUID(), b.readBoolean(), b.readUUID()))
            );

    /** For senders: stamped with this build's protocol. */
    public SetLightLinkC2SPacket(UUID lightId, boolean linking, UUID targetId) {
        this(LuminaryProtocol.VERSION, lightId, linking, targetId);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
