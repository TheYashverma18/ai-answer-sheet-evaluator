package com.evaluator.pdf;

import java.util.ArrayList;
import java.util.List;

/**
 * Decides where each feedback entry goes in the right-hand column of a page.
 * Pure arithmetic (no PDF code), so it is easy to unit-test.
 *
 * <p>Coordinates here are measured DOWN from the top of the column, in points.
 *
 * <p>Rules:
 * <ol>
 *   <li>Each entry would like to sit at the same height as its marker ({@code desiredTop}).</li>
 *   <li>Entries never overlap: an entry starts at least {@code gap} below the previous one.</li>
 *   <li>Near the bottom, an entry may move UP (but never above the previous entry) so it still fits.</li>
 *   <li>Once an entry can't fit at all, it and every entry after it go to extra feedback pages,
 *       stacked from the top. Order is always kept, so numbers stay in sequence.</li>
 * </ol>
 */
public final class FeedbackColumnLayout {

    private FeedbackColumnLayout() {
    }

    /**
     * @param desiredTop where the entry would like to start (its marker's height); use 0 for
     *                   "no marker, just put it after the previous entry"
     * @param height     height of the entry once its text is wrapped
     */
    public record Entry(String id, float desiredTop, float height) {
    }

    /** An entry with its final position. */
    public record Placed(Entry entry, float top) {
        public float bottom() {
            return top + entry.height();
        }
    }

    /**
     * @param onPage         entries that fit in the column next to the page image
     * @param overflowPages  entries for extra feedback pages (one list per extra page)
     */
    public record Result(List<Placed> onPage, List<List<Placed>> overflowPages) {
    }

    /**
     * @param entries             in reading order
     * @param columnHeight        usable height of the column on the image page
     * @param overflowPageHeight  usable height on an extra feedback page
     * @param gap                 minimum space between two entries
     */
    public static Result layout(List<Entry> entries, float columnHeight, float overflowPageHeight, float gap) {
        List<Placed> onPage = new ArrayList<>();
        int i = 0;
        float cursor = 0;   // first free position below the previous entry

        for (; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (cursor + e.height() > columnHeight) {
                break;   // doesn't fit even when stacked tightly: overflow from here on
            }
            // Ideal spot, moved up if it would run off the bottom, but never above the cursor.
            float top = Math.max(cursor, Math.min(e.desiredTop(), columnHeight - e.height()));
            onPage.add(new Placed(e, top));
            cursor = top + e.height() + gap;
        }

        List<List<Placed>> overflowPages = new ArrayList<>();
        List<Placed> current = new ArrayList<>();
        float y = 0;
        for (; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (!current.isEmpty() && y + e.height() > overflowPageHeight) {
                overflowPages.add(current);
                current = new ArrayList<>();
                y = 0;
            }
            current.add(new Placed(e, y));
            y += e.height() + gap;
        }
        if (!current.isEmpty()) {
            overflowPages.add(current);
        }
        return new Result(onPage, overflowPages);
    }
}
