package net.luminary.network.packets;

import java.util.UUID;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): starts
 * ({@code play} true) or stops a light's keyframe sequence. Sent by the timeline window's play
 * control, straight after the sequence itself. The server sends the changed light to every client.
 * The server acts on it only from a player whose hello matched and only with this build's stamp,
 * see {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record PlayAnimSeqC2SPacket(int protocol, UUID id, boolean play)
        implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<PlayAnimSeqC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "play_anim_seq"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PlayAnimSeqC2SPacket> CODEC =
            StreamCodec.ofMember(PlayAnimSeqC2SPacket::encode, PlayAnimSeqC2SPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public PlayAnimSeqC2SPacket(UUID id, boolean play) {
        this(LuminaryProtocol.VERSION, id, play);
    }

    private static void encode(PlayAnimSeqC2SPacket p, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        buf.writeUUID(p.id());
        buf.writeBoolean(p.play());
    }

    private static PlayAnimSeqC2SPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.readStamped(buf, ID,
                stamp -> new PlayAnimSeqC2SPacket(stamp, LuminaryProtocol.NO_ID, false),
                b -> new PlayAnimSeqC2SPacket(b.readUUID(), b.readBoolean()));
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public Type<? extends CustomPacketPayload> type() { return ID; }
}
