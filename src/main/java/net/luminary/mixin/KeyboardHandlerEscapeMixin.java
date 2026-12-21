package net.luminary.mixin;

import net.minecraft.client.KeyboardHandler;
//? if >=1.21.9 {
/*import net.minecraft.client.input.KeyEvent;
*///?}
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps Escape from opening the Game Menu while the editor or the timeline is up. KeyboardHandlerMixin
 * (900) closes a list, the editor or the timeline with it, and Pane's KeyboardMixin (1000) gives it to
 * a focused field or an open dialog. A press neither of them stopped reaches this one (1100, as HEAD
 * callbacks run lowest priority first): a widget kept the keyboard but did nothing with Escape. It
 * lets go of the keyboard and the press stops here (see LuminaryPaneEditor.escapeLeftOver). F3+Escape
 * and a press with a game screen open are left to the game.
 */
@Mixin(value = KeyboardHandler.class, priority = 1100)
public class KeyboardHandlerEscapeMixin {

//? if >=1.21.9 {
    /*@Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void luminary$escapeLeftOver(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (net.luminary.ui.LuminaryPaneEditor.escapeLeftOver(event.key(), action)) ci.cancel();
    }
*///?} else {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void luminary$escapeLeftOver(long window, int key, int scancode, int action, int modifiers, CallbackInfo ci) {
        if (net.luminary.ui.LuminaryPaneEditor.escapeLeftOver(key, action)) ci.cancel();
    }
//?}
}
