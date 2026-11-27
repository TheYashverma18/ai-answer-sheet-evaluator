package com.evaluator.ui;

import com.evaluator.app.AppContext;
import com.evaluator.batch.BatchManager;
import com.evaluator.batch.BatchManager.Progress;
import com.evaluator.batch.FileIntake;
import com.evaluator.model.Exam;
import com.evaluator.model.Flag;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.util.Duration;
import javafx.util.StringConverter;

import java.io.File;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

/** The Batch screen: add answer sheets, start/pause/resume/cancel, watch progress. */
public class BatchController {

    private static final String TIP_KEY = "batch.tipShown";

    private final AppContext ctx;
    private Timeline refresher;

    @FXML private ComboBox<Exam> examBox;
    @FXML private HBox tipBox;
    @FXML private Label stateLabel;
    @FXML private Label countLabel;
    @FXML private ProgressBar progressBar;
    @FXML private Label detailLabel;
    @FXML private Button addFilesButton;
    @FXML private Button addFolderButton;
    @FXML private Button startButton;
    @FXML private Button pauseButton;
    @FXML private Button resumeButton;
    @FXML private Button cancelButton;
    @FXML private TableView<SheetJob> table;
    @FXML private TableColumn<SheetJob, String> fileColumn;
    @FXML private TableColumn<SheetJob, String> studentColumn;
    @FXML private TableColumn<SheetJob, String> statusColumn;
    @FXML private TableColumn<SheetJob, String> reasonColumn;
    @FXML private TableColumn<SheetJob, SheetJob> retryColumn;
    @FXML private Label messageLabel;
    @FXML private Button retryAllButton;

