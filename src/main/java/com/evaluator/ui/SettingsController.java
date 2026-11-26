package com.evaluator.ui;

import com.evaluator.app.AppContext;
import com.evaluator.config.AppConfig;
import javafx.fxml.FXML;
import javafx.scene.control.Label;

import java.nio.file.Path;

/**
 * Settings screen. Milestone 1 shows the current configuration (read-only).
 * Backup / Restore and the output folder are added in Milestone 7.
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
    }
}
