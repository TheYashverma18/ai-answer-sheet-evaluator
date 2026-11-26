package com.evaluator.db;

import com.evaluator.model.QuestionType;
import com.evaluator.model.TeacherOverride;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Stores every mark a teacher changed. Used to measure how often the teacher agrees with the AI. */
public class OverrideRepository {

    private final Database db;

    public OverrideRepository(Database db) {
        this.db = db;
    }

    public void insert(TeacherOverride o) {
        String sql = """
                INSERT INTO teacher_override (sheet_id, question_label, point_index, question_type,
                                              ai_marks, teacher_marks, changed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)""";
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, o.sheetId());
            ps.setString(2, o.questionLabel());
            ps.setInt(3, o.pointIndex());
            ps.setString(4, o.type().name());
            ps.setDouble(5, o.aiMarks());
            ps.setDouble(6, o.teacherMarks());
            JdbcUtil.setInstant(ps, 7, o.changedAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not save teacher change", e);
        }
    }

    /** All overrides for the sheets of one exam. */
    public List<TeacherOverride> findByExam(long examId) {
        String sql = """
                SELECT o.* FROM teacher_override o JOIN sheet_job s ON s.id = o.sheet_id
                WHERE s.exam_id = ? ORDER BY o.changed_at""";
        List<TeacherOverride> list = new ArrayList<>();
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, examId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new TeacherOverride(rs.getLong("sheet_id"), rs.getString("question_label"),
                            rs.getInt("point_index"), QuestionType.valueOf(rs.getString("question_type")),
                            rs.getDouble("ai_marks"), rs.getDouble("teacher_marks"),
                            JdbcUtil.getInstant(rs, "changed_at")));
                }
            }
            return list;
        } catch (SQLException e) {
            throw new DataAccessException("Could not load teacher changes", e);
        }
    }
}
