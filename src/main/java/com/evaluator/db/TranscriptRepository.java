package com.evaluator.db;

import com.evaluator.model.PageTranscript;
import com.evaluator.util.Json;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Page images, Step A transcripts and teacher edits to transcripts.
 *
 * <p>Transcripts are cached by (file hash, page number). If the same file is added again,
 * the transcript is found here and Gemini is not called.
 */
public class TranscriptRepository {

    /** Kinds of teacher edit stored in sheet_edit. */
    public enum EditType { ITEM_TEXT, BLOCK_QUESTION }

    /** A cached rendered page and its quality check. */
    public record PageImageRow(String fileHash, int pageNo, String imagePath, int width, int height,
                               boolean qualityOk, String qualityReason) {
    }

    private final Database db;

    public TranscriptRepository(Database db) {
        this.db = db;
    }

    // ---- page images ----------------------------------------------------------

    public void savePageImage(PageImageRow row) {
        String sql = """
                MERGE INTO page_image (file_hash, page_no, image_path, width, height, quality_ok, quality_reason)
                KEY (file_hash, page_no) VALUES (?, ?, ?, ?, ?, ?, ?)""";
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, row.fileHash());
            ps.setInt(2, row.pageNo());
            ps.setString(3, row.imagePath());
            ps.setInt(4, row.width());
            ps.setInt(5, row.height());
            ps.setBoolean(6, row.qualityOk());
            ps.setString(7, row.qualityReason());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not save page image info", e);
        }
    }

    public Optional<PageImageRow> findPageImage(String fileHash, int pageNo) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT * FROM page_image WHERE file_hash = ? AND page_no = ?")) {
            ps.setString(1, fileHash);
            ps.setInt(2, pageNo);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new PageImageRow(rs.getString("file_hash"), rs.getInt("page_no"),
                        rs.getString("image_path"), rs.getInt("width"), rs.getInt("height"),
                        rs.getBoolean("quality_ok"), rs.getString("quality_reason")));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not load page image info", e);
        }
    }

    // ---- transcripts (AI cache) ---------------------------------------------------

    public void saveTranscript(String fileHash, PageTranscript transcript) {
        String sql = """
                MERGE INTO page_transcript (file_hash, page_no, transcript_json, created_at)
                KEY (file_hash, page_no) VALUES (?, ?, ?, ?)""";
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, fileHash);
            ps.setInt(2, transcript.page());
            ps.setString(3, Json.write(transcript));
            JdbcUtil.setInstant(ps, 4, Instant.now());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not save transcript", e);
        }
    }

    public Optional<PageTranscript> findTranscript(String fileHash, int pageNo) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT transcript_json FROM page_transcript WHERE file_hash = ? AND page_no = ?")) {
            ps.setString(1, fileHash);
            ps.setInt(2, pageNo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(Json.read(rs.getString(1), PageTranscript.class)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not load transcript", e);
        }
    }

    /** All cached pages of a file, in page order. */
    public List<PageTranscript> findTranscripts(String fileHash) {
        List<PageTranscript> pages = new ArrayList<>();
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT transcript_json FROM page_transcript WHERE file_hash = ? ORDER BY page_no")) {
            ps.setString(1, fileHash);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    pages.add(Json.read(rs.getString(1), PageTranscript.class));
                }
            }
            return pages;
        } catch (SQLException e) {
            throw new DataAccessException("Could not load transcripts", e);
        }
    }

    // ---- teacher edits ----------------------------------------------------------------

    /** Saves (or replaces) one teacher edit: a fixed item text or a block reassigned to a question. */
    public void saveEdit(long sheetId, EditType type, String targetId, String newValue) {
        String sql = """
                MERGE INTO sheet_edit (sheet_id, edit_type, target_id, new_value, created_at)
                KEY (sheet_id, edit_type, target_id) VALUES (?, ?, ?, ?, ?)""";
        try (Connection c = db.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, sheetId);
            ps.setString(2, type.name());
            ps.setString(3, targetId);
            ps.setString(4, newValue);
            JdbcUtil.setInstant(ps, 5, Instant.now());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not save edit", e);
        }
    }

    /** targetId → new value, for one kind of edit on one sheet. */
    public Map<String, String> findEdits(long sheetId, EditType type) {
        Map<String, String> edits = new LinkedHashMap<>();
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT target_id, new_value FROM sheet_edit WHERE sheet_id = ? AND edit_type = ? ORDER BY created_at")) {
            ps.setLong(1, sheetId);
            ps.setString(2, type.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    edits.put(rs.getString(1), rs.getString(2));
                }
            }
            return edits;
        } catch (SQLException e) {
            throw new DataAccessException("Could not load edits", e);
        }
    }
}
