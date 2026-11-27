package com.evaluator.ui;

import com.evaluator.model.Question;
import com.evaluator.model.QuestionType;
import com.evaluator.model.RubricPoint;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

/**
 * A rubric question the teacher can edit in the rubric editor. The records in {@code model}
 * are immutable, so the editor works on these JavaFX-property versions and converts back
 * with {@link #toQuestion()} when saving.
 */
public class EditableQuestion {

    /** One editable marking point. */
    public static class Point {
        public final StringProperty text = new SimpleStringProperty("");
        public final DoubleProperty marks = new SimpleDoubleProperty(0);

        public Point(String text, double marks) {
            this.text.set(text);
            this.marks.set(marks);
        }
    }

    public final StringProperty number = new SimpleStringProperty("");
    public final StringProperty subPart = new SimpleStringProperty("");
    public final StringProperty text = new SimpleStringProperty("");
    public final DoubleProperty maxMarks = new SimpleDoubleProperty(0);
    public final ObjectProperty<QuestionType> type = new SimpleObjectProperty<>(QuestionType.THEORY);
    public final ObservableList<Point> points = FXCollections.observableArrayList();
    public String referenceDiagramPath;

    public static EditableQuestion from(Question q) {
        EditableQuestion e = new EditableQuestion();
        e.number.set(q.number());
        e.subPart.set(q.subPart());
        e.text.set(q.text() == null ? "" : q.text());
        e.maxMarks.set(q.maxMarks());
        e.type.set(q.type());
        q.points().forEach(p -> e.points.add(new Point(p.text(), p.marks())));
        e.referenceDiagramPath = q.referenceDiagramPath();
        return e;
    }

    public Question toQuestion() {
        return new Question(number.get().trim(), subPart.get().trim(), text.get(), maxMarks.get(), type.get(),
                points.stream().map(p -> new RubricPoint(p.text.get().trim(), p.marks.get())).toList(),
                referenceDiagramPath);
    }

    public double pointsTotal() {
        return points.stream().mapToDouble(p -> p.marks.get()).sum();
    }

    /** "Q3a" for lists. */
    public String label() {
        return "Q" + number.get() + subPart.get();
    }
}
