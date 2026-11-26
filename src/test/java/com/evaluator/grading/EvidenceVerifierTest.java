package com.evaluator.grading;

import com.evaluator.model.ContentItem;
import com.evaluator.model.ContentType;
import com.evaluator.model.DiagramInfo;
import com.evaluator.model.PointResult;
import com.evaluator.model.PointStatus;
import com.evaluator.util.FuzzyMatcher;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvidenceVerifierTest {

    private static final ContentItem DEFINITION = new ContentItem("p1-q1-i1", ContentType.TEXT, null,
            "Polymorphism means one interface, many forms. The same method call behaves differently for different objects.",
            null, null, List.of());
    private static final ContentItem OVERLOADING = new ContentItem("p1-q1-i2", ContentType.TEXT, null,
            "Method overloading: same method name with different parameters in one class.", null, null, List.of());
    private static final ContentItem TREE = new ContentItem("p2-q4-i1", ContentType.DIAGRAM, null, "", null,
            new DiagramInfo("binary search tree", List.of("50", "30"), List.of("50 -> 30"), List.of()), List.of());
    private static final Map<String, ContentItem> ANSWER = Map.of(
            DEFINITION.id(), DEFINITION, OVERLOADING.id(), OVERLOADING, TREE.id(), TREE);

    private final EvidenceVerifier verifier = new EvidenceVerifier(0.8);

    @Test
    void exactQuotePasses() {
        assertTrue(verifier.isBacked(point("one interface, many forms", "p1-q1-i1"), ANSWER));
    }

    @Test
    void smallOcrDifferencesStillPass() {
        // "interfase", missing comma, different case and spacing, as an AI quote might differ slightly.
        PointResult p = point("POLYMORPHISM  means one interfase many forms", "p1-q1-i1");

        assertTrue(verifier.isBacked(p, ANSWER));
        assertTrue(FuzzyMatcher.bestSubstringSimilarity(p.evidence(), DEFINITION.text()) >= 0.8);
    }

    @Test
    void inventedQuoteFails() {
        PointResult invented = point("Overriding happens at runtime using virtual dispatch tables", "p1-q1-i2");

        assertFalse(verifier.isBacked(invented, ANSWER));
        assertTrue(FuzzyMatcher.bestSubstringSimilarity(invented.evidence(), DEFINITION.text() + OVERLOADING.text()) < 0.8);
    }

    @Test
    void quoteFromAnotherItemOfTheSameAnswerIsAccepted() {
        // The AI cited the wrong item id, but the words really are in this answer.
        assertTrue(verifier.isBacked(point("same method name with different parameters", "p1-q1-i1"), ANSWER));
    }

    @Test
    void diagramEvidenceIsCheckedByItemId() {
        assertTrue(verifier.isBacked(point("Root 50 with left child 30", "p2-q4-i1"), ANSWER));
        assertFalse(verifier.isBacked(point("Root 50 with left child 30", "p9-q4-i1"), ANSWER),
                "a diagram id that isn't in the answer doesn't count");
    }

    @Test
    void marksWithoutEvidenceAreRemovedAndFlagged() {
        List<PointResult> points = List.of(
                point("one interface, many forms", "p1-q1-i1"),                  // real
                point("Polymorphism lets objects fly", "p1-q1-i1"),              // invented
                new PointResult(2, "p", PointStatus.MISSING, 0, 1, "", List.of(), true));   // 0 marks: nothing to check

        EvidenceVerifier.Result r = verifier.verify(points, ANSWER);

        assertTrue(r.anyNotFound());
        assertEquals(1.0, r.points().get(0).marksAwarded());
        assertEquals(0.0, r.points().get(1).marksAwarded(), "evidence not found -> 0 marks");
        assertFalse(r.points().get(1).evidenceVerified());
        assertTrue(r.points().get(2).evidenceVerified());
    }

    @Test
    void emptyEvidenceWithMarksFails() {
        assertFalse(verifier.isBacked(point("", "p1-q1-i1"), ANSWER));
    }

    private static PointResult point(String evidence, String itemId) {
        return new PointResult(0, "point", PointStatus.FULL, 1, 1, evidence, List.of(itemId), true);
    }
}
