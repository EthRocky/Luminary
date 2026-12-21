package net.luminary.render.shadow;

import net.luminary.LuminaryMod;
import net.luminary.util.Plural;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.system.MemoryUtil;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import com.mojang.blaze3d.platform.NativeImage;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Gobo patterns for projectors, sampled in a spotlight's cone (sampler "luminary_gobo").
 * Built-ins are procedural; custom gobos are PNGs or animated GIFs loaded from
 * {@code config/luminary/projectors/} or received from the server. GIFs cycle their frames
 * on the GIF's own timing: the baker re-resolves the active texture every frame, so
 * animation falls out of frame selection here.
 */
public final class GoboTexture {

    private static final int SIZE = 128;

    /** Frames larger than this are downscaled (VRAM guard). */
    private static final int MAX_DIM = 1024;
    /** Stop decoding GIF frames past this decoded-texture budget (VRAM guard). */
    private static final long MAX_ANIM_BYTES = 128L * 1024 * 1024;
    private static final int MAX_FRAMES = 300;
    /** Largest width or height an image may declare. Bigger ones are refused before decoding, since
     *  a file of a few bytes can declare a picture larger than the game's memory. */
    private static final int MAX_SOURCE_DIM = 4096;

    private static int white = -1;
    private static int[] patterns = null;
    private static int activeTex = 0;

    /** One gobo: a single frame (PNG) or an animated frame sequence (GIF). */
    private static final class Gobo {
        final int[] frames;
        final int[] delaysMs;
        final int totalMs;

        Gobo(int[] frames, int[] delaysMs) {
            this.frames = frames;
            this.delaysMs = delaysMs;
            int t = 0;
            for (int d : delaysMs) t += d;
            this.totalMs = Math.max(1, t);
        }

        /** The frame showing at {@code nowMs} on a loop of the whole animation's length. */
        int frameAt(long nowMs) {
            if (frames.length == 1) return frames[0];
            long t = nowMs % totalMs;
            for (int i = 0; i < frames.length; i++) {
                t -= delaysMs[i];
                if (t < 0) return frames[i];
            }
            return frames[frames.length - 1];
        }

        void delete() {
            for (int f : frames) GL11.glDeleteTextures(f);
        }
    }

    private static final Map<String, Gobo> customTex  = new LinkedHashMap<>();  // local folder
    private static final Map<String, Gobo> networkTex = new LinkedHashMap<>();  // received from server
    /** Network gobo bytes received but not yet GL-uploaded. Uploading during the join packet
     *  flood (while Iris is building its pipeline) hard-crashes some drivers, so the upload is
     *  deferred to the first render use (setActive during shadow baking, a stable moment). */
    private static final Map<String, byte[]> pendingNetworkBytes = new LinkedHashMap<>();

    private GoboTexture() {}

    /** Makes the plain white and the four built-in pattern textures on the first call, then rescans the
     *  projectors folder (made if missing). Render thread only, once the GL context exists. */
    public static void init() {
        if (white == -1) {
            white = createTexture((x, y) -> 1f);
            patterns = new int[]{
                    createTexture(GoboTexture::blinds),
                    createTexture(GoboTexture::window),
                    createTexture(GoboTexture::leaves),
                    createTexture(GoboTexture::dots),
            };
            activeTex = white;
        }
        reloadCustom();
    }

    private static Path projectorDir() {
        return net.luminary.util.Env.configDir().resolve("luminary").resolve("projectors");
    }

