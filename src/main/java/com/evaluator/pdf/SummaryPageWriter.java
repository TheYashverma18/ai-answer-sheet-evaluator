package com.evaluator.pdf;

import com.evaluator.model.Flag;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.QuestionStatus;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

import java.awt.Color;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Page 1 of the annotated PDF: exam and student, the total, a marks table in question order
 * (with the pages where each answer was found), strengths, areas to improve, and a note if
 * the teacher changed any marks.
 */
class SummaryPageWriter {

    private static final float W = PDRectangle.A4.getWidth();
    private static final float H = PDRectangle.A4.getHeight();
    private static final float MARGIN = 48f;
    private static final float ROW = 20f;

    private final PdfFonts fonts;

    SummaryPageWriter(PdfFonts fonts) {
        this.fonts = fonts;
    }

    void write(PDDocument doc, SheetPdfInput in, SheetIndex index) throws IOException {
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        PDPageContentStream cs = new PDPageContentStream(doc, page);
        try {
            float y = drawHeader(cs, in);
            y = drawTotal(cs, in, index, y);

            // ---- marks table, in question-paper order ----
            float[] cols = {MARGIN, MARGIN + 70, MARGIN + 150, MARGIN + 230};   // Question | Marks | Page(s) | Notes
            y -= 8;
            tableHeader(cs, cols, y);
            y -= ROW;
            int row = 0;
            for (Question q : in.questions()) {
                if (y < MARGIN + 140) {
                    // Too many questions for one page: continue the table on a new page.
                    cs.close();
                    page = new PDPage(PDRectangle.A4);
                    doc.addPage(page);
                    cs = new PDPageContentStream(doc, page);
                    y = H - MARGIN;
                    tableHeader(cs, cols, y);
                    y -= ROW;
                }
                QuestionResult r = index.resultOrNotAttempted(q);
                tableRow(cs, cols, y, row++, q, r, index.pages(q.label()));
                y -= ROW;
            }

            y -= 18;
            y = bulletList(cs, "Strengths", in.strengths(), PdfDraw.GREEN, y);
            y = bulletList(cs, "Areas to improve", in.improvements(), PdfDraw.RED, y);

            if (in.teacherChangedMarks()) {
                y -= 4;
                PdfDraw.text(cs, "Note: some marks were changed by the teacher during review.",
                        fonts.bold(), 9, PdfDraw.ACCENT, MARGIN, y);
            }

            String footer = "AI-assisted marking, reviewed by the teacher  ·  Generated "
                    + LocalDate.now().format(DateTimeFormatter.ofPattern("d MMM yyyy"));
            PdfDraw.text(cs, footer, fonts.regular(), 7.5f, PdfDraw.MUTED, MARGIN, 28);
        } finally {
            cs.close();
        }
    }

    private float drawHeader(PDPageContentStream cs, SheetPdfInput in) throws IOException {
        // Coloured band with the title.
        cs.setNonStrokingColor(PdfDraw.ACCENT);
        cs.addRect(0, H - 86, W, 86);
        cs.fill();
        PdfDraw.text(cs, "Answer Sheet Evaluation", fonts.bold(), 20, Color.WHITE, MARGIN, H - 46);
        PdfDraw.text(cs, nonBlank(in.examName(), "Exam"), fonts.regular(), 11, new Color(225, 228, 255),
                MARGIN, H - 66);

        float y = H - 120;
        PdfDraw.text(cs, "Student", fonts.regular(), 9, PdfDraw.MUTED, MARGIN, y);
        PdfDraw.text(cs, "USN", fonts.regular(), 9, PdfDraw.MUTED, MARGIN + 260, y);
        y -= 16;
        PdfDraw.text(cs, nonBlank(in.studentName(), "(name not given)"), fonts.bold(), 13, PdfDraw.INK, MARGIN, y);
        PdfDraw.text(cs, nonBlank(in.usn(), "-"), fonts.bold(), 13, PdfDraw.INK, MARGIN + 260, y);
        return y - 28;
    }

