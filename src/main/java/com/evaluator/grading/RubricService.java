package com.evaluator.grading;

import com.evaluator.ai.AiCallExecutor;
import com.evaluator.ai.AiClient;
import com.evaluator.ai.AiClient.PageImage;
import com.evaluator.ai.AiClient.RubricRequest;
import com.evaluator.ai.dto.RubricResponse;
import com.evaluator.db.AppStateRepository;
import com.evaluator.db.ExamRepository;
import com.evaluator.util.Json;
import com.evaluator.db.RubricRepository;
import com.evaluator.model.Box;
import com.evaluator.model.Exam;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionType;
import com.evaluator.model.RubricPoint;
import com.evaluator.pdf.ImageCropper;
import com.evaluator.pdf.PdfOpenException;
import com.evaluator.pdf.PdfRenderer;
import org.apache.pdfbox.pdmodel.PDDocument;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Exam setup: the AI drafts a rubric from the question paper and answer key (sent as IMAGES,
 * so diagrams, maths and code in the key are read properly), the teacher edits it, and an
 * approved rubric is what every sheet is graded against.
 */
public class RubricService {

    /** Papers longer than this are cut off, to keep one rubric call within limits. */
    private static final int MAX_PAGES_PER_PDF = 12;

    private final AiClient ai;
    private final AiCallExecutor executor;
    private final RubricRepository rubrics;
    private final ExamRepository exams;
    private final PdfRenderer renderer;
    private final AppStateRepository appState;
    private final Path referenceDir;

    public RubricService(AiClient ai, AiCallExecutor executor, RubricRepository rubrics, ExamRepository exams,
                         PdfRenderer renderer, AppStateRepository appState, Path dataDir) {
        this.ai = ai;
        this.executor = executor;
        this.rubrics = rubrics;
        this.exams = exams;
        this.renderer = renderer;
        this.appState = appState;
        this.referenceDir = dataDir.resolve("reference");
    }

    /**
     * Asks the AI for a draft rubric and saves it (not approved yet).
     * Reference diagrams in the key are cropped and saved as PNG files.
     */
    public List<Question> generateDraft(Exam exam) throws PdfOpenException, IOException {
        List<PageImage> paper = renderAll(Path.of(exam.questionPaperPath()));
        List<PageImage> key = renderAll(Path.of(exam.answerKeyPath()));

        RubricRequest request = new RubricRequest(exam.subject(), exam.instructions(), exam.totalMarks(), paper, key, 0);
        RubricResponse response = executor.call("RUBRIC", exam.id(), null,
                tokens -> ai.generateRubric(request.withMaxOutputTokens(tokens))).value();

        List<Question> questions = new ArrayList<>();
        for (RubricResponse.RubricQuestion rq : response.questions()) {
            List<RubricPoint> points = rq.points() == null ? List.of()
                    : rq.points().stream().map(p -> new RubricPoint(p.text(), p.marks())).toList();
            QuestionType type = rq.type() == null ? QuestionType.THEORY : rq.type();
            Question q = new Question(rq.number(), rq.subPart(), rq.text(), rq.maxMarks(), type, points, null);
            String diagramPath = saveReferenceDiagram(exam.id(), q.label(), rq, key);
            questions.add(new Question(q.number(), q.subPart(), q.text(), q.maxMarks(), q.type(), q.points(), diagramPath));
        }

        rubrics.save(exam.id(), questions);
        // A new draft must be approved again before grading.
        exams.update(new Exam(exam.id(), exam.name(), exam.subject(), exam.totalMarks(), exam.instructions(),
                exam.questionPaperPath(), exam.answerKeyPath(), exam.duplicateRule(), exam.rubricVersion(), false,
                exam.createdAt()));
        return questions;
    }

    /**
     * Saves the teacher's edited rubric and approves it, if it is valid.
     *
     * @return the validation result; nothing is saved when it has errors
     */
    public RubricValidator.Result approve(Exam exam, List<Question> edited) {
        RubricValidator.Result result = RubricValidator.validate(edited, exam.totalMarks());
        if (result.ok()) {
            rubrics.save(exam.id(), edited);
            rubrics.approve(exam.id());
            // Remember exactly what was approved, to detect later changes ("rubric changed after grading").
            appState.put(snapshotKey(exam.id()), Json.write(edited));
        }
        return result;
    }

    /**
     * Saves an edited rubric WITHOUT approving it. The exam is marked "not approved", so no
     * sheet is graded with unapproved changes.
     */
    public void saveDraft(Exam exam, List<Question> edited) {
        rubrics.save(exam.id(), edited);
        Exam current = exams.findById(exam.id()).orElse(exam);
        exams.update(new Exam(current.id(), current.name(), current.subject(), current.totalMarks(),
                current.instructions(), current.questionPaperPath(), current.answerKeyPath(), current.duplicateRule(),
                current.rubricVersion(), false, current.createdAt()));
    }

    /** The rubric as it was last approved, or an empty list if it never was. */
    public List<Question> lastApproved(long examId) {
        return appState.get(snapshotKey(examId))
                .map(json -> Json.read(json, new com.fasterxml.jackson.core.type.TypeReference<List<Question>>() { }))
                .orElse(List.of());
    }

    private static String snapshotKey(long examId) {
        return "rubric.approved." + examId;
    }

    /**
     * Questions whose marking changed between two rubric versions (points, marks, type, text or
     * a new question). Used to offer re-grading of just those questions after a rubric edit.
     */
    public static java.util.Set<String> changedLabels(List<Question> before, List<Question> after) {
        java.util.Set<String> changed = new java.util.LinkedHashSet<>();
        for (Question now : after) {
            Question old = before.stream().filter(q -> q.label().equals(now.label())).findFirst().orElse(null);
            boolean same = old != null && old.maxMarks() == now.maxMarks() && old.type() == now.type()
                    && old.points().equals(now.points()) && java.util.Objects.equals(old.text(), now.text());
            if (!same) {
                changed.add(now.label());
            }
        }
        return changed;
    }

    /** Short question list used as a hint in Step A, to match answers with unclear labels. */
    public static String questionHint(List<Question> questions) {
        StringBuilder sb = new StringBuilder();
        for (Question q : questions) {
            String text = q.text() == null ? "" : q.text().replaceAll("\\s+", " ");
            sb.append(q.label()).append(": ").append(text.length() > 90 ? text.substring(0, 90) + "..." : text).append('\n');
        }
        return sb.toString();
    }

    private List<PageImage> renderAll(Path pdf) throws PdfOpenException, IOException {
        List<PageImage> pages = new ArrayList<>();
        try (PDDocument doc = PdfRenderer.open(pdf)) {
            int count = Math.min(doc.getNumberOfPages(), MAX_PAGES_PER_PDF);
            for (int i = 0; i < count; i++) {
                pages.add(new PageImage(i + 1, renderer.renderPage(doc, i)));
            }
        }
        return pages;
    }

    private String saveReferenceDiagram(long examId, String label, RubricResponse.RubricQuestion rq,
                                        List<PageImage> keyPages) throws IOException {
        Box box = Box.fromList(rq.referenceDiagramBox());
        int page = rq.referenceDiagramPage();
        if (box == null || !box.isValid() || page < 1 || page > keyPages.size()) {
            return null;
        }
        BufferedImage crop = ImageCropper.crop(keyPages.get(page - 1).image(), box, 10);
        if (crop == null) {
            return null;
        }
        Path file = referenceDir.resolve("exam-" + examId).resolve("q" + label + ".png");
        Files.createDirectories(file.getParent());
        ImageIO.write(crop, "png", file.toFile());
        return file.toString();
    }
}
