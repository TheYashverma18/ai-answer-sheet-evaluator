package com.evaluator.ui;

import com.evaluator.app.AppContext;
import com.evaluator.config.AppConfig;
import com.evaluator.db.Database;
import com.evaluator.model.Exam;
import com.evaluator.model.SheetJob;
import com.evaluator.review.DemoDataService;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.layout.StackPane;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Opens every screen with real (demo) data and a real controller, so a typo in an FXML file
 * or a crash in a controller is caught by "mvnw test" instead of when the teacher clicks.
 * Skipped automatically on machines without a display.
 */
class ScreensLoadTest {

    @TempDir
    static Path temp;
    private static boolean fxAvailable;
    private static AppContext ctx;
    private static Exam demoExam;
    private static Parent mainWindow;

    @BeforeAll
    static void startJavaFx() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(started::countDown);
            fxAvailable = started.await(10, TimeUnit.SECONDS);
        } catch (IllegalStateException alreadyRunning) {
            fxAvailable = true;
        } catch (UnsupportedOperationException | Error noDisplay) {
            fxAvailable = false;
        }
        Properties p = new Properties();
        p.setProperty("data.dir", temp.resolve("data").toString());
        p.setProperty("ai.mockDelayMs", "0");
        p.setProperty("ai.mockMode", "true");   // tests never call the real API
        ctx = AppContext.createWith(AppConfig.withOverrides(p), Database.openInMemory("screens-test"));
        demoExam = new DemoDataService(ctx).load();
        if (fxAvailable) {
            // The main window creates the Navigator that every other screen uses.
            mainWindow = onFxThread(() -> ViewLoader.load("/fxml/MainLayout.fxml", ctx));
        }
    }

    @AfterAll
    static void tearDown() {
        ctx.close();
    }

    @Test
    void mainLayoutOpensOnTheExamsScreen() throws Exception {
        assumeTrue(fxAvailable, "JavaFX can't start here (no display)");
        assertNotNull(mainWindow);
        TableView<?> table = onFxThread(() -> {
            ctx.navigator().show(com.evaluator.app.Navigator.View.EXAMS);
            return find(content(), TableView.class);
        });
        assertEquals(1, table.getItems().size(), "the demo exam is listed");
    }

    @Test
    void batchScreenListsTheExamsSheets() throws Exception {
        assumeTrue(fxAvailable, "JavaFX can't start here (no display)");
        int rows = onFxThread(() -> {
            ctx.navigator().setCurrentExamId(demoExam.id());
            ctx.navigator().show(com.evaluator.app.Navigator.View.BATCH);
            return ((TableView<?>) find(content(), TableView.class)).getItems().size();
        });
        assertEquals(3, rows);
    }

    @Test
    void analyticsScreenShowsTheCharts() throws Exception {
        assumeTrue(fxAvailable, "JavaFX can't start here (no display)");
        int bars = onFxThread(() -> {
            ctx.navigator().setCurrentExamId(demoExam.id());
            ctx.navigator().show(com.evaluator.app.Navigator.View.ANALYTICS);
            @SuppressWarnings("unchecked")
            javafx.scene.chart.BarChart<String, Number> chart = (javafx.scene.chart.BarChart<String, Number>)
                    find(content(), javafx.scene.chart.BarChart.class);
            return chart.getData().get(0).getData().size();
        });
        assertEquals(6, bars, "one bar per question");
    }

    @Test
    void settingsLoads() throws Exception {
        assertNotNull(load("/fxml/Settings.fxml"));
    }

    @Test
    void examSetupOpensForNewAndExistingExams() throws Exception {
        assumeTrue(fxAvailable, "JavaFX can't start here (no display)");
        onFxThread(() -> {
            ctx.navigator().showExamSetup(null);
            ctx.navigator().showExamSetup(demoExam);
            return null;
        });
    }

    @Test
    void rubricEditorShowsTheQuestions() throws Exception {
        assumeTrue(fxAvailable, "JavaFX can't start here (no display)");
        int questions = onFxThread(() -> {
            ctx.navigator().showRubricEditor(demoExam.id());
            return ((javafx.scene.control.ListView<?>) find(content(), javafx.scene.control.ListView.class)).getItems().size();
        });
        assertEquals(6, questions);
    }

    @Test
    void reviewInboxListsTheSheets() throws Exception {
        assumeTrue(fxAvailable, "JavaFX can't start here (no display)");
        int rows = onFxThread(() -> {
            ctx.navigator().showReviewInbox(demoExam.id());
            return ((TableView<?>) find(content(), TableView.class)).getItems().size();
        });
        assertEquals(3, rows);
    }

    @Test
    void reviewSheetOpensForEverySampleSheet() throws Exception {
        assumeTrue(fxAvailable, "JavaFX can't start here (no display)");
        List<Long> ids = ctx.sheetJobs().findByExam(demoExam.id()).stream().map(SheetJob::id).toList();
        for (long id : ids) {
            String total = onFxThread(() -> {
                ctx.navigator().showReviewSheet(id, ids);
                return ((Label) content().lookup(".big-score")).getText();
            });
            assertTrue(total.endsWith("/ 25"), total);
        }
    }

    // ---- helpers ------------------------------------------------------------------------------

    private static Parent load(String fxml) throws Exception {
        assumeTrue(fxAvailable, "JavaFX can't start here (no display)");
        return onFxThread(() -> ViewLoader.load(fxml, ctx));
    }

    /** The screen currently shown in the main window's content area. */
    private static Node content() {
        StackPane area = (StackPane) mainWindow.lookup(".content-area");
        return area.getChildren().get(0);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Node> T find(Node root, Class<?> type) {
        if (type.isInstance(root)) {
            return (T) root;
        }
        if (root instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                T found = find(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        if (root instanceof javafx.scene.control.ScrollPane sp && sp.getContent() != null) {
            return find(sp.getContent(), type);
        }
        if (root instanceof javafx.scene.control.SplitPane split) {
            for (Node item : split.getItems()) {
                T found = find(item, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static <T> T onFxThread(Callable<T> work) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                // On macOS the JavaFX thread has no class loader when a test starts JavaFX; FXMLLoader needs one.
                Thread.currentThread().setContextClassLoader(ScreensLoadTest.class.getClassLoader());
                result.complete(work.call());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        return result.get(30, TimeUnit.SECONDS);
    }
}
