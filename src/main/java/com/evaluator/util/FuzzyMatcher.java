package com.evaluator.util;

import java.util.Locale;

/**
 * Checks whether a short quote appears (approximately) inside a longer text.
 * Used to confirm that the AI's evidence quote really is in the student's transcript.
 *
 * <p>Plain edit distance compares two WHOLE strings, but the quote is only a fragment of the
 * answer. So we use the "best matching substring" version of edit distance: the quote may
 * start and end anywhere in the text for free, and we count the edits needed to match it there.
 *
 * <pre>
 *   similarity = 1 - (edits needed at the best position) / (quote length)
 * </pre>
 * A quote copied exactly scores 1.0; a few OCR-style differences score about 0.9; an
 * invented sentence scores far below 0.8.
 */
public final class FuzzyMatcher {

    private FuzzyMatcher() {
    }

    /** Lower case, all whitespace runs become one space, trimmed. */
    public static String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    /**
     * How well {@code quote} matches the best-matching part of {@code text}, from 0 to 1.
     * Both are normalised first.
     */
    public static double bestSubstringSimilarity(String quote, String text) {
        String q = normalize(quote);
        String t = normalize(text);
        if (q.isEmpty()) {
            return 0;
        }
        if (t.contains(q)) {
            return 1.0;   // exact match: no need for the full calculation
        }
        return 1.0 - (double) bestSubstringDistance(q, t) / q.length();
    }

    /**
     * Fewest edits (insert, delete, change one character) to turn {@code q} into some substring
     * of {@code t}. Dynamic programming, one row at a time:
     * <ul>
     *   <li>{@code row[j]} = edits to match the first i characters of q, ending at position j of t</li>
     *   <li>the first row is all zeros, because the match may START anywhere in t for free</li>
     *   <li>the answer is the smallest value in the last row, because it may END anywhere</li>
     * </ul>
     */
    static int bestSubstringDistance(String q, String t) {
        int[] previous = new int[t.length() + 1];   // row for i - 1 (starts as all zeros)
        int[] current = new int[t.length() + 1];
        for (int i = 1; i <= q.length(); i++) {
            current[0] = i;   // matching i quote characters against nothing = i deletions
            for (int j = 1; j <= t.length(); j++) {
                int change = previous[j - 1] + (q.charAt(i - 1) == t.charAt(j - 1) ? 0 : 1);
                int skipQuoteChar = previous[j] + 1;
                int skipTextChar = current[j - 1] + 1;
                current[j] = Math.min(change, Math.min(skipQuoteChar, skipTextChar));
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        int best = Integer.MAX_VALUE;
        for (int v : previous) {
            best = Math.min(best, v);
        }
        return best;
    }
}
