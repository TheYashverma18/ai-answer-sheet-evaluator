package com.evaluator.pdf;

import com.evaluator.model.Box;

/**
 * THE one place where box coordinates are converted. Three coordinate systems are involved:
 *
 * <pre>
 *  1. Gemini box     [y_min, x_min, y_max, x_max], 0..1000, origin TOP-LEFT of the image
 *  2. Image pixels   x right, y DOWN, origin TOP-LEFT        pixel = value / 1000 * imageSize
 *  3. PDF points     x right, y UP,   origin BOTTOM-LEFT     (so Y must be flipped)
 * </pre>
 *
 * The annotated PDF draws the page image with its top-left at the top-left of the PDF page,
 * at {@code scale} points per pixel. So a pixel row y sits at {@code pageHeight - y * scale}.
 */
public final class CoordinateMapper {

    private CoordinateMapper() {
    }

    /** A rectangle in image pixels (origin top-left, y down). */
    public record PixelRect(int x, int y, int width, int height) {
        public int right()  { return x + width; }
        public int bottom() { return y + height; }
    }

    /** A rectangle in PDF points (origin bottom-left, y up). (x, y) is the BOTTOM-left corner. */
    public record PdfRect(float x, float y, float width, float height) {
        public float top()   { return y + height; }
        public float right() { return x + width; }
    }

    /** Step 1 → 2: Gemini box to image pixels. {@code pixel = value / 1000 * imageSize}. */
    public static PixelRect toPixels(Box box, int imageWidth, int imageHeight) {
        int x0 = Math.round(box.xMin() / (float) Box.SCALE * imageWidth);
        int y0 = Math.round(box.yMin() / (float) Box.SCALE * imageHeight);
        int x1 = Math.round(box.xMax() / (float) Box.SCALE * imageWidth);
        int y1 = Math.round(box.yMax() / (float) Box.SCALE * imageHeight);
        return new PixelRect(x0, y0, x1 - x0, y1 - y0);
    }

    /**
     * Grows a rectangle by {@code padding} pixels on every side, clamped to the image.
     * Handwriting boxes from the AI are approximate, so highlights are padded a little.
     */
    public static PixelRect pad(PixelRect r, int padding, int imageWidth, int imageHeight) {
        int x0 = Math.max(0, r.x() - padding);
        int y0 = Math.max(0, r.y() - padding);
        int x1 = Math.min(imageWidth, r.right() + padding);
        int y1 = Math.min(imageHeight, r.bottom() + padding);
        return new PixelRect(x0, y0, Math.max(0, x1 - x0), Math.max(0, y1 - y0));
    }

    /**
     * Step 2 → 3: image pixels to PDF points, flipping Y.
     *
     * @param scale       PDF points per image pixel
     * @param pageHeight  height of the PDF page in points (the image fills it from the top)
     */
    public static PdfRect toPdf(PixelRect r, float scale, float pageHeight) {
        float x = r.x() * scale;
        float width = r.width() * scale;
        float height = r.height() * scale;
        // The pixel rectangle's BOTTOM edge (y + height, measured down from the top)
        // becomes the PDF rectangle's y (measured up from the bottom).
        float y = pageHeight - r.bottom() * scale;
        return new PdfRect(x, y, width, height);
    }

    /** A single pixel row to a PDF y coordinate. */
    public static float toPdfY(int pixelY, float scale, float pageHeight) {
        return pageHeight - pixelY * scale;
    }

    /** Steps 1 → 3 in one go, with padding. */
    public static PdfRect boxToPdf(Box box, int imageWidth, int imageHeight, int paddingPx,
                                   float scale, float pageHeight) {
        PixelRect px = pad(toPixels(box, imageWidth, imageHeight), paddingPx, imageWidth, imageHeight);
        return toPdf(px, scale, pageHeight);
    }
}
