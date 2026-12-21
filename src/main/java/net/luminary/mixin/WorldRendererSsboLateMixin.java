package net.luminary.mixin;

import net.luminary.render.ShaderBuffers;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Puts Luminary's buffers on their binding points again once Iris has had its turn at the start of the
 * world render. Iris can build a pipeline right there, when the dimension is new or Distant Horizons
 * made it reload, and building one clears binding points 0 to 15 for a pack with no buffers of its own.
 * <p>
 * Callbacks at one HEAD run in order of priority, lowest first: WorldRendererSsboMixin at 500, Iris at
 * the default 1000, this one at 1500. Iris doesn't draw its shadow pass or run the light volume
 * compute that reads the buffers until later in the frame.
 * <p>
 * Runs on the render thread, on every version and both loaders. On 26.2 and 26.3 a build rule in
 * stonecutter.gradle.kts makes it do nothing on Vulkan.
 */
@Mixin(value = LevelRenderer.class, priority = 1500)
public class WorldRendererSsboLateMixin {

    @Inject(
//? if <26.2 {
        method = "renderLevel",
//?} else {

        /*method = "render",
*///?}
        at = @At("HEAD")
    )
    private void luminary$rebindAfterIris(CallbackInfo ci) {
        ShaderBuffers.prepare();
    }
}