    /** (Re)scan the projectors folder and load every PNG/GIF. Render-thread only. */
    public static void reloadCustom() {
        for (Gobo g : customTex.values()) g.delete();
        customTex.clear();
        Path dir = projectorDir();
        try {
            Files.createDirectories(dir);
            try (Stream<Path> stream = Files.list(dir)) {
                stream.filter(GoboTexture::isGoboFile).sorted().forEach(p -> {
                    try {
                        Gobo g = loadGobo(Files.readAllBytes(p), p.getFileName().toString());
                        if (g != null) customTex.put(p.getFileName().toString(), g);
                    } catch (Exception | OutOfMemoryError e) {
                        LuminaryMod.LOGGER.warn("Luminary: failed to load gobo {}", p.getFileName(), e);
                    }
                });
            }
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Luminary: failed to scan projector gobo folder", e);
        }
        LuminaryMod.LOGGER.info("Luminary gobos: {} built-in, {} custom.",
                patterns == null ? 0 : patterns.length, customTex.size());
    }

    private static boolean isGoboFile(Path p) {
        String n = p.getFileName().toString().toLowerCase();
        return n.endsWith(".png") || n.endsWith(".gif");
    }

    /** File names of every custom gobo this client can project: the local folder's first, then those
     *  the server sent, including any not uploaded to GL yet. A new list each call. */
    public static List<String> getCustomNames() {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>(customTex.keySet());
        names.addAll(networkTex.keySet());
        names.addAll(pendingNetworkBytes.keySet());   // received, not yet uploaded, still selectable
        return new ArrayList<>(names);
    }

    /** Read a local gobo file's bytes (for uploading to the server), or null if it isn't a local file.
     *  Only a file directly inside the projectors folder is ever read, whatever the name says. */
    public static byte[] readLocalGoboBytes(String name) {
        try {
            Path p = localGoboPath(name);
            if (p != null && Files.isRegularFile(p)) return Files.readAllBytes(p);
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Luminary: failed to read local gobo {}", name, e);
        }
        return null;
    }

    /** True for a plain file name, the only kind the server stores: no folder separators, no drive
     *  and no "..", so it can only stand for a file directly inside a projectors folder. */
    private static boolean isPlainName(String name) {
        return name != null && !name.isEmpty()
                && name.indexOf('/') < 0 && name.indexOf('\\') < 0 && name.indexOf(':') < 0
                && !name.contains("..");
    }

    /** The file a gobo name stands for in the projectors folder, or null when the name is not a plain
     *  file name there. */
    private static Path localGoboPath(String name) {
        if (!isPlainName(name)) return null;
        Path dir = projectorDir().toAbsolutePath().normalize();
        Path p = dir.resolve(name).normalize();
        return dir.equals(p.getParent()) ? p : null;
    }

    // Send a local gobo PNG to the server (in chunks) so other players can project it too.
    private static final int GOBO_C2S_CHUNK = 28_000;

    /** Sends the named file from the local projectors folder to the server, in chunks of up to
     *  28,000 bytes, and records it as sent this session. Does nothing unless it is one of this
     *  client's loaded custom gobos, so a name the server offered never makes us send a file back.
     *  Reads the file from disk on the calling thread. */
    public static void uploadGoboIfLocal(String name) {
        if (!customTex.containsKey(name)) return;
        byte[] data = readLocalGoboBytes(name);
        if (data == null) return;
        uploadedByUs.add(name);   // so a light update arriving before the echo does not send it twice
        int count = (data.length + GOBO_C2S_CHUNK - 1) / GOBO_C2S_CHUNK;
        for (int i = 0; i < count; i++) {
            int off = i * GOBO_C2S_CHUNK;
            int len = Math.min(GOBO_C2S_CHUNK, data.length - off);
            byte[] part = new byte[len];
            System.arraycopy(data, off, part, 0, len);
            net.luminary.network.ClientNet.toServer(
                    new net.luminary.network.packets.GoboChunkC2SPacket(name, i, count, part));
        }
    }

    // Per connection: gobos the server has sent us, and custom gobos we have sent it. A gobo set by
    // command never passes through the editor's upload, so other players would see plain white.
    private static final java.util.Set<String> sentByServer   = new java.util.HashSet<>();
    private static final java.util.Set<String> uploadedByUs   = new java.util.HashSet<>();

