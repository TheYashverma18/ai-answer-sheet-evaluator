package com.evaluator.pdf;

import com.evaluator.model.Box;
import com.evaluator.pdf.CoordinateMapper.PdfRect;
import com.evaluator.pdf.CoordinateMapper.PixelRect;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Box (0..1000, top-left) → pixels → PDF points (bottom-left, Y flipped). */
class CoordinateMapperTest {

    private static final float EPS = 0.01f;

    @Test
    void boxToPixelsUsesValueOver1000TimesSize() {
        // [y_min, x_min, y_max, x_max] on a 1414 x 2000 image
        PixelRect r = CoordinateMapper.toPixels(new Box(100, 250, 300, 750), 1414, 2000);

        assertEquals(354, r.x());       // 250 / 1000 * 1414 = 353.5 → 354
        assertEquals(200, r.y());       // 100 / 1000 * 2000
        assertEquals(707, r.width());   // (750 - 250) / 1000 * 1414
        assertEquals(400, r.height());  // (300 - 100) / 1000 * 2000
    }

    @Test
    void wholePageBoxCoversTheWholeImage() {
        PixelRect r = CoordinateMapper.toPixels(new Box(0, 0, 1000, 1000), 1414, 2000);

        assertEquals(new PixelRect(0, 0, 1414, 2000), r);
    }

    @Test
    void pdfYIsFlippedBecausePdfOriginIsBottomLeft() {
        // Image 1000 px tall drawn on a 500 pt page: scale 0.5 pt per pixel.
        PixelRect nearTop = new PixelRect(100, 0, 200, 100);       // top 100 px of the image

        PdfRect pdf = CoordinateMapper.toPdf(nearTop, 0.5f, 500f);

        assertEquals(50f, pdf.x(), EPS);
        assertEquals(100f, pdf.width(), EPS);
        assertEquals(50f, pdf.height(), EPS);
        assertEquals(450f, pdf.y(), EPS, "bottom edge of a top-of-image rect is near the TOP of the PDF page");
        assertEquals(500f, pdf.top(), EPS);
    }

    @Test
    void bottomOfImageMapsToPdfYZero() {
        PdfRect pdf = CoordinateMapper.toPdf(new PixelRect(0, 900, 10, 100), 0.5f, 500f);

        assertEquals(0f, pdf.y(), EPS);
    }

    @Test
    void fullChainForAnA4Page() {
        // 1414 x 2000 image drawn 842 pt tall (A4), as the annotated PDF does.
        float scale = 842f / 2000f;
        PdfRect pdf = CoordinateMapper.boxToPdf(new Box(500, 90, 580, 900), 1414, 2000, 0, scale, 842f);

        assertEquals(1000 * scale, 842f - pdf.top(), 0.5f, "top edge is 1000 px (y_min 500) below the page top");
        assertEquals(160 * scale, pdf.height(), 0.5f);
        assertEquals(127 * scale, pdf.x(), 0.5f);
    }

    @Test
    void paddingGrowsTheBoxButStaysInsideTheImage() {
        PixelRect r = new PixelRect(2, 10, 50, 50);

        PixelRect padded = CoordinateMapper.pad(r, 6, 55, 100);

        assertEquals(0, padded.x(), "clamped at the left edge");
        assertEquals(4, padded.y());
        assertEquals(55, padded.right(), "clamped at the right edge");
        assertEquals(66, padded.bottom());
    }

    @Test
    void singleRowConversion() {
        assertEquals(842f, CoordinateMapper.toPdfY(0, 0.421f, 842f), EPS);
        assertEquals(0f, CoordinateMapper.toPdfY(2000, 0.421f, 842f), EPS);
    }
}
