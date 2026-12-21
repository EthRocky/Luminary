package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.luminary.preset.LightPreset;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Server to client: every preset, replacing the client's list. Sent to every player whose hello
 * matched whenever a preset is saved or deleted (editor, command or API), and to each player once
 * their hello matches.
 * <p>
 * Any change to this wire shape must bump {@code LuminaryProtocol.VERSION}.
 * {@code protocol} is the stamp the server wrote. A null {@code presets} list means the rest of the
 * payload was skipped: it came from a mismatched build when {@code protocol} differs from this
 * build's, and otherwise it failed its bounds checks.
 */
public record SyncPresetsS2CPacket(int protocol, List<LightPreset> presets) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SyncPresetsS2CPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "sync_presets"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SyncPresetsS2CPacket> CODEC =
            StreamCodec.ofMember(SyncPresetsS2CPacket::encode, SyncPresetsS2CPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public SyncPresetsS2CPacket(List<LightPreset> presets) {
        this(LuminaryProtocol.VERSION, presets);
    }

    /** For senders: a stamped payload holding a copy of {@code presets}, so the server's later
     *  changes to that collection don't reach a payload still waiting to be sent. */
    public static SyncPresetsS2CPacket from(Collection<LightPreset> presets) {
        return new SyncPresetsS2CPacket(new ArrayList<>(presets));
    }

    private static void encode(SyncPresetsS2CPacket p, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        buf.writeInt(p.presets().size());
        for (LightPreset pr : p.presets()) {
            LuminaryProtocol.writeUtf(buf, pr.name, LuminaryProtocol.MAX_NAME);
            buf.writeInt(pr.typeOrdinal);
            buf.writeFloat(pr.r); buf.writeFloat(pr.g); buf.writeFloat(pr.b);
            buf.writeFloat(pr.brightness);
            buf.writeFloat(pr.radius);
            buf.writeFloat(pr.dx); buf.writeFloat(pr.dy); buf.writeFloat(pr.dz);
            buf.writeFloat(pr.angle);
            buf.writeFloat(pr.innerAngle);
            buf.writeInt(pr.falloffMethodOrdinal);
            buf.writeFloat(pr.hardness);
            buf.writeFloat(pr.falloffExponent);
            buf.writeFloat(pr.seedSpread);
            buf.writeFloat(pr.surfaceMul);
            buf.writeFloat(pr.brightR); buf.writeFloat(pr.brightG); buf.writeFloat(pr.brightB);
            buf.writeFloat(pr.fogMul);
            buf.writeFloat(pr.absoluteMul);
            buf.writeFloat(pr.width); buf.writeFloat(pr.height); buf.writeFloat(pr.roll);
        }
        // Glass tint goes after the whole list and is read only if present, so a short payload keeps
        // the default. Builds from before glass tint carry no stamp and are skipped in decode.
        for (LightPreset pr : p.presets()) buf.writeFloat(pr.glassTint);
        // The gobo goes after that, for each preset whether it holds one (one saved before presets
        // held the gobo does not), then the number and file name.
        for (LightPreset pr : p.presets()) {
            buf.writeBoolean(pr.hasGobo());
            if (pr.hasGobo()) {
                buf.writeInt(pr.goboIndex);
                LuminaryProtocol.writeUtf(buf, pr.goboName, LuminaryProtocol.MAX_NAME);
            }
        }
    }

    private static SyncPresetsS2CPacket decode(RegistryFriendlyByteBuf buf) {
        // Checked before anything else: a mismatched build's list is skipped whole, and the client
        // tells the player instead of the read failing and disconnecting them.
        int stamp = LuminaryProtocol.readPeerStamp(buf);
        if (stamp != LuminaryProtocol.VERSION) return new SyncPresetsS2CPacket(stamp, null);
        return LuminaryProtocol.guarded(buf, ID, SyncPresetsS2CPacket::decodeBody,
                () -> new SyncPresetsS2CPacket(LuminaryProtocol.VERSION, null));
    }

    private static SyncPresetsS2CPacket decodeBody(RegistryFriendlyByteBuf buf) {
        int count = LuminaryProtocol.checkCount(buf, buf.readInt(),
                LuminaryProtocol.MAX_PRESETS, LuminaryProtocol.MIN_PRESET_BYTES);
        List<LightPreset> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            LightPreset p   = new LightPreset();
            p.name          = buf.readUtf(LuminaryProtocol.MAX_NAME);
            p.typeOrdinal   = buf.readInt();
            p.r = buf.readFloat(); p.g = buf.readFloat(); p.b = buf.readFloat();
            p.brightness    = buf.readFloat();
            p.radius        = buf.readFloat();
            p.dx = buf.readFloat(); p.dy = buf.readFloat(); p.dz = buf.readFloat();
            p.angle         = buf.readFloat();
            p.innerAngle    = buf.readFloat();
            p.falloffMethodOrdinal = buf.readInt();
            p.hardness      = buf.readFloat();
            p.falloffExponent = buf.readFloat();
            p.seedSpread    = buf.readFloat();
            p.surfaceMul    = buf.readFloat();
            p.brightR = buf.readFloat(); p.brightG = buf.readFloat(); p.brightB = buf.readFloat();
            p.fogMul        = buf.readFloat();
            p.absoluteMul   = buf.readFloat();
            p.width = buf.readFloat(); p.height = buf.readFloat(); p.roll = buf.readFloat();
            list.add(p);
        }
        if (buf.readableBytes() >= list.size() * Float.BYTES) {
            for (LightPreset p : list) p.glassTint = buf.readFloat();
        }
        if (buf.isReadable()) {
            for (LightPreset p : list) {
                if (!buf.readBoolean()) continue;
                p.goboIndex = buf.readInt();
                p.goboName = buf.readUtf(LuminaryProtocol.MAX_NAME);
            }
        }
        return new SyncPresetsS2CPacket(list);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
