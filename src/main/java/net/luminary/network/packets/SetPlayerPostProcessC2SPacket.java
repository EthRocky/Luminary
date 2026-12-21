package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/**
 * Client to server, operator only (permission level 2, checked by the server): sets (or clears) one
 * player's post-processing override; the four floats are ignored when clearing. Sent by the
 * editor's per-player grade controls. A set with a value that is not a number, or is infinite, is
 * ignored, and the values are clamped to the post-process command's limits. As with the command, a
 * set is ignored for a player who has never joined this server. The server sends the whole override
 * table to every client and saves it to the world's {@code luminary/config.json}. The server acts
 * on it only from a player whose hello matched and only with this build's stamp, see
 * {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record SetPlayerPostProcessC2SPacket(
        int protocol,
        UUID target,
        boolean clear,
        float exposureBias,
        float saturation,
        float contrast,
        float bloom
) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<SetPlayerPostProcessC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "set_player_post_process"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetPlayerPostProcessC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        LuminaryProtocol.writeStamp(buf);
                        buf.writeUUID(packet.target());
                        buf.writeBoolean(packet.clear());
                        buf.writeFloat(packet.exposureBias());
                        buf.writeFloat(packet.saturation());
                        buf.writeFloat(packet.contrast());
                        buf.writeFloat(packet.bloom());
                    },
                    buf -> LuminaryProtocol.readStamped(buf, SetPlayerPostProcessC2SPacket.ID,
                            stamp -> new SetPlayerPostProcessC2SPacket(stamp, LuminaryProtocol.NO_ID, false, 0f, 1f, 1f, 1f),
                            b -> new SetPlayerPostProcessC2SPacket(
                                    b.readUUID(), b.readBoolean(),
                                    b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat()))
            );

    /** For senders: stamped with this build's protocol. */
    public SetPlayerPostProcessC2SPacket(UUID target, boolean clear,
                                         float exposureBias, float saturation, float contrast, float bloom) {
        this(LuminaryProtocol.VERSION, target, clear, exposureBias, saturation, contrast, bloom);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
