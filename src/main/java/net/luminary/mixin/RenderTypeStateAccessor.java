package net.luminary.mixin;

import org.spongepowered.asm.mixin.Mixin;
//? if >=1.21.5 && <1.21.9 {

/*import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.gen.Accessor;
*///?}

/**
 * First of three small accessors the 1.21.5 - 1.21.8 entity shadow capture uses to find which
 * texture a render type draws with. On those versions entities draw straight into vertex buffers
 * picked by render type, and the texture lives in private fields: render type, then its state,
 * then the texture shard. See EntityShadowRenderer. Both loaders; called on the render thread.
 *
 * <p>Every other version has no use for it, so there it is an empty interface on a class that
 * always exists. That keeps the mixin list the same on every version.
 */
//? if >=1.21.5 && <1.21.9 {
/*@Mixin(targets = "net.minecraft.client.renderer.RenderType$CompositeRenderType")
public interface RenderTypeStateAccessor {
    @Accessor("state")
    RenderType.CompositeState luminary$state();
}
*///?} else {
@Mixin(net.minecraft.client.Minecraft.class)
public interface RenderTypeStateAccessor {
}
//?}
