package net.luminary.util;

/**
 * Counts with their noun, so every message reads "1 light" and "2 lights" rather than "1 lights". Used by
 * command replies, the HUD, the editor and log lines. Safe from any thread.
 */
public final class Plural {

    private Plural() {}

    /** {@code n} and the noun: {@code singular} for exactly 1, {@code singular + "s"} otherwise. */
    public static String of(long n, String singular) {
        return n + " " + word(n, singular, singular + "s");
    }

    /** {@code n} and the noun: {@code singular} for exactly 1, {@code plural} otherwise ("1 entry", "3 entries"). */
    public static String of(long n, String singular, String plural) {
        return n + " " + word(n, singular, plural);
    }

    /** Only the noun for {@code n}: {@code singular} for exactly 1, {@code plural} otherwise. */
    public static String word(long n, String singular, String plural) {
        return n == 1 ? singular : plural;
    }
}
