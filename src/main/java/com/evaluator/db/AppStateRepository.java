package com.evaluator.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/**
 * Small key/value settings that must survive a restart, for example
 * "batch.pausedUntil" or "batch.tipShown".
 */
public class AppStateRepository {

    private final Database db;

    public AppStateRepository(Database db) {
        this.db = db;
    }

    public void put(String key, String value) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                     "MERGE INTO app_state (state_key, state_value) KEY (state_key) VALUES (?, ?)")) {
            ps.setString(1, key);
            ps.setString(2, value);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not save setting " + key, e);
        }
    }

    public Optional<String> get(String key) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("SELECT state_value FROM app_state WHERE state_key = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.ofNullable(rs.getString(1)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not load setting " + key, e);
        }
    }

    public void remove(String key) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("DELETE FROM app_state WHERE state_key = ?")) {
            ps.setString(1, key);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not remove setting " + key, e);
        }
    }
}
