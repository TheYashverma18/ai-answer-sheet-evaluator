package com.evaluator.grading;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the question label a student wrote: "Q3", "Q.3", "3.", "3)", "Ans 3", "Question 3",
 * "3(a)", "3 (b)", "3a", "Q3 contd.".
 *
 * <p>Only the label text is parsed here. Which question it really belongs to is decided by
 * {@link BlockGrouper}, which also knows the rubric.
 */
public final class QuestionLabelParser {

    /**
     * @param number        main question number, e.g. "3"
     * @param subPart       sub-part letter in lower case, or "" if none
     * @param continuation  true if the label says "contd." / "continued"
     */
    public record ParsedLabel(String number, String subPart, boolean continuation) {

        /** "3a", or "3" without a sub-part. */
        public String label() {
            return number + subPart;
        }
    }

    // Optional prefix word, the number, then an optional sub-part letter.
    //   prefix:   Q, Q., Que, Ques, Question, Ans, Ans., Answer
    //   number:   1-3 digits (leading zeros dropped later)
    //   sub-part: "(a)" or "a" directly after the number; the letter must not start a word
    //             (so the "c" of "contd" is never read as sub-part c)
    private static final Pattern LABEL = Pattern.compile(
            "^\\s*(?:q|que|ques|question|ans|answer)?\\s*\\.?\\s*(\\d{1,3})"
                    + "\\s*(?:\\(\\s*([a-z])\\s*\\)|([a-z])(?![a-z]))?",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern CONTINUED = Pattern.compile(
            "\\b(contd|cont'd|continued|cont|ctd)\\b|\\bc/o\\b", Pattern.CASE_INSENSITIVE);

    private QuestionLabelParser() {
    }

    /** Parses a written label; empty if it doesn't contain a question number. */
    public static Optional<ParsedLabel> parse(String written) {
        if (written == null || written.isBlank()) {
            return Optional.empty();
        }
        Matcher m = LABEL.matcher(written);
        if (!m.find()) {
            return Optional.empty();
        }
        String number = String.valueOf(Integer.parseInt(m.group(1)));   // "03" -> "3"
        String letter = m.group(2) != null ? m.group(2) : m.group(3);
        String subPart = letter == null ? "" : letter.toLowerCase();
        boolean continued = CONTINUED.matcher(written).find();
        return Optional.of(new ParsedLabel(number, subPart, continued));
    }

    /** True if the text is only a continuation note without a number ("contd.", "continued"). */
    public static boolean isContinuationOnly(String written) {
        return written != null && CONTINUED.matcher(written).find() && parse(written).isEmpty();
    }
}
