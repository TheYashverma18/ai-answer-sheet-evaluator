package com.evaluator.ui;

import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;

import java.util.List;

/**
 * Links every form label to its input field ({@link Label#setLabelFor}), so screen readers
 * announce "Max marks, 5" instead of an unnamed text field. Runs on every screen as it loads.
 *
 * <p>Two layouts are recognised: a GridPane with the label in column 0 and the field in column 1
 * of the same row, and an HBox where a label is directly followed by its field.
 */
final class Accessibility {

    private Accessibility() {
    }

    static void linkLabels(Node node) {
        if (node instanceof GridPane grid) {
            linkGrid(grid);
        }
        if (node instanceof HBox box) {
            linkRow(box.getChildren());
        }
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(Accessibility::linkLabels);
        }
        if (node instanceof ScrollPane sp && sp.getContent() != null) {
            linkLabels(sp.getContent());
        }
        if (node instanceof SplitPane split) {
            split.getItems().forEach(Accessibility::linkLabels);
        }
    }

    private static void linkGrid(GridPane grid) {
        for (Node child : grid.getChildren()) {
            if (!(child instanceof Label label) || label.getLabelFor() != null || column(child) != 0) {
                continue;
            }
            int row = row(child);
            grid.getChildren().stream()
                    .filter(n -> column(n) == 1 && row(n) == row)
                    .map(Accessibility::firstInput)
                    .filter(java.util.Objects::nonNull)
                    .findFirst()
                    .ifPresent(label::setLabelFor);
        }
    }

    private static void linkRow(List<Node> children) {
        for (int i = 0; i < children.size() - 1; i++) {
            if (children.get(i) instanceof Label label && label.getLabelFor() == null && isInput(children.get(i + 1))) {
                label.setLabelFor(children.get(i + 1));
            }
        }
    }

    /** The node itself if it is an input, else the first input inside it (e.g. an HBox of fields). */
    private static Node firstInput(Node node) {
        if (isInput(node)) {
            return node;
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                Node found = firstInput(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean isInput(Node n) {
        return n instanceof TextInputControl || n instanceof ComboBoxBase<?> || n instanceof Spinner<?>;
    }

    private static int column(Node n) {
        Integer c = GridPane.getColumnIndex(n);
        return c == null ? 0 : c;
    }

    private static int row(Node n) {
        Integer r = GridPane.getRowIndex(n);
        return r == null ? 0 : r;
    }
}
