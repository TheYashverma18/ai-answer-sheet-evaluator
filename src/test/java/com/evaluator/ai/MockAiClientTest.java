package com.evaluator.ai;

import com.evaluator.ai.AiClient.GradingItem;
import com.evaluator.ai.AiClient.GradingRequest;
import com.evaluator.ai.AiClient.PageImage;
import com.evaluator.ai.AiClient.TranscriptionRequest;
import com.evaluator.ai.dto.GradingResponse;
import com.evaluator.ai.dto.RubricResponse;
import com.evaluator.ai.dto.TranscriptionResponse;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionType;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the mock AI layer and that every fixture file is valid and self-consistent. */
class MockAiClientTest {

    private static final Path FIXTURES = Path.of("sample-data", "fixtures");
    private final MockAiClient ai = new MockAiClient(FIXTURES, 0);

    @Test
    void rubricFixturePointsAddUpToMaxMarks() {
        RubricResponse rubric = ai.generateRubric(
                new AiClient.RubricRequest("CS", "", 25, List.of(), List.of(), 8192)).value();

        assertEquals(6, rubric.questions().size());
        double total = 0;
        for (RubricResponse.RubricQuestion q : rubric.questions()) {
            double points = q.points().stream().mapToDouble(RubricResponse.Point::marks).sum();
            assertEquals(q.maxMarks(), points, 0.001, "Q" + q.number() + q.subPart());
            total += q.maxMarks();
        }
        assertEquals(25, total, 0.001);
    }

    @Test
    void transcriptionReturnsOnlyTheRequestedPages() {
        AiResult<TranscriptionResponse> result = ai.transcribe(request("1RV23CS001_Asha_Rao", 2));

        assertEquals(1, result.value().pages().size());
        assertEquals(2, result.value().pages().get(0).page());
        assertEquals("mock", result.model());
        assertTrue(result.rawJson().contains("\"page\":2"), "raw JSON is kept for the DB log");
    }

    @Test
    void wholeSheetModeReturnsAllPages() {
        AiResult<TranscriptionResponse> result = ai.transcribe(request("1RV23CS001_Asha_Rao", 1, 2, 3));

        assertEquals(3, result.value().pages().size());
        assertEquals("Asha Rao", result.value().pages().get(0).studentName());
    }

    @Test
    void missingPageComesBackEmptyInsteadOfFailing() {
        TranscriptionResponse.Page page = ai.transcribe(request("1RV23CS003_Meera_S", 4)).value().pages().get(0);

        assertEquals(4, page.page());
        assertTrue(page.blocks().isEmpty());
    }

    @Test
    void unknownSheetFallsBackToTheFirstFixture() {
        TranscriptionResponse.Page page = ai.transcribe(request("some_random_file", 1)).value().pages().get(0);

        assertEquals("1RV23CS001", page.usn());
    }

    @Test
    void gradingReturnsOnlyTheRequestedQuestions() {
        GradingRequest request = new GradingRequest("1RV23CS001_Asha_Rao", "CS", "",
                List.of(item("2", ""), item("5", "b")), 8192);

        GradingResponse response = ai.grade(request).value();

        assertEquals(List.of("2", "5b"), response.questions().stream().map(GradingResponse.QuestionGrade::question).toList());
        assertFalse(response.suspicious());
    }

    @Test
    void injectionFixtureIsSuspicious() {
        GradingResponse response = ai.grade(new GradingRequest("1RV23CS002_Rahul_K", "CS", "",
                List.of(item("1", "")), 8192)).value();

        assertTrue(response.suspicious());
        assertEquals(0.5, response.questions().get(0).points().stream()
                .mapToDouble(GradingResponse.PointGrade::marksAwarded).sum(), 0.001);
    }

    @Test
    void badScanFixtureHasLowLegibility() {
        TranscriptionResponse.Page page = ai.transcribe(request("1RV23CS003_Meera_S", 1)).value().pages().get(0);

        assertTrue(page.legibility() < 0.5);
    }

    @Test
    void everyEvidenceItemIdExistsInTheTranscript() {
        // Guards the fixtures themselves: grading must only point at items that were transcribed.
        for (String sheet : List.of("1RV23CS001_Asha_Rao", "1RV23CS002_Rahul_K", "1RV23CS003_Meera_S")) {
            List<String> itemIds = ai.transcribe(request(sheet, 1, 2, 3)).value().pages().stream()
                    .flatMap(p -> p.blocks().stream())
                    .flatMap(b -> b.items().stream())
                    .map(TranscriptionResponse.Item::id)
                    .toList();
            GradingResponse grading = ai.grade(new GradingRequest(sheet, "CS", "",
                    List.of(item("1", ""), item("2", ""), item("3", ""), item("4", ""), item("5", "a"), item("5", "b")),
                    8192)).value();
            grading.questions().forEach(q -> q.points().forEach(p -> p.itemIds().forEach(id ->
                    assertTrue(itemIds.contains(id), sheet + " Q" + q.question() + " cites unknown item " + id))));
        }
    }

    private static TranscriptionRequest request(String sheetKey, int... pages) {
        List<PageImage> images = IntStream.of(pages).mapToObj(p -> new PageImage(p, null)).toList();
        return new TranscriptionRequest(sheetKey, images, "", 8192);
    }

    private static GradingItem item(String number, String subPart) {
        Question q = new Question(number, subPart, "", 5, QuestionType.THEORY, List.of(), null);
        return new GradingItem(q.label(), q, "", List.of(), null);
    }
}
