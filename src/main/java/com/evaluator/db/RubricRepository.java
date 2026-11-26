package com.evaluator.db;

import com.evaluator.model.Question;
import com.evaluator.model.QuestionType;
import com.evaluator.model.Rubric;
import com.evaluator.model.RubricPoint;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Saves and loads an exam's rubric (questions + points).
 * Saving replaces the whole rubric in one transaction, so a half-saved rubric is impossible.
 */
public class RubricRepository {

    private final Database db;

    public RubricRepository(Database db) {
        this.db = db;
    }

    /** Replaces all questions of the exam with the given ones (draft or edited rubric). */
    public void save(long examId, List<Question> questions) {
        try (Connection c = db.connect()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement del = c.prepareStatement("DELETE FROM question WHERE exam_id = ?")) {
                    del.setLong(1, examId);
                    del.executeUpdate();
                }
                insertQuestions(c, examId, questions);
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not save rubric", e);
        }
    }

    /**
     * Marks the rubric as approved and bumps the version, so results graded against an
     * older version can be detected ("rubric changed after grading").
     *
     * @return the new rubric version
     */
    public int approve(long examId) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                     "UPDATE exam SET rubric_approved = TRUE, rubric_version = rubric_version + 1 WHERE id = ?")) {
            ps.setLong(1, examId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not approve rubric", e);
        }
        return load(examId).version();
    }

    /** Loads the rubric. Questions keep the order they were saved in. */
    public Rubric load(long examId) {
        String sql = """
                SELECT q.id AS qid, q.q_number, q.sub_part, q.q_text, q.max_marks, q.q_type,
                       q.reference_diagram_path, p.point_text, p.marks
                FROM question q LEFT JOIN rubric_point p ON p.question_id = q.id
                WHERE q.exam_id = ?
                ORDER BY q.seq, p.seq""";
        try (Connection c = db.connect()) {
            int version = 0;
            boolean approved = false;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT rubric_version, rubric_approved FROM exam WHERE id = ?")) {
                ps.setLong(1, examId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        version = rs.getInt(1);
                        approved = rs.getBoolean(2);
                    }
                }
            }

            // Collect rows: one row per (question, point); questions without points still appear.
            Map<Long, QuestionRow> rows = new LinkedHashMap<>();
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setLong(1, examId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long qid = rs.getLong("qid");
                        QuestionRow row = rows.get(qid);
                        if (row == null) {
                            row = new QuestionRow(rs.getString("q_number"), rs.getString("sub_part"),
                                    rs.getString("q_text"), rs.getDouble("max_marks"),
                                    QuestionType.valueOf(rs.getString("q_type")),
                                    rs.getString("reference_diagram_path"), new ArrayList<>());
                            rows.put(qid, row);
                        }
                        String pointText = rs.getString("point_text");
                        if (pointText != null) {
                            row.points().add(new RubricPoint(pointText, rs.getDouble("marks")));
                        }
                    }
                }
            }
            List<Question> questions = rows.values().stream()
                    .map(r -> new Question(r.number(), r.subPart(), r.text(), r.maxMarks(), r.type(),
                            r.points(), r.diagramPath()))
                    .toList();
            return new Rubric(examId, version, approved, questions);
        } catch (SQLException e) {
            throw new DataAccessException("Could not load rubric", e);
        }
    }

    private static void insertQuestions(Connection c, long examId, List<Question> questions) throws SQLException {
        String qSql = """
                INSERT INTO question (exam_id, seq, q_number, sub_part, q_text, max_marks, q_type,
                                      reference_diagram_path)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""";
        String pSql = "INSERT INTO rubric_point (question_id, seq, point_text, marks) VALUES (?, ?, ?, ?)";
        try (PreparedStatement qps = c.prepareStatement(qSql, Statement.RETURN_GENERATED_KEYS);
             PreparedStatement pps = c.prepareStatement(pSql)) {
            for (int i = 0; i < questions.size(); i++) {
                Question q = questions.get(i);
                qps.setLong(1, examId);
                qps.setInt(2, i);
                qps.setString(3, q.number());
                qps.setString(4, q.subPart());
                qps.setString(5, q.text());
                qps.setDouble(6, q.maxMarks());
                qps.setString(7, q.type().name());
                qps.setString(8, q.referenceDiagramPath());
                qps.executeUpdate();
                long questionId;
                try (ResultSet keys = qps.getGeneratedKeys()) {
                    keys.next();
                    questionId = keys.getLong(1);
                }
                for (int p = 0; p < q.points().size(); p++) {
                    RubricPoint point = q.points().get(p);
                    pps.setLong(1, questionId);
                    pps.setInt(2, p);
                    pps.setString(3, point.text());
                    pps.setDouble(4, point.marks());
                    pps.addBatch();
                }
            }
            pps.executeBatch();
        }
    }

    /** Temporary holder while reading joined rows. */
    private record QuestionRow(String number, String subPart, String text, double maxMarks,
                               QuestionType type, String diagramPath, List<RubricPoint> points) {
    }
}
