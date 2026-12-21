package net.luminary.mixin;

import net.minecraft.client.renderer.debug.DebugRenderer;
import org.spongepowered.asm.mixin.Mixin;
//? if >=26.1 {

/*import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
*///?}

/**
 * 26.x routes Luminary's in-world line drawing (wireframes + gizmo handles) through the
 * vanilla Gizmos collector, which is only armed while the debug renderer emits. This
 * mixin is registered on every version but carries no injector below 26.1, where the
 * fabric world-render events still provide the draw hook.
 */
@Mixin(DebugRenderer.class)
public class DebugGizmosMixin {

//? if >=26.1 {

    /*@Inject(method = "emitGizmos", at = @At("HEAD"))
    private void luminary$emitGizmos(Frustum frustum, double camX, double camY, double camZ,
                                     float partialTick, CallbackInfo ci) {
        net.luminary.render.WireframeRenderer.emitGizmos(camX, camY, camZ);
        net.luminary.render.LuminaryGizmo.emitGizmos(camX, camY, camZ);
    }
*///?}
}
