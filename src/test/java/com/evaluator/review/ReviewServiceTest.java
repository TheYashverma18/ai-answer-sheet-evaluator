package com.evaluator.review;

import com.evaluator.app.AppContext;
import com.evaluator.config.AppConfig;
import com.evaluator.db.Database;
import com.evaluator.model.ErrorKind;
import com.evaluator.model.Exam;
import com.evaluator.model.Flag;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.QuestionStatus;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import com.evaluator.review.ReviewService.InboxRow;
import com.evaluator.review.ReviewService.InboxStatus;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Review inbox, autosaved edits, approval and PDF export, on the graded demo data. */
class ReviewServiceTest {

    @TempDir
    Path temp;
    private AppContext ctx;
    private Exam exam;
    private ReviewService review;

    @BeforeEach
    void setUp() throws Exception {
        Properties p = new Properties();
        p.setProperty("data.dir", temp.resolve("data").toString());
        p.setProperty("ai.mockDelayMs", "0");
        p.setProperty("ai.mockMode", "true");   // tests never call the real API
        ctx = AppContext.createWith(AppConfig.withOverrides(p), Database.openInMemory("review-" + UUID.randomUUID()));
        exam = new DemoDataService(ctx).load();   // 3 sample sheets, graded in mock mode
        review = ctx.reviewService();
    }

    @AfterEach
    void tearDown() {
        ctx.close();
    }

    private SheetJob sheet(String usn) {
        return ctx.sheetJobs().findByExam(exam.id()).stream().filter(j -> usn.equals(j.usn())).findFirst().orElseThrow();
    }

    @Test
    void inboxShowsEverySheetWithScoreFlagsAndStatus() {
        List<InboxRow> rows = review.inbox(exam.id());

        assertEquals(3, rows.size());
        InboxRow asha = rows.stream().filter(r -> "1RV23CS001".equals(r.job().usn())).findFirst().orElseThrow();
        assertEquals(20.0, asha.score());
        assertEquals(25.0, asha.maxScore());
        assertTrue(asha.flags().contains(Flag.ALTERNATIVE_ANSWER));
        assertEquals(InboxStatus.NEEDS_ATTENTION, asha.status(), "flagged sheets need attention");
    }

    @Test
    void needsAttentionComesFirstAndApprovedLast() {
        review.approve(sheet("1RV23CS001").id());

        List<InboxRow> rows = review.inbox(exam.id());

        assertEquals(InboxStatus.NEEDS_ATTENTION, rows.get(0).status());
        assertEquals(InboxStatus.APPROVED, rows.get(rows.size() - 1).status());
    }

    @Test
    void changingAPointRecomputesTheTotalSavesAndLogsTheOverride() {
        long id = sheet("1RV23CS001").id();

        QuestionResult q1 = review.setPointMarks(id, "1", 1, 1.5);   // overloading: AI gave 0.5

        assertEquals(5.0, q1.awarded(), "1 + 1.5 + 1.5 + 1");
        assertTrue(q1.teacherEdited());
        assertEquals(5.0, ctx.results().find(id, "1").orElseThrow().awarded(), "autosaved");
        assertTrue(ctx.sheetJobs().findById(id).orElseThrow().teacherEdited());
        assertEquals(1, ctx.overrides().findByExam(exam.id()).size(), "override logged for the agreement stats");
        assertEquals(21.0, review.load(id).total());
    }

    @Test
    void teacherMarksAreClampedToThePointMaximum() {
        long id = sheet("1RV23CS001").id();

        QuestionResult q1 = review.setPointMarks(id, "1", 0, 9);

        assertEquals(1.0, q1.points().get(0).marksAwarded(), "point 0 is worth 1 mark");
    }

    @Test
    void editingAnApprovedSheetNeedsApprovalAgain() {
        long id = sheet("1RV23CS001").id();
        review.approve(id);

        review.setPointMarks(id, "2", 3, 1);

        assertEquals(SheetStatus.READY_FOR_REVIEW, ctx.sheetJobs().findById(id).orElseThrow().status());
    }

