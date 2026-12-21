package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): the world's ambient
 * light, sent when the editor's Ambient box changes. The server keeps it between 0 and 4 and ignores
 * a value that is not a finite number, then sends it to every client and saves it to the world's
 * {@code luminary/config.json}. The server acts on it only from a player whose hello matched and
 * only with this build's stamp, see {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record SetAmbientC2SPacket(int protocol, float value) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<SetAmbientC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "set_ambient"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetAmbientC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        LuminaryProtocol.writeStamp(buf);
                        buf.writeFloat(packet.value());
                    },
                    buf -> LuminaryProtocol.readStamped(buf, SetAmbientC2SPacket.ID,
                            stamp -> new SetAmbientC2SPacket(stamp, 0f),
                            b -> new SetAmbientC2SPacket(b.readFloat()))
            );

    /** For senders: stamped with this build's protocol. */
    public SetAmbientC2SPacket(float value) {
        this(LuminaryProtocol.VERSION, value);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
