package com.evaluator.ui;

import com.evaluator.app.AppContext;
import com.evaluator.config.AppConfig;
import com.evaluator.review.DemoDataService;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;

import java.nio.file.Path;

/**
 * Settings screen: configuration, output folder, backup and restore.
 */
public class SettingsController {

    private final AppContext ctx;

    @FXML private Label aiModeLabel;
    @FXML private Label modelLabel;
    @FXML private Label apiKeyLabel;
    @FXML private Label dataDirLabel;
    @FXML private Label rateLabel;
    @FXML private Label workersLabel;
    @FXML private Label wholeSheetLabel;
    @FXML private Label configFileLabel;
    @FXML private Label outputDirLabel;
    @FXML private Label backupLabel;
    @FXML private javafx.scene.layout.VBox demoCard;
    @FXML private Button demoButton;
    @FXML private ProgressIndicator demoProgress;
    @FXML private Label demoLabel;

    public SettingsController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        AppConfig config = ctx.config();
        aiModeLabel.setText(ctx.isMockMode() ? "Developer mode: saved demo answers (ai.mockMode=true)"
                : ctx.isMissingKey() ? "Not ready: no API key set" : "Live Gemini");
        modelLabel.setText(config.geminiModel());
        apiKeyLabel.setText(config.geminiApiKey() != null
                ? "Set (GEMINI_API_KEY)"
                : "Not set. Get a free key at aistudio.google.com/apikey, " + AppConfig.keySetupStep()
                        + ", then restart.");
        dataDirLabel.setText(config.dataDir().toAbsolutePath().toString());
        rateLabel.setText(config.requestsPerMinute() + " requests per minute");
        workersLabel.setText(String.valueOf(config.batchWorkers()));
        wholeSheetLabel.setText(config.wholeSheetMode() ? "On (2 calls per sheet)" : "Off (1 call per page + 1)");
        Path configFile = Path.of("config.properties").toAbsolutePath();
        configFileLabel.setText(configFile.toFile().isFile()
                ? configFile.toString()
                : "Using built-in defaults (no config.properties found)");
        showOutputDir();
        // Demo data uses saved fake answers, so it is only offered in the hidden developer mode.
        demoCard.setVisible(ctx.isMockMode());
        demoCard.setManaged(ctx.isMockMode());
    }

    @FXML
    private void backup() {
        javafx.stage.DirectoryChooser chooser = new javafx.stage.DirectoryChooser();
        chooser.setTitle("Choose where to save the backup");
        java.io.File dir = chooser.showDialog(backupLabel.getScene().getWindow());
        if (dir == null) {
            return;
        }
        String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm"));
        Path zip = dir.toPath().resolve("answer-evaluator-backup_" + stamp + ".zip");
        FxTasks.run("make the backup", () -> {
            ctx.database().backupTo(zip);
            return zip;
        }, z -> backupLabel.setText("Saved " + z.getFileName()));
    }

    @FXML
    private void restore() {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle("Choose a backup file");
        chooser.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("Backup", "*.zip"));
        java.io.File file = chooser.showOpenDialog(backupLabel.getScene().getWindow());
        if (file == null || !Dialogs.confirm("Restore backup", "Replace ALL current data with this backup?\n\n"
                + "Your current data is kept as a copy in the data folder (before-restore-....mv.db). "
                + "The restore happens when the app starts again.")) {
            return;
        }
        try {
            com.evaluator.db.Database.scheduleRestore(ctx.config().dataDir(), file.toPath());
            Dialogs.info("Restore ready", "Close the app and start it again to finish restoring.");
            backupLabel.setText("Restore pending: restart the app.");
        } catch (java.io.IOException e) {
            Dialogs.error("Could not restore", e.getMessage(), e);
        }
    }

    private void showOutputDir() {
        outputDirLabel.setText(ctx.appState().get(OutputFolder.KEY).orElse("Not chosen yet (asked the first time a PDF is made)"));
    }

    @FXML
    private void changeOutputDir() {
        OutputFolder.choose(ctx, outputDirLabel.getScene().getWindow(), true);
        showOutputDir();
    }

    @FXML
    private void loadDemo() {
        demoButton.setDisable(true);
        demoProgress.setVisible(true);
        demoLabel.setText("Creating the demo exam and grading 3 sample sheets...");
        FxTasks.run("load the demo data", () -> new DemoDataService(ctx).load(),
                exam -> {
                    demoLabel.setText("Done: \"" + exam.name() + "\" is ready on the Review screen.");
                    ctx.navigator().showReviewInbox(exam.id());
                },
                () -> {
                    demoProgress.setVisible(false);
                    demoButton.setDisable(false);
                });
    }
}
