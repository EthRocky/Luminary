package net.luminary.compat;

import net.luminary.LuminaryMod;

/**
 * Whether Luminary's Iris hooks are on this session, as {@link IrisMixinGate} decided while the game
 * loaded, on every version and both loaders.
 *
 * <p>The gate runs inside Mixin, which on NeoForge loads it apart from the game's own classes, so the
 * two can't share a field. It leaves its answer in the system property {@link #PROPERTY} instead, and
 * this reads it. Light in shader packs needs a set of hooks that matched the installed Iris. Without
 * one, Luminary keeps that light off and says so once in the log and once in chat, while the editor,
 * commands and wireframes keep working.
 *
 * <p>A call into Iris that fails to link later in the session ({@link #linkFailed}) turns the hooks off
 * the same way, so a changed Iris can't throw into the game frame after frame.
 */
public final class IrisHooks {

    /** The system property the gate writes. Its values are the names of {@link State}, lower case. */
    public static final String PROPERTY = "luminary.iris.hooks";

    /** What the gate found. */
    public enum State {
        /** Iris isn't installed. */
        ABSENT,
        /** Iris up to 1.11, with ProgramSamplers.Builder and SamplerBinding. */
        CLASSIC,
        /** Iris 1.12 on 26.3, with its sampler heap and pack storage buffers. */
        MODERN,
        /** Iris is installed, but no set of hooks matched it. */
        UNMATCHED
    }

    private static State state;
    private static boolean failed;
    private static boolean warned;

    private IrisHooks() {}

    /** What the gate found, read once. The loader has the last word on whether Iris is installed: with
     *  Iris there but no answer from the gate, or a gate that couldn't read Iris's classes, it counts as
     *  unmatched, as nothing can say the hooks went in. */
    public static State state() {
        if (state == null) {
            String value = System.getProperty(PROPERTY);
            State found = null;
            if (value != null) {
                for (State s : State.values()) {
                    if (s.name().equalsIgnoreCase(value)) found = s;
                }
            }
            if (!net.luminary.util.Env.isModLoaded("iris")) found = State.ABSENT;
            else if (found == null || found == State.ABSENT) found = State.UNMATCHED;
            state = found;
        }
        return state;
    }

    /** True while a set of hooks is on: Iris is there, its classes matched, and no call has failed. */
    public static boolean active() {
        State s = state();
        return !failed && (s == State.CLASSIC || s == State.MODERN);
    }

    /** True while the Iris 1.12 hooks are on, so Iris itself binds Luminary's buffers. */
    public static boolean modern() {
        return !failed && state() == State.MODERN;
    }

    /** True when Iris is installed but light in shader packs is off for the session: no hooks matched,
     *  or a call failed to link. */
    public static boolean unsupported() {
        State s = state();
        return s == State.UNMATCHED || (failed && s != State.ABSENT);
    }

    /** Logs, once at client start, that Iris is there with no hooks for it. */
    public static void reportAtStart() {
        if (state() != State.UNMATCHED || warned) return;
        warned = true;
        LuminaryMod.LOGGER.warn("Luminary: Iris {} is installed, but its classes don't match any Iris Luminary "
                + "knows, so light in shader packs is off this session. The editor, commands and wireframes "
                + "still work.", irisVersion());
    }

    /**
     * A call into Iris couldn't link: a class, method or field it needs is missing. Turns the hooks off
     * for the rest of the session and warns once. Light in shader packs stays off after this.
     */
    public static void linkFailed(String what, Throwable error) {
        if (failed) return;
        failed = true;
        warned = true;
        LuminaryMod.LOGGER.warn("Luminary: Iris {} no longer has {}, which Luminary uses, so light in shader packs "
                + "is off this session. The editor, commands and wireframes still work.", irisVersion(), what, error);
    }

    /** The line a player sees once in chat when light in shader packs is off for this Iris, unless a line
     *  about the graphics backend ({@code Backend}, 26.2 and later) took its place: one such line a session. */
    public static String chatLine() {
        return "light in shader packs is off this session, as Luminary doesn't support Iris " + irisVersion()
                + ". The editor, commands and wireframes still work.";
    }

    /** The installed Iris version as the loader reports it, or "(version unknown)" when it can't say. */
    public static String irisVersion() {
        String v = net.luminary.util.Env.modVersion("iris");
        return v == null ? "(version unknown)" : v;
    }
}
