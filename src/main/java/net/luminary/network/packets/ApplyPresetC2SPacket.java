package net.luminary.network.packets;

import java.util.UUID;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): applies the named
 * preset to one light, sent by the editor's preset Apply button. A locked light is left as it is.
 * The server sends the changed light to every client and saves it with the world if it is
 * persistent. The server acts on it only from a player whose hello matched and only with this
 * build's stamp, see {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record ApplyPresetC2SPacket(int protocol, String presetName, UUID lightId)
        implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<ApplyPresetC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "apply_preset"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ApplyPresetC2SPacket> CODEC =
            StreamCodec.ofMember(ApplyPresetC2SPacket::encode, ApplyPresetC2SPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public ApplyPresetC2SPacket(String presetName, UUID lightId) {
        this(LuminaryProtocol.VERSION, presetName, lightId);
    }

    private static void encode(ApplyPresetC2SPacket p, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        LuminaryProtocol.writeUtf(buf, p.presetName(), LuminaryProtocol.MAX_NAME);
        buf.writeUUID(p.lightId());
    }

    private static ApplyPresetC2SPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.readStamped(buf, ID,
                stamp -> new ApplyPresetC2SPacket(stamp, "", LuminaryProtocol.NO_ID),
                b -> new ApplyPresetC2SPacket(b.readUtf(LuminaryProtocol.MAX_NAME), b.readUUID()));
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
