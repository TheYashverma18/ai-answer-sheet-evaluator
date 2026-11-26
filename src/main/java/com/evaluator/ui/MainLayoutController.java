package com.evaluator.ui;

import com.evaluator.app.AppContext;
import com.evaluator.app.Navigator;
import com.evaluator.app.Navigator.View;
import javafx.fxml.FXML;
import javafx.scene.control.Label;
import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.StackPane;

/** The main window: left sidebar + content area. */
public class MainLayoutController {

    private final AppContext ctx;
    private Navigator navigator;

    @FXML private StackPane contentArea;
    @FXML private ToggleGroup navGroup;
    @FXML private ToggleButton examsButton;
    @FXML private ToggleButton batchButton;
    @FXML private ToggleButton reviewButton;
    @FXML private ToggleButton analyticsButton;
    @FXML private ToggleButton settingsButton;
    @FXML private Label modeBadge;

    public MainLayoutController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        navigator = new Navigator(contentArea, ctx);

        examsButton.setUserData(View.EXAMS);
        batchButton.setUserData(View.BATCH);
        reviewButton.setUserData(View.REVIEW);
        analyticsButton.setUserData(View.ANALYTICS);
        settingsButton.setUserData(View.SETTINGS);

        navGroup.selectedToggleProperty().addListener((obs, oldToggle, newToggle) -> {
            if (newToggle == null) {
                // Clicking the selected button again would deselect it; keep it selected.
                navGroup.selectToggle(oldToggle);
            } else {
                navigator.show((View) newToggle.getUserData());
            }
        });

        showModeBadge();
        select(examsButton);
    }

    private void showModeBadge() {
        if (ctx.isMockMode()) {
            modeBadge.setText("MOCK MODE");
            modeBadge.getStyleClass().add("badge-mock");
        } else {
            modeBadge.setText("Gemini: " + ctx.aiClient().modelName());
            modeBadge.getStyleClass().add("badge-live");
        }
    }

    private void select(Toggle toggle) {
        navGroup.selectToggle(toggle);
    }
}
