package com.evaluator.grading;

import com.evaluator.ai.AiCallExecutor;
import com.evaluator.ai.AiClient;
import com.evaluator.ai.AiClient.PageImage;
import com.evaluator.ai.AiClient.TranscriptionRequest;
import com.evaluator.ai.TranscriptMapper;
import com.evaluator.ai.dto.TranscriptionResponse;
import com.evaluator.db.TranscriptRepository;
import com.evaluator.db.TranscriptRepository.PageImageRow;
import com.evaluator.model.PageTranscript;
import com.evaluator.model.SheetJob;
import com.evaluator.pdf.ImageQualityChecker;
import com.evaluator.pdf.PageImageStore;
import com.evaluator.pdf.PdfOpenException;
import com.evaluator.pdf.PdfRenderer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Step A: transcribe and locate every answer on every page.
 *
 * <p>For each page: render it (or reuse the saved image), run the quality checks, and send it
 * to the AI, one page per call, or all pages in one call in whole-sheet mode. Each page's
 * result is saved immediately, keyed by file hash + page, so after a crash finished pages are
 * never sent again, and re-adding the same file never calls the API.
 *
 * <p>If the AI says a page is sideways, the image is rotated and that page is sent again once.
 */
public class TranscriptionService {

    private static final Logger log = LoggerFactory.getLogger(TranscriptionService.class);

    /**
     * What Step A found out about the sheet.
     *
     * @param badScanPages      pages rejected before the AI (too small, blank, low DPI, blurry)
     * @param lowLegibilityPages pages the AI found hard to read (below the legibility threshold)
     * @param wrongFile         no page looks like an answer sheet (e.g. the question paper was uploaded)
     */
    public record Outcome(int pageCount, List<Integer> badScanPages, List<Integer> lowLegibilityPages,
                          List<Integer> lowResolutionPages, boolean wrongFile, String studentName, String usn) {

        public boolean allPagesBad() {
            return pageCount > 0 && badScanPages.size() == pageCount;
        }
    }

    private final AiClient ai;
    private final AiCallExecutor executor;
    private final PdfRenderer renderer;
    private final PageImageStore images;
    private final ImageQualityChecker quality;
    private final TranscriptRepository transcripts;
    private final boolean wholeSheetMode;
    private final double legibilityThreshold;

    public TranscriptionService(AiClient ai, AiCallExecutor executor, PdfRenderer renderer, PageImageStore images,
                                ImageQualityChecker quality, TranscriptRepository transcripts,
                                boolean wholeSheetMode, double legibilityThreshold) {
        this.ai = ai;
        this.executor = executor;
        this.renderer = renderer;
        this.images = images;
        this.quality = quality;
        this.transcripts = transcripts;
        this.wholeSheetMode = wholeSheetMode;
        this.legibilityThreshold = legibilityThreshold;
    }

