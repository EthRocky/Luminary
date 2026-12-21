package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.luminary.scene.LuminaryScene;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Server to client: every scene with its active flag, fade-in, time trigger and light ids, replacing
 * the client's list. Sent to every player whose hello matched whenever scenes change (command, API
 * or a time-of-day trigger), and to each player once their hello matches.
 * A null {@code scenes} list means the payload failed its bounds checks and was skipped.
 */
public record SyncScenesS2CPacket(List<SceneEntry> scenes) implements CustomPacketPayload {

    /**
     * One scene as clients see it: id, name, active flag, fade-in in ticks, member light ids, and the
     * time of day (0..23999) that activates it, below 0 for none. Stored looks are not sent.
     */
    public record SceneEntry(UUID id, String name, boolean active, int fadeInTicks, List<UUID> lightIds, int timeTriggerTick) {}

    public static final CustomPacketPayload.Type<SyncScenesS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "sync_scenes"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SyncScenesS2CPacket> CODEC =
            StreamCodec.ofMember(SyncScenesS2CPacket::encode, SyncScenesS2CPacket::decode);

    /** A packet carrying these scenes, with each light id list copied. */
    public static SyncScenesS2CPacket from(Collection<LuminaryScene> scenes) {
        List<SceneEntry> entries = new ArrayList<>(scenes.size());
        for (LuminaryScene s : scenes)
            entries.add(new SceneEntry(s.getId(), s.getName(), s.isActive(), s.getFadeInTicks(), new ArrayList<>(s.getLightIds()), s.getTimeTriggerTick()));
        return new SyncScenesS2CPacket(entries);
    }

    private static void encode(SyncScenesS2CPacket packet, RegistryFriendlyByteBuf buf) {
        buf.writeInt(packet.scenes().size());
        for (SceneEntry e : packet.scenes()) {
            buf.writeUUID(e.id());
            LuminaryProtocol.writeUtf(buf, e.name(), LuminaryProtocol.MAX_NAME);
            buf.writeBoolean(e.active());
            buf.writeInt(e.fadeInTicks());
            buf.writeInt(e.lightIds().size());
            for (UUID id : e.lightIds()) buf.writeUUID(id);
            buf.writeInt(e.timeTriggerTick());
        }
    }

    private static SyncScenesS2CPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.guarded(buf, ID, SyncScenesS2CPacket::decodeBody, () -> new SyncScenesS2CPacket(null));
    }

    private static SyncScenesS2CPacket decodeBody(RegistryFriendlyByteBuf buf) {
        int count = LuminaryProtocol.checkCount(buf, buf.readInt(),
                LuminaryProtocol.MAX_SCENES, LuminaryProtocol.MIN_SCENE_BYTES);
        List<SceneEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            UUID id         = buf.readUUID();
            String name     = buf.readUtf(LuminaryProtocol.MAX_NAME);
            boolean active  = buf.readBoolean();
            int fadeIn      = buf.readInt();
            int lc          = LuminaryProtocol.checkCount(buf, buf.readInt(),
                    LuminaryProtocol.MAX_IDS, LuminaryProtocol.MIN_UUID_BYTES);
            List<UUID> ids  = new ArrayList<>(lc);
            for (int j = 0; j < lc; j++) ids.add(buf.readUUID());
            int timeTrigger = buf.readInt();
            entries.add(new SceneEntry(id, name, active, fadeIn, ids, timeTrigger));
        }
        return new SyncScenesS2CPacket(entries);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
