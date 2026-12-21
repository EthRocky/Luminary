package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: one numbered piece of a clipboard export ({@code /luminary export clipboard} or
 * {@code /luminary light export <light>}). The client joins the pieces of one {@code transfer}, puts
 * the text on the player's clipboard and says so in chat. It never goes through chat, so an export of
 * any size reaches the player: chat refuses, or on some versions disconnects the player over, a
 * string past 65,535 bytes. Sent only to the player who ran the command, once their hello matched.
 * {@code label} names what was copied, for the chat line. A null {@code data} means the payload
 * failed its bounds checks and was skipped.
 */
public record ClipboardChunkS2CPacket(int transfer, int index, int count, String label, byte[] data)
        implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<ClipboardChunkS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "clipboard_chunk"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ClipboardChunkS2CPacket> CODEC =
            StreamCodec.ofMember(ClipboardChunkS2CPacket::encode, ClipboardChunkS2CPacket::decode);

    private static void encode(ClipboardChunkS2CPacket p, RegistryFriendlyByteBuf buf) {
        buf.writeVarInt(p.transfer());
        buf.writeVarInt(p.index());
        buf.writeVarInt(p.count());
        LuminaryProtocol.writeUtf(buf, p.label(), LuminaryProtocol.MAX_NAME);
        buf.writeByteArray(p.data());
    }

    private static ClipboardChunkS2CPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.guarded(buf, ID, b -> {
            int transfer = b.readVarInt();
            int index = b.readVarInt();
            int count = b.readVarInt();
            if (count < 1 || count > LuminaryProtocol.MAX_CLIPBOARD_CHUNKS || index < 0 || index >= count) {
                throw new LuminaryProtocol.BadPayload("clipboard chunk " + index + " of " + count);
            }
            String label = b.readUtf(LuminaryProtocol.MAX_NAME);
            return new ClipboardChunkS2CPacket(transfer, index, count, label,
                    LuminaryProtocol.readBytes(b, LuminaryProtocol.MAX_CLIPBOARD_CHUNK_BYTES));
        }, () -> new ClipboardChunkS2CPacket(0, 0, 0, "", null));
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
