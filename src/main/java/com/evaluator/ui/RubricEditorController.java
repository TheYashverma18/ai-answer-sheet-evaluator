package com.evaluator.ui;

import com.evaluator.app.AppContext;
import com.evaluator.app.Navigator;
import com.evaluator.grading.RegradeService;
import com.evaluator.grading.RubricService;
import com.evaluator.grading.RubricValidator;
import com.evaluator.model.Exam;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionType;
import com.evaluator.model.SheetJob;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.ListChangeListener;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.cell.TextFieldTableCell;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.VBox;
import javafx.util.converter.DefaultStringConverter;
import javafx.util.StringConverter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * Rubric editor: the teacher checks the AI's draft, edits point texts, marks and question
 * types, adds or removes points and questions, and approves. Points must add up to each
 * question's max marks before the rubric can be approved.
 *
 * <p>If the rubric changes after sheets were graded, the teacher is offered a re-grade of the
 * changed questions (Step B only, using the saved transcripts).
 */
public class RubricEditorController {

    private final AppContext ctx;
    private Exam exam;
    private EditableQuestion current;   // question shown on the right

    @FXML private Label titleLabel;
    @FXML private Label statusLabel;
    @FXML private ListView<EditableQuestion> questionList;
    @FXML private Button removeQuestionButton;
    @FXML private VBox detailPane;
    @FXML private TextField numberField;
    @FXML private TextField subPartField;
    @FXML private ComboBox<QuestionType> typeBox;
    @FXML private TextField maxMarksField;
    @FXML private TextArea questionTextArea;
    @FXML private Label sumLabel;
    @FXML private TableView<EditableQuestion.Point> pointsTable;
    @FXML private TableColumn<EditableQuestion.Point, String> pointNumberColumn;
    @FXML private TableColumn<EditableQuestion.Point, String> pointTextColumn;
    @FXML private TableColumn<EditableQuestion.Point, Double> pointMarksColumn;
    @FXML private Button removePointButton;
    @FXML private VBox diagramBox;
    @FXML private ImageView diagramView;
    @FXML private VBox messagesBox;
    @FXML private ProgressIndicator progress;
    @FXML private Label progressLabel;
    @FXML private Button regenerateButton;
    @FXML private Button saveButton;
    @FXML private Button approveButton;

    public RubricEditorController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        typeBox.getItems().setAll(QuestionType.values());

