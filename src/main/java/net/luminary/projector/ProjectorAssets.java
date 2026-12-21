package net.luminary.projector;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.luminary.LuminaryMod;
import net.luminary.io.SafeJsonFile;
import net.luminary.util.Plural;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Server-side store of uploaded projector gobo images, PNG or GIF, persisted under
 * {@code world/luminary/projectors/}. Clients upload an image in chunks (the C2S payload cap is
 * 32767 bytes), the server reassembles, saves + remembers it, and hands it to every player (on
 * upload and on join) so projector images appear for everyone. A name that ends in neither
 * {@code .png} nor {@code .gif} is stored with {@code .png} added. The max accepted size is
 * configurable in {@code config/luminary-server.json}.
 */
public final class ProjectorAssets {

    private static final long DEFAULT_MAX_UPLOAD_BYTES = 8L * 1024 * 1024;   // 8 MB

    private static long maxUploadBytes = DEFAULT_MAX_UPLOAD_BYTES;

    private static final Map<String, byte[]> ASSETS = new LinkedHashMap<>();
    /** In-flight uploads, keyed by "playerUuid|name". TCP delivers chunks in order per connection. */
    private static final Map<String, ByteArrayOutputStream> UPLOADS = new HashMap<>();

    private ProjectorAssets() {}

