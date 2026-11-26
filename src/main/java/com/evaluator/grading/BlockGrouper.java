package com.evaluator.grading;

import com.evaluator.grading.QuestionLabelParser.ParsedLabel;
import com.evaluator.model.AnswerAttempt;
import com.evaluator.model.AnswerBlock;
import com.evaluator.model.Box;
import com.evaluator.model.Flag;
import com.evaluator.model.GroupedAnswer;
import com.evaluator.model.LabelSource;
import com.evaluator.model.PageTranscript;
import com.evaluator.model.Question;
import com.evaluator.model.Rubric;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Collects the answer blocks of a sheet into one {@link GroupedAnswer} per rubric question.
 *
 * <p>Students answer in any order (Q3, Q4, Q1 ...) and continue answers on later pages, so
 * blocks are grouped by the question number the student WROTE, never by page order.
 *
 * <p>How a block's question is decided, in this order:
 * <ol>
 *   <li>the teacher reassigned it in the review screen;</li>
 *   <li>the label the student wrote, if it names a question in the rubric (the question paper
 *       never overrides a clearly written label);</li>
 *   <li>the AI's guess, made by matching the content to the question paper (flag GUESSED_LABEL);</li>
 *   <li>a block marked only "contd." joins the block just before it;</li>
 *   <li>otherwise it is UNASSIGNED and the teacher must place it.</li>
 * </ol>
 *
 * <p>Attempts: a block starts a SECOND attempt only when the student wrote the same label
 * again without "contd." (e.g. "Q2" twice). Sub-parts ("5(a)", "5(b)") are separate rubric
 * questions. A block labelled just "5" when the rubric has 5a and 5b is given to both parts.
 */
public class BlockGrouper {

    /** Value a teacher assignment can have to say "this block belongs to no question". */
    public static final String UNASSIGNED = "UNASSIGNED";

    /**
     * @param answers         one entry per rubric question, in rubric order (empty attempts = not attempted)
     * @param blockQuestions  block id → the first rubric question it was given to (for the PDF and question map)
     * @param unassigned      blocks that could not be placed
     * @param flags           per question label: GUESSED_LABEL, ANSWERED_TWICE
     */
    public record Grouping(Map<String, GroupedAnswer> answers, Map<String, String> blockQuestions,
                           List<AnswerBlock> unassigned, Map<String, Set<Flag>> flags) {

        public Set<Flag> flagsFor(String label) {
            return flags.getOrDefault(label, Set.of());
        }
    }

