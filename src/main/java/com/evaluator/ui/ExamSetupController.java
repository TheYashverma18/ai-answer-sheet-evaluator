package com.evaluator.ui;

import com.evaluator.app.AppContext;
import com.evaluator.model.DuplicateRule;
import com.evaluator.model.Exam;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Create or edit an exam. The question paper and answer key are copied into the app's data
 * folder, so the exam keeps working if the teacher later moves or deletes the originals.
 */
public class ExamSetupController {

    private final AppContext ctx;
    private Exam exam;              // null while creating a new exam
    private Path paperFile;
    private Path keyFile;

    @FXML private Label titleLabel;
    @FXML private TextField nameField;
    @FXML private TextField subjectField;
    @FXML private TextField totalField;
    @FXML private TextArea instructionsArea;
    @FXML private ComboBox<DuplicateRule> duplicateRuleBox;
    @FXML private Label paperLabel;
    @FXML private Label keyLabel;
    @FXML private Label errorLabel;
    @FXML private ProgressIndicator progress;
    @FXML private Label progressLabel;
    @FXML private Button cancelButton;
    @FXML private Button saveButton;
    @FXML private Button generateButton;

    public ExamSetupController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        duplicateRuleBox.getItems().setAll(DuplicateRule.values());
        duplicateRuleBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(DuplicateRule r) {
                return r == null ? "" : r == DuplicateRule.KEEP_BEST ? "Keep the better attempt" : "Keep the last attempt";
            }

            @Override
            public DuplicateRule fromString(String s) {
                return null;
            }
        });
        duplicateRuleBox.setValue(DuplicateRule.KEEP_BEST);
    }

    /** Called by the navigator: null = new exam. */
    public void setExam(Exam exam) {
        this.exam = exam;
        if (exam == null) {
            return;
        }
        titleLabel.setText("Edit exam");
        nameField.setText(exam.name());
        subjectField.setText(exam.subject());
        totalField.setText(Format.marks(exam.totalMarks()));
        instructionsArea.setText(exam.instructions());
        duplicateRuleBox.setValue(exam.duplicateRule());
        paperFile = exam.questionPaperPath() == null ? null : Path.of(exam.questionPaperPath());
        keyFile = exam.answerKeyPath() == null ? null : Path.of(exam.answerKeyPath());
        showFile(paperLabel, paperFile);
        showFile(keyLabel, keyFile);
    }

    @FXML
    private void choosePaper() {
        Path p = choosePdf("Choose the question paper");
        if (p != null) {
            paperFile = p;
            showFile(paperLabel, p);
        }
    }

    @FXML
    private void chooseKey() {
        Path p = choosePdf("Choose the answer key");
        if (p != null) {
            keyFile = p;
            showFile(keyLabel, p);
        }
    }

    @FXML
    private void cancel() {
        ctx.navigator().show(com.evaluator.app.Navigator.View.EXAMS);
    }

    @FXML
    private void save() {
        Exam saved = saveExam();
        if (saved != null) {
            ctx.navigator().show(com.evaluator.app.Navigator.View.EXAMS);
        }
    }

    @FXML
    private void saveAndGenerate() {
        if (ctx.isMockMode()) {
            int choice = Dialogs.choose("Mock mode is on",
                    "In mock mode the AI does NOT read your PDFs. You will get the saved demo rubric "
                            + "(polymorphism, disk latency, linked list, BST, stack), not one made from your paper.\n\n"
                            + "To use your own paper: Settings > untick Mock mode, then restart the app.",
                    "Cancel", "Use the demo rubric anyway");
            if (choice != 1) {
                return;
            }
        }
        Exam saved = saveExam();
        if (saved == null) {
            return;
        }
        setBusy(true, ctx.isMockMode() ? "Generating rubric (mock)..." : "Asking Gemini for a draft rubric...");
        FxTasks.run("generate the rubric",
                () -> ctx.rubricService().generateDraft(saved),
                questions -> ctx.navigator().showRubricEditor(saved.id()),
                () -> setBusy(false, ""));
    }

    /** Validates the form, copies the PDFs and saves. Returns null (and shows why) if invalid. */
    private Exam saveExam() {
        String name = nameField.getText().trim();
        String subject = subjectField.getText().trim();
        Double total = Format.parseMarks(totalField.getText());
        if (name.isEmpty() || subject.isEmpty()) {
            return showError("Please enter the exam name and subject.");
        }
        if (total == null || total <= 0) {
            return showError("Total marks must be a number greater than 0.");
        }
        if (paperFile == null || !Files.isRegularFile(paperFile) || keyFile == null || !Files.isRegularFile(keyFile)) {
            return showError("Please choose both the question paper and the answer key PDF.");
        }
        hideError();

        Exam base = exam != null ? exam : ctx.exams().insert(Exam.create(name, subject, total, ""));
        try {
            Path folder = ctx.config().dataDir().resolve("exams").resolve("exam-" + base.id());
            Path paper = copyInto(paperFile, folder.resolve("question-paper.pdf"));
            Path key = copyInto(keyFile, folder.resolve("answer-key.pdf"));
            Exam updated = new Exam(base.id(), name, subject, total, instructionsArea.getText().trim(),
                    paper.toString(), key.toString(), duplicateRuleBox.getValue(), base.rubricVersion(),
                    base.rubricApproved(), base.createdAt());
            ctx.exams().update(updated);
            exam = updated;
            ctx.navigator().setCurrentExamId(updated.id());
            return updated;
        } catch (IOException e) {
            Dialogs.error("Could not save the exam", "The PDF files could not be copied: " + e.getMessage(), e);
            return null;
        }
    }

    private static Path copyInto(Path source, Path target) throws IOException {
        if (source.toAbsolutePath().equals(target.toAbsolutePath())) {
            return target;   // already the stored copy
        }
        Files.createDirectories(target.getParent());
        return Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private Path choosePdf(String title) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF files", "*.pdf"));
        File file = chooser.showOpenDialog(nameField.getScene().getWindow());
        return file == null ? null : file.toPath();
    }

    private static void showFile(Label label, Path file) {
        label.setText(file == null ? "No file chosen" : file.getFileName().toString());
    }

    private Exam showError(String message) {
        errorLabel.setText(message);
        errorLabel.setManaged(true);
        errorLabel.setVisible(true);
        return null;
    }

    private void hideError() {
        errorLabel.setManaged(false);
        errorLabel.setVisible(false);
    }

    private void setBusy(boolean busy, String message) {
        progress.setVisible(busy);
        progressLabel.setText(message);
        saveButton.setDisable(busy);
        generateButton.setDisable(busy);
        cancelButton.setDisable(busy);
    }
}