    private float drawTotal(PDPageContentStream cs, SheetPdfInput in, SheetIndex index, float y) throws IOException {
        double awarded = 0;
        double max = 0;
        for (Question q : in.questions()) {
            awarded += index.resultOrNotAttempted(q).awarded();
            max += q.maxMarks();
        }
        // Rounded box with the total.
        float boxH = 64;
        cs.setNonStrokingColor(PdfDraw.COLUMN_BG);
        cs.addRect(MARGIN, y - boxH, W - 2 * MARGIN, boxH);
        cs.fill();
        PdfDraw.text(cs, "Total", fonts.regular(), 10, PdfDraw.MUTED, MARGIN + 16, y - 22);
        String total = PdfDraw.marks(awarded) + " / " + PdfDraw.marks(max);
        PdfDraw.text(cs, total, fonts.bold(), 26, PdfDraw.INK, MARGIN + 16, y - 52);
        if (max > 0) {
            String pct = Math.round(awarded * 100 / max) + "%";
            float w = PdfFonts.width(pct, fonts.bold(), 22);
            PdfDraw.text(cs, pct, fonts.bold(), 22, PdfDraw.ACCENT, W - MARGIN - 16 - w, y - 46);
        }
        return y - boxH - 16;
    }

    private void tableHeader(PDPageContentStream cs, float[] cols, float y) throws IOException {
        String[] titles = {"Question", "Marks", "Found on page", "Notes"};
        for (int i = 0; i < titles.length; i++) {
            PdfDraw.text(cs, titles[i], fonts.bold(), 9, PdfDraw.MUTED, cols[i], y);
        }
        cs.setStrokingColor(PdfDraw.RULE);
        cs.setLineWidth(0.8f);
        cs.moveTo(MARGIN, y - 6);
        cs.lineTo(W - MARGIN, y - 6);
        cs.stroke();
    }

    private void tableRow(PDPageContentStream cs, float[] cols, float y, int row, Question q, QuestionResult r,
                          List<Integer> pages) throws IOException {
        if (row % 2 == 1) {
            cs.setNonStrokingColor(PdfDraw.COLUMN_BG);
            cs.addRect(MARGIN - 4, y - 6, W - 2 * MARGIN + 8, ROW);
            cs.fill();
        }
        boolean notAttempted = r.status() == QuestionStatus.NOT_ATTEMPTED;
        Color marksColor = notAttempted ? PdfDraw.MUTED : (r.fullMarks() ? PdfDraw.GREEN : PdfDraw.RED);
        PdfDraw.text(cs, "Q" + q.label(), fonts.bold(), 10, PdfDraw.INK, cols[0], y);
        PdfDraw.text(cs, PdfDraw.marks(r.awarded()) + " / " + PdfDraw.marks(q.maxMarks()), fonts.bold(), 10,
                marksColor, cols[1], y);
        String pageText = pages.isEmpty() ? "-" : pages.stream().map(String::valueOf).collect(Collectors.joining(", "));
        PdfDraw.text(cs, pageText, fonts.regular(), 10, PdfDraw.INK, cols[2], y);
        PdfDraw.text(cs, notes(r), fonts.regular(), 9, PdfDraw.MUTED, cols[3], y);
    }

    /** Short notes for the table: "Not attempted", "Alternative answer", ... */
    private static String notes(QuestionResult r) {
        List<String> notes = new ArrayList<>();
        if (r.status() == QuestionStatus.NOT_ATTEMPTED) {
            notes.add("Not attempted");
        }
        if (r.status() == QuestionStatus.NEEDS_MANUAL_CHECK) {
            notes.add("Checked manually");
        }
        if (r.alternativeAnswer()) {
            notes.add("Valid alternative method");
        }
        if (r.flags().contains(Flag.ANSWERED_TWICE)) {
            notes.add("Answered twice: best attempt counted");
        }
        if (r.teacherEdited()) {
            notes.add("Adjusted by teacher");
        }
        return String.join(" · ", notes);
    }

    private float bulletList(PDPageContentStream cs, String title, List<String> items, Color dot, float y)
            throws IOException {
        if (items == null || items.isEmpty()) {
            return y;
        }
        PdfDraw.text(cs, title, fonts.bold(), 11, PdfDraw.INK, MARGIN, y);
        y -= 16;
        for (String item : items.stream().limit(3).toList()) {
            cs.setNonStrokingColor(dot);
            PdfDraw.circle(cs, MARGIN + 3, y + 3, 2.4f);
            cs.fill();
            for (String line : TextWrapper.wrap(item, fonts.regular(), 10, W - 2 * MARGIN - 14)) {
                PdfDraw.text(cs, line, fonts.regular(), 10, PdfDraw.INK, MARGIN + 12, y);
                y -= 13;
            }
            y -= 3;
        }
        return y - 10;
    }

    private static String nonBlank(String s, String fallback) {
        return (s == null || s.isBlank()) ? fallback : s;
    }
}
