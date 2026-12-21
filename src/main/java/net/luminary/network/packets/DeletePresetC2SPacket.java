package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): deletes the named
 * preset, sent by the editor's preset Delete button. The server sends the preset list to every
 * client and saves it to the world's {@code luminary/presets.json}. The server acts on it only from
 * a player whose hello matched and only with this build's stamp, see
 * {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record DeletePresetC2SPacket(int protocol, String presetName)
        implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<DeletePresetC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "delete_preset"));

    public static final StreamCodec<RegistryFriendlyByteBuf, DeletePresetC2SPacket> CODEC =
            StreamCodec.ofMember(DeletePresetC2SPacket::encode, DeletePresetC2SPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public DeletePresetC2SPacket(String presetName) {
        this(LuminaryProtocol.VERSION, presetName);
    }

    private static void encode(DeletePresetC2SPacket p, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        LuminaryProtocol.writeUtf(buf, p.presetName(), LuminaryProtocol.MAX_NAME);
    }

    private static DeletePresetC2SPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.readStamped(buf, ID,
                stamp -> new DeletePresetC2SPacket(stamp, ""),
                b -> new DeletePresetC2SPacket(b.readUtf(LuminaryProtocol.MAX_NAME)));
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
