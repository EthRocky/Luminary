package net.luminary.mixin;

//? if >=26.3 {

/*import net.irisshaders.iris.opengl.GlShaderBindings;
import net.luminary.render.IrisTextures;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/^*
 * Puts Luminary's array textures on the texture units Iris 1.12 gives them. The Iris 1.12 counterpart
 * of {@link IrisSamplerBindingCubeMixin}, 26.3 only, added and applied as
 * {@link IrisProgramSamplersModernMixin} is.
 *
 * <p>The spot and point shadow maps and their glass depth and glass colour maps are GL_TEXTURE_2D_ARRAY
 * textures, but Iris has no texture type for arrays, so they are offered as TEXTURE_2D. Iris 1.12 makes
 * every sampler bind through GlShaderBindings.bindTexture(target, id) once the unit is active, and an
 * array texture can't be bound to GL_TEXTURE_2D. For those ids this does the bind itself, to the
 * GL_TEXTURE_2D_ARRAY target of the active unit, and cancels Iris's. Iris still sets the unit's sampler
 * object afterwards, with the same filtering and clamping the texture has.
 ^/
@Mixin(value = GlShaderBindings.class, remap = false)
public abstract class IrisShaderBindingsModernMixin {

    @Inject(method = "bindTexture", at = @At("HEAD"), cancellable = true)
    private static void luminary$bindArrayTexture(int target, int id, CallbackInfo ci) {
        if (target != GL11.GL_TEXTURE_2D || !IrisTextures.isArrayTexture(id)) return;
        GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, id);
        ci.cancel();
    }
}
*///?}
