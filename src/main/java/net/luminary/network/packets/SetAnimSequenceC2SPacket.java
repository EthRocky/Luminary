package net.luminary.network.packets;

import net.luminary.light.LuminaryLight;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Client to server, operator only (permission level 2, checked by the server): replaces a light's
 * keyframe sequence, or removes it when {@code hasSequence} is false. Sent by the timeline window
 * whenever its keyframes, loop or length change, and before each play. A key with a value that is
 * not a number or is infinite refuses the whole packet, see {@link #valuesFinite()}. The server sends
 * the changed light to every client and saves it with the world if it is persistent. The server acts
 * on it only from a player whose hello matched and only with this build's stamp, see
 * {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record SetAnimSequenceC2SPacket(
        int protocol,
        UUID id,
        boolean hasSequence,
        boolean loop,
        int durationTicks,
        List<KfData> keyframes
) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    /**
     * One keyframe on the wire, as {@link LuminaryLight.AnimKeyframe} holds it: tick, brightness,
     * colour (0..1 per channel), the {@link LuminaryLight.FalloffProfile.EaseCurve} ordinal (an unknown
     * one eases linearly), and a position in blocks and an aim, each NaN when the key leaves it alone.
     */
    public record KfData(int tickOffset, float brightness, float r, float g, float b, int easeCurveOrdinal,
                         float posX, float posY, float posZ,
                         float dirX, float dirY, float dirZ) {
        // Convenience constructor for callers that don't animate pos/dir
        /** A key with no position or aim (all NaN). */
        public KfData(int tickOffset, float brightness, float r, float g, float b, int easeCurveOrdinal) {
            this(tickOffset, brightness, r, g, b, easeCurveOrdinal,
                 Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN);
        }
    }

    public static final CustomPacketPayload.Type<SetAnimSequenceC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "set_anim_seq"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetAnimSequenceC2SPacket> CODEC =
            StreamCodec.ofMember(SetAnimSequenceC2SPacket::encode, SetAnimSequenceC2SPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public SetAnimSequenceC2SPacket(UUID id, boolean hasSequence, boolean loop, int durationTicks,
                                    List<KfData> keyframes) {
        this(LuminaryProtocol.VERSION, id, hasSequence, loop, durationTicks, keyframes);
    }

    private static void encode(SetAnimSequenceC2SPacket packet, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        buf.writeUUID(packet.id());
        buf.writeBoolean(packet.hasSequence());
        if (packet.hasSequence()) {
            buf.writeBoolean(packet.loop());
            buf.writeInt(packet.durationTicks());
            buf.writeInt(packet.keyframes().size());
            for (KfData kf : packet.keyframes()) {
                buf.writeInt(kf.tickOffset());
                buf.writeFloat(kf.brightness());
                buf.writeFloat(kf.r()); buf.writeFloat(kf.g()); buf.writeFloat(kf.b());
                buf.writeInt(kf.easeCurveOrdinal());
                buf.writeFloat(kf.posX()); buf.writeFloat(kf.posY()); buf.writeFloat(kf.posZ());
                buf.writeFloat(kf.dirX()); buf.writeFloat(kf.dirY()); buf.writeFloat(kf.dirZ());
            }
        }
    }

    private static SetAnimSequenceC2SPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.readStamped(buf, ID,
                stamp -> new SetAnimSequenceC2SPacket(stamp, LuminaryProtocol.NO_ID, false, false, 0, List.of()),
                SetAnimSequenceC2SPacket::decodeBody);
    }

    private static SetAnimSequenceC2SPacket decodeBody(RegistryFriendlyByteBuf buf) {
        UUID id = buf.readUUID();
        boolean has = buf.readBoolean();
        if (!has) return new SetAnimSequenceC2SPacket(id, false, false, 0, List.of());
        boolean loop = buf.readBoolean();
        int duration = buf.readInt();
        int count = LuminaryProtocol.checkCount(buf, buf.readInt(),
                LuminaryProtocol.MAX_KEYFRAMES, LuminaryProtocol.MIN_KEYFRAME_BYTES);
        List<KfData> kfs = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            kfs.add(new KfData(buf.readInt(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readInt(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat()));
        }
        return new SetAnimSequenceC2SPacket(id, true, loop, duration, kfs);
    }

    /** The longest timeline, in ticks, as the timeline command and window allow. */
    static final int MAX_TICKS = 12_000;

    /**
     * True when every key's brightness and colour are numbers and not infinite, and so are all three
     * parts of each position and aim a key sets. A key sets one when its X is not NaN, the marker
     * {@link LuminaryLight.AnimKeyframe#hasPos()} reads, so a finite X with a NaN Y would otherwise
     * play as not a number. The server refuses the packet when this is false.
     */
    public boolean valuesFinite() {
        for (KfData kf : keyframes) {
            if (!finite(kf.brightness(), kf.r(), kf.g(), kf.b())) return false;
            if (!Float.isNaN(kf.posX()) && !finite(kf.posX(), kf.posY(), kf.posZ())) return false;
            if (!Float.isNaN(kf.dirX()) && !finite(kf.dirX(), kf.dirY(), kf.dirZ())) return false;
        }
        return true;
    }

    private static boolean finite(float... values) {
        for (float v : values) if (!Float.isFinite(v)) return false;
        return true;
    }

    /**
     * The sequence this packet describes; a keyframe with an unknown ease curve eases linearly. A key
     * whose position or aim X is NaN gets all three parts NaN, so nothing half set is kept. Check
     * {@link #valuesFinite()} first.
     */
    public LuminaryLight.AnimSequence toAnimSequence() {
        if (!hasSequence) return null;
        LuminaryLight.AnimSequence seq = new LuminaryLight.AnimSequence(loop);
        // The same 0..12000 range as the timeline command and window, so a crafted value can't
        // make every client's timeline ruler loop for ever.
        seq.durationTicks = Math.max(0, Math.min(MAX_TICKS, durationTicks));
        for (KfData kf : keyframes) {
            // AnimKeyframe takes a null ease as linear.
            LuminaryLight.FalloffProfile.EaseCurve ease = LuminaryProtocol.enumAt(
                    LuminaryLight.FalloffProfile.EaseCurve.class, kf.easeCurveOrdinal());
            LuminaryLight.AnimKeyframe animKf = new LuminaryLight.AnimKeyframe(
                    Math.max(0, Math.min(MAX_TICKS, kf.tickOffset())), kf.brightness(), kf.r(), kf.g(), kf.b(), ease);
            // AnimKeyframe starts with every part NaN, the "not set" state.
            if (!Float.isNaN(kf.posX())) {
                animKf.posX = kf.posX(); animKf.posY = kf.posY(); animKf.posZ = kf.posZ();
            }
            if (!Float.isNaN(kf.dirX())) {
                animKf.dirX = kf.dirX(); animKf.dirY = kf.dirY(); animKf.dirZ = kf.dirZ();
            }
            seq.keyframes.add(animKf);
        }
        return seq;
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
