package com.evaluator.pdf;

import com.evaluator.config.AppConfig;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.IOException;

/**
 * Checks a page BEFORE it is sent to the AI, so we don't waste API calls on pages
 * the AI can't read. A page that fails is marked BAD_SCAN.
 *
 * <p>Four checks, in this order:
 * <ol>
 *   <li><b>Too small</b>: short edge of the rendered image below {@code quality.minShortEdgePx}.</li>
 *   <li><b>Blank</b>: almost no dark pixels ("ink") on the page.</li>
 *   <li><b>Low resolution</b>: the scanned image inside the PDF has a low effective DPI.
 *       Needed because rendering at 200 DPI upscales a 72-DPI scan, so check 1 alone misses it.</li>
 *   <li><b>Blurry</b>: variance of the Laplacian is too low. Catches high-resolution but
 *       out-of-focus phone photos, which pass checks 1 and 3.</li>
 * </ol>
 */
public class ImageQualityChecker {

    /** Thresholds, read from config.properties (quality.*). */
    public record Thresholds(int minShortEdgePx, double minInkRatio, double minEffectiveDpi,
                             double warnEffectiveDpi, int blurSampleLongEdge, double minBlurScore) {

        public static Thresholds from(AppConfig config) {
            return new Thresholds(
                    config.getInt("quality.minShortEdgePx"),
                    config.getDouble("quality.minInkRatio"),
                    config.getDouble("quality.minEffectiveDpi"),
                    config.getDouble("quality.warnEffectiveDpi"),
                    config.getInt("quality.blurSampleLongEdge"),
                    config.getDouble("quality.minBlurScore"));
        }
    }

    /**
     * Result of the check. All measurements are kept so they can be shown to the teacher.
     *
     * @param reason        why the page failed, or null if it passed
     * @param effectiveDpi   native resolution of the scan inside the PDF, or null if unknown
     * @param lowResolution  readable enough to grade, but below the warning DPI: flag it
     */
    public record QualityReport(boolean ok, String reason, int width, int height, double inkRatio,
                                double blurScore, Double effectiveDpi, boolean lowResolution) {
    }

    /**
     * A pixel counts as ink if it is at least this much darker than the paper (0..255 scale).
     * Relative to the paper, not a fixed level, so blur (which makes strokes lighter grey)
     * or grey paper doesn't make a written page look blank.
     */
    private static final int INK_CONTRAST = 40;

    private final Thresholds thresholds;

    public ImageQualityChecker(Thresholds thresholds) {
        this.thresholds = thresholds;
    }

    /**
     * @param rendered      the page as rendered for the AI
     * @param embeddedDpi   from {@link #effectiveDpi(PDPage)}; null if the page has no scanned image
     */
    public QualityReport check(BufferedImage rendered, Double embeddedDpi) {
        int w = rendered.getWidth();
        int h = rendered.getHeight();

        // One small grayscale copy is used for both the ink and the blur measurement.
        BufferedImage gray = toGrayscale(rendered, thresholds.blurSampleLongEdge());
        double ink = inkRatio(gray);
        double blur = varianceOfLaplacian(gray);

        String reason = null;
        if (Math.min(w, h) < thresholds.minShortEdgePx()) {
            reason = "Page image too small (" + w + "x" + h + " px)";
        } else if (ink < thresholds.minInkRatio()) {
            reason = "Page is almost blank";
        } else if (embeddedDpi != null && embeddedDpi < thresholds.minEffectiveDpi()) {
            reason = String.format("Scan resolution too low (%.0f DPI)", embeddedDpi);
        } else if (blur < thresholds.minBlurScore()) {
            reason = String.format("Page is too blurry (sharpness %.0f, needs %.0f)", blur, thresholds.minBlurScore());
        }
        boolean lowResolution = reason == null && embeddedDpi != null
                && embeddedDpi < thresholds.warnEffectiveDpi();
        return new QualityReport(reason == null, reason, w, h, ink, blur, embeddedDpi, lowResolution);
    }

