package com.evaluator.pdf;

import com.evaluator.pdf.FeedbackColumnLayout.Entry;
import com.evaluator.pdf.FeedbackColumnLayout.Placed;
import com.evaluator.pdf.FeedbackColumnLayout.Result;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeedbackColumnLayoutTest {

    @Test
    void entriesSitAtTheirMarkerHeightWhenThereIsRoom() {
        Result r = FeedbackColumnLayout.layout(List.of(
                new Entry("a", 100, 20),
                new Entry("b", 300, 20)), 800, 800, 5);

        assertEquals(100, r.onPage().get(0).top());
        assertEquals(300, r.onPage().get(1).top());
        assertTrue(r.overflowPages().isEmpty());
    }

    @Test
    void entriesNeverOverlap() {
        // Three markers on almost the same line.
        Result r = FeedbackColumnLayout.layout(List.of(
                new Entry("a", 100, 30),
                new Entry("b", 105, 30),
                new Entry("c", 110, 30)), 800, 800, 5);

        List<Placed> p = r.onPage();
        assertEquals(100, p.get(0).top());
        assertEquals(135, p.get(1).top(), "pushed below a + gap");
        assertEquals(170, p.get(2).top());
    }

    @Test
    void entryNearTheBottomMovesUpToFit() {
        Result r = FeedbackColumnLayout.layout(List.of(new Entry("a", 790, 40)), 800, 800, 5);

        assertEquals(760, r.onPage().get(0).top(), "moved up so its bottom is at the column bottom");
        assertTrue(r.overflowPages().isEmpty());
    }

    @Test
    void tooManyEntriesOverflowOntoExtraPagesInOrder() {
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            entries.add(new Entry("e" + i, i * 10, 50));     // 30 x 55 = 1650 pt, column is 800
        }

        Result r = FeedbackColumnLayout.layout(entries, 800, 800, 5);

        int onPage = r.onPage().size();
        int overflow = r.overflowPages().stream().mapToInt(List::size).sum();
        assertEquals(30, onPage + overflow, "no entry is lost");
        assertTrue(r.overflowPages().size() >= 1);
        // Order is kept: the first overflow entry comes right after the last on-page entry.
        assertEquals("e" + onPage, r.overflowPages().get(0).get(0).entry().id());
        // Every page's entries fit inside the page.
        r.onPage().forEach(p -> assertTrue(p.bottom() <= 800));
        r.overflowPages().forEach(page -> page.forEach(p -> assertTrue(p.bottom() <= 800)));
    }

    @Test
    void overflowPagesStackFromTheTopWithoutOverlap() {
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            entries.add(new Entry("e" + i, 0, 100));
        }

        Result r = FeedbackColumnLayout.layout(entries, 150, 250, 10);

        assertEquals(1, r.onPage().size());
        List<Placed> first = r.overflowPages().get(0);
        assertEquals(0, first.get(0).top());
        assertEquals(110, first.get(1).top());
        assertEquals(2, first.size(), "a third 100-pt entry would pass 250");
    }
}
