package net.luminary.mixin;

//? if <26.4 {

import net.irisshaders.iris.gl.program.ProgramSamplers;
import net.luminary.render.ShaderBuffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Puts Luminary's light and grading buffers back at their binding points each time Iris starts one of
 * the pack's programs, when a mod that binds buffers of its own there is installed (see
 * {@link ShaderBuffers#rebindIfShared}). Iris updates a program's samplers every time it starts using
 * the program, for gbuffers, deferred, composite and compute passes alike, so this covers each of them.
 * Iris up to 1.11 only; Iris 1.12 binds the buffers itself.
 */
@Mixin(value = ProgramSamplers.class, remap = false)
public class IrisSamplersUpdateMixin {

    @Inject(method = "update", at = @At("HEAD"))
    private void luminary$rebindBuffers(CallbackInfo ci) {
        ShaderBuffers.rebindIfShared();
    }
}
//?}
