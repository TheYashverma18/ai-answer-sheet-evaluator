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

import java.util.Map;

/** The main window: left sidebar + content area. */
public class MainLayoutController {

    private final AppContext ctx;
    private Navigator navigator;
    /** True while the sidebar is being updated by code, so it doesn't reopen the section. */
    private boolean updatingSidebar;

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
        Map<View, ToggleButton> buttons = Map.of(View.EXAMS, examsButton, View.BATCH, batchButton,
                View.REVIEW, reviewButton, View.ANALYTICS, analyticsButton, View.SETTINGS, settingsButton);
        buttons.forEach((view, button) -> button.setUserData(view));

        navGroup.selectedToggleProperty().addListener((obs, oldToggle, newToggle) -> {
            if (updatingSidebar) {
                return;
            }
            if (newToggle == null) {
                select(oldToggle);   // clicking the selected button again would deselect it
            } else {
                navigator.show((View) newToggle.getUserData());
            }
        });
        // When a screen opens another one (e.g. Exams -> Rubric editor), highlight its section.
        navigator.setOnSectionChanged(view -> select(buttons.get(view)));

        showModeBadge();
        // When a batch finishes: desktop notification with the summary.
        ctx.batchManager().addFinishListener(examId -> javafx.application.Platform.runLater(() -> {
            String name = ctx.exams().findById(examId).map(com.evaluator.model.Exam::name).orElse("Batch");
            long total = ctx.sheetJobs().findByExam(examId).size();
            var rows = ctx.reviewService().inbox(examId);
            long ready = rows.stream().filter(r -> r.status() == com.evaluator.review.ReviewService.InboxStatus.READY).count();
            long attention = rows.stream().filter(r -> r.status() == com.evaluator.review.ReviewService.InboxStatus.NEEDS_ATTENTION).count();
            long failed = rows.stream().filter(r -> r.status() == com.evaluator.review.ReviewService.InboxStatus.FAILED).count();
            com.evaluator.batch.Notifier.notify(name + ": batch finished",
                    total + " checked · " + ready + " ready · " + attention + " need attention · " + failed + " failed");
        }));
        navigator.show(View.EXAMS);
    }

    private void showModeBadge() {
        if (ctx.isMockMode()) {
            modeBadge.setText("DEVELOPER MODE");
            modeBadge.getStyleClass().add("badge-mock");
        } else if (ctx.isMissingKey()) {
            modeBadge.setText("NO API KEY");
            modeBadge.getStyleClass().add("badge-nokey");
        } else {
            modeBadge.setText("Gemini: " + ctx.aiClient().modelName());
            modeBadge.getStyleClass().add("badge-live");
        }
    }

    private void select(Toggle toggle) {
        updatingSidebar = true;
        try {
            navGroup.selectToggle(toggle);
        } finally {
            updatingSidebar = false;
        }
    }
}
