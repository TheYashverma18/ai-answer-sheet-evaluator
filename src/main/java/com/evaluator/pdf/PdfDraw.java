package com.evaluator.pdf;

import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;

import java.awt.Color;
import java.io.IOException;
import java.util.Locale;

/** Small drawing helpers on top of PDFBox (which has no circle or centred-text command). */
final class PdfDraw {

    static final Color RED = new Color(214, 48, 49);
    static final Color GREEN = new Color(31, 157, 85);
    static final Color INK = new Color(29, 36, 51);
    static final Color MUTED = new Color(107, 115, 133);
    static final Color ACCENT = new Color(79, 91, 213);
    static final Color COLUMN_BG = new Color(247, 248, 251);
    static final Color RULE = new Color(220, 223, 232);

    private PdfDraw() {
    }

    /** Adds a circle path. Approximated with 4 Bézier curves (the standard 0.5523 constant). */
    static void circle(PDPageContentStream cs, float cx, float cy, float r) throws IOException {
        float k = 0.5523f * r;
        cs.moveTo(cx, cy + r);
        cs.curveTo(cx + k, cy + r, cx + r, cy + k, cx + r, cy);
        cs.curveTo(cx + r, cy - k, cx + k, cy - r, cx, cy - r);
        cs.curveTo(cx - k, cy - r, cx - r, cy - k, cx - r, cy);
        cs.curveTo(cx - r, cy + k, cx - k, cy + r, cx, cy + r);
        cs.closePath();
    }

    /** Writes one line of text with its baseline at (x, y). */
    static void text(PDPageContentStream cs, String s, PDFont font, float size, Color color,
                     float x, float y) throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.setNonStrokingColor(color);
        cs.newLineAtOffset(x, y);
        cs.showText(PdfFonts.safe(s, font));
        cs.endText();
    }

    /** Writes text centred horizontally on cx, vertically centred on cy (approximately). */
    static void centredText(PDPageContentStream cs, String s, PDFont font, float size, Color color,
                            float cx, float cy) throws IOException {
        float w = PdfFonts.width(s, font, size);
        text(cs, s, font, size, color, cx - w / 2, cy - size * 0.35f);
    }

    /** A filled circle with a white number inside: the numbered error marker. */
    static void numberBadge(PDPageContentStream cs, int number, PDFont bold, float cx, float cy,
                            float r) throws IOException {
        cs.setNonStrokingColor(RED);
        circle(cs, cx, cy, r);
        cs.fill();
        centredText(cs, String.valueOf(number), bold, r * 1.15f, Color.WHITE, cx, cy);
    }

    /** "4", "3.5", "0.25": no trailing ".0". */
    static String marks(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) {
            return String.valueOf((long) Math.rint(v));
        }
        return String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}
