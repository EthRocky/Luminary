package net.luminary.mixin;

import org.spongepowered.asm.mixin.Mixin;
//? if >=1.21.5 && <1.21.9 {

/*import java.util.Optional;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.gen.Invoker;
*///?}

/**
 * Last of the three 1.21.5 - 1.21.8 render type texture accessors: asks a texture shard for the
 * texture it binds. The method is protected and each kind of shard overrides it, so calling it
 * through the base class still gives the right answer. See RenderTypeStateAccessor. An empty
 * interface on every other version. Both loaders; called on the render thread.
 */
//? if >=1.21.5 && <1.21.9 {
/*@Mixin(RenderStateShard.EmptyTextureStateShard.class)
public interface TextureShardInvoker {
    @Invoker("cutoutTexture")
    Optional<ResourceLocation> luminary$cutoutTexture();
}
*///?} else {
@Mixin(net.minecraft.client.Minecraft.class)
public interface TextureShardInvoker {
}
//?}
