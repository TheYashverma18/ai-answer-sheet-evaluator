package com.evaluator.grading;

import com.evaluator.ai.AiCallExecutor;
import com.evaluator.ai.AiClient;
import com.evaluator.ai.AiClient.PageImage;
import com.evaluator.ai.AiClient.RubricRequest;
import com.evaluator.ai.dto.RubricResponse;
import com.evaluator.db.ExamRepository;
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
    private final Path referenceDir;

    public RubricService(AiClient ai, AiCallExecutor executor, RubricRepository rubrics, ExamRepository exams,
                         PdfRenderer renderer, Path dataDir) {
        this.ai = ai;
        this.executor = executor;
        this.rubrics = rubrics;
        this.exams = exams;
        this.renderer = renderer;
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
        }
        return result;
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
