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
 * Settings screen: current configuration (read-only), output folder and demo data.
 * Backup / Restore are added in Milestone 7.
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
    @FXML private Button demoButton;
    @FXML private ProgressIndicator demoProgress;
    @FXML private Label demoLabel;

    public SettingsController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        AppConfig config = ctx.config();
        aiModeLabel.setText(ctx.isMockMode() ? "Mock (saved JSON fixtures, no internet needed)" : "Live Gemini");
        modelLabel.setText(config.geminiModel());
        apiKeyLabel.setText(config.geminiApiKey() != null
                ? "Set (GEMINI_API_KEY)"
                : "Not set. Needed only when mock mode is off.");
        dataDirLabel.setText(config.dataDir().toAbsolutePath().toString());
        rateLabel.setText(config.requestsPerMinute() + " requests per minute");
        workersLabel.setText(String.valueOf(config.batchWorkers()));
        wholeSheetLabel.setText(config.wholeSheetMode() ? "On (2 calls per sheet)" : "Off (1 call per page + 1)");
        Path configFile = Path.of("config.properties").toAbsolutePath();
        configFileLabel.setText(configFile.toFile().isFile()
                ? configFile.toString()
                : "Using built-in defaults (no config.properties found)");
        showOutputDir();
        if (!ctx.isMockMode()) {
            demoButton.setDisable(true);
            demoLabel.setText("Turn on mock mode to load demo data.");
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