    public BatchController(AppContext ctx) {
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
        examBox.valueProperty().addListener((o, a, e) -> {
            if (e != null) {
                ctx.navigator().setCurrentExamId(e.id());
            }
            refresh();
        });

        boolean tipShown = ctx.appState().get(TIP_KEY).isPresent();
        tipBox.setVisible(!tipShown);
        tipBox.setManaged(!tipShown);

        fileColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(originalName(c.getValue())));
        studentColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().displayName()));
        statusColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(statusText(c.getValue().status())));
        reasonColumn.setCellValueFactory(c -> new ReadOnlyStringWrapper(notes(c.getValue())));
        retryColumn.setCellValueFactory(c -> new ReadOnlyObjectWrapper<>(c.getValue()));
        retryColumn.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(SheetJob job, boolean empty) {
                super.updateItem(job, empty);
                boolean retryable = !empty && job != null
                        && (job.status() == SheetStatus.FAILED || job.status() == SheetStatus.CANCELLED
                        || job.status() == SheetStatus.BAD_SCAN);
                if (!retryable) {
                    setGraphic(null);
                    return;
                }
                Button retry = new Button("Retry");
                retry.setOnAction(e -> {
                    ctx.batchManager().retry(job.id());
                    refresh();
                });
                setGraphic(retry);
            }
        });

        Long current = ctx.navigator() == null ? null : ctx.navigator().currentExamId();
        examBox.getItems().stream().filter(e -> current != null && e.id() == current).findFirst()
                .or(() -> examBox.getItems().stream().findFirst())
                .ifPresent(examBox::setValue);

        // Refresh once a second while this screen is visible (workers update the DB in the background).
        refresher = new Timeline(new KeyFrame(Duration.seconds(1), e -> refresh()));
        refresher.setCycleCount(Timeline.INDEFINITE);
        table.sceneProperty().addListener((o, oldScene, newScene) -> {
            if (newScene == null) {
                refresher.stop();
            } else {
                refresher.play();
            }
        });
        refresh();
    }

    private Exam exam() {
        return examBox.getValue();
    }

    /** Reloads the table and progress from the database. */
    private void refresh() {
        Exam exam = exam();
        BatchManager batch = ctx.batchManager();
        if (exam == null) {
            table.getItems().clear();
            stateLabel.setText("Create an exam first (Exams screen).");
            setButtons(false, false, false, false, false);
            return;
        }
        SheetJob selected = table.getSelectionModel().getSelectedItem();
        table.getItems().setAll(ctx.sheetJobs().findByExam(exam.id()));
        if (selected != null) {
            table.getItems().stream().filter(j -> j.id() == selected.id()).findFirst()
                    .ifPresent(j -> table.getSelectionModel().select(j));
        }

        Progress p = batch.progress(exam.id());
        countLabel.setText(p.done() + " / " + p.total());
        progressBar.setProgress(p.total() == 0 ? 0 : (double) p.done() / p.total());
        stateLabel.setText(stateText(p));
        detailLabel.setText(detailText(p));
        boolean running = p.state() == BatchManager.State.RUNNING || p.state() == BatchManager.State.PAUSING;
        boolean paused = p.state() == BatchManager.State.PAUSED || p.state() == BatchManager.State.QUOTA_PAUSED;
        boolean otherExamRunning = batch.state() != BatchManager.State.IDLE && p.state() == BatchManager.State.IDLE;
        setButtons(!running && !paused && p.queued() > 0 && !otherExamRunning, running, paused, running || paused, true);
        retryAllButton.setDisable(p.failed() == 0
                && table.getItems().stream().noneMatch(j -> j.status() == SheetStatus.CANCELLED || j.status() == SheetStatus.BAD_SCAN));
    }

    private String stateText(Progress p) {
        return switch (p.state()) {
            case RUNNING -> "Running...";
            case PAUSING -> "Pausing after the sheets being processed now...";
            case PAUSED -> "Paused";
            case QUOTA_PAUSED -> "Paused: daily limit reached, resumes at " + localTime(p.resumeAt());
            case IDLE -> {
                if (ctx.batchManager().state() != BatchManager.State.IDLE) {
                    yield "Another exam's batch is running";
                }
                if (p.total() == 0) {
                    yield "No sheets yet";
                }
                yield p.queued() > 0 ? "Ready to start: " + p.queued() + " sheet(s) waiting" : summary(exam().id());
            }
        };
    }

    private String detailText(Progress p) {
        StringBuilder sb = new StringBuilder();
        if (p.eta() != null) {
            long min = Math.max(1, p.eta().toMinutes());
            sb.append("About ").append(min).append(" min left  ·  ");
        }
        sb.append(p.working()).append(" working  ·  ").append(p.queued()).append(" waiting  ·  ")
          .append(p.failed()).append(" failed");
        sb.append(ctx.isMockMode() ? "  ·  MOCK MODE (demo marks)"
                : "  ·  " + ctx.config().batchWorkers() + " worker(s), " + ctx.config().requestsPerMinute() + " requests/min");
        return sb.toString();
    }

    /** "3 checked · 2 ready · 1 need attention · 0 failed". */
    String summary(long examId) {
        var rows = ctx.reviewService().inbox(examId);
        long ready = rows.stream().filter(r -> r.status() == com.evaluator.review.ReviewService.InboxStatus.READY).count();
        long attention = rows.stream().filter(r -> r.status() == com.evaluator.review.ReviewService.InboxStatus.NEEDS_ATTENTION).count();
        long failed = rows.stream().filter(r -> r.status() == com.evaluator.review.ReviewService.InboxStatus.FAILED).count();
        long approved = rows.stream().filter(r -> r.status() == com.evaluator.review.ReviewService.InboxStatus.APPROVED).count();
        return "Finished: " + rows.size() + " checked  ·  " + ready + " ready  ·  " + attention
                + " need attention  ·  " + failed + " failed" + (approved > 0 ? "  ·  " + approved + " approved" : "");
    }

    private void setButtons(boolean start, boolean pause, boolean resume, boolean cancel, boolean add) {
        startButton.setDisable(!start);
        pauseButton.setDisable(!pause);
        resumeButton.setDisable(!resume);
        cancelButton.setDisable(!cancel);
        addFilesButton.setDisable(!add);
        addFolderButton.setDisable(!add);
    }

    // ---- actions --------------------------------------------------------------------------------

    @FXML
    private void addFiles() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Choose answer sheet PDFs");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF files", "*.pdf"));
        List<File> files = chooser.showOpenMultipleDialog(table.getScene().getWindow());
        if (files != null) {
            intake(files.stream().map(File::toPath).toList());
        }
    }

    @FXML
    private void addFolder() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("Choose a folder of answer sheet PDFs");
        File dir = chooser.showDialog(table.getScene().getWindow());
        if (dir != null) {
            try {
                intake(FileIntake.pdfsIn(dir.toPath()));
            } catch (java.io.IOException e) {
                Dialogs.error("Could not read the folder", e.getMessage(), e);
            }
        }
    }

    private void intake(List<Path> files) {
        if (files.isEmpty()) {
            messageLabel.setText("No PDF files found.");
            return;
        }
        long examId = exam().id();
        messageLabel.setText("Adding " + files.size() + " file(s)...");
        FxTasks.run("add the files", () -> ctx.fileIntake().add(examId, files), r -> {
            messageLabel.setText("Added " + r.added().size() + " sheet(s)"
                    + (r.skipped().isEmpty() ? "." : ", skipped " + r.skipped().size() + "."));
            if (!r.skipped().isEmpty()) {
                Dialogs.info("Some files were skipped", String.join("\n", r.skipped()));
            }
            refresh();
        });
    }

    @FXML
    private void start() {
        Exam exam = ctx.exams().findById(exam().id()).orElseThrow();
        if (!exam.rubricApproved()) {
            Dialogs.info("Rubric not approved", "Approve the rubric for this exam first (Exams > Rubric).");
            return;
        }
        if (!ctx.isMockMode()) {
            int queued = ctx.batchManager().progress(exam.id()).queued();
            int perSheet = ctx.config().wholeSheetMode() ? 2 : 7;
            boolean ok = Dialogs.confirm("Start grading with Gemini?", queued + " sheet(s) will be sent to Gemini: about "
                    + (queued * perSheet) + " API calls (" + perSheet + " per sheet). If the daily limit is reached the "
                    + "batch pauses and continues by itself after the reset.");
            if (!ok) {
                return;
            }
        }
        ctx.batchManager().start(exam.id());
        refresh();
    }

    @FXML
    private void pause() {
        ctx.batchManager().pause();
        refresh();
    }

    @FXML
    private void resume() {
        ctx.batchManager().resume();
        refresh();
    }

    @FXML
    private void cancel() {
        if (Dialogs.confirm("Cancel the batch", "Stop now? Sheets still waiting are marked Cancelled; "
                + "you can retry them later. Finished sheets are kept.")) {
            ctx.batchManager().cancel();
            refresh();
        }
    }

    @FXML
    private void retryAllFailed() {
        ctx.batchManager().retryAllFailed(exam().id());
        refresh();
    }

    @FXML
    private void dismissTip() {
        ctx.appState().put(TIP_KEY, "true");
        tipBox.setVisible(false);
        tipBox.setManaged(false);
    }

    @FXML
    private void openReview() {
        ctx.navigator().showReviewInbox(exam() == null ? null : exam().id());
    }

    // ---- display helpers ---------------------------------------------------------------------------

    /** The stored copy is named "<hash>_<original>.pdf"; show the original name. */
    private static String originalName(SheetJob job) {
        String name = Path.of(job.filePath()).getFileName().toString();
        return name.matches("^[0-9a-f]{12}_.+") ? name.substring(13) : name;
    }

    static String statusText(SheetStatus s) {
        return switch (s) {
            case QUEUED -> "Waiting";
            case TRANSCRIBING -> "Reading pages";
            case GRADING -> "Grading";
            case READY_FOR_REVIEW -> "Ready for review";
            case APPROVED -> "Approved";
            case FAILED -> "Failed";
            case BAD_SCAN -> "Bad scan";
            case WRONG_FILE -> "Not an answer sheet";
            case CANCELLED -> "Cancelled";
        };
    }

    private static String notes(SheetJob job) {
        if (job.failureReason() != null && !job.failureReason().isBlank()) {
            return job.failureReason() + (job.attempts() > 1 ? "  (attempts: " + job.attempts() + ")" : "");
        }
        return job.flags().stream().map(Flag::label).collect(Collectors.joining(", "));
    }

    private static String localTime(Instant t) {
        return t == null ? "?" : DateTimeFormatter.ofPattern("h:mm a").withZone(ZoneId.systemDefault()).format(t);
    }
}
