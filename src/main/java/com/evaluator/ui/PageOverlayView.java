package com.evaluator.ui;

import com.evaluator.model.AnswerBlock;
import com.evaluator.model.Box;
import com.evaluator.model.ContentItem;
import com.evaluator.model.LabelSource;
import com.evaluator.pdf.CoordinateMapper;
import com.evaluator.pdf.CoordinateMapper.PixelRect;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Shows a page image with the AI's boxes drawn on top:
 * blue = an answer item, red = an item marked WRONG, orange dashed = a block whose question
 * was guessed or is unassigned. The selected question is drawn thicker. Each block gets a
 * small "Q3" tag. Clicking a block selects its question.
 *
 * <p>Uses the same {@link CoordinateMapper} as the PDF writer, so what the teacher sees here
 * is exactly where the PDF will draw its marks.
 */
public class PageOverlayView extends Pane {

    private static final Color BLUE = Color.web("#4f5bd5");
    private static final Color RED = Color.web("#d64545");
    private static final Color ORANGE = Color.web("#d98a00");

    private final ImageView imageView = new ImageView();
    private Image image;
    private List<AnswerBlock> blocks = List.of();
    private Map<String, String> blockQuestions = Map.of();
    private Set<String> wrongItems = Set.of();
    private String selectedLabel;
    private double displayWidth = 600;
    private Consumer<String> onQuestionClicked = label -> { };

    public PageOverlayView() {
        imageView.setPreserveRatio(true);
        getStyleClass().add("page-viewer");
    }

    public void setOnQuestionClicked(Consumer<String> listener) {
        this.onQuestionClicked = listener;
    }

    /**
     * @param blocks          the blocks on this page
     * @param blockQuestions  block id → question label
     * @param wrongItems      item ids the AI marked WRONG
     * @param selectedLabel   question to emphasise, or null
     */
    public void show(Image image, List<AnswerBlock> blocks, Map<String, String> blockQuestions,
                     Set<String> wrongItems, String selectedLabel) {
        this.image = image;
        this.blocks = blocks;
        this.blockQuestions = blockQuestions;
        this.wrongItems = wrongItems;
        this.selectedLabel = selectedLabel;
        redraw();
    }

    public void setDisplayWidth(double width) {
        if (width > 50 && Math.abs(width - displayWidth) > 1) {
            displayWidth = width;
            redraw();
        }
    }

    private void redraw() {
        getChildren().clear();
        if (image == null) {
            Label none = new Label("No image for this page.");
            none.getStyleClass().add("empty-hint");
            getChildren().add(none);
            return;
        }
        double scale = displayWidth / image.getWidth();
        int w = (int) image.getWidth();
        int h = (int) image.getHeight();
        imageView.setImage(image);
        imageView.setFitWidth(displayWidth);
        getChildren().add(imageView);
        setPrefSize(displayWidth, h * scale);
        setMinSize(displayWidth, h * scale);

        for (AnswerBlock block : blocks) {
            String label = blockQuestions.get(block.id());
            boolean selected = label != null && label.equals(selectedLabel);
            boolean uncertain = label == null || block.labelSource() != LabelSource.WRITTEN;
            for (ContentItem item : block.items()) {
                if (item.box() == null || !item.box().isValid()) {
                    continue;
                }
                boolean wrong = wrongItems.contains(item.id());
                Rectangle r = rect(item.box(), w, h, scale);
                Color color = wrong ? RED : uncertain ? ORANGE : BLUE;
                r.setStroke(color);
                r.setStrokeWidth(selected ? 3 : 1.4);
                r.setFill(wrong ? Color.color(0.84, 0.27, 0.27, 0.15)
                        : selected ? Color.color(0.31, 0.36, 0.84, 0.08) : Color.TRANSPARENT);
                if (uncertain && !wrong) {
                    r.getStrokeDashArray().setAll(6.0, 4.0);
                }
                if (label != null) {
                    r.setOnMouseClicked(e -> onQuestionClicked.accept(label));
                    r.setStyle("-fx-cursor: hand;");
                }
                getChildren().add(r);
            }
            Box bounds = block.boundingBox();
            if (bounds != null) {
                Label tag = new Label(label == null ? "?" : "Q" + label);
                tag.setStyle("-fx-background-color: " + (label == null ? "#d98a00" : "#4f5bd5")
                        + "; -fx-text-fill: white; -fx-font-size: 11px; -fx-font-weight: bold;"
                        + " -fx-padding: 1 6 1 6; -fx-background-radius: 6;");
                PixelRect px = CoordinateMapper.toPixels(bounds, w, h);
                tag.setLayoutX(Math.max(0, px.x() * scale - 4));
                tag.setLayoutY(Math.max(0, px.y() * scale - 18));
                getChildren().add(tag);
            }
        }
    }

    private static Rectangle rect(Box box, int w, int h, double scale) {
        PixelRect px = CoordinateMapper.pad(CoordinateMapper.toPixels(box, w, h), 4, w, h);
        return new Rectangle(px.x() * scale, px.y() * scale, px.width() * scale, px.height() * scale);
    }
}
