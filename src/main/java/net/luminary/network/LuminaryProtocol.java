package net.luminary.network;

import net.luminary.LuminaryMod;
import net.luminary.util.Plural;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * Version stamp and decoding guards for Luminary's payloads.
 * <p>
 * The stamp heads every payload whose shape changes between builds: the ones that carry whole
 * lights (sync/add/update), the preset ones (save/sync) and every client-to-server payload. Bump
 * {@link #VERSION}'s low byte whenever one of them changes shape: a mismatched side then drops the
 * payload cleanly instead of dying with a decode error deep in the packet pipeline.
 * <p>
 * The server only talks to a client that has said hello with this same stamp (see
 * {@link LuminaryPackets}), so the unstamped server-to-client payloads only ever meet a client of
 * the same build, or a newer client on an older server.
 * <p>
 * Every decoder that sizes a list, array or string from the wire checks it here first, so a bad
 * length is dropped with a warning instead of allocating a huge array or kicking the player.
 */
public final class LuminaryProtocol {

    /** "LUM" magic + version byte. The magic keeps a stampless older peer's first
     *  int (a light count, or UUID bits) from being mistaken for a valid stamp. */
    private static final int MAGIC = 0x4C554D00;
    // 4: lens flare, dust and subsurface ride on every light.
    // 5: presets carry glass tint, and the preset payloads carry this stamp.
    // 6: every client-to-server payload carries this stamp, and the client says hello on joining.
    // 7: clipboard exports, client actions and the client settings report have their own payloads.
    // 8: every light carries the own level and colour its timeline holds, presets carry the gobo, and
    // a property edit says whether it changes the brightness and colour.
    public static final int VERSION = MAGIC | 8;

    /**
     * NeoForge's version for every Luminary channel. It stays the same from build to build: NeoForge
     * turns away a channel whose version differs with its own message, which would show only two raw
     * numbers. Builds are told apart by the hello instead, and a client whose hello doesn't match
     * stays connected with Luminary off and is told so in chat (see {@link LuminaryPackets}). Older
     * builds carried {@link #VERSION} here, so NeoForge turns those away itself. The channels are
     * optional, so a client or server without Luminary still joins.
     */
    public static final String NEOFORGE_CHANNEL_VERSION = "luminary-hello";

    /** The first protocol whose preset payloads carry the stamp; an unstamped one is older. */
    public static final int PRESETS_STAMPED_SINCE = 5;

    /** The first protocol whose client-to-server payloads all carry the stamp. */
    public static final int C2S_STAMPED_SINCE = 6;

    /**
     * For {@link #serverLine}: a payload that has carried the stamp since its first build, as the hello
     * has, so one without a readable stamp comes from a build that can't be identified, not an older one.
     */
    public static final int ALWAYS_STAMPED = 0;

    /**
     * The protocol field of a client-to-server payload that carried this build's stamp but failed
     * its bounds checks. The server ignores it without a further warning: the decoder already gave one.
     */
    public static final int MALFORMED = -1;

    /** The id field of a payload that was dropped before its id was read. */
    public static final UUID NO_ID = new UUID(0L, 0L);

    // Hard caps for the decoders. Every list is also checked against the bytes left in the payload,
    // so these only have to sit well above anything a real world holds.
    public static final int MAX_LIGHTS = 65_536;
    /** Light ids in a scene, scene ids on a light, per-player light overrides, blend weights. */
    public static final int MAX_IDS = 65_536;
    public static final int MAX_SCENES = 16_384;
    public static final int MAX_PRESETS = 16_384;
    /** Group tints, group parents, exclusive sets and the groups in one set. */
    public static final int MAX_GROUPS = 16_384;
    public static final int MAX_PLAYERS = 65_536;
    public static final int MAX_KEYFRAMES = 16_384;
    public static final int MAX_TAGS = 65_536;
    public static final int MAX_GOBO_CHUNKS = 65_536;
    /** A client-to-server payload can never be bigger than this. */
    public static final int MAX_C2S_BYTES = 32_767;
    public static final int MAX_S2C_GOBO_BYTES = 1 << 20;
    /** A clipboard export of up to 64 MiB, in pieces of at most 512 KiB. */
    public static final int MAX_CLIPBOARD_CHUNKS = 128;
    public static final int MAX_CLIPBOARD_CHUNK_BYTES = 1 << 19;

    // Longest strings, in chars. Writers clip to the same length, so a reader never refuses a
    // string the other side was allowed to send.
    /** Light, scene, preset, group, player and gobo names. */
    public static final int MAX_NAME = 1_024;
    /** A light's addon tag keys and values, which LuminaryLight already clips to this. */
    public static final int MAX_TAG = 1_024;
    /** Free text such as a light's notes: the protocol's own string limit. */
    public static final int MAX_TEXT = 32_767;
    /** One value in the client settings report, such as a list of light ids. */
    public static final int MAX_SETTING_VALUE = 8_192;

    // Lower bounds on one entry's size on the wire, for the bytes-left check. They only have to stay
    // at or below the real size, so they are kept round and well under it.
    public static final int MIN_LIGHT_BYTES = 128;
    public static final int MIN_UUID_BYTES = 16;
    public static final int MIN_SCENE_BYTES = 28;
    public static final int MIN_PRESET_BYTES = 64;
    public static final int MIN_KEYFRAME_BYTES = 48;
    public static final int MIN_PLAYER_LIGHT_BYTES = 32;
    public static final int MIN_PLAYER_PP_BYTES = 32;
    public static final int MIN_BLEND_BYTES = 20;
    public static final int MIN_TINT_BYTES = 13;
    public static final int MIN_PARENT_BYTES = 2;
    public static final int MIN_XSET_BYTES = 5;
    public static final int MIN_STRING_BYTES = 1;
    public static final int MIN_TAG_BYTES = 2;

    private static final long DROP_WARN_INTERVAL_NANOS = 10_000_000_000L;

    private static long lastDropWarn;
    private static boolean dropWarned;
    private static int quietDrops;

    private LuminaryProtocol() {}

    /**
     * Implemented by every client-to-server payload except the hello. {@code protocol()} is the stamp
     * the client wrote, or {@link #MALFORMED}; for anything but {@link #VERSION} the other fields are
     * blank and the server ignores the payload.
     */
    public interface Stamped {
        int protocol();
    }

    /** Thrown by the bounds checks inside a decoder and caught by {@link #guarded}. */
    public static final class BadPayload extends RuntimeException {
        public BadPayload(String message) {
            super(message, null, false, false);
        }
    }

    /** Writes the stamp at the head of a stamped payload. */
    public static void writeStamp(FriendlyByteBuf buf) {
        buf.writeInt(VERSION);
    }

    /**
     * Reads a light payload's stamp and returns what the other side wrote, as {@link #readPeerStamp}
     * does. On a mismatch the rest of the payload is consumed. The client's chat line about the
     * mismatch is built from the stamp returned (see {@link #clientLine}).
     */
    public static int readLightStamp(FriendlyByteBuf buf) {
        return readPeerStamp(buf);
    }

    /**
     * Reads the stamp and returns what the other side wrote. On a mismatch the rest of the payload
     * is consumed, so the caller must not read any further. A payload too short to hold a stamp
     * counts as a mismatch.
     */
    public static int readPeerStamp(FriendlyByteBuf buf) {
        int theirs = buf.readableBytes() >= Integer.BYTES ? buf.readInt() : 0;
        if (theirs != VERSION) buf.skipBytes(buf.readableBytes());
        return theirs;
    }

    /**
     * Decodes a stamped client-to-server payload. A mismatched stamp gives {@code dropped} that stamp,
     * with the rest of the payload consumed; a matching one runs {@code body} under {@link #guarded},
     * whose dropped form is {@code dropped} given {@link #MALFORMED}.
     */
    public static <B extends FriendlyByteBuf, T> T readStamped(B buf, CustomPacketPayload.Type<?> type,
                                                               IntFunction<T> dropped, Function<B, T> body) {
        int stamp = readPeerStamp(buf);
        if (stamp != VERSION) return dropped.apply(stamp);
        return guarded(buf, type, body, () -> dropped.apply(MALFORMED));
    }

    /**
     * Runs a decoder body. A bad count or length, a short payload, a malformed varint or bytes left
     * over afterwards all give the dropped form instead, with the rest of the payload consumed so the
     * packet decoder finds nothing left over, and a warning at most every ten seconds. Any runtime
     * exception from the body counts, because vanilla's readers throw several kinds (a varint over
     * five bytes is a plain RuntimeException) and none of them may disconnect the sender.
     */
    public static <B extends FriendlyByteBuf, T> T guarded(B buf, CustomPacketPayload.Type<?> type,
                                                           Function<B, T> body, Supplier<T> dropped) {
        String why;
        try {
            T value = body.apply(buf);
            if (!buf.isReadable()) return value;
            why = Plural.of(buf.readableBytes(), "byte") + " left over";
        } catch (RuntimeException e) {
            why = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        buf.skipBytes(buf.readableBytes());
        warnDropped(type, why);
        return dropped.get();
    }

    /**
     * Checks a count read off the wire: not negative, not over {@code cap}, and no more entries than
     * the bytes left could hold at {@code minEntryBytes} each. Returns the count or throws
     * {@link BadPayload}.
     */
    public static int checkCount(FriendlyByteBuf buf, int count, int cap, int minEntryBytes) {
        if (count < 0 || count > cap || (long) count * minEntryBytes > buf.readableBytes()) {
            throw new BadPayload("a count of " + count + " with " + Plural.of(buf.readableBytes(), "byte") + " left");
        }
        return count;
    }

    /** A byte array of at most {@code cap} bytes, never sized past what the payload still holds.
     *  A negative or oversized length throws {@link BadPayload} before anything is allocated. */
    public static byte[] readBytes(FriendlyByteBuf buf, int cap) {
        int length = buf.readVarInt();
        if (length < 0 || length > cap || length > buf.readableBytes()) {
            throw new BadPayload("a byte array of " + length + " with " + Plural.of(buf.readableBytes(), "byte") + " left");
        }
        byte[] bytes = new byte[length];
        buf.readBytes(bytes);
        return bytes;
    }

    /** Writes a string clipped to {@code max} chars, the limit its reader allows. */
    public static void writeUtf(FriendlyByteBuf buf, String s, int max) {
        buf.writeUtf(s.length() > max ? s.substring(0, max) : s, max);
    }

    /** The enum constant at {@code ordinal}, or null when the ordinal is out of range. */
    public static <E extends Enum<E>> E enumAt(Class<E> type, int ordinal) {
        E[] all = type.getEnumConstants();
        return ordinal >= 0 && ordinal < all.length ? all[ordinal] : null;
    }

    /** Reads an int ordinal; one out of range throws {@link BadPayload}. */
    public static <E extends Enum<E>> E readEnum(FriendlyByteBuf buf, Class<E> type) {
        int ordinal = buf.readInt();
        E value = enumAt(type, ordinal);
        if (value == null) throw new BadPayload(type.getSimpleName() + " ordinal " + ordinal);
        return value;
    }

    private static synchronized void warnDropped(CustomPacketPayload.Type<?> type, String why) {
        long now = System.nanoTime();
        if (dropWarned && now - lastDropWarn < DROP_WARN_INTERVAL_NANOS) {
            quietDrops++;
            return;
        }
        LuminaryMod.LOGGER.warn("Luminary dropped a malformed {} payload ({}){}.", type.id(), why,
                quietDrops > 0 ? ", and " + quietDrops + " more since the last warning" : "");
        dropWarned = true;
        lastDropWarn = now;
        quietDrops = 0;
    }

    /** The protocol number in a stamp, or -1 when the payload carried no stamp. */
    public static int protocolOf(int stamp) {
        return (stamp & 0xFFFFFF00) == MAGIC ? stamp & 0xFF : -1;
    }

    /** "protocol 6", or for an unstamped payload the protocols from before its stamp. */
    public static String describeStamp(int stamp, int stampedSince) {
        int n = protocolOf(stamp);
        return n >= 0 ? "protocol " + n : "protocol " + (stampedSince - 1) + " or earlier";
    }

    /** This build's protocol number, 8 for 0.19.0. */
    public static int ours() {
        return protocolOf(VERSION);
    }

    /** "Luminary 0.19.0 (protocol 8)", or "Luminary protocol 8" when the version is not known. */
    private static String thisBuild(String version) {
        return version != null ? "Luminary " + version + " (protocol " + ours() + ")"
                : "Luminary protocol " + ours();
    }

    /** How the other side's protocol compares with this build's: below 0 older, above 0 newer, 0 the same
     *  number. A stamp with no protocol number counts as older, as it comes from a build from before the stamp. */
    private static int compare(int theirStamp) {
        int theirs = protocolOf(theirStamp);
        return theirs < 0 ? -1 : Integer.compare(theirs, ours());
    }

    /**
     * The chat line a client gives when the server's light list carries another protocol and the server
     * doesn't say so itself, without the "Luminary: " prefix. It says which side is older and gives both
     * protocol numbers. {@code myVersion} is this client's Luminary version, or null when the loader
     * doesn't report one.
     */
    public static String clientLine(int serverStamp, String myVersion) {
        int theirs = protocolOf(serverStamp);
        String me = thisBuild(myVersion);
        int cmp = compare(serverStamp);
        if (cmp < 0) {
            String server = theirs >= 0 ? "an older Luminary (protocol " + theirs + ")"
                    : "an older Luminary from before protocol numbers,";
            return "this server runs " + server + " and you run " + me + ", so its lights are off for you. "
                    + "Ask the server owner to update Luminary" + (myVersion != null ? " to " + myVersion : "")
                    + ", or join with the server's Luminary version.";
        }
        if (cmp > 0) {
            return "this server runs a newer Luminary (protocol " + theirs + ") and you run " + me
                    + ", so its lights are off for you. Update Luminary in your game to the server's version.";
        }
        // The same number with another stamp can't happen: the number and the magic make the stamp.
        return "this server runs a different Luminary build and you run " + me
                + ", so its lights are off for you. Use the same Luminary version as the server.";
    }

    /**
     * The chat line a server gives a player whose client is on another protocol, without the
     * "Luminary: " prefix. It says which side is older and gives both protocol numbers, then
     * {@code what}, such as "Luminary is off for you here". {@code stampedSince} is the first protocol
     * whose payload of this kind carries the stamp, so one without a stamp is from before it, "protocol 5
     * or earlier"; with {@link #ALWAYS_STAMPED} such a payload is from a build that can't be identified.
     * {@code serverVersion} is this server's Luminary version, or null when the loader doesn't report one.
     */
    public static String serverLine(int clientStamp, int stampedSince, String serverVersion, String what) {
        String me = thisBuild(serverVersion);
        boolean numbered = protocolOf(clientStamp) >= 0;
        int cmp = compare(clientStamp);
        if (cmp < 0 && (numbered || stampedSince > ALWAYS_STAMPED)) {
            return "this server runs " + me + " and your game runs an older Luminary ("
                    + describeStamp(clientStamp, stampedSince) + "), so " + what + ". Update Luminary in your game to "
                    + (serverVersion != null ? serverVersion : "the server's version") + ".";
        }
        if (cmp > 0) {
            return "this server runs " + me + " and your game runs a newer Luminary (protocol "
                    + protocolOf(clientStamp) + "), so " + what + ". Ask the server owner to update Luminary, or use "
                    + (serverVersion != null ? "Luminary " + serverVersion : "the server's Luminary version")
                    + " on this server.";
        }
        return "this server runs " + me + " and your game runs a Luminary build it can't identify, so " + what
                + ". Use the same Luminary version as the server.";
    }

    /**
     * The editor's one-line note for a server on another protocol, such as "Lights off: server protocol 3
     * is older than 8". Kept short, as the line doesn't wrap and would widen the editor.
     */
    public static String shortNote(int serverStamp) {
        int theirs = protocolOf(serverStamp);
        int cmp = compare(serverStamp);
        if (cmp < 0) {
            return theirs >= 0 ? "Lights off: server protocol " + theirs + " is older than " + ours()
                    : "Lights off: server Luminary is too old";
        }
        if (cmp > 0) return "Lights off: server protocol " + theirs + " is newer than " + ours();
        return "Lights off: server Luminary doesn't match";
    }
}
