package net.luminary.mixin;

import org.spongepowered.asm.mixin.Mixin;
//? if >=1.21.5 && <1.21.9 {

/*import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.gen.Accessor;
*///?}

/**
 * Second of the three 1.21.5 - 1.21.8 render type texture accessors: the texture shard held by a
 * render type's state. See RenderTypeStateAccessor. An empty interface on every other version. Both
 * loaders; called on the render thread.
 */
//? if >=1.21.5 && <1.21.9 {
/*@Mixin(RenderType.CompositeState.class)
public interface CompositeStateTextureAccessor {
    @Accessor("textureState")
    RenderStateShard.EmptyTextureStateShard luminary$textureState();
}
*///?} else {
@Mixin(net.minecraft.client.Minecraft.class)
public interface CompositeStateTextureAccessor {
}
//?}
