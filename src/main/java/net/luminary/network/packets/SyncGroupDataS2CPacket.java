package net.luminary.network.packets;

import java.util.*;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: every group tint, group parent and exclusive set, replacing the client's. Sent
 * to every player whose hello matched whenever any of them changes (editor, command or API), and to
 * each player once their hello matches.
 * Null maps mean the payload failed its bounds checks and was skipped.
 */
public record SyncGroupDataS2CPacket(
        Map<String, float[]>       tints,
        Map<String, String>        parents,
        Map<String, Set<String>>   exclusiveSets
) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SyncGroupDataS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "sync_group_data"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SyncGroupDataS2CPacket> CODEC =
            StreamCodec.ofMember(SyncGroupDataS2CPacket::encode, SyncGroupDataS2CPacket::decode);

    private static void encode(SyncGroupDataS2CPacket p, RegistryFriendlyByteBuf buf) {
        buf.writeInt(p.tints().size());
        for (Map.Entry<String, float[]> e : p.tints().entrySet()) {
            LuminaryProtocol.writeUtf(buf, e.getKey(), LuminaryProtocol.MAX_NAME);
            buf.writeFloat(e.getValue()[0]); buf.writeFloat(e.getValue()[1]); buf.writeFloat(e.getValue()[2]);
        }
        buf.writeInt(p.parents().size());
        for (Map.Entry<String, String> e : p.parents().entrySet()) {
            LuminaryProtocol.writeUtf(buf, e.getKey(), LuminaryProtocol.MAX_NAME);
            LuminaryProtocol.writeUtf(buf, e.getValue(), LuminaryProtocol.MAX_NAME);
        }
        buf.writeInt(p.exclusiveSets().size());
        for (Map.Entry<String, Set<String>> e : p.exclusiveSets().entrySet()) {
            LuminaryProtocol.writeUtf(buf, e.getKey(), LuminaryProtocol.MAX_NAME);
            buf.writeInt(e.getValue().size());
            for (String g : e.getValue()) LuminaryProtocol.writeUtf(buf, g, LuminaryProtocol.MAX_NAME);
        }
    }

    private static SyncGroupDataS2CPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.guarded(buf, ID, SyncGroupDataS2CPacket::decodeBody,
                () -> new SyncGroupDataS2CPacket(null, null, null));
    }

    private static SyncGroupDataS2CPacket decodeBody(RegistryFriendlyByteBuf buf) {
        int tc = LuminaryProtocol.checkCount(buf, buf.readInt(),
                LuminaryProtocol.MAX_GROUPS, LuminaryProtocol.MIN_TINT_BYTES);
        Map<String, float[]> tints = new LinkedHashMap<>(tc);
        for (int i = 0; i < tc; i++) {
            String name = buf.readUtf(LuminaryProtocol.MAX_NAME);
            tints.put(name, new float[]{buf.readFloat(), buf.readFloat(), buf.readFloat()});
        }
        int pc = LuminaryProtocol.checkCount(buf, buf.readInt(),
                LuminaryProtocol.MAX_GROUPS, LuminaryProtocol.MIN_PARENT_BYTES);
        Map<String, String> parents = new LinkedHashMap<>(pc);
        for (int i = 0; i < pc; i++) {
            parents.put(buf.readUtf(LuminaryProtocol.MAX_NAME), buf.readUtf(LuminaryProtocol.MAX_NAME));
        }
        int xc = LuminaryProtocol.checkCount(buf, buf.readInt(),
                LuminaryProtocol.MAX_GROUPS, LuminaryProtocol.MIN_XSET_BYTES);
        Map<String, Set<String>> xsets = new LinkedHashMap<>(xc);
        for (int i = 0; i < xc; i++) {
            String setName = buf.readUtf(LuminaryProtocol.MAX_NAME);
            int gc = LuminaryProtocol.checkCount(buf, buf.readInt(),
                    LuminaryProtocol.MAX_GROUPS, LuminaryProtocol.MIN_STRING_BYTES);
            Set<String> groups = new LinkedHashSet<>(gc);
            for (int j = 0; j < gc; j++) groups.add(buf.readUtf(LuminaryProtocol.MAX_NAME));
            xsets.put(setName, groups);
        }
        return new SyncGroupDataS2CPacket(tints, parents, xsets);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
