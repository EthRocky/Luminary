package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): sets a group's tint,
 * a colour multiplier that leaves the lights' own colours alone, or clears it when {@code clear} is
 * true. Sent by the editor's Group Tint picker and Clear Tint button. A tint with a value that is not
 * a number, or is infinite, or for a group name that is neither valid ({@code LightNames}) nor one a
 * light has, is ignored; each channel is clamped to 0..1. The server sends the group data
 * to every client and saves it to the world's {@code luminary/groups.json}. The server acts on it
 * only from a player whose hello matched and only with this build's stamp, see
 * {@link net.luminary.network.LuminaryPackets}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record SetGroupTintC2SPacket(int protocol, String groupName, float r, float g, float b, boolean clear)
        implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<SetGroupTintC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "set_group_tint"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetGroupTintC2SPacket> CODEC =
            StreamCodec.ofMember(SetGroupTintC2SPacket::encode, SetGroupTintC2SPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public SetGroupTintC2SPacket(String groupName, float r, float g, float b, boolean clear) {
        this(LuminaryProtocol.VERSION, groupName, r, g, b, clear);
    }

    private static void encode(SetGroupTintC2SPacket p, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        LuminaryProtocol.writeUtf(buf, p.groupName(), LuminaryProtocol.MAX_NAME);
        buf.writeFloat(p.r()); buf.writeFloat(p.g()); buf.writeFloat(p.b());
        buf.writeBoolean(p.clear());
    }

    private static SetGroupTintC2SPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.readStamped(buf, ID,
                stamp -> new SetGroupTintC2SPacket(stamp, "", 1f, 1f, 1f, false),
                b -> new SetGroupTintC2SPacket(b.readUtf(LuminaryProtocol.MAX_NAME),
                        b.readFloat(), b.readFloat(), b.readFloat(), b.readBoolean()));
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
