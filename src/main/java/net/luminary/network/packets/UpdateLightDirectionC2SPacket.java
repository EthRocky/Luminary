package net.luminary.network.packets;

import java.util.UUID;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): the direction a
 * light points. Sent while the gizmo's rotate rings are dragged and when the drag ends. On a locked
 * light, or with a part that is not a number or is infinite, the server refuses it and sends the
 * sender the light as it is; otherwise it sends the changed light to every client and saves it with
 * the world if it is persistent. For a light attached to an entity that turns with it, the new aim
 * is stored relative to that entity. The server acts on it only from a player whose hello matched
 * and only with this build's stamp, see {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record UpdateLightDirectionC2SPacket(
        int protocol,
        UUID id,
        double dx, double dy, double dz
) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<UpdateLightDirectionC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "update_light_direction"));

    public static final StreamCodec<RegistryFriendlyByteBuf, UpdateLightDirectionC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        LuminaryProtocol.writeStamp(buf);
                        buf.writeUUID(packet.id());
                        buf.writeDouble(packet.dx());
                        buf.writeDouble(packet.dy());
                        buf.writeDouble(packet.dz());
                    },
                    buf -> LuminaryProtocol.readStamped(buf, UpdateLightDirectionC2SPacket.ID,
                            stamp -> new UpdateLightDirectionC2SPacket(stamp, LuminaryProtocol.NO_ID, 0, 0, 0),
                            b -> new UpdateLightDirectionC2SPacket(
                                    b.readUUID(),
                                    b.readDouble(), b.readDouble(), b.readDouble()))
            );

    /** For senders: stamped with this build's protocol. */
    public UpdateLightDirectionC2SPacket(UUID id, double dx, double dy, double dz) {
        this(LuminaryProtocol.VERSION, id, dx, dy, dz);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
