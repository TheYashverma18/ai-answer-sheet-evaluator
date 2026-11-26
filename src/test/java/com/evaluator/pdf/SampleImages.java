package com.evaluator.pdf;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;

/**
 * Builds sample page images for the quality tests, so the tests don't depend on
 * scanned files: a sharp "answer page" with lines of text, and blurred copies of it.
 */
public final class SampleImages {

    /** Same size as an A4 page rendered at 200 DPI and downscaled to a 2000 px long edge. */
    static final int PAGE_W = 1414;
    static final int PAGE_H = 2000;

    private SampleImages() {
    }

    /** A white A4-sized page with 28 lines of dark-blue italic "handwriting". */
    public static BufferedImage sharpPage() {
        BufferedImage img = new BufferedImage(PAGE_W, PAGE_H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, PAGE_W, PAGE_H);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(20, 30, 90));
        g.setFont(new Font(Font.SERIF, Font.ITALIC, 36));
        String[] lines = {
                "Q1. Polymorphism means one interface, many forms.",
                "Method overloading: same name, different parameters.",
                "Method overriding: a subclass redefines a method.",
                "Example: Shape s = new Circle(); s.draw();",
        };
        for (int i = 0; i < 28; i++) {
            g.drawString(lines[i % lines.length], 120, 160 + i * 64);
        }
        g.dispose();
        return img;
    }

    /** Gaussian blur, like an out-of-focus phone photo. Larger sigma = blurrier. */
    public static BufferedImage blur(BufferedImage src, double sigma) {
        int radius = (int) Math.ceil(sigma * 3);
        int size = radius * 2 + 1;
        float[] weights = new float[size];
        float total = 0;
        for (int i = 0; i < size; i++) {
            int d = i - radius;
            weights[i] = (float) Math.exp(-(d * d) / (2 * sigma * sigma));
            total += weights[i];
        }
        for (int i = 0; i < size; i++) {
            weights[i] /= total;
        }
        // A 2-D Gaussian is the same as a horizontal pass followed by a vertical pass.
        ConvolveOp horizontal = new ConvolveOp(new Kernel(size, 1, weights), ConvolveOp.EDGE_NO_OP, null);
        ConvolveOp vertical = new ConvolveOp(new Kernel(1, size, weights), ConvolveOp.EDGE_NO_OP, null);
        return vertical.filter(horizontal.filter(src, null), null);
    }

    /** A plain white page. */
    public static BufferedImage blankPage() {
        BufferedImage img = new BufferedImage(PAGE_W, PAGE_H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, PAGE_W, PAGE_H);
        g.dispose();
        return img;
    }
}
