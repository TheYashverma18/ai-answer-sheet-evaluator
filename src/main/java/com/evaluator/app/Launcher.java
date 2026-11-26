package com.evaluator.app;

import com.evaluator.config.AppConfig;
import javafx.application.Application;

/**
 * Entry point. A plain class (not a JavaFX Application) so the app also starts from a
 * normal jar without module-path tricks.
 */
public final class Launcher {

    private Launcher() {
    }

    public static void main(String[] args) {
        // Tell logback where to write the log file BEFORE any logger is created.
        AppConfig config = AppConfig.load();
        System.setProperty("app.logDir", config.dataDir().resolve("logs").toString());

        Application.launch(MainApp.class, args);
    }
}
