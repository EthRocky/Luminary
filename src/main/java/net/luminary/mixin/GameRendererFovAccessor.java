package net.luminary.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * The effective render FOV, which is private. The base FOV option is not enough: Dynamic FOV is
 * on by default, so sprinting, speed effects, using a bow and being underwater all shift it,
 * and a gizmo ray built from the wrong FOV drifts further off the further the cursor sits from
 * the screen centre. (1.21.1: getFov returns double.)
 */
@Mixin(GameRenderer.class)
public interface GameRendererFovAccessor {

    // View bobbing is multiplied into the projection inside the game's world render. The lens flare
    // needs the same matrix to sit on its light while walking.
//? if <26.1 {
    @Invoker("bobHurt")
    void luminary$bobHurt(com.mojang.blaze3d.vertex.PoseStack pose, float tickDelta);
    @Invoker("bobView")
    void luminary$bobView(com.mojang.blaze3d.vertex.PoseStack pose, float tickDelta);
//?} else {
    /*@Invoker("bobHurt")
    void luminary$bobHurt(net.minecraft.client.renderer.state.level.CameraRenderState camera, com.mojang.blaze3d.vertex.PoseStack pose);
    @Invoker("bobView")
    void luminary$bobView(net.minecraft.client.renderer.state.level.CameraRenderState camera, com.mojang.blaze3d.vertex.PoseStack pose);
*///?}

    // 26.x removed getFov from GameRenderer entirely (FOV state moved into private
    // Camera fields), so the gizmo's pointer ray falls back to the base FOV option there.
//? if <1.21.2 {
    @Invoker("getFov")
    double luminary$getFov(Camera camera, float tickDelta, boolean changingFov);
//?} else if <26.1 {
    /*@Invoker("getFov")
    float luminary$getFov(Camera camera, float tickDelta, boolean changingFov);
*///?}
}
