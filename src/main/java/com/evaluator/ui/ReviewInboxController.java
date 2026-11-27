package com.evaluator.ui;

import com.evaluator.app.AppContext;
import com.evaluator.model.Exam;
import com.evaluator.model.Flag;
import com.evaluator.review.PdfExportService;
import com.evaluator.review.ReviewService.InboxRow;
import com.evaluator.review.ReviewService.InboxStatus;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.util.StringConverter;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Review inbox: every sheet of an exam with its AI score, flags and status.
 * "Needs attention" sheets come first.
 */
public class ReviewInboxController {

    private final AppContext ctx;
    private final javafx.collections.ObservableList<InboxRow> rows = FXCollections.observableArrayList();
    private final FilteredList<InboxRow> filtered = new FilteredList<>(rows);   // rows after search + status filter

    @FXML private Label summaryLabel;
    @FXML private ComboBox<Exam> examBox;
    @FXML private TextField searchField;
    @FXML private ComboBox<String> statusFilter;
    @FXML private ProgressIndicator progress;
    @FXML private Label progressLabel;
    @FXML private Button openButton;
    @FXML private Button approveAllButton;
    @FXML private Button pdfButton;
    @FXML private TableView<InboxRow> table;
    @FXML private TableColumn<InboxRow, String> nameColumn;
    @FXML private TableColumn<InboxRow, String> usnColumn;
    @FXML private TableColumn<InboxRow, String> scoreColumn;
    @FXML private TableColumn<InboxRow, InboxRow> flagsColumn;
    @FXML private TableColumn<InboxRow, InboxStatus> statusColumn;
    @FXML private Label placeholderLabel;

