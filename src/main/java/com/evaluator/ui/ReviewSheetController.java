package com.evaluator.ui;

import com.evaluator.app.AppContext;
import com.evaluator.model.AnswerBlock;
import com.evaluator.model.AnswerError;
import com.evaluator.model.ContentItem;
import com.evaluator.model.ErrorKind;
import com.evaluator.model.Flag;
import com.evaluator.model.LabelSource;
import com.evaluator.model.PageTranscript;
import com.evaluator.model.PointResult;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.QuestionStatus;
import com.evaluator.model.SheetStatus;
import com.evaluator.review.ReviewService;
import com.evaluator.review.ReviewService.SheetView;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.embed.swing.SwingFXUtils;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Review one sheet. Left: the page with the AI's boxes. Right: per-question marks (editable),
 * evidence and error markers; the transcript (fixable, then "re-grade"); and the question map
 * (reassign blocks). Every edit is saved immediately.
 */
public class ReviewSheetController {

    private static final String UNASSIGNED = "Unassigned";

    private final AppContext ctx;
    private long sheetId;
    private List<Long> order = List.of();
    private SheetView view;
    private int pageNo = 1;
    private String selectedLabel;
    private final PageOverlayView pageView = new PageOverlayView();
    private final Map<Integer, Image> imageCache = new HashMap<>();
    private final Map<String, Label> cardScores = new HashMap<>();
    private final Map<String, VBox> cards = new LinkedHashMap<>();

    @FXML private TextField nameField;
    @FXML private TextField usnField;
    @FXML private Button saveNameButton;
    @FXML private Label examLabel;
    @FXML private Label totalLabel;
    @FXML private HBox statusBox;
    @FXML private FlowPane sheetFlagsPane;
    @FXML private SplitPane splitPane;
    @FXML private Button prevPageButton;
    @FXML private Label pageLabel;
    @FXML private Button nextPageButton;
    @FXML private ScrollPane pageScroll;
    @FXML private TabPane tabs;
    @FXML private VBox marksBox;
    @FXML private VBox transcriptBox;
    @FXML private TableView<BlockRow> blockTable;
    @FXML private TableColumn<BlockRow, String> blockPageColumn;
    @FXML private TableColumn<BlockRow, String> blockLabelColumn;
    @FXML private TableColumn<BlockRow, String> blockSourceColumn;
    @FXML private TableColumn<BlockRow, BlockRow> blockQuestionColumn;
    @FXML private TableColumn<BlockRow, String> blockPreviewColumn;
    @FXML private Button prevSheetButton;
    @FXML private Button nextSheetButton;
    @FXML private ProgressIndicator progress;
    @FXML private Label progressLabel;
    @FXML private Button approveButton;
    @FXML private Button approvePdfButton;

    /** One row of the question map. */
    public record BlockRow(AnswerBlock block, String label) {
    }

