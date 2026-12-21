package net.luminary.compat;

//? if >=26.2 {

/*import com.mojang.blaze3d.systems.RenderSystem;
import net.luminary.LuminaryMod;

/^*
 * Says whether the game is running on OpenGL, and what to tell the player when the graphics backend
 * keeps Luminary's light off. Exists on 26.2 and later, on both loaders.
 *
 * <p>26.2 and later can run on Vulkan if the player picks it in the video settings. Luminary's light
 * upload, shadows and gobos are raw OpenGL, and a GL call with no GL context aborts the JVM, so they
 * stay off there. Iris before 1.12 has no shaders on Vulkan. Iris 1.12 (26.3) does, and a pack Luminary
 * patched gets blank stand-ins for Luminary's textures and buffers there, so it builds and draws as the
 * plain pack does, without Luminary's lights. Commands, the editor and wireframes keep working.
 *
 * <p>Build rules in stonecutter.gradle.kts put most of the checks into the shared source. The game's
 * graphics device must exist before the first call. Called on the render thread.
 ^/
public final class Backend {
    /^* Set to "true" by EarlyWindowBackendMixin when NeoForge 26.2 started the game on OpenGL although
     *  Graphics API says Vulkan. A system property, as that mixin names no other Luminary class. ^/
    public static final String VULKAN_FALLBACK = "luminary.backend.vulkanFallback";

    private static Boolean openGl;
    /^* The backend's name as the game reports it, such as OpenGL or Vulkan. Read with openGl. ^/
    private static String name;

    private Backend() {
    }

    public static boolean isOpenGl() {
        if (openGl == null) {
            name = RenderSystem.getDevice().getDeviceInfo().backendName();
            openGl = "OpenGL".equals(name);
            if (!openGl) {
                LuminaryMod.LOGGER.warn("Luminary: the game is running on {}. Luminary's shader-pack lighting needs OpenGL, so its lights and shadows are off. Set Graphics API to Default in the video settings and restart to turn them on.", name);
            }
        }
        return openGl;
    }

    /^*
     * The line the player sees once in chat when the graphics backend keeps Luminary's light off this
     * session, without the "Luminary: " in front, or null when it doesn't. Off OpenGL that is always so.
     * On NeoForge 26.2 with Vulkan picked the game runs on OpenGL instead (EarlyWindowBackendMixin), but
     * Iris has read the setting already and keeps shaders off, so that has a line of its own while Iris
     * is installed. Without Iris there are no shaders to lose. Called from the client tick once a player
     * is in a world, when the game's graphics device exists.
     ^/
    public static String offLine() {
        if (!isOpenGl()) {
            return "Luminary's shader-pack lighting needs OpenGL, so its lights are off while the game runs on "
                    + name + ". Set Graphics API to Default in the video settings and restart to turn them on.";
        }
        if (Boolean.getBoolean(VULKAN_FALLBACK) && IrisHooks.state() != IrisHooks.State.ABSENT) {
            return "Graphics API is set to Vulkan, which NeoForge 26.2 can't start, so the game runs on OpenGL "
                    + "and Iris keeps shaders off. Set Graphics API to Default in the video settings and restart.";
        }
        return null;
    }
}
*///?}
