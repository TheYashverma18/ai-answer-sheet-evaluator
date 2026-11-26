package com.evaluator.pdf;

import org.apache.pdfbox.pdmodel.font.PDFont;

import java.util.ArrayList;
import java.util.List;

/**
 * PDFBox draws text on a single line and never wraps it, so we wrap it ourselves:
 * add words to the current line until the next word would not fit, then start a new line.
 * A single word longer than the whole line (e.g. a long URL) is split by characters.
 */
public final class TextWrapper {

    private TextWrapper() {
    }

    /** Wraps using real font measurements. */
    public static List<String> wrap(String text, PDFont font, float fontSize, float maxWidth) {
        String safe = PdfFonts.safe(text, font);
        return wrap(safe, s -> PdfFonts.width(s, font, fontSize), maxWidth);
    }

    /** Something that can measure the width of a string (lets tests use a fake font). */
    @FunctionalInterface
    public interface Measure {
        float width(String s);
    }

    /** Wraps using any width measure. Always returns at least one line. */
    public static List<String> wrap(String text, Measure measure, float maxWidth) {
        List<String> lines = new ArrayList<>();
        String clean = text == null ? "" : text.trim().replaceAll("\\s+", " ");
        if (clean.isEmpty()) {
            lines.add("");
            return lines;
        }
        StringBuilder line = new StringBuilder();
        for (String word : clean.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (measure.width(candidate) <= maxWidth) {
                line.setLength(0);
                line.append(candidate);
                continue;
            }
            // The word doesn't fit on this line: finish the line first.
            if (!line.isEmpty()) {
                lines.add(line.toString());
                line.setLength(0);
            }
            // Then place the word; split it if it is wider than a whole line.
            String rest = word;
            while (measure.width(rest) > maxWidth && rest.length() > 1) {
                int cut = longestPrefixThatFits(rest, measure, maxWidth);
                lines.add(rest.substring(0, cut));
                rest = rest.substring(cut);
            }
            line.append(rest);
        }
        if (!line.isEmpty()) {
            lines.add(line.toString());
        }
        return lines;
    }

    private static int longestPrefixThatFits(String word, Measure measure, float maxWidth) {
        int cut = 1;
        while (cut < word.length() && measure.width(word.substring(0, cut + 1)) <= maxWidth) {
            cut++;
        }
        return cut;
    }
}
