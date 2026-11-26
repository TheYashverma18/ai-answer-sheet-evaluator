package com.evaluator.pdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextWrapperTest {

    /** Fake font: every character is 1 unit wide, so widths are easy to reason about. */
    private static final TextWrapper.Measure ONE_PER_CHAR = String::length;

    @Test
    void wrapsAtWordBoundaries() {
        List<String> lines = TextWrapper.wrap("the quick brown fox jumps", ONE_PER_CHAR, 10);

        assertEquals(List.of("the quick", "brown fox", "jumps"), lines);
    }

    @Test
    void shortTextStaysOnOneLine() {
        assertEquals(List.of("Good."), TextWrapper.wrap("Good.", ONE_PER_CHAR, 10));
    }

    @Test
    void wordLongerThanTheLineIsSplit() {
        List<String> lines = TextWrapper.wrap("see https://example.com/very/long", ONE_PER_CHAR, 10);

        assertEquals("see", lines.get(0));
        lines.forEach(l -> assertTrue(l.length() <= 10, "line too long: " + l));
        assertEquals("https://example.com/very/long", String.join("", lines.subList(1, lines.size())));
    }

    @Test
    void extraSpacesAndNewlinesAreCollapsed() {
        assertEquals(List.of("a b c"), TextWrapper.wrap("  a \n b\t\tc  ", ONE_PER_CHAR, 20));
    }

    @Test
    void emptyTextGivesOneEmptyLine() {
        assertEquals(List.of(""), TextWrapper.wrap(null, ONE_PER_CHAR, 20));
    }

    @Test
    void realFontLinesNeverExceedTheWidth() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PdfFonts fonts = PdfFonts.load(doc);
            String text = "Overloading is resolved at compile time, not at runtime; overriding is resolved at runtime.";

            List<String> lines = TextWrapper.wrap(text, fonts.regular(), 8.5f, 120);

            assertTrue(lines.size() > 1);
            for (String line : lines) {
                assertTrue(PdfFonts.width(line, fonts.regular(), 8.5f) <= 120.01f, line);
            }
        }
    }

    @Test
    void charactersTheFontLacksBecomeQuestionMarks() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PdfFonts fonts = PdfFonts.load(doc);

            // Devanagari isn't in Noto Sans (Latin); it must not crash the PDF.
            String safe = PdfFonts.safe("Asha राव", fonts.regular());

            assertEquals("Asha ???", safe);
        }
    }
}
