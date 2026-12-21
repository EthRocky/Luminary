package net.luminary.util;

/**
 * Turns a colour temperature into a light colour, for {@code /luminary light setkelvin} and the
 * editor's Kelvin control. Safe from any thread.
 */
public final class KelvinConverter {

    private KelvinConverter() {}

    /**
     * The colour of a black body at {@code kelvin}, clamped to 1000..12000, from a common curve fit:
     * a new {r, g, b} array, each channel 0..1. Low values are orange, about 6600 is white and high
     * values are blue. The values are display colours, not linear light.
     */
    public static float[] toRgb(int kelvin) {
        double temp = Math.max(1000, Math.min(12000, kelvin)) / 100.0;
        double r, g, b;

        if (temp <= 66) {
            r = 255;
        } else {
            r = temp - 60;
            r = 329.698727446 * Math.pow(r, -0.1332047592);
        }

        if (temp <= 66) {
            g = temp;
            g = 99.4708025861 * Math.log(g) - 161.1195681661;
        } else {
            g = temp - 60;
            g = 288.1221695283 * Math.pow(g, -0.0755148492);
        }

        if (temp >= 66) {
            b = 255;
        } else if (temp <= 19) {
            b = 0;
        } else {
            b = temp - 10;
            b = 138.5177312231 * Math.log(b) - 305.0447927307;
        }

        return new float[]{
            (float) (Math.max(0, Math.min(255, r)) / 255.0),
            (float) (Math.max(0, Math.min(255, g)) / 255.0),
            (float) (Math.max(0, Math.min(255, b)) / 255.0)
        };
    }
}
