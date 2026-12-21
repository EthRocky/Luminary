package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client to server: the player's own client-only settings (shadow quality, layout, visualiser and
 * the rest, see {@code net.luminary.ui.ClientActions}), sent once the server's protocol matched and
 * again whenever one changes. The server keeps the latest copy per connection so commands such as
 * {@code /luminary shadowquality} with no value can say, and return, what the player has. Nothing
 * else reads it, and nothing in it changes the world. {@code protocol} is the stamp the client wrote;
 * see {@link LuminaryProtocol.Stamped}. A null map means the payload failed its bounds checks.
 */
public record ClientSettingsC2SPacket(int protocol, Map<String, String> settings)
        implements CustomPacketPayload, LuminaryProtocol.Stamped {

    /** Most settings one report can hold. */
    public static final int MAX_SETTINGS = 64;

    public static final CustomPacketPayload.Type<ClientSettingsC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "client_settings"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ClientSettingsC2SPacket> CODEC =
            StreamCodec.ofMember(
                    (p, buf) -> {
                        LuminaryProtocol.writeStamp(buf);
                        buf.writeVarInt(p.settings().size());
                        for (Map.Entry<String, String> e : p.settings().entrySet()) {
                            LuminaryProtocol.writeUtf(buf, e.getKey(), LuminaryProtocol.MAX_NAME);
                            LuminaryProtocol.writeUtf(buf, e.getValue(), LuminaryProtocol.MAX_SETTING_VALUE);
                        }
                    },
                    buf -> LuminaryProtocol.readStamped(buf, ID,
                            stamp -> new ClientSettingsC2SPacket(stamp, null),
                            b -> {
                                int n = LuminaryProtocol.checkCount(b, b.readVarInt(), MAX_SETTINGS,
                                        LuminaryProtocol.MIN_TAG_BYTES);
                                Map<String, String> map = new LinkedHashMap<>();
                                for (int i = 0; i < n; i++) {
                                    String key = b.readUtf(LuminaryProtocol.MAX_NAME);
                                    map.put(key, b.readUtf(LuminaryProtocol.MAX_SETTING_VALUE));
                                }
                                return new ClientSettingsC2SPacket(LuminaryProtocol.VERSION, map);
                            }));

    /** For senders: stamped with this build's protocol. */
    public ClientSettingsC2SPacket(Map<String, String> settings) {
        this(LuminaryProtocol.VERSION, settings);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
