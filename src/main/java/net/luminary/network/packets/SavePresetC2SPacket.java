package net.luminary.network.packets;

import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): the selected light's
 * values to keep as a named preset, replacing any preset of that name, with its base colour and
 * brightness and its gobo. Sent by the editor's Save Preset button. {@code goboIndex} is -1 for
 * none or 0..3; {@code goboName} is the image file, "" for none, or null when a short payload
 * carried no gobo. A blank name, or a type or falloff method out of range, is ignored, and one with a
 * value that is not a number, or is infinite, is refused with a chat line. Otherwise the server clamps
 * the values to the ranges a light keeps them in, sends the preset list to every client and saves it
 * to the world's {@code luminary/presets.json}. The server acts on it only from a player whose hello matched; one
 * stamped with another protocol is refused and the player is told in chat each time (see
 * {@link net.luminary.network.LuminaryPackets}).
 * <p>
 * Any change to this wire shape must bump {@code LuminaryProtocol.VERSION}.
 * {@code protocol} is the stamp the client wrote; anything other than
 * {@link LuminaryProtocol#VERSION} means it came from a mismatched build or failed its bounds
 * checks, the rest of the payload was skipped and the other fields are blank.
 */
public record SavePresetC2SPacket(
        int    protocol,
        String presetName,
        int    typeOrdinal,
        float  r, float g, float b,
        float  brightness, float radius,
        float  dx, float dy, float dz,
        float  angle, float innerAngle,
        int    falloffMethodOrdinal,
        float  hardness, float falloffExponent, float seedSpread,
        float  surfaceMul,
        float  brightR, float brightG, float brightB,
        float  fogMul, float absoluteMul,
        float  width, float height, float roll,
        float  glassTint,
        int    goboIndex, String goboName
) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<SavePresetC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "save_preset"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SavePresetC2SPacket> CODEC =
            StreamCodec.ofMember(SavePresetC2SPacket::encode, SavePresetC2SPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public SavePresetC2SPacket(
            String presetName, int typeOrdinal,
            float r, float g, float b,
            float brightness, float radius,
            float dx, float dy, float dz,
            float angle, float innerAngle,
            int falloffMethodOrdinal,
            float hardness, float falloffExponent, float seedSpread,
            float surfaceMul,
            float brightR, float brightG, float brightB,
            float fogMul, float absoluteMul,
            float width, float height, float roll,
            float glassTint,
            int goboIndex, String goboName) {
        this(LuminaryProtocol.VERSION, presetName, typeOrdinal, r, g, b, brightness, radius, dx, dy, dz,
                angle, innerAngle, falloffMethodOrdinal, hardness, falloffExponent, seedSpread, surfaceMul,
                brightR, brightG, brightB, fogMul, absoluteMul, width, height, roll, glassTint,
                goboIndex, goboName);
    }

    private static void encode(SavePresetC2SPacket p, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        LuminaryProtocol.writeUtf(buf, p.presetName(), LuminaryProtocol.MAX_NAME);
        buf.writeInt(p.typeOrdinal());
        buf.writeFloat(p.r()); buf.writeFloat(p.g()); buf.writeFloat(p.b());
        buf.writeFloat(p.brightness()); buf.writeFloat(p.radius());
        buf.writeFloat(p.dx()); buf.writeFloat(p.dy()); buf.writeFloat(p.dz());
        buf.writeFloat(p.angle()); buf.writeFloat(p.innerAngle());
        buf.writeInt(p.falloffMethodOrdinal());
        buf.writeFloat(p.hardness()); buf.writeFloat(p.falloffExponent()); buf.writeFloat(p.seedSpread());
        buf.writeFloat(p.surfaceMul());
        buf.writeFloat(p.brightR()); buf.writeFloat(p.brightG()); buf.writeFloat(p.brightB());
        buf.writeFloat(p.fogMul()); buf.writeFloat(p.absoluteMul());
        buf.writeFloat(p.width()); buf.writeFloat(p.height()); buf.writeFloat(p.roll());
        buf.writeFloat(p.glassTint());
        buf.writeInt(p.goboIndex());
        LuminaryProtocol.writeUtf(buf, p.goboName() == null ? "" : p.goboName(), LuminaryProtocol.MAX_NAME);
    }

    private static SavePresetC2SPacket decode(RegistryFriendlyByteBuf buf) {
        // The stamp is checked before anything else: a mismatched build's payload is skipped whole,
        // and the handler tells the player instead of the read failing and disconnecting them.
        return LuminaryProtocol.readStamped(buf, ID, SavePresetC2SPacket::skipped, b -> new SavePresetC2SPacket(
                b.readUtf(LuminaryProtocol.MAX_NAME), b.readInt(),
                b.readFloat(), b.readFloat(), b.readFloat(),
                b.readFloat(), b.readFloat(),
                b.readFloat(), b.readFloat(), b.readFloat(),
                b.readFloat(), b.readFloat(),
                b.readInt(),
                b.readFloat(), b.readFloat(), b.readFloat(),
                b.readFloat(),
                b.readFloat(), b.readFloat(), b.readFloat(),
                b.readFloat(), b.readFloat(),
                b.readFloat(), b.readFloat(), b.readFloat(),
                // Last, and read only if present, so a short payload saves at the default and
                // with no gobo.
                b.isReadable() ? b.readFloat() : net.luminary.preset.LightPreset.DEFAULT_GLASS_TINT,
                b.isReadable() ? b.readInt() : -1,
                b.isReadable() ? b.readUtf(LuminaryProtocol.MAX_NAME) : null));
    }

    private static SavePresetC2SPacket skipped(int stamp) {
        return new SavePresetC2SPacket(stamp, "", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0, net.luminary.preset.LightPreset.DEFAULT_GLASS_TINT, -1, null);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