    /**
     * Called when a light arrives with a custom gobo: if the image is in our own projectors folder
     * and the server has not sent it this session, upload it once so every player can project it.
     */
    public static void shareIfServerLacks(String name) {
        if (name == null || name.isEmpty()) return;
        if (sentByServer.contains(name) || netPending.containsKey(name)) return;
        if (!customTex.containsKey(name)) return;   // not ours to share
        if (!uploadedByUs.add(name)) return;        // once per session
        uploadGoboIfLocal(name);
    }

    /** Forget everything tied to the server just left: the per-session upload record and the gobos it
     *  sent, textures included, so the next server starts from scratch. Render thread only. */
    public static void clearUploadedThisSession() {
        sentByServer.clear();
        uploadedByUs.clear();
        for (Gobo g : networkTex.values()) g.delete();
        networkTex.clear();
        pendingNetworkBytes.clear();
        netPending.clear();
        // The active texture may have been one just deleted; the next bake picks again.
        activeTex = white == -1 ? 0 : white;
    }

    /** In-flight downloads from the server, keyed by gobo name (chunks arrive in order over TCP). */
    private static final Map<String, java.io.ByteArrayOutputStream> netPending = new LinkedHashMap<>();

    /** Feed one chunk of a server-shared gobo; loads the texture when the last chunk arrives. */
    public static void receiveNetworkChunk(String name, int index, int count, byte[] data) {
        // A name that is not a plain file name never came from a real server's store, and could
        // later be taken for a path, so it is ignored.
        if (!isPlainName(name) || data == null || count <= 0 || index < 0 || index >= count) return;
        if (index == 0) netPending.put(name, new java.io.ByteArrayOutputStream());
        java.io.ByteArrayOutputStream buf = netPending.get(name);
        if (buf == null) return;   // never saw chunk 0
        buf.write(data, 0, data.length);
        if (index == count - 1) {
            netPending.remove(name);
            sentByServer.add(name);
            // Stash the bytes only, NO GL here. The upload happens lazily in setActive, at a
            // stable render moment, so it never runs mid-join / mid-pipeline-creation.
            pendingNetworkBytes.put(name, buf.toByteArray());
            // The old texture (if any) stays in networkTex until the lazy upload replaces
            // AND deletes it on the render thread: no GL here, and no leak.
        }
    }

    /** Upload a pending network gobo now (called from setActive during shadow baking, a stable
     *  render moment, unlike the join packet flood). Returns the uploaded Gobo, or null. */
    private static Gobo uploadPendingNetworkGobo(String name) {
        byte[] data = pendingNetworkBytes.remove(name);
        if (data == null) return null;
        try {
            Gobo g = loadGobo(data, name);
            if (g != null) {
                Gobo old = networkTex.put(name, g);
                if (old != null) old.delete();
            }
            return g;
        } catch (Exception | OutOfMemoryError e) {
            LuminaryMod.LOGGER.warn("Luminary: failed to load network gobo {}", name, e);
            return null;
        }
    }

