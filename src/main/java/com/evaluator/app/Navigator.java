package com.evaluator.app;

import com.evaluator.ui.ViewLoader;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * Swaps the screen in the centre of the window when a sidebar button is clicked.
 */
public class Navigator {

    /**
     * The sidebar screens.
     *
     * @param fxml       FXML file, or null while the screen is still being built
     * @param milestone  milestone that delivers the screen (shown on the placeholder)
     */
    public enum View {
        EXAMS("Exams", null, 4),
        BATCH("Batch", null, 5),
        REVIEW("Review", null, 4),
        ANALYTICS("Analytics", null, 6),
        SETTINGS("Settings", "/fxml/Settings.fxml", 1);

        final String title;
        final String fxml;
        final int milestone;

        View(String title, String fxml, int milestone) {
            this.title = title;
            this.fxml = fxml;
            this.milestone = milestone;
        }

        public String title() {
            return title;
        }
    }

    private final StackPane contentArea;
    private final AppContext ctx;

    public Navigator(StackPane contentArea, AppContext ctx) {
        this.contentArea = contentArea;
        this.ctx = ctx;
    }

    public void show(View view) {
        Node screen = (view.fxml == null) ? placeholder(view) : ViewLoader.load(view.fxml, ctx);
        contentArea.getChildren().setAll(screen);
    }

    /** Temporary screen for views that later milestones will build. */
    private static Node placeholder(View view) {
        Label title = new Label(view.title);
        title.getStyleClass().add("page-title");
        Label note = new Label("This screen arrives in Milestone " + view.milestone + ".");
        note.getStyleClass().add("muted");
        VBox card = new VBox(8, title, note);
        card.getStyleClass().add("card");
        card.setAlignment(Pos.TOP_LEFT);
        card.setMaxWidth(560);
        VBox page = new VBox(card);
        page.getStyleClass().add("page");
        return page;
    }
}
