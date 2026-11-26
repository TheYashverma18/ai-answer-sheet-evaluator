package com.evaluator.tools;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import javax.imageio.ImageIO;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Dev tool: renders every page of a PDF to PNG files, for checking output without a viewer.
 * Usage: {@code ./mvnw -q test-compile exec:java -Dexec.mainClass=com.evaluator.tools.PdfToPng
 * -Dexec.args="input.pdf outputFolder [dpi]"}
 */
public final class PdfToPng {

    private PdfToPng() {
    }

    public static void main(String[] args) throws Exception {
        Path pdf = Path.of(args[0]);
        Path outDir = Path.of(args[1]);
        float dpi = args.length > 2 ? Float.parseFloat(args[2]) : 100;
        Files.createDirectories(outDir);
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDFRenderer renderer = new PDFRenderer(doc);
            String base = pdf.getFileName().toString().replace(".pdf", "");
            for (int i = 0; i < doc.getNumberOfPages(); i++) {
                File out = outDir.resolve(base + "-p" + (i + 1) + ".png").toFile();
                ImageIO.write(renderer.renderImageWithDPI(i, dpi, ImageType.RGB), "png", out);
                System.out.println("Wrote " + out);
            }
        }
    }
}
