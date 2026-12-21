package net.luminary.mixin;

import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
//? if >=26.1 {

/*import net.luminary.render.AlwaysOnTopDepthGuard;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
*///?}

/**
 * Brackets vanilla's always-on-top gizmo pass on 26.x so a running shader pack keeps its depth
 * buffer. The reason is written up on AlwaysOnTopDepthGuard. Each 26.x release moved that pass,
 * so there is one pair of hooks per release. The lambda names were checked against both the
 * Fabric and the NeoForge game jars for each one.
 *
 * <p>Registered on every version, but it carries no injectors below 26.1, where wireframes don't go
 * through the gizmo collector. The injectors are optional (require 0): if a later loader build
 * renames a lambda, the hook quietly does nothing and the game still starts.
 */
@Mixin(LevelRenderer.class)
public class AlwaysOnTopDepthMixin {

//? if >=26.1 && <26.2 {

    /*// 26.1.2: the clear and the draw both sit in the late debug pass.
    @Inject(method = "lambda$addLateDebugPass$0", require = 0,
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/systems/CommandEncoder;clearDepthTexture(Lcom/mojang/blaze3d/textures/GpuTexture;D)V"))
    private void luminary$keepDepth(CallbackInfo ci) {
        // Vanilla clears exactly this texture on the next line.
        AlwaysOnTopDepthGuard.save(net.minecraft.client.Minecraft.getInstance().getMainRenderTarget().getDepthTexture());
    }

    @Inject(method = "lambda$addLateDebugPass$0", require = 0, at = @At("TAIL"))
    private void luminary$giveDepthBack(CallbackInfo ci) {
        AlwaysOnTopDepthGuard.restore();
    }
*///?} else if >=26.2 && <26.3 {

    /*// 26.2: the pass has a lambda of its own. Its second argument is the main target handle that
    // vanilla clears, so we copy from that rather than guess.
    @Inject(method = "lambda$addAlwaysOnTopPass$0", require = 0,
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/systems/CommandEncoder;clearDepthTexture(Lcom/mojang/blaze3d/textures/GpuTexture;D)V"))
    private void luminary$keepDepth(com.mojang.blaze3d.buffers.GpuBufferSlice fog,
                                    com.mojang.blaze3d.resource.ResourceHandle<com.mojang.blaze3d.pipeline.RenderTarget> mainTarget,
                                    net.minecraft.client.renderer.feature.FeatureRenderDispatcher.PreparedFrame frame,
                                    CallbackInfo ci) {
        AlwaysOnTopDepthGuard.save(mainTarget.get().getDepthTexture());
    }

    @Inject(method = "lambda$addAlwaysOnTopPass$0", require = 0, at = @At("TAIL"))
    private void luminary$giveDepthBack(CallbackInfo ci) {
        AlwaysOnTopDepthGuard.restore();
    }
*///?} else if >=26.3 {

    /*// 26.3: a named method inside the main pass. With no post effect it clears the main depth as it
    // opens its render pass; with one it draws into a side buffer and then merges that into the main
    // depth. Restoring after either leaves the pack's depth exactly as the translucent pass left it.
    @Inject(method = "executeAlwaysOnTop", require = 0, at = @At("HEAD"))
    private void luminary$keepDepth(net.minecraft.client.renderer.feature.FeatureRenderDispatcher.PreparedFrame frame,
                                    com.mojang.blaze3d.pipeline.RenderTarget mainTarget,
                                    boolean consistentDepthRequired, CallbackInfo ci) {
        AlwaysOnTopDepthGuard.save(mainTarget.getDepthTexture());
    }

    @Inject(method = "executeAlwaysOnTop", require = 0, at = @At("RETURN"))
    private void luminary$giveDepthBack(CallbackInfo ci) {
        AlwaysOnTopDepthGuard.restore();
    }
*///?}
}
