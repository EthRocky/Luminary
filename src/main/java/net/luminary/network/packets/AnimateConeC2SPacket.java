package net.luminary.network.packets;

import java.util.UUID;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): eases a light's cone
 * angle to {@code targetAngle} degrees over {@code ticks}; an angle that is not a number or is
 * infinite is ignored. The server tick moves it and sends each step to every client. No client code
 * sends this at present. The server acts on it only from a player whose hello matched and only with
 * this build's stamp, see {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record AnimateConeC2SPacket(int protocol, UUID id, float targetAngle, int ticks)
        implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<AnimateConeC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "anim_cone"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AnimateConeC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        LuminaryProtocol.writeStamp(buf);
                        buf.writeUUID(packet.id());
                        buf.writeFloat(packet.targetAngle());
                        buf.writeInt(packet.ticks());
                    },
                    buf -> LuminaryProtocol.readStamped(buf, AnimateConeC2SPacket.ID,
                            stamp -> new AnimateConeC2SPacket(stamp, LuminaryProtocol.NO_ID, 0f, 0),
                            b -> new AnimateConeC2SPacket(b.readUUID(), b.readFloat(), b.readInt()))
            );

    /** For senders: stamped with this build's protocol. */
    public AnimateConeC2SPacket(UUID id, float targetAngle, int ticks) {
        this(LuminaryProtocol.VERSION, id, targetAngle, ticks);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