    public Outcome transcribe(SheetJob job, String questionHint) throws PdfOpenException, IOException {
        String sheetKey = sheetKey(job);
        List<Integer> badPages = new ArrayList<>();
        List<Integer> lowResPages = new ArrayList<>();
        List<PageImage> toSend = new ArrayList<>();
        int pageCount;

        // 1. Render + quality-check every page; collect the pages that still need the AI.
        try (PDDocument doc = PdfRenderer.open(Path.of(job.filePath()))) {
            pageCount = doc.getNumberOfPages();
            for (int i = 0; i < pageCount; i++) {
                int pageNo = i + 1;
                // The quality check is cheap, so it is re-run every time with the CURRENT
                // thresholds: a retry after changing settings must not reuse an old verdict.
                BufferedImage image = images.load(job.fileHash(), pageNo).orElse(null);
                if (image == null) {
                    image = renderer.renderPage(doc, i);
                }
                ImageQualityChecker.QualityReport report =
                        quality.check(image, ImageQualityChecker.effectiveDpi(doc.getPage(i)));
                Path file = images.save(job.fileHash(), pageNo, image);
                transcripts.savePageImage(new PageImageRow(job.fileHash(), pageNo, file.toString(),
                        image.getWidth(), image.getHeight(), report.ok(), report.reason()));
                if (!report.ok()) {
                    log.info("{} page {}: BAD_SCAN ({})", sheetKey, pageNo, report.reason());
                    badPages.add(pageNo);
                    continue;
                }
                if (report.lowResolution()) {
                    lowResPages.add(pageNo);
                }
                if (transcripts.findTranscript(job.fileHash(), pageNo).isPresent()) {
                    continue;   // already transcribed (cache): never call the API twice
                }
                toSend.add(new PageImage(pageNo, image));
            }
        }

        // 2. Ask the AI: all pages at once (whole-sheet mode) or one page per call.
        if (!toSend.isEmpty()) {
            if (wholeSheetMode) {
                transcribeAndSave(job, sheetKey, toSend, questionHint);
            } else {
                for (PageImage page : toSend) {
                    transcribeAndSave(job, sheetKey, List.of(page), questionHint);
                }
            }
        }

        // 3. Summarise from everything saved for this file (including earlier runs).
        List<PageTranscript> all = transcripts.findTranscripts(job.fileHash());
        List<Integer> lowLegibility = all.stream().filter(p -> p.legibility() < legibilityThreshold)
                .map(PageTranscript::page).toList();
        boolean wrongFile = !all.isEmpty() && all.stream().noneMatch(PageTranscript::answerSheet);
        PageTranscript first = all.stream().filter(p -> p.page() == 1).findFirst().orElse(null);
        return new Outcome(pageCount, badPages, lowLegibility, lowResPages, wrongFile,
                first == null ? null : first.studentName(), first == null ? null : first.usn());
    }

    private void transcribeAndSave(SheetJob job, String sheetKey, List<PageImage> pages, String hint) {
        TranscriptionResponse response = call(job, sheetKey, pages, hint);
        for (TranscriptionResponse.Page dto : response.pages()) {
            PageTranscript page = TranscriptMapper.toModel(dto);
            int pageNo = page.page();
            PageImage sent = pages.stream().filter(p -> p.pageNo() == pageNo).findFirst().orElse(null);
            if (sent == null) {
                log.warn("{}: AI returned page {} which was not sent; ignored", sheetKey, page.page());
                continue;
            }
            if (page.rotation() != 0) {
                // Sideways or upside down: rotate the image, save it (the PDF uses the same image)
                // and transcribe this page again so the boxes match the upright image.
                log.info("{} page {}: rotating {} degrees and re-running", sheetKey, page.page(), page.rotation());
                BufferedImage upright = PdfRenderer.rotateClockwise(sent.image(), page.rotation());
                images.save(job.fileHash(), page.page(), upright);
                TranscriptionResponse again = call(job, sheetKey, List.of(new PageImage(page.page(), upright)), hint);
                if (!again.pages().isEmpty()) {
                    PageTranscript second = TranscriptMapper.toModel(again.pages().get(0));
                    page = new PageTranscript(page.page(), 0, second.legibility(), second.answerSheet(),
                            second.studentName(), second.usn(), second.blocks());
                }
            }
            transcripts.saveTranscript(job.fileHash(), page);
        }
    }

    private TranscriptionResponse call(SheetJob job, String sheetKey, List<PageImage> pages, String hint) {
        TranscriptionRequest request = new TranscriptionRequest(sheetKey, pages, hint, 0);
        return executor.call("TRANSCRIBE", job.examId(), job.id(),
                tokens -> ai.transcribe(request.withMaxOutputTokens(tokens))).value();
    }

    /** File name without ".pdf"; the mock AI uses it to find fixtures. */
    static String sheetKey(SheetJob job) {
        String name = Path.of(job.filePath()).getFileName().toString();
        return name.toLowerCase().endsWith(".pdf") ? name.substring(0, name.length() - 4) : name;
    }
}
