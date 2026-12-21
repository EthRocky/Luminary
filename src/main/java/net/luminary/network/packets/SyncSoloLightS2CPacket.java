package net.luminary.network.packets;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: the soloed light's id, or null when no light is soloed. Sent to every player
 * whose hello matched by {@code /luminary light solo} and {@code unsolo} and the API, and to each
 * player once their hello matches.
 */
public record SyncSoloLightS2CPacket(UUID soloedId) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SyncSoloLightS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "sync_solo_light"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SyncSoloLightS2CPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        buf.writeBoolean(packet.soloedId != null);
                        if (packet.soloedId != null) buf.writeUUID(packet.soloedId);
                    },
                    buf -> new SyncSoloLightS2CPacket(buf.readBoolean() ? buf.readUUID() : null)
            );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
