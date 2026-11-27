package com.evaluator.review;

import com.evaluator.db.ExamRepository;
import com.evaluator.db.OverrideRepository;
import com.evaluator.db.ResultRepository;
import com.evaluator.db.RubricRepository;
import com.evaluator.db.SheetJobRepository;
import com.evaluator.db.TranscriptRepository;
import com.evaluator.grading.GradingService;
import com.evaluator.grading.ScoreCalculator;
import com.evaluator.grading.SheetSummary;
import com.evaluator.grading.SheetTranscripts;
import com.evaluator.model.AnswerError;
import com.evaluator.model.ErrorKind;
import com.evaluator.model.Exam;
import com.evaluator.model.Flag;
import com.evaluator.model.NameSource;
import com.evaluator.model.PageTranscript;
import com.evaluator.model.PointResult;
import com.evaluator.model.PointStatus;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.QuestionStatus;
import com.evaluator.model.QuestionType;
import com.evaluator.model.Rubric;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import com.evaluator.model.TeacherOverride;
import com.evaluator.util.Json;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything the review screens do, without any JavaFX code (so it can be unit-tested).
 *
 * <p>Every edit is saved to the database immediately ("autosave"), so the teacher can stop
 * in the middle of a sheet, close the app, and continue days later. Each changed mark is
 * also logged as a {@link TeacherOverride} for the AI-vs-teacher agreement statistics.
 */
public class ReviewService {

    /** Status shown in the review inbox. */
    public enum InboxStatus {
        NEEDS_ATTENTION("Needs attention"),
        READY("Ready"),
        FAILED("Failed"),
        PROCESSING("Processing"),
        APPROVED("Approved");

        private final String label;

        InboxStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** One row of the review inbox. */
    public record InboxRow(SheetJob job, double score, double maxScore, int flagCount, Set<Flag> flags,
                           InboxStatus status) {
    }

    /** Everything the review screen shows for one sheet. */
    public record SheetView(SheetJob job, Exam exam, Rubric rubric, List<PageTranscript> pages,
                            List<QuestionResult> results, Map<String, String> blockQuestions, SheetSummary summary) {

        public double total() {
            return results.stream().mapToDouble(QuestionResult::awarded).sum();
        }

        public QuestionResult result(String label) {
            return results.stream().filter(r -> r.questionLabel().equals(label)).findFirst()
                    .orElse(null);
        }
    }

    private final SheetJobRepository jobs;
    private final ExamRepository exams;
    private final RubricRepository rubrics;
    private final ResultRepository results;
    private final OverrideRepository overrides;
    private final TranscriptRepository transcripts;
    private final GradingService grading;

    public ReviewService(SheetJobRepository jobs, ExamRepository exams, RubricRepository rubrics,
                         ResultRepository results, OverrideRepository overrides, TranscriptRepository transcripts,
                         GradingService grading) {
        this.jobs = jobs;
        this.exams = exams;
        this.rubrics = rubrics;
        this.results = results;
        this.overrides = overrides;
        this.transcripts = transcripts;
        this.grading = grading;
    }

    // ---- inbox -------------------------------------------------------------------------------

    /** Every sheet of the exam, "Needs attention" first, then by name. */
    public List<InboxRow> inbox(long examId) {
        Rubric rubric = rubrics.load(examId);
        double max = rubric.totalMarks();
        List<InboxRow> rows = new ArrayList<>();
        for (SheetJob job : jobs.findByExam(examId)) {
            List<QuestionResult> qs = results.findBySheet(job.id());
            Set<Flag> flags = EnumSet.noneOf(Flag.class);
            flags.addAll(job.flags());
            int count = job.flags().size();
            for (QuestionResult q : qs) {
                flags.addAll(q.flags());
                count += q.flags().size();
            }
            double score = qs.stream().mapToDouble(QuestionResult::awarded).sum();
            rows.add(new InboxRow(job, score, max, count, flags, statusOf(job, count)));
        }
        rows.sort(Comparator.comparing(InboxRow::status)
                .thenComparing(r -> r.job().displayName(), String.CASE_INSENSITIVE_ORDER));
        return rows;
    }

