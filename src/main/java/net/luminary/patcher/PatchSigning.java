package net.luminary.patcher;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Checks the signatures on the online patch list's releases (format in docs/SHADERPACK-MANIFEST.md).
 *
 * <p>A signed release carries {@code "signature": {"key", "payload", "sig"}}, or a list of them so a
 * key can be replaced. {@code key} names the key, {@code payload} is a JSON text holding a copy of the
 * pack (without its releases) and of the release (without its signature), and {@code sig} is the
 * Ed25519 signature, in base64, over the UTF-8 bytes of {@link #CONTEXT} followed by {@code payload}
 * exactly as the list carries it. A payload holding a lone surrogate has no UTF-8 bytes and is never
 * verified. {@link PatchListParser} checks the signature here and then that the copy in the payload
 * is the list's own pack and release. tools/SignPatchList.java writes them.
 *
 * <p>Uses java.security only, so it runs on a dedicated server for the game tests too, and never
 * throws: a key or signature that can't be read, or a Java runtime without Ed25519, counts as not
 * verified, with the reason.
 */
public final class PatchSigning {

    /** What every signed text starts with, so a signature made for anything else never passes here. */
    public static final String CONTEXT = "luminary-patch-release/1\n";

    /** The key the list is signed with. */
    public static final String PRIMARY_KEY_ID = "ethrocky-1";
    /** The offline backup key, for when the primary key is lost or has to be replaced. */
    public static final String BACKUP_KEY_ID = "ethrocky-backup-1";

    /** The public keys this jar trusts, by key id: X.509 SubjectPublicKeyInfo in base64. */
    private static final Map<String, String> JAR_KEYS;
    static {
        Map<String, String> keys = new LinkedHashMap<>();
        keys.put(PRIMARY_KEY_ID, "MCowBQYDK2VwAyEAXTOvwNHSLTfgU8ccG22hCRT1+jJstMHD5E8TTJb7djY=");
        keys.put(BACKUP_KEY_ID, "MCowBQYDK2VwAyEATPqwFu0Ea924U+d42c5+S1A/G//cPZaEsVSEJKi3zOQ=");
        JAR_KEYS = Collections.unmodifiableMap(keys);
    }

    /** The reason a signed release gives when this Java runtime has no Ed25519. RemotePatchList logs
     *  it once rather than once a release. */
    public static final String NO_ED25519 = "it is signed, but this Java runtime has no Ed25519 to check the signature";

    /** The reason a signed text holding a lone surrogate gives (see {@link #message}). */
    public static final String BROKEN_TEXT = "its signed text holds a lone surrogate, which UTF-8 can't write";

    private static final String ALGORITHM = "Ed25519";
    private static final int SIGNATURE_BYTES = 64;

    private static volatile Boolean available;
    private static volatile Keys jarKeys;

    private PatchSigning() {}

    /** Public keys by key id. Immutable. */
    public static final class Keys {
        /** No keys: every signed release counts as signed with a key this Luminary doesn't know. */
        public static final Keys NONE = new Keys(Map.of());

        private final Map<String, PublicKey> byId;

        private Keys(Map<String, PublicKey> byId) {
            this.byId = byId;
        }

        /** The key with this id, or null. */
        public PublicKey get(String id) {
            return id == null ? null : byId.get(id);
        }

        /** The key ids, in the order given. */
        public Set<String> ids() {
            return byId.keySet();
        }

        public boolean isEmpty() {
            return byId.isEmpty();
        }
    }

    /** The keys built into this jar ({@link #PRIMARY_KEY_ID} and {@link #BACKUP_KEY_ID}). A key that
     *  can't be read, which only a runtime without Ed25519 gives, is left out. Read once. */
    public static Keys jarKeys() {
        Keys k = jarKeys;
        if (k == null) {
            Map<String, PublicKey> keys = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : JAR_KEYS.entrySet()) {
                PublicKey key = publicKey(e.getValue());
                if (key != null) keys.put(e.getKey(), key);
            }
            k = new Keys(Collections.unmodifiableMap(keys));
            jarKeys = k;
        }
        return k;
    }

    /** The jar's public keys as X.509 base64, by key id, for a test or a tool to compare with. */
    public static Map<String, String> jarKeyText() {
        return JAR_KEYS;
    }

    /** Keys given by id, for a test with a key of its own. Null ids or keys are left out. */
    public static Keys of(Map<String, PublicKey> keys) {
        Map<String, PublicKey> out = new LinkedHashMap<>();
        if (keys != null) {
            for (Map.Entry<String, PublicKey> e : keys.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) out.put(e.getKey(), e.getValue());
            }
        }
        return out.isEmpty() ? Keys.NONE : new Keys(Collections.unmodifiableMap(out));
    }

    /** True when this Java runtime can check an Ed25519 signature. On Java 21 that is the
     *  jdk.crypto.ec module, which a trimmed runtime may leave out. Asked once. */
    public static boolean available() {
        Boolean a = available;
        if (a == null) {
            try {
                KeyFactory.getInstance(ALGORITHM);
                Signature.getInstance(ALGORITHM);
                a = Boolean.TRUE;
            } catch (GeneralSecurityException | RuntimeException e) {
                a = Boolean.FALSE;
            }
            available = a;
        }
        return a;
    }

    /** An Ed25519 public key from X.509 SubjectPublicKeyInfo in base64, or null when it can't be read. */
    public static PublicKey publicKey(String x509Base64) {
        if (x509Base64 == null) return null;
        try {
            byte[] der = Base64.getDecoder().decode(x509Base64.strip());
            return KeyFactory.getInstance(ALGORITHM).generatePublic(new X509EncodedKeySpec(der));
        } catch (GeneralSecurityException | RuntimeException e) {
            return null;
        }
    }

    /** The bytes a signature covers: {@link #CONTEXT} then the payload, in UTF-8. Null when the payload
     *  holds a lone surrogate, half of a character that UTF-8 can't write: String.getBytes would write
     *  '?' in its place, so a signature over a '?' would hold for that text too. */
    public static byte[] message(String payload) {
        return payload == null ? null : utf8(CONTEXT + payload);
    }

    /** The text as UTF-8, or null when it holds a lone surrogate, which UTF-8 can't write. Unlike
     *  String.getBytes, nothing is ever replaced, so two different texts never give the same bytes. */
    static byte[] utf8(String text) {
        try {
            java.nio.ByteBuffer b = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .encode(java.nio.CharBuffer.wrap(text));
            byte[] out = new byte[b.remaining()];
            b.get(out);
            return out;
        } catch (java.nio.charset.CharacterCodingException e) {
            return null;
        }
    }

    /**
     * Checks one signature: {@code sig} (base64) by the key {@code keyId} over {@link #message} of
     * {@code payload}. Null when it checks out, else why not, in a few words for a skip line. Only the
     * signature is checked here; whether the payload is the list's own release is the parser's job.
     */
    public static String verify(Keys keys, String keyId, String payload, String sig) {
        if (keyId == null || payload == null || sig == null) return "a signature lacks its key, payload or sig";
        PublicKey key = keys == null ? null : keys.get(keyId);
        if (key == null) {
            // Without Ed25519 the jar's own keys can't even be read, so say that rather than that the key is unknown.
            if (!available()) return NO_ED25519;
            return "it is signed with key " + quoted(keyId) + ", which this Luminary doesn't know";
        }
        if (!available()) return NO_ED25519;
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(sig.strip());
        } catch (IllegalArgumentException e) {
            return "its signature by " + quoted(keyId) + " isn't base64";
        }
        if (raw.length != SIGNATURE_BYTES) return "its signature by " + quoted(keyId) + " isn't 64 bytes";
        byte[] signed = message(payload);
        if (signed == null) return BROKEN_TEXT;
        try {
            Signature s = Signature.getInstance(ALGORITHM);
            s.initVerify(key);
            s.update(signed);
            return s.verify(raw) ? null : "its signature by " + quoted(keyId) + " doesn't match";
        } catch (GeneralSecurityException | RuntimeException e) {
            return "its signature by " + quoted(keyId) + " can't be checked (" + e.getClass().getSimpleName() + ")";
        }
    }

    /** Signs {@code payload} as {@link #verify} checks it: base64 Ed25519 over {@link #message}. Null
     *  when it can't be signed. For game tests; the list itself is signed by tools/SignPatchList.java. */
    public static String sign(PrivateKey key, String payload) {
        byte[] signed = message(payload);
        if (key == null || signed == null) return null;
        try {
            Signature s = Signature.getInstance(ALGORITHM);
            s.initSign(key);
            s.update(signed);
            return Base64.getEncoder().encodeToString(s.sign());
        } catch (GeneralSecurityException | RuntimeException e) {
            return null;
        }
    }

    /** A key id for a skip line, cut short and quoted as JSON so nothing in it can break the line. */
    private static String quoted(String id) {
        String s = id.length() > 40 ? id.substring(0, 40) + "..." : id;
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < ' ' || c == 0x7f) out.append(String.format("\\u%04x", (int) c));
            else out.append(c);
        }
        return out.append('"').toString();
    }
}
