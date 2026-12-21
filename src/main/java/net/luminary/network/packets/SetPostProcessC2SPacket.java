package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): the world's global
 * post-processing grade, sent when the editor's global grade sliders change. One with a value that is
 * not a number, or is infinite, is ignored; otherwise the server clamps the values to the post-process
 * command's limits, sends them to every client and saves them to the world's
 * {@code luminary/config.json}. The server acts on it only
 * from a player whose hello matched and only with this build's stamp, see
 * {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record SetPostProcessC2SPacket(
        int protocol,
        float exposureBias,
        float saturation,
        float contrast,
        float bloom
) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<SetPostProcessC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "set_post_process"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetPostProcessC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        LuminaryProtocol.writeStamp(buf);
                        buf.writeFloat(packet.exposureBias());
                        buf.writeFloat(packet.saturation());
                        buf.writeFloat(packet.contrast());
                        buf.writeFloat(packet.bloom());
                    },
                    buf -> LuminaryProtocol.readStamped(buf, SetPostProcessC2SPacket.ID,
                            stamp -> new SetPostProcessC2SPacket(stamp, 0f, 1f, 1f, 1f),
                            b -> new SetPostProcessC2SPacket(
                                    b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat()))
            );

    /** For senders: stamped with this build's protocol. */
    public SetPostProcessC2SPacket(float exposureBias, float saturation, float contrast, float bloom) {
        this(LuminaryProtocol.VERSION, exposureBias, saturation, contrast, bloom);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
