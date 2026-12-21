package net.luminary.network.packets;

import java.util.UUID;
import net.luminary.light.LightFx;
import net.luminary.network.LuminaryProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server, operator only (permission level 2, checked by the server): every editable
 * property of one light at once. Sent by the editor's property controls, undo and redo, paste, edits
 * to several selected lights, and the gizmo's range and cone drags. A type, falloff method or shadow
 * mode out of range is ignored. On a light that is locked and stays locked the server takes only
 * the notes, and if they are unchanged sends the sender the light as it is. A value that is not a
 * number, or is infinite, refuses the whole edit the same way. Otherwise it applies everything except
 * a name or group a command couldn't take ({@code LightNames}) or a name another light has in any
 * case, which keep the old one; an empty group clears it. It copies the render properties to a linked
 * light, sends the changed lights to every client and saves them with the world if they are
 * persistent. The server acts on it only from a
 * player whose hello matched and only with this build's stamp, see
 * {@link net.luminary.network.LuminaryPackets}.
 * <p>
 * The colour and brightness are the light's base settings ({@code LuminaryLight.getBase}). The
 * sender says in {@code brightnessEdited} and {@code colorEdited} whether this edit sets them: the
 * Brightness or Colour control was changed, or an undo step or paste changes them. The server takes
 * them only then. Every edit sends the whole set, so without this a gizmo move or other edit built
 * before a change the server made had reached the sender (a timeline reaching its end, a fade, a
 * group toggle) would undo that change.
 * <p>
 * Any change to this wire shape must bump {@code LuminaryProtocol.VERSION}.
 * {@code protocol} is the stamp the client wrote; see {@link LuminaryProtocol.Stamped}.
 */