    /**
     * @param pages               Step A transcripts of every page
     * @param rubric              the approved rubric
     * @param teacherAssignments  block id → rubric label (or {@link #UNASSIGNED}) set in the review screen
     */
    public Grouping group(List<PageTranscript> pages, Rubric rubric, Map<String, String> teacherAssignments) {
        // Physical reading order: page by page, top to bottom.
        List<AnswerBlock> blocks = new ArrayList<>();
        pages.forEach(p -> blocks.addAll(p.blocks()));
        blocks.sort(Comparator.comparingInt(AnswerBlock::page).thenComparingInt(BlockGrouper::top));

        Map<String, List<List<AnswerBlock>>> attempts = new LinkedHashMap<>();   // label -> attempts
        Map<String, Set<String>> writtenKeysSeen = new HashMap<>();              // label -> labels already written
        Map<String, Set<Flag>> flags = new HashMap<>();
        Map<String, String> blockQuestions = new LinkedHashMap<>();
        List<AnswerBlock> unassigned = new ArrayList<>();
        List<String> previousTargets = List.of();

        for (AnswerBlock block : blocks) {
            Target target = decide(block, rubric, teacherAssignments, previousTargets);
            if (target.labels().isEmpty()) {
                unassigned.add(block);
                previousTargets = List.of();
                continue;
            }
            blockQuestions.put(block.id(), target.labels().get(0));
            for (String label : target.labels()) {
                List<List<AnswerBlock>> list = attempts.computeIfAbsent(label, k -> new ArrayList<>());
                Set<String> seen = writtenKeysSeen.computeIfAbsent(label, k -> new HashSet<>());
                boolean sameLabelWrittenAgain = target.writtenKey() != null && seen.contains(target.writtenKey());

                if (list.isEmpty() || (sameLabelWrittenAgain && !target.continuation())) {
                    list.add(new ArrayList<>());          // a new attempt
                }
                list.get(list.size() - 1).add(block);
                if (target.writtenKey() != null) {
                    seen.add(target.writtenKey());
                }
                if (target.guessed()) {
                    flags.computeIfAbsent(label, k -> EnumSet.noneOf(Flag.class)).add(Flag.GUESSED_LABEL);
                }
            }
            previousTargets = target.labels();
        }

        // One GroupedAnswer per rubric question, in rubric order.
        Map<String, GroupedAnswer> answers = new LinkedHashMap<>();
        for (Question q : rubric.questions()) {
            List<List<AnswerBlock>> list = attempts.getOrDefault(q.label(), List.of());
            List<AnswerAttempt> attemptList = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) {
                attemptList.add(new AnswerAttempt(i + 1, list.get(i)));
            }
            if (attemptList.size() > 1) {
                flags.computeIfAbsent(q.label(), k -> EnumSet.noneOf(Flag.class)).add(Flag.ANSWERED_TWICE);
            }
            answers.put(q.label(), new GroupedAnswer(q.label(), attemptList));
        }
        return new Grouping(answers, blockQuestions, unassigned, flags);
    }

    /**
     * Where one block goes.
     *
     * @param labels        rubric labels it belongs to (empty = unassigned)
     * @param writtenKey    the label the student wrote ("2", "5a"), or null if not written
     * @param continuation  the student marked it as a continuation
     * @param guessed       the question came from the AI's guess
     */
    private record Target(List<String> labels, String writtenKey, boolean continuation, boolean guessed) {
        static final Target NONE = new Target(List.of(), null, false, false);
    }

    private static Target decide(AnswerBlock block, Rubric rubric, Map<String, String> teacherAssignments,
                                 List<String> previousTargets) {
        // 1. Teacher's choice always wins.
        String assigned = teacherAssignments.get(block.id());
        if (assigned != null) {
            if (UNASSIGNED.equals(assigned)) {
                return Target.NONE;
            }
            List<String> labels = labelsFor(assigned, rubric);
            return labels.isEmpty() ? Target.NONE : new Target(labels, null, true, false);
        }

        // 2. The label the student wrote.
        Optional<ParsedLabel> written = QuestionLabelParser.parse(block.writtenLabel());
        if (written.isPresent()) {
            List<String> labels = labelsFor(written.get().label(), rubric);
            if (!labels.isEmpty()) {
                boolean continued = written.get().continuation() || block.continuation();
                return new Target(labels, written.get().label(), continued, false);
            }
        }

        // 3. The AI's guess (label missing, unclear, or not a question on this paper).
        Optional<ParsedLabel> guess = QuestionLabelParser.parse(block.guessedQuestion());
        if (guess.isPresent() && block.labelSource() != LabelSource.UNASSIGNED) {
            List<String> labels = labelsFor(guess.get().label(), rubric);
            if (!labels.isEmpty()) {
                return new Target(labels, null, true, true);   // a guess never counts as a second attempt
            }
        }

        // 4. "contd." with no number continues the previous block.
        boolean continuationOnly = block.continuation() || QuestionLabelParser.isContinuationOnly(block.writtenLabel());
        if (continuationOnly && !previousTargets.isEmpty()) {
            return new Target(previousTargets, null, true, false);
        }
        return Target.NONE;
    }

    /**
     * Rubric labels for a written label: "5a" → [5a]; "5" → [5] or, if the rubric splits Q5
     * into parts, [5a, 5b]; "5c" when the rubric has only 5a/5b → [5a, 5b]; unknown → [].
     */
    static List<String> labelsFor(String written, Rubric rubric) {
        Optional<ParsedLabel> parsed = QuestionLabelParser.parse(written);
        if (parsed.isEmpty()) {
            return List.of();
        }
        String label = parsed.get().label();
        if (rubric.find(label).isPresent()) {
            return List.of(rubric.find(label).get().label());
        }
        return rubric.questions().stream()
                .filter(q -> q.number().equals(parsed.get().number()))
                .map(Question::label)
                .toList();
    }

    private static int top(AnswerBlock block) {
        Box box = block.boundingBox();
        return box == null ? Integer.MAX_VALUE : box.yMin();
    }
}
