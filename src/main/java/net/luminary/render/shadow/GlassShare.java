package net.luminary.render.shadow;

import net.luminary.LuminaryMod;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.util.List;

/**
 * How much light each sprite of the block atlas lets through, for a shader pack's light volume.
 *
 * <p>Luminary's glass shadows colour light per texel: a texel with alpha a and colour rgb lets through
 * (1 - a) x rgb of the light's brightness, and a fully clear texel (alpha 0) lets it all through. A voxel of a
 * light volume holds one value for the whole block, so the pack takes each sprite's share instead: that rule
 * worked out for every texel of the sprite and averaged, per channel, with nothing clamped. Through red stained
 * glass that is about (0.32, 0.11, 0.11); through clear glass about 0.75, the share of its texels that are clear.
 *
 * <p>The table is a 2D texture over the atlas in cells: the largest square that every sprite's place and size
 * are a whole number of (16 texels for a plain 16x atlas), at most {@link #MAX_SIDE} cells a side. A pack reads
 * the cell under the texture coordinate of a face's middle. Each cell holds its sprite's share in red, green and
 * blue, and alpha -1 ({@link GlassShareMath#MEASURED}). Alpha 1 means "not known" (no sprite there). A pack takes
 * only alpha below -0.5 as a share, so an unbound or blank texture (alpha 1), or a sampler Iris left on the block
 * atlas (alpha 0 to 1), never reads as glass.
 *
 * <p>The atlas is read back from the GPU, level 0, a strip of rows at a time, within a small time budget each
 * frame, the first time a program asks for the table and again whenever the atlas is loaded again (a resource
 * pack change). Until a build finishes, {@link #getGlTextureId} gives 0 and packs keep their own glass colours.
 * Render thread only.
 */
public final class GlassShare {

    private GlassShare() {}

    /** Largest table side, in cells. A finer atlas gets coarser cells, each taking the sprite under its middle. */
    static final int MAX_SIDE = GlassShareMath.MAX_SIDE;
    /** Atlas rows read back in one step. */
    private static final int ROWS = 32;
    /** Time a frame spends reading the atlas once its first step is done, in nanoseconds. */
    private static final long BUDGET_NS = 2_000_000L;

    private static boolean wanted;
    private static boolean ready;
    private static int texture;
    /** The atlas sprite map the table, or the build under way, belongs to. */
    private static Object builtFor;
    private static Build build;
    private static boolean warned;

    /**
     * The table's GL name for the pack's {@code luminary_glassShare} sampler, or 0 while there is none. Asking
     * is what starts the measuring, so it only happens for a pack that reads the table.
     */
    public static int getGlTextureId() {
        wanted = true;
        return ready ? texture : 0;
    }

    /** Called at the start of every world frame. Starts a build when the atlas changed and goes on with it. */
    public static void tick() {
        if (!wanted) return;
        Object atlas = GlassEdges.atlasMap();
        if (atlas == null) return;
        if (atlas != builtFor) {
            builtFor = atlas;
            ready = false;   // the old table's cells point at sprites that may have moved
            build = Build.start(GlassEdges.sprites());
            if (build == null) warn("its sprites have no usable size", null);
        }
        if (build == null) return;
        long until = System.nanoTime() + BUDGET_NS;
        do {
            if (!build.step()) {
                build = null;
                warn("the atlas couldn't be read back", null);
                return;
            }
        } while (!build.done() && System.nanoTime() < until);
        if (build.done()) {
            Build b = build;
            build = null;
            if (upload(b)) {
                ready = true;
                LuminaryMod.LOGGER.info("Luminary measured the light {} block textures let through ({}x{} cells of {} texels)",
                        b.atlas.sprites(), b.atlas.cw, b.atlas.ch, b.atlas.cell);
            }
        }
    }

    private static void warn(String why, Throwable e) {
        if (warned) return;
        warned = true;
        LuminaryMod.LOGGER.warn("Luminary: can't measure the light block textures let through ({}), so glass in the "
                + "shader pack's light volume keeps the pack's own colours", e != null ? e.toString() : why);
    }

    /** Uploads a finished build as the table. False when GL refused. */
    private static boolean upload(Build build) {
        GlassShareMath.Atlas b = build.atlas;
        float[] table = b.table();
        FloatBuffer data = MemoryUtil.memAllocFloat(table.length);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevUnpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        int prevAlign = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
        int prevRowLength = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
        int prevSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
        int prevSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
        try {
            data.put(table).flip();
            // Only this upload's errors count below. Bounded: a lost context can report an error on every call.
            for (int i = 0; i < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) { }
            if (texture == 0) texture = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, b.cw, b.ch, 0, GL11.GL_RGBA, GL11.GL_FLOAT, data);
            int error = GL11.glGetError();
            if (error != GL11.GL_NO_ERROR) {
                warn("OpenGL error 0x" + Integer.toHexString(error) + " making the table", null);
                return false;
            }
            return true;
        } catch (Throwable e) {
            warn(null, e);
            return false;
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, prevUnpack);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, prevAlign);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, prevRowLength);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, prevSkipRows);
            MemoryUtil.memFree(data);
        }
    }

    /** One measuring of the atlas: the sprites' places and the cells ({@link GlassShareMath.Atlas}), read a strip
     *  of rows at a time. */
    static final class Build {
        final GlassShareMath.Atlas atlas;
        private int row;

        private Build(GlassShareMath.Atlas atlas) {
            this.atlas = atlas;
        }

        /** A build over these sprites, or null when none has a usable size. */
        static Build start(List<TextureAtlasSprite> list) {
            int n = list.size();
            int[] x = new int[n], y = new int[n], w = new int[n], h = new int[n];
            int atlasW = 0, atlasH = 0, k = 0;
            for (TextureAtlasSprite s : list) {
                int sw = s.contents().width(), sh = s.contents().height();
                float du = s.getU1() - s.getU0(), dv = s.getV1() - s.getV0();
                if (sw <= 0 || sh <= 0 || !(du > 0f) || !(dv > 0f)) continue;
                int aw = Math.round(sw / du), ah = Math.round(sh / dv);
                atlasW = Math.max(atlasW, aw);
                atlasH = Math.max(atlasH, ah);
                // Where the sprite's own texels start, from its UVs: from 1.21.11 the atlas pads each sprite.
                x[k] = Math.round(s.getU0() * aw);
                y[k] = Math.round(s.getV0() * ah);
                w[k] = sw;
                h[k] = sh;
                k++;
            }
            if (k == 0 || atlasW <= 0 || atlasH <= 0) return null;
            return new Build(new GlassShareMath.Atlas(java.util.Arrays.copyOf(x, k), java.util.Arrays.copyOf(y, k),
                    java.util.Arrays.copyOf(w, k), java.util.Arrays.copyOf(h, k), atlasW, atlasH, MAX_SIDE));
        }

        boolean done() {
            return row >= atlas.atlasH;
        }

        /** Reads and adds the next strip of rows. False when the atlas can't be read. */
        boolean step() {
            int n = Math.min(ROWS, atlas.atlasH - row);
            int[] texels = GlassEdges.readAtlas(0, row, atlas.atlasW, n);
            if (texels == null) return false;
            atlas.add(texels, row, n);
            row += n;
            return true;
        }
    }
}
