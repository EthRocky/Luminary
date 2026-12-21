package net.luminary.mixin;

//? if neoforge && >=26.2 && <26.3 {

/*import com.mojang.blaze3d.systems.GpuBackend;
import com.mojang.blaze3d.vulkan.VulkanBackend;
import java.util.Arrays;
import net.minecraft.client.PreferredGraphicsApi;
import net.neoforged.fml.loading.EarlyLoadingScreenController;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/^*
 * Starts the game on OpenGL when NeoForge's loading screen would stop Vulkan from working. NeoForge 26.2
 * only: build.neoforge.gradle.kts adds it to luminary.mixins.json on that node alone. Runs once at
 * launch, on the render thread, before the game has its window.
 *
 * <p>FML 11's loading screen opens an OpenGL window, and NeoForge's Window.createGlfwWindow takes that
 * window over instead of opening one with the backend's hints. The Vulkan device still comes up, but
 * glfwCreateWindowSurface refuses a window with an OpenGL context (GLFW error 65540). The error reaches
 * Window.bootCrash, which opens a message box before anything is logged, and the game sits on the
 * loading screen until someone finds the box, often hidden behind the splash. The loading screen keeps
 * drawing to that window with OpenGL after the hand-over, so Vulkan cannot work while it is on.
 *
 * <p>When the loading screen is up and Vulkan is first in line, this leaves Vulkan out and says why in the
 * log. Default and OpenGL already put OpenGL first and are left alone. NeoForge 26.3 closes its window
 * and lets the game open its own, so it does not need this. It logs through its own logger so the
 * mixin has no hold on the rest of the mod.
 *
 * <p>The player's setting is left as it is. Iris reads it from options.txt before the game starts and
 * keeps its shaders off for the session when it says Vulkan, so the warning says how to put it right.
 * The same goes to chat once a player is in a world, while Iris is installed: this sets the system
 * property luminary.backend.vulkanFallback, which net.luminary.compat.Backend reads. A property rather
 * than a field, so the mixin still names no other Luminary class.
 ^/
@Mixin(PreferredGraphicsApi.class)
public class EarlyWindowBackendMixin {
    @Inject(method = "getBackendsToTry", at = @At("RETURN"), cancellable = true)
    private void luminary$skipVulkanUnderEarlyWindow(CallbackInfoReturnable<GpuBackend[]> cir) {
        GpuBackend[] backends = cir.getReturnValue();
        if (EarlyLoadingScreenController.current() == null || backends.length == 0 || !(backends[0] instanceof VulkanBackend)) return;

        GpuBackend[] kept = new GpuBackend[backends.length];
        int count = 0;
        for (GpuBackend backend : backends) {
            if (!(backend instanceof VulkanBackend)) kept[count++] = backend;
        }
        if (count == 0) return;

        LoggerFactory.getLogger("luminary").warn("Luminary: Graphics API is set to Vulkan, but on NeoForge 26.2 the loading screen hands the game an OpenGL window that Vulkan cannot draw to, so the game is starting on OpenGL instead. Set Graphics API to Default in the video settings and restart. Until then Iris, which reads that setting at launch, keeps shaders off, and Luminary's lights need them.");
        System.setProperty("luminary.backend.vulkanFallback", "true");
        cir.setReturnValue(Arrays.copyOf(kept, count));
    }
}
*///?}
