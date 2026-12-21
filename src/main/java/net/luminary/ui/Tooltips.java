package net.luminary.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;

import java.util.ArrayList;
import java.util.List;

/** Tooltip text for the editor and its windows, wrapped into lines Pane can always show whole. */
final class Tooltips {

    /** Pane draws each tooltip line as given and only slides the box back on screen, so a long
     *  line would run off the right edge at GUI scale 3 and 4. The game never makes the GUI narrower
     *  than 320, and a box this wide plus Pane's 8 pixels of padding fits in that anywhere. */
    static final int MAX_LINE_WIDTH = 200;

    private Tooltips() {}

    /** Word-wraps {@code text} into lines no wider than {@link #MAX_LINE_WIDTH}. A word longer
     *  than a whole line, such as a long selector, is split where it has to be. */
    static List<String> wrap(String text) {
        Font font = Minecraft.getInstance().font;
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (word.isEmpty()) continue;
            String joined = line.isEmpty() ? word : line + " " + word;
            if (font.width(joined) <= MAX_LINE_WIDTH) {
                line.setLength(0);
                line.append(joined);
                continue;
            }
            if (!line.isEmpty()) lines.add(line.toString());
            line.setLength(0);
            while (font.width(word) > MAX_LINE_WIDTH) {
                int cut = fit(font, word);
                lines.add(word.substring(0, cut));
                word = word.substring(cut);
            }
            line.append(word);
        }
        if (!line.isEmpty()) lines.add(line.toString());
        return lines;
    }

    /** How many leading characters of {@code word} fit on one line (at least one). */
    private static int fit(Font font, String word) {
        int cut = 1;
        while (cut < word.length() && font.width(word.substring(0, cut + 1)) <= MAX_LINE_WIDTH) cut++;
        return cut;
    }
}
