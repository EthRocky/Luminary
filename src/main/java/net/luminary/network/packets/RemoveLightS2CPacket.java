package net.luminary.network.packets;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: the id of a light to drop. Sent to every player whose hello matched whenever
 * the server deletes a light.
 */
public record RemoveLightS2CPacket(UUID id) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<RemoveLightS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "remove_light"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RemoveLightS2CPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> buf.writeUUID(packet.id()),
                    buf -> new RemoveLightS2CPacket(buf.readUUID())
            );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
