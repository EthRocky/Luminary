package net.luminary.network.packets;

import java.util.UUID;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): a light's animation
 * mode (none, triggered fade, flicker or pulse) with its amplitude, period in ticks, waveform, phase
 * and ease curve. Sent by the editor's animation controls. An ordinal out of range is ignored. The
 * triggered mode changes only the waveform, phase and ease, as only the server starts a fade: the
 * light keeps its own mode, amplitude and period. An amplitude or phase that is not a number or is
 * infinite refuses the packet. An amplitude that differs from the light's own is clamped to 0..2 as
 * the commands take it; the light's own amplitude, sent back with a waveform, phase or ease change, is
 * kept. The
 * server copies the animation to a linked light (a fade only as its style), sends the changed lights
 * to every client and saves them with the world if they are persistent. The server acts on it only
 * from a player whose hello matched and only with this build's stamp, see
 * {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record UpdateLightAnimationC2SPacket(
        int protocol,
        UUID id,
        int modeOrdinal,
        float amplitude,
        int periodTicks,
        int waveformOrdinal,
        float phaseOffset,
        int easeCurveOrdinal
) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<UpdateLightAnimationC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "update_light_anim"));

    public static final StreamCodec<RegistryFriendlyByteBuf, UpdateLightAnimationC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        LuminaryProtocol.writeStamp(buf);
                        buf.writeUUID(packet.id());
                        buf.writeInt(packet.modeOrdinal());
                        buf.writeFloat(packet.amplitude());
                        buf.writeInt(packet.periodTicks());
                        buf.writeInt(packet.waveformOrdinal());
                        buf.writeFloat(packet.phaseOffset());
                        buf.writeInt(packet.easeCurveOrdinal());
                    },
                    buf -> LuminaryProtocol.readStamped(buf, UpdateLightAnimationC2SPacket.ID,
                            stamp -> new UpdateLightAnimationC2SPacket(stamp, LuminaryProtocol.NO_ID, 0, 0f, 0, 0, 0f, 0),
                            b -> new UpdateLightAnimationC2SPacket(
                                    b.readUUID(), b.readInt(), b.readFloat(), b.readInt(),
                                    b.readInt(), b.readFloat(), b.readInt()))
            );

    /** For senders: stamped with this build's protocol. */
    public UpdateLightAnimationC2SPacket(UUID id, int modeOrdinal, float amplitude, int periodTicks,
                                         int waveformOrdinal, float phaseOffset, int easeCurveOrdinal) {
        this(LuminaryProtocol.VERSION, id, modeOrdinal, amplitude, periodTicks, waveformOrdinal, phaseOffset,
                easeCurveOrdinal);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
