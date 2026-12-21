package net.luminary.network.packets;

import java.util.UUID;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): turns a light's aim
 * toward the target direction over {@code ticks} along the given ease curve; an ease ordinal out of
 * range, or a target that is not a number or is infinite, is ignored. The server tick turns it and
 * sends each step to every client. No client code sends this at present. The server acts on it only
 * from a player whose hello matched and only with this build's stamp, see
 * {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record AnimateDirectionC2SPacket(
        int protocol,
        UUID id,
        double targetX, double targetY, double targetZ,
        int ticks,
        int easeCurveOrdinal
) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<AnimateDirectionC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "anim_direction"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AnimateDirectionC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        LuminaryProtocol.writeStamp(buf);
                        buf.writeUUID(packet.id());
                        buf.writeDouble(packet.targetX());
                        buf.writeDouble(packet.targetY());
                        buf.writeDouble(packet.targetZ());
                        buf.writeInt(packet.ticks());
                        buf.writeInt(packet.easeCurveOrdinal());
                    },
                    buf -> LuminaryProtocol.readStamped(buf, AnimateDirectionC2SPacket.ID,
                            stamp -> new AnimateDirectionC2SPacket(stamp, LuminaryProtocol.NO_ID, 0, 0, 0, 0, 0),
                            b -> new AnimateDirectionC2SPacket(
                                    b.readUUID(),
                                    b.readDouble(), b.readDouble(), b.readDouble(),
                                    b.readInt(), b.readInt()))
            );

    /** For senders: stamped with this build's protocol. */
    public AnimateDirectionC2SPacket(UUID id, double targetX, double targetY, double targetZ,
                                     int ticks, int easeCurveOrdinal) {
        this(LuminaryProtocol.VERSION, id, targetX, targetY, targetZ, ticks, easeCurveOrdinal);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