    public ReviewInboxController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        examBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Exam e) {
                return e == null ? "" : e.name();
            }

            @Override
            public Exam fromString(String s) {
                return null;
            }
        });
        examBox.getItems().setAll(ctx.exams().findAll());
        examBox.valueProperty().addListener((o, a, exam) -> {
            if (exam != null) {
                ctx.navigator().setCurrentExamId(exam.id());
            }
            refresh();
        });

        statusFilter.getItems().add("All statuses");
        for (InboxStatus s : InboxStatus.values()) {
            statusFilter.getItems().add(s.label());
        }
        statusFilter.setValue("All statuses");
        statusFilter.valueProperty().addListener((o, a, b) -> applyFilter());
        searchField.textProperty().addListener((o, a, b) -> applyFilter());

        nameColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(nameOf(c.getValue())));
        usnColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(nullToDash(c.getValue().job().usn())));
        scoreColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(
                c.getValue().status() == InboxStatus.PROCESSING || c.getValue().status() == InboxStatus.FAILED
                        ? "-" : Format.score(c.getValue().score(), c.getValue().maxScore())));
        flagsColumn.setCellValueFactory(c -> new ReadOnlyObjectWrapper<>(c.getValue()));
        flagsColumn.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(InboxRow row, boolean empty) {
                super.updateItem(row, empty);
                setGraphic(null);
                setText(null);
                if (empty || row == null) {
                    return;
                }
                if (row.status() == InboxStatus.FAILED) {
                    setText(nullToDash(row.job().failureReason()));
                    return;
                }
                setText(row.flagCount() == 0 ? "" : row.flagCount() + "  ·  " + row.flags().stream()
                        .limit(3).map(Flag::label).collect(Collectors.joining(", "))
                        + (row.flags().size() > 3 ? ", ..." : ""));
            }
        });
        statusColumn.setCellValueFactory(c -> new ReadOnlyObjectWrapper<>(c.getValue().status()));
        statusColumn.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(InboxStatus status, boolean empty) {
                super.updateItem(status, empty);
                if (empty || status == null) {
                    setGraphic(null);
                    return;
                }
                setGraphic(Chips.status(status));
            }
        });

        table.setItems(filtered);
        openButton.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        table.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER) {
                openSelected();
            }
        });
        table.setRowFactory(t -> {
            TableRow<InboxRow> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    openSheet(row.getItem());
                }
            });
            return row;
        });

        // Start with the exam the teacher was last working on.
        Long current = ctx.navigator() == null ? null : ctx.navigator().currentExamId();
        examBox.getItems().stream().filter(e -> current != null && e.id() == current).findFirst()
                .or(() -> examBox.getItems().stream().findFirst())
                .ifPresent(examBox::setValue);
        if (examBox.getItems().isEmpty()) {
            placeholderLabel.setText("No exams yet. Create one on the Exams screen, or load the demo data in Settings.");
            summaryLabel.setText("");
        }
    }

    /** Reloads the sheets of the selected exam. */
    @FXML
    public void refresh() {
        Exam exam = examBox.getValue();
        if (exam == null) {
            rows.clear();
            return;
        }
        rows.setAll(ctx.reviewService().inbox(exam.id()));
        Map<InboxStatus, Long> counts = rows.stream().collect(Collectors.groupingBy(InboxRow::status, Collectors.counting()));
        summaryLabel.setText(rows.size() + " sheets  ·  "
                + counts.getOrDefault(InboxStatus.NEEDS_ATTENTION, 0L) + " need attention  ·  "
                + counts.getOrDefault(InboxStatus.READY, 0L) + " ready  ·  "
                + counts.getOrDefault(InboxStatus.APPROVED, 0L) + " approved  ·  "
                + counts.getOrDefault(InboxStatus.FAILED, 0L) + " failed");
        applyFilter();
    }

    private void applyFilter() {
        String search = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase();
        String status = statusFilter.getValue();
        filtered.setPredicate(row -> {
            boolean statusOk = status == null || status.equals("All statuses") || row.status().label().equals(status);
            String text = (nameOf(row) + " " + nullToDash(row.job().usn())).toLowerCase();
            return statusOk && (search.isEmpty() || text.contains(search));
        });
    }

    @FXML
    private void openSelected() {
        InboxRow row = table.getSelectionModel().getSelectedItem();
        if (row != null) {
            openSheet(row);
        }
    }

    private void openSheet(InboxRow row) {
        List<Long> order = filtered.stream().map(r -> r.job().id()).toList();
        ctx.navigator().showReviewSheet(row.job().id(), order);
    }

    @FXML
    private void approveAllWithoutFlags() {
        Exam exam = examBox.getValue();
        if (exam == null) {
            return;
        }
        long ready = rows.stream().filter(r -> r.status() == InboxStatus.READY).count();
        if (ready == 0) {
            Dialogs.info("Nothing to approve", "There are no sheets without flags waiting for approval.");
            return;
        }
        String warning = "Approve " + ready + " sheet(s) that have no flags?\n\n"
                + "These marks have NOT been reviewed by a human. The AI can still be wrong even when it "
                + "raises no flags.";
        if (Dialogs.confirm("Approve without review", warning)) {
            int n = ctx.reviewService().approveAllWithoutFlags(exam.id());
            progressLabel.setText(n + " sheet(s) approved.");
            refresh();
        }
    }

    /** Same Excel export as on the Analytics screen. */
    @FXML
    private void exportExcel() {
        Exam exam = examBox.getValue();
        if (exam == null) {
            return;
        }
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle("Save the class marks sheet");
        chooser.setInitialFileName(com.evaluator.excel.ExcelExporter.fileName(exam));
        chooser.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("Excel workbook", "*.xlsx"));
        java.io.File file = chooser.showSaveDialog(table.getScene().getWindow());
        if (file != null) {
            FxTasks.run("export the marks", () -> ctx.excelExporter().export(exam.id(), file.toPath()),
                    rows -> progressLabel.setText(rows + " student(s) exported to " + file.getName()));
        }
    }

    @FXML
    private void generatePdfs() {
        Exam exam = examBox.getValue();
        if (exam == null) {
            return;
        }
        Path folder = OutputFolder.choose(ctx, table.getScene().getWindow(), false);
        if (folder == null) {
            return;
        }
        setBusy(true, "Generating PDFs...");
        FxTasks.run("generate the PDFs",
                () -> ctx.pdfExportService().exportApproved(exam.id(), folder,
                        (done, total) -> Platform.runLater(() -> progressLabel.setText("PDF " + done + " of " + total))),
                (PdfExportService.Report r) -> {
                    String message = r.written() + " PDF(s) written to\n" + folder
                            + (r.failures().isEmpty() ? "" : "\n\nFailed:\n" + String.join("\n", r.failures()));
                    if (r.written() == 0 && r.failures().isEmpty()) {
                        message = "No approved sheets yet. Approve sheets first.";
                    }
                    Dialogs.info("PDFs generated", message);
                    if (r.written() > 0) {
                        OutputFolder.open(folder);
                    }
                },
                () -> setBusy(false, ""));
    }

    private void setBusy(boolean busy, String message) {
        progress.setVisible(busy);
        progressLabel.setText(message);
        pdfButton.setDisable(busy);
        approveAllButton.setDisable(busy);
    }

    private static String nameOf(InboxRow row) {
        String name = row.job().studentName();
        return name == null || name.isBlank() ? "(name missing)" : name;
    }

    private static String nullToDash(String s) {
        return s == null || s.isBlank() ? "-" : s;
    }
}
