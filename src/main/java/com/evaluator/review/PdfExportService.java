package com.evaluator.review;

import com.evaluator.model.PageTranscript;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import com.evaluator.pdf.AnnotatedPdfWriter;
import com.evaluator.pdf.PageImageStore;
import com.evaluator.pdf.PdfOpenException;
import com.evaluator.pdf.PdfRenderer;
import com.evaluator.pdf.SheetPdfInput;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Builds annotated PDFs from what is stored in the database: the saved page images (the same
 * ones Gemini saw), transcripts, results and the teacher's edits.
 */
public class PdfExportService {

    private static final Logger log = LoggerFactory.getLogger(PdfExportService.class);

    /** Result of a "generate all" run. */
    public record Report(int written, List<String> failures) {
    }

    private final ReviewService review;
    private final PageImageStore images;
    private final PdfRenderer renderer;
    private final AnnotatedPdfWriter writer = new AnnotatedPdfWriter();

    public PdfExportService(ReviewService review, PageImageStore images, PdfRenderer renderer) {
        this.review = review;
        this.images = images;
        this.renderer = renderer;
    }

    /** Writes {@code <USN>_<Name>_checked.pdf} into {@code outDir} and returns its path. */
    public Path export(long sheetId, Path outDir) throws IOException, PdfOpenException {
        ReviewService.SheetView view = review.load(sheetId);
        SheetJob job = view.job();
        SheetPdfInput input = new SheetPdfInput(view.exam().name(), job.studentName(), job.usn(),
                view.rubric().questions(), view.results(), pages(view), view.blockQuestions(),
                view.summary().strengths(), view.summary().improvements(), job.teacherEdited());
        Path out = outDir.resolve(AnnotatedPdfWriter.outputFileName(job.usn(), job.studentName()));
        writer.write(input, out);
        log.info("Wrote {}", out);
        return out;
    }

    /** Writes the PDF of every approved sheet of the exam. Progress is reported as (done, total). */
    public Report exportApproved(long examId, Path outDir, BiConsumer<Integer, Integer> progress) {
        List<ReviewService.InboxRow> approved = review.inbox(examId).stream()
                .filter(r -> r.job().status() == SheetStatus.APPROVED).toList();
        int written = 0;
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < approved.size(); i++) {
            SheetJob job = approved.get(i).job();
            try {
                export(job.id(), outDir);
                written++;
            } catch (Exception e) {
                log.warn("PDF failed for sheet {}", job.id(), e);
                failures.add(job.displayName() + ": " + e.getMessage());
            }
            progress.accept(i + 1, approved.size());
        }
        return new Report(written, failures);
    }

    /** Every page of the sheet with its blocks. Uses the saved images; re-renders if one is missing. */
    private List<SheetPdfInput.PageInput> pages(ReviewService.SheetView view) throws IOException, PdfOpenException {
        SheetJob job = view.job();
        int pageCount = Math.max(job.pageCount(), view.pages().stream().mapToInt(PageTranscript::page).max().orElse(0));
        List<SheetPdfInput.PageInput> pages = new ArrayList<>();
        PDDocument doc = null;
        try {
            for (int pageNo = 1; pageNo <= pageCount; pageNo++) {
                BufferedImage image = images.load(job.fileHash(), pageNo).orElse(null);
                if (image == null) {
                    if (doc == null) {
                        doc = PdfRenderer.open(Path.of(job.filePath()));
                    }
                    image = renderer.renderPage(doc, pageNo - 1);
                }
                int n = pageNo;
                List<com.evaluator.model.AnswerBlock> blocks = view.pages().stream()
                        .filter(p -> p.page() == n).findFirst()
                        .map(PageTranscript::blocks).orElse(List.of());
                pages.add(new SheetPdfInput.PageInput(pageNo, image, blocks));
            }
        } finally {
            if (doc != null) {
                doc.close();
            }
        }
        return pages;
    }
}
