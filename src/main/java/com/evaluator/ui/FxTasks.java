package com.evaluator.ui;

import javafx.concurrent.Task;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Runs slow work (AI calls, PDF generation, re-grading) on a background thread so the window
 * never freezes. The result comes back on the JavaFX thread; any error becomes a friendly
 * dialog (the full stack trace goes to the log file).
 */
public final class FxTasks {

    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "ui-task");
        t.setDaemon(true);   // don't keep the app alive after the window closes
        return t;
    });

    private FxTasks() {
    }

    /**
     * @param what       e.g. "generate the rubric", used in the error dialog title
     * @param work       runs in the background
     * @param onSuccess  runs on the JavaFX thread with the result
     * @param onFinally  runs on the JavaFX thread afterwards, success or not (e.g. re-enable buttons); may be null
     */
    public static <T> void run(String what, Callable<T> work, Consumer<T> onSuccess, Runnable onFinally) {
        Task<T> task = new Task<>() {
            @Override
            protected T call() throws Exception {
                return work.call();
            }
        };
        task.setOnSucceeded(e -> {
            try {
                onSuccess.accept(task.getValue());
            } finally {
                if (onFinally != null) {
                    onFinally.run();
                }
            }
        });
        task.setOnFailed(e -> {
            if (onFinally != null) {
                onFinally.run();
            }
            Throwable error = task.getException();
            Dialogs.error("Could not " + what, Dialogs.friendlyMessage(error), error);
        });
        POOL.submit(task);
    }

    public static <T> void run(String what, Callable<T> work, Consumer<T> onSuccess) {
        run(what, work, onSuccess, null);
    }
}
