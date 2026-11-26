package com.evaluator.ai;

import com.evaluator.ai.dto.TranscriptionResponse;
import com.evaluator.model.ContentType;
import com.evaluator.model.LabelSource;
import com.evaluator.model.PageTranscript;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TranscriptMapperTest {

    @Test
    void mapsAPageAndAssignsBlockIds() {
        TranscriptionResponse.Item item = new TranscriptionResponse.Item("p2-q4-i1", ContentType.DIAGRAM,
                List.of(80, 150, 480, 850), "", "", null, List.of());
        TranscriptionResponse.Page page = new TranscriptionResponse.Page(2, 0, 0.9, true, "", "",
                List.of(new TranscriptionResponse.Block("Q4", "", LabelSource.WRITTEN, 0.96, false, List.of(item))));

        PageTranscript t = TranscriptMapper.toModel(page);

        assertEquals("p2-b1", t.blocks().get(0).id());
        assertEquals(150, t.blocks().get(0).items().get(0).box().xMin());
        assertNull(t.studentName(), "blank strings become null");
    }

    @Test
    void repairsDuplicateOrMissingItemIds() {
        TranscriptionResponse.Item a = new TranscriptionResponse.Item("x", ContentType.TEXT, List.of(1, 1, 2, 2), "a", "", null, null);
        TranscriptionResponse.Item b = new TranscriptionResponse.Item("x", ContentType.TEXT, List.of(1, 1, 2, 2), "b", "", null, null);
        TranscriptionResponse.Item c = new TranscriptionResponse.Item(null, null, null, "c", "", null, null);
        TranscriptionResponse.Page page = new TranscriptionResponse.Page(1, 0, 1, true, "", "",
                List.of(new TranscriptionResponse.Block("Q1", "", LabelSource.WRITTEN, 1, false, List.of(a, b, c))));

        PageTranscript t = TranscriptMapper.toModel(page);

        assertEquals(List.of("x", "p1-b1-i2", "p1-b1-i3"),
                t.blocks().get(0).items().stream().map(i -> i.id()).toList());
        assertEquals(ContentType.TEXT, t.blocks().get(0).items().get(2).type(), "missing type defaults to TEXT");
        assertNull(t.blocks().get(0).items().get(2).box(), "missing box stays null (drawing is skipped later)");
    }

    @Test
    void clampsNumbersAndSnapsRotation() {
        TranscriptionResponse.Page page = new TranscriptionResponse.Page(1, -90, 1.7, true, "Asha", "1RV23CS001",
                List.of(new TranscriptionResponse.Block("", "3", null, -2, false, List.of())));

        PageTranscript t = TranscriptMapper.toModel(page);

        assertEquals(270, t.rotation());
        assertEquals(1.0, t.legibility());
        assertEquals(0.0, t.blocks().get(0).labelConfidence());
        assertEquals(LabelSource.UNASSIGNED, t.blocks().get(0).labelSource(), "missing label source is UNASSIGNED");
    }
}