    /**
     * Reads {@code config/luminary-server.json} and every {@code .png} and {@code .gif} in this
     * world's {@code luminary/projectors} folder, replacing whatever was held before. Files that are
     * empty or over the upload limit are skipped. The server start calls it.
     */
    public static synchronized void load(MinecraftServer server) {
        loadConfig();
        ASSETS.clear();
        UPLOADS.clear();
        PENDING.clear();
        Path dir = dir(server);
        try {
            Files.createDirectories(dir);
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(p -> {
                    String n = p.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                    return n.endsWith(".png") || n.endsWith(".gif");
                }).sorted().forEach(p -> {
                    try {
                        long size = Files.size(p);
                        if (size == 0 || size > maxUploadBytes) return;
                        ASSETS.put(p.getFileName().toString(), Files.readAllBytes(p));
                    } catch (Exception e) {
                        LuminaryMod.LOGGER.warn("Luminary: failed to read projector asset {}", p.getFileName(), e);
                    }
                });
            }
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Luminary: failed to scan server projector assets", e);
        }
        LuminaryMod.LOGGER.info("Luminary: loaded {}, max upload {} bytes.",
                Plural.of(ASSETS.size(), "projector asset"), maxUploadBytes);
    }

    /**
     * Feed one upload chunk. Returns the complete file bytes when the last chunk arrives,
     * null while still in progress or if the upload was rejected (too big / malformed).
     */
    public static synchronized byte[] receiveChunk(UUID player, String name, int index, int count, byte[] data) {
        if (name == null || name.isBlank() || data == null || count <= 0 || index < 0 || index >= count) return null;
        String key = player + "|" + name;
        if (index == 0) {
            // One upload at a time for each player: a client sends a file's chunks one after another,
            // so one it starts drops any it left unfinished.
            dropUploads(player);
            UPLOADS.put(key, new ByteArrayOutputStream());
        }
        ByteArrayOutputStream buf = UPLOADS.get(key);
        if (buf == null) return null;   // never saw chunk 0
        if (buf.size() + (long) data.length > maxUploadBytes) {
            UPLOADS.remove(key);
            LuminaryMod.LOGGER.warn("Luminary: rejected gobo upload '{}' (exceeds {} byte cap).", name, maxUploadBytes);
            return null;
        }
        buf.write(data, 0, data.length);
        if (index == count - 1) {
            UPLOADS.remove(key);
            return buf.toByteArray();
        }
        return null;
    }

    /** Forgets the player's unfinished upload, if any. Called when they leave, so it doesn't stay in
     *  memory until the server stops. */
    public static synchronized void dropUploads(UUID player) {
        String prefix = player + "|";
        UPLOADS.keySet().removeIf(k -> k.startsWith(prefix));
    }

    /** Save + remember an uploaded gobo. Returns the stored filename, or null if rejected. */
    public static synchronized String store(MinecraftServer server, String name, byte[] data) {
        if (name == null || name.isBlank() || data == null || data.length == 0 || data.length > maxUploadBytes) return null;
        String fileName = sanitize(name);
        try {
            SafeJsonFile.replace(dir(server).resolve(fileName), data);   // a crash mid-write can't leave half an image
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Luminary: failed to save projector asset {}", fileName, e);
            return null;
        }
        ASSETS.put(fileName, data);
        return fileName;
    }

    /**
     * Takes a gobo the server doesn't hold yet from this machine's own config/luminary/projectors
     * folder, stores it and sends it to everyone. In single player that is the player's folder,
     * so the file is there before the light update goes out. False if there is no such file.
     */
    public static boolean importFromConfig(MinecraftServer server, String name) {
        if (name == null || name.isBlank()) return false;
        if (has(name)) return true;
        String file = sanitize(name);
        byte[] data;
        try {
            Path folder = net.luminary.util.Env.configDir().resolve("luminary").resolve("projectors").toAbsolutePath().normalize();
            Path p = folder.resolve(file).normalize();
            if (!folder.equals(p.getParent()) || !Files.isRegularFile(p)) return false;   // never outside the folder
            data = Files.readAllBytes(p);
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Luminary: failed to read projector asset {} from config", file, e);
            return false;
        }
        String stored = store(server, file, data);
        if (stored == null) return false;
        for (net.minecraft.server.level.ServerPlayer p : server.getPlayerList().getPlayers()) {
            net.luminary.network.LuminaryPackets.sendGoboTo(p, stored, data);
        }
        return true;
    }

    private record PendingCheck(net.minecraft.commands.CommandSourceStack source, String name, int due, int waits) {}
    private static final java.util.List<PendingCheck> PENDING = new java.util.ArrayList<>();

    /** Says so in a few seconds if nobody has shared {@code name} by then. An op who has the file
     *  shares it once the light update reaches them, so a check made straight away would always fire. */
    public static synchronized void expectShare(net.minecraft.commands.CommandSourceStack source, String name, int due) {
        PENDING.add(new PendingCheck(source, name, due, 0));
    }

    /** Runs every server tick: tells whoever set a custom gobo, once its wait is over, when nobody
     *  has shared the image with the server. */
    public static synchronized void tick(MinecraftServer server) {
        if (PENDING.isEmpty()) return;
        int now = server.getTickCount();
        java.util.List<PendingCheck> again = new java.util.ArrayList<>();
        PENDING.removeIf(p -> {
            if (p.source().getEntity() instanceof net.minecraft.server.level.ServerPlayer sp && sp.hasDisconnected()) return true;   // nobody left to tell
            if (now < p.due()) return false;
            // A big file can take longer than the first wait to arrive: give an upload that is
            // still coming in more time, within reason.
            if (!has(p.name()) && uploading(p.name()) && p.waits() < 10) {
                again.add(new PendingCheck(p.source(), p.name(), now + 60, p.waits() + 1));
                return true;
            }
            if (!has(p.name())) {
                p.source().sendSuccess(() -> net.minecraft.network.chat.Component.literal(
                        "No player has shared '" + p.name() + "' with the server yet, so other players see plain white. "
                                + "An op who has it in config/luminary/projectors shares it automatically."), false);
            }
            return true;
        });
        PENDING.addAll(again);
    }

    private static boolean uploading(String name) {
        String plain = "|" + name, stored = "|" + sanitize(name);
        for (String key : UPLOADS.keySet()) {
            if (key.endsWith(plain) || key.endsWith(stored)) return true;
        }
        return false;
    }

    /** True if the server holds this gobo, under the name given or the name an upload would store. */
    public static synchronized boolean has(String name) {
        if (name == null || name.isBlank()) return false;
        return ASSETS.containsKey(name) || ASSETS.containsKey(sanitize(name));
    }

    /** Every image the server holds, keyed by its stored file name, in load and upload order. The
     *  map is a copy; the byte arrays are not. */
    public static synchronized Map<String, byte[]> getAll() {
        return new LinkedHashMap<>(ASSETS);
    }

    /**
     * Forgets every image, unfinished upload and pending share check, so a second world opened in
     * the same game neither holds nor sends the first world's images. The server stop calls it; the
     * files stay where they are.
     */
    public static synchronized void clear() {
        ASSETS.clear();
        UPLOADS.clear();
        PENDING.clear();
    }

    /**
     * What {@link #remove} did. {@code file} is the stored file name the image was held under, which
     * light gobo names are matched against, or null when there was nothing to remove (a blank or
     * built-in name, or one the server does not hold). {@code removed} is true when that image is
     * gone, from memory and from the folder; false with a file name means the file could not be
     * deleted, so the image is still held and the reason is in the log.
     */
    public record Removal(String file, boolean removed) {
        private static final Removal NOT_HELD = new Removal(null, false);
    }

    /**
     * Removes a custom image: from memory, so players who join later aren't sent it, and its file
     * from this world's {@code luminary/projectors} folder. {@code name} is the stored file name, or
     * the name an upload would store (so {@code logo} finds {@code logo.png}); the result names the
     * file it found. Nothing is removed for an unknown name or a built-in pattern name (blinds,
     * window, leaves, dots, or none), nor when the file could not be deleted, which leaves the image
     * held as it was and is logged. Players who already have the image keep their copy until they
     * leave, and lights that use it are not changed: while one does, an operator whose game has the
     * file in {@code config/luminary/projectors} shares it again when that light next reaches them in
     * a later session.
     */
    public static synchronized Removal remove(MinecraftServer server, String name) {
        if (name == null || name.isBlank()) return Removal.NOT_HELD;
        String plain = name.trim().toLowerCase(java.util.Locale.ROOT);
        if (plain.equals("none") || BUILTIN_NAMES.contains(plain)) return Removal.NOT_HELD;
        String key = ASSETS.containsKey(name) ? name : sanitize(name);
        if (!ASSETS.containsKey(key)) return Removal.NOT_HELD;
        try {
            Path folder = dir(server).toAbsolutePath().normalize();
            Path file = folder.resolve(key).normalize();
            if (folder.equals(file.getParent())) Files.deleteIfExists(file);   // never outside the folder
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Luminary: failed to delete projector asset {}", key, e);
            return new Removal(key, false);
        }
        ASSETS.remove(key);
        return new Removal(key, true);
    }

    /** The built-in patterns' names, which are never files here. */
    private static final java.util.List<String> BUILTIN_NAMES = java.util.List.of("blinds", "window", "leaves", "dots");

    /**
     * Reads config/luminary-server.json, creating it with the defaults on first run. Luminary never
     * writes it once it exists, so a file it can't read is left as it is and the defaults apply.
     */
    private static void loadConfig() {
        Path file = net.luminary.util.Env.configDir().resolve("luminary-server.json");
        try {
            if (Files.notExists(file)) {
                JsonObject obj = new JsonObject();
                obj.addProperty("maxGoboUploadBytes", DEFAULT_MAX_UPLOAD_BYTES);
                SafeJsonFile.replace(file, new GsonBuilder().setPrettyPrinting().create().toJson(obj)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                maxUploadBytes = DEFAULT_MAX_UPLOAD_BYTES;
                return;
            }
            JsonObject obj = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            maxUploadBytes = obj.has("maxGoboUploadBytes")
                    ? Math.max(1024, obj.get("maxGoboUploadBytes").getAsLong()) : DEFAULT_MAX_UPLOAD_BYTES;
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Luminary: failed to read luminary-server.json, using defaults", e);
            maxUploadBytes = DEFAULT_MAX_UPLOAD_BYTES;
        }
    }

    private static String sanitize(String name) {
        // Strip any path components (keep just the file name) and block traversal, but otherwise keep the
        // name as-is so it still matches the light's goboName on every client.
        name = name.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) name = name.substring(slash + 1);
        name = name.replace("..", "_").replace(':', '_').trim();   // ':' would make a drive path on Windows
        if (name.isEmpty()) name = "gobo";
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (!lower.endsWith(".png") && !lower.endsWith(".gif")) name = name + ".png";
        return name;
    }

    private static Path dir(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("luminary").resolve("projectors");
    }
}
