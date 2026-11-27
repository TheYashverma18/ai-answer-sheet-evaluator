package com.evaluator.ui;

import com.evaluator.app.AppContext;
import javafx.stage.DirectoryChooser;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Desktop;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/** The folder where checked PDFs are saved. Chosen once by the teacher and remembered. */
final class OutputFolder {

    private static final Logger log = LoggerFactory.getLogger(OutputFolder.class);
    static final String KEY = "output.dir";

    private OutputFolder() {
    }

    /**
     * The remembered folder, or asks the teacher to choose one.
     *
     * @param alwaysAsk true = show the folder picker even if a folder is remembered
     * @return the folder, or null if the teacher cancelled
     */
    static Path choose(AppContext ctx, Window owner, boolean alwaysAsk) {
        Path remembered = ctx.appState().get(KEY).map(Path::of).filter(Files::isDirectory).orElse(null);
        if (remembered != null && !alwaysAsk) {
            return remembered;
        }
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("Choose where to save the checked PDFs");
        if (remembered != null) {
            chooser.setInitialDirectory(remembered.toFile());
        }
        File dir = chooser.showDialog(owner);
        if (dir == null) {
            return null;
        }
        ctx.appState().put(KEY, dir.getAbsolutePath());
        return dir.toPath();
    }

    /** Opens the folder in Explorer / Finder (ignored where the OS doesn't support it). */
    static void open(Path folder) {
        Thread t = new Thread(() -> {
            try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                    Desktop.getDesktop().open(folder.toFile());
                }
            } catch (Exception e) {
                log.info("Could not open folder {}: {}", folder, e.getMessage());
            }
        }, "open-folder");
        t.setDaemon(true);
        t.start();
    }
}
