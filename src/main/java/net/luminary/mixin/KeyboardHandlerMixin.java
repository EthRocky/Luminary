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
 * Hands every key press to the Pane editor's Ctrl+Z / Ctrl+Y, however short the tap, and Escape.
 * Cancels only a Ctrl+Z or Ctrl+Y the editor took, so no key bind acts on it as well, and an Escape
 * that closed a list, the editor or the timeline, so the Game Menu doesn't open as well. HEAD
 * callbacks run lowest priority first, so 900 runs before Pane's KeyboardMixin (1000), which cancels
 * keyPress while one of its fields has focus, and KeyboardHandlerEscapeMixin (1100) stops an Escape
 * that both passed on while a Luminary window is up.
 *
 * Once the game has handed a press to the key binds, a press on the editor's key is taken back
 * from other mods' binds on that key (see RobustKeybind.takeEditorPress), and a press on the
 * timeline key from Pane's Toggle Pane overlay on that key, while the player may edit lights and
 * no Pane widget has the keyboard, or while a widget has it and Pane's cursor is out (see
 * RobustKeybind.takeTimelinePress).
 */
@Mixin(value = KeyboardHandler.class, priority = 900)
public class KeyboardHandlerMixin {

//? if >=1.21.9 {
    /*@Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void luminary$editorKeys(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (net.luminary.ui.LuminaryPaneEditor.onKeyPress(event.key(), action, event.modifiers())) ci.cancel();
    }

    @Inject(method = "keyPress", at = @At("RETURN"))
    private void luminary$editorKeyOwnsPress(long window, int action, KeyEvent event, CallbackInfo ci) {
        net.luminary.config.RobustKeybind.takeEditorPress(event.key(), action);
        net.luminary.config.RobustKeybind.takeTimelinePress(event.key(), action);
    }
*///?} else {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void luminary$editorKeys(long window, int key, int scancode, int action, int modifiers, CallbackInfo ci) {
        if (net.luminary.ui.LuminaryPaneEditor.onKeyPress(key, action, modifiers)) ci.cancel();
    }

    @Inject(method = "keyPress", at = @At("RETURN"))
    private void luminary$editorKeyOwnsPress(long window, int key, int scancode, int action, int modifiers, CallbackInfo ci) {
        net.luminary.config.RobustKeybind.takeEditorPress(key, action);
        net.luminary.config.RobustKeybind.takeTimelinePress(key, action);
    }
//?}
}
