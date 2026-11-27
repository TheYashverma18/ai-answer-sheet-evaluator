package com.evaluator.app;

import com.evaluator.model.Exam;
import com.evaluator.ui.ExamSetupController;
import com.evaluator.ui.ReviewInboxController;
import com.evaluator.ui.ReviewSheetController;
import com.evaluator.ui.RubricEditorController;
import com.evaluator.ui.ViewLoader;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.function.Consumer;

/**
 * Moves between screens. The sidebar opens the main sections; screens open each other with
 * parameters through the {@code showXxx} methods (e.g. "open the rubric editor for exam 3").
 */
public class Navigator {

    /**
     * The sidebar sections.
     *
     * @param fxml       the section's main screen, or null while it is still being built
     * @param milestone  milestone that delivers it (shown on the placeholder)
     */
    public enum View {
        EXAMS("Exams", "/fxml/ExamList.fxml", 4),
        BATCH("Batch", "/fxml/Batch.fxml", 5),
        REVIEW("Review", "/fxml/ReviewInbox.fxml", 4),
        ANALYTICS("Analytics", "/fxml/Analytics.fxml", 6),
        SETTINGS("Settings", "/fxml/Settings.fxml", 1);

        final String title;
        final String fxml;
        final int milestone;

        View(String title, String fxml, int milestone) {
            this.title = title;
            this.fxml = fxml;
            this.milestone = milestone;
        }

        public String title() {
            return title;
        }
    }

    private final StackPane contentArea;
    private final AppContext ctx;
    private Consumer<View> onSectionChanged = v -> { };
    private Long currentExamId;

    public Navigator(StackPane contentArea, AppContext ctx) {
        this.contentArea = contentArea;
        this.ctx = ctx;
        ctx.setNavigator(this);
    }

    /** The sidebar uses this to highlight the right section when a screen opens another one. */
    public void setOnSectionChanged(Consumer<View> listener) {
        this.onSectionChanged = listener;
    }

    /** The exam the teacher is working on; shared by the Review, Batch and Analytics screens. */
    public Long currentExamId() {
        return currentExamId;
    }

    public void setCurrentExamId(Long examId) {
        this.currentExamId = examId;
    }

    /** Opens a sidebar section's main screen. */
    public void show(View view) {
        Node screen = (view.fxml == null) ? placeholder(view) : ViewLoader.load(view.fxml, ctx);
        contentArea.getChildren().setAll(screen);
        onSectionChanged.accept(view);
    }

    // ---- screens opened with parameters ---------------------------------------------------------

    /** New exam (exam == null) or edit an existing one. */
    public void showExamSetup(Exam exam) {
        this.<ExamSetupController>open(View.EXAMS, "/fxml/ExamSetup.fxml", c -> c.setExam(exam));
    }

    public void showRubricEditor(long examId) {
        currentExamId = examId;
        this.<RubricEditorController>open(View.EXAMS, "/fxml/RubricEditor.fxml", c -> c.setExam(examId));
    }

    public void showReviewInbox(Long examId) {
        if (examId != null) {
            currentExamId = examId;
        }
        this.<ReviewInboxController>open(View.REVIEW, "/fxml/ReviewInbox.fxml", c -> c.refresh());
    }

    /**
     * @param order the sheet ids in inbox order, for the Previous / Next buttons
     */
    public void showReviewSheet(long sheetId, List<Long> order) {
        this.<ReviewSheetController>open(View.REVIEW, "/fxml/ReviewSheet.fxml", c -> c.setSheet(sheetId, order));
    }

    private <C> void open(View section, String fxml, Consumer<C> init) {
        ViewLoader.Loaded<C> loaded = ViewLoader.loadWithController(fxml, ctx);
        init.accept(loaded.controller());
        contentArea.getChildren().setAll(loaded.root());
        onSectionChanged.accept(section);
    }

    /** Temporary screen for sections that later milestones will build. */
    private static Node placeholder(View view) {
        Label title = new Label(view.title);
        title.getStyleClass().add("page-title");
        Label note = new Label("This screen arrives in Milestone " + view.milestone + ".");
        note.getStyleClass().add("muted");
        VBox card = new VBox(8, title, note);
        card.getStyleClass().add("card");
        card.setAlignment(Pos.TOP_LEFT);
        card.setMaxWidth(560);
        VBox page = new VBox(card);
        page.getStyleClass().add("page");
        return page;
    }
}
