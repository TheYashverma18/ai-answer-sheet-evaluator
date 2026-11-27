package com.evaluator.db;

import com.evaluator.model.AnswerBlock;
import com.evaluator.model.Exam;
import com.evaluator.model.Flag;
import com.evaluator.model.LabelSource;
import com.evaluator.model.NameSource;
import com.evaluator.model.PageTranscript;
import com.evaluator.model.PipelineStep;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.QuestionType;
import com.evaluator.model.Rubric;
import com.evaluator.model.RubricPoint;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import com.evaluator.model.TeacherOverride;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Repositories against a fresh in-memory H2 database per test. */
class RepositoryTest {

    private Database db;
    private ExamRepository exams;
    private RubricRepository rubrics;
    private SheetJobRepository jobs;
    private Exam exam;

    @BeforeEach
    void setUp() {
        db = Database.openInMemory("test-" + UUID.randomUUID());
        exams = new ExamRepository(db);
        rubrics = new RubricRepository(db);
        jobs = new SheetJobRepository(db);
        exam = exams.insert(Exam.create("Internal Test 1", "Data Structures", 25, "Java only"));
    }

    @AfterEach
    void tearDown() {
        db.close();
    }

    @Test
    void schemaCanRunTwice() {
        // Startup runs schema.sql every time; it must not fail on an existing database.
        Database.openInMemory("twice").close();
        assertTrue(exam.id() > 0);
    }

    @Test
    void examRoundTrip() {
        Exam loaded = exams.findById(exam.id()).orElseThrow();

        assertEquals("Internal Test 1", loaded.name());
        assertEquals("Java only", loaded.instructions());
        assertEquals(1, exams.findAll().size());
    }

    @Test
    void rubricSaveLoadAndApprove() {
        List<Question> questions = List.of(
                new Question("1", "", "What is polymorphism?", 5, QuestionType.THEORY,
                        List.of(new RubricPoint("Definition", 1), new RubricPoint("Overloading", 1.5),
                                new RubricPoint("Overriding", 1.5), new RubricPoint("Example", 1)), null),
                new Question("5", "a", "Define a stack.", 2, QuestionType.THEORY,
                        List.of(new RubricPoint("Linear", 1), new RubricPoint("LIFO", 1)), null));

        rubrics.save(exam.id(), questions);
        Rubric draft = rubrics.load(exam.id());

        assertFalse(draft.approved());
        assertEquals(questions, draft.questions(), "order, points and sub-parts must survive");

        int version = rubrics.approve(exam.id());
        assertEquals(1, version);
        assertTrue(rubrics.load(exam.id()).approved());

        // Saving again replaces the rubric instead of adding to it.
        rubrics.save(exam.id(), questions.subList(0, 1));
        assertEquals(1, rubrics.load(exam.id()).questions().size());
    }

    @Test
    void duplicateFileIsDetectedByHash() {
        jobs.insert(SheetJob.queued(exam.id(), "a.pdf", "hash-1", "1RV23CS001", "Asha", NameSource.FILE_NAME));

        assertTrue(jobs.findByHash(exam.id(), "hash-1").isPresent());
        assertFalse(jobs.findByHash(exam.id(), "hash-2").isPresent());
    }

    @Test
    void claimNextNeverHandsOutTheSameSheetTwice() {
        jobs.insert(SheetJob.queued(exam.id(), "a.pdf", "h1", null, null, NameSource.UNKNOWN));
        jobs.insert(SheetJob.queued(exam.id(), "b.pdf", "h2", null, null, NameSource.UNKNOWN));

        SheetJob first = jobs.claimNext(exam.id()).orElseThrow();
        SheetJob second = jobs.claimNext(exam.id()).orElseThrow();
        Optional<SheetJob> third = jobs.claimNext(exam.id());

        assertFalse(first.id() == second.id());
        assertEquals(SheetStatus.TRANSCRIBING, first.status());
        assertEquals(1, first.attempts());
        assertTrue(third.isEmpty());
    }

    @Test
    void crashRecoveryRequeuesAndContinuesFromTheSavedStep() {
        SheetJob job = jobs.insert(SheetJob.queued(exam.id(), "a.pdf", "h1", null, null, NameSource.UNKNOWN));
        jobs.claimNext(exam.id());
        jobs.updateStep(job.id(), PipelineStep.TRANSCRIBED, SheetStatus.GRADING);
        // ... app crashes here while grading ...

        int requeued = jobs.requeueInProgress();
        SheetJob reclaimed = jobs.claimNext(exam.id()).orElseThrow();

        assertEquals(1, requeued);
        assertEquals(PipelineStep.TRANSCRIBED, reclaimed.lastStep());
        assertEquals(SheetStatus.GRADING, reclaimed.status(), "Step A must not run again");
    }

    @Test
    void flagsAndCountsAreStored() {
        SheetJob job = jobs.insert(SheetJob.queued(exam.id(), "a.pdf", "h1", null, null, NameSource.UNKNOWN));
        jobs.updateFlags(job.id(), Set.of(Flag.BAD_SCAN, Flag.SUSPICIOUS));
        jobs.markFailed(job.id(), "Password-protected PDF");

        SheetJob loaded = jobs.findById(job.id()).orElseThrow();
        Map<SheetStatus, Integer> counts = jobs.countByStatus(exam.id());

        assertEquals(Set.of(Flag.BAD_SCAN, Flag.SUSPICIOUS), loaded.flags());
        assertEquals("Password-protected PDF", loaded.failureReason());
        assertEquals(1, counts.get(SheetStatus.FAILED));
    }

