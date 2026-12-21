package net.luminary.network.packets;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: the world's ambient light, 0 to 4. Sent to every player whose hello matched
 * whenever it changes, and to each player once their hello matches.
 */
public record SyncAmbientS2CPacket(float value) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SyncAmbientS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "sync_ambient"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SyncAmbientS2CPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> buf.writeFloat(packet.value()),
                    buf -> new SyncAmbientS2CPacket(buf.readFloat())
            );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
