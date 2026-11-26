package com.evaluator.pdf;

import com.evaluator.model.AnswerBlock;
import com.evaluator.model.AnswerError;
import com.evaluator.model.Box;
import com.evaluator.model.ContentItem;
import com.evaluator.model.ContentType;
import com.evaluator.model.ErrorKind;
import com.evaluator.model.QuestionResult;
import com.evaluator.pdf.CoordinateMapper.PdfRect;
import com.evaluator.pdf.CoordinateMapper.PixelRect;
import com.evaluator.pdf.FeedbackColumnLayout.Placed;
import com.evaluator.pdf.SheetIndex.ItemRef;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Writes the annotated answer sheet: a summary page, then every page of the student's own
 * sheet with marks, highlights and a feedback column.
 *
 * <pre>
 *  +---------------------------+-----------+
 *  |                           | Page 2    |
 *  |  student's page image     | Q4 · 3/5  |
 *  |   (3.5/5)  red highlight  | (1) 40 and|
 *  |            + marker (1)   |  60 are...|
 *  |                           |           |
 *  |            ^ (2)          | (2) No ...|
 *  |                           | Marks: 6/10
 *  +---------------------------+-----------+
 *     image width                 +40%
 * </pre>
 *
 * The page image is exactly the image Gemini saw, so its box coordinates line up.
 * Every conversion from box to PDF position goes through {@link CoordinateMapper}.
 */
public class AnnotatedPdfWriter {

    /** The page image is drawn this tall (A4 height), whatever its pixel size. */
    static final float PAGE_HEIGHT = PDRectangle.A4.getHeight();
    /** Feedback column width as a fraction of the image width. */
    static final float COLUMN_RATIO = 0.40f;

    private static final float COL_PAD = 10f;
    private static final float COL_TOP = 40f;            // space for the column title
    private static final float COL_BOTTOM = 34f;         // space for the page total
    private static final float ENTRY_GAP = 6f;
    private static final float ENTRY_SIZE = 8.5f;
    private static final float ENTRY_LINE = 10.8f;
    private static final float HEADER_SIZE = 10f;
    private static final float NOTE_SIZE = 8f;
    private static final float NOTE_LINE = 9.8f;
    private static final float BADGE_R = 6.5f;
    private static final float CIRCLE_R = 15f;
    private static final int HIGHLIGHT_PAD_PX = 6;
    private static final float HIGHLIGHT_ALPHA = 0.18f;
    /** A pixel darker than this counts as writing when looking for a free margin spot. */
    private static final int WRITING_LEVEL = 100;

