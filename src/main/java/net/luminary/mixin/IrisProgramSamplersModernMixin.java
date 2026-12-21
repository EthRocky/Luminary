package net.luminary.mixin;

//? if >=26.3 {

/*import net.irisshaders.iris.samplers.ProgramSamplers;
import net.luminary.render.IrisTextures;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/^*
 * Offers Luminary's shadow, glass and projector textures to every program Iris 1.12 builds for a shader
 * pack. The Iris 1.12 counterpart of {@link IrisProgramSamplersMixin}, 26.3 only:
 * build.fabric.gradle.kts and build.neoforge.gradle.kts add it to luminary-iris.mixins.json on that
 * node, and net.luminary.compat.IrisMixinGate applies it only when the installed Iris has every class
 * and member the Iris 1.12 hooks use.
 *
 * <p>Iris 1.12 registers each program's samplers on a ProgramSamplers and closes it with finish(), which
 * stops the pack building when a sampler the program declares has nothing behind it. This hook at the
 * head of finish() covers every program; one whose GLSL doesn't declare these samplers gets no unit. The
 * textures themselves are in {@link IrisTextures}. On Vulkan they are blank stand-ins, so a patched pack
 * still builds there and draws without Luminary's lights.
 ^/
@Mixin(value = ProgramSamplers.class, remap = false)
public class IrisProgramSamplersModernMixin {

    @Inject(method = "finish", at = @At("HEAD"))
    private void luminary$addLightTextures(CallbackInfo ci) {
        IrisTextures.offer((ProgramSamplers) (Object) this);
    }
}
*///?}