    @Test
    void notAttemptedQuestionCanBeGivenMarksDirectly() {
        long id = sheet("1RV23CS002").id();   // Rahul didn't attempt Q3

        QuestionResult q3 = review.setQuestionMarks(id, "3", 2.5);

        assertEquals(2.5, q3.awarded());
        assertEquals(QuestionStatus.GRADED, q3.status());
    }

    @Test
    void errorMarkersCanBeEditedDeletedAndAdded() {
        long id = sheet("1RV23CS001").id();

        review.editErrorComment(id, "2", 1, "Division slip: 60/7200 = 0.00833.");
        review.deleteError(id, "2", 2);
        QuestionResult q2 = review.addError(id, "2", ErrorKind.MISSING, "Unit not converted to ms.", 0.5, List.of());

        assertEquals(2, q2.errors().size());
        assertEquals("Division slip: 60/7200 = 0.00833.", q2.errors().get(0).comment());
        assertEquals(2, q2.errors().get(1).number(), "renumbered after the delete");
        assertEquals(3.0, q2.awarded(), "markers don't change marks; points do");
    }

    @Test
    void approveAllWithoutFlagsOnlyApprovesCleanSheets() {
        SheetJob asha = sheet("1RV23CS001");
        // Make Asha's sheet completely flag-free.
        ctx.sheetJobs().updateFlags(asha.id(), Set.of());
        for (QuestionResult r : ctx.results().findBySheet(asha.id())) {
            ctx.results().saveAiResult(asha.id(), new QuestionResult(r.questionLabel(), r.status(), r.points(),
                    r.errors(), r.awarded(), r.maxMarks(), r.confidence(), r.feedback(), false, Set.of(), r.pages(),
                    false), 1);
        }

        int approved = review.approveAllWithoutFlags(exam.id());

        assertEquals(1, approved);
        assertEquals(SheetStatus.APPROVED, ctx.sheetJobs().findById(asha.id()).orElseThrow().status());
        assertEquals(SheetStatus.READY_FOR_REVIEW, sheet("1RV23CS002").status(), "Rahul is flagged suspicious");
    }

    @Test
    void confirmingTheNameClearsTheNameFlags() {
        long id = sheet("1RV23CS003").id();
        ctx.sheetJobs().updateFlags(id, Set.of(Flag.NAME_FROM_SHEET, Flag.BAD_SCAN));

        review.updateStudent(id, "1RV23CS003", "Meera Shetty");

        SheetJob job = ctx.sheetJobs().findById(id).orElseThrow();
        assertEquals("Meera Shetty", job.studentName());
        assertFalse(job.flags().contains(Flag.NAME_FROM_SHEET));
        assertTrue(job.flags().contains(Flag.BAD_SCAN), "other flags stay");
    }

    @Test
    void pdfIsBuiltFromTheDatabaseIncludingTeacherEdits() throws Exception {
        long id = sheet("1RV23CS001").id();
        review.setPointMarks(id, "1", 1, 1.5);   // 20 -> 21
        Path out = temp.resolve("out");

        Path pdf = ctx.pdfExportService().export(id, out);

        assertEquals("1RV23CS001_Asha_Rao_checked.pdf", pdf.getFileName().toString());
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            assertEquals(4, doc.getNumberOfPages());
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("21 / 25"), "uses the teacher's marks");
            assertTrue(text.contains("changed by the teacher"));
        }
    }

    @Test
    void generateAllOnlyWritesApprovedSheets() throws Exception {
        review.approve(sheet("1RV23CS002").id());
        Path out = temp.resolve("all");

        PdfExportService.Report report = ctx.pdfExportService().exportApproved(exam.id(), out, (d, t) -> { });

        assertEquals(1, report.written());
        try (var files = Files.list(out)) {
            assertEquals(List.of("1RV23CS002_Rahul_K_checked.pdf"),
                    files.map(f -> f.getFileName().toString()).toList());
        }
    }
}
