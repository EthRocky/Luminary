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
 * Server to client: the receiving player's own per-light overrides (recolour, brightness, hide),
 * which only that player sees. Sent to that player alone, their whole table each time, when a
 * command or the API changes one of their overrides or deletes a light they had one for, and once
 * their hello matches; an empty table then clears anything left from an earlier server. Nothing on
 * the client sets these, and the server does not save them. A null {@code entries} list means the
 * payload failed its bounds checks and was skipped.
 */
public record SyncPlayerLightsS2CPacket(List<Entry> entries) implements CustomPacketPayload {

    /** hasColor/hasBrightness gate which fields are overridden; unset fields follow the light. */
    public record Entry(
            UUID lightId,
            boolean hasColor, float r, float g, float b,
            boolean hasBrightness, float brightness,
            boolean hidden
    ) {}

    public static final CustomPacketPayload.Type<SyncPlayerLightsS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "sync_player_lights"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SyncPlayerLightsS2CPacket> CODEC =
            StreamCodec.ofMember(
                    (packet, buf) -> {
                        buf.writeVarInt(packet.entries().size());
                        for (Entry e : packet.entries()) {
                            buf.writeUUID(e.lightId());
                            buf.writeBoolean(e.hasColor());
                            buf.writeFloat(e.r());
                            buf.writeFloat(e.g());
                            buf.writeFloat(e.b());
                            buf.writeBoolean(e.hasBrightness());
                            buf.writeFloat(e.brightness());
                            buf.writeBoolean(e.hidden());
                        }
                    },
                    buf -> LuminaryProtocol.guarded(buf, SyncPlayerLightsS2CPacket.ID, b -> {
                        int count = LuminaryProtocol.checkCount(b, b.readVarInt(),
                                LuminaryProtocol.MAX_IDS, LuminaryProtocol.MIN_PLAYER_LIGHT_BYTES);
                        List<Entry> entries = new ArrayList<>(count);
                        for (int i = 0; i < count; i++) {
                            entries.add(new Entry(b.readUUID(),
                                    b.readBoolean(), b.readFloat(), b.readFloat(), b.readFloat(),
                                    b.readBoolean(), b.readFloat(),
                                    b.readBoolean()));
                        }
                        return new SyncPlayerLightsS2CPacket(List.copyOf(entries));
                    }, () -> new SyncPlayerLightsS2CPacket(null))
            );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
