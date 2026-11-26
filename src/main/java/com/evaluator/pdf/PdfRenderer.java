package com.evaluator.pdf;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Turns PDF pages into images for the AI.
 *
 * <p>Pages are rendered one at a time (never the whole file at once) to keep memory low,
 * at {@code render.dpi} (about 200), then shrunk so the long edge is at most
 * {@code render.maxLongEdge} (2000 px). The SAME image is later used for the annotated PDF,
 * so the AI's box coordinates line up exactly.
 */
public class PdfRenderer {

    private final int dpi;
    private final int maxLongEdge;

    public PdfRenderer(int dpi, int maxLongEdge) {
        this.dpi = dpi;
        this.maxLongEdge = maxLongEdge;
    }

    /**
     * Opens a PDF, turning low-level errors into messages a teacher understands.
     * The caller must close the document (try-with-resources).
     */
    public static PDDocument open(Path pdf) throws PdfOpenException {
        if (!Files.isRegularFile(pdf)) {
            throw new PdfOpenException("File not found: " + pdf.getFileName(), null);
        }
        try {
            PDDocument doc = Loader.loadPDF(pdf.toFile());
            if (doc.getNumberOfPages() == 0) {
                doc.close();
                throw new PdfOpenException("The PDF has no pages", null);
            }
            return doc;
        } catch (InvalidPasswordException e) {
            throw new PdfOpenException("The PDF is password-protected. Remove the password and add it again.", e);
        } catch (IOException e) {
            throw new PdfOpenException("The file is damaged or is not a PDF.", e);
        }
    }

    /** Renders one page (0-based index) and downscales it. */
    public BufferedImage renderPage(PDDocument doc, int pageIndex) throws IOException {
        PDFRenderer renderer = new PDFRenderer(doc);
        BufferedImage full = renderer.renderImageWithDPI(pageIndex, dpi, ImageType.RGB);
        return downscale(full, maxLongEdge);
    }

    /** Shrinks the image so its long edge is at most {@code maxLongEdge}. Never enlarges. */
    static BufferedImage downscale(BufferedImage src, int maxLongEdge) {
        int longEdge = Math.max(src.getWidth(), src.getHeight());
        if (longEdge <= maxLongEdge) {
            return src;
        }
        double scale = (double) maxLongEdge / longEdge;
        int w = (int) Math.round(src.getWidth() * scale);
        int h = (int) Math.round(src.getHeight() * scale);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    /** Rotates an image clockwise by 90, 180 or 270 degrees (when the AI says the page is sideways). */
    public static BufferedImage rotateClockwise(BufferedImage src, int degrees) {
        int turns = ((degrees % 360) + 360) % 360 / 90;
        if (turns == 0) {
            return src;
        }
        boolean swap = turns % 2 == 1;
        int w = swap ? src.getHeight() : src.getWidth();
        int h = swap ? src.getWidth() : src.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.translate(w / 2.0, h / 2.0);
            g.rotate(Math.toRadians(turns * 90));
            g.translate(-src.getWidth() / 2.0, -src.getHeight() / 2.0);
            g.drawImage(src, 0, 0, null);
        } finally {
            g.dispose();
        }
        return out;
    }
}