    /**
     * Write a square RGB grid (0xRRGGBB per cell) to a PNG in the projectors folder and reload.
     * Returns the saved filename (e.g. "mygobo.png"), or null on failure.
     *
     * <p>The PNG is written beside the old one as "name.png.tmp" and then moved over it, so a write
     * that fails part way leaves the earlier gobo whole. The image's native memory is freed whether
     * or not the write worked.
     */
    public static String saveGobo(String name, int size, int[] rgb) {
        if (name == null || name.isBlank()) name = "gobo";
        name = name.replaceAll("[^a-zA-Z0-9_-]", "_");
        String fileName = name + ".png";
        Path dir = projectorDir();
        Path target = dir.resolve(fileName);
        Path tmp = dir.resolve(fileName + ".tmp");   // not .png or .gif, so the gobo scan never lists it
        try {
            Files.createDirectories(dir);
            try (NativeImage img = new NativeImage(size, size, false)) {
                for (int y = 0; y < size; y++) {
                    for (int x = 0; x < size; x++) {
                        int c = rgb[y * size + x];
                        int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
//? if <1.21.2 {
                        img.setPixelRGBA(x, y, (0xff << 24) | (b << 16) | (g << 8) | r);  // NativeImage is ABGR
//?} else if <1.21.5 {
/*
                        img.setPixel(x, y, (0xff << 24) | (b << 16) | (g << 8) | r);  // NativeImage is ABGR
*///?} else {

                        /*img.setPixelABGR(x, y, (0xff << 24) | (b << 16) | (g << 8) | r);  // NativeImage is ABGR
*///?}
                    }
                }
                img.writeToFile(tmp);
            }
            Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Luminary: failed to save gobo {}", fileName, e);
            try {
                Files.deleteIfExists(tmp);
            } catch (Exception ignored) {
                // A leftover .tmp is harmless: the next save of this name writes over it.
            }
            return null;
        }
        reloadCustom();
        return fileName;
    }

    /** Bind the active projector's gobo: a custom PNG/GIF by name if set, else a built-in by index, else white. */
    public static void setActive(int goboIndex, String goboName) {
        if (goboName != null && !goboName.isEmpty()) {
            Gobo g = customTex.get(goboName);
            if (g != null) g = checkCustom(goboName, g);
            if (g == null) g = uploadPendingNetworkGobo(goboName);    // newest bytes win (deletes any old)
            if (g == null) g = networkTex.get(goboName);              // already-uploaded server gobo
            if (g != null) { activeTex = g.frameAt(System.currentTimeMillis()); return; }
        }
        activeTex = (patterns != null && goboIndex >= 0 && goboIndex < patterns.length) ? patterns[goboIndex] : white;
    }

    private static String lastChecked = "";

    /**
     * A custom gobo whose texture holds no image projects black, which takes the light away.
     * Checked once each time a different gobo or texture comes up; an empty one is logged and
     * read from its file again. The check reads GL state, so it is skipped off OpenGL.
     */
    private static Gobo checkCustom(String name, Gobo g) {
//? if >=26.2 {
        /*if (!net.luminary.compat.Backend.isOpenGl()) return g;
*///?}
        String key = name + "#" + g.frames[0];
        if (key.equals(lastChecked)) return g;
        lastChecked = key;
        if (textureHasImage(g.frames[0])) return g;
        LuminaryMod.LOGGER.warn("Luminary: gobo {} texture {} holds no image, reading it from its file again",
                name, g.frames[0]);
        byte[] data = readLocalGoboBytes(name);
        Gobo fresh = data == null ? null : loadGobo(data, name);
        if (fresh == null) return g;
        g.delete();
        customTex.put(name, fresh);
        lastChecked = name + "#" + fresh.frames[0];
        if (!textureHasImage(fresh.frames[0])) {
            LuminaryMod.LOGGER.warn("Luminary: gobo {} still holds no image after reloading into texture {}",
                    name, fresh.frames[0]);
        }
        return fresh;
    }

