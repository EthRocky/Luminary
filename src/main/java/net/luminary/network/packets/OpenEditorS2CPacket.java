package net.luminary.network.packets;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: opens the editor. Sent to the player who ran {@code /luminary editor} (operator
 * only, permission level 2, like every {@code /luminary} command), and only if their hello matched:
 * the command runs on the server, the editor lives on the client.
 */
public record OpenEditorS2CPacket() implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<OpenEditorS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "open_editor"));

    public static final StreamCodec<RegistryFriendlyByteBuf, OpenEditorS2CPacket> CODEC =
            StreamCodec.ofMember((packet, buf) -> {}, buf -> new OpenEditorS2CPacket());

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
