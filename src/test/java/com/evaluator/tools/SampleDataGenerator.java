package com.evaluator.tools;

import com.evaluator.config.AppConfig;
import com.evaluator.model.DiagramInfo;
import com.evaluator.model.PageTranscript;
import com.evaluator.model.Question;
import com.evaluator.pdf.AnnotatedPdfWriter;
import com.evaluator.pdf.ImageQualityChecker;
import com.evaluator.pdf.PdfFonts;
import com.evaluator.pdf.PdfRenderer;
import com.evaluator.pdf.SampleImages;
import com.evaluator.pdf.SheetPdfInput;
import com.evaluator.pdf.TextWrapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

/**
 * Regenerates everything in {@code sample-data/} from the JSON fixtures:
 * <ul>
 *   <li>{@code sheets/*.pdf}: "scanned" handwritten answer sheets (fake handwriting drawn
 *       exactly inside the fixture boxes)</li>
 *   <li>{@code exam/question-paper.pdf} and {@code exam/answer-key.pdf}</li>
 *   <li>{@code annotated-example/*_checked.pdf}: the annotated output, produced through the
 *       real renderer, quality checker and PDF writer</li>
 * </ul>
 * Run with: {@code ./mvnw -q test-compile exec:java}
 */
public final class SampleDataGenerator {

    static final String EXAM_NAME = "Data Structures & OOP: Internal Test 1";
    private static final Path OUT = Path.of("sample-data");

    private SampleDataGenerator() {
    }

    public static void main(String[] args) throws Exception {
        AppConfig config = AppConfig.load(null);
        List<String> sheetKeys = sheetKeys();

        // 1. Fake scanned answer sheets.
        for (String key : sheetKeys) {
            writeSheetPdf(key, OUT.resolve("sheets").resolve(key + ".pdf"));
        }
        // 2. Question paper and answer key.
        writeQuestionPaper(OUT.resolve("exam").resolve("question-paper.pdf"));
        writeAnswerKey(OUT.resolve("exam").resolve("answer-key.pdf"));

        // 3. Annotated output, through the same renderer the real pipeline uses.
        PdfRenderer renderer = new PdfRenderer(config.renderDpi(), config.renderMaxLongEdge());
        ImageQualityChecker checker = new ImageQualityChecker(ImageQualityChecker.Thresholds.from(config));
        for (String key : sheetKeys) {
            List<BufferedImage> images = new ArrayList<>();
            try (PDDocument doc = PdfRenderer.open(OUT.resolve("sheets").resolve(key + ".pdf"))) {
                for (int i = 0; i < doc.getNumberOfPages(); i++) {
                    BufferedImage img = renderer.renderPage(doc, i);
                    ImageQualityChecker.QualityReport q = checker.check(img,
                            ImageQualityChecker.effectiveDpi(doc.getPage(i)));
                    System.out.printf("%s page %d: %dx%d, blur %.0f, %s%n", key, i + 1, img.getWidth(),
                            img.getHeight(), q.blurScore(), q.ok() ? "OK" : "BAD_SCAN (" + q.reason() + ")");
                    images.add(img);
                }
            }
            SheetPdfInput input = FixtureSheets.build(EXAM_NAME, key, images);
            Path out = OUT.resolve("annotated-example")
                    .resolve(AnnotatedPdfWriter.outputFileName(input.usn(), input.studentName()));
            new AnnotatedPdfWriter().write(input, out);
            System.out.println("Wrote " + out);
        }
    }

