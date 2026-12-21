package net.luminary.render.shadow;

import net.luminary.LuminaryMod;
import net.minecraft.client.Minecraft;
//? if <26.4 {
import net.minecraft.client.renderer.texture.AbstractTexture;
//?}
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Whether a glass texture has a border where two blocks of the same glass meet, read from the block atlas
 * exactly as the captured quads use it.
 *
 * <p>Used for the tops and bottoms of stacked panes: the game draws them (the pane model gives them no cull
 * side), so where a pane sits on the same pane both faces colour the light again and the shadow shows a thin
 * line. That line is right where the texture really has a frame along that edge, as vanilla panes do, and wrong
 * where it has none (a borderless pack, or Connected Glass panes joined to the one above). So the faces are only
 * left out when the side quads of both panes show no border along the shared edge.
 *
 * <p>The edge row is the one texel row next to the shared edge, in each side quad's own UVs; the middle is the
 * sprite's centre row (two rows when its size is even) over the same span, so a border of any thickness shows. No
 * border means the edge row is fully clear, or its average alpha and colour are within {@link #TOLERANCE} of the
 * middle's. Glass is see-through, so alpha is compared as a value, not against a cutoff: a vanilla pane's frame row
 * (alpha 163 against about 110 in the middle) is a border.
 *
 * <p>Texels are read back from the atlas texture's level 0, on the render thread, a few rows per sprite edge,
 * and cached per sprite and edge until the atlas is loaded again. Each measurement is logged once. When the
 * atlas or a sprite can't be read, the answer is "can't tell", and the caller keeps the faces.
 */
final class GlassEdges {

    private GlassEdges() {}

    static final int CLEAR = 1, BORDER = 0, UNKNOWN = -1;
    /** Largest difference, out of 255, between the edge row's average alpha or colour and the inner rows'. */
    static final float TOLERANCE = 10f;
    private static final float EPS = 1e-3f;

    private record Edge(int verdict, float[] edge, float[] middle, String where) {}

    private static Field spriteMap;     // TextureAtlas's map of sprites by name
    private static Object indexedMap;   // the atlas's sprite map the index below was built from
    private static final List<TextureAtlasSprite> SPRITES = new ArrayList<>();
    private static final Map<String, Edge> EDGES = new HashMap<>();
    private static final java.util.Set<String> LOGGED = new java.util.HashSet<>();
    private static boolean warned;

    /**
     * Looks at every vertical quad one block captured in {@code tris[from, to)} that has an edge lying on the
     * plane y = {@code planeY}, and returns {@link #CLEAR} when none shows a border along that edge,
     * {@link #BORDER} when one does, and {@link #UNKNOWN} when there is no such quad or a texture can't be read.
     * {@code tris} holds triangles of five floats a corner (x, y, z, u, v), two to a quad: (0,1,2), (0,2,3).
     */
    static int sideEdges(float[] tris, int from, int to, float planeY) {
        int quads = 0;
        for (int t = from; t + 30 <= to; t += 30) {
            // Corners 0..3 of the quad: 0, 1, 2 from the first triangle, 3 from the second.
            if (!same(tris, t, t + 15) || !same(tris, t + 10, t + 20)) continue;
            int[] c = {t, t + 5, t + 10, t + 25};
            int on = 0, off = 0;
            for (int i : c) {
                if (Math.abs(tris[i + 1] - planeY) <= EPS) on++;
                else off++;
            }
            if (on != 2 || off != 2 || !vertical(tris, c)) continue;
            int verdict = quadEdge(tris, c, planeY);
            if (verdict != CLEAR) return verdict;
            quads++;
        }
        return quads > 0 ? CLEAR : UNKNOWN;
    }

    private static boolean same(float[] t, int a, int b) {
        for (int i = 0; i < 5; i++) if (t[a + i] != t[b + i]) return false;
        return true;
    }

    private static boolean vertical(float[] t, int[] c) {
        float ax = t[c[1]] - t[c[0]], ay = t[c[1] + 1] - t[c[0] + 1], az = t[c[1] + 2] - t[c[0] + 2];
        float bx = t[c[2]] - t[c[0]], by = t[c[2] + 1] - t[c[0] + 1], bz = t[c[2] + 2] - t[c[0] + 2];
        float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        return len > 1e-6f && Math.abs(ny) <= 0.01f * len;
    }

    /** The edge of one quad on the plane: the sprite under it, and its edge row against the sprite's middle. */
    private static int quadEdge(float[] t, int[] c, float planeY) {
        float[][] e = new float[2][], o = new float[2][];
        int ne = 0, no = 0;
        for (int i : c) {
            float[] uv = {t[i + 3], t[i + 4]};
            if (Math.abs(t[i + 1] - planeY) <= EPS) e[ne++] = uv;
            else o[no++] = uv;
        }
        float cu = (e[0][0] + e[1][0] + o[0][0] + o[1][0]) / 4, cv = (e[0][1] + e[1][1] + o[0][1] + o[1][1]) / 4;
        TextureAtlasSprite s = sprite(cu, cv);
        if (s == null) return UNKNOWN;
        int w = s.contents().width(), h = s.contents().height();
        float du = s.getU1() - s.getU0(), dv = s.getV1() - s.getV0();
        if (w <= 0 || h <= 0 || du == 0 || dv == 0) return UNKNOWN;
        // Into the sprite's own texels.
        float[] e1 = {(e[0][0] - s.getU0()) / du * w, (e[0][1] - s.getV0()) / dv * h};
        float[] e2 = {(e[1][0] - s.getU0()) / du * w, (e[1][1] - s.getV0()) / dv * h};
        float ox = ((o[0][0] + o[1][0]) / 2 - s.getU0()) / du * w, oy = ((o[0][1] + o[1][1]) / 2 - s.getV0()) / dv * h;
        int[][][] px = samples(e1, e2, ox, oy, w, h);
        if (px == null) return UNKNOWN;
        int n = px[0].length;
        int ix = Integer.signum(px[1][0][0] - px[0][0][0]), iy = Integer.signum(px[1][0][1] - px[0][0][1]);
        String key = s.contents().name() + " " + px[0][0][0] + "," + px[0][0][1] + ".." + px[0][n - 1][0] + "," + px[0][n - 1][1]
                + " inward " + ix + "," + iy;
        Edge edge = EDGES.get(key);
        if (edge == null) {
            edge = measure(s, px, key);
            EDGES.put(key, edge);
            if (edge.verdict() != UNKNOWN && LOGGED.add(key)) {
                LuminaryMod.LOGGER.info("Luminary glass edge: {}: edge row alpha {} colour {}, middle alpha {} colour {}: {}",
                        key, Math.round(edge.edge()[3]), rgb(edge.edge()), Math.round(edge.middle()[3]), rgb(edge.middle()),
                        edge.verdict() == CLEAR ? "no border" : "border");
            }
        }
        return edge.verdict();
    }

    /**
     * The texels to compare, in the sprite's own texels: [0] the edge row, one texel in from the edge (e1 to e2)
     * towards the quad's far side (ox, oy); then the sprite's middle row along that direction, or the two middle
     * rows when its size is even, over the same span. A border of any thickness differs from the middle. Each is
     * [sample][x, y]. Null when the quad is too thin to have an edge row or the sprite too small to have a middle.
     */
    static int[][][] samples(float[] e1, float[] e2, float ox, float oy, int w, int h) {
        float mx = (e1[0] + e2[0]) / 2, my = (e1[1] + e2[1]) / 2;
        float ix = ox - mx, iy = oy - my, il = (float) Math.sqrt(ix * ix + iy * iy);
        float lx = e2[0] - e1[0], ly = e2[1] - e1[1], ll = (float) Math.sqrt(lx * lx + ly * ly);
        if (il < 1f || ll < 0.5f) return null;
        ix /= il;
        iy /= il;
        boolean alongV = Math.abs(iy) >= Math.abs(ix);
        int span = alongV ? h : w;
        if (span < 4) return null;
        int[] mids = span % 2 == 0 ? new int[] {span / 2 - 1, span / 2} : new int[] {span / 2};
        int n = Math.max(1, Math.round(ll));
        int[][][] px = new int[1 + mids.length][n][2];
        for (int k = 0; k < n; k++) {
            float f = (k + 0.5f) / n;
            px[0][k][0] = clamp((int) Math.floor(e1[0] + lx * f + ix * 0.5f), w);
            px[0][k][1] = clamp((int) Math.floor(e1[1] + ly * f + iy * 0.5f), h);
            for (int m = 0; m < mids.length; m++) {
                px[1 + m][k][0] = alongV ? px[0][k][0] : mids[m];
                px[1 + m][k][1] = alongV ? mids[m] : px[0][k][1];
            }
        }
        // An edge row at (or next to) the middle would only be compared with itself: can't tell.
        int edgeRow = px[0][0][alongV ? 1 : 0];
        for (int mid : mids) if (Math.abs(edgeRow - mid) < 2) return null;
        return px;
    }

    private static String rgb(float[] v) {
        return Math.round(v[0]) + "," + Math.round(v[1]) + "," + Math.round(v[2]);
    }

    private static int clamp(int v, int size) {
        return Math.max(0, Math.min(size - 1, v));
    }

    /** Reads the edge row and the middle rows from the atlas and compares them. */
    private static Edge measure(TextureAtlasSprite s, int[][][] px, String key) {
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE;
        for (int[][] row : px) for (int[] p : row) {
            x0 = Math.min(x0, p[0]);
            y0 = Math.min(y0, p[1]);
            x1 = Math.max(x1, p[0]);
            y1 = Math.max(y1, p[1]);
        }
        int rw = x1 - x0 + 1, rh = y1 - y0 + 1;
        // Where the sprite's own texels start in the atlas, from its UVs: from 1.21.11 the atlas pads each sprite,
        // and getX()/getY() give the padded cell's corner, not the first texel.
        int w = s.contents().width(), h = s.contents().height();
        float atlasW = w / (s.getU1() - s.getU0()), atlasH = h / (s.getV1() - s.getV0());
        int ax = Math.round(s.getU0() * atlasW), ay = Math.round(s.getV0() * atlasH);
        int[] texels = readAtlas(ax + x0, ay + y0, rw, rh);
        if (texels == null) return new Edge(UNKNOWN, null, null, key);
        float[] edge = average(texels, px[0], x0, y0, rw);
        int[][] mid = new int[0][];
        for (int r = 1; r < px.length; r++) mid = concat(mid, px[r]);
        float[] middle = average(texels, mid, x0, y0, rw);
        return new Edge(verdict(edge, middle), edge, middle, key);
    }

    /** {@link #CLEAR} when the edge row is fully clear (no texel with any alpha) or its average colour and alpha
     *  are within {@link #TOLERANCE} of the middle rows', else {@link #BORDER}. Each is {r, g, b, a, texels with
     *  alpha}, out of 255, as {@link #average} gives them. */
    static int verdict(float[] edge, float[] middle) {
        boolean clear = edge[4] == 0;
        boolean alike = Math.abs(edge[3] - middle[3]) <= TOLERANCE && Math.abs(edge[0] - middle[0]) <= TOLERANCE
                && Math.abs(edge[1] - middle[1]) <= TOLERANCE && Math.abs(edge[2] - middle[2]) <= TOLERANCE;
        return clear || alike ? CLEAR : BORDER;
    }

    private static int[][] concat(int[][] a, int[][] b) {
        int[][] r = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    /** Average red, green, blue (weighted by alpha, as a see-through texel shows its colour) and alpha, out of
     *  255, then how many texels had any alpha. */
    private static float[] average(int[] texels, int[][] pts, int x0, int y0, int rw) {
        double r = 0, g = 0, b = 0, a = 0;
        int seen = 0;
        for (int[] p : pts) {
            int c = texels[(p[1] - y0) * rw + (p[0] - x0)];
            int ca = (c >>> 24) & 0xFF;
            a += ca;
            r += (c & 0xFF) * ca;
            g += ((c >>> 8) & 0xFF) * ca;
            b += ((c >>> 16) & 0xFF) * ca;
            if (ca > 0) seen++;
        }
        double w = a > 0 ? a : 1;
        return new float[] {(float) (r / w), (float) (g / w), (float) (b / w), (float) (a / pts.length), seen};
    }

    /** The block atlas sprite whose UV rectangle holds (u, v), or null. Remembered by (u, v), as scans repeat. */
    private static TextureAtlasSprite sprite(float u, float v) {
        if (!index()) return null;
        long at = ((long) Float.floatToIntBits(u) << 32) | (Float.floatToIntBits(v) & 0xFFFFFFFFL);
        TextureAtlasSprite known = FOUND.get(at);
        if (known != null || FOUND.containsKey(at)) return known;
        TextureAtlasSprite hit = null;
        for (TextureAtlasSprite s : SPRITES) {
            if (u >= s.getU0() && u <= s.getU1() && v >= s.getV0() && v <= s.getV1()) {
                hit = s;
                break;
            }
        }
        FOUND.put(at, hit);
        return hit;
    }

    private static final Map<Long, TextureAtlasSprite> FOUND = new HashMap<>();

    /**
     * The block atlas's current map of sprites, or null when it can't be read. The atlas makes a new one
     * each time it is loaded again (a resource reload or a resource pack change), so a different object
     * means every sprite, and every texture coordinate taken from one, may have changed.
     */
    static Object atlasMap() {
        return index() ? indexedMap : null;
    }

    /** Every sprite of the block atlas's current map ({@link #atlasMap}), or an empty list when it can't be read. */
    static List<TextureAtlasSprite> sprites() {
        return index() ? List.copyOf(SPRITES) : List.of();
    }

    /** Lists the block atlas's sprites, again whenever the atlas has been loaded again (a new sprite map). */
    private static boolean index() {
        try {
//? if >=26.4 {
            /*TextureAtlas atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(net.minecraft.data.AtlasIds.BLOCKS);
*///?} else {
            AbstractTexture t = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
            if (!(t instanceof TextureAtlas atlas)) return false;
//?}
            if (spriteMap == null) {
                // The atlas's map of sprites by name, found by what it holds: its name differs between loaders.
                for (Field f : TextureAtlas.class.getDeclaredFields()) {
                    if (!Map.class.isAssignableFrom(f.getType())) continue;
                    f.setAccessible(true);
                    if (f.get(atlas) instanceof Map<?, ?> map && !map.isEmpty()
                            && map.values().iterator().next() instanceof TextureAtlasSprite) {
                        spriteMap = f;
                        break;
                    }
                }
                if (spriteMap == null) return false;
            }
            Object m = spriteMap.get(atlas);
            if (m != indexedMap && m instanceof Map<?, ?> map) {
                indexedMap = m;
                SPRITES.clear();
                for (Object s : map.values()) if (s instanceof TextureAtlasSprite sp) SPRITES.add(sp);
                EDGES.clear();
                FOUND.clear();
                LOGGED.clear();   // a new atlas (a resource pack change) is measured, and logged, again
            }
            return !SPRITES.isEmpty();
        } catch (Throwable e) {
            if (!warned) {
                warned = true;
                LuminaryMod.LOGGER.warn("Luminary: can't list the block atlas's sprites, so stacked panes keep their tops and bottoms in glass shadows ({})", e.toString());
            }
        }
        return false;
    }

    /**
     * Reads a rectangle of texels from level 0 of the block atlas, as RGBA packed little-end first (red in the
     * low byte). Every piece of GL state it touches is put back. Returns null when it can't.
     */
    static int[] readAtlas(int x, int y, int w, int h) {
        int atlas = LuminaryTextures.blockAtlas();
        if (atlas <= 0 || w <= 0 || h <= 0) return null;
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevPack = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int prevAlign = GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT);
        int prevRowLength = GL11.glGetInteger(GL11.GL_PACK_ROW_LENGTH);
        int prevSkipPixels = GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS);
        int prevSkipRows = GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS);
        int fbo = 0;
        ByteBuffer buf = null;
        try {
            fbo = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fbo);
            GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, atlas, 0);
            if (GL30.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) return null;
            GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
            buf = MemoryUtil.memAlloc(w * h * 4);
            GL11.glReadPixels(x, y, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
            int[] out = new int[w * h];
            buf.asIntBuffer().get(out);
            return out;
        } catch (Throwable e) {
            return null;
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
            if (fbo != 0) GL30.glDeleteFramebuffers(fbo);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, prevPack);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, prevAlign);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, prevRowLength);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, prevSkipPixels);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, prevSkipRows);
            if (buf != null) MemoryUtil.memFree(buf);
        }
    }
}
