package net.luminary.network.packets;

import java.util.UUID;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): a light's position in
 * world blocks, or its offset from the camera for a camera-relative light. Sent while the gizmo moves
 * a light and when the move ends, and by the editor's position fields, undo and the camera-relative
 * toggle. On a locked light the server refuses it and sends the sender the light as it is; otherwise
 * it sends the changed light to every client and saves it with the world if it is persistent. The
 * server acts on it only from a player whose hello matched and only with this build's stamp, see
 * {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record UpdateLightPositionC2SPacket(int protocol, UUID id, double x, double y, double z)
        implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<UpdateLightPositionC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "update_light_pos"));

    public static final StreamCodec<RegistryFriendlyByteBuf, UpdateLightPositionC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        LuminaryProtocol.writeStamp(buf);
                        buf.writeUUID(packet.id());
                        buf.writeDouble(packet.x());
                        buf.writeDouble(packet.y());
                        buf.writeDouble(packet.z());
                    },
                    buf -> LuminaryProtocol.readStamped(buf, UpdateLightPositionC2SPacket.ID,
                            stamp -> new UpdateLightPositionC2SPacket(stamp, LuminaryProtocol.NO_ID, 0, 0, 0),
                            b -> new UpdateLightPositionC2SPacket(
                                    b.readUUID(), b.readDouble(), b.readDouble(), b.readDouble()))
            );

    /** For senders: stamped with this build's protocol. */
    public UpdateLightPositionC2SPacket(UUID id, double x, double y, double z) {
        this(LuminaryProtocol.VERSION, id, x, y, z);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
