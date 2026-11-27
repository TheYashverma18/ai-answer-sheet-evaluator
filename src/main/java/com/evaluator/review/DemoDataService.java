package com.evaluator.review;

import com.evaluator.app.AppContext;
import com.evaluator.model.Exam;
import com.evaluator.model.NameSource;
import com.evaluator.model.SheetJob;
import com.evaluator.util.FileHasher;
import com.evaluator.util.FileNameParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * Loads the sample exam and the three sample answer sheets from {@code sample-data/} and
 * grades them, so the review screens can be tried (and demoed) without real scans.
 * Only offered in mock mode, so it never spends API calls.
 */
public class DemoDataService {

    public static final String DEMO_EXAM_NAME = "Demo: Data Structures & OOP, Internal Test 1";

    private final AppContext ctx;

    public DemoDataService(AppContext ctx) {
        this.ctx = ctx;
    }

    /** Creates the demo exam, approves its rubric and grades every sample sheet. Returns the exam. */
    public Exam load() throws Exception {
        if (!ctx.isMockMode()) {
            throw new IllegalStateException("Demo data is only available in mock mode.");
        }
        Path sample = Path.of("sample-data");
        Exam exam = ctx.exams().insert(Exam.create(DEMO_EXAM_NAME, "Computer Science", 25, "Java only")
                .withFiles(sample.resolve("exam/question-paper.pdf").toAbsolutePath().toString(),
                        sample.resolve("exam/answer-key.pdf").toAbsolutePath().toString()));
        exam = ctx.exams().findById(exam.id()).orElseThrow();

        // The (mock) AI drafts the rubric from the sample paper and key, then it is approved.
        ctx.rubricService().approve(exam, ctx.rubricService().generateDraft(exam));

        List<Path> sheets;
        try (Stream<Path> files = Files.list(sample.resolve("sheets"))) {
            sheets = files.filter(f -> f.toString().toLowerCase().endsWith(".pdf")).sorted().toList();
        }
        for (Path pdf : sheets) {
            FileNameParser.Student student = FileNameParser.parse(pdf.getFileName().toString()).orElse(null);
            SheetJob job = ctx.sheetJobs().insert(SheetJob.queued(exam.id(), pdf.toAbsolutePath().toString(),
                    FileHasher.sha256(pdf), student == null ? null : student.usn(),
                    student == null ? null : student.name(),
                    student == null ? NameSource.UNKNOWN : NameSource.FILE_NAME));
            ctx.pipeline().process(job.id());
        }
        return ctx.exams().findById(exam.id()).orElseThrow();
    }
}