    /**
     * Builds the whole PDF and saves it to {@code out}.
     */
    public void write(SheetPdfInput in, Path out) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PdfFonts fonts = PdfFonts.load(doc);
            SheetIndex index = new SheetIndex(in);
            new SummaryPageWriter(fonts).write(doc, in, index);
            for (SheetPdfInput.PageInput page : in.pages()) {
                writePage(doc, fonts, in, index, page);
            }
            Path folder = out.toAbsolutePath().getParent();
            Files.createDirectories(folder);
            // Save to a temporary file first, then move it into place: a crash or a full disk
            // never leaves a half-written PDF with the real name.
            Path temp = Files.createTempFile(folder, "writing-", ".pdf.tmp");
            try {
                doc.save(temp.toFile());
                Files.move(temp, out, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temp);
            }
        }
    }

    /** "1RV23CS001_Asha_Rao_checked.pdf", with characters that aren't allowed in file names removed. */
    public static String outputFileName(String usn, String name) {
        String base = (blank(usn) ? "NO-USN" : usn) + "_" + (blank(name) ? "Unknown" : name);
        return base.trim().replaceAll("[\\\\/:*?\"<>|]", "").replaceAll("\\s+", "_") + "_checked.pdf";
    }

    // =====================================================================================
    // One page
    // =====================================================================================

    /** Page geometry: image size in points and where the column starts. */
    private record Geometry(BufferedImage image, float scale, float imageWidth, float columnX,
                            float columnWidth, float pageWidth) {

        static Geometry of(BufferedImage image) {
            float scale = PAGE_HEIGHT / image.getHeight();    // points per pixel
            float imageWidth = image.getWidth() * scale;
            float columnWidth = imageWidth * COLUMN_RATIO;
            return new Geometry(image, scale, imageWidth, imageWidth, columnWidth, imageWidth + columnWidth);
        }

        PdfRect pdf(Box box, int paddingPx) {
            return CoordinateMapper.boxToPdf(box, image.getWidth(), image.getHeight(), paddingPx, scale, PAGE_HEIGHT);
        }

        PixelRect px(Box box) {
            return CoordinateMapper.toPixels(box, image.getWidth(), image.getHeight());
        }

        /** Distance from the top of the page, in points, of a PDF y coordinate. */
        float fromTop(float pdfY) {
            return PAGE_HEIGHT - pdfY;
        }
    }

    /** Something drawn on the page image for one error. */
    private record Marker(int number, ErrorKind kind, List<PdfRect> rects, boolean diagram,
                          float badgeX, float badgeY) {
    }

    /** A score circle in the margin. */
    private record ScoreCircle(float cx, float cy, QuestionResult result) {
    }

    /** One entry of the feedback column, before layout. */
    private record ColumnEntry(String id, boolean header, QuestionResult result, String label,
                               boolean continued, AnswerError error, int number, List<String> lines,
                               float desiredTop, float height) {
    }

    private void writePage(PDDocument doc, PdfFonts fonts, SheetPdfInput in, SheetIndex index,
                           SheetPdfInput.PageInput page) throws IOException {
        Geometry g = Geometry.of(page.image());
        float textWidth = g.columnWidth() - 2 * COL_PAD;

        List<Marker> markers = new ArrayList<>();
        List<ScoreCircle> circles = new ArrayList<>();
        List<ColumnEntry> entries = new ArrayList<>();
        List<PixelRect> occupied = occupiedRects(g, page);
        Map<String, Integer> badgesPerItem = new HashMap<>();
        int nextNumber = 1;
        double pageAwarded = 0;
        double pageMax = 0;

        for (Map.Entry<String, List<AnswerBlock>> q : questionsOnPage(in, page).entrySet()) {
            String label = q.getKey();
            Optional<QuestionResult> maybeResult = index.result(label);
            if (maybeResult.isEmpty()) {
                continue;   // block assigned to a question that has no result yet
            }
            QuestionResult result = maybeResult.get();
            boolean isStart = index.startPage(label) == page.pageNo();
            Box firstBox = firstValidBox(q.getValue());
            float headerTop = firstBox == null ? 0 : g.fromTop(g.pdf(firstBox, 0).top());

            if (isStart) {
                pageAwarded += result.awarded();
                pageMax += result.maxMarks();
                if (firstBox != null) {
                    findCircleSpot(g, firstBox, occupied).ifPresent(spot -> {
                        circles.add(new ScoreCircle(spot[0], spot[1], result));
                        occupied.add(new PixelRect(Math.round(spot[2]), Math.round(spot[3]),
                                Math.round(spot[4]), Math.round(spot[4])));
                    });
                }
            }

            // Header entry: "Q1 · 4 / 5", plus the AI's one-line feedback on the start page.
            List<String> headerLines = isStart && !result.feedback().isBlank()
                    ? TextWrapper.wrap(result.feedback(), fonts.regular(), NOTE_SIZE, textWidth)
                    : List.of();
            float headerHeight = HEADER_SIZE + 4 + headerLines.size() * NOTE_LINE;
            entries.add(new ColumnEntry("h-" + label, true, result, label, !isStart, null, 0,
                    headerLines, headerTop, headerHeight));

            // Error entries for this question, in order of where their marker is on the page.
            List<PendingError> pending = new ArrayList<>();
            for (AnswerError error : result.errors()) {
                placeError(error, label, page.pageNo(), isStart, index, g, headerTop).ifPresent(pending::add);
            }
            pending.sort(Comparator.comparingDouble(PendingError::desiredTop));
            for (PendingError p : pending) {
                int number = nextNumber++;
                String text = p.error().comment() + deductionText(p.error().deduction());
                List<String> lines = TextWrapper.wrap(text, fonts.regular(), ENTRY_SIZE,
                        textWidth - 2 * BADGE_R - 5);
                float height = Math.max(2 * BADGE_R, lines.size() * ENTRY_LINE);
                entries.add(new ColumnEntry("e-" + number, false, result, label, false, p.error(), number,
                        lines, p.desiredTop(), height));
                if (!p.rects().isEmpty()) {
                    markers.add(markerFor(number, p, g, badgesPerItem, label));
                }
            }
        }

        // Lay out the column. Desired positions are relative to the page top; the layout works
        // relative to the top of the column's entry area.
        List<FeedbackColumnLayout.Entry> layoutEntries = entries.stream()
                .map(e -> new FeedbackColumnLayout.Entry(e.id(), Math.max(0, e.desiredTop() - COL_TOP), e.height()))
                .toList();
        float columnHeight = PAGE_HEIGHT - COL_TOP - COL_BOTTOM;
        float overflowHeight = PAGE_HEIGHT - 2 * COL_TOP;
        FeedbackColumnLayout.Result layout = FeedbackColumnLayout.layout(layoutEntries, columnHeight,
                overflowHeight, ENTRY_GAP);
        Map<String, ColumnEntry> byId = new LinkedHashMap<>();
        entries.forEach(e -> byId.put(e.id(), e));

        // ---- draw the image page ----
        PDPage pdPage = new PDPage(new PDRectangle(g.pageWidth(), PAGE_HEIGHT));
        doc.addPage(pdPage);
        PDImageXObject pdImage = JPEGFactory.createFromImage(doc, page.image(), 0.85f);
        try (PDPageContentStream cs = new PDPageContentStream(doc, pdPage)) {
            cs.drawImage(pdImage, 0, 0, g.imageWidth(), PAGE_HEIGHT);
            drawMarkers(cs, fonts, markers);
            drawCircles(cs, fonts, circles);
            drawColumnBackground(cs, g.columnX(), g.columnWidth());
            PdfDraw.text(cs, "Page " + page.pageNo() + "  ·  Feedback", fonts.bold(), 10, PdfDraw.INK,
                    g.columnX() + COL_PAD, PAGE_HEIGHT - 24);
            for (Placed placed : layout.onPage()) {
                drawEntry(cs, fonts, byId.get(placed.entry().id()), g.columnX() + COL_PAD, textWidth,
                        COL_TOP + placed.top());
            }
            if (pageMax > 0) {
                String total = "Marks on this page: " + PdfDraw.marks(pageAwarded) + " / " + PdfDraw.marks(pageMax);
                PdfDraw.text(cs, total, fonts.bold(), 9, PdfDraw.INK, g.columnX() + COL_PAD, 16);
            }
        }

        // ---- extra feedback pages if the column overflowed ----
        for (List<Placed> overflowPage : layout.overflowPages()) {
            PDPage extra = new PDPage(new PDRectangle(g.pageWidth(), PAGE_HEIGHT));
            doc.addPage(extra);
            try (PDPageContentStream cs = new PDPageContentStream(doc, extra)) {
                PdfDraw.text(cs, "Page " + page.pageNo() + "  ·  Feedback (continued)", fonts.bold(), 10,
                        PdfDraw.INK, COL_PAD + 30, PAGE_HEIGHT - 24);
                for (Placed placed : overflowPage) {
                    drawEntry(cs, fonts, byId.get(placed.entry().id()), COL_PAD + 30, textWidth,
                            COL_TOP + placed.top());
                }
            }
        }
    }

    // =====================================================================================
    // Deciding what goes where
    // =====================================================================================

    /** Questions with blocks on this page, top to bottom, each with its blocks on this page. */
    private static Map<String, List<AnswerBlock>> questionsOnPage(SheetPdfInput in, SheetPdfInput.PageInput page) {
        List<AnswerBlock> sorted = new ArrayList<>(page.blocks());
        sorted.sort(Comparator.comparingInt(SheetIndex::topOf));
        Map<String, List<AnswerBlock>> result = new LinkedHashMap<>();
        for (AnswerBlock block : sorted) {
            String label = in.blockQuestions().get(block.id());
            if (label != null) {
                result.computeIfAbsent(label, k -> new ArrayList<>()).add(block);
            }
        }
        return result;
    }

    /** An error assigned to this page, with the rectangles to mark (empty = list only). */
    private record PendingError(AnswerError error, List<PdfRect> rects, boolean diagram, String firstItemId,
                                float desiredTop) {
    }

    /**
     * Decides whether an error is shown on this page, and where its marker goes.
     * WRONG: highlighted on the page(s) where its items are.
     * MISSING: a caret at the end of the answer.
     * If neither can be drawn (missing/invalid boxes), it is listed without a marker under the
     * question's heading on the page where the answer starts.
     */
    private Optional<PendingError> placeError(AnswerError error, String label, int pageNo, boolean isStart,
                                              SheetIndex index, Geometry g, float headerTop) {
        if (error.kind() == ErrorKind.WRONG) {
            List<PdfRect> rects = new ArrayList<>();
            boolean diagram = false;
            String firstItem = null;
            boolean drawableElsewhere = false;
            for (String id : error.itemIds()) {
                Optional<ItemRef> ref = index.item(id);
                if (ref.isEmpty() || !SheetIndex.hasValidBox(ref.get().item())) {
                    continue;
                }
                if (ref.get().pageNo() == pageNo) {
                    rects.add(g.pdf(ref.get().item().box(), HIGHLIGHT_PAD_PX));
                    diagram |= ref.get().item().type() == ContentType.DIAGRAM;
                    if (firstItem == null) {
                        firstItem = id;
                    }
                } else {
                    drawableElsewhere = true;
                }
            }
            if (!rects.isEmpty()) {
                return Optional.of(new PendingError(error, rects, diagram, firstItem, g.fromTop(rects.get(0).top())));
            }
            if (!drawableElsewhere && isStart) {
                return Optional.of(new PendingError(error, List.of(), false, null, headerTop));
            }
            return Optional.empty();
        }

        // MISSING: caret after the last item of the answer.
        Optional<ItemRef> last = index.lastItem(label);
        boolean caretDrawable = last.isPresent() && SheetIndex.hasValidBox(last.get().item());
        if (caretDrawable && last.get().pageNo() == pageNo) {
            PdfRect r = g.pdf(last.get().item().box(), HIGHLIGHT_PAD_PX);
            PdfRect caret = new PdfRect(Math.min(r.right(), g.imageWidth() - 24), r.y() - 12, 10, 10);
            return Optional.of(new PendingError(error, List.of(caret), false, null, g.fromTop(caret.top())));
        }
        if (!caretDrawable && isStart) {
            return Optional.of(new PendingError(error, List.of(), false, null, headerTop));
        }
        return Optional.empty();
    }

    private static Marker markerFor(int number, PendingError p, Geometry g, Map<String, Integer> badgesPerItem,
                                    String label) {
        PdfRect first = p.rects().get(0);
        if (p.error().kind() == ErrorKind.MISSING) {
            // All MISSING errors of a question share one caret at the end of the answer, so
            // their badges are placed in a row to the right of it: ^ (1)(2)(3).
            int already = badgesPerItem.merge("caret-" + label, 1, Integer::sum) - 1;
            float bx = Math.min(first.x() + 16 + already * (2 * BADGE_R + 3), g.imageWidth() - BADGE_R - 2);
            return new Marker(number, ErrorKind.MISSING, p.rects(), false, bx, first.y() + 2);
        }
        // Badge at the top-right corner of the first highlighted item. Several errors on the
        // same item get stacked badges instead of overlapping ones.
        int already = badgesPerItem.merge(p.firstItemId(), 1, Integer::sum) - 1;
        float bx = Math.min(first.right() + BADGE_R + 2, g.imageWidth() - BADGE_R - 2);
        float by = first.top() - already * (2 * BADGE_R + 2);
        return new Marker(number, ErrorKind.WRONG, p.rects(), p.diagram(), bx, by);
    }

    /** Pixel rectangles of every item on the page (circles must not cover them). */
    private static List<PixelRect> occupiedRects(Geometry g, SheetPdfInput.PageInput page) {
        List<PixelRect> rects = new ArrayList<>();
        for (AnswerBlock block : page.blocks()) {
            for (ContentItem item : block.items()) {
                if (SheetIndex.hasValidBox(item)) {
                    rects.add(g.px(item.box()));
                }
            }
        }
        return rects;
    }

    private static Box firstValidBox(List<AnswerBlock> blocks) {
        for (AnswerBlock block : blocks) {
            Box box = block.boundingBox();
            if (box != null) {
                return box;
            }
        }
        return null;
    }

    /**
     * Finds a free spot for the score circle next to the start of an answer: first in the
     * left margin, then in the right margin, moving down in half-circle steps. A spot is free
     * if it covers no item box and almost no dark pixels (so it never covers handwriting, even
     * when the AI's boxes are a bit off).
     *
     * @return {centreX, centreY (PDF points), left, top, size (pixels)}, or empty if there is no room
     */
    private static Optional<float[]> findCircleSpot(Geometry g, Box blockBox, List<PixelRect> occupied) {
        BufferedImage img = g.image();
        int d = Math.round(2 * CIRCLE_R / g.scale()) + 4;       // circle diameter in pixels
        PixelRect block = g.px(blockBox);
        int[] centresX = {
                block.x() >= d + 8 ? block.x() / 2 : -1,                                   // left margin
                img.getWidth() - block.right() >= d + 8 ? (block.right() + img.getWidth()) / 2 : -1  // right margin
        };
        for (int cx : centresX) {
            if (cx < 0) {
                continue;
            }
            int lastCy = Math.max(block.y() + d / 2, block.bottom() - d / 2);
            for (int cy = block.y() + d / 2; cy <= lastCy; cy += d / 2) {
                PixelRect spot = new PixelRect(cx - d / 2, cy - d / 2, d, d);
                if (isFree(img, spot, occupied)) {
                    float pdfX = cx * g.scale();
                    float pdfY = CoordinateMapper.toPdfY(cy, g.scale(), PAGE_HEIGHT);
                    return Optional.of(new float[]{pdfX, pdfY, spot.x(), spot.y(), d});
                }
            }
        }
        return Optional.empty();
    }

    private static boolean isFree(BufferedImage img, PixelRect spot, List<PixelRect> occupied) {
        if (spot.x() < 0 || spot.y() < 0 || spot.right() > img.getWidth() || spot.bottom() > img.getHeight()) {
            return false;
        }
        for (PixelRect r : occupied) {
            boolean overlaps = spot.x() < r.right() && r.x() < spot.right()
                    && spot.y() < r.bottom() && r.y() < spot.bottom();
            if (overlaps) {
                return false;
            }
        }
        int dark = 0;
        for (int y = spot.y(); y < spot.bottom(); y++) {
            for (int x = spot.x(); x < spot.right(); x++) {
                int rgb = img.getRGB(x, y);
                int lum = (int) (0.299 * ((rgb >> 16) & 0xff) + 0.587 * ((rgb >> 8) & 0xff) + 0.114 * (rgb & 0xff));
                if (lum < WRITING_LEVEL) {
                    dark++;
                }
            }
        }
        return dark < spot.width() * spot.height() * 0.004;
    }

    private static String deductionText(double deduction) {
        return deduction > 0 ? "  −" + PdfDraw.marks(deduction) : "";   // − = minus sign
    }

    // =====================================================================================
    // Drawing
    // =====================================================================================

    private static void drawMarkers(PDPageContentStream cs, PdfFonts fonts, List<Marker> markers) throws IOException {
        // 1. Semi-transparent red highlights (alpha needs an "extended graphics state").
        PDExtendedGraphicsState translucent = new PDExtendedGraphicsState();
        translucent.setNonStrokingAlphaConstant(HIGHLIGHT_ALPHA);
        boolean anyHighlight = markers.stream().anyMatch(m -> m.kind() == ErrorKind.WRONG);
        if (anyHighlight) {
            cs.saveGraphicsState();
            cs.setGraphicsStateParameters(translucent);
            cs.setNonStrokingColor(PdfDraw.RED);
            for (Marker m : markers) {
                if (m.kind() == ErrorKind.WRONG) {
                    for (PdfRect r : m.rects()) {
                        cs.addRect(r.x(), r.y(), r.width(), r.height());
                    }
                }
            }
            cs.fill();
            cs.restoreGraphicsState();
        }

        // 2. Red underline for text, red outline for diagrams, carets for MISSING.
        cs.setStrokingColor(PdfDraw.RED);
        for (Marker m : markers) {
            for (PdfRect r : m.rects()) {
                if (m.kind() == ErrorKind.MISSING) {
                    cs.setLineWidth(1.6f);
                    cs.moveTo(r.x() - 5, r.y() - 2);          // the "^" shape
                    cs.lineTo(r.x(), r.top());
                    cs.lineTo(r.x() + 5, r.y() - 2);
                    cs.stroke();
                } else if (m.diagram()) {
                    cs.setLineWidth(1.5f);
                    cs.addRect(r.x(), r.y(), r.width(), r.height());
                    cs.stroke();
                } else {
                    cs.setLineWidth(1.2f);
                    cs.moveTo(r.x(), r.y());
                    cs.lineTo(r.right(), r.y());
                    cs.stroke();
                }
            }
        }

        // 3. Numbered badges.
        for (Marker m : markers) {
            PdfDraw.numberBadge(cs, m.number(), fonts.bold(), m.badgeX(), m.badgeY(), BADGE_R);
        }
    }

    private static void drawCircles(PDPageContentStream cs, PdfFonts fonts, List<ScoreCircle> circles) throws IOException {
        for (ScoreCircle c : circles) {
            Color color = c.result().fullMarks() ? PdfDraw.GREEN : PdfDraw.RED;
            cs.setNonStrokingColor(Color.WHITE);
            PdfDraw.circle(cs, c.cx(), c.cy(), CIRCLE_R);
            cs.fill();
            cs.setStrokingColor(color);
            cs.setLineWidth(1.6f);
            PdfDraw.circle(cs, c.cx(), c.cy(), CIRCLE_R);
            cs.stroke();
            String score = PdfDraw.marks(c.result().awarded()) + "/" + PdfDraw.marks(c.result().maxMarks());
            float size = score.length() > 5 ? 6.5f : 7.5f;
            PdfDraw.centredText(cs, score, fonts.bold(), size, color, c.cx(), c.cy());
        }
    }

    private static void drawColumnBackground(PDPageContentStream cs, float x, float width) throws IOException {
        cs.setNonStrokingColor(PdfDraw.COLUMN_BG);
        cs.addRect(x, 0, width, PAGE_HEIGHT);
        cs.fill();
        cs.setStrokingColor(PdfDraw.RULE);
        cs.setLineWidth(1f);
        cs.moveTo(x, 0);
        cs.lineTo(x, PAGE_HEIGHT);
        cs.stroke();
    }

    /** Draws one column entry with its top edge {@code topFromPageTop} points below the page top. */
    private static void drawEntry(PDPageContentStream cs, PdfFonts fonts, ColumnEntry e, float x, float width,
                                  float topFromPageTop) throws IOException {
        float top = PAGE_HEIGHT - topFromPageTop;   // PDF y of the entry's top edge
        if (e.header()) {
            QuestionResult r = e.result();
            String title = "Q" + e.label();
            String score = PdfDraw.marks(r.awarded()) + " / " + PdfDraw.marks(r.maxMarks());
            float baseline = top - HEADER_SIZE;
            PdfDraw.text(cs, title, fonts.bold(), HEADER_SIZE, PdfDraw.INK, x, baseline);
            float afterTitle = x + PdfFonts.width(title + "  ", fonts.bold(), HEADER_SIZE);
            Color scoreColor = r.fullMarks() ? PdfDraw.GREEN : PdfDraw.RED;
            PdfDraw.text(cs, score, fonts.bold(), HEADER_SIZE, scoreColor, afterTitle, baseline);
            if (e.continued()) {
                float afterScore = afterTitle + PdfFonts.width(score + "  ", fonts.bold(), HEADER_SIZE);
                PdfDraw.text(cs, "(continued)", fonts.regular(), NOTE_SIZE, PdfDraw.MUTED, afterScore, baseline);
            }
            float y = baseline - 4 - NOTE_SIZE;
            for (String line : e.lines()) {
                PdfDraw.text(cs, line, fonts.regular(), NOTE_SIZE, PdfDraw.MUTED, x, y);
                y -= NOTE_LINE;
            }
            // Thin rule under the heading block keeps questions visually separate.
            cs.setStrokingColor(PdfDraw.RULE);
            cs.setLineWidth(0.6f);
            cs.moveTo(x, top - e.height() - 1);
            cs.lineTo(x + width, top - e.height() - 1);
            cs.stroke();
        } else {
            PdfDraw.numberBadge(cs, e.number(), fonts.bold(), x + BADGE_R, top - BADGE_R, BADGE_R);
            float textX = x + 2 * BADGE_R + 5;
            float y = top - ENTRY_SIZE;
            for (String line : e.lines()) {
                PdfDraw.text(cs, line, fonts.regular(), ENTRY_SIZE, PdfDraw.INK, textX, y);
                y -= ENTRY_LINE;
            }
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
