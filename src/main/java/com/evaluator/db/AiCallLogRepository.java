package com.evaluator.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Keeps the raw text of every AI response (or the error) for debugging. */
public class AiCallLogRepository {

    /** One logged call. examId / sheetId may be null (e.g. rubric calls have no sheet). */
    public record AiCallLog(Long examId, Long sheetId, String callKind, String model, String rawResponse,
                            String finishReason, String error, long durationMs, Instant createdAt) {
    }

    private final Database db;

    public AiCallLogRepository(Database db) {
        this.db = db;
    }

    public void insert(AiCallLog log) {
        String sql = """
                INSERT INTO ai_call_log (exam_id, sheet_id, call_kind, model, raw_response, finish_reason,
                                         error, duration_ms, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""";
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            setNullableLong(ps, 1, log.examId());
            setNullableLong(ps, 2, log.sheetId());
            ps.setString(3, log.callKind());
            ps.setString(4, log.model());
            ps.setString(5, log.rawResponse());
            ps.setString(6, log.finishReason());
            ps.setString(7, log.error());
            ps.setLong(8, log.durationMs());
            JdbcUtil.setInstant(ps, 9, log.createdAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not log AI call", e);
        }
    }

    public List<AiCallLog> findBySheet(long sheetId) {
        return find("SELECT * FROM ai_call_log WHERE sheet_id = ? ORDER BY id", sheetId);
    }

    /** Every call made for an exam (rubric generation and all its sheets). */
    public List<AiCallLog> findByExam(long examId) {
        return find("SELECT * FROM ai_call_log WHERE exam_id = ? ORDER BY id", examId);
    }

    private List<AiCallLog> find(String sql, long id) {
        List<AiCallLog> logs = new ArrayList<>();
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    logs.add(new AiCallLog(
                            (Long) rs.getObject("exam_id", Long.class),
                            (Long) rs.getObject("sheet_id", Long.class),
                            rs.getString("call_kind"), rs.getString("model"), rs.getString("raw_response"),
                            rs.getString("finish_reason"), rs.getString("error"), rs.getLong("duration_ms"),
                            JdbcUtil.getInstant(rs, "created_at")));
                }
            }
            return logs;
        } catch (SQLException e) {
            throw new DataAccessException("Could not load AI call log", e);
        }
    }

    private static void setNullableLong(PreparedStatement ps, int index, Long value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }
}