    static List<String> sheetKeys() throws IOException {
        try (Stream<Path> dirs = Files.list(FixtureSheets.FIXTURES.resolve("sheets"))) {
            return dirs.filter(Files::isDirectory).map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    /** Page images for a fixture sheet. Meera's sheet is made faint and slightly blurred. */
    public static List<BufferedImage> pageImages(String sheetKey) {
        String[] parts = sheetKey.split("_", 2);
        String name = parts.length > 1 ? parts[1].replace('_', ' ') : "";
        List<BufferedImage> images = new ArrayList<>();
        for (PageTranscript page : FixtureSheets.transcripts(sheetKey)) {
            BufferedImage img = HandwrittenPageRenderer.render(page, name, parts[0], sheetKey.hashCode());
            if (sheetKey.contains("Meera")) {
                // Faint and soft, but still passing the pre-check, so the AI's low
                // legibility score (0.32 in the fixture) is what flags it.
                img = SampleImages.blur(fade(img, 0.3f), 1.0);
            }
            images.add(img);
        }
        return images;
    }

    private static void writeSheetPdf(String sheetKey, Path out) throws IOException {
        Files.createDirectories(out.getParent());
        try (PDDocument doc = new PDDocument()) {
            for (BufferedImage img : pageImages(sheetKey)) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.drawImage(JPEGFactory.createFromImage(doc, img, 0.8f), 0, 0,
                            PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
                }
            }
            Files.deleteIfExists(out);
            doc.save(out.toFile());
        }
        System.out.println("Wrote " + out);
    }

    /** Blends the image towards white (a faint, washed-out scan). */
    private static BufferedImage fade(BufferedImage src, float amount) {
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < src.getHeight(); y++) {
            for (int x = 0; x < src.getWidth(); x++) {
                int rgb = src.getRGB(x, y);
                int r = (int) (((rgb >> 16) & 0xff) * (1 - amount) + 255 * amount);
                int g = (int) (((rgb >> 8) & 0xff) * (1 - amount) + 255 * amount);
                int b = (int) ((rgb & 0xff) * (1 - amount) + 255 * amount);
                out.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        return out;
    }

    // ---- question paper and answer key ----------------------------------------------------

    private static void writeQuestionPaper(Path out) throws IOException {
        Files.createDirectories(out.getParent());
        try (PDDocument doc = new PDDocument()) {
            PdfFonts fonts = PdfFonts.load(doc);
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                float y = 780;
                y = line(cs, fonts.bold(), 16, EXAM_NAME, y, 26);
                y = line(cs, fonts.regular(), 10, "Max marks: 25    Time: 1 hour    Answer all questions.", y, 30);
                for (Question q : FixtureSheets.rubric()) {
                    String label = q.subPart().isEmpty() ? q.number() + "." : q.number() + "(" + q.subPart() + ")";
                    String text = label + "  " + q.text() + "  [" + (int) q.maxMarks() + " marks]";
                    for (String l : TextWrapper.wrap(text, fonts.regular(), 11, 480)) {
                        y = line(cs, fonts.regular(), 11, l, y, 16);
                    }
                    y -= 10;
                }
            }
            Files.deleteIfExists(out);
            doc.save(out.toFile());
        }
        System.out.println("Wrote " + out);
    }

    private static void writeAnswerKey(Path out) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PdfFonts fonts = PdfFonts.load(doc);
            // Page 1: typed model answers.
            PDPage p1 = new PDPage(PDRectangle.A4);
            doc.addPage(p1);
            String[] answers = {
                    "1. Polymorphism: one interface, many forms. Overloading = same name, different parameters, "
                            + "resolved at compile time. Overriding = subclass redefines a parent method, resolved at "
                            + "runtime. Example: Shape s = new Circle(); s.draw();",
                    "2. Average rotational latency = 1/2 x 60/RPM = 1/2 x 60/7200 = 1/2 x 0.00833 s = 4.17 ms.",
                    "3. Recursive: reverse(head): if head == null or head.next == null return head; "
                            + "rest = reverse(head.next); head.next.next = head; head.next = null; return rest. O(n) time.",
                    "4. See diagram on page 2.",
                    "5(a). A stack is a linear data structure that follows LIFO order.",
                    "5(b). Any two: undo/redo, function call stack, expression evaluation, backtracking."
            };
            try (PDPageContentStream cs = new PDPageContentStream(doc, p1)) {
                float y = 780;
                y = line(cs, fonts.bold(), 16, "Answer key: " + EXAM_NAME, y, 30);
                for (String a : answers) {
                    for (String l : TextWrapper.wrap(a, fonts.regular(), 11, 480)) {
                        y = line(cs, fonts.regular(), 11, l, y, 16);
                    }
                    y -= 10;
                }
            }
            // Page 2: the reference BST drawn inside the box the rubric fixture points to
            // (referenceDiagramBox [120, 200, 480, 800] on page 2).
            BufferedImage img = new BufferedImage(HandwrittenPageRenderer.WIDTH, HandwrittenPageRenderer.HEIGHT,
                    BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, img.getWidth(), img.getHeight());
            g.setColor(Color.BLACK);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 40));
            g.drawString("4. Final binary search tree", 140, 160);
            DiagramInfo bst = new DiagramInfo("binary search tree",
                    List.of("50", "30", "70", "20", "40", "60", "80"),
                    List.of("50 -> 30", "50 -> 70", "30 -> 20", "30 -> 40", "70 -> 60", "70 -> 80"),
                    List.of("Fig: BST after inserting 50, 30, 70, 20, 40, 60, 80"));
            HandwrittenPageRenderer.drawTree(g, bst, 283, 240, 1131, 960, new Random(4));
            g.dispose();
            PDPage p2 = new PDPage(PDRectangle.A4);
            doc.addPage(p2);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p2)) {
                cs.drawImage(JPEGFactory.createFromImage(doc, img, 0.85f), 0, 0,
                        PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
            }
            Files.deleteIfExists(out);
            doc.save(out.toFile());
        }
        System.out.println("Wrote " + out);
    }

    private static float line(PDPageContentStream cs, PDFont font, float size, String text, float y, float step)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(56, y);
        cs.showText(PdfFonts.safe(text, font));
        cs.endText();
        return y - step;
    }
}
