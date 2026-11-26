package com.evaluator.pdf;

import com.evaluator.model.Box;
import com.evaluator.pdf.CoordinateMapper.PixelRect;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

/**
 * Cuts regions out of page images: student answer regions (sent to Step B so diagrams,
 * maths and code are judged visually) and the reference diagram from the answer key.
 */
public final class ImageCropper {

    private ImageCropper() {
    }

    /**
     * Crops the area of {@code box}, padded by {@code paddingPx} on every side.
     *
     * @return the crop, or null if the box is missing, invalid or empty
     */
    public static BufferedImage crop(BufferedImage page, Box box, int paddingPx) {
        if (box == null || !box.isValid()) {
            return null;
        }
        PixelRect r = CoordinateMapper.pad(
                CoordinateMapper.toPixels(box, page.getWidth(), page.getHeight()),
                paddingPx, page.getWidth(), page.getHeight());
        if (r.width() <= 0 || r.height() <= 0) {
            return null;
        }
        // Copy into a new image: getSubimage() shares memory with the whole page.
        BufferedImage out = new BufferedImage(r.width(), r.height(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.drawImage(page.getSubimage(r.x(), r.y(), r.width(), r.height()), 0, 0, null);
        } finally {
            g.dispose();
        }
        return out;
    }
}
