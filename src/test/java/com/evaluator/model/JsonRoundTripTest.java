package com.evaluator.model;

import com.evaluator.util.Json;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The records are stored as JSON in the database, so they must survive a write + read unchanged. */
class JsonRoundTripTest {

    @Test
    void boxIsStoredInGeminiArrayFormat() {
        Box box = new Box(100, 50, 400, 900);

        String json = Json.write(box);

        assertEquals("[100,50,400,900]", json, "keep Gemini's [y_min, x_min, y_max, x_max] format");
        assertEquals(box, Json.read(json, Box.class));
    }

    @Test
    void boxValidation() {
        assertTrue(new Box(0, 0, 1000, 1000).isValid());
        assertFalse(new Box(500, 0, 400, 100).isValid(), "y_max below y_min");
        assertFalse(new Box(0, 0, 1001, 100).isValid(), "outside 0..1000");
        assertNull(Box.fromList(List.of(1, 2, 3)), "needs exactly 4 numbers");
    }

    @Test
    void pageTranscriptRoundTrip() {
        ContentItem item = new ContentItem("p1-q3-i1", ContentType.CODE, new Box(110, 90, 400, 880),
                "while (curr != null) {\n    curr = curr.next;\n}", "java", null, List.of());
        AnswerBlock block = new AnswerBlock("p1-b1", 1, "Q3", "", LabelSource.WRITTEN, 0.98, false, List.of(item));
        PageTranscript page = new PageTranscript(1, 0, 0.91, true, "Asha Rao", "1RV23CS001", List.of(block));

        PageTranscript back = Json.read(Json.write(page), PageTranscript.class);

        assertEquals(page, back);
        assertEquals(new Box(110, 90, 400, 880), back.blocks().get(0).boundingBox());
    }

    @Test
    void questionResultRoundTripKeepsFlags() {
        QuestionResult result = new QuestionResult("3a", QuestionStatus.GRADED,
                List.of(new PointResult(0, "Definition", PointStatus.FULL, 1, 1, "a stack is LIFO",
                        List.of("p3-q5a-i1"), true)),
                List.of(new AnswerError(1, ErrorKind.MISSING, "No example given.", 1, List.of())),
                1, 2, 0.9, "Good.", false, Set.of(Flag.LOW_CONFIDENCE, Flag.GUESSED_LABEL), List.of(3), false);

        QuestionResult back = Json.read(Json.write(result), QuestionResult.class);

        assertEquals(result, back);
    }

    @Test
    void questionLabelIncludesSubPart() {
        Question q = new Question("5", "A", "Define a stack.", 2, QuestionType.THEORY,
                List.of(new RubricPoint("Linear", 1), new RubricPoint("LIFO", 1)), null);

        assertEquals("5a", q.label());
        assertEquals(2.0, q.pointsTotal());
    }
}
