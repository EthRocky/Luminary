package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: change one of the player's own client-only settings or open one of Luminary's
 * windows, for the commands that reach them ({@code /luminary shadowquality}, {@code visualiser},
 * {@code editor horizontal} and the rest). These settings live on the player's computer, so the
 * server can only ask; the client checks the value and applies it as the editor would. See
 * {@code net.luminary.ui.ClientActions} for the actions. Sent only to a player whose hello matched.
 * A null {@code action} means the payload failed its bounds checks and was skipped.
 */
public record ClientActionS2CPacket(String action, String value) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<ClientActionS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "client_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ClientActionS2CPacket> CODEC =
            StreamCodec.ofMember(
                    (p, buf) -> {
                        LuminaryProtocol.writeUtf(buf, p.action(), LuminaryProtocol.MAX_NAME);
                        LuminaryProtocol.writeUtf(buf, p.value(), LuminaryProtocol.MAX_NAME);
                    },
                    buf -> LuminaryProtocol.guarded(buf, ID,
                            b -> new ClientActionS2CPacket(b.readUtf(LuminaryProtocol.MAX_NAME), b.readUtf(LuminaryProtocol.MAX_NAME)),
                            () -> new ClientActionS2CPacket(null, null)));

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
