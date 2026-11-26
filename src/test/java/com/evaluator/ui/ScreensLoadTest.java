package com.evaluator.ui;

import com.evaluator.app.AppContext;
import com.evaluator.config.AppConfig;
import com.evaluator.db.Database;
import javafx.application.Platform;
import javafx.scene.Parent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Opens every FXML screen with a real controller, so a typo in an FXML file or a
 * controller is caught by "mvnw test" instead of when the teacher clicks the button.
 * Skipped automatically on machines without a display.
 */
class ScreensLoadTest {

    private static boolean fxAvailable;
    private static AppContext ctx;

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
        ctx = AppContext.createWith(AppConfig.load(null), Database.openInMemory("screens-test"));
    }

    @AfterAll
    static void tearDown() {
        ctx.close();
    }

    @Test
    void mainLayoutLoads() throws Exception {
        assertNotNull(loadOnFxThread("/fxml/MainLayout.fxml"));
    }

    @Test
    void settingsLoads() throws Exception {
        assertNotNull(loadOnFxThread("/fxml/Settings.fxml"));
    }

    private static Parent loadOnFxThread(String fxml) throws Exception {
        assumeTrue(fxAvailable, "JavaFX can't start here (no display)");
        CompletableFuture<Parent> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                result.complete(ViewLoader.load(fxml, ctx));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        return result.get(15, TimeUnit.SECONDS);
    }
}
