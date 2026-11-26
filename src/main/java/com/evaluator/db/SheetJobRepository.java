package com.evaluator.db;

import com.evaluator.model.Flag;
import com.evaluator.model.NameSource;
import com.evaluator.model.PipelineStep;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The persistent job queue. Every status change is written immediately, so after a crash
 * the app knows exactly where each sheet was.
 */
public class SheetJobRepository {

    private final Database db;

    public SheetJobRepository(Database db) {
        this.db = db;
    }

    public SheetJob insert(SheetJob job) {
        String sql = """
                INSERT INTO sheet_job (exam_id, file_path, file_hash, usn, student_name, name_source,
                                       status, last_step, attempts, failure_reason, page_count, flags,
                                       teacher_edited, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, job.examId());
            ps.setString(2, job.filePath());
            ps.setString(3, job.fileHash());
            ps.setString(4, job.usn());
            ps.setString(5, job.studentName());
            ps.setString(6, job.nameSource().name());
            ps.setString(7, job.status().name());
            ps.setString(8, job.lastStep().name());
            ps.setInt(9, job.attempts());
            ps.setString(10, job.failureReason());
            ps.setInt(11, job.pageCount());
            ps.setString(12, JdbcUtil.joinEnums(job.flags()));
            ps.setBoolean(13, job.teacherEdited());
            JdbcUtil.setInstant(ps, 14, job.createdAt());
            JdbcUtil.setInstant(ps, 15, job.updatedAt());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return findById(keys.getLong(1)).orElseThrow();
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not add sheet " + job.filePath(), e);
        }
    }

    public Optional<SheetJob> findById(long id) {
        List<SheetJob> list = query("SELECT * FROM sheet_job WHERE id = ?", id);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    public List<SheetJob> findByExam(long examId) {
        return query("SELECT * FROM sheet_job WHERE exam_id = ? ORDER BY id", examId);
    }

    /** Same file already added to this exam? (duplicate upload check) */
    public Optional<SheetJob> findByHash(long examId, String fileHash) {
        List<SheetJob> list = query("SELECT * FROM sheet_job WHERE exam_id = ? AND file_hash = ?",
                examId, fileHash);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    /** Other sheets in this exam with the same USN (two different files, same student?). */
    public List<SheetJob> findByUsn(long examId, String usn) {
        return query("SELECT * FROM sheet_job WHERE exam_id = ? AND UPPER(usn) = UPPER(?) ORDER BY id",
                examId, usn);
    }

    /**
     * Atomically takes the oldest QUEUED sheet and marks it as being worked on.
     * {@code synchronized} + the "AND status = 'QUEUED'" check guarantee that two workers
     * never get the same sheet. The new status is TRANSCRIBING or GRADING, depending on the
     * sheet's last saved step.
     */
    public synchronized Optional<SheetJob> claimNext(long examId) {
        List<SheetJob> queued = query(
                "SELECT * FROM sheet_job WHERE exam_id = ? AND status = 'QUEUED' ORDER BY id LIMIT 1", examId);
        if (queued.isEmpty()) {
            return Optional.empty();
        }
        SheetJob job = queued.get(0);
        // Continue from the last saved step: never repeat a finished step.
        SheetStatus next = job.lastStep() == PipelineStep.NONE ? SheetStatus.TRANSCRIBING : SheetStatus.GRADING;
        String sql = """
                UPDATE sheet_job SET status = ?, attempts = attempts + 1, updated_at = ?
                WHERE id = ? AND status = 'QUEUED'""";
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, next.name());
            JdbcUtil.setInstant(ps, 2, Instant.now());
            ps.setLong(3, job.id());
            if (ps.executeUpdate() != 1) {
                return Optional.empty();
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not claim next sheet", e);
        }
        return findById(job.id());
    }

    /**
     * Crash recovery: sheets left TRANSCRIBING or GRADING when the app closed go back to
     * QUEUED. Their last_step is untouched, so they continue where they stopped.
     *
     * @return how many sheets were re-queued
     */
    public int requeueInProgress() {
        String sql = "UPDATE sheet_job SET status = 'QUEUED', updated_at = ? WHERE status IN ('TRANSCRIBING', 'GRADING')";
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            JdbcUtil.setInstant(ps, 1, Instant.now());
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not re-queue unfinished sheets", e);
        }
    }

    public void updateStatus(long id, SheetStatus status) {
        execute("UPDATE sheet_job SET status = ?, updated_at = ? WHERE id = ?", status.name(), Instant.now(), id);
    }

    /** Records that a pipeline step finished and was saved. */
    public void updateStep(long id, PipelineStep step, SheetStatus status) {
        execute("UPDATE sheet_job SET last_step = ?, status = ?, updated_at = ? WHERE id = ?",
                step.name(), status.name(), Instant.now(), id);
    }

    public void markFailed(long id, String reason) {
        execute("UPDATE sheet_job SET status = 'FAILED', failure_reason = ?, updated_at = ? WHERE id = ?",
                reason, Instant.now(), id);
    }

    /** Puts a failed sheet back in the queue (Retry button). The saved step is kept. */
    public void retry(long id) {
        execute("UPDATE sheet_job SET status = 'QUEUED', failure_reason = NULL, updated_at = ? WHERE id = ?",
                Instant.now(), id);
    }

    public void updateStudent(long id, String usn, String name, NameSource source) {
        execute("UPDATE sheet_job SET usn = ?, student_name = ?, name_source = ?, updated_at = ? WHERE id = ?",
                usn, name, source.name(), Instant.now(), id);
    }

    public void updateFlags(long id, Set<Flag> flags) {
        execute("UPDATE sheet_job SET flags = ?, updated_at = ? WHERE id = ?",
                JdbcUtil.joinEnums(flags), Instant.now(), id);
    }

    public void updatePageCount(long id, int pageCount) {
        execute("UPDATE sheet_job SET page_count = ?, updated_at = ? WHERE id = ?", pageCount, Instant.now(), id);
    }

    public void setTeacherEdited(long id, boolean edited) {
        execute("UPDATE sheet_job SET teacher_edited = ?, updated_at = ? WHERE id = ?", edited, Instant.now(), id);
    }

    public void approve(long id) {
        Instant now = Instant.now();
        execute("UPDATE sheet_job SET status = 'APPROVED', approved_at = ?, updated_at = ? WHERE id = ?", now, now, id);
    }

    /** Strengths / improvements / suspicious, stored as JSON. */
    public void saveSummaryJson(long id, String json) {
        execute("UPDATE sheet_job SET summary_json = ?, updated_at = ? WHERE id = ?", json, Instant.now(), id);
    }

    public Optional<String> loadSummaryJson(long id) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("SELECT summary_json FROM sheet_job WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.ofNullable(rs.getString(1)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not load sheet summary", e);
        }
    }

    /** Number of sheets per status for one exam (batch progress, summary line). */
    public Map<SheetStatus, Integer> countByStatus(long examId) {
        Map<SheetStatus, Integer> counts = new EnumMap<>(SheetStatus.class);
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT status, COUNT(*) FROM sheet_job WHERE exam_id = ? GROUP BY status")) {
            ps.setLong(1, examId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    counts.put(SheetStatus.valueOf(rs.getString(1)), rs.getInt(2));
                }
            }
            return counts;
        } catch (SQLException e) {
            throw new DataAccessException("Could not count sheets", e);
        }
    }

    // ---- helpers ------------------------------------------------------------

    private List<SheetJob> query(String sql, Object... params) {
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            List<SheetJob> result = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(map(rs));
                }
            }
            return result;
        } catch (SQLException e) {
            throw new DataAccessException("Could not load sheets", e);
        }
    }

    private void execute(String sql, Object... params) {
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not update sheet", e);
        }
    }

    private static void bind(PreparedStatement ps, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            if (params[i] instanceof Instant instant) {
                JdbcUtil.setInstant(ps, i + 1, instant);
            } else {
                ps.setObject(i + 1, params[i]);
            }
        }
    }

    private static SheetJob map(ResultSet rs) throws SQLException {
        return new SheetJob(
                rs.getLong("id"),
                rs.getLong("exam_id"),
                rs.getString("file_path"),
                rs.getString("file_hash"),
                rs.getString("usn"),
                rs.getString("student_name"),
                NameSource.valueOf(rs.getString("name_source")),
                SheetStatus.valueOf(rs.getString("status")),
                PipelineStep.valueOf(rs.getString("last_step")),
                rs.getInt("attempts"),
                rs.getString("failure_reason"),
                rs.getInt("page_count"),
                JdbcUtil.splitEnums(rs.getString("flags"), Flag.class),
                rs.getBoolean("teacher_edited"),
                JdbcUtil.getInstant(rs, "created_at"),
                JdbcUtil.getInstant(rs, "updated_at"));
    }
}
