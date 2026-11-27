package com.evaluator.ui;

import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;

/**
 * Friendly dialogs. The teacher never sees a stack trace: the technical details go to the
 * log file, and the dialog says what happened in plain words.
 */
public final class Dialogs {

    private static final Logger log = LoggerFactory.getLogger(Dialogs.class);

    private Dialogs() {
    }

    /** Logs the full error and shows a short, friendly message. Safe to call from any thread. */
    public static void error(String title, String message, Throwable cause) {
        log.error("{}: {}", title, message, cause);
        runOnFxThread(() -> {
            Alert alert = new Alert(Alert.AlertType.ERROR);
            alert.setTitle(title);
            alert.setHeaderText(title);
            alert.setContentText(message + "\n\nTechnical details were saved to the log file.");
            alert.showAndWait();
        });
    }

    public static void info(String title, String message) {
        runOnFxThread(() -> {
            Alert alert = new Alert(Alert.AlertType.INFORMATION);
            alert.setTitle(title);
            alert.setHeaderText(title);
            alert.setContentText(message);
            alert.showAndWait();
        });
    }

    /** OK / Cancel question. Must be called on the JavaFX thread. Returns true for OK. */
    public static boolean confirm(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, message, ButtonType.OK, ButtonType.CANCEL);
        alert.setTitle(title);
        alert.setHeaderText(title);
        Optional<ButtonType> answer = alert.showAndWait();
        return answer.isPresent() && answer.get() == ButtonType.OK;
    }

    /** The most useful message in an exception chain, or a generic sentence. Never a stack trace. */
    public static String friendlyMessage(Throwable error) {
        if (error == null) {
            return "An unexpected error occurred.";
        }
        // Our own exceptions carry teacher-friendly messages; wrapped library exceptions often
        // only say "java.io.IOException: ...", so in that case use the innermost message.
        String message = error.getMessage();
        if (message == null || message.isBlank() || message.startsWith("java.")) {
            Throwable root = error;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            message = root.getMessage();
        }
        return message == null || message.isBlank() ? "An unexpected error occurred." : message;
    }

    /** A dialog asking the teacher to type a value. Returns null if cancelled. */
    public static String askText(String title, String prompt, String initial) {
        javafx.scene.control.TextInputDialog d = new javafx.scene.control.TextInputDialog(initial);
        d.setTitle(title);
        d.setHeaderText(title);
        d.setContentText(prompt);
        return d.showAndWait().orElse(null);
    }

    /**
     * A dialog with custom buttons. Returns the index of the button clicked, or -1 if closed.
     * Must be called on the JavaFX thread.
     */
    public static int choose(String title, String message, String... buttons) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.setContentText(message);
        alert.getButtonTypes().clear();
        for (String b : buttons) {
            alert.getButtonTypes().add(new ButtonType(b));
        }
        Optional<ButtonType> answer = alert.showAndWait();
        return answer.map(alert.getButtonTypes()::indexOf).orElse(-1);
    }

    private static void runOnFxThread(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            Platform.runLater(action);
        }
    }
}
