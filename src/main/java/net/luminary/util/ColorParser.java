package net.luminary.util;

/**
 * Reads the colours that commands accept: hex with or without '#', three numbers from 0 to 255, or
 * three numbers from 0 to 1. Safe from any thread.
 */
public final class ColorParser {

    private ColorParser() {}

    /**
     * Parses a colour from a command argument string.
     * Accepted forms:
     *   #RRGGBB:    hex with hash
     *   RRGGBB:     hex without hash
     *   255 136 0:  three integers 0-255 (any value > 1 triggers this mode)
     *   1.0 0.53 0.0: three floats 0.0-1.0
     *
     * @return float[3] {r, g, b} in 0.0-1.0 range, or null if the input is invalid
     */
    public static float[] parse(String spec) {
        if (spec == null) return null;
        spec = spec.trim();

        // Hex form
        String hex = spec.startsWith("#") ? spec.substring(1) : spec;
        if (hex.length() == 6 && hex.chars().allMatch(c -> "0123456789abcdefABCDEF".indexOf(c) >= 0)) {
            try {
                int rgb = Integer.parseInt(hex, 16);
                return new float[]{
                    ((rgb >> 16) & 0xFF) / 255f,
                    ((rgb >>  8) & 0xFF) / 255f,
                    ( rgb        & 0xFF) / 255f
                };
            } catch (NumberFormatException ignored) {}
        }

        // Three-component form
        String[] parts = spec.split("\\s+");
        if (parts.length != 3) return null;
        try {
            float a = Float.parseFloat(parts[0]);
            float b = Float.parseFloat(parts[1]);
            float c = Float.parseFloat(parts[2]);
            // NaN gets past every range check below, as each comparison with it is false.
            if (!Float.isFinite(a) || !Float.isFinite(b) || !Float.isFinite(c)) return null;

            // Any value > 1: treat all three as 0-255 integers
            if (a > 1f || b > 1f || c > 1f) {
                if (a < 0 || a > 255 || b < 0 || b > 255 || c < 0 || c > 255) return null;
                return new float[]{a / 255f, b / 255f, c / 255f};
            }

            // All at most 1: float form
            if (a < 0 || b < 0 || c < 0) return null;
            return new float[]{a, b, c};
        } catch (NumberFormatException ignored) {}

        return null;
    }
}
