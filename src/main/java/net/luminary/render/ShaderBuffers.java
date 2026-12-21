package net.luminary.render;

import net.luminary.LuminaryMod;
import net.luminary.compat.IrisHooks;
import net.luminary.patcher.ShaderPackPatcher;
import net.luminary.render.shadow.SpotlightShadowBaker;
import net.luminary.util.Plural;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GLCapabilities;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/**
 * Where Luminary's two shader storage buffers sit, and when they may be touched at all.
 * <p>
 * The numbers are the {@code binding = N} in Luminary's GLSL, and the two must change together. They
 * stay under 8, the fewest binding points OpenGL 4.3 allows a driver to offer: Intel Iris Xe offers
 * 16, so 20 and 21, the points packs patched by earlier builds read, don't exist there, and a bind
 * to either would be a GL error.
 * <p>
 * Nothing is created, bound or filled unless Iris has a shader pack in use that carries Luminary's
 * GLSL. A pack may use these binding points for buffers of its own, and Iris binds those once, when
 * it builds the pack, so a Luminary bind on every frame would take them away for good.
 * <p>
 * Iris 1.12 (26.3) binds every buffer a pack reads itself, so there the buffers are Iris's kind and
 * Iris is handed them (IrisStorage); nothing is bound here. On Vulkan it is handed empty ones that never
 * change, as the uploads run on OpenGL only. With Iris installed but none of Luminary's hooks fitting
 * it ({@link IrisHooks}), the pack in use gets empty buffers, as one that couldn't be looked into does,
 * and Luminary's lights stay off in it.
 * <p>
 * Everything here needs the render thread; {@link #init} and {@link #prepare} also need the game's GL
 * context current.
 */
public final class ShaderBuffers {

    /** The light buffer: {@code binding = 4} in luminary.glsl and luminary_lights.glsl. */
    public static final int LIGHTS = ShaderPackPatcher.LIGHTS_BINDING;
    /** The grading buffer: {@code binding = 5} in luminary_post.glsl. */
    public static final int POST = ShaderPackPatcher.POST_BINDING;

    private static boolean queried = false;
    private static boolean usable = false;
    private static int maxBindings = 0;

    /** True while both buffers sit at their points for the pack in use, as {@link #prepare} left them. */
    private static boolean bound = false;
    /** Voxy binds buffers of its own at the same points while it draws its far terrain and leaves them
     *  there, so with Voxy installed the buffers are put back each time Iris starts a program. */
    private static Boolean sharedPoints = null;

    // The pack last looked into, by identity: Iris makes a new object each time it loads one, so a
    // pack patched again under the same name is looked into again.
    private static WeakReference<Object> seenPack = new WeakReference<>(null);
    private static ShaderPackPatcher.PackGlsl seenGlsl = ShaderPackPatcher.PackGlsl.NONE;

    /** Set once Iris failed to say which pack is in use: the warning was given, and whether it is worth
     *  asking again. */
    private static boolean irisWarned = false;
    private static boolean irisGone = false;

    /** Old patches dealt with this session, by pack name: each one is patched again by itself or
     *  offered [Patch again] once, so nothing is ever tried twice for the same pack. */
    private static final Set<String> told = new HashSet<>();
    /** A pack in use that another build patched: its name, and whether a newer Luminary patched it. */
    private record OldPatch(String name, boolean newer) {}
    /** Those found and not yet dealt with, oldest first, waiting for a player. */
    private static final java.util.ArrayDeque<OldPatch> pendingOld = new java.util.ArrayDeque<>();
    /** Set once the player has been told that light in shader packs is off this session, whatever the
     *  reason ({@link #offLine}): one such line a session at most. */
    private static boolean irisNoted = false;
    /** Set once the player has been told that Luminary's lights need Iris and a shader pack
     *  ({@link #hintNoShaders}): once a game launch at most. */
    private static boolean shadersHinted = false;
    /** Ticks in a row a world with Luminary lights has been seen with no shader pack in use. */
    private static int noShaderTicks = 0;
    /** How long that has to last before the hint, so a pack Iris is still loading after a join, or a
     *  quick shaders toggle, gives none. Two seconds. */
    private static final int NO_SHADER_TICKS = 40;
    /** What [Patch again] runs, with the pack's name after it. */
    private static final String REPATCH_COMMAND = "/luminarypack repatch";

    private ShaderBuffers() {}

