import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Signs every release of a Luminary shader pack patch list in place, then checks every signature.
 *
 *     java tools/SignPatchList.java <manifest.json> <private key file> [key id]
 *
 * The key id is ethrocky-1 when none is given; the backup key is ethrocky-backup-1. The private key
 * file holds a PKCS#8 Ed25519 key in base64 and must be outside any git repository, or this refuses to
 * run. The public key of each key id Luminary knows is built in here, as in PatchSigning. For any other
 * key id (a throwaway key for a test) the public key is read from the file beside the private key with
 * ".public.txt" in place of ".private.key" (its "x509=" line), and Luminary itself won't accept that
 * signature.
 *
 * Each release gets "signature": {"key", "payload", "sig"}, which replaces any signature it had.
 * payload is compact JSON, {"v":1,"pack":{the pack without "versions"},"release":{the release without
 * "signature"}}, and sig is the Ed25519 signature, in base64, over the UTF-8 bytes of
 * "luminary-patch-release/1\n" followed by payload (docs/SHADERPACK-MANIFEST.md). A release whose text
 * holds a lone surrogate, which UTF-8 can't write and Luminary refuses, stops this before anything is
 * written. The file is written the way tools/build_patch_list.py writes it (one space indents, text as
 * it is), after a copy of the original goes to <manifest.json>.bak. Then the file is read back and
 * every signature checked with the key id's public key, with its payload compared with the release it
 * sits in. Any failure puts the original back from the .bak copy and exits with 1. Either way the .bak
 * copy is removed once the file is final, so the folder holds only what is published. The key itself
 * is never printed.
 *
 * Plain JDK only (java.security for Ed25519, a small JSON reader and writer here), so it runs with no
 * build step.
 */
public final class SignPatchList {

    static final String CONTEXT = "luminary-patch-release/1\n";
    static final String DEFAULT_KEY_ID = "ethrocky-1";
    /** The public keys Luminary knows, by key id, as in PatchSigning. */
    static final Map<String, String> KNOWN_KEYS = new LinkedHashMap<>();
    static {
        KNOWN_KEYS.put("ethrocky-1", "MCowBQYDK2VwAyEAXTOvwNHSLTfgU8ccG22hCRT1+jJstMHD5E8TTJb7djY=");
        KNOWN_KEYS.put("ethrocky-backup-1", "MCowBQYDK2VwAyEATPqwFu0Ea924U+d42c5+S1A/G//cPZaEsVSEJKi3zOQ=");
    }

    public static void main(String[] args) {
        if (args.length < 2 || args.length > 3) {
            System.err.println("usage: java tools/SignPatchList.java <manifest.json> <private key file> [key id]");
            System.exit(2);
        }
        try {
            System.exit(run(Path.of(args[0]), Path.of(args[1]), args.length == 3 ? args[2] : DEFAULT_KEY_ID));
        } catch (Failure f) {
            System.err.println("SignPatchList: " + f.getMessage());
            System.exit(1);
        }
    }

    /** A reason to stop, said in one line. Never carries key material. */
    static final class Failure extends Exception {
        Failure(String message) {
            super(message);
        }
    }

