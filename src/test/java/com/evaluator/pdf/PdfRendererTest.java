package com.evaluator.pdf;

import com.evaluator.model.Box;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PdfRendererTest {

    @Test
    void a4PageRendersAt200DpiAndIsDownscaledTo2000Px(@TempDir Path dir) throws Exception {
        Path pdf = dir.resolve("a4.pdf");
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage(PDRectangle.A4));
            doc.save(pdf.toFile());
        }
        PdfRenderer renderer = new PdfRenderer(200, 2000);

        try (PDDocument doc = PdfRenderer.open(pdf)) {
            BufferedImage img = renderer.renderPage(doc, 0);
            // A4 at 200 DPI is 1654 x 2339; the long edge is reduced to 2000.
            assertEquals(2000, img.getHeight());
            assertEquals(1414, img.getWidth(), 1);
        }
    }

    @Test
    void passwordProtectedPdfGivesAClearMessage(@TempDir Path dir) throws Exception {
        Path pdf = dir.resolve("locked.pdf");
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner", "secret", new AccessPermission());
            doc.protect(policy);
            doc.save(pdf.toFile());
        }

        PdfOpenException e = assertThrows(PdfOpenException.class, () -> PdfRenderer.open(pdf));
        assertTrue(e.getMessage().contains("password-protected"), e.getMessage());
    }

    @Test
    void corruptFileGivesAClearMessage(@TempDir Path dir) throws Exception {
        Path notPdf = dir.resolve("broken.pdf");
        Files.writeString(notPdf, "this is not a pdf");

        PdfOpenException e = assertThrows(PdfOpenException.class, () -> PdfRenderer.open(notPdf));
        assertTrue(e.getMessage().contains("damaged"), e.getMessage());
    }

    @Test
    void missingFileGivesAClearMessage(@TempDir Path dir) {
        PdfOpenException e = assertThrows(PdfOpenException.class, () -> PdfRenderer.open(dir.resolve("nope.pdf")));
        assertTrue(e.getMessage().startsWith("File not found"));
    }

    @Test
    void rotationSwapsWidthAndHeightForQuarterTurns() {
        BufferedImage landscape = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);

        assertEquals(200, PdfRenderer.rotateClockwise(landscape, 90).getWidth());
        assertEquals(300, PdfRenderer.rotateClockwise(landscape, 180).getWidth());
        assertEquals(300, PdfRenderer.rotateClockwise(landscape, 270).getHeight());
        assertTrue(landscape == PdfRenderer.rotateClockwise(landscape, 0), "0 degrees returns the same image");
    }

    @Test
    void rotating90MovesTheTopLeftCornerToTheTopRight() {
        BufferedImage img = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 20, 20);       // red square in the top-left corner
        g.dispose();

        BufferedImage rotated = PdfRenderer.rotateClockwise(img, 90);

        assertEquals(Color.RED.getRGB(), rotated.getRGB(rotated.getWidth() - 5, 5));
    }

    @Test
    void cropperCutsTheBoxWithPadding() {
        BufferedImage page = new BufferedImage(1000, 2000, BufferedImage.TYPE_INT_RGB);

        BufferedImage crop = ImageCropper.crop(page, new Box(100, 100, 200, 300), 5);

        assertNotNull(crop);
        assertEquals(210, crop.getWidth());    // (300 - 100) / 1000 * 1000 + 2 * 5
        assertEquals(210, crop.getHeight());   // (200 - 100) / 1000 * 2000 + 2 * 5
        assertNull(ImageCropper.crop(page, new Box(500, 0, 400, 10), 5), "invalid box gives no crop");
        assertNull(ImageCropper.crop(page, null, 5));
    }

    @Test
    void pageImageStoreRoundTrip(@TempDir Path dir) {
        PageImageStore store = new PageImageStore(dir);
        BufferedImage img = new BufferedImage(40, 60, BufferedImage.TYPE_INT_RGB);

        store.save("abc123", 2, img);

        assertEquals(60, store.load("abc123", 2).orElseThrow().getHeight());
        assertTrue(store.load("abc123", 3).isEmpty());
    }
}
