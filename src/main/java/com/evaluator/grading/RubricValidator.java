package com.evaluator.grading;

import com.evaluator.model.Question;
import com.evaluator.model.RubricPoint;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Checks a rubric before the teacher can approve it.
 *
 * <p>Errors block approval (e.g. points that don't add up to the question's marks).
 * Warnings are shown but allowed (e.g. questions adding up to more than the exam total,
 * which is normal for "answer any four").
 */
public final class RubricValidator {

    private static final double EPS = 0.001;

    public record Result(List<String> errors, List<String> warnings) {
        public boolean ok() {
            return errors.isEmpty();
        }
    }

    private RubricValidator() {
    }

    public static Result validate(List<Question> questions, double examTotalMarks) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> labels = new HashSet<>();

        if (questions.isEmpty()) {
            errors.add("The rubric has no questions.");
        }
        for (Question q : questions) {
            String name = "Q" + q.label();
            if (q.number() == null || q.number().isBlank()) {
                errors.add("A question has no number.");
                continue;
            }
            if (!labels.add(q.label().toLowerCase())) {
                errors.add(name + " appears more than once.");
            }
            if (q.maxMarks() <= 0) {
                errors.add(name + ": max marks must be more than 0.");
            }
            if (q.points().isEmpty()) {
                errors.add(name + ": add at least one marking point.");
                continue;
            }
            for (int i = 0; i < q.points().size(); i++) {
                RubricPoint p = q.points().get(i);
                String pointName = name + " point " + (i + 1);
                if (p.text() == null || p.text().isBlank()) {
                    errors.add(pointName + ": the point text is empty.");
                }
                if (p.marks() <= 0) {
                    errors.add(pointName + ": marks must be more than 0.");
                } else if (!isHalfStep(p.marks())) {
                    errors.add(pointName + ": use steps of 0.5 marks (" + p.marks() + ").");
                }
            }
            double sum = q.pointsTotal();
            if (Math.abs(sum - q.maxMarks()) > EPS) {
                errors.add(String.format("%s: points add up to %s, but the question is worth %s.",
                        name, fmt(sum), fmt(q.maxMarks())));
            }
        }
        double total = questions.stream().mapToDouble(Question::maxMarks).sum();
        if (!questions.isEmpty() && Math.abs(total - examTotalMarks) > EPS) {
            warnings.add(String.format("Questions add up to %s, but the exam total is %s.", fmt(total),
                    fmt(examTotalMarks)));
        }
        return new Result(errors, warnings);
    }

    private static boolean isHalfStep(double v) {
        return Math.abs(v * 2 - Math.rint(v * 2)) < EPS;
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
