package com.evaluator.grading;

import com.evaluator.ai.AiCallException;
import com.evaluator.ai.AiCallExecutor;
import com.evaluator.ai.AiClient;
import com.evaluator.ai.AiClient.GradingItem;
import com.evaluator.ai.AiClient.GradingRequest;
import com.evaluator.ai.dto.GradingResponse;
import com.evaluator.db.ResultRepository;
import com.evaluator.db.SheetJobRepository;
import com.evaluator.db.TranscriptRepository;
import com.evaluator.model.AnswerAttempt;
import com.evaluator.model.AnswerBlock;
import com.evaluator.model.Box;
import com.evaluator.model.Exam;
import com.evaluator.model.Flag;
import com.evaluator.model.GroupedAnswer;
import com.evaluator.model.PageTranscript;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.QuestionStatus;
import com.evaluator.model.Rubric;
import com.evaluator.model.SheetJob;
import com.evaluator.pdf.ImageCropper;
import com.evaluator.pdf.PageImageStore;
import com.evaluator.util.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Step B: grade the sheet against the approved rubric.
 *
 * <ol>
 *   <li>Load the saved transcripts (with teacher fixes) and group blocks by question.</li>
 *   <li>Send ALL questions in one call (saves API calls). If that answer is too long or invalid
 *       even after the retry, fall back to one call per question.</li>
 *   <li>Turn every grade into a {@link QuestionResult} with Java checks ({@link ResultBuilder}).</li>
 *   <li>Answered twice: both attempts are graded; the exam's rule (keep best / keep last) picks one.</li>
 *   <li>Save every result to the DB.</li>
 * </ol>
 */
public class GradingService {

    private static final Logger log = LoggerFactory.getLogger(GradingService.class);

    /** What grading produced for one sheet. */
    public record Outcome(List<QuestionResult> results, SheetSummary summary, Set<Flag> sheetFlags) {
    }

    private final AiClient ai;
    private final AiCallExecutor executor;
    private final PageImageStore images;
    private final TranscriptRepository transcripts;
    private final ResultRepository results;
    private final SheetJobRepository jobs;
    private final BlockGrouper grouper;
    private final ResultBuilder builder;
    private final double legibilityThreshold;

    public GradingService(AiClient ai, AiCallExecutor executor, PageImageStore images,
                          TranscriptRepository transcripts, ResultRepository results, SheetJobRepository jobs,
                          BlockGrouper grouper, ResultBuilder builder, double legibilityThreshold) {
        this.ai = ai;
        this.executor = executor;
        this.images = images;
        this.transcripts = transcripts;
        this.results = results;
        this.jobs = jobs;
        this.grouper = grouper;
        this.builder = builder;
        this.legibilityThreshold = legibilityThreshold;
    }

    /**
     * Grades a sheet. Only Step B runs; Step A results are read from the DB.
     *
     * @param onlyLabels grade only these questions (re-grading), or null for all
     */
    public Outcome gradeSheet(SheetJob job, Exam exam, Rubric rubric, Set<String> onlyLabels) {
        List<PageTranscript> pages = SheetTranscripts.load(transcripts, job);
        BlockGrouper.Grouping grouping = grouper.group(pages, rubric, SheetTranscripts.assignments(transcripts, job));
        Set<Integer> hardToReadPages = pages.stream().filter(p -> p.legibility() < legibilityThreshold)
                .map(PageTranscript::page).collect(Collectors.toSet());

        List<Question> targets = rubric.questions().stream()
                .filter(q -> onlyLabels == null || onlyLabels.contains(q.label()))
                .toList();

        // One grading item per attempt at each question.
        Map<Integer, BufferedImage> pageImages = new HashMap<>();
        List<GradingItem> items = new ArrayList<>();
        for (Question q : targets) {
            List<AnswerAttempt> attempts = grouping.answers().get(q.label()).attempts();
            for (AnswerAttempt attempt : attempts) {
                items.add(gradingItem(job, q, attempt, keyFor(q, attempt), pageImages));
            }
        }

        // Ask the AI: whole sheet first, per question as the fallback.
        Map<String, GradingResponse.QuestionGrade> grades = new HashMap<>();
        Map<String, String> failedLabels = new HashMap<>();
        SheetSummary summary = SheetSummary.empty();
        if (!items.isEmpty()) {
            try {
                GradingResponse response = callGrade(job, exam, items);
                collect(response, grades);
                summary = summaryOf(response);
            } catch (AiCallException wholeSheetFailed) {
                log.info("Sheet {}: whole-sheet grading failed ({}); grading one question at a time",
                        job.id(), wholeSheetFailed.getMessage());
                boolean suspicious = false;
                for (Question q : targets) {
                    List<GradingItem> forQuestion = items.stream()
                            .filter(i -> GradingItem.labelOf(i.key()).equals(q.label())).toList();
                    if (forQuestion.isEmpty()) {
                        continue;
                    }
                    try {
                        GradingResponse response = callGrade(job, exam, forQuestion);
                        collect(response, grades);
                        suspicious |= response.suspicious();
                    } catch (AiCallException e) {
                        failedLabels.put(q.label(), e.getMessage());
                    }
                }
                summary = new SheetSummary(List.of(), List.of(), suspicious, suspicious ? "Flagged during grading" : "");
            }
        }

        // Build, check and choose the results.
        List<QuestionResult> built = new ArrayList<>();
        for (Question q : targets) {
            built.add(resultFor(q, grouping, grades, failedLabels, hardToReadPages, exam));
        }
        for (QuestionResult r : built) {
            results.saveAiResult(job.id(), r, rubric.version());
        }

        // Sheet-level summary and flags.
        Set<Flag> sheetFlags = EnumSet.noneOf(Flag.class);
        sheetFlags.addAll(jobs.findById(job.id()).map(SheetJob::flags).orElse(Set.of()));
        if (summary.suspicious()) {
            sheetFlags.add(Flag.SUSPICIOUS);
        }
        if (!grouping.unassigned().isEmpty()) {
            sheetFlags.add(Flag.UNASSIGNED_BLOCK);
        }
        if (!hardToReadPages.isEmpty()) {
            sheetFlags.add(Flag.BAD_SCAN);
        }
        if (built.stream().anyMatch(r -> r.status() == QuestionStatus.NEEDS_MANUAL_CHECK)) {
            sheetFlags.add(Flag.AI_FAILURE);
        }
        jobs.updateFlags(job.id(), sheetFlags);
        if (onlyLabels == null) {
            jobs.saveSummaryJson(job.id(), Json.write(summary));   // re-grading a few questions keeps the old summary
        }
        return new Outcome(built, summary, sheetFlags);
    }

