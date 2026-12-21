package net.luminary.network.packets;

import java.util.UUID;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): a light's width and
 * height in blocks. Sent while the gizmo's size handles are dragged and when the drag ends. On a
 * locked light, or with a size that is not a number or is infinite, the server refuses it and sends
 * the sender the light as it is; otherwise it sends the changed light to every client and saves it
 * with the world if it is persistent. The server acts on it only from a player whose hello matched
 * and only with this build's stamp, see {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record UpdateLightDimensionsC2SPacket(int protocol, UUID id, float width, float height)
        implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<UpdateLightDimensionsC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "update_light_dims"));

    public static final StreamCodec<RegistryFriendlyByteBuf, UpdateLightDimensionsC2SPacket> CODEC =
            StreamCodec.ofMember(UpdateLightDimensionsC2SPacket::encode, UpdateLightDimensionsC2SPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public UpdateLightDimensionsC2SPacket(UUID id, float width, float height) {
        this(LuminaryProtocol.VERSION, id, width, height);
    }

    private static void encode(UpdateLightDimensionsC2SPacket p, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        buf.writeUUID(p.id());
        buf.writeFloat(p.width());
        buf.writeFloat(p.height());
    }

    private static UpdateLightDimensionsC2SPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.readStamped(buf, ID,
                stamp -> new UpdateLightDimensionsC2SPacket(stamp, LuminaryProtocol.NO_ID, 0f, 0f),
                b -> new UpdateLightDimensionsC2SPacket(b.readUUID(), b.readFloat(), b.readFloat()));
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
