package net.luminary.command.commands;

import com.mojang.brigadier.context.CommandContext;
import net.luminary.network.LuminaryPackets;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Gets a clipboard export to the player who asked for it ({@code /luminary export clipboard} and
 * {@code /luminary light export <light>}).
 * <p>
 * A player whose client runs the same Luminary gets the text straight onto their clipboard over
 * Luminary's own channel, in pieces, so an export of any size arrives and never touches chat. Chat
 * carries at most 65,535 bytes in one message: past that the game refuses the line, or on some
 * versions drops the player's connection. The client replies, once it has tried the copy: the
 * success line only after a real copy, else the file it saved the export to instead
 * ({@code net.luminary.ui.ClientActions}).
 * <p>
 * A player without Luminary gets a chat line with a [Copy string] button while the string is
 * small enough for chat. A bigger one, and any export from the console or a command block, which
 * have no clipboard and can't use a button, is written to a file in {@code world/luminary/exports/}
 * instead, and the reply names the file to import it from.
 * <p>
 * Chat input stops at 256 characters, far less than any export, so the string can't be pasted back
 * into chat; the replies point at a command block, while the string fits one, or at a file export
 * instead.
 */
public final class ClipboardExport {

    private ClipboardExport() {}

    /** The longest string sent through chat. Chat's hard limit is 65,535 bytes for the whole message,
     *  so this leaves plenty of room for the rest of it. A string this long also fits a command block
     *  (32,500 characters) with {@code /luminary import clipboard } in front. */
    static final int CHAT_SAFE_CHARS = 32_000;

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);

    /**
     * @param base64 the export string
     * @param label  what it is, for the reply: "full setup" or "light 'lamp'"
     * @param toFile writes the export to {@code exports/<name>.json} for the given name; true on success
     * @return 1 when it was copied, shown or written, else 0
     */
    public static int deliver(CommandContext<CommandSourceStack> ctx, String base64, String label, Predicate<String> toFile) {
        ServerPlayer player = ctx.getSource().getPlayer();
        String kb = String.format(Locale.ROOT, "%.1f KB", base64.length() / 1024.0);
        boolean light = label.startsWith("light");
        if (player != null && LuminaryPackets.isMatched(player) && LuminaryPackets.sendClipboard(player, base64, label)) {
            // Nothing is said here: the copy hasn't happened yet, and it can fail. The client says
            // what became of it once it has tried.
            return 1;
        }
        if (player != null && base64.length() <= CHAT_SAFE_CHARS) {
            MutableComponent prefix = Component.literal(capital(label) + " exported. ");
            MutableComponent btn = Component.literal("[Copy string]")
                    .withStyle(s -> s.withColor(0x55FFFF).withUnderlined(true)
//? if <1.21.5 {
                            .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, base64)));
//?} else {

                            /*.withClickEvent(new ClickEvent.CopyToClipboard(base64)));
*///?}
            ctx.getSource().sendSuccess(() -> prefix.append(btn), false);
            return 1;
        }
        String name = fileName();
        boolean tooBig = base64.length() > CHAT_SAFE_CHARS;
        String why = tooBig ? "The " + label + " is too big for chat (" + kb + ")" : "There is no clipboard here";
        String what = tooBig ? "it" : "the " + label;
        if (!toFile.test(name)) {
            ctx.getSource().sendFailure(Component.literal(why + ", and " + what
                    + " could not be written to a file either. Check the server log."));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal(why + ", so " + what + " was saved to world/luminary/exports/"
                + name + ".json instead. Read it back with /luminary import " + name
                + (light ? " or /luminary light importlight " + name : "") + "."), false);
        return 1;
    }

    /**
     * What a player can do with an export of {@code length} characters now on their clipboard, for
     * the client's reply after the copy.
     * @param light true for a single light's export, false for the full setup
     */
    public static String afterCopyHint(boolean light, int length) {
        String files = light ? "/luminary light export <light> <file> and /luminary light importlight <file>"
                : "/luminary export <file> and /luminary import <file>";
        // Only a string that fits a command block with the command in front is pointed there.
        return length <= CHAT_SAFE_CHARS
                ? "Chat stops at 256 characters, so it can't be pasted there: paste it into a command block "
                    + "running /luminary import clipboard <string>, or use " + files + " instead."
                : "It is too long to paste into chat or a command block, so use " + files + " instead.";
    }

    private static String lastStamp = "";
    private static int sameStamp;

    /** clipboard-&lt;date&gt;-&lt;time&gt;, with -2, -3 and so on for more exports in the same second, so
     *  one never overwrites another. Also names the file a client saves an export to when its
     *  clipboard refused it. */
    public static synchronized String fileName() {
        String stamp = LocalDateTime.now().format(STAMP);
        if (stamp.equals(lastStamp)) {
            sameStamp++;
        } else {
            lastStamp = stamp;
            sameStamp = 1;
        }
        return "clipboard-" + stamp + (sameStamp > 1 ? "-" + sameStamp : "");
    }

    private static String capital(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
