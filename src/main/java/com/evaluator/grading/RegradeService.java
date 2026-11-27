package com.evaluator.grading;

import com.evaluator.ai.AiCallException;
import com.evaluator.db.ExamRepository;
import com.evaluator.db.ResultRepository;
import com.evaluator.db.RubricRepository;
import com.evaluator.db.SheetJobRepository;
import com.evaluator.db.TranscriptRepository;
import com.evaluator.db.TranscriptRepository.EditType;
import com.evaluator.model.Exam;
import com.evaluator.model.PipelineStep;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.Rubric;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Re-grading. It always reuses the saved transcripts, so ONLY Step B runs (Step A is never
 * repeated, and no page images are sent for transcription again).
 *
 * <ul>
 *   <li>The teacher fixed a misread transcript, or moved a block to another question:
 *       re-grade that one question on that one sheet.</li>
 *   <li>The teacher changed the rubric after grading: re-grade the changed questions on every
 *       graded sheet, optionally skipping sheets the teacher already edited or approved.</li>
 * </ul>
 */
public class RegradeService {

    private static final Logger log = LoggerFactory.getLogger(RegradeService.class);

    /** What a rubric-change re-grade did. */
    public record Report(int regraded, int skipped, List<String> failures) {
    }

    private final GradingService grading;
    private final SheetJobRepository jobs;
    private final ExamRepository exams;
    private final RubricRepository rubrics;
    private final TranscriptRepository transcripts;
    private final ResultRepository results;

    public RegradeService(GradingService grading, SheetJobRepository jobs, ExamRepository exams,
                          RubricRepository rubrics, TranscriptRepository transcripts, ResultRepository results) {
        this.grading = grading;
        this.jobs = jobs;
        this.exams = exams;
        this.rubrics = rubrics;
        this.transcripts = transcripts;
        this.results = results;
    }

    /** Teacher corrected what the AI read for one item: save it and re-grade that question. */
    public QuestionResult fixTranscriptAndRegrade(long sheetId, String itemId, String correctedText, String label) {
        transcripts.saveEdit(sheetId, EditType.ITEM_TEXT, itemId, correctedText);
        return regradeQuestion(sheetId, label);
    }

    /** Several corrected items of one question: save them all, then re-grade once. */
    public QuestionResult fixTranscriptsAndRegrade(long sheetId, java.util.Map<String, String> correctedTexts,
                                                   String label) {
        correctedTexts.forEach((itemId, text) -> transcripts.saveEdit(sheetId, EditType.ITEM_TEXT, itemId, text));
        return regradeQuestion(sheetId, label);
    }

    /**
     * Teacher moved a block to another question (or to "unassigned"): save it and re-grade
     * both the old and the new question.
     */
    public void reassignBlockAndRegrade(long sheetId, String blockId, String oldLabel, String newLabel) {
        transcripts.saveEdit(sheetId, EditType.BLOCK_QUESTION, blockId,
                newLabel == null ? BlockGrouper.UNASSIGNED : newLabel);
        SheetJob job = jobs.findById(sheetId).orElseThrow();
        Exam exam = exams.findById(job.examId()).orElseThrow();
        Set<String> labels = new java.util.HashSet<>();
        if (oldLabel != null) {
            labels.add(oldLabel);
        }
        if (newLabel != null) {
            labels.add(newLabel);
        }
        grading.gradeSheet(job, exam, rubrics.load(exam.id()), labels);
    }

    /** Re-grades one question of one sheet (Step B only). */
    public QuestionResult regradeQuestion(long sheetId, String label) {
        SheetJob job = jobs.findById(sheetId).orElseThrow();
        Exam exam = exams.findById(job.examId()).orElseThrow();
        GradingService.Outcome outcome = grading.gradeSheet(job, exam, rubrics.load(exam.id()), Set.of(label));
        return outcome.results().stream().filter(r -> r.questionLabel().equals(label)).findFirst().orElseThrow();
    }

    /**
     * Graded sheets whose marks the teacher has already touched (edited or approved). The UI
     * warns about these before a rubric-change re-grade overwrites their marks.
     */
    public List<SheetJob> touchedSheets(long examId) {
        return gradedSheets(examId).stream().filter(RegradeService::touched).toList();
    }

    /**
     * After a rubric change: re-grade the given questions on every graded sheet.
     *
     * @param skipTouched true = leave sheets the teacher already edited or approved alone
     */
    public Report regradeAfterRubricChange(long examId, Set<String> labels, boolean skipTouched) {
        Exam exam = exams.findById(examId).orElseThrow();
        Rubric rubric = rubrics.load(examId);
        int regraded = 0;
        int skipped = 0;
        List<String> failures = new ArrayList<>();
        for (SheetJob job : gradedSheets(examId)) {
            if (skipTouched && touched(job)) {
                skipped++;
                continue;
            }
            try {
                grading.gradeSheet(job, exam, rubric, labels);
                if (job.status() == SheetStatus.APPROVED) {
                    jobs.updateStatus(job.id(), SheetStatus.READY_FOR_REVIEW);   // marks changed: approve again
                }
                regraded++;
            } catch (AiCallException e) {
                log.warn("Re-grade failed for sheet {}", job.id(), e);
                failures.add(job.displayName() + ": " + e.getMessage());
            }
        }
        return new Report(regraded, skipped, failures);
    }

    /** Sheets that have been graded (ready for review or approved). */
    public List<SheetJob> gradedSheets(long examId) {
        return jobs.findByExam(examId).stream()
                .filter(j -> j.lastStep() == PipelineStep.GRADED)
                .filter(j -> j.status() == SheetStatus.READY_FOR_REVIEW || j.status() == SheetStatus.APPROVED)
                .toList();
    }

    private static boolean touched(SheetJob job) {
        return job.teacherEdited() || job.status() == SheetStatus.APPROVED;
    }
}
