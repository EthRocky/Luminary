package net.luminary.compat;

//? if >=26.3 {

/*import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.sdl.SDLMouse;

/^*
 * Stands in for LWJGL's GLFW class on 26.3 and later, on both loaders.
 *
 * <p>Minecraft 26.3 replaced GLFW with SDL3. The shared source still names GLFW, so on 26.3 a build rule
 * points those names here (see stonecutter.gradle.kts). The values are the game's own, not GLFW's:
 * keys are SDL scancodes and the mouse and modifier numbers changed, and this is what KeyEvent,
 * KeyMapping and InputConstants use on 26.3. Only what Luminary uses is covered. The two state methods
 * ignore the window they are given and are called on the render thread.
 ^/
public final class GLFW {
    public static final int GLFW_RELEASE = InputConstants.RELEASE;
    public static final int GLFW_PRESS = InputConstants.PRESS;
    public static final int GLFW_REPEAT = InputConstants.REPEAT;

    public static final int GLFW_MOUSE_BUTTON_LEFT = InputConstants.MOUSE_BUTTON_LEFT;
    public static final int GLFW_MOUSE_BUTTON_RIGHT = InputConstants.MOUSE_BUTTON_RIGHT;
    public static final int GLFW_MOUSE_BUTTON_MIDDLE = InputConstants.MOUSE_BUTTON_MIDDLE;

    public static final int GLFW_MOD_CONTROL = InputConstants.MOD_CONTROL;
    public static final int GLFW_MOD_ALT = InputConstants.MOD_ALT;

    public static final int GLFW_KEY_UNKNOWN = 0;
    public static final int GLFW_KEY_ESCAPE = InputConstants.KEY_ESCAPE;
    public static final int GLFW_KEY_F3 = InputConstants.KEY_F3;
    public static final int GLFW_KEY_G = InputConstants.KEY_G;
    public static final int GLFW_KEY_H = InputConstants.KEY_H;
    public static final int GLFW_KEY_I = InputConstants.KEY_I;
    public static final int GLFW_KEY_J = InputConstants.KEY_J;
    public static final int GLFW_KEY_M = InputConstants.KEY_M;
    public static final int GLFW_KEY_N = InputConstants.KEY_N;
    public static final int GLFW_KEY_U = InputConstants.KEY_U;
    public static final int GLFW_KEY_V = InputConstants.KEY_V;
    public static final int GLFW_KEY_Y = InputConstants.KEY_Y;
    public static final int GLFW_KEY_Z = InputConstants.KEY_Z;
    public static final int GLFW_KEY_LEFT_CONTROL = InputConstants.KEY_LCONTROL;
    public static final int GLFW_KEY_RIGHT_CONTROL = InputConstants.KEY_RCONTROL;
    public static final int GLFW_KEY_LEFT_ALT = InputConstants.KEY_LALT;
    public static final int GLFW_KEY_RIGHT_ALT = InputConstants.KEY_RALT;

    private GLFW() {
    }

    public static int glfwGetKey(long window, int key) {
        return InputConstants.isKeyDown(key) ? GLFW_PRESS : GLFW_RELEASE;
    }

    // SDL_GetMouseState returns one bit per button: button n is bit n - 1.
    public static int glfwGetMouseButton(long window, int button) {
        int held = SDLMouse.nSDL_GetMouseState(0L, 0L);
        return (held & (1 << (button - 1))) != 0 ? GLFW_PRESS : GLFW_RELEASE;
    }
}
*///?}