    @Test
    void transcriptCacheAndTeacherEdits() {
        TranscriptRepository transcripts = new TranscriptRepository(db);
        SheetJob job = jobs.insert(SheetJob.queued(exam.id(), "a.pdf", "h1", null, null, NameSource.UNKNOWN));
        PageTranscript page = new PageTranscript(2, 0, 0.9, true, null, null,
                List.of(new AnswerBlock("p2-b1", 2, "Q4", "", LabelSource.WRITTEN, 0.9, false, List.of())));

        transcripts.saveTranscript("h1", page);
        transcripts.saveEdit(job.id(), TranscriptRepository.EditType.BLOCK_QUESTION, "p2-b1", "3");
        transcripts.saveEdit(job.id(), TranscriptRepository.EditType.BLOCK_QUESTION, "p2-b1", "8"); // replaces

        assertEquals(page, transcripts.findTranscript("h1", 2).orElseThrow());
        assertTrue(transcripts.findTranscript("h1", 1).isEmpty());
        assertEquals(Map.of("p2-b1", "8"),
                transcripts.findEdits(job.id(), TranscriptRepository.EditType.BLOCK_QUESTION));
    }

    @Test
    void teacherEditKeepsTheOriginalAiMarks() {
        ResultRepository results = new ResultRepository(db);
        OverrideRepository overrides = new OverrideRepository(db);
        SheetJob job = jobs.insert(SheetJob.queued(exam.id(), "a.pdf", "h1", null, null, NameSource.UNKNOWN));
        QuestionResult ai = QuestionResult.notAttempted("1", 5);

        results.saveAiResult(job.id(), ai, 1);
        QuestionResult edited = new QuestionResult("1", ai.status(), List.of(), List.of(), 2, 5, 1.0,
                "Teacher gave 2", false, Set.of(), List.of(), true);
        results.saveTeacherEdit(job.id(), edited);
        overrides.insert(new TeacherOverride(job.id(), "1", -1, QuestionType.THEORY, 0, 2, Instant.now()));

        assertEquals(2.0, results.find(job.id(), "1").orElseThrow().awarded());
        assertEquals(1, overrides.findByExam(exam.id()).size());
        assertEquals(Map.of("1", 1), results.rubricVersions(job.id()));
    }

    @Test
    void appStateAndAiLog() {
        AppStateRepository state = new AppStateRepository(db);
        AiCallLogRepository log = new AiCallLogRepository(db);
        SheetJob job = jobs.insert(SheetJob.queued(exam.id(), "a.pdf", "h1", null, null, NameSource.UNKNOWN));

        state.put("batch.tipShown", "true");
        log.insert(new AiCallLogRepository.AiCallLog(exam.id(), job.id(), "GRADE", "mock", "{}", "STOP",
                null, 12, Instant.now()));

        assertEquals("true", state.get("batch.tipShown").orElseThrow());
        assertEquals("{}", log.findBySheet(job.id()).get(0).rawResponse());
    }

    @Test
    void deletingAnExamRemovesItsSheets() {
        jobs.insert(SheetJob.queued(exam.id(), "a.pdf", "h1", null, null, NameSource.UNKNOWN));

        exams.delete(exam.id());

        assertTrue(jobs.findByExam(exam.id()).isEmpty());
    }

    @Test
    void restoreBringsBackTheBackupAndKeepsTheCurrentDataAsACopy(@TempDir Path dir) throws Exception {
        Database fileDb = Database.openFile(dir);
        ExamRepository repo = new ExamRepository(fileDb);
        repo.insert(Exam.create("In the backup", "CS", 10, ""));
        Path zip = dir.resolve("backup.zip");
        fileDb.backupTo(zip);
        repo.insert(Exam.create("Added after the backup", "CS", 10, ""));
        fileDb.close();

        Database.scheduleRestore(dir, zip);
        Database restored = Database.openFile(dir);   // the restore happens on the next start
        try {
            assertEquals(List.of("In the backup"),
                    new ExamRepository(restored).findAll().stream().map(Exam::name).toList());
            try (var files = Files.list(dir.resolve("db"))) {
                assertTrue(files.anyMatch(f -> f.getFileName().toString().startsWith("before-restore-")),
                        "the data from before the restore is kept");
            }
        } finally {
            restored.close();
        }
    }

    @Test
    void restoreRejectsFilesThatAreNotBackups(@TempDir Path dir) throws Exception {
        Path notBackup = dir.resolve("photo.zip");
        Files.writeString(notBackup, "not a zip");

        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                () -> Database.scheduleRestore(dir, notBackup));
    }

    @Test
    void fileDatabaseSurvivesARestartAndCanBeBackedUp(@TempDir Path dir) {
        Database fileDb = Database.openFile(dir);
        long id = new ExamRepository(fileDb).insert(Exam.create("Persisted", "CS", 10, "")).id();
        fileDb.backupTo(dir.resolve("backup.zip"));
        fileDb.close();

        Database reopened = Database.openFile(dir);
        try {
            assertEquals("Persisted", new ExamRepository(reopened).findById(id).orElseThrow().name());
            assertTrue(Files.exists(dir.resolve("backup.zip")));
        } finally {
            reopened.close();
        }
    }
}
