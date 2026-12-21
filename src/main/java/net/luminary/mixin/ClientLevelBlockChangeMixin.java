package net.luminary.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells the lights' block scans when the world near them changes: a block changed on this client,
 * whether the server sent it or the player placed it, or a chunk arrived. Each scan in reach of a change
 * that can alter it is redone soon after, even with the game clock frozen, so a block placed or removed
 * after a light was made shows in its shadow or glass tint, and a scan made while the world was still
 * arriving takes in chunks that arrive later. See {@link net.luminary.render.shadow.BlockShadowRenderer}.
 */
@Mixin(ClientLevel.class)
public class ClientLevelBlockChangeMixin {

    @Inject(method = "sendBlockUpdated", at = @At("HEAD"))
    private void luminary$blockChanged(BlockPos pos, BlockState before, BlockState after, int flags, CallbackInfo ci) {
        net.luminary.render.shadow.BlockShadowRenderer.onBlockChanged((ClientLevel) (Object) this, pos, before, after);
    }

    @Inject(method = "onChunkLoaded", at = @At("TAIL"))
    private void luminary$chunkLoaded(ChunkPos pos, CallbackInfo ci) {
        net.luminary.render.shadow.BlockShadowRenderer.onChunkLoaded((ClientLevel) (Object) this, pos);
    }
}