    private static boolean textureHasImage(int id) {
        if (id <= 0 || !GL11.glIsTexture(id)) return false;
        int prev = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        int w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prev);
        return w > 0;
    }

    /** GL name of the texture the pack's luminary_gobo sampler reads, as chosen by the last
     *  {@link #setActive}, or 0 before {@link #init}. */
    public static int getActiveTextureId() {
        return activeTex == -1 ? 0 : activeTex;
    }

    /** Deletes every gobo texture and drops server gobos not uploaded yet. Render thread only;
     *  {@link #init} makes the built-ins again. The record of what was shared this session is kept. */
    public static void cleanup() {
        if (white != -1) GL11.glDeleteTextures(white);
        if (patterns != null) for (int p : patterns) GL11.glDeleteTextures(p);
        for (Gobo g : customTex.values()) g.delete();
        for (Gobo g : networkTex.values()) g.delete();
        customTex.clear();
        networkTex.clear();
        pendingNetworkBytes.clear();
        white = -1; patterns = null; activeTex = 0;
    }

    // --- decoding -------------------------------------------------------------------------------

    private static Gobo loadGobo(byte[] data, String name) {
        try {
            if (isGif(data)) return decodeGif(data, name);
            BufferedImage img = readStill(data, name);
            if (img == null) return null;
            return new Gobo(new int[]{uploadFrame(downscale(img))}, new int[]{0});
        } catch (Exception | OutOfMemoryError e) {
            // A broken or oversized image is no gobo, so the light projects plain white instead.
            LuminaryMod.LOGGER.warn("Luminary: failed to decode gobo {}", name, e);
            return null;
        }
    }

    /** Decodes a still image once the size its header declares is known to fit. Null when no reader
     *  knows the format or the image is too large. */
    private static BufferedImage readStill(byte[] data, String name) throws java.io.IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            java.util.Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                if (oversized(reader.getWidth(0), reader.getHeight(0), name)) return null;
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    /** True when a declared image size is over {@link #MAX_SOURCE_DIM}, which is then logged. */
    private static boolean oversized(int w, int h, String name) {
        if (w <= MAX_SOURCE_DIM && h <= MAX_SOURCE_DIM) return false;
        LuminaryMod.LOGGER.warn("Luminary: gobo {} is {}x{}, over the {}x{} limit, so it is not loaded.",
                name, w, h, MAX_SOURCE_DIM, MAX_SOURCE_DIM);
        return true;
    }

    private static boolean isGif(byte[] data) {
        return data.length > 3 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F';
    }

    private static Gobo decodeGif(byte[] data, String name) throws Exception {
        ImageReader reader = ImageIO.getImageReadersByFormatName("gif").next();
        List<Integer> texIds = new ArrayList<>();
        List<Integer> delays = new ArrayList<>();
        boolean kept = false;
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(in, false);

            // Logical screen size (frames can be partial patches positioned inside it)
            int cw = 0, ch = 0;
            IIOMetadata smd = reader.getStreamMetadata();
            if (smd != null) {
                org.w3c.dom.Node root = smd.getAsTree(smd.getNativeMetadataFormatName());
                for (org.w3c.dom.Node c = root.getFirstChild(); c != null; c = c.getNextSibling()) {
                    if ("LogicalScreenDescriptor".equals(c.getNodeName())) {
                        cw = Integer.parseInt(c.getAttributes().getNamedItem("logicalScreenWidth").getNodeValue());
                        ch = Integer.parseInt(c.getAttributes().getNamedItem("logicalScreenHeight").getNodeValue());
                    }
                }
            }
            // Every size is checked before anything is made for it.
            if (oversized(cw, ch, name)) return null;

            BufferedImage canvas = null;
            BufferedImage prev = null;
            long decodedBytes = 0;

            // Frames are found one at a time, so a GIF is never walked past MAX_FRAMES.
            for (int i = 0; i < MAX_FRAMES; i++) {
                int fw, fh;
                try {
                    fw = reader.getWidth(i);
                    fh = reader.getHeight(i);
                } catch (IndexOutOfBoundsException end) {
                    break;   // past the last frame
                }
                if (oversized(fw, fh, name)) return null;
                BufferedImage frame = reader.read(i);

                int delayMs = 100, fx = 0, fy = 0;
                String disposal = "none";
                IIOMetadata meta = reader.getImageMetadata(i);
                org.w3c.dom.Node root = meta.getAsTree(meta.getNativeMetadataFormatName());
                for (org.w3c.dom.Node c = root.getFirstChild(); c != null; c = c.getNextSibling()) {
                    if ("GraphicControlExtension".equals(c.getNodeName())) {
                        int d = Integer.parseInt(c.getAttributes().getNamedItem("delayTime").getNodeValue()) * 10;
                        if (d > 0) delayMs = d;
                        disposal = c.getAttributes().getNamedItem("disposalMethod").getNodeValue();
                    } else if ("ImageDescriptor".equals(c.getNodeName())) {
                        fx = Integer.parseInt(c.getAttributes().getNamedItem("imageLeftPosition").getNodeValue());
                        fy = Integer.parseInt(c.getAttributes().getNamedItem("imageTopPosition").getNodeValue());
                    }
                }

                if (canvas == null) {
                    if (cw <= 0) cw = fx + frame.getWidth();
                    if (ch <= 0) ch = fy + frame.getHeight();
                    if (oversized(cw, ch, name)) return null;
                    canvas = new BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB);
                    Graphics2D g = canvas.createGraphics();
                    g.setColor(java.awt.Color.BLACK);   // black = "no light" for a projector
                    g.fillRect(0, 0, cw, ch);
                    g.dispose();
                }

                if ("restoreToPrevious".equals(disposal)) prev = copyOf(canvas);

                Graphics2D g = canvas.createGraphics();
                g.drawImage(frame, fx, fy, null);
                g.dispose();

                BufferedImage snap = downscale(copyOf(canvas));
                texIds.add(uploadFrame(snap));
                delays.add(Math.max(20, delayMs));
                decodedBytes += (long) snap.getWidth() * snap.getHeight() * 4;
                if (decodedBytes > MAX_ANIM_BYTES || texIds.size() >= MAX_FRAMES) {
                    LuminaryMod.LOGGER.warn("Luminary: gobo {} truncated at {} (VRAM budget).", name, Plural.of(texIds.size(), "frame"));
                    break;
                }

                if ("restoreToBackgroundColor".equals(disposal)) {
                    Graphics2D g2 = canvas.createGraphics();
                    g2.setColor(java.awt.Color.BLACK);
                    g2.fillRect(fx, fy, frame.getWidth(), frame.getHeight());
                    g2.dispose();
                } else if ("restoreToPrevious".equals(disposal) && prev != null) {
                    canvas = prev;
                }
            }
            if (texIds.isEmpty()) return null;

            int[] tex = new int[texIds.size()];
            int[] del = new int[delays.size()];
            for (int i = 0; i < tex.length; i++) { tex[i] = texIds.get(i); del[i] = delays.get(i); }
            kept = true;
            return new Gobo(tex, del);
        } finally {
            reader.dispose();
            // A GIF refused or broken part way frees the frames it had already uploaded.
            if (!kept && !texIds.isEmpty()) {
                int[] made = new int[texIds.size()];
                for (int i = 0; i < made.length; i++) made[i] = texIds.get(i);
                new Gobo(made, new int[made.length]).delete();
            }
        }
    }

    private static BufferedImage copyOf(BufferedImage src) {
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return out;
    }

    private static BufferedImage downscale(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        if (w <= MAX_DIM && h <= MAX_DIM) return img;
        float scale = Math.min((float) MAX_DIM / w, (float) MAX_DIM / h);
        int nw = Math.max(1, (int) (w * scale)), nh = Math.max(1, (int) (h * scale));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(img, 0, 0, nw, nh, null);
        g.dispose();
        return out;
    }

    /** Upload a BufferedImage as an RGBA8 GL texture (linear, clamped). */
    private static int uploadFrame(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
        // Packed ARGB ints out, separate R, G, B, A bytes in for GL_RGBA, top row first.
        ByteBuffer buf = MemoryUtil.memAlloc(w * h * 4);
        for (int p : argb) {
            buf.put((byte) ((p >> 16) & 0xff));
            buf.put((byte) ((p >> 8) & 0xff));
            buf.put((byte) (p & 0xff));
            buf.put((byte) ((p >> 24) & 0xff));
        }
        buf.flip();
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevPbo = unbindUnpackBuffer();
        int tex = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        resetPixelStore();
        clearGlErrors();
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
        reportUploadError("gobo " + w + "x" + h, prevPbo);
        if (prevPbo != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, prevPbo);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        MemoryUtil.memFree(buf);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
        return tex;
    }

    /** A pixel-unpack buffer left bound would make glTexImage2D read our pointer as an offset
     *  into that buffer. 26.x uploads its own textures through one. Returns what was bound. */
    private static int unbindUnpackBuffer() {
        int prev = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        if (prev != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        return prev;
    }

    private static void clearGlErrors() {
        for (int i = 0; i < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) { }
    }

    private static void reportUploadError(String what, int prevPbo) {
        int err = GL11.glGetError();
        if (err != GL11.GL_NO_ERROR) {
            LuminaryMod.LOGGER.warn("Luminary: {} upload failed with GL error 0x{} (unpack buffer {} was bound)",
                    what, Integer.toHexString(err), prevPbo);
        }
    }

    /**
     * Reset the GL pixel-store unpack state to sane defaults before a raw glTexImage2D upload.
     * 1.21.11's render backend can leave ROW_LENGTH / SKIP_* non-zero, and on NeoForge even
     * 1.21.1 ticks during the initial resource reload with atlas upload state still in flight.
     * Either way the driver reads past our tightly-packed buffer and dies with an access
     * violation. Vanilla re-sets this state on every NativeImage upload, so zeroing is safe.
     */
    private static void resetPixelStore() {
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 0);
        GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
    }

    // --- built-in procedural patterns -------------------------------------------------------------

    private interface Pattern { float value(float x, float y); }

    private static int createTexture(Pattern pat) {
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        ByteBuffer buf = MemoryUtil.memAlloc(SIZE * SIZE * 3);
        for (int yy = 0; yy < SIZE; yy++) {
            for (int xx = 0; xx < SIZE; xx++) {
                float v = Math.max(0f, Math.min(1f, pat.value((xx + 0.5f) / SIZE, (yy + 0.5f) / SIZE)));
                byte b = (byte) (int) (v * 255f);
                buf.put(b).put(b).put(b);
            }
        }
        buf.flip();
        int prevPbo = unbindUnpackBuffer();
        int tex = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        resetPixelStore();
        clearGlErrors();
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGB8, SIZE, SIZE, 0,
                GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, buf);
        reportUploadError("built-in gobo", prevPbo);
        if (prevPbo != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, prevPbo);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        MemoryUtil.memFree(buf);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
        return tex;
    }

    private static float blinds(float x, float y) {
        return (Math.floor(x * 8f) % 2 == 0) ? 1f : 0f;
    }
    private static float window(float x, float y) {
        float fx = Math.min(x, 1f - x), fy = Math.min(y, 1f - y);
        boolean frame = fx < 0.04f || fy < 0.04f;
        boolean cross = Math.abs(x - 0.5f) < 0.03f || Math.abs(y - 0.5f) < 0.03f;
        return (frame || cross) ? 0f : 1f;
    }
    private static float leaves(float x, float y) {
        float n = (float) (Math.sin(x * 12.9 + 1.3) * Math.cos(y * 11.1 + 2.7)
                + 0.5 * Math.sin(x * 23.0 - 4.0) * Math.cos(y * 19.0 + 0.5));
        n = n * 0.5f + 0.5f;
        return smoothstep(0.40f, 0.62f, n);
    }
    private static float dots(float x, float y) {
        float cx = x * 4f - (float) Math.floor(x * 4f) - 0.5f;
        float cy = y * 4f - (float) Math.floor(y * 4f) - 0.5f;
        float d = (float) Math.sqrt(cx * cx + cy * cy);
        return 1f - smoothstep(0.22f, 0.32f, d);
    }
    private static float smoothstep(float a, float b, float t) {
        t = Math.max(0f, Math.min(1f, (t - a) / (b - a)));
        return t * t * (3f - 2f * t);
    }
}
