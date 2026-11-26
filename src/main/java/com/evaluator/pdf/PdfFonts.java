package com.evaluator.pdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

import java.io.IOException;
import java.io.InputStream;

/**
 * Fonts for the output PDF: Noto Sans regular and bold, bundled in resources (SIL Open Font
 * License, see fonts/NotoSans-OFL.txt). The fonts are embedded (subset) in each PDF, so it
 * looks the same on every computer.
 *
 * <p>PDFBox throws an exception if asked to draw a character the font doesn't have
 * (e.g. Devanagari in a student's name). {@link #safe} replaces such characters with "?"
 * so a PDF can always be produced.
 */
public final class PdfFonts {

    private final PDFont regular;
    private final PDFont bold;

    private PdfFonts(PDFont regular, PDFont bold) {
        this.regular = regular;
        this.bold = bold;
    }

    /** Loads both fonts into {@code doc}. Fonts belong to one document, so call this per PDF. */
    public static PdfFonts load(PDDocument doc) throws IOException {
        return new PdfFonts(loadFont(doc, "/fonts/NotoSans-Regular.ttf"),
                loadFont(doc, "/fonts/NotoSans-Bold.ttf"));
    }

    private static PDFont loadFont(PDDocument doc, String resource) throws IOException {
        try (InputStream in = PdfFonts.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("Font missing from resources: " + resource);
            }
            return PDType0Font.load(doc, in);
        }
    }

    public PDFont regular() {
        return regular;
    }

    public PDFont bold() {
        return bold;
    }

    /**
     * Returns the text with every character the font can't draw replaced by "?".
     * Tabs become spaces and line breaks are removed (callers wrap lines themselves).
     */
    public static String safe(String text, PDFont font) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        text.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').codePoints().forEach(cp -> {
            String ch = new String(Character.toChars(cp));
            try {
                font.encode(ch);
                sb.append(ch);
            } catch (IOException | IllegalArgumentException e) {
                sb.append('?');
            }
        });
        return sb.toString();
    }

    /** Width of the text in PDF points at the given font size. */
    public static float width(String text, PDFont font, float fontSize) {
        try {
            return font.getStringWidth(safe(text, font)) / 1000f * fontSize;
        } catch (IOException e) {
            // Can't measure: assume a wide average character so text never overflows.
            return text.length() * fontSize * 0.6f;
        }
    }
}
