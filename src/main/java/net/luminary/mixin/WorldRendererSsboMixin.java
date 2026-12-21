package net.luminary.mixin;

import net.luminary.render.ShaderBuffers;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Puts Luminary's buffers on their binding points at the start of every world render, while the
 * shader pack in use reads them (see ShaderBuffers), and starts Luminary's own frame work where
 * Fabric's events don't exist.
 *
 * Priority 500 is below Iris's default 1000, so this runs before Iris's callback at the same HEAD and
 * the shadow bake is done before Iris starts its frame. WorldRendererSsboLateMixin puts the buffers
 * back after it, as Iris can clear the binding points there.
 *
 * The handler deliberately declares only the CallbackInfo (Mixin's short-form callback):
 * renderLevel's parameter list changed in nearly every Minecraft release, and nothing here
 * reads them, so the short form applies cleanly to all of them.
 */
@Mixin(value = LevelRenderer.class, priority = 500)
public class WorldRendererSsboMixin {

    @Inject(
//? if <26.2 {
        method = "renderLevel",
//?} else {

        /*method = "render",
*///?}
        at = @At("HEAD")
    )
    private void luminary$rebindSsbo(CallbackInfo ci) {
//? if neoforge || >=26.1 {

        /*// Wherever the fabric world-render events don't exist (NeoForge on every
        // version, fabric 26.x), everything Fabric's START event drives elsewhere (light
        // tracking, SSBO upload, shadow bake) fires from here.
        net.luminary.render.FrameHooks.fireStart();
*///?}
        ShaderBuffers.prepare();
    }
}
