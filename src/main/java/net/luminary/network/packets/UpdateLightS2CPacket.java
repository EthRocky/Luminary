package net.luminary.network.packets;

import net.luminary.light.LuminaryLight;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: one light's full state, replacing the client's copy. Sent to every player whose
 * hello matched whenever a light changes, every tick it animates or follows an entity, and once a
 * second for every light that is not animating, so a recording started part way through a session
 * still has every light. Also sent to one player alone to undo an edit the server refused on a
 * locked light.
 * <p>
 * {@code protocol} is the stamp the server wrote. A null {@code light} means the payload was skipped:
 * it came from a mismatched build when {@code protocol} differs from this build's, and otherwise it
 * failed its bounds checks.
 */
public record UpdateLightS2CPacket(int protocol, LuminaryLight light) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<UpdateLightS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "update_light"));

    public static final StreamCodec<RegistryFriendlyByteBuf, UpdateLightS2CPacket> CODEC =
            StreamCodec.ofMember(UpdateLightS2CPacket::encode, UpdateLightS2CPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public UpdateLightS2CPacket(LuminaryLight light) {
        this(LuminaryProtocol.VERSION, light);
    }

    private static void encode(UpdateLightS2CPacket packet, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        LuminaryLight.write(packet.light(), buf);
    }

    private static UpdateLightS2CPacket decode(RegistryFriendlyByteBuf buf) {
        int stamp = LuminaryProtocol.readLightStamp(buf);
        if (stamp != LuminaryProtocol.VERSION) return new UpdateLightS2CPacket(stamp, null);
        return LuminaryProtocol.guarded(buf, ID, b -> new UpdateLightS2CPacket(LuminaryLight.read(b)),
                () -> new UpdateLightS2CPacket(LuminaryProtocol.VERSION, null));
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
