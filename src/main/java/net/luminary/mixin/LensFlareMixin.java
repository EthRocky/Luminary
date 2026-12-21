package net.luminary.mixin;

import net.luminary.render.LensFlare;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The lens flare's hook. The HUD's entry point still runs with the HUD hidden (F1), on both loaders. The
 * loaders' own HUD callbacks are not used: on Fabric 26.x they stop with F1 on. What this draws lands
 * after the world and the shader pack's last pass, and underneath the rest of the HUD. Runs on the render
 * thread, on every version.
 */
//? if >=26.2 {
/*@Mixin(net.minecraft.client.gui.Hud.class)
*///?} else {
@Mixin(net.minecraft.client.gui.Gui.class)
//?}
public class LensFlareMixin {

    @Inject(
//? if <26.1 {
        method = "render",
//?} else {
        /*method = "extractRenderState",
*///?}
        at = @At("HEAD")
    )
    private void luminary$lensFlare(GuiGraphics ctx, DeltaTracker delta, CallbackInfo ci) {
        LensFlare.draw(ctx, delta);
    }
}
