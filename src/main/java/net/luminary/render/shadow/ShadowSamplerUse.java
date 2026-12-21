package net.luminary.render.shadow;

import net.luminary.LuminaryMod;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GLCapabilities;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

/**
 * Whether the shader pack in use reads Luminary's shadow maps. Iris's sampler hooks record it while Iris
 * builds the pack's programs: IrisProgramSamplersMixin for Iris up to 1.11 and IrisTextures for Iris 1.12.
 * SpotlightShadowBaker draws maps only while a program of the current pack took luminary_spotShadow or
 * luminary_pointShadow, so a pack that never reads them costs no bakes and no map memory.
 *
 * <p>Up to Iris 1.11 the record is the GL names of the programs that took a map. A pack's programs are
 * deleted with it, and a deleted name is dropped the next time the baker asks; a name GL hands out again
 * is set afresh when its new program is built, as every program goes through the same hook. With Iris
 * 1.12 the record belongs to the pack's sampler registry, one per pipeline, so a new pipeline starts
 * with none.
 *
 * <p>The hooks also come here when a program has too few texture units left for Luminary's samplers and
 * leaves them out: that is logged once for each program, by name where GL or the call stack gives one.
 * Render thread only.
 */
public final class ShadowSamplerUse {

    // Up to Iris 1.11: GL names of the programs that took a shadow map.
    private static final Set<Integer> TAKERS = new HashSet<>();
    // A program whose GL name could not be read took a map: kept for the session, as it can't be checked.
    private static boolean unnamedTaker = false;
    // Iris 1.12: the pipeline's sampler registry, held weakly, and whether one of its programs took a map.
    private static java.lang.ref.WeakReference<Object> modernPack = new java.lang.ref.WeakReference<>(null);
    private static boolean modernTook = false;
    // Programs already named in a warning, so each is logged once.
    private static final Set<String> WARNED = new HashSet<>();

    private ShadowSamplerUse() {}

    /**
     * Iris up to 1.11 built program {@code program} (its GL name, or -1 when it could not be read).
     * {@code took} is true when it took luminary_spotShadow or luminary_pointShadow.
     */
    public static void classicBuilt(int program, boolean took) {
        if (program <= 0) {
            if (took) unnamedTaker = true;
            return;
        }
        if (took) TAKERS.add(program);
        else TAKERS.remove(program);
    }

    /**
     * Iris 1.12 finished a program whose sampler registry is {@code pack}; {@code took} as for
     * {@link #classicBuilt}. A registry other than the last one is a new pipeline, which starts with none.
     */
    public static void modernBuilt(Object pack, boolean took) {
        if (pack != null && modernPack.get() != pack) {
            modernPack = new java.lang.ref.WeakReference<>(pack);
            modernTook = false;
        }
        if (took) modernTook = true;
    }

    /**
     * True while a program of the current pack reads a shadow map. Only asked once Iris has a pack in use
     * on OpenGL; up to Iris 1.11 it drops the programs GL no longer has.
     */
    public static boolean mapsWanted() {
        if (net.luminary.compat.IrisHooks.modern()) return modernTook && modernPack.get() != null;
        if (unnamedTaker) return true;
        if (TAKERS.isEmpty()) return false;
        for (Iterator<Integer> it = TAKERS.iterator(); it.hasNext(); ) {
            if (!GL20.glIsProgram(it.next())) it.remove();
        }
        return !TAKERS.isEmpty();
    }

    /**
     * Logs, once for each program, that it left Luminary's samplers out: it declares {@code wanted} of
     * them and only {@code left} texture units were free. {@code program} is the GL name, or -1.
     */
    public static void leftOut(int program, int wanted, int left) {
        String name = describe(program);
        if (!WARNED.add(name)) return;
        LuminaryMod.LOGGER.warn("Luminary: {} declares {} of Luminary's shadow, glass and projector textures but has "
                        + "only {} texture units left, so they are left out of it and it draws no Luminary shadows",
                name, wanted, left);
    }

    /**
     * Logs, once for each program, that Iris 1.12 put Luminary's samplers past the last texture unit GL
     * has: it declares {@code wanted} of them and {@code left} units were free from the first. Iris 1.12
     * can't build the program without them, so they stay, and the program doesn't count as reading the maps.
     */
    public static void pastLastUnit(int wanted, int left) {
        String name = describe(-1);
        if (!WARNED.add(name)) return;
        LuminaryMod.LOGGER.warn("Luminary: {} declares {} of Luminary's shadow, glass and projector textures but only {} "
                + "texture units were free for them, so it draws no Luminary shadows", name, wanted, left);
    }

    /**
     * A program as a log line can name it: its GL debug label when the pack has one, its GL name, and the
     * first calls on the stack outside Iris's sampler and program builders, which say which pass made it.
     */
    public static String describe(int program) {
        StringBuilder sb = new StringBuilder("shader program");
        String label = label(program);
        if (!label.isEmpty()) sb.append(" \"").append(label).append('"');
        if (program > 0) sb.append(" (GL ").append(program).append(')');
        String caller = caller();
        if (!caller.isEmpty()) sb.append(" built by ").append(caller);
        return sb.toString();
    }

    private static String label(int program) {
        if (program <= 0) return "";
        try {
            GLCapabilities caps = GL.getCapabilities();
            if (!caps.OpenGL43 && !caps.GL_KHR_debug) return "";
            return GL43.glGetObjectLabel(GL43.GL_PROGRAM, program, 256).trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String caller() {
        try {
            return StackWalker.getInstance().walk(frames -> {
                StringBuilder sb = new StringBuilder();
                int[] n = {0};
                frames.filter(f -> {
                    String c = f.getClassName();
                    return !c.startsWith("net.luminary.") && !c.startsWith("org.spongepowered.")
                            && !c.contains("ProgramSamplers") && !c.contains("ProgramBuilder")
                            && !c.contains("GlShaderBindings") && !c.startsWith("java.");
                }).limit(2).forEach(f -> {
                    String c = f.getClassName();
                    sb.append(n[0]++ == 0 ? "" : " from ").append(c.substring(c.lastIndexOf('.') + 1))
                            .append('.').append(f.getMethodName());
                });
                return sb.toString();
            });
        } catch (Throwable t) {
            return "";
        }
    }
}
