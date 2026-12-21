package net.luminary.mixin;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Who really sent a command. {@code execute as} changes a command's entity but keeps this, so the
 * patcher commands can tell a player typing it themselves from a function, a command block or another
 * operator acting on them, and projector create knows whether to say "you" (see
 * CommandSupport.typedBy). It also tells RCON apart, which gets a list as one message with line
 * breaks (see CommandSupport.sendLines). For a player's own command it is the player before
 * 1.21.2 and the player's {@code commandSource()} from 1.21.2. The field is {@code source} on every
 * version Luminary ships, 1.21 to 26.3. Both loaders; server side, so it sits in the shared mixin list.
 */
@Mixin(CommandSourceStack.class)
public interface CommandSourceStackAccessor {

    /** The command's sender: a player, the server console, a command block, and so on. */
    @Accessor("source")
    CommandSource luminary$source();
}