    private QuestionResult resultFor(Question q, BlockGrouper.Grouping grouping,
                                     Map<String, GradingResponse.QuestionGrade> grades,
                                     Map<String, String> failedLabels, Set<Integer> hardToReadPages, Exam exam) {
        GroupedAnswer answer = grouping.answers().get(q.label());
        if (answer.notAttempted()) {
            return QuestionResult.notAttempted(q.label(), q.maxMarks());
        }
        if (failedLabels.containsKey(q.label())) {
            return ResultBuilder.needsManualCheck(q, answer.attempts().get(0), failedLabels.get(q.label()));
        }

        List<QuestionResult> perAttempt = new ArrayList<>();
        for (AnswerAttempt attempt : answer.attempts()) {
            GradingResponse.QuestionGrade grade = grades.get(keyFor(q, attempt));
            if (grade == null) {
                perAttempt.add(ResultBuilder.needsManualCheck(q, attempt, "the AI returned no grade"));
                continue;
            }
            Set<Flag> extra = EnumSet.noneOf(Flag.class);
            extra.addAll(grouping.flagsFor(q.label()));
            if (attempt.pages().stream().anyMatch(hardToReadPages::contains)) {
                extra.add(Flag.BAD_SCAN);   // "Bad scan: rescan recommended" → check manually
            }
            perAttempt.add(builder.build(q, grade, attempt, extra));
        }

        // Answered twice: keep one attempt, by the exam's rule. Graded attempts win over failed ones.
        List<QuestionResult> graded = perAttempt.stream().filter(r -> r.status() == QuestionStatus.GRADED).toList();
        if (graded.isEmpty()) {
            return perAttempt.get(0);
        }
        int chosen = ScoreCalculator.chooseAttempt(graded.stream().map(QuestionResult::awarded).toList(),
                exam.duplicateRule());
        return graded.get(chosen);
    }

    private GradingResponse callGrade(SheetJob job, Exam exam, List<GradingItem> items) {
        GradingRequest request = new GradingRequest(TranscriptionService.sheetKey(job), exam.subject(),
                exam.instructions(), items, 0);
        return executor.call("GRADE", exam.id(), job.id(),
                tokens -> ai.grade(request.withMaxOutputTokens(tokens))).value();
    }

    private static void collect(GradingResponse response, Map<String, GradingResponse.QuestionGrade> grades) {
        if (response.questions() != null) {
            response.questions().forEach(g -> grades.put(g.question(), g));
        }
    }

    private static SheetSummary summaryOf(GradingResponse r) {
        return new SheetSummary(r.strengths(), r.improvements(), r.suspicious(), r.suspiciousReason());
    }

    /** "3a" for the first attempt, "3a#2" for the second. */
    static String keyFor(Question q, AnswerAttempt attempt) {
        return attempt.attemptNo() == 1 ? q.label() : q.label() + "#" + attempt.attemptNo();
    }

    /** Transcript text with item ids, plus image crops of every block of the attempt. */
    private GradingItem gradingItem(SheetJob job, Question q, AnswerAttempt attempt, String key,
                                    Map<Integer, BufferedImage> pageImages) {
        StringBuilder transcript = new StringBuilder();
        List<BufferedImage> crops = new ArrayList<>();
        for (AnswerBlock block : attempt.blocks()) {
            transcript.append("(page ").append(block.page()).append(", written label: \"")
                    .append(block.writtenLabel()).append("\")\n").append(block.transcriptWithIds());
            Box box = block.boundingBox();
            BufferedImage page = pageImages.computeIfAbsent(block.page(),
                    p -> images.load(job.fileHash(), p).orElse(null));
            if (box != null && page != null) {
                BufferedImage crop = ImageCropper.crop(page, box, 12);
                if (crop != null) {
                    crops.add(crop);
                }
            }
        }
        return new GradingItem(key, q, transcript.toString(), crops, referenceDiagram(q));
    }

    private static BufferedImage referenceDiagram(Question q) {
        if (q.referenceDiagramPath() == null || !Files.isRegularFile(Path.of(q.referenceDiagramPath()))) {
            return null;
        }
        try {
            return ImageIO.read(Path.of(q.referenceDiagramPath()).toFile());
        } catch (IOException e) {
            log.warn("Could not read reference diagram {}", q.referenceDiagramPath(), e);
            return null;
        }
    }

    /** Teacher-facing: which block went to which question (for the question map). */
    public Map<String, String> blockAssignments(SheetJob job, Rubric rubric) {
        List<PageTranscript> pages = SheetTranscripts.load(transcripts, job);
        return new LinkedHashMap<>(grouper.group(pages, rubric, SheetTranscripts.assignments(transcripts, job))
                .blockQuestions());
    }
}