    static InboxStatus statusOf(SheetJob job, int flagCount) {
        return switch (job.status()) {
            case APPROVED -> InboxStatus.APPROVED;
            case READY_FOR_REVIEW -> flagCount > 0 ? InboxStatus.NEEDS_ATTENTION : InboxStatus.READY;
            case FAILED, BAD_SCAN, WRONG_FILE, CANCELLED -> InboxStatus.FAILED;
            default -> InboxStatus.PROCESSING;
        };
    }

    /**
     * Approves every sheet that is ready and has no flags at all. The UI must first warn that
     * these marks have not been reviewed by a human.
     *
     * @return how many sheets were approved
     */
    public int approveAllWithoutFlags(long examId) {
        int count = 0;
        for (InboxRow row : inbox(examId)) {
            if (row.status() == InboxStatus.READY) {
                jobs.approve(row.job().id());
                count++;
            }
        }
        return count;
    }

    // ---- one sheet ---------------------------------------------------------------------------

    public SheetView load(long sheetId) {
        SheetJob job = jobs.findById(sheetId).orElseThrow();
        Exam exam = exams.findById(job.examId()).orElseThrow();
        Rubric rubric = rubrics.load(exam.id());
        List<PageTranscript> pages = SheetTranscripts.load(transcripts, job);
        SheetSummary summary = jobs.loadSummaryJson(sheetId).map(s -> Json.read(s, SheetSummary.class))
                .orElse(SheetSummary.empty());
        // Results in rubric order; a rubric question without a result yet shows as not attempted.
        List<QuestionResult> ordered = new ArrayList<>();
        for (Question q : rubric.questions()) {
            ordered.add(results.find(sheetId, q.label()).orElse(QuestionResult.notAttempted(q.label(), q.maxMarks())));
        }
        return new SheetView(job, exam, rubric, pages, ordered, grading.blockAssignments(job, rubric), summary);
    }

    public void approve(long sheetId) {
        jobs.approve(sheetId);
    }

    /** Teacher typed or confirmed the student's USN and name. */
    public void updateStudent(long sheetId, String usn, String name) {
        SheetJob job = jobs.findById(sheetId).orElseThrow();
        jobs.updateStudent(sheetId, blankToNull(usn), blankToNull(name), NameSource.TEACHER);
        Set<Flag> flags = EnumSet.noneOf(Flag.class);
        flags.addAll(job.flags());
        flags.remove(Flag.NAME_FROM_SHEET);
        if (name != null && !name.isBlank()) {
            flags.remove(Flag.NAME_MISSING);
        }
        jobs.updateFlags(sheetId, flags);
    }

    // ---- editing marks -----------------------------------------------------------------------

    /** Teacher changed one rubric point's marks. Clamped to 0..max and rounded to half marks. */
    public QuestionResult setPointMarks(long sheetId, String label, int pointIndex, double marks) {
        QuestionResult current = current(sheetId, label);
        List<PointResult> points = new ArrayList<>();
        double before = 0;
        double after = 0;
        for (PointResult p : current.points()) {
            if (p.pointIndex() == pointIndex) {
                before = p.marksAwarded();
                after = ScoreCalculator.clampPoint(marks, p.maxMarks());
                PointStatus status = after <= 0 ? PointStatus.MISSING
                        : after >= p.maxMarks() ? PointStatus.FULL : PointStatus.PARTIAL;
                points.add(new PointResult(p.pointIndex(), p.pointText(), status, after, p.maxMarks(), p.evidence(),
                        p.itemIds(), p.evidenceVerified()));
            } else {
                points.add(p);
            }
        }
        QuestionResult edited = copy(current, points, current.errors(), ScoreCalculator.total(points), current.status());
        logOverride(sheetId, label, pointIndex, before, after);
        return save(sheetId, edited);
    }

