package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Server to client: the full per-player post-processing override table; each client applies its own
 * entry, and the names ride along for the editor. Sent to every player whose hello matched whenever
 * an entry is set or cleared (editor, command or API), and to each player once their hello matches.
 * A null {@code entries} list means the payload failed its bounds checks and was skipped.
 */
public record SyncPlayerPostProcessS2CPacket(List<Entry> entries) implements CustomPacketPayload {

    /**
     * One player's override: their id, the name shown for them, exposure bias in stops (0 is
     * neutral), and saturation, contrast and bloom as multipliers (1 is neutral).
     */
    public record Entry(
            UUID player,
            String name,
            float exposureBias,
            float saturation,
            float contrast,
            float bloom
    ) {}

    public static final CustomPacketPayload.Type<SyncPlayerPostProcessS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "sync_player_post_process"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SyncPlayerPostProcessS2CPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        buf.writeVarInt(packet.entries().size());
                        for (Entry e : packet.entries()) {
                            buf.writeUUID(e.player());
                            LuminaryProtocol.writeUtf(buf, e.name(), LuminaryProtocol.MAX_NAME);
                            buf.writeFloat(e.exposureBias());
                            buf.writeFloat(e.saturation());
                            buf.writeFloat(e.contrast());
                            buf.writeFloat(e.bloom());
                        }
                    },
                    buf -> LuminaryProtocol.guarded(buf, SyncPlayerPostProcessS2CPacket.ID, b -> {
                        int count = LuminaryProtocol.checkCount(b, b.readVarInt(),
                                LuminaryProtocol.MAX_PLAYERS, LuminaryProtocol.MIN_PLAYER_PP_BYTES);
                        List<Entry> entries = new ArrayList<>(count);
                        for (int i = 0; i < count; i++) {
                            entries.add(new Entry(b.readUUID(), b.readUtf(LuminaryProtocol.MAX_NAME),
                                    b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat()));
                        }
                        return new SyncPlayerPostProcessS2CPacket(List.copyOf(entries));
                    }, () -> new SyncPlayerPostProcessS2CPacket(null))
            );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
