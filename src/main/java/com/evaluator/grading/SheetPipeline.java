package com.evaluator.grading;

import com.evaluator.ai.AiCallException;
import com.evaluator.ai.QuotaExhaustedException;
import com.evaluator.db.ExamRepository;
import com.evaluator.db.RubricRepository;
import com.evaluator.db.SheetJobRepository;
import com.evaluator.model.Exam;
import com.evaluator.model.Flag;
import com.evaluator.model.NameSource;
import com.evaluator.model.PipelineStep;
import com.evaluator.model.Rubric;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import com.evaluator.pdf.PdfOpenException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.EnumSet;
import java.util.Set;

/**
 * Takes one sheet from where it was left to READY_FOR_REVIEW:
 * <pre>
 *   NONE ──Step A──► TRANSCRIBED ──Step B──► GRADED (READY_FOR_REVIEW)
 * </pre>
 * Each step is saved before the next starts, so a crash or app restart continues from the
 * last saved step, and a finished step is never repeated.
 *
 * <p>Errors: a broken PDF or a repeated AI failure marks the sheet FAILED with a reason the
 * teacher can read. A used-up daily quota puts the sheet back in the queue (never FAILED) and
 * is passed on so the batch can pause.
 */
public class SheetPipeline {

    private static final Logger log = LoggerFactory.getLogger(SheetPipeline.class);

    private final TranscriptionService transcription;
    private final GradingService grading;
    private final SheetJobRepository jobs;
    private final ExamRepository exams;
    private final RubricRepository rubrics;

    public SheetPipeline(TranscriptionService transcription, GradingService grading, SheetJobRepository jobs,
                         ExamRepository exams, RubricRepository rubrics) {
        this.transcription = transcription;
        this.grading = grading;
        this.jobs = jobs;
        this.exams = exams;
        this.rubrics = rubrics;
    }

    /**
     * Processes one sheet.
     *
     * @return the sheet's final state
     * @throws QuotaExhaustedException if the daily quota ran out (the sheet is back in the queue)
     */
    public SheetJob process(long jobId) {
        SheetJob job = jobs.findById(jobId).orElseThrow(() -> new IllegalArgumentException("No sheet " + jobId));
        try {
            Exam exam = exams.findById(job.examId()).orElseThrow();
            Rubric rubric = rubrics.load(exam.id());
            if (!rubric.approved()) {
                jobs.markFailed(jobId, "The rubric for this exam is not approved yet.");
                return reload(jobId);
            }

            // ---- Step A ----
            if (job.lastStep() == PipelineStep.NONE) {
                jobs.updateStatus(jobId, SheetStatus.TRANSCRIBING);
                TranscriptionService.Outcome a = transcription.transcribe(job, RubricService.questionHint(rubric.questions()));
                jobs.updatePageCount(jobId, a.pageCount());

                Set<Flag> flags = EnumSet.noneOf(Flag.class);
                flags.addAll(job.flags());
                if (a.allPagesBad()) {
                    flags.add(Flag.BAD_SCAN);
                    jobs.updateFlags(jobId, flags);
                    jobs.markFailed(jobId, "Bad scan: every page failed the quality check. Please rescan.");
                    jobs.updateStatus(jobId, SheetStatus.BAD_SCAN);
                    return reload(jobId);
                }
                if (a.wrongFile()) {
                    jobs.markFailed(jobId, "This file doesn't look like an answer sheet.");
                    jobs.updateStatus(jobId, SheetStatus.WRONG_FILE);
                    return reload(jobId);
                }
                if (!a.badScanPages().isEmpty() || !a.lowLegibilityPages().isEmpty() || !a.lowResolutionPages().isEmpty()) {
                    flags.add(Flag.BAD_SCAN);
                }
                useNameFromSheetIfNeeded(job, a, flags);
                jobs.updateFlags(jobId, flags);
                jobs.updateStep(jobId, PipelineStep.TRANSCRIBED, SheetStatus.GRADING);
                job = reload(jobId);
            }

            // ---- Step B ----
            if (job.lastStep() == PipelineStep.TRANSCRIBED) {
                jobs.updateStatus(jobId, SheetStatus.GRADING);
                grading.gradeSheet(job, exam, rubric, null);
                jobs.updateStep(jobId, PipelineStep.GRADED, SheetStatus.READY_FOR_REVIEW);
            }
            return reload(jobId);

        } catch (QuotaExhaustedException e) {
            jobs.updateStatus(jobId, SheetStatus.QUEUED);   // try again after the reset; saved steps are kept
            throw e;
        } catch (PdfOpenException e) {
            jobs.markFailed(jobId, e.getMessage());
        } catch (AiCallException e) {
            jobs.markFailed(jobId, "AI problem: " + e.getMessage());
        } catch (Exception e) {
            log.error("Sheet {} failed unexpectedly", jobId, e);
            jobs.markFailed(jobId, "Unexpected error: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " (" + e.getMessage() + ")"));
        }
        return reload(jobId);
    }

    /** If the file name had no USN/name, use what the AI read on page 1 and ask the teacher to confirm. */
    private void useNameFromSheetIfNeeded(SheetJob job, TranscriptionService.Outcome a, Set<Flag> flags) {
        boolean missingUsn = job.usn() == null || job.usn().isBlank();
        boolean missingName = job.studentName() == null || job.studentName().isBlank();
        if (!missingUsn && !missingName) {
            return;
        }
        String usn = missingUsn ? a.usn() : job.usn();
        String name = missingName ? a.studentName() : job.studentName();
        if ((missingUsn && a.usn() != null) || (missingName && a.studentName() != null)) {
            jobs.updateStudent(job.id(), usn, name, NameSource.SHEET);
            flags.add(Flag.NAME_FROM_SHEET);
        }
        if (name == null || name.isBlank()) {
            flags.add(Flag.NAME_MISSING);
        }
    }

    private SheetJob reload(long jobId) {
        return jobs.findById(jobId).orElseThrow();
    }
}