    /** Blur score of an image: higher = sharper. Public so the tests and the UI can show it. */
    public double blurScore(BufferedImage image) {
        return varianceOfLaplacian(toGrayscale(image, thresholds.blurSampleLongEdge()));
    }

    // ---- measurements -----------------------------------------------------------------

    /**
     * Variance of the Laplacian: the standard "is this photo in focus?" measure.
     *
     * <p>The Laplacian responds to sudden brightness changes (edges). For every pixel:
     * <pre>
     *   L = top + bottom + left + right - 4 * centre
     * </pre>
     * A sharp page has crisp pen strokes, so L swings strongly between positive and negative
     * values and its variance is high. Blur smooths the edges, so L stays close to 0 and the
     * variance is low.
     */
    static double varianceOfLaplacian(BufferedImage gray) {
        Raster r = gray.getRaster();
        int w = gray.getWidth();
        int h = gray.getHeight();
        if (w < 3 || h < 3) {
            return 0;
        }
        double sum = 0;
        double sumSquares = 0;
        long count = 0;
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int laplacian = r.getSample(x, y - 1, 0) + r.getSample(x, y + 1, 0)
                        + r.getSample(x - 1, y, 0) + r.getSample(x + 1, y, 0)
                        - 4 * r.getSample(x, y, 0);
                sum += laplacian;
                sumSquares += (double) laplacian * laplacian;
                count++;
            }
        }
        double mean = sum / count;
        return sumSquares / count - mean * mean;   // variance = E[L²] - (E[L])²
    }

    /**
     * Fraction of pixels that are clearly darker than the paper.
     * The paper brightness is the median pixel value, because most of any page is paper.
     */
    static double inkRatio(BufferedImage gray) {
        Raster r = gray.getRaster();
        int w = gray.getWidth();
        int h = gray.getHeight();
        long total = (long) w * h;

        // Brightness histogram -> median = paper colour.
        long[] histogram = new long[256];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                histogram[r.getSample(x, y, 0)]++;
            }
        }
        int paper = 0;
        long seen = 0;
        while (paper < 255 && seen + histogram[paper] < total / 2) {
            seen += histogram[paper];
            paper++;
        }

        int inkLevel = paper - INK_CONTRAST;
        long dark = 0;
        for (int level = 0; level < Math.max(0, inkLevel); level++) {
            dark += histogram[level];
        }
        return (double) dark / total;
    }

    /**
     * Grayscale copy, downscaled so the long edge is at most {@code maxLongEdge}.
     * Downscaling makes the blur score comparable between scans of different sizes
     * and keeps the check fast. Images are never upscaled.
     */
    static BufferedImage toGrayscale(BufferedImage src, int maxLongEdge) {
        double scale = Math.min(1.0, (double) maxLongEdge / Math.max(src.getWidth(), src.getHeight()));
        int w = Math.max(1, (int) Math.round(src.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(src.getHeight() * scale));
        BufferedImage gray = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = gray.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        return gray;
    }

    /**
     * Native resolution of the largest scanned image on the page, in dots per inch.
     * Assumes the scan fills the page (true for scanners and phone-scan apps).
     * Returns null for born-digital pages with no image (nothing to check).
     */
    public static Double effectiveDpi(PDPage page) throws IOException {
        PDResources resources = page.getResources();
        if (resources == null) {
            return null;
        }
        int largestLongEdgePx = 0;
        for (COSName name : resources.getXObjectNames()) {
            PDXObject xObject = resources.getXObject(name);
            if (xObject instanceof PDImageXObject image) {
                largestLongEdgePx = Math.max(largestLongEdgePx, Math.max(image.getWidth(), image.getHeight()));
            }
        }
        if (largestLongEdgePx == 0) {
            return null;
        }
        // PDF page sizes are in points; 72 points = 1 inch.
        float pageLongEdgeInches = Math.max(page.getMediaBox().getWidth(), page.getMediaBox().getHeight()) / 72f;
        return largestLongEdgePx / (double) pageLongEdgeInches;
    }
}
