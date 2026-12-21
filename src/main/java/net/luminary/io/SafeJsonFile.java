package net.luminary.io;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.luminary.LuminaryMod;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads and writes Luminary's JSON save files so that a damaged file is never lost.
 * <ul>
 *   <li>A missing file is a first run: the read gives null and nothing is logged.</li>
 *   <li>A file that can't be read or parsed as a whole (bad JSON, the wrong kind of top level, an IO
 *       error) is left exactly as it is. The read logs one ERROR and gives null, and every save to that
 *       path is refused until the file is read again (the next world load, or the next game start for
 *       a client file). A refused save writes its data to a side file next to it instead
 *       ({@code lights.json} to {@code lights.unsaved.json}), so nothing made since is lost, and logs
 *       one WARN naming both files the first time after each read. A side file an earlier session
 *       left there is first moved to a free numbered name ({@code lights.unsaved.1.json} and on), so
 *       every session's changes are kept. An empty file holds nothing to protect and counts as a
 *       first run.</li>
 *   <li>A loader that has to leave out a bad entry calls {@link #skipped}. The next save first copies
 *       the file as it was to {@code <name>.bak}, so the entry can still be recovered by hand.</li>
 *   <li>Every save is written to a temp file in the same folder and then moved over the old file, so a
 *       crash part way through leaves the old file or the new one, never half of one.</li>
 * </ul>
 */
public final class SafeJsonFile {

    private enum State { SAVES_REFUSED, BACKUP_DUE }

    /** Per file, what the last read found. No entry means saves go ahead as normal. */
    private static final Map<Path, State> STATES = new ConcurrentHashMap<>();

    /**
     * A save that was refused because the file could not be read at load: the file, the side file
     * its data went to instead, and whether writing that side file worked.
     */
    public record RefusedSave(Path file, Path side, boolean sideWritten) {}

    /** Per file, the latest refused save since the file was last read. */
    private static final Map<Path, RefusedSave> REFUSED = new ConcurrentHashMap<>();
    /** Files whose refused save has been logged, and those operators have been told of, since the
     *  file was last read. */
    private static final java.util.Set<Path> REFUSAL_LOGGED = ConcurrentHashMap.newKeySet();
    private static final java.util.Set<Path> REFUSAL_TOLD = ConcurrentHashMap.newKeySet();
    /** Per file, the side file its refused saves go to since the file was last read, chosen at the
     *  first refused save after that read. */
    private static final Map<Path, Path> SIDES = new ConcurrentHashMap<>();

    private static final int MAX_BACKUPS = 99;
    private static final int MAX_REASON = 200;

    private SafeJsonFile() {}

    /** Reads one entry of a list. Throwing leaves that entry out and keeps the rest. */
    @FunctionalInterface
    public interface EntryReader<T> {
        T read(JsonElement entry) throws Exception;
    }

    /** The file's top level as an array, or null when there is nothing to load. {@code what} names
     *  the contents in the error, for example "lights". */
    public static JsonArray readArray(Path file, String what) {
        JsonElement root = readRoot(file, what, true);
        return root == null ? null : root.getAsJsonArray();
    }

    /** The file's top level as an object, or null when there is nothing to load. */
    public static JsonObject readObject(Path file, String what) {
        JsonElement root = readRoot(file, what, false);
        return root == null ? null : root.getAsJsonObject();
    }

    /**
     * Reads a file that holds a JSON array, one entry at a time. An entry that fails is left out with
     * one WARN naming its index and, when it has one that can be read, the value of {@code idKey}.
     * Empty when the file is missing or can't be read as a whole.
     */
    public static <T> List<T> readList(Path file, String what, String noun, String idKey, EntryReader<T> reader) {
        List<T> out = new ArrayList<>();
        JsonArray arr = readArray(file, what);
        if (arr == null) return out;
        for (int i = 0; i < arr.size(); i++) {
            JsonElement el = arr.get(i);
            try {
                out.add(reader.read(el));
            } catch (Exception e) {
                String id = idOf(el, idKey);
                skipped(file, noun + " at index " + i + (id == null ? "" : " (" + idKey + " " + id + ")"), e);
            }
        }
        return out;
    }

    /** Logs one WARN for an entry that was left out, and has the next save back the file up first. */
    public static void skipped(Path file, String entry, Exception cause) {
        STATES.putIfAbsent(key(file), State.BACKUP_DUE);
        LuminaryMod.LOGGER.warn("Luminary left out the {} in {}: {}. The file as it is now gets a .bak copy before Luminary next saves over it.",
                entry, file, reason(cause));
    }

    /**
     * Saves {@code text} in place of the file. Returns false when the last read of this file failed:
     * the file is left as it is and {@code text} goes to its side file ({@link #sidePath}) instead,
     * with one WARN per file until the file is read again. Backs the old file up first when the last
     * read left entries out.
     */
    public static boolean save(Path file, String text) throws IOException {
        Path key = key(file);
        State state = STATES.get(key);
        if (state == State.SAVES_REFUSED) {
            saveAside(file, key, text);
            return false;
        }
        if (state == State.BACKUP_DUE && Files.exists(file)) {
            Path bak = freeBackupPath(file);
            Files.copy(file, bak, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            LuminaryMod.LOGGER.warn("Luminary copied {} to {} before saving over it, because some of its entries could not be loaded.",
                    file, bak.getFileName());
        }
        replace(file, text.getBytes(StandardCharsets.UTF_8));
        STATES.remove(key, State.BACKUP_DUE);
        return true;
    }

    /** True when the last read of this file failed as a whole, so {@link #save} refuses it until the
     *  file is read again. False for a missing or empty file, which is a first run. */
    public static boolean savesRefused(Path file) {
        return STATES.get(key(file)) == State.SAVES_REFUSED;
    }

    /**
     * Where a refused save of {@code file} goes: next to it, with {@code .unsaved} before the
     * {@code .json} ({@code lights.json} becomes {@code lights.unsaved.json}), or {@code .unsaved}
     * added to a name without {@code .json}. Nothing reads it back: an operator who wants its data
     * renames it over the damaged file. One that an earlier session left there is moved to a free
     * numbered name at the first refused save after each read, so it is never written over.
     */
    public static Path sidePath(Path file) {
        String name = file.getFileName().toString();
        String side = name.toLowerCase(java.util.Locale.ROOT).endsWith(".json")
                ? name.substring(0, name.length() - 5) + ".unsaved.json"
                : name + ".unsaved";
        return file.resolveSibling(side);
    }

    /**
     * Writes a refused save to the side file, the same way {@link #save} writes, and logs it once.
     * At the first refused save after each read, a side file already there holds an earlier
     * session's changes (nothing reads it back at load), so unless it holds exactly what is being
     * saved now it is moved to a free numbered name first and the WARN names where it went. When it
     * can't be moved, it is left as it is and this session's changes go to the numbered name instead.
     */
    private static void saveAside(Path file, Path key, String text) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        String keptNote = "";
        Path side = SIDES.get(key);
        if (side == null) {
            side = sidePath(file);
            if (Files.exists(side) && !holds(side, data)) {
                Path kept = freeSidePath(file);
                try {
                    Files.move(side, kept, StandardCopyOption.REPLACE_EXISTING);
                    keptNote = " The " + side.getFileName() + " an earlier session wrote was moved to "
                            + kept.getFileName() + " first, so the changes made then are kept there.";
                } catch (IOException | RuntimeException e) {
                    keptNote = " The " + side.getFileName() + " an earlier session wrote could not be moved aside ("
                            + reason(e) + "), so it is left as it is and these changes go to "
                            + kept.getFileName() + " instead.";
                    side = kept;
                }
            }
            SIDES.put(key, side);
        }
        boolean written;
        try {
            replace(side, data);
            written = true;
        } catch (IOException | RuntimeException e) {
            written = false;
            if (REFUSAL_LOGGED.add(key)) {
                LuminaryMod.LOGGER.warn("Luminary did not save {}, as it could not be read when it was loaded, and could not write the changes to {} either: {}.{}",
                        file, side.getFileName(), reason(e), keptNote);
            }
        }
        REFUSED.put(key, new RefusedSave(file, side, written));
        if (written && REFUSAL_LOGGED.add(key)) {
            LuminaryMod.LOGGER.warn("Luminary did not save {}, as it could not be read when it was loaded. The changes are in {} instead, rewritten at each save.{} Once the game or server has stopped, rename {} to {} to keep them, or fix or remove {}; it is read again at the next load.",
                    file, side.getFileName(), keptNote, side.getFileName(), file.getFileName(), file.getFileName());
        }
    }

    /** True when {@code file} holds exactly {@code data}; false when it differs or can't be read. */
    private static boolean holds(Path file, byte[] data) {
        try {
            return Files.size(file) == data.length && java.util.Arrays.equals(Files.readAllBytes(file), data);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** {@code <name>.unsaved.N.json} ({@code <name>.unsaved.N} for a name without {@code .json}) for
     *  the first free N from 1, as {@link #freeBackupPath} numbers backups (the last one is replaced
     *  once all of them are taken). */
    private static Path freeSidePath(Path file) {
        String name = file.getFileName().toString();
        boolean json = name.toLowerCase(java.util.Locale.ROOT).endsWith(".json");
        String stem = (json ? name.substring(0, name.length() - 5) : name) + ".unsaved.";
        String ext = json ? ".json" : "";
        Path p = file.resolveSibling(stem + 1 + ext);
        for (int n = 2; n <= MAX_BACKUPS && Files.exists(p); n++) {
            p = file.resolveSibling(stem + n + ext);
        }
        return p;
    }

    /**
     * The refused saves of files in {@code dir} or below it that nobody has been told of since each
     * file was last read, each returned once. For telling operators in game; the log already has a
     * WARN for each.
     */
    public static List<RefusedSave> takeUntoldRefusals(Path dir) {
        Path root = key(dir);
        List<RefusedSave> out = new ArrayList<>();
        for (Map.Entry<Path, RefusedSave> e : REFUSED.entrySet()) {
            if (e.getKey().startsWith(root) && REFUSAL_TOLD.add(e.getKey())) out.add(e.getValue());
        }
        return out;
    }

    /**
     * Writes {@code data} to a temp file beside {@code file}, flushes it to disk and moves it over
     * {@code file} in one step where the filesystem allows that.
     */
    public static void replace(Path file, byte[] data) throws IOException {
        Path target = file.toAbsolutePath();
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            try (FileChannel ch = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buf = ByteBuffer.wrap(data);
                while (buf.hasRemaining()) ch.write(buf);
                ch.force(true);
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    private static JsonElement readRoot(Path file, String what, boolean wantArray) {
        Path key = key(file);
        STATES.remove(key);
        // A fresh read starts afresh: a refusal after it is logged and told again, and the first one
        // moves a side file an earlier session left aside before writing its own.
        REFUSED.remove(key);
        REFUSAL_LOGGED.remove(key);
        REFUSAL_TOLD.remove(key);
        SIDES.remove(key);
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException | RuntimeException e) {
            return unreadable(file, key, what, e);
        }
        if (text.isBlank()) {
            LuminaryMod.LOGGER.info("Luminary found {} empty and starts it afresh.", file);
            return null;
        }
        JsonElement root;
        try {
            root = JsonParser.parseString(text);
        } catch (RuntimeException e) {
            return unreadable(file, key, what, e);
        }
        if (wantArray ? !root.isJsonArray() : !root.isJsonObject()) {
            return unreadable(file, key, what, new IllegalStateException(
                    "the top level is not a JSON " + (wantArray ? "array" : "object")));
        }
        return root;
    }

    private static JsonElement unreadable(Path file, Path key, String what, Exception cause) {
        STATES.put(key, State.SAVES_REFUSED);
        LuminaryMod.LOGGER.error("Luminary could not read {}: {}. The file has been left exactly as it is. Luminary will not save {} over it until it is fixed or removed and loaded again, and writes them to {} meanwhile.",
                file, reason(cause), what, sidePath(file).getFileName());
        return null;
    }

    /** {@code <name>.bak}, or the first free {@code <name>.bak.N} when an older backup is already there
     *  (the last one is replaced once all of them are taken). */
    private static Path freeBackupPath(Path file) {
        Path bak = file.resolveSibling(file.getFileName() + ".bak");
        for (int n = 1; n <= MAX_BACKUPS && Files.exists(bak); n++) {
            bak = file.resolveSibling(file.getFileName() + ".bak." + n);
        }
        return bak;
    }

    private static String idOf(JsonElement el, String idKey) {
        if (idKey == null || el == null || !el.isJsonObject()) return null;
        JsonElement id = el.getAsJsonObject().get(idKey);
        if (id == null || !id.isJsonPrimitive()) return null;
        return clip(id.getAsString());
    }

    /** One line for the log: the exception's type and the start of its message (Gson puts whole
     *  values in some messages). */
    private static String reason(Exception e) {
        String msg = e.getMessage();
        return msg == null ? e.getClass().getSimpleName() : e.getClass().getSimpleName() + ": " + clip(msg);
    }

    private static String clip(String s) {
        return s.length() <= MAX_REASON ? s : s.substring(0, MAX_REASON) + "...";
    }

    private static Path key(Path file) {
        return file.toAbsolutePath().normalize();
    }
}