    public ReviewSheetController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        pageScroll.setContent(pageView);
        pageScroll.viewportBoundsProperty().addListener((o, a, b) -> pageView.setDisplayWidth(b.getWidth() - 4));
        pageView.setOnQuestionClicked(this::selectQuestion);
        setUpQuestionMap();
    }

    /** Called by the navigator. */
    public void setSheet(long sheetId, List<Long> order) {
        this.sheetId = sheetId;
        this.order = order == null ? List.of() : order;
        reload();
    }

    /** Reads everything again from the DB (after a re-grade) and redraws, keeping the page and selection. */
    private void reload() {
        view = ctx.reviewService().load(sheetId);
        imageCache.clear();
        int pageCount = Math.max(1, Math.max(view.job().pageCount(),
                view.pages().stream().mapToInt(PageTranscript::page).max().orElse(1)));
        pageNo = Math.min(Math.max(pageNo, 1), pageCount);
        showHeader();
        buildMarks();
        buildTranscript();
        blockTable.getItems().setAll(blockRows());
        showPage();
        int index = order.indexOf(sheetId);
        prevSheetButton.setDisable(index <= 0);
        nextSheetButton.setDisable(index < 0 || index >= order.size() - 1);
    }

    // =====================================================================================
    // Header
    // =====================================================================================

    private void showHeader() {
        nameField.setText(view.job().studentName() == null ? "" : view.job().studentName());
        usnField.setText(view.job().usn() == null ? "" : view.job().usn());
        examLabel.setText(view.exam().name() + "  ·  " + Path.of(view.job().filePath()).getFileName());
        updateTotal();
        statusBox.getChildren().setAll(Chips.status(statusOf()));
        sheetFlagsPane.getChildren().clear();
        if (ctx.isMockMode()) {
            sheetFlagsPane.getChildren().add(Chips.chip("Mock mode: demo marks, not read from this sheet", "chip-flag-red"));
        }
        for (Flag f : view.job().flags()) {
            sheetFlagsPane.getChildren().add(Chips.flag(f));
        }
        if (view.summary().suspicious() && !view.summary().suspiciousReason().isBlank()) {
            Label reason = new Label("Suspicious: " + view.summary().suspiciousReason());
            reason.getStyleClass().add("error-text");
            sheetFlagsPane.getChildren().add(reason);
        }
        boolean approved = view.job().status() == SheetStatus.APPROVED;
        approveButton.setDisable(approved);
        approveButton.setText(approved ? "Approved" : "Approve");
    }

    private ReviewService.InboxStatus statusOf() {
        int flags = view.job().flags().size() + view.results().stream().mapToInt(r -> r.flags().size()).sum();
        return ctx.reviewService().inbox(view.exam().id()).stream()
                .filter(r -> r.job().id() == sheetId).map(ReviewService.InboxRow::status).findFirst()
                .orElse(flags > 0 ? ReviewService.InboxStatus.NEEDS_ATTENTION : ReviewService.InboxStatus.READY);
    }

    private void updateTotal() {
        totalLabel.setText(Format.score(view.total(), view.rubric().totalMarks()));
    }

    @FXML
    private void saveName() {
        ctx.reviewService().updateStudent(sheetId, usnField.getText(), nameField.getText());
        progressLabel.setText("Name saved.");
        reload();
    }

    // =====================================================================================
    // Page viewer
    // =====================================================================================

    private void showPage() {
        int pageCount = Math.max(1, Math.max(view.job().pageCount(),
                view.pages().stream().mapToInt(PageTranscript::page).max().orElse(1)));
        pageLabel.setText("Page " + pageNo + " of " + pageCount);
        prevPageButton.setDisable(pageNo <= 1);
        nextPageButton.setDisable(pageNo >= pageCount);
        List<AnswerBlock> blocks = view.pages().stream().filter(p -> p.page() == pageNo).findFirst()
                .map(PageTranscript::blocks).orElse(List.of());
        pageView.show(image(pageNo), blocks, view.blockQuestions(), wrongItems(), selectedLabel);
    }

    private Image image(int page) {
        return imageCache.computeIfAbsent(page, p -> ctx.pageImages().load(view.job().fileHash(), p)
                .map(img -> SwingFXUtils.toFXImage(img, null)).orElse(null));
    }

    private Set<String> wrongItems() {
        Set<String> ids = new HashSet<>();
        view.results().forEach(r -> r.errors().stream().filter(e -> e.kind() == ErrorKind.WRONG)
                .forEach(e -> ids.addAll(e.itemIds())));
        return ids;
    }

    @FXML
    private void previousPage() {
        pageNo--;
        showPage();
    }

    @FXML
    private void nextPage() {
        pageNo++;
        showPage();
    }

    /** Highlights a question's card and boxes, and jumps to the page where its answer starts. */
    private void selectQuestion(String label) {
        selectedLabel = label;
        cards.forEach((l, card) -> {
            card.getStyleClass().remove("selected");
            if (l.equals(label)) {
                card.getStyleClass().add("selected");
            }
        });
        QuestionResult r = view.result(label);
        if (r != null && !r.pages().isEmpty() && !r.pages().contains(pageNo)) {
            pageNo = r.pages().get(0);
        }
        showPage();
    }

    // =====================================================================================
    // Marks tab
    // =====================================================================================

    private void buildMarks() {
        marksBox.getChildren().clear();
        cards.clear();
        cardScores.clear();
        for (Question q : view.rubric().questions()) {
            QuestionResult r = view.result(q.label());
            VBox card = questionCard(q, r);
            cards.put(q.label(), card);
            marksBox.getChildren().add(card);
        }
        if (selectedLabel != null && cards.containsKey(selectedLabel)) {
            cards.get(selectedLabel).getStyleClass().add("selected");
        }
    }

    private VBox questionCard(Question q, QuestionResult r) {
        VBox card = new VBox();
        card.getStyleClass().add("question-card");
        card.setOnMouseClicked(e -> selectQuestion(q.label()));

        // Title row: "Q1  4 / 5   [flags]"
        Label title = new Label("Q" + q.label());
        title.getStyleClass().add("question-title");
        Label score = new Label();
        cardScores.put(q.label(), score);
        updateCardScore(q.label(), r);
        FlowPane flags = new FlowPane(6, 6);
        r.flags().stream().sorted().forEach(f -> flags.getChildren().add(Chips.flag(f)));
        if (r.status() == QuestionStatus.NOT_ATTEMPTED) {
            flags.getChildren().add(Chips.chip("Not attempted", "chip-processing"));
        }
        // Title and score must never be squeezed by the flag chips.
        title.setMinWidth(Region.USE_PREF_SIZE);
        score.setMinWidth(Region.USE_PREF_SIZE);
        HBox titleRow = new HBox(10, title, score, flags);
        titleRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(flags, Priority.ALWAYS);
        card.getChildren().add(titleRow);

        Label questionText = new Label(q.text());
        questionText.getStyleClass().add("muted");
        questionText.setWrapText(true);
        card.getChildren().add(questionText);
        if (!r.feedback().isBlank() && r.status() != QuestionStatus.NOT_ATTEMPTED) {
            Label feedback = new Label(r.feedback());
            feedback.setWrapText(true);
            card.getChildren().add(feedback);
        }

        // Points, or a single marks box for questions without points (not attempted / manual check).
        if (r.points().isEmpty()) {
            Spinner<Double> total = marksSpinner(q.maxMarks(), r.awarded());
            total.valueProperty().addListener((o, a, b) -> {
                if (b != null) {
                    afterEdit(q.label(), ctx.reviewService().setQuestionMarks(sheetId, q.label(), b));
                }
            });
            HBox row = new HBox(10, new Label("Marks for this question"), total);
            row.setAlignment(Pos.CENTER_LEFT);
            card.getChildren().add(row);
        } else {
            card.getChildren().add(pointsGrid(q, r));
        }

        // Error markers (shown on the PDF).
        card.getChildren().add(errorsBox(q, r));
        return card;
    }

    private GridPane pointsGrid(Question q, QuestionResult r) {
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(6);
        int row = 0;
        for (PointResult p : r.points()) {
            Label text = new Label((p.pointIndex() + 1) + ". " + p.pointText());
            text.setWrapText(true);
            text.setMaxWidth(260);
            Spinner<Double> marks = marksSpinner(p.maxMarks(), p.marksAwarded());
            marks.valueProperty().addListener((o, a, b) -> {
                if (b != null) {
                    afterEdit(q.label(), ctx.reviewService().setPointMarks(sheetId, q.label(), p.pointIndex(), b));
                }
            });
            Label max = new Label("/ " + Format.marks(p.maxMarks()));
            max.setMinWidth(Region.USE_PREF_SIZE);
            VBox evidence = new VBox(2);
            if (!p.evidence().isBlank()) {
                Label quote = new Label("“" + p.evidence() + "”");
                quote.getStyleClass().add("evidence");
                quote.setWrapText(true);
                evidence.getChildren().add(quote);
            }
            if (!p.evidenceVerified()) {
                evidence.getChildren().add(Chips.flag(Flag.EVIDENCE_NOT_FOUND));
            }
            grid.add(text, 0, row);
            grid.add(new HBox(4, marks, max), 1, row);
            grid.add(evidence, 2, row);
            GridPane.setHgrow(evidence, Priority.ALWAYS);
            row++;
        }
        return grid;
    }

    private VBox errorsBox(Question q, QuestionResult r) {
        VBox box = new VBox(6);
        Label heading = new Label("Markers on the PDF");
        heading.getStyleClass().add("field-label");
        box.getChildren().add(heading);
        for (AnswerError e : r.errors()) {
            Label kind = Chips.chip(e.number() + " " + e.kind(), e.kind() == ErrorKind.WRONG ? "chip-flag-red" : "chip-flag");
            TextField comment = new TextField(e.comment());
            HBox.setHgrow(comment, Priority.ALWAYS);
            // Save when the teacher presses Enter or leaves the field.
            Runnable saveComment = () -> {
                if (!comment.getText().equals(e.comment())) {
                    afterEdit(q.label(), ctx.reviewService().editErrorComment(sheetId, q.label(), e.number(), comment.getText()));
                }
            };
            comment.setOnAction(ev -> saveComment.run());
            comment.focusedProperty().addListener((o, was, now) -> {
                if (!now) {
                    saveComment.run();
                }
            });
            Label deduction = new Label(e.deduction() > 0 ? "−" + Format.marks(e.deduction()) : "");
            Button delete = new Button("Delete");
            delete.getStyleClass().add("danger");
            delete.setOnAction(ev -> {
                afterEdit(q.label(), ctx.reviewService().deleteError(sheetId, q.label(), e.number()));
                rebuildCard(q.label());
            });
            HBox row = new HBox(8, kind, comment, deduction, delete);
            row.setAlignment(Pos.CENTER_LEFT);
            box.getChildren().add(row);
        }
        Button add = new Button("Add marker");
        add.setOnAction(ev -> addMarker(q));
        box.getChildren().add(add);
        return box;
    }

    /** Dialog to add a WRONG / MISSING marker with a short comment. */
    private void addMarker(Question q) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Add marker to Q" + q.label());
        dialog.setHeaderText("Add a marker to Q" + q.label());
        ComboBox<ErrorKind> kind = new ComboBox<>();
        kind.getItems().setAll(ErrorKind.values());
        kind.setValue(ErrorKind.WRONG);
        TextField comment = new TextField();
        comment.setPromptText("Short comment (max 12 words)");
        TextField deduction = new TextField("0.5");
        ComboBox<String> item = new ComboBox<>();
        item.getItems().add("(end of answer)");
        itemsOf(q.label()).forEach(i -> item.getItems().add(i.id()));
        item.setValue(item.getItems().get(item.getItems().size() > 1 ? 1 : 0));
        GridPane form = new GridPane();
        form.setHgap(10);
        form.setVgap(8);
        form.addRow(0, new Label("Kind"), kind);
        form.addRow(1, new Label("Comment"), comment);
        form.addRow(2, new Label("Marks deducted"), deduction);
        form.addRow(3, new Label("Highlight item"), item);
        dialog.getDialogPane().setContent(form);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK || comment.getText().isBlank()) {
            return;
        }
        Double d = Format.parseMarks(deduction.getText());
        List<String> ids = item.getValue().startsWith("(") ? List.of() : List.of(item.getValue());
        afterEdit(q.label(), ctx.reviewService().addError(sheetId, q.label(), kind.getValue(), comment.getText().trim(),
                d == null ? 0 : d, ids));
        rebuildCard(q.label());
    }

    /** After any edit: update the stored view, the score labels and the overlay. Already saved by the service. */
    private void afterEdit(String label, QuestionResult edited) {
        List<QuestionResult> updated = new ArrayList<>(view.results());
        updated.replaceAll(r -> r.questionLabel().equals(label) ? edited : r);
        view = new SheetView(ctx.sheetJobs().findById(sheetId).orElseThrow(), view.exam(), view.rubric(), view.pages(),
                updated, view.blockQuestions(), view.summary());
        updateCardScore(label, edited);
        updateTotal();
        statusBox.getChildren().setAll(Chips.status(statusOf()));
        approveButton.setDisable(false);
        approveButton.setText("Approve");
        progressLabel.setText("Saved.");
        showPage();
    }

    private void rebuildCard(String label) {
        Question q = view.rubric().find(label).orElseThrow();
        VBox fresh = questionCard(q, view.result(label));
        int index = marksBox.getChildren().indexOf(cards.get(label));
        marksBox.getChildren().set(index, fresh);
        cards.put(label, fresh);
        if (label.equals(selectedLabel)) {
            fresh.getStyleClass().add("selected");
        }
    }

    private void updateCardScore(String label, QuestionResult r) {
        Label score = cardScores.get(label);
        if (score != null) {
            score.setText(Format.score(r.awarded(), r.maxMarks()));
            score.getStyleClass().setAll("label", "question-title", r.fullMarks() ? "ok-text" : "error-text");
        }
    }

    private static Spinner<Double> marksSpinner(double max, double value) {
        Spinner<Double> s = new Spinner<>(new SpinnerValueFactory.DoubleSpinnerValueFactory(0, max, value, 0.5));
        s.setEditable(true);
        s.getEditor().setPrefColumnCount(3);
        s.setPrefWidth(105);
        s.setMinWidth(Region.USE_PREF_SIZE);
        return s;
    }

    // =====================================================================================
    // Transcript tab
    // =====================================================================================

    private void buildTranscript() {
        transcriptBox.getChildren().clear();
        for (Question q : view.rubric().questions()) {
            List<ContentItem> items = itemsOf(q.label());
            if (items.isEmpty()) {
                continue;
            }
            VBox card = new VBox(6);
            card.getStyleClass().add("question-card");
            QuestionResult r = view.result(q.label());
            Label title = new Label("Q" + q.label() + (r == null || r.pages().isEmpty() ? ""
                    : "   (page " + r.pages().stream().map(String::valueOf).reduce((a, b) -> a + ", " + b).orElse("") + ")"));
            title.getStyleClass().add("question-title");
            card.getChildren().add(title);

            Map<String, TextArea> editors = new LinkedHashMap<>();
            Button regrade = new Button("Save fixes and re-grade Q" + q.label());
            regrade.getStyleClass().add("primary");
            regrade.setDisable(true);
            for (ContentItem item : items) {
                Label id = new Label(item.id() + "  ·  " + item.type()
                        + (item.language() != null ? " (" + item.language() + ")" : ""));
                id.getStyleClass().add("field-label");
                TextArea text = new TextArea(describe(item));
                text.setWrapText(true);
                text.setPrefRowCount(Math.min(10, Math.max(2, text.getText().split("\n").length + 1)));
                text.textProperty().addListener((o, a, b) -> regrade.setDisable(false));
                editors.put(item.id(), text);
                card.getChildren().addAll(id, text);
            }
            regrade.setOnAction(e -> {
                Map<String, String> fixes = new LinkedHashMap<>();
                for (ContentItem item : items) {
                    String now = editors.get(item.id()).getText();
                    if (!now.equals(describe(item))) {
                        fixes.put(item.id(), now);
                    }
                }
                if (fixes.isEmpty()) {
                    return;
                }
                runRegrade("Re-grading Q" + q.label() + "...",
                        () -> ctx.regradeService().fixTranscriptsAndRegrade(sheetId, fixes, q.label()));
            });
            HBox actions = new HBox(regrade);
            actions.setAlignment(Pos.CENTER_RIGHT);
            card.getChildren().add(actions);
            transcriptBox.getChildren().add(card);
        }
        if (transcriptBox.getChildren().isEmpty()) {
            Label none = new Label("No transcript yet for this sheet.");
            none.getStyleClass().add("empty-hint");
            transcriptBox.getChildren().add(none);
        }
    }

    /** Text shown for an item; diagrams show their description (read-only in practice). */
    private static String describe(ContentItem item) {
        if (item.diagram() != null && item.text().isBlank()) {
            return item.diagram().shapeType() + ": nodes " + item.diagram().nodes() + ", edges " + item.diagram().edges()
                    + (item.diagram().labels().isEmpty() ? "" : ", labels " + item.diagram().labels());
        }
        return item.text();
    }

    private List<ContentItem> itemsOf(String label) {
        List<ContentItem> items = new ArrayList<>();
        for (PageTranscript page : view.pages()) {
            for (AnswerBlock block : page.blocks()) {
                if (label.equals(view.blockQuestions().get(block.id()))) {
                    items.addAll(block.items());
                }
            }
        }
        return items;
    }

    // =====================================================================================
    // Question map tab
    // =====================================================================================

    private void setUpQuestionMap() {
        blockPageColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(String.valueOf(c.getValue().block().page())));
        blockLabelColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(
                c.getValue().block().writtenLabel().isBlank() ? "(none)" : c.getValue().block().writtenLabel()));
        blockSourceColumn.setCellValueFactory(c -> {
            AnswerBlock b = c.getValue().block();
            String source = b.labelSource() == LabelSource.WRITTEN ? "Written"
                    : b.labelSource() == LabelSource.GUESSED
                    ? "Guessed (" + Math.round(b.labelConfidence() * 100) + "%)" : "Unassigned";
            return new ReadOnlyStringWrapper(source);
        });
        blockPreviewColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(preview(c.getValue().block())));
        blockQuestionColumn.setCellValueFactory(c -> new ReadOnlyObjectWrapper<>(c.getValue()));
        blockQuestionColumn.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(BlockRow row, boolean empty) {
                super.updateItem(row, empty);
                if (empty || row == null) {
                    setGraphic(null);
                    return;
                }
                ComboBox<String> box = new ComboBox<>();
                box.getItems().add(UNASSIGNED);
                view.rubric().questions().forEach(q -> box.getItems().add(q.label()));
                box.setValue(row.label() == null ? UNASSIGNED : row.label());
                box.valueProperty().addListener((o, old, now) -> reassign(row, now));
                setGraphic(box);
            }
        });
    }

    private List<BlockRow> blockRows() {
        List<BlockRow> rows = new ArrayList<>();
        for (PageTranscript page : view.pages()) {
            for (AnswerBlock block : page.blocks()) {
                rows.add(new BlockRow(block, view.blockQuestions().get(block.id())));
            }
        }
        return rows;
    }

    private void reassign(BlockRow row, String newChoice) {
        String newLabel = UNASSIGNED.equals(newChoice) ? null : newChoice;
        if (java.util.Objects.equals(newLabel, row.label())) {
            return;
        }
        runRegrade("Moving block and re-grading...", () -> {
            ctx.regradeService().reassignBlockAndRegrade(sheetId, row.block().id(), row.label(),
                    newLabel == null ? null : newLabel);
            return null;
        });
    }

    private static String preview(AnswerBlock block) {
        String text = block.items().stream().map(ReviewSheetController::describe).filter(s -> !s.isBlank())
                .findFirst().orElse("");
        text = text.replaceAll("\\s+", " ");
        return text.length() > 60 ? text.substring(0, 60) + "..." : text;
    }

    // =====================================================================================
    // Actions
    // =====================================================================================

    private void runRegrade(String message, java.util.concurrent.Callable<?> work) {
        setBusy(true, message);
        FxTasks.run("re-grade", work::call, ignored -> reload(), () -> setBusy(false, "Re-graded."));
    }

    @FXML
    private void approve() {
        ctx.reviewService().approve(sheetId);
        reload();
        progressLabel.setText("Approved.");
    }

    @FXML
    private void approveAndPdf() {
        Path folder = OutputFolder.choose(ctx, totalLabel.getScene().getWindow(), false);
        if (folder == null) {
            return;
        }
        ctx.reviewService().approve(sheetId);
        reload();
        setBusy(true, "Generating PDF...");
        FxTasks.run("generate the PDF", () -> ctx.pdfExportService().export(sheetId, folder),
                file -> {
                    progressLabel.setText("Saved " + file.getFileName());
                    if (Dialogs.confirm("PDF ready", "Saved:\n" + file + "\n\nOpen the folder?")) {
                        OutputFolder.open(folder);
                    }
                },
                () -> setBusy(false, progressLabel.getText()));
    }

    @FXML
    private void backToInbox() {
        ctx.navigator().showReviewInbox(view == null ? null : view.exam().id());
    }

    @FXML
    private void previousSheet() {
        int i = order.indexOf(sheetId);
        if (i > 0) {
            ctx.navigator().showReviewSheet(order.get(i - 1), order);
        }
    }

    @FXML
    private void nextSheet() {
        int i = order.indexOf(sheetId);
        if (i >= 0 && i < order.size() - 1) {
            ctx.navigator().showReviewSheet(order.get(i + 1), order);
        }
    }

    private void setBusy(boolean busy, String message) {
        progress.setVisible(busy);
        progressLabel.setText(message);
        approveButton.setDisable(busy || (view != null && view.job().status() == SheetStatus.APPROVED));
        approvePdfButton.setDisable(busy);
        tabs.setDisable(busy);
    }
}
