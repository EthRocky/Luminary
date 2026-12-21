package net.luminary.mixin;

//? if neoforge && <1.21.4 {

/*import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/^*
 * Runs a client command clicked in chat on the client, as typing it does. NeoForge 1.21, 1.21.2 and 1.21.3
 * only: build.neoforge.gradle.kts adds it to luminary.mixins.json on those nodes alone.
 *
 * <p>Those NeoForge builds hand typed commands to their client command dispatcher, but not a chat click,
 * which the game sends through sendUnsignedCommand. A [Patch] or [Patch again] button for
 * /luminarypack, which only exists on the client, then goes to the server, which answers "Unknown or
 * incomplete command". NeoForge 1.21.1 and 1.21.4 on dispatch the click themselves. This runs first, so
 * a NeoForge build that also does it never runs the command twice; a command the client doesn't know
 * goes on to the server as before.
 ^/
@Mixin(ClientPacketListener.class)
public class ClickCommandMixin {
    @Inject(method = "sendUnsignedCommand", at = @At("HEAD"), cancellable = true)
    private void luminary$runClickedClientCommand(String command, CallbackInfoReturnable<Boolean> cir) {
        if (net.neoforged.neoforge.client.ClientCommandHandler.runCommand(command)) cir.setReturnValue(true);
    }
}
*///?}