    /**
     * For questions without rubric points to tick (not attempted, needs manual check): the
     * teacher sets the question's marks directly.
     */
    public QuestionResult setQuestionMarks(long sheetId, String label, double marks) {
        QuestionResult current = current(sheetId, label);
        double clamped = Math.max(0, Math.min(current.maxMarks(), ScoreCalculator.roundToHalf(marks)));
        QuestionStatus status = current.status() == QuestionStatus.NOT_ATTEMPTED && clamped == 0
                ? QuestionStatus.NOT_ATTEMPTED : QuestionStatus.GRADED;
        logOverride(sheetId, label, -1, current.awarded(), clamped);
        return save(sheetId, copy(current, current.points(), current.errors(), clamped, status));
    }

    public QuestionResult editErrorComment(long sheetId, String label, int errorNumber, String comment) {
        QuestionResult current = current(sheetId, label);
        List<AnswerError> errors = current.errors().stream()
                .map(e -> e.number() == errorNumber
                        ? new AnswerError(e.number(), e.kind(), comment, e.deduction(), e.itemIds()) : e)
                .toList();
        return save(sheetId, copy(current, current.points(), errors, current.awarded(), current.status()));
    }

    public QuestionResult deleteError(long sheetId, String label, int errorNumber) {
        QuestionResult current = current(sheetId, label);
        List<AnswerError> errors = renumber(current.errors().stream().filter(e -> e.number() != errorNumber).toList());
        return save(sheetId, copy(current, current.points(), errors, current.awarded(), current.status()));
    }

    /** Adds a marker (shown on the PDF). It doesn't change marks: marks come from the points. */
    public QuestionResult addError(long sheetId, String label, ErrorKind kind, String comment, double deduction,
                                   List<String> itemIds) {
        QuestionResult current = current(sheetId, label);
        List<AnswerError> errors = new ArrayList<>(current.errors());
        errors.add(new AnswerError(errors.size() + 1, kind, comment, Math.max(0, deduction), itemIds));
        return save(sheetId, copy(current, current.points(), errors, current.awarded(), current.status()));
    }

    // ---- helpers -------------------------------------------------------------------------------

    private QuestionResult current(long sheetId, String label) {
        return results.find(sheetId, label).orElseGet(() -> {
            // A rubric question with no stored result (e.g. added later): start from "not attempted".
            Question q = rubrics.load(jobs.findById(sheetId).orElseThrow().examId()).find(label).orElseThrow();
            QuestionResult fresh = QuestionResult.notAttempted(label, q.maxMarks());
            results.saveAiResult(sheetId, fresh, 0);
            return fresh;
        });
    }

    private QuestionResult save(long sheetId, QuestionResult edited) {
        results.saveTeacherEdit(sheetId, edited);
        jobs.setTeacherEdited(sheetId, true);
        SheetJob job = jobs.findById(sheetId).orElseThrow();
        if (job.status() == SheetStatus.APPROVED) {
            jobs.updateStatus(sheetId, SheetStatus.READY_FOR_REVIEW);   // changed after approval: approve again
        }
        return edited;
    }

    private void logOverride(long sheetId, String label, int pointIndex, double before, double after) {
        if (before == after) {
            return;
        }
        SheetJob job = jobs.findById(sheetId).orElseThrow();
        QuestionType type = rubrics.load(job.examId()).find(label).map(Question::type).orElse(QuestionType.THEORY);
        overrides.insert(new TeacherOverride(sheetId, label, pointIndex, type, before, after, Instant.now()));
    }

    private static QuestionResult copy(QuestionResult r, List<PointResult> points, List<AnswerError> errors,
                                       double awarded, QuestionStatus status) {
        return new QuestionResult(r.questionLabel(), status, points, errors, awarded, r.maxMarks(), r.confidence(),
                r.feedback(), r.alternativeAnswer(), r.flags(), r.pages(), true);
    }

    private static List<AnswerError> renumber(List<AnswerError> errors) {
        List<AnswerError> out = new ArrayList<>();
        for (AnswerError e : errors) {
            out.add(new AnswerError(out.size() + 1, e.kind(), e.comment(), e.deduction(), e.itemIds()));
        }
        return out;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
