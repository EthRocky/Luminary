package net.luminary.network.packets;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: the world's global post-processing grade, never a player's override. Sent to
 * every player whose hello matched whenever it changes, and to each player once their hello matches.
 */
public record SyncPostProcessS2CPacket(
        float exposureBias,
        float saturation,
        float contrast,
        float bloom
) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SyncPostProcessS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "sync_post_process"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SyncPostProcessS2CPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        buf.writeFloat(packet.exposureBias());
                        buf.writeFloat(packet.saturation());
                        buf.writeFloat(packet.contrast());
                        buf.writeFloat(packet.bloom());
                    },
                    buf -> new SyncPostProcessS2CPacket(
                            buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat()
                    )
            );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
