package net.luminary.mixin;

//? if >=26.3 {

/*import net.irisshaders.iris.gl.buffer.ShaderStorageBuffer;
import net.irisshaders.iris.gl.buffer.ShaderStorageBufferHolder;
import net.irisshaders.iris.samplers.PackSamplers;
import net.luminary.render.IrisStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/^*
 * Hands Iris 1.12 Luminary's shader storage buffers. 26.3 only, added and applied as
 * {@link IrisProgramSamplersModernMixin} is. Iris before 1.12 reads the buffers where Luminary binds
 * them, so it has no counterpart.
 *
 * <p>Iris 1.12 asks PackSamplers.getStorageBuffer(binding) for the buffer behind every storage block in
 * a program, when it builds the program and, on OpenGL, every time it binds it, and stops the pack
 * building when the pack declares no buffer there. For Luminary's points this returns the buffer in
 * {@link IrisStorage} instead, unless the pack has a buffer of its own at that point, which it keeps.
 * Whether it has one is asked once per point for each pack. On Vulkan, Iris puts what it gets into a
 * descriptor heap once per pack and finds it again by identity, so the same buffers are handed over and
 * IrisStorage never changes them there.
 ^/
@Mixin(value = PackSamplers.class, remap = false)
public abstract class IrisPackSamplersModernMixin {

    @Shadow
    @Final
    private ShaderStorageBufferHolder storageBuffers;

    /^* Bits by IrisStorage slot: the points asked about, and those where the pack has a buffer. ^/
    @Unique
    private int luminary$asked;
    @Unique
    private int luminary$packHas;

    @Inject(method = "getStorageBuffer", at = @At("HEAD"), cancellable = true)
    private void luminary$offerBuffer(int binding, CallbackInfoReturnable<ShaderStorageBuffer> cir) {
        int slot = IrisStorage.slot(binding);
        if (slot < 0 || luminary$packHas(binding, slot)) return;
        ShaderStorageBuffer own = IrisStorage.buffer(binding);
        if (own != null) cir.setReturnValue(own);
    }

    @Unique
    private boolean luminary$packHas(int binding, int slot) {
        int bit = 1 << slot;
        if ((luminary$asked & bit) == 0) {
            luminary$asked |= bit;
            if (storageBuffers != null) {
                try {
                    storageBuffers.getBuffer(binding);
                    luminary$packHas |= bit;
                } catch (IllegalArgumentException e) {
                    // The pack declares no buffer at this point.
                } catch (RuntimeException e) {
                    // Closed: Iris's own call says so in its own words.
                    luminary$packHas |= bit;
                }
            }
        }
        return (luminary$packHas & bit) != 0;
    }
}
*///?}
