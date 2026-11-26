package com.evaluator.db;

import com.evaluator.model.DuplicateRule;
import com.evaluator.model.Exam;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Saves and loads exams. */
public class ExamRepository {

    private final Database db;

    public ExamRepository(Database db) {
        this.db = db;
    }

    /** Inserts a new exam and returns it with its generated id. */
    public Exam insert(Exam exam) {
        String sql = """
                INSERT INTO exam (name, subject, total_marks, instructions, question_paper_path,
                                  answer_key_path, duplicate_rule, rubric_version, rubric_approved, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bindCommon(ps, exam);
            JdbcUtil.setInstant(ps, 10, exam.createdAt());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return exam.withId(keys.getLong(1));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not save exam", e);
        }
    }

    public void update(Exam exam) {
        String sql = """
                UPDATE exam SET name = ?, subject = ?, total_marks = ?, instructions = ?,
                       question_paper_path = ?, answer_key_path = ?, duplicate_rule = ?,
                       rubric_version = ?, rubric_approved = ?
                WHERE id = ?""";
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            bindCommon(ps, exam);
            ps.setLong(10, exam.id());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not update exam", e);
        }
    }

    public Optional<Exam> findById(long id) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("SELECT * FROM exam WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not load exam " + id, e);
        }
    }

    /** All exams, newest first. */
    public List<Exam> findAll() {
        List<Exam> exams = new ArrayList<>();
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("SELECT * FROM exam ORDER BY created_at DESC, id DESC");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                exams.add(map(rs));
            }
            return exams;
        } catch (SQLException e) {
            throw new DataAccessException("Could not load exams", e);
        }
    }

    /** Deletes the exam and (via ON DELETE CASCADE) its rubric, sheets and results. */
    public void delete(long id) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("DELETE FROM exam WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not delete exam " + id, e);
        }
    }

    private static void bindCommon(PreparedStatement ps, Exam e) throws SQLException {
        ps.setString(1, e.name());
        ps.setString(2, e.subject());
        ps.setDouble(3, e.totalMarks());
        ps.setString(4, e.instructions());
        ps.setString(5, e.questionPaperPath());
        ps.setString(6, e.answerKeyPath());
        ps.setString(7, e.duplicateRule().name());
        ps.setInt(8, e.rubricVersion());
        ps.setBoolean(9, e.rubricApproved());
    }

    private static Exam map(ResultSet rs) throws SQLException {
        return new Exam(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("subject"),
                rs.getDouble("total_marks"),
                rs.getString("instructions"),
                rs.getString("question_paper_path"),
                rs.getString("answer_key_path"),
                DuplicateRule.valueOf(rs.getString("duplicate_rule")),
                rs.getInt("rubric_version"),
                rs.getBoolean("rubric_approved"),
                JdbcUtil.getInstant(rs, "created_at"));
    }
}
