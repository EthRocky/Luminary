package net.luminary.mixin;

//? if <26.4 {

import net.irisshaders.iris.gl.IrisRenderSystem;
import net.irisshaders.iris.gl.sampler.SamplerBinding;
import net.luminary.render.shadow.PointShadowMap;
import net.luminary.render.shadow.SpotShadowMap;
import org.lwjgl.opengl.GL30;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.IntSupplier;

/**
 * Puts Luminary's array textures on the texture units Iris gives them.
 *
 * <p>The spot and point shadow maps and their glass depth and glass colour maps are all
 * GL_TEXTURE_2D_ARRAY textures, but Iris has no texture type for arrays, so
 * {@link IrisProgramSamplersMixin} registers them as TEXTURE_2D. Left alone, Iris would bind them to
 * the GL_TEXTURE_2D target, which an array texture can't be bound to. For those texture ids this does
 * the bind itself, on the unit Iris picked but to the GL_TEXTURE_2D_ARRAY target, and cancels Iris's.
 */
@Mixin(value = SamplerBinding.class, remap = false)
public abstract class IrisSamplerBindingCubeMixin {

    @Shadow
    @Final
    private int textureUnit;

    @Shadow
    @Final
    private IntSupplier texture;

    @Inject(method = "updateSampler", at = @At("HEAD"), cancellable = true)
    private void luminary$bindArrayTexture(CallbackInfo ci) {
        int textureId = this.texture.getAsInt();
        if (!luminary$isArrayTexture(textureId)) return;
        // Iris's bind also sets the unit's sampler object. Skipping it would leave whichever sampler
        // object the unit had last, and its filtering would override the texture's own. Unbinding it
        // through Iris rather than GL keeps Iris's record of each unit's sampler object correct.
        IrisRenderSystem.bindSamplerToUnit(this.textureUnit, 0);
        IrisRenderSystem.bindTextureToUnit(GL30.GL_TEXTURE_2D_ARRAY, this.textureUnit, textureId);
        ci.cancel();
    }

    /**
     * Whether the id belongs to one of the six array textures. A shadow map reports 0 until its
     * textures exist, so 0 never counts.
     */
    @Unique
    private static boolean luminary$isArrayTexture(int textureId) {
        if (textureId == 0) return false;
        return textureId == SpotShadowMap.getGlTextureId()
                || textureId == SpotShadowMap.getTransDepthGlId()
                || textureId == SpotShadowMap.getTransColorGlId()
                || textureId == PointShadowMap.getGlTextureId()
                || textureId == PointShadowMap.getTransDepthGlId()
                || textureId == PointShadowMap.getTransColorGlId();
    }
}
//?}
