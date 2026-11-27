package com.evaluator.ui;

import com.evaluator.analytics.ClassStats;
import com.evaluator.app.AppContext;
import com.evaluator.excel.ExcelExporter;
import com.evaluator.model.Exam;
import javafx.fxml.FXML;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;

import java.io.File;
import java.nio.file.Path;
import java.util.stream.Collectors;

/** Class analytics dashboard for one exam, plus the Excel export. */
public class AnalyticsController {

    private final AppContext ctx;

    @FXML private ComboBox<Exam> examBox;
    @FXML private Button excelButton;
    @FXML private HBox cardsBox;
    @FXML private Label agreementLabel;
    @FXML private Label agreementByTypeLabel;
    @FXML private BarChart<String, Number> questionChart;
    @FXML private BarChart<String, Number> distributionChart;
    @FXML private VBox weakestBox;
    @FXML private VBox topicsBox;

    public AnalyticsController(AppContext ctx) {
        this.ctx = ctx;
    }

    @FXML
    private void initialize() {
        examBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Exam e) {
                return e == null ? "" : e.name();
            }

            @Override
            public Exam fromString(String s) {
                return null;
            }
        });
        examBox.getItems().setAll(ctx.exams().findAll());
        examBox.valueProperty().addListener((o, a, e) -> {
            if (e != null) {
                ctx.navigator().setCurrentExamId(e.id());
            }
            show();
        });
        excelButton.disableProperty().bind(examBox.valueProperty().isNull());
        Long current = ctx.navigator() == null ? null : ctx.navigator().currentExamId();
        examBox.getItems().stream().filter(e -> current != null && e.id() == current).findFirst()
                .or(() -> examBox.getItems().stream().findFirst())
                .ifPresent(examBox::setValue);
        if (examBox.getItems().isEmpty()) {
            agreementLabel.setText("No exams yet.");
        }
    }

    private void show() {
        Exam exam = examBox.getValue();
        if (exam == null) {
            return;
        }
        ClassStats s = ctx.analyticsService().stats(exam.id());

        cardsBox.getChildren().setAll(
                card("Class average", Format.score(s.average(), s.maxTotal())),
                card("Highest", Format.score(s.highest(), s.maxTotal())),
                card("Lowest", Format.score(s.lowest(), s.maxTotal())),
                card("Sheets checked", String.valueOf(s.sheetsChecked())),
                card("Sheets approved", String.valueOf(s.sheetsApproved())));

        agreementLabel.setText(s.agreement().sentence());
        agreementByTypeLabel.setText(s.agreement().byType().isEmpty() ? "" : "By question type: "
                + s.agreement().byType().stream()
                .map(t -> String.format("%s %.0f%% (%d)", t.type(), t.agreementPercent(), t.questions()))
                .collect(Collectors.joining("  ·  ")));

        XYChart.Series<String, Number> questions = new XYChart.Series<>();
        s.questionAverages().forEach(q -> questions.getData().add(new XYChart.Data<>("Q" + q.label(), q.percent())));
        questionChart.getData().setAll(questions);

        XYChart.Series<String, Number> bins = new XYChart.Series<>();
        s.distribution().forEach(b -> bins.getData().add(new XYChart.Data<>(b.range(), b.students())));
        distributionChart.getData().setAll(bins);

        weakestBox.getChildren().clear();
        if (s.weakestQuestions().isEmpty()) {
            weakestBox.getChildren().add(muted("No graded sheets yet."));
        }
        s.weakestQuestions().forEach(q -> weakestBox.getChildren().add(new Label(String.format(
                "Q%s  ·  average %s  (%.0f%%)", q.label(), Format.score(q.average(), q.maxMarks()), q.percent()))));

        topicsBox.getChildren().clear();
        if (s.weakTopics().isEmpty()) {
            topicsBox.getChildren().add(muted("No graded sheets yet."));
        }
        s.weakTopics().forEach(t -> {
            Label l = new Label(String.format("Q%s  ·  %s  — missed by %d of %d",
                    t.questionLabel(), t.point(), t.missedBy(), t.outOf()));
            l.setWrapText(true);
            topicsBox.getChildren().add(l);
        });
    }

    @FXML
    private void exportExcel() {
        Exam exam = examBox.getValue();
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save the class marks sheet");
        chooser.setInitialFileName(ExcelExporter.fileName(exam));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel workbook", "*.xlsx"));
        File file = chooser.showSaveDialog(examBox.getScene().getWindow());
        if (file == null) {
            return;
        }
        Path out = file.toPath();
        FxTasks.run("export the marks", () -> ctx.excelExporter().export(exam.id(), out), rows -> {
            if (Dialogs.confirm("Excel file saved", rows + " student(s) written to\n" + out + "\n\nOpen the folder?")) {
                OutputFolder.open(out.getParent());
            }
        });
    }

    private static VBox card(String title, String value) {
        Label t = new Label(title);
        t.getStyleClass().add("field-label");
        Label v = new Label(value);
        v.getStyleClass().add("big-score");
        VBox box = new VBox(4, t, v);
        box.getStyleClass().add("card");
        HBox.setHgrow(box, Priority.ALWAYS);
        box.setMaxWidth(Double.MAX_VALUE);
        return box;
    }

    private static Label muted(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("muted");
        return l;
    }
}
