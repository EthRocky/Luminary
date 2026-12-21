package net.luminary.render.shadow;

/**
 * The arithmetic behind {@link GlassShare}, kept free of game and OpenGL classes so it can be checked anywhere.
 *
 * <p>A texel with alpha a (out of 255) and colour rgb lets through (1 - a/255) x rgb/255 of a light's brightness,
 * per channel; a fully clear texel (alpha 0) lets all of it through. This is the rule Luminary's glass shadows and
 * surface light use per texel. A sprite's share is that worked out for each of its texels and averaged, with
 * nothing clamped.
 */
public final class GlassShareMath {

    private GlassShareMath() {}

    /** Largest table side, in cells. */
    public static final int MAX_SIDE = 1024;
    /** Alpha of a table cell Luminary has measured. A pack takes a cell as measured only below -0.5, which no
     *  texture it could read by mistake holds: an unbound sampler reads 1, and the block atlas 0 to 1. */
    public static final float MEASURED = -1f;
    /** Alpha of a table cell with no sprite. */
    public static final float UNKNOWN = 1f;

    /**
     * Adds the share of light one texel lets through, per channel, to {@code sum} at {@code at}. {@code rgba} is
     * packed red in the low byte and alpha in the high one.
     */
    public static void addTexel(int rgba, double[] sum, int at) {
        int a = (rgba >>> 24) & 0xFF;
        if (a == 0) {
            sum[at] += 1.0;
            sum[at + 1] += 1.0;
            sum[at + 2] += 1.0;
            return;
        }
        double pass = 1.0 - a / 255.0;
        sum[at] += pass * ((rgba & 0xFF) / 255.0);
        sum[at + 1] += pass * (((rgba >>> 8) & 0xFF) / 255.0);
        sum[at + 2] += pass * (((rgba >>> 16) & 0xFF) / 255.0);
    }

    /** A texture's share from all its texels, per channel: the mean of {@link #addTexel} over them. */
    public static float[] share(int[] texels) {
        double[] sum = new double[3];
        for (int t : texels) addTexel(t, sum, 0);
        int n = Math.max(1, texels.length);
        return new float[] {(float) (sum[0] / n), (float) (sum[1] / n), (float) (sum[2] / n)};
    }

    /** One texel packed as {@link #addTexel} reads it. */
    public static int rgba(int r, int g, int b, int a) {
        return (r & 0xFF) | (g & 0xFF) << 8 | (b & 0xFF) << 16 | (a & 0xFF) << 24;
    }

    static int gcd(int a, int b) {
        a = Math.abs(a);
        b = Math.abs(b);
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        return a;
    }

    /**
     * The atlas as cells: the largest square that every sprite's place and size are a whole number of, made coarser
     * when the table would pass {@code maxSide} cells a side. Each cell is given the sprite under its middle, or -1.
     * {@link #add} sums the texels read back, a strip of rows at a time, and {@link #shareOf} gives a sprite's share.
     */
    public static final class Atlas {
        public final int atlasW, atlasH, cell, cw, ch;
        public final int[] x, y, w, h;
        public final int[] cellSprite;
        final double[] sum;

        public Atlas(int[] x, int[] y, int[] w, int[] h, int atlasW, int atlasH, int maxSide) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.atlasW = atlasW;
            this.atlasH = atlasH;
            int g = 0;
            for (int i = 0; i < x.length; i++) g = gcd(gcd(gcd(gcd(g, x[i]), y[i]), w[i]), h[i]);
            g = Math.max(1, g);
            int fit = Math.max((atlasW + maxSide - 1) / maxSide, (atlasH + maxSide - 1) / maxSide);
            if (fit > g) g = fit;
            this.cell = g;
            this.cw = Math.max(1, (atlasW + g - 1) / g);
            this.ch = Math.max(1, (atlasH + g - 1) / g);
            this.cellSprite = new int[cw * ch];
            java.util.Arrays.fill(cellSprite, -1);
            for (int i = 0; i < x.length; i++) {
                int cx0 = x[i] / g, cx1 = Math.min(cw - 1, (x[i] + w[i]) / g);
                int cy0 = y[i] / g, cy1 = Math.min(ch - 1, (y[i] + h[i]) / g);
                for (int cy = cy0; cy <= cy1; cy++) {
                    int my2 = 2 * cy * g + g;   // twice the cell's middle, so odd sizes stay whole
                    if (my2 < 2 * y[i] || my2 >= 2 * (y[i] + h[i])) continue;
                    for (int cx = cx0; cx <= cx1; cx++) {
                        int mx2 = 2 * cx * g + g;
                        if (mx2 < 2 * x[i] || mx2 >= 2 * (x[i] + w[i])) continue;
                        cellSprite[cy * cw + cx] = i;
                    }
                }
            }
            this.sum = new double[x.length * 3];
        }

        public int sprites() {
            return x.length;
        }

        /** Adds every sprite texel in rows [{@code top}, {@code top + n}) of the atlas, given row by row as
         *  {@code texels}, {@link #atlasW} to a row. */
        public void add(int[] texels, int top, int n) {
            int bottom = top + n;
            for (int i = 0; i < x.length; i++) {
                int r0 = Math.max(top, y[i]), r1 = Math.min(bottom, y[i] + h[i]);
                if (r0 >= r1) continue;
                int c1 = Math.min(atlasW, x[i] + w[i]);
                for (int r = r0; r < r1; r++) {
                    int base = (r - top) * atlasW;
                    for (int c = Math.max(0, x[i]); c < c1; c++) addTexel(texels[base + c], sum, i * 3);
                }
            }
        }

        /** The share worked out for sprite {@code i}, per channel. */
        public float[] shareOf(int i) {
            double n = Math.max(1.0, (double) w[i] * h[i]);
            return new float[] {(float) (sum[i * 3] / n), (float) (sum[i * 3 + 1] / n), (float) (sum[i * 3 + 2] / n)};
        }

        /** The table as it is uploaded, row by row from the top, four floats a cell: the share of the sprite
         *  under the cell and {@link #MEASURED}, or 0, 0, 0 and {@link #UNKNOWN} where no sprite is. */
        public float[] table() {
            float[][] shares = new float[x.length][];
            for (int i = 0; i < x.length; i++) shares[i] = shareOf(i);
            float[] t = new float[cw * ch * 4];
            for (int c = 0; c < cellSprite.length; c++) {
                int s = cellSprite[c];
                if (s < 0) {
                    t[c * 4 + 3] = UNKNOWN;
                } else {
                    t[c * 4] = shares[s][0];
                    t[c * 4 + 1] = shares[s][1];
                    t[c * 4 + 2] = shares[s][2];
                    t[c * 4 + 3] = MEASURED;
                }
            }
            return t;
        }

        /** The sprite whose cell holds texture coordinate (u, v), as a pack looks it up, or -1. */
        public int spriteAt(float u, float v) {
            int cx = Math.min(cw - 1, Math.max(0, (int) (u * cw)));
            int cy = Math.min(ch - 1, Math.max(0, (int) (v * ch)));
            return cellSprite[cy * cw + cx];
        }
    }
}
