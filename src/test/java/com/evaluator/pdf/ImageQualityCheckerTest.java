package com.evaluator.pdf;

import com.evaluator.config.AppConfig;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImageQualityCheckerTest {

    /** Uses the real defaults from config.properties.example, so the default threshold is tested too. */
    private final ImageQualityChecker checker =
            new ImageQualityChecker(ImageQualityChecker.Thresholds.from(AppConfig.load(null)));

    @Test
    void sharpPagePassesAllChecks() {
        ImageQualityChecker.QualityReport report = checker.check(SampleImages.sharpPage(), 300.0);

        System.out.printf("sharp page: blur score %.1f, ink %.4f%n", report.blurScore(), report.inkRatio());
        assertTrue(report.ok(), "sharp page should pass, but: " + report.reason());
        assertNull(report.reason());
    }

    @Test
    void blurredCopyOfTheSamePageIsBadScan() {
        BufferedImage sharp = SampleImages.sharpPage();
        BufferedImage blurred = SampleImages.blur(sharp, 4.0);

        ImageQualityChecker.QualityReport report = checker.check(blurred, 300.0);

        System.out.printf("blurred page: blur score %.1f, ink %.4f%n", report.blurScore(), report.inkRatio());
        assertFalse(report.ok(), "a blurred page must be marked BAD_SCAN");
        assertTrue(report.reason().contains("blurry"), report.reason());
        // Same size, same resolution, same text: only the sharpness differs.
        assertTrue(checker.blurScore(sharp) > 5 * report.blurScore(), "sharp should score far higher than blurred");
    }

    @Test
    void moreBlurGivesALowerScore() {
        BufferedImage sharp = SampleImages.sharpPage();
        double s0 = checker.blurScore(sharp);
        double s1 = checker.blurScore(SampleImages.blur(sharp, 1.5));
        double s2 = checker.blurScore(SampleImages.blur(sharp, 4.0));

        assertTrue(s0 > s1 && s1 > s2, "scores should fall as blur rises: " + s0 + ", " + s1 + ", " + s2);
    }

    @Test
    void blankPageIsRejected() {
        ImageQualityChecker.QualityReport report = checker.check(SampleImages.blankPage(), null);

        assertFalse(report.ok());
        assertEquals("Page is almost blank", report.reason());
    }

    @Test
    void tooSmallPageIsRejected() {
        BufferedImage small = ImageQualityChecker.toGrayscale(SampleImages.sharpPage(), 800); // 566 x 800

        ImageQualityChecker.QualityReport report = checker.check(small, null);

        assertFalse(report.ok());
        assertTrue(report.reason().startsWith("Page image too small"), report.reason());
    }

    @Test
    void veryLowResolutionScanIsRejectedEvenThoughItRendersLarge() {
        // Rendering upscales, so the rendered image is big and sharp-looking; only the
        // embedded scan's DPI reveals the problem.
        ImageQualityChecker.QualityReport report = checker.check(SampleImages.sharpPage(), 30.0);

        assertFalse(report.ok());
        assertTrue(report.reason().startsWith("Scan resolution too low"), report.reason());
    }

    @Test
    void phoneScanAround60DpiIsGradedButFlagged() {
        // Real phone-scanner PDFs are often about 58 DPI and still readable (big handwriting).
        ImageQualityChecker.QualityReport report = checker.check(SampleImages.sharpPage(), 58.0);

        assertTrue(report.ok(), "readable: must not be rejected");
        assertTrue(report.lowResolution(), "but flagged: rescan recommended");
    }

    @Test
    void effectiveDpiIsReadFromTheScannedImageInsideThePdf() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);   // 595 x 842 points = 8.27 x 11.69 inches
            doc.addPage(page);
            // A 72-DPI scan of an A4 page is about 595 x 842 pixels.
            BufferedImage lowRes = ImageQualityChecker.toGrayscale(SampleImages.sharpPage(), 842);
            PDImageXObject image = LosslessFactory.createFromImage(doc, lowRes);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(image, 0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
            }

            Double dpi = ImageQualityChecker.effectiveDpi(page);

            assertEquals(72.0, dpi, 1.0);
        }
    }

    @Test
    void pageWithoutScannedImageHasNoDpi() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);

            assertNull(ImageQualityChecker.effectiveDpi(page));
        }
    }
}