public record UpdateLightPropertiesC2SPacket(
        int protocol,
        UUID id,
        String name,
        int typeOrdinal,
        float r, float g, float b,
        float brightness,
        float radius,
        String group,
        boolean persistent,
        float dx, float dy, float dz,
        float angle,
        float hardness,
        int falloffMethodOrdinal,
        float falloffExponent,
        float seedSpread,
        float innerAngle,
        float surfaceMul,
        float brightR, float brightG, float brightB,
        float fogMul,
        float width, float height, float roll,
        boolean locked,
        String notes,
        boolean cameraRelative,
        float absoluteMul,
        boolean blockShadows,
        int shadowModeOrdinal,
        float shadowBlockRange,
        float glassTint,
        LightFx fx,
        boolean brightnessEdited,
        boolean colorEdited
) implements CustomPacketPayload, LuminaryProtocol.Stamped {

    public static final CustomPacketPayload.Type<UpdateLightPropertiesC2SPacket> ID =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("luminary", "update_light_props"));

    public static final StreamCodec<RegistryFriendlyByteBuf, UpdateLightPropertiesC2SPacket> CODEC =
            StreamCodec.ofMember(UpdateLightPropertiesC2SPacket::encode, UpdateLightPropertiesC2SPacket::decode);

    /** For senders: stamped with this build's protocol. */
    public UpdateLightPropertiesC2SPacket(
            UUID id, String name, int typeOrdinal,
            float r, float g, float b,
            float brightness, float radius,
            String group, boolean persistent,
            float dx, float dy, float dz,
            float angle, float hardness,
            int falloffMethodOrdinal, float falloffExponent, float seedSpread,
            float innerAngle, float surfaceMul,
            float brightR, float brightG, float brightB,
            float fogMul,
            float width, float height, float roll,
            boolean locked, String notes, boolean cameraRelative,
            float absoluteMul, boolean blockShadows, int shadowModeOrdinal, float shadowBlockRange,
            float glassTint, LightFx fx, boolean brightnessEdited, boolean colorEdited) {
        this(LuminaryProtocol.VERSION, id, name, typeOrdinal, r, g, b, brightness, radius, group, persistent,
                dx, dy, dz, angle, hardness, falloffMethodOrdinal, falloffExponent, seedSpread, innerAngle,
                surfaceMul, brightR, brightG, brightB, fogMul, width, height, roll, locked, notes, cameraRelative,
                absoluteMul, blockShadows, shadowModeOrdinal, shadowBlockRange, glassTint, fx,
                brightnessEdited, colorEdited);
    }

    private static void encode(UpdateLightPropertiesC2SPacket packet, RegistryFriendlyByteBuf buf) {
        LuminaryProtocol.writeStamp(buf);
        buf.writeUUID(packet.id());
        LuminaryProtocol.writeUtf(buf, packet.name(), LuminaryProtocol.MAX_NAME);
        buf.writeInt(packet.typeOrdinal());
        buf.writeFloat(packet.r());
        buf.writeFloat(packet.g());
        buf.writeFloat(packet.b());
        buf.writeFloat(packet.brightness());
        buf.writeFloat(packet.radius());
        LuminaryProtocol.writeUtf(buf, packet.group() != null ? packet.group() : "", LuminaryProtocol.MAX_NAME);
        buf.writeBoolean(packet.persistent());
        buf.writeFloat(packet.dx());
        buf.writeFloat(packet.dy());
        buf.writeFloat(packet.dz());
        buf.writeFloat(packet.angle());
        buf.writeFloat(packet.hardness());
        buf.writeInt(packet.falloffMethodOrdinal());
        buf.writeFloat(packet.falloffExponent());
        buf.writeFloat(packet.seedSpread());
        buf.writeFloat(packet.innerAngle());
        buf.writeFloat(packet.surfaceMul());
        buf.writeFloat(packet.brightR());
        buf.writeFloat(packet.brightG());
        buf.writeFloat(packet.brightB());
        buf.writeFloat(packet.fogMul());
        buf.writeFloat(packet.width());
        buf.writeFloat(packet.height());
        buf.writeFloat(packet.roll());
        buf.writeBoolean(packet.locked());
        LuminaryProtocol.writeUtf(buf, packet.notes(), LuminaryProtocol.MAX_TEXT);
        buf.writeBoolean(packet.cameraRelative());
        buf.writeFloat(packet.absoluteMul());
        buf.writeBoolean(packet.blockShadows());
        buf.writeInt(packet.shadowModeOrdinal());
        buf.writeFloat(packet.shadowBlockRange());
        buf.writeFloat(packet.glassTint());
        LightFx.write(packet.fx(), buf);
        buf.writeBoolean(packet.brightnessEdited());
        buf.writeBoolean(packet.colorEdited());
    }

    private static UpdateLightPropertiesC2SPacket decode(RegistryFriendlyByteBuf buf) {
        return LuminaryProtocol.readStamped(buf, ID, UpdateLightPropertiesC2SPacket::dropped,
                b -> new UpdateLightPropertiesC2SPacket(
                        b.readUUID(),
                        b.readUtf(LuminaryProtocol.MAX_NAME),
                        b.readInt(),
                        b.readFloat(), b.readFloat(), b.readFloat(),
                        b.readFloat(),
                        b.readFloat(),
                        b.readUtf(LuminaryProtocol.MAX_NAME),
                        b.readBoolean(),
                        b.readFloat(), b.readFloat(), b.readFloat(),
                        b.readFloat(),
                        b.readFloat(),
                        b.readInt(),
                        b.readFloat(),
                        b.readFloat(),
                        b.readFloat(),
                        b.readFloat(),
                        b.readFloat(), b.readFloat(), b.readFloat(),
                        b.readFloat(),
                        b.readFloat(), b.readFloat(), b.readFloat(),
                        b.readBoolean(),
                        b.readUtf(LuminaryProtocol.MAX_TEXT),
                        b.readBoolean(),
                        b.readFloat(),
                        b.readBoolean(),
                        b.readInt(),
                        b.readFloat(),
                        b.readFloat(),
                        LightFx.read(b),
                        b.readBoolean(),
                        b.readBoolean()));
    }

    private static UpdateLightPropertiesC2SPacket dropped(int stamp) {
        return new UpdateLightPropertiesC2SPacket(stamp, LuminaryProtocol.NO_ID, "", 0, 0, 0, 0, 0, 0, "", false,
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false, "", false,
                0, false, 0, 0, 0, LightFx.OFF, false, false);
    }

    /** The payload type this packet is registered and sent under. */
    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return ID; }
}
