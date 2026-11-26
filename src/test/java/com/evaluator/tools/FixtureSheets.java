package com.evaluator.tools;

import com.evaluator.ai.TranscriptMapper;
import com.evaluator.ai.dto.GradingResponse;
import com.evaluator.ai.dto.RubricResponse;
import com.evaluator.ai.dto.TranscriptionResponse;
import com.evaluator.model.AnswerBlock;
import com.evaluator.model.AnswerError;
import com.evaluator.model.Flag;
import com.evaluator.model.PageTranscript;
import com.evaluator.model.PointResult;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.QuestionStatus;
import com.evaluator.model.RubricPoint;
import com.evaluator.pdf.SheetPdfInput;
import com.evaluator.util.Json;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the mock JSON fixtures into the writer's input. This is a SIMPLE stand-in for the
 * real grading pipeline (Milestone 3), just enough to check the PDF engine:
 * marks are clamped and summed, but evidence is not verified and blocks are matched to
 * questions with a small regex instead of the real grouper.
 */
public final class FixtureSheets {

    public static final Path FIXTURES = Path.of("sample-data", "fixtures");
    /** A number, then optionally a sub-part letter: "5(b)", "5 (b)" or "5b", but not the "c" of "contd". */
    private static final Pattern LABEL = Pattern.compile("(\\d+)\\s*(?:\\(\\s*([a-z])\\s*\\)|([a-z])\\b)?",
            Pattern.CASE_INSENSITIVE);

    private FixtureSheets() {
    }

    public static List<Question> rubric() {
        RubricResponse r = Json.read(read(FIXTURES.resolve("rubric.json")), RubricResponse.class);
        return r.questions().stream().map(q -> new Question(q.number(), q.subPart(), q.text(), q.maxMarks(), q.type(),
                q.points().stream().map(p -> new RubricPoint(p.text(), p.marks())).toList(), null)).toList();
    }

    public static List<PageTranscript> transcripts(String sheetKey) {
        TranscriptionResponse t = Json.read(read(sheetDir(sheetKey).resolve("transcription.json")),
                TranscriptionResponse.class);
        return t.pages().stream().map(TranscriptMapper::toModel).toList();
    }

    public static GradingResponse grading(String sheetKey) {
        return Json.read(read(sheetDir(sheetKey).resolve("grading.json")), GradingResponse.class);
    }

    /** Builds the PDF writer input for a fixture sheet, given its page images. */
    public static SheetPdfInput build(String examName, String sheetKey, List<BufferedImage> pageImages) {
        List<Question> rubric = rubric();
        List<PageTranscript> pages = transcripts(sheetKey);
        GradingResponse grading = grading(sheetKey);

        Map<String, String> blockQuestions = new HashMap<>();
        Map<String, List<Integer>> pagesByQuestion = new HashMap<>();
        for (PageTranscript page : pages) {
            for (AnswerBlock block : page.blocks()) {
                String label = questionLabel(block, rubric);
                if (label != null) {
                    blockQuestions.put(block.id(), label);
                    pagesByQuestion.computeIfAbsent(label, k -> new ArrayList<>()).add(page.page());
                }
            }
        }

        List<QuestionResult> results = new ArrayList<>();
        for (Question q : rubric) {
            GradingResponse.QuestionGrade grade = grading.questions().stream()
                    .filter(g -> g.question().equalsIgnoreCase(q.label())).findFirst().orElse(null);
            results.add(grade == null ? QuestionResult.notAttempted(q.label(), q.maxMarks())
                    : toResult(q, grade, pagesByQuestion.getOrDefault(q.label(), List.of())));
        }

        List<SheetPdfInput.PageInput> pageInputs = new ArrayList<>();
        for (PageTranscript page : pages) {
            pageInputs.add(new SheetPdfInput.PageInput(page.page(), pageImages.get(page.page() - 1), page.blocks()));
        }
        String[] parts = sheetKey.split("_", 2);
        String name = parts.length > 1 ? parts[1].replace('_', ' ') : "";
        return new SheetPdfInput(examName, name, parts[0], rubric, results, pageInputs, blockQuestions,
                grading.strengths(), grading.improvements(), false);
    }

    private static QuestionResult toResult(Question q, GradingResponse.QuestionGrade grade, List<Integer> pages) {
        List<PointResult> points = new ArrayList<>();
        double awarded = 0;
        for (GradingResponse.PointGrade p : grade.points()) {
            RubricPoint rp = q.points().get(p.pointIndex());
            double marks = Math.max(0, Math.min(rp.marks(), p.marksAwarded()));   // clamp
            awarded += marks;
            points.add(new PointResult(p.pointIndex(), rp.text(), p.status(), marks, rp.marks(), p.evidence(),
                    p.itemIds(), true));
        }
        List<AnswerError> errors = new ArrayList<>();
        for (int i = 0; i < grade.errors().size(); i++) {
            GradingResponse.ErrorEntry e = grade.errors().get(i);
            errors.add(new AnswerError(i + 1, e.kind(), e.comment(), e.marksDeducted(), e.itemIds()));
        }
        Set<Flag> flags = EnumSet.noneOf(Flag.class);
        if (grade.alternativeAnswer()) {
            flags.add(Flag.ALTERNATIVE_ANSWER);
        }
        if (grade.confidence() < 0.6) {
            flags.add(Flag.LOW_CONFIDENCE);
        }
        return new QuestionResult(q.label(), QuestionStatus.GRADED, points, errors, awarded, q.maxMarks(),
                grade.confidence(), grade.feedback(), grade.alternativeAnswer(), flags,
                pages.stream().distinct().sorted().toList(), false);
    }

    /** "Q1 contd." → "1", "5(b)" → "5b"; falls back to the AI's guess when there's no label. */
    static String questionLabel(AnswerBlock block, List<Question> rubric) {
        String text = block.writtenLabel().isBlank() ? block.guessedQuestion() : block.writtenLabel();
        Matcher m = LABEL.matcher(text);
        if (!m.find()) {
            return null;
        }
        String letter = m.group(2) != null ? m.group(2) : m.group(3);
        String label = m.group(1) + (letter == null ? "" : letter.toLowerCase());
        return rubric.stream().anyMatch(q -> q.label().equals(label)) ? label : null;
    }

    private static Path sheetDir(String sheetKey) {
        return FIXTURES.resolve("sheets").resolve(sheetKey);
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
