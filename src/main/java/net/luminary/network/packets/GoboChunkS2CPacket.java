package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: one numbered piece, up to 900,000 bytes, of a custom gobo image the server holds;
 * the client joins the pieces and loads the texture. Sent to every player whose hello matched when
 * an upload completes or a gobo is taken from the server's own {@code config/luminary/projectors},
 * and every stored gobo to a player once their hello matches.
 * A null {@code data} means the payload failed its bounds checks and was skipped.
 */
public record GoboChunkS2CPacket(String name, int index, int count, byte[] data) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<GoboChunkS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "gobo_chunk_down"));

    public static final StreamCodec<RegistryFriendlyByteBuf, GoboChunkS2CPacket> CODEC =
            StreamCodec.ofMember(GoboChunkS2CPacket::encode, GoboChunkS2CPacket::decode);

    private static void encode(GoboChunkS2CPacket p, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeUtf(buf, p.name(), LuminaryProtocol.MAX_NAME);
        buf.writeVarInt(p.index());
        buf.writeVarInt(p.count());
        buf.writeByteArray(p.data());
    }

    private static GoboChunkS2CPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.guarded(buf, ID, b -> {
            String name = b.readUtf(LuminaryProtocol.MAX_NAME);
            int index = b.readVarInt();
            int count = b.readVarInt();
            if (count < 1 || count > LuminaryProtocol.MAX_GOBO_CHUNKS || index < 0 || index >= count) {
                throw new LuminaryProtocol.BadPayload("chunk " + index + " of " + count);
            }
            return new GoboChunkS2CPacket(name, index, count,
                    LuminaryProtocol.readBytes(b, LuminaryProtocol.MAX_S2C_GOBO_BYTES));
        }, () -> new GoboChunkS2CPacket("", 0, 0, null));
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
