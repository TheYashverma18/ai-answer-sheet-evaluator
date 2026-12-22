package com.evaluator.app;

import com.evaluator.config.AppConfig;
import com.evaluator.ui.Dialogs;
import com.evaluator.ui.ViewLoader;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

/** The JavaFX application: opens the database, then shows the main window. */
public class MainApp extends Application {

    private static final Logger log = LoggerFactory.getLogger(MainApp.class);

    private AppContext ctx;

    @Override
    public void start(Stage stage) {
        // Any unexpected error anywhere becomes a friendly dialog + a log entry, never a crash dump.
        Thread.setDefaultUncaughtExceptionHandler((thread, error) ->
                Dialogs.error("Something went wrong", friendlyMessage(error), error));

        try {
            ctx = AppContext.create(AppConfig.load());
        } catch (RuntimeException e) {
            Dialogs.error("Could not start", "The database could not be opened. "
                    + "Is the app already running in another window?", e);
            Platform.exit();
            return;
        }

        Parent root = ViewLoader.load("/fxml/MainLayout.fxml", ctx);
        Scene scene = new Scene(root, 1280, 800);
        scene.getStylesheets().add(Objects.requireNonNull(
                getClass().getResource("/css/app.css")).toExternalForm());

        stage.setTitle("AI Answer Sheet Evaluator");
        for (String size : new String[]{"256", "64", "32"}) {
            var icon = getClass().getResourceAsStream("/icons/app-" + size + ".png");
            if (icon != null) {
                stage.getIcons().add(new javafx.scene.image.Image(icon));   // window + taskbar icon
            }
        }
        stage.setMinWidth(1000);
        stage.setMinHeight(650);
        stage.setScene(scene);
        stage.show();
        log.info("App started (AI: {})", ctx.aiClient().modelName());
        if (ctx.isMissingKey()) {
            Dialogs.info("Gemini API key needed", "The app can open your existing exams, but it cannot read "
                    + "or grade anything until a Gemini API key is set.\n\n"
                    + "1. Get a free key at https://aistudio.google.com/apikey\n"
                    + "2. To save it, " + AppConfig.keySetupStep() + "\n"
                    + "3. Start the app again");
        }
    }

    @Override
    public void stop() {
        if (ctx != null) {
            ctx.close();
        }
        com.evaluator.batch.Notifier.shutdown();
        log.info("App closed");
        // Make sure the process really ends: background threads (AWT tray, timers) must never
        // keep an invisible copy alive that holds the database lock.
        System.exit(0);
    }

    /** The innermost error message, or a generic sentence if there is none. */
    private static String friendlyMessage(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        String message = error.getMessage() != null ? error.getMessage() : root.getMessage();
        return message != null ? message : "An unexpected error occurred.";
    }
}
