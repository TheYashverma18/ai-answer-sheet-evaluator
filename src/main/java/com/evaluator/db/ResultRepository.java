package com.evaluator.db;

import com.evaluator.model.QuestionResult;
import com.evaluator.util.Json;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Step B results, one row per (sheet, rubric question). Every teacher edit is saved
 * straight away ("autosave"), so review can be stopped and continued days later.
 */
public class ResultRepository {

    private final Database db;

    public ResultRepository(Database db) {
        this.db = db;
    }

    /**
     * Saves the AI's result for a question. Overwrites any earlier result for the same
     * question (used by grading and re-grading). ai_marks and final_marks both start at the
     * AI's total; final_marks then follows teacher edits.
     */
    public void saveAiResult(long sheetId, QuestionResult result, int rubricVersion) {
        String sql = """
                MERGE INTO question_result (sheet_id, question_label, result_json, ai_marks, final_marks,
                                            max_marks, status, confidence, flags, rubric_version,
                                            teacher_edited, updated_at)
                KEY (sheet_id, question_label) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, FALSE, ?)""";
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, sheetId);
            ps.setString(2, result.questionLabel());
            ps.setString(3, Json.write(result));
            ps.setDouble(4, result.awarded());
            ps.setDouble(5, result.awarded());
            ps.setDouble(6, result.maxMarks());
            ps.setString(7, result.status().name());
            ps.setDouble(8, result.confidence());
            ps.setString(9, JdbcUtil.joinEnums(result.flags()));
            ps.setInt(10, rubricVersion);
            JdbcUtil.setInstant(ps, 11, Instant.now());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not save result for Q" + result.questionLabel(), e);
        }
    }

    /** Saves a teacher-edited result. Keeps the original ai_marks for the agreement stats. */
    public void saveTeacherEdit(long sheetId, QuestionResult edited) {
        String sql = """
                UPDATE question_result SET result_json = ?, final_marks = ?, flags = ?,
                       teacher_edited = TRUE, updated_at = ?
                WHERE sheet_id = ? AND question_label = ?""";
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, Json.write(edited));
            ps.setDouble(2, edited.awarded());
            ps.setString(3, JdbcUtil.joinEnums(edited.flags()));
            JdbcUtil.setInstant(ps, 4, Instant.now());
            ps.setLong(5, sheetId);
            ps.setString(6, edited.questionLabel());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not save edit for Q" + edited.questionLabel(), e);
        }
    }

    public List<QuestionResult> findBySheet(long sheetId) {
        List<QuestionResult> results = new ArrayList<>();
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT result_json FROM question_result WHERE sheet_id = ? ORDER BY question_label")) {
            ps.setLong(1, sheetId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    results.add(Json.read(rs.getString(1), QuestionResult.class));
                }
            }
            return results;
        } catch (SQLException e) {
            throw new DataAccessException("Could not load results", e);
        }
    }

    public Optional<QuestionResult> find(long sheetId, String questionLabel) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT result_json FROM question_result WHERE sheet_id = ? AND question_label = ?")) {
            ps.setLong(1, sheetId);
            ps.setString(2, questionLabel);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(Json.read(rs.getString(1), QuestionResult.class)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not load result", e);
        }
    }

    /** AI marks vs final (teacher) marks for one question on one sheet. */
    public record MarksRow(long sheetId, String questionLabel, double aiMarks, double finalMarks, double maxMarks,
                           String status, boolean teacherEdited, String sheetStatus) {
    }

    /** Every question result of an exam with both the AI's and the final marks (for analytics). */
    public List<MarksRow> marksByExam(long examId) {
        String sql = """
                SELECT r.sheet_id, r.question_label, r.ai_marks, r.final_marks, r.max_marks, r.status,
                       r.teacher_edited, s.status AS sheet_status
                FROM question_result r JOIN sheet_job s ON s.id = r.sheet_id
                WHERE s.exam_id = ? ORDER BY r.sheet_id, r.question_label""";
        List<MarksRow> rows = new ArrayList<>();
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, examId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new MarksRow(rs.getLong(1), rs.getString(2), rs.getDouble(3), rs.getDouble(4),
                            rs.getDouble(5), rs.getString(6), rs.getBoolean(7), rs.getString(8)));
                }
            }
            return rows;
        } catch (SQLException e) {
            throw new DataAccessException("Could not load marks", e);
        }
    }

    /** Rubric version each question of a sheet was graded with (to detect outdated results). */
    public java.util.Map<String, Integer> rubricVersions(long sheetId) {
        java.util.Map<String, Integer> versions = new java.util.LinkedHashMap<>();
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT question_label, rubric_version FROM question_result WHERE sheet_id = ?")) {
            ps.setLong(1, sheetId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    versions.put(rs.getString(1), rs.getInt(2));
                }
            }
            return versions;
        } catch (SQLException e) {
            throw new DataAccessException("Could not load rubric versions", e);
        }
    }
}
