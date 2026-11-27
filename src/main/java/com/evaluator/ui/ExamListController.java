package com.evaluator.ui;

import com.evaluator.app.AppContext;
import com.evaluator.model.Exam;
import com.evaluator.model.Rubric;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;

/** The Exams screen: every exam with its rubric status. */
public class ExamListController {

    private final AppContext ctx;

    @FXML private TableView<Exam> examTable;
    @FXML private TableColumn<Exam, String> nameColumn;
    @FXML private TableColumn<Exam, String> subjectColumn;
    @FXML private TableColumn<Exam, String> marksColumn;
    @FXML private TableColumn<Exam, String> rubricColumn;
    @FXML private TableColumn<Exam, String> sheetsColumn;
    @FXML private Button setupButton;
    @FXML private Button rubricButton;
    @FXML private Button reviewButton;
    @FXML private Button deleteButton;

    public ExamListController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        nameColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().name()));
        subjectColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().subject()));
        marksColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(Format.marks(c.getValue().totalMarks())));
        rubricColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(rubricStatus(c.getValue())));
        sheetsColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(
                String.valueOf(ctx.sheetJobs().findByExam(c.getValue().id()).size())));

        // Double-click: open the rubric if there is one, otherwise the setup form.
        examTable.setRowFactory(t -> {
            TableRow<Exam> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    open(row.getItem());
                }
            });
            return row;
        });

        var noSelection = examTable.getSelectionModel().selectedItemProperty().isNull();
        setupButton.disableProperty().bind(noSelection);
        rubricButton.disableProperty().bind(noSelection);
        reviewButton.disableProperty().bind(noSelection);
        deleteButton.disableProperty().bind(noSelection);

        examTable.getItems().setAll(ctx.exams().findAll());
        Long current = ctx.navigator() == null ? null : ctx.navigator().currentExamId();
        examTable.getItems().stream().filter(e -> current != null && e.id() == current).findFirst()
                .ifPresent(e -> examTable.getSelectionModel().select(e));
    }

    private String rubricStatus(Exam exam) {
        if (exam.rubricApproved()) {
            return "Approved (v" + exam.rubricVersion() + ")";
        }
        Rubric r = ctx.rubrics().load(exam.id());
        return r.questions().isEmpty() ? "Not created" : "Draft";
    }

    private void open(Exam exam) {
        if (ctx.rubrics().load(exam.id()).questions().isEmpty()) {
            ctx.navigator().showExamSetup(exam);
        } else {
            ctx.navigator().showRubricEditor(exam.id());
        }
    }

    private Exam selected() {
        return examTable.getSelectionModel().getSelectedItem();
    }

    @FXML
    private void newExam() {
        ctx.navigator().showExamSetup(null);
    }

    @FXML
    private void editSetup() {
        ctx.navigator().showExamSetup(selected());
    }

    @FXML
    private void openRubric() {
        ctx.navigator().showRubricEditor(selected().id());
    }

    @FXML
    private void openReview() {
        ctx.navigator().showReviewInbox(selected().id());
    }

    @FXML
    private void deleteExam() {
        Exam exam = selected();
        int sheets = ctx.sheetJobs().findByExam(exam.id()).size();
        String message = "Delete \"" + exam.name() + "\" with its rubric and " + sheets
                + " graded sheet(s)? This can't be undone (make a Backup first if unsure).";
        if (Dialogs.confirm("Delete exam", message)) {
            ctx.exams().delete(exam.id());
            examTable.getItems().remove(exam);
        }
    }
}