        // Question list: "Q3a  ·  5 marks", with a warning sign if its points don't add up.
        questionList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(EditableQuestion q, boolean empty) {
                super.updateItem(q, empty);
                if (empty || q == null) {
                    setText(null);
                    return;
                }
                boolean ok = Math.abs(q.pointsTotal() - q.maxMarks.get()) < 0.001 && !q.points.isEmpty();
                setText((ok ? "" : "⚠ ") + q.label() + "   ·   " + Format.marks(q.maxMarks.get()) + " marks");
                getStyleClass().removeAll("error-text");
                if (!ok) {
                    getStyleClass().add("error-text");
                }
            }
        });
        questionList.getSelectionModel().selectedItemProperty().addListener((o, old, q) -> showQuestion(q));
        removeQuestionButton.disableProperty().bind(questionList.getSelectionModel().selectedItemProperty().isNull());

        // Points table: double-click a cell to edit; Enter saves.
        pointNumberColumn.setCellValueFactory(c ->
                new ReadOnlyStringWrapper(String.valueOf(pointsTable.getItems().indexOf(c.getValue()) + 1)));
        pointTextColumn.setCellValueFactory(c -> c.getValue().text);
        pointTextColumn.setCellFactory(TextFieldTableCell.forTableColumn(new DefaultStringConverter()));
        pointTextColumn.setOnEditCommit(e -> {
            e.getRowValue().text.set(e.getNewValue());
            validate();
        });
        pointMarksColumn.setCellValueFactory(c -> c.getValue().marks.asObject());
        pointMarksColumn.setCellFactory(TextFieldTableCell.forTableColumn(marksConverter()));
        pointMarksColumn.setOnEditCommit(e -> {
            Double v = e.getNewValue();
            e.getRowValue().marks.set(v == null ? e.getOldValue() : v);
            pointsTable.refresh();
            validate();
        });
        removePointButton.disableProperty().bind(pointsTable.getSelectionModel().selectedItemProperty().isNull());

        // Detail fields write straight into the selected question.
        numberField.textProperty().addListener((o, a, b) -> edit(q -> q.number.set(b.trim())));
        subPartField.textProperty().addListener((o, a, b) -> edit(q -> q.subPart.set(b.trim().toLowerCase())));
        questionTextArea.textProperty().addListener((o, a, b) -> edit(q -> q.text.set(b)));
        typeBox.valueProperty().addListener((o, a, b) -> edit(q -> q.type.set(b)));
        maxMarksField.textProperty().addListener((o, a, b) -> {
            Double v = Format.parseMarks(b);
            if (v != null) {
                edit(q -> q.maxMarks.set(v));
            }
        });
    }

    /** Called by the navigator. */
    public void setExam(long examId) {
        this.exam = ctx.exams().findById(examId).orElseThrow();
        titleLabel.setText("Rubric: " + exam.name());
        List<Question> questions = ctx.rubrics().load(examId).questions();
        questionList.getItems().clear();
        questions.forEach(q -> questionList.getItems().add(watch(EditableQuestion.from(q))));
        if (!questionList.getItems().isEmpty()) {
            questionList.getSelectionModel().selectFirst();
        } else {
            showQuestion(null);
        }
        updateStatus();
        validate();
    }

    // ---- showing and editing one question ---------------------------------------------------------

    private void showQuestion(EditableQuestion q) {
        current = null;   // stop the field listeners from writing into the old question
        detailPane.setDisable(q == null);
        numberField.setText(q == null ? "" : q.number.get());
        subPartField.setText(q == null ? "" : q.subPart.get());
        typeBox.setValue(q == null ? null : q.type.get());
        maxMarksField.setText(q == null ? "" : Format.marks(q.maxMarks.get()));
        questionTextArea.setText(q == null ? "" : q.text.get());
        pointsTable.setItems(q == null ? null : q.points);
        boolean hasDiagram = q != null && q.referenceDiagramPath != null && Files.isRegularFile(Path.of(q.referenceDiagramPath));
        diagramBox.setManaged(hasDiagram);
        diagramBox.setVisible(hasDiagram);
        diagramView.setImage(hasDiagram ? new Image(Path.of(q.referenceDiagramPath).toUri().toString()) : null);
        current = q;
        updateSum();
    }

    private void edit(java.util.function.Consumer<EditableQuestion> change) {
        if (current != null) {
            change.accept(current);
            questionList.refresh();
            validate();
        }
    }

    /** Re-validates whenever a question's points are added, removed or changed. */
    private EditableQuestion watch(EditableQuestion q) {
        q.points.addListener((ListChangeListener<EditableQuestion.Point>) c -> {
            questionList.refresh();
            validate();
        });
        return q;
    }

    @FXML
    private void addQuestion() {
        EditableQuestion q = new EditableQuestion();
        int next = questionList.getItems().size() + 1;
        q.number.set(String.valueOf(next));
        q.maxMarks.set(5);
        q.points.add(new EditableQuestion.Point("New point", 5));
        questionList.getItems().add(watch(q));
        questionList.getSelectionModel().select(q);
        validate();
    }

    @FXML
    private void removeQuestion() {
        EditableQuestion q = questionList.getSelectionModel().getSelectedItem();
        if (q != null && Dialogs.confirm("Remove question", "Remove " + q.label() + " from the rubric?")) {
            questionList.getItems().remove(q);
            validate();
        }
    }

    @FXML
    private void addPoint() {
        if (current != null) {
            current.points.add(new EditableQuestion.Point("New point", 0.5));
            pointsTable.getSelectionModel().selectLast();
        }
    }

    @FXML
    private void removePoint() {
        EditableQuestion.Point p = pointsTable.getSelectionModel().getSelectedItem();
        if (current != null && p != null) {
            current.points.remove(p);
        }
    }

    // ---- validation --------------------------------------------------------------------------------

    private List<Question> questions() {
        return questionList.getItems().stream().map(EditableQuestion::toQuestion).toList();
    }

    private RubricValidator.Result validate() {
        updateSum();
        if (exam == null) {
            return null;
        }
        RubricValidator.Result result = RubricValidator.validate(questions(), exam.totalMarks());
        messagesBox.getChildren().clear();
        result.errors().stream().limit(6).forEach(e -> messagesBox.getChildren().add(message(e, "error-text")));
        if (result.errors().size() > 6) {
            messagesBox.getChildren().add(message("... and " + (result.errors().size() - 6) + " more", "error-text"));
        }
        result.warnings().forEach(w -> messagesBox.getChildren().add(message(w, "warn-text")));
        if (result.ok() && result.warnings().isEmpty()) {
            messagesBox.getChildren().add(message("All points add up. Ready to approve.", "ok-text"));
        }
        return result;
    }

    private void updateSum() {
        if (current == null) {
            sumLabel.setText("");
            return;
        }
        boolean ok = Math.abs(current.pointsTotal() - current.maxMarks.get()) < 0.001;
        sumLabel.setText("Points add up to " + Format.score(current.pointsTotal(), current.maxMarks.get()));
        sumLabel.getStyleClass().setAll("label", ok ? "ok-text" : "error-text");
    }

    private void updateStatus() {
        Exam e = ctx.exams().findById(exam.id()).orElse(exam);
        int graded = ctx.regradeService().gradedSheets(e.id()).size();
        statusLabel.setText((e.rubricApproved() ? "Approved (version " + e.rubricVersion() + ")" : "Draft: not approved yet")
                + (graded > 0 ? "  ·  " + graded + " sheet(s) already graded" : "")
                + (ctx.isMockMode() ? "  ·  MOCK MODE: AI drafts are the saved demo rubric, not read from your PDFs" : ""));
        statusLabel.getStyleClass().removeAll("error-text");
        if (ctx.isMockMode()) {
            statusLabel.getStyleClass().add("error-text");
        }
    }

    private static Label message(String text, String style) {
        Label l = new Label(text);
        l.getStyleClass().add(style);
        l.setWrapText(true);
        return l;
    }

    // ---- actions ----------------------------------------------------------------------------------

    @FXML
    private void back() {
        ctx.navigator().show(Navigator.View.EXAMS);
    }

    @FXML
    private void saveDraft() {
        ctx.rubricService().saveDraft(exam, questions());
        updateStatus();
        progressLabel.setText("Draft saved. Approve it before grading.");
    }

    @FXML
    private void regenerate() {
        if (!Dialogs.confirm("Regenerate rubric", "Replace this rubric with a new AI draft? Your edits here will be lost.")) {
            return;
        }
        setBusy(true, "Generating a new draft...");
        FxTasks.run("generate the rubric", () -> ctx.rubricService().generateDraft(exam),
                q -> setExam(exam.id()), () -> setBusy(false, ""));
    }

    @FXML
    private void approve() {
        RubricValidator.Result result = validate();
        if (!result.ok()) {
            Dialogs.info("Rubric not approved", "Please fix the problems listed under the table first.");
            return;
        }
        if (!result.warnings().isEmpty()
                && !Dialogs.confirm("Approve anyway?", String.join("\n", result.warnings()))) {
            return;
        }
        List<Question> before = ctx.rubricService().lastApproved(exam.id());
        List<Question> after = questions();
        ctx.rubricService().approve(exam, after);
        exam = ctx.exams().findById(exam.id()).orElseThrow();
        updateStatus();
        progressLabel.setText("Rubric approved.");
        offerRegrade(before, after);
    }

    /** Rubric changed after grading: offer to re-grade the changed questions on every sheet. */
    private void offerRegrade(List<Question> before, List<Question> after) {
        List<SheetJob> graded = ctx.regradeService().gradedSheets(exam.id());
        if (before.isEmpty() || graded.isEmpty()) {
            return;
        }
        Set<String> changed = RubricService.changedLabels(before, after);
        if (changed.isEmpty()) {
            return;
        }
        int touched = ctx.regradeService().touchedSheets(exam.id()).size();
        String list = "Q" + String.join(", Q", changed);
        String message = graded.size() + " sheet(s) were graded with the old rubric. Re-grade " + list
                + " on those sheets now?\n\nOnly the grading step runs (saved transcripts are reused): about "
                + graded.size() + " AI call(s)."
                + (touched > 0 ? "\n\n" + touched + " of these sheets have marks you already edited or approved; "
                + "re-grading them would overwrite your changes." : "");
        int choice = touched > 0
                ? Dialogs.choose("Rubric changed after grading", message,
                        "Re-grade, skip my edited sheets", "Re-grade all (overwrite)", "Not now")
                : Dialogs.choose("Rubric changed after grading", message, "Re-grade", "Not now");
        boolean regrade = touched > 0 ? choice == 0 || choice == 1 : choice == 0;
        boolean skipTouched = touched > 0 && choice == 0;
        if (!regrade) {
            return;
        }
        setBusy(true, "Re-grading " + list + "...");
        FxTasks.run("re-grade the sheets",
                () -> ctx.regradeService().regradeAfterRubricChange(exam.id(), changed, skipTouched),
                (RegradeService.Report r) -> Dialogs.info("Re-grade finished", r.regraded() + " sheet(s) re-graded, "
                        + r.skipped() + " skipped" + (r.failures().isEmpty() ? "." : ", "
                        + r.failures().size() + " failed:\n" + String.join("\n", r.failures()))),
                () -> {
                    setBusy(false, "");
                    updateStatus();
                });
    }

    private void setBusy(boolean busy, String message) {
        progress.setVisible(busy);
        progressLabel.setText(message);
        regenerateButton.setDisable(busy);
        saveButton.setDisable(busy);
        approveButton.setDisable(busy);
    }

    private static StringConverter<Double> marksConverter() {
        return new StringConverter<>() {
            @Override
            public String toString(Double v) {
                return v == null ? "" : Format.marks(v);
            }

            @Override
            public Double fromString(String s) {
                return Format.parseMarks(s);
            }
        };
    }
}
