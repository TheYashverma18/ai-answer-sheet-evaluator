package com.evaluator.pdf;

import com.evaluator.model.AnswerBlock;
import com.evaluator.model.AnswerError;
import com.evaluator.model.ContentItem;
import com.evaluator.model.ErrorKind;
import com.evaluator.model.QuestionResult;
import com.evaluator.tools.FixtureSheets;
import com.evaluator.tools.SampleDataGenerator;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Builds annotated PDFs from the mock fixtures and checks them by reading them back. */
class AnnotatedPdfWriterTest {

    private static final String ASHA = "1RV23CS001_Asha_Rao";
    private final AnnotatedPdfWriter writer = new AnnotatedPdfWriter();

    private static SheetPdfInput asha() {
        return FixtureSheets.build("Test exam", ASHA, SampleDataGenerator.pageImages(ASHA));
    }

    @Test
    void writesSummaryPlusOneAnnotatedPagePerSheetPage(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("asha.pdf");

        writer.write(asha(), out);

        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(4, doc.getNumberOfPages(), "summary + 3 sheet pages");
            // Annotated pages are 40% wider than the page image (the feedback column).
            float a4Width = 1414f * (842f / 2000f);
            assertEquals(a4Width * 1.4f, doc.getPage(1).getMediaBox().getWidth(), 1f);

            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("20 / 25"), "total on the summary page");
            assertTrue(text.contains("Q5b"), "sub-parts listed separately");
            assertTrue(text.contains("Marks on this page: 9 / 10"), "page 1 total (Q3 + Q1)");
            assertTrue(text.contains("Overloading is resolved at compile time"), "feedback entry");
            assertTrue(text.contains("(continued)"), "Q1 continues on page 3");
            assertTrue(text.contains("Valid alternative method"), "flag shown in the summary table");
        }
    }

    @Test
    void missingBoxesSkipTheDrawingButKeepTheFeedback(@TempDir Path dir) throws Exception {
        SheetPdfInput in = asha();
        List<SheetPdfInput.PageInput> noBoxes = in.pages().stream()
                .map(p -> new SheetPdfInput.PageInput(p.pageNo(), p.image(), p.blocks().stream()
                        .map(AnnotatedPdfWriterTest::withoutBoxes).toList()))
                .toList();
        SheetPdfInput broken = new SheetPdfInput(in.examName(), in.studentName(), in.usn(), in.questions(),
                in.results(), noBoxes, in.blockQuestions(), in.strengths(), in.improvements(), false);
        Path out = dir.resolve("no-boxes.pdf");

        writer.write(broken, out);

        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Overloading is resolved at compile time"), "still listed under Q1");
            assertTrue(text.contains("60/7200 is 0.00833"), "still listed under Q2");
        }
    }

    @Test
    void tooMuchFeedbackOverflowsOntoAnExtraPage(@TempDir Path dir) throws Exception {
        SheetPdfInput in = asha();
        List<AnswerError> many = new ArrayList<>();
        for (int i = 1; i <= 45; i++) {
            many.add(new AnswerError(i, ErrorKind.WRONG,
                    "Error number " + i + " explained in a sentence long enough to wrap onto two lines.",
                    0.5, List.of("p1-q1-i1")));
        }
        List<QuestionResult> results = in.results().stream()
                .map(r -> !r.questionLabel().equals("1") ? r : new QuestionResult(r.questionLabel(), r.status(),
                        r.points(), many, r.awarded(), r.maxMarks(), r.confidence(), r.feedback(),
                        r.alternativeAnswer(), r.flags(), r.pages(), false))
                .toList();
        SheetPdfInput crowded = new SheetPdfInput(in.examName(), in.studentName(), in.usn(), in.questions(),
                results, in.pages(), in.blockQuestions(), in.strengths(), in.improvements(), false);
        Path out = dir.resolve("crowded.pdf");

        writer.write(crowded, out);

        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertTrue(doc.getNumberOfPages() > 4, "an extra feedback page was added");
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Feedback (continued)"));
            assertTrue(text.contains("Error number 45"), "the last entry is not lost");
        }
    }

    @Test
    void nonLatinNameDoesNotCrashThePdf(@TempDir Path dir) throws Exception {
        SheetPdfInput in = asha();
        SheetPdfInput hindiName = new SheetPdfInput(in.examName(), "आशा राव", in.usn(),
                in.questions(), in.results(), in.pages(), in.blockQuestions(), in.strengths(), in.improvements(), true);
        Path out = dir.resolve("name.pdf");

        writer.write(hindiName, out);

        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("changed by the teacher"), "teacher-changed note is shown");
        }
    }

    @Test
    void notAttemptedQuestionsAreListed(@TempDir Path dir) throws Exception {
        String rahul = "1RV23CS002_Rahul_K";
        Path out = dir.resolve("rahul.pdf");

        writer.write(FixtureSheets.build("Test exam", rahul, SampleDataGenerator.pageImages(rahul)), out);

        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Not attempted"));
            assertTrue(text.contains("5.5 / 25"), "Q1 0.5 + Q2 5");
        }
    }

    @Test
    void writingTwiceReplacesTheFileAndLeavesNoTempFiles(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("twice.pdf");

        writer.write(asha(), out);
        writer.write(asha(), out);

        try (var files = Files.list(dir)) {
            assertEquals(List.of(out), files.toList());
        }
    }

    @Test
    void outputFileNameFollowsTheSpec() {
        assertEquals("1RV23CS001_Asha_Rao_checked.pdf", AnnotatedPdfWriter.outputFileName("1RV23CS001", "Asha Rao"));
        assertEquals("NO-USN_AB_checked.pdf", AnnotatedPdfWriter.outputFileName(null, "A/B"));
        assertEquals("1RV23CS009_Unknown_checked.pdf", AnnotatedPdfWriter.outputFileName("1RV23CS009", " "));
    }

    private static AnswerBlock withoutBoxes(AnswerBlock b) {
        List<ContentItem> items = b.items().stream()
                .map(i -> new ContentItem(i.id(), i.type(), null, i.text(), i.language(), i.diagram(), i.tableRows()))
                .toList();
        return new AnswerBlock(b.id(), b.page(), b.writtenLabel(), b.guessedQuestion(), b.labelSource(),
                b.labelConfidence(), b.continuation(), items);
    }
}