    static int run(Path manifest, Path keyFile, String keyId) throws Failure {
        if (!keyId.matches("[A-Za-z0-9._-]{1,64}")) throw new Failure("key id '" + keyId + "' has characters a key id can't have");
        if (!Files.isRegularFile(manifest)) throw new Failure("no manifest at " + manifest);
        if (!Files.isRegularFile(keyFile)) throw new Failure("no private key file at " + keyFile);
        refuseKeyInRepository(keyFile, manifest);
        PublicKey publicKey = publicKeyFor(keyId, keyFile);
        PrivateKey privateKey = privateKey(keyFile);

        String original = read(manifest);
        Object root = new Json(original).document();
        List<Release> releases = releases(root);
        if (releases.isEmpty()) throw new Failure(manifest + " has no releases to sign");
        for (Release r : releases) {
            r.release.remove("signature");
            String payload = payload(r.pack, r.release);
            Map<String, Object> signature = new LinkedHashMap<>();
            signature.put("key", keyId);
            signature.put("payload", payload);
            try {
                signature.put("sig", sign(privateKey, payload));
            } catch (Failure f) {
                throw new Failure(r.packId() + "/" + r.releaseId() + ": " + f.getMessage() + "; nothing was written");
            }
            r.release.put("signature", signature);
        }

        Path backup = manifest.resolveSibling(manifest.getFileName() + ".bak");
        try {
            Files.copy(manifest, backup, StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(manifest, Json.pretty(root) + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new Failure("can't write " + manifest + " or its .bak copy (" + e.getClass().getSimpleName() + ")");
        }

        // Read back from disk, so what is checked is exactly what will be published.
        List<String> lines = new ArrayList<>();
        int bad = 0;
        try {
            for (Release r : releases(new Json(read(manifest)).document())) {
                String problem = check(r, keyId, publicKey);
                if (problem != null) bad++;
                lines.add((problem == null ? "OK    " : "FAIL  ") + r.packId() + "/" + r.releaseId() + " (" + r.status() + "): "
                        + (problem == null ? "signed by " + keyId + ", " + payloadOf(r).length() + " characters signed" : problem));
            }
        } catch (Failure f) {
            bad++;
            lines.add("FAIL  the signed file can't be read back: " + f.getMessage());
        }
        lines.forEach(System.out::println);
        if (bad > 0) {
            try {
                Files.copy(backup, manifest, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new Failure(bad + " signature(s) failed, and the original can't be put back from " + backup);
            }
            removeBackup(backup);
            System.out.println(bad + " of " + releases.size() + " release(s) failed the check; " + manifest + " is back as it was");
            return 1;
        }
        removeBackup(backup);
        System.out.println("Signed " + releases.size() + " release(s) in " + manifest + " with key " + keyId);
        return 0;
    }

    /** Removes the .bak copy once the list is final, so it is never published beside the list. Says so
     *  when it can't be removed. */
    static void removeBackup(Path backup) {
        try {
            Files.deleteIfExists(backup);
        } catch (IOException e) {
            System.out.println(backup.getFileName() + " couldn't be removed (" + e.getClass().getSimpleName()
                    + "): delete it before publishing the folder");
        }
    }

    /** Refuses a private key inside a git repository: the one holding the manifest, the one this runs
     *  in, or any other. Only folders are looked at, never the key's text. */
    static void refuseKeyInRepository(Path keyFile, Path manifest) throws Failure {
        Path key = real(keyFile);
        for (Path start : List.of(real(manifest), real(Path.of("")))) {
            Path repo = gitRoot(start);
            if (repo != null && key.startsWith(repo)) {
                throw new Failure("the private key is inside the repository " + repo + "; keep it outside, in a folder of its own");
            }
        }
        Path repo = gitRoot(key.getParent());
        if (repo != null) throw new Failure("the private key is inside the git repository " + repo + "; keep it outside any repository");
    }

    static Path real(Path p) {
        try {
            return p.toRealPath();
        } catch (IOException e) {
            return p.toAbsolutePath().normalize();
        }
    }

    /** The nearest folder at or above {@code p} holding a .git folder or file, or null. */
    static Path gitRoot(Path p) {
        for (Path at = Files.isDirectory(p) ? p : p.getParent(); at != null; at = at.getParent()) {
            if (Files.exists(at.resolve(".git"), LinkOption.NOFOLLOW_LINKS)) return at;
        }
        return null;
    }

    /** The public key that belongs to {@code keyId}: built in for the ids Luminary knows, else from the
     *  .public.txt file beside the private key. A .public.txt beside a known key must say the same key. */
    static PublicKey publicKeyFor(String keyId, Path keyFile) throws Failure {
        String name = keyFile.getFileName().toString();
        Path beside = name.endsWith(".private.key")
                ? keyFile.resolveSibling(name.substring(0, name.length() - ".private.key".length()) + ".public.txt") : null;
        String fromFile = beside != null && Files.isRegularFile(beside) ? x509Line(beside) : null;
        String known = KNOWN_KEYS.get(keyId);
        if (known != null) {
            if (fromFile != null && !fromFile.equals(known)) {
                throw new Failure(beside.getFileName() + " beside the private key is not the public key of " + keyId
                        + ": that private key is not " + keyId + "'s");
            }
            return decodePublic(known, keyId);
        }
        if (fromFile == null) {
            throw new Failure("key id " + keyId + " is not one Luminary knows (" + String.join(", ", KNOWN_KEYS.keySet())
                    + "), and there is no .public.txt with an x509= line beside the private key to check it with");
        }
        System.out.println("Key id " + keyId + " is not one Luminary knows: checking with " + beside.getFileName()
                + ". Luminary will not accept these signatures.");
        return decodePublic(fromFile, keyId);
    }

    static String x509Line(Path file) throws Failure {
        for (String line : read(file).split("\n")) {
            String t = line.strip();
            if (t.startsWith("x509=")) return t.substring(5).strip();
        }
        return null;
    }

    static PublicKey decodePublic(String base64, String keyId) throws Failure {
        try {
            return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new Failure("the public key of " + keyId + " can't be read as an Ed25519 key (" + e.getClass().getSimpleName() + ")");
        }
    }

    static PrivateKey privateKey(Path keyFile) throws Failure {
        try {
            String text = read(keyFile).replaceAll("\\s", "");
            return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(text)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // The exception's own message is left out, so nothing of the key can reach the console.
            throw new Failure("the private key file is not a base64 PKCS#8 Ed25519 key (" + e.getClass().getSimpleName() + ")");
        }
    }

    static String sign(PrivateKey key, String payload) throws Failure {
        byte[] message = message(payload);
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initSign(key);
            s.update(message);
            return Base64.getEncoder().encodeToString(s.sign());
        } catch (GeneralSecurityException e) {
            throw new Failure("signing failed (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** The bytes a signature covers, as PatchSigning.message builds them: CONTEXT then the payload in
     *  UTF-8, refusing a lone surrogate rather than writing '?' in its place as String.getBytes would. */
    static byte[] message(String payload) throws Failure {
        try {
            java.nio.ByteBuffer b = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .encode(java.nio.CharBuffer.wrap(CONTEXT + payload));
            byte[] out = new byte[b.remaining()];
            b.get(out);
            return out;
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new Failure("the release's text holds a lone surrogate, which UTF-8 can't write and Luminary refuses");
        }
    }

    /** {"v":1,"pack":{pack less "versions"},"release":{release less "signature"}}, compact. */
    static String payload(Map<String, Object> pack, Map<String, Object> release) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("v", new Json.Num("1"));
        o.put("pack", without(pack, "versions"));
        o.put("release", without(release, "signature"));
        return Json.compact(o);
    }

    static Map<String, Object> without(Map<String, Object> o, String key) {
        Map<String, Object> out = new LinkedHashMap<>(o);
        out.remove(key);
        return out;
    }

    /** Null when the release's one signature is by {@code keyId}, checks out with {@code key}, and signs
     *  exactly this pack and release; else what is wrong. */
    static String check(Release r, String keyId, PublicKey key) {
        Object s = r.release.get("signature");
        if (!(s instanceof Map<?, ?> sig)) return "no signature object";
        if (!keyId.equals(sig.get("key"))) return "signed with key " + sig.get("key") + ", not " + keyId;
        if (!(sig.get("payload") instanceof String payload) || !(sig.get("sig") instanceof String sigText)) {
            return "the signature has no payload or sig";
        }
        try {
            Signature v = Signature.getInstance("Ed25519");
            v.initVerify(key);
            v.update(message(payload));
            if (!v.verify(Base64.getDecoder().decode(sigText))) return "the signature doesn't match";
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return "the signature can't be checked (" + e.getClass().getSimpleName() + ")";
        } catch (Failure f) {
            return f.getMessage();
        }
        Object signed;
        try {
            signed = new Json(payload).document();
        } catch (Failure f) {
            return "the signed text isn't JSON: " + f.getMessage();
        }
        if (!(signed instanceof Map<?, ?> o)) return "the signed text isn't an object";
        if (!Json.same(o.get("v"), new Json.Num("1"))) return "the signed text isn't format 1";
        if (!Json.same(o.get("pack"), without(r.pack, "versions"))) return "the signed copy of the pack differs from the list";
        if (!Json.same(o.get("release"), without(r.release, "signature"))) return "the signed copy of the release differs from the list";
        return null;
    }

    static String payloadOf(Release r) {
        return (String) ((Map<?, ?>) r.release.get("signature")).get("payload");
    }

    /** One release and the pack it is in, as read. */
    record Release(Map<String, Object> pack, Map<String, Object> release) {
        String packId() { return String.valueOf(pack.get("id")); }
        String releaseId() { return String.valueOf(release.get("id")); }
        String status() { return String.valueOf(release.get("status")); }
    }

    @SuppressWarnings("unchecked")
    static List<Release> releases(Object root) throws Failure {
        if (!(root instanceof Map<?, ?> r) || !(r.get("packs") instanceof List<?> packs)) {
            throw new Failure("the manifest has no \"packs\" list");
        }
        List<Release> out = new ArrayList<>();
        for (Object p : packs) {
            if (!(p instanceof Map<?, ?> pack) || !(pack.get("versions") instanceof List<?> versions)) {
                throw new Failure("a pack has no \"versions\" list");
            }
            for (Object v : versions) {
                if (!(v instanceof Map<?, ?>)) throw new Failure("a release in " + pack.get("id") + " is not an object");
                out.add(new Release((Map<String, Object>) pack, (Map<String, Object>) v));
            }
        }
        return out;
    }

    static String read(Path p) throws Failure {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new Failure("can't read " + p + " (" + e.getClass().getSimpleName() + ")");
        }
    }

    /**
     * A small JSON reader and writer. Objects read as LinkedHashMap (in file order, a repeated key
     * refused), arrays as ArrayList, numbers as {@link Num} holding their text as written, and true,
     * false and null as themselves. The writer matches Python's json.dump(indent=1, ensure_ascii=False),
     * as tools/build_patch_list.py writes the list, or compact separators for a payload.
     */
    static final class Json {
        /** A number kept as written, so writing it back changes nothing. */
        record Num(String text) {}

        private final String s;
        private int i;

        Json(String s) {
            this.s = s;
        }

        Object document() throws Failure {
            skip();
            Object v = value();
            skip();
            if (i != s.length()) throw fail("text after the end");
            return v;
        }

        private Failure fail(String what) {
            return new Failure(what + " at character " + i);
        }

        private void skip() {
            while (i < s.length() && " \t\r\n".indexOf(s.charAt(i)) >= 0) i++;
        }

        private Object value() throws Failure {
            if (i >= s.length()) throw fail("unexpected end");
            char c = s.charAt(i);
            if (c == '{') return object();
            if (c == '[') return array();
            if (c == '"') return string();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            return number();
        }

        private Map<String, Object> object() throws Failure {
            Map<String, Object> out = new LinkedHashMap<>();
            i++;
            skip();
            if (i < s.length() && s.charAt(i) == '}') { i++; return out; }
            while (true) {
                skip();
                if (i >= s.length() || s.charAt(i) != '"') throw fail("expected a key");
                String key = string();
                skip();
                if (i >= s.length() || s.charAt(i) != ':') throw fail("expected ':'");
                i++;
                skip();
                if (out.containsKey(key)) throw fail("key \"" + key + "\" repeated");
                out.put(key, value());
                skip();
                if (i >= s.length()) throw fail("unexpected end");
                char c = s.charAt(i++);
                if (c == '}') return out;
                if (c != ',') throw fail("expected ',' or '}'");
            }
        }

        private List<Object> array() throws Failure {
            List<Object> out = new ArrayList<>();
            i++;
            skip();
            if (i < s.length() && s.charAt(i) == ']') { i++; return out; }
            while (true) {
                skip();
                out.add(value());
                skip();
                if (i >= s.length()) throw fail("unexpected end");
                char c = s.charAt(i++);
                if (c == ']') return out;
                if (c != ',') throw fail("expected ',' or ']'");
            }
        }

        private String string() throws Failure {
            StringBuilder out = new StringBuilder();
            i++;
            while (true) {
                if (i >= s.length()) throw fail("unclosed string");
                char c = s.charAt(i++);
                if (c == '"') return out.toString();
                if (c < ' ') throw fail("control character in a string");
                if (c != '\\') { out.append(c); continue; }
                if (i >= s.length()) throw fail("unclosed string");
                char e = s.charAt(i++);
                switch (e) {
                    case '"', '\\', '/' -> out.append(e);
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        if (i + 4 > s.length()) throw fail("short \\u escape");
                        try {
                            out.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        } catch (NumberFormatException ex) {
                            throw fail("bad \\u escape");
                        }
                        i += 4;
                    }
                    default -> throw fail("bad escape \\" + e);
                }
            }
        }

        private Num number() throws Failure {
            int start = i;
            if (i < s.length() && s.charAt(i) == '-') i++;
            while (i < s.length() && "0123456789.eE+-".indexOf(s.charAt(i)) >= 0) i++;
            String text = s.substring(start, i);
            if (!text.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) throw fail("bad value");
            return new Num(text);
        }

        static String pretty(Object v) {
            StringBuilder out = new StringBuilder();
            write(out, v, 0, true);
            return out.toString();
        }

        static String compact(Object v) {
            StringBuilder out = new StringBuilder();
            write(out, v, 0, false);
            return out.toString();
        }

        private static void write(StringBuilder out, Object v, int depth, boolean pretty) {
            if (v instanceof Map<?, ?> m) {
                if (m.isEmpty()) { out.append("{}"); return; }
                out.append('{');
                boolean first = true;
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    if (!first) out.append(',');
                    first = false;
                    if (pretty) newline(out, depth + 1);
                    quote(out, (String) e.getKey());
                    out.append(pretty ? ": " : ":");
                    write(out, e.getValue(), depth + 1, pretty);
                }
                if (pretty) newline(out, depth);
                out.append('}');
            } else if (v instanceof List<?> l) {
                if (l.isEmpty()) { out.append("[]"); return; }
                out.append('[');
                boolean first = true;
                for (Object e : l) {
                    if (!first) out.append(',');
                    first = false;
                    if (pretty) newline(out, depth + 1);
                    write(out, e, depth + 1, pretty);
                }
                if (pretty) newline(out, depth);
                out.append(']');
            } else if (v instanceof String str) {
                quote(out, str);
            } else if (v instanceof Num n) {
                out.append(n.text());
            } else if (v instanceof Boolean b) {
                out.append(b ? "true" : "false");
            } else {
                out.append("null");
            }
        }

        private static void newline(StringBuilder out, int depth) {
            out.append('\n');
            out.append(" ".repeat(depth));
        }

        /** As Python's json with ensure_ascii=False: only the quote, the backslash and control
         *  characters are escaped. */
        private static void quote(StringBuilder out, String str) {
            out.append('"');
            for (int k = 0; k < str.length(); k++) {
                char c = str.charAt(k);
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    case '\b' -> out.append("\\b");
                    case '\f' -> out.append("\\f");
                    default -> {
                        if (c < ' ') out.append(String.format("\\u%04x", (int) c));
                        else out.append(c);
                    }
                }
            }
            out.append('"');
        }

        /** True when two values are the same JSON: objects whatever their key order, arrays in order,
         *  numbers by their exact decimal value, as Luminary compares them (PatchListParser.sameJson). */
        static boolean same(Object a, Object b) {
            if (a instanceof Map<?, ?> x && b instanceof Map<?, ?> y) {
                if (x.size() != y.size()) return false;
                for (Map.Entry<?, ?> e : x.entrySet()) {
                    if (!y.containsKey(e.getKey()) || !same(e.getValue(), y.get(e.getKey()))) return false;
                }
                return true;
            }
            if (a instanceof List<?> x && b instanceof List<?> y) {
                if (x.size() != y.size()) return false;
                for (int k = 0; k < x.size(); k++) if (!same(x.get(k), y.get(k))) return false;
                return true;
            }
            if (a instanceof Num x && b instanceof Num y) return new BigDecimal(x.text()).compareTo(new BigDecimal(y.text())) == 0;
            return a == null ? b == null : a.equals(b);
        }
    }
}
