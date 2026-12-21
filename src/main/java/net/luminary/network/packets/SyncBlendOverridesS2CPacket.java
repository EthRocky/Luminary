package net.luminary.network.packets;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: the per-light weights of a blend between two scenes; an empty map ends the
 * blend. Sent to every player whose hello matched by {@code /luminary scene blend},
 * {@code /luminary scene blend clear} and the API, and to a joining player once their hello
 * matches, with the blend in effect or an empty map. Not saved.
 * A null {@code overrides} map means the payload failed its bounds checks and was skipped.
 */
public record SyncBlendOverridesS2CPacket(Map<UUID, Float> overrides) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SyncBlendOverridesS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "sync_blend_overrides"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SyncBlendOverridesS2CPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        buf.writeInt(packet.overrides.size());
                        for (Map.Entry<UUID, Float> e : packet.overrides.entrySet()) {
                            buf.writeUUID(e.getKey());
                            buf.writeFloat(e.getValue());
                        }
                    },
                    buf -> LuminaryProtocol.guarded(buf, SyncBlendOverridesS2CPacket.ID, b -> {
                        int size = LuminaryProtocol.checkCount(b, b.readInt(),
                                LuminaryProtocol.MAX_IDS, LuminaryProtocol.MIN_BLEND_BYTES);
                        Map<UUID, Float> map = new HashMap<>();
                        for (int i = 0; i < size; i++) map.put(b.readUUID(), b.readFloat());
                        return new SyncBlendOverridesS2CPacket(map);
                    }, () -> new SyncBlendOverridesS2CPacket(null))
            );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