    /** Asks the driver, once, how many binding points it has. With too few for both buffers they are
     *  never made, which leaves light off in shader packs, and one warning says so. */
    public static void init() {
        if (queried) return;
        queried = true;
        GLCapabilities caps = GL.getCapabilities();
        maxBindings = caps.OpenGL43 || caps.GL_ARB_shader_storage_buffer_object
                ? GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) : 0;
        usable = fits(maxBindings);
        if (!usable) {
            LuminaryMod.LOGGER.warn("Luminary: this graphics driver offers {} and Luminary "
                    + "needs {}, so its lights stay off in shader packs.",
                    Plural.of(maxBindings, "shader storage buffer binding"), Math.max(LIGHTS, POST) + 1);
        }
    }

    /** How many binding points the driver offers, as {@link #init} asked it once; 0 before that. */
    static int maxBindings() {
        return maxBindings;
    }

    /** True when a driver offering {@code max} binding points has both of Luminary's. */
    static boolean fits(int max) {
        return LIGHTS < max && POST < max;
    }

    /** True while the buffers may be filled: the driver has room for them, and the pack in use reads
     *  them where this build puts them, with this build's GLSL. */
    public static boolean active() {
        return usable && packGlsl().bindings() == ShaderPackPatcher.Bindings.READY;
    }

    /**
     * Puts each buffer where the pack in use reads it, making it first if needed, or frees both when
     * nothing reads them. Called at the start of every world render, before Iris's turn there, and again
     * after it: Iris may only build its pipeline then, and building one can clear the binding points.
     * A light volume pass that reads an unbound buffer can take the driver down.
     */
    public static void prepare() {
        if (!usable) return;
        ShaderPackPatcher.PackGlsl glsl = packGlsl();
        boolean ready = glsl.bindings() == ShaderPackPatcher.Bindings.READY;
        if (irisHolds()) {
            // Iris binds them itself, wherever the pack reads them, so there is nothing to bind here.
            if (!ready) {
                SsboUploader.cleanup();
                PostProcessUploader.cleanup();
            }
//? if >=26.3 {
            /*IrisStorage.prepare(ready);
*///?}
            return;
        }
        if (ready) {
            SsboUploader.ensureBound();
            PostProcessUploader.ensureBound();
        } else {
            SsboUploader.cleanup();
            PostProcessUploader.cleanup();
        }
        bound = ready;
        OldPatchBuffers.update(glsl);
    }

    /**
     * Puts both buffers back at their points when another mod may have bound its own there since
     * {@link #prepare}. Called each time Iris starts one of the pack's programs (up to Iris 1.11; Iris
     * 1.12 binds them itself), and does nothing unless such a mod is installed, which today is Voxy:
     * without this the pack's lighting pass would read Voxy's buffers as Luminary's lights.
     */
    public static void rebindIfShared() {
        if (!bound || !usable) return;
        if (sharedPoints == null) sharedPoints = net.luminary.util.Env.isModLoaded("voxy");
        if (!sharedPoints) return;
        SsboUploader.ensureBound();
        PostProcessUploader.ensureBound();
    }

    /** True while Iris 1.12 holds Luminary's buffers, so uploads go to it rather than to OpenGL. Never
     *  before 26.3. */
    static boolean irisHolds() {
//? if >=26.3 {
        /*return IrisHooks.modern();
*///?} else {
        return false;
//?}
    }

    /** Hands this frame's values for the buffer at {@code binding} to Iris 1.12. False, with nothing
     *  done, when Iris doesn't hold the buffers ({@link #irisHolds}). */
    static boolean irisUpload(int binding, ByteBuffer data) {
        if (!irisHolds()) return false;
//? if >=26.3 {
        /*IrisStorage.upload(binding, data);
*///?}
        return true;
    }

    /** Deals once with a pack in use that another build patched (see {@link #oldPatchInUse}), says once a
     *  session that light in shader packs is off and why, and once a launch that Luminary's lights need
     *  Iris and a shader pack. Client tick, on every version and both loaders. */
    public static void tick(Minecraft mc) {
        if (mc.player == null) return;
        if (!irisNoted) {
            // Asked again on each tick rather than queued, so a reason that turns up later in the session,
            // such as a call into Iris that fails to link, still reaches chat.
            String line = offLine();
            if (line != null) {
                irisNoted = true;
                say(mc, "Luminary: " + line);
            }
        }
        hintNoShaders(mc);
        OldPatch old = pendingOld.poll();
        if (old != null) oldPatchInUse(mc, old);
    }

    /**
     * Once a game launch, when the player is in a world that has Luminary lights and Iris isn't installed
     * or shaders are off, one short line says the lights need Iris and a shader pack Luminary patched. That
     * is a known limit: without a shader pack no Luminary light reaches the world. Nothing is said while
     * a shader pack is in use, patched or not, nor after {@link #offLine} has said why light in shader
     * packs is off. The condition has to hold for {@link #NO_SHADER_TICKS} ticks in a row first.
     */
    private static void hintNoShaders(Minecraft mc) {
        if (shadersHinted || irisNoted) return;
        boolean iris = net.luminary.util.Env.isModLoaded("iris");
        boolean noPack = !iris || !SpotlightShadowBaker.shadersActive();
        if (!noPack || mc.level == null || net.luminary.LuminaryModClient.getLights().isEmpty()) {
            noShaderTicks = 0;
            return;
        }
        if (++noShaderTicks < NO_SHADER_TICKS) return;
        shadersHinted = true;
        say(mc, "Luminary: this world's lights need Iris and a shader pack Luminary has patched. "
                + (iris ? "Shaders are off" : "Iris isn't installed") + ", so they don't show.");
    }

    /**
     * A pack in use that another Luminary build patched, found by {@link IrisPack#look}, once a player is
     * there. With the automatic repatch on (LuminaryConfig.autoRepatch) and a pack an older build
     * patched, it is patched again by itself from its download beside it, with no online check, and one
     * line says so, naming the pack and the download (see LuminaryPanePatcher.autoRepatch). In every other
     * case (a newer build's patch, the setting off, no download, a failed patch) one line offers
     * [Patch again], which runs {@code /luminarypack repatch} with its name. When the pack itself is why it
     * wasn't patched again, the line adds what the patcher says for it: for a download no patch fits, the
     * line ending "request it in the patcher." with no [Patch again], which would only fail the same way;
     * with its download missing, which download to put beside it. Each pack is dealt with once a session,
     * so a patch that fails is never tried again by itself.
     */
    private static void oldPatchInUse(Minecraft mc, OldPatch old) {
        if (old.newer() || !net.luminary.config.LuminaryConfig.autoRepatch()) {
            say(mc, oldPatchLine(old.name(), old.newer(), null, null, true));
            return;
        }
        net.luminary.ui.LuminaryPanePatcher.AutoRepatchRefusal refused = net.luminary.ui.LuminaryPanePatcher.autoRepatch(old.name(),
                new net.luminary.ui.LuminaryPanePatcher.AutoRepatchResult() {
                    @Override public void patched(String download, boolean reloaded) {
                        String line = "Luminary: the shader pack '" + old.name() + "' was patched by an older Luminary, "
                                + "so it was patched again from its download '" + download + "'"
                                + (reloaded ? " and shaders reloaded." : ". Reload shaders to use it.");
                        LuminaryMod.LOGGER.info(line);
                        say(Minecraft.getInstance(), line);
                    }

                    @Override public void failed(String why) {
                        LuminaryMod.LOGGER.warn("Luminary: {} was not patched again by itself: {}", old.name(), why);
                        say(Minecraft.getInstance(), oldPatchLine(old.name(), false, why, null, true));
                    }
                });
        if (refused != null) say(mc, oldPatchLine(old.name(), false, refused.why(), refused.hint(), refused.retry()));
    }

    /** The line for a pack in use that another build patched: what it is and, when it was tried and
     *  failed, why it wasn't patched again by itself and {@code hint}, the patcher's own line for it when
     *  there is one, then, with {@code retry}, [Patch again], which runs
     *  {@code /luminarypack repatch <name>}, with a hover text saying what that does. The command names
     *  the pack, so a button clicked after another pack was selected patches nothing rather than that
     *  other pack (see LuminaryPanePatcher.repatchInUse). */
    private static Component oldPatchLine(String name, boolean newer, String why, String hint, boolean retry) {
        String command = REPATCH_COMMAND + " " + com.mojang.brigadier.arguments.StringArgumentType.escapeIfRequired(name);
        String hover = "Patches '" + name + "' again from its download in your shaderpacks folder, "
                + (newer ? "replacing the newer Luminary's patch with this one's, "
                        : "with the patches this Luminary already has, ")
                + "then reloads shaders, while it is still the pack selected in your shader pack options. "
                + "Nothing is downloaded.";
        net.minecraft.network.chat.MutableComponent line = Component.literal("Luminary: the shader pack '" + name
                + "' was patched by " + (newer ? "a newer" : "an older") + " Luminary, so it shows no Luminary lights"
                + (why == null ? ". " : ", and it wasn't patched again by itself: " + why + ". ")
                + (hint == null ? "" : hint + (retry ? " " : "")));
        if (!retry) return line;
        line.append(net.luminary.ui.ClientActions.commandButton("[Patch again]", command, hover));
        line.append(Component.literal(" Click it, or type " + command + "."));
        return line;
    }

    /** Why light in shader packs is off this session, as one chat line without the "Luminary: " in front,
     *  or null while it isn't. The graphics backend comes first (26.2 and later), then an Iris that none of
     *  Luminary's hooks fit or that failed to link. */
    private static String offLine() {
//? if >=26.2 {
        /*String backend = net.luminary.compat.Backend.offLine();
        if (backend != null) return backend;
*///?}
        return IrisHooks.unsupported() ? IrisHooks.chatLine() : null;
    }

    private static void say(Minecraft mc, String line) {
        say(mc, Component.literal(line));
    }

    /** One line in the player's own chat. Does nothing with no player, as after leaving the world while
     *  a patch was written. */
    private static void say(Minecraft mc, Component line) {
        if (mc.player == null) return;
//? if <26.1 {
        mc.player.displayClientMessage(line, false);
//?} else {
        /*mc.player.sendSystemMessage(line);
*///?}
    }

    /** What the pack in use reads of Luminary's; NONE with no pack in use, and UNREADABLE when Iris
     *  can't say which one is, or when none of Luminary's hooks fit the installed Iris: the pack is given
     *  empty buffers either way. The classes asked are Iris's own rather than its API, so a future Iris
     *  may have moved them. */
    private static ShaderPackPatcher.PackGlsl packGlsl() {
        if (!SpotlightShadowBaker.shadersActive()) return ShaderPackPatcher.PackGlsl.NONE;
        if (irisGone || !IrisHooks.active()) return ShaderPackPatcher.PackGlsl.UNREADABLE;
        try {
            return IrisPack.glsl();
        } catch (LinkageError | RuntimeException e) {
            irisGone = e instanceof LinkageError;   // what isn't there now won't turn up this session
            if (irisGone) {
                IrisHooks.linkFailed("Iris.getCurrentPack, getCurrentPackName or getShaderpacksDirectory", e);
                return ShaderPackPatcher.PackGlsl.UNREADABLE;
            }
            if (!irisWarned) {
                irisWarned = true;
                LuminaryMod.LOGGER.warn("Luminary: Iris couldn't say which shader pack is in use, so Luminary's lights "
                        + "stay off in shader packs.", e);
            }
            return ShaderPackPatcher.PackGlsl.UNREADABLE;
        }
    }

    /** Says in the log that a pack another Luminary patched shows no lights, and, the first time this
     *  session for that pack, has {@link #tick} deal with it once a player is there. */
    private static void noteOldPatch(String name, boolean newer) {
        LuminaryMod.LOGGER.warn("Luminary: the shader pack '{}' was patched by {} Luminary, so it shows no Luminary lights.",
                name, newer ? "a newer" : "an older");
        if (told.add(name)) pendingOld.add(new OldPatch(name, newer));
    }

    /** The part that names Iris classes. Only reached once Iris is known to be there with a pack in
     *  use, so an install without Iris never loads it. */
    private static final class IrisPack {

        static ShaderPackPatcher.PackGlsl glsl() {
            Object pack = net.irisshaders.iris.Iris.getCurrentPack().orElse(null);
            if (pack == null) return ShaderPackPatcher.PackGlsl.NONE;
            if (pack != seenPack.get()) {
                seenPack = new WeakReference<>(pack);
                seenGlsl = ShaderPackPatcher.PackGlsl.UNREADABLE;   // kept for this pack if looking fails
                seenGlsl = look();
            }
            return seenGlsl;
        }

        private static ShaderPackPatcher.PackGlsl look() {
            String name = net.irisshaders.iris.Iris.getCurrentPackName();
            if (name == null || name.isEmpty()) return ShaderPackPatcher.PackGlsl.NONE;
            Path file = net.irisshaders.iris.Iris.getShaderpacksDirectory().resolve(name);
            ShaderPackPatcher.PackGlsl found = ShaderPackPatcher.inspect(file);
            // Iris has it loaded, but nothing says where it reads Luminary's buffers, so the lights stay off and
            // it only gets empty ones (see OldPatchBuffers).
            if (found.bindings() == ShaderPackPatcher.Bindings.UNREADABLE) {
                LuminaryMod.LOGGER.warn("Luminary: couldn't look inside the shader pack '{}', so it shows no Luminary lights.", name);
            }
            if (found.bindings() == ShaderPackPatcher.Bindings.OLD) noteOldPatch(name, found.newer());
            return found;
        }
    }
}
