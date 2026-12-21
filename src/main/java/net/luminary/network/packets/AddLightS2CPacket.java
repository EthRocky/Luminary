package net.luminary.network.packets;

import net.luminary.light.LuminaryLight;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: one new light. Sent to every player whose hello matched whenever the server adds
 * a light (editor, command, API, copy or import).
 * <p>
 * {@code protocol} is the stamp the server wrote. A null {@code light} means the payload was skipped:
 * it came from a mismatched build when {@code protocol} differs from this build's, and otherwise it
 * failed its bounds checks.
 */
public record AddLightS2CPacket(int protocol, LuminaryLight light) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<AddLightS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "add_light"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AddLightS2CPacket> CODEC =
            StreamCodec.ofMember(AddLightS2CPacket::encode, AddLightS2CPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public AddLightS2CPacket(LuminaryLight light) {
        this(LuminaryProtocol.VERSION, light);
    }

    private static void encode(AddLightS2CPacket packet, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        LuminaryLight.write(packet.light(), buf);
    }

    private static AddLightS2CPacket decode(RegistryFriendlyByteBuf buf) {
        int stamp = LuminaryProtocol.readLightStamp(buf);
        if (stamp != LuminaryProtocol.VERSION) return new AddLightS2CPacket(stamp, null);
        return LuminaryProtocol.guarded(buf, ID, b -> new AddLightS2CPacket(LuminaryLight.read(b)),
                () -> new AddLightS2CPacket(LuminaryProtocol.VERSION, null));
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
