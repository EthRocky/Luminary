package net.luminary.network.packets;

import net.luminary.light.LuminaryLight;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import java.util.ArrayList;
import java.util.List;

/**
 * Server to client: the whole light list, replacing the client's. The one payload outside the gate:
 * the server sends it to every joining player before it knows which protocol their client speaks,
 * and again with the rest of the state once their hello matches. So its stamp must stay first: any
 * older client reads the stamp, reports the mismatch and skips the rest, and a client of this build
 * takes a matching stamp as leave to send its own payloads.
 * <p>
 * {@code protocol} is the stamp the server wrote. A null {@code lights} list means the payload was
 * skipped: it came from a mismatched build when {@code protocol} differs from this build's, and
 * otherwise it failed its bounds checks.
 */
public record SyncLightsS2CPacket(int protocol, List<LuminaryLight> lights) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SyncLightsS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "sync_lights"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SyncLightsS2CPacket> CODEC =
            StreamCodec.ofMember(SyncLightsS2CPacket::encode, SyncLightsS2CPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public SyncLightsS2CPacket(List<LuminaryLight> lights) {
        this(LuminaryProtocol.VERSION, lights);
    }

    private static void encode(SyncLightsS2CPacket packet, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        buf.writeInt(packet.lights().size());
        for (LuminaryLight light : packet.lights()) LuminaryLight.write(light, buf);
    }

    private static SyncLightsS2CPacket decode(RegistryFriendlyByteBuf buf) {
        int stamp = LuminaryProtocol.readLightStamp(buf);
        if (stamp != LuminaryProtocol.VERSION) return new SyncLightsS2CPacket(stamp, null);
        return LuminaryProtocol.guarded(buf, ID, b -> {
            int count = LuminaryProtocol.checkCount(b, b.readInt(),
                    LuminaryProtocol.MAX_LIGHTS, LuminaryProtocol.MIN_LIGHT_BYTES);
            List<LuminaryLight> lights = new ArrayList<>(count);
            for (int i = 0; i < count; i++) lights.add(LuminaryLight.read(b));
            return new SyncLightsS2CPacket(lights);
        }, () -> new SyncLightsS2CPacket(LuminaryProtocol.VERSION, null));
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
