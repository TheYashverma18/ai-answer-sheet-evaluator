package com.evaluator.db;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * The embedded H2 database (plain JDBC, no ORM).
 *
 * <p>Each repository call opens its own short-lived connection. That keeps the code
 * simple and thread-safe: the batch workers and the UI never share a connection.
 * {@code DB_CLOSE_DELAY=-1} keeps the database open between calls until {@link #close()}.
 */
public final class Database implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Database.class);

    private final String url;

    private Database(String url) {
        this.url = url;
    }

    /** File database at {@code <dataDir>/db/evaluator.mv.db}. */
    public static Database openFile(Path dataDir) {
        try {
            Files.createDirectories(dataDir.resolve("db"));
            applyPendingRestore(dataDir);
        } catch (IOException e) {
            throw new DataAccessException("Could not create data folder " + dataDir, e);
        }
        Path base = dataDir.resolve("db").resolve("evaluator").toAbsolutePath();
        return open("jdbc:h2:file:" + base + ";DB_CLOSE_DELAY=-1");
    }

    /** Private in-memory database: used by unit tests. */
    public static Database openInMemory(String name) {
        return open("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1");
    }

    private static Database open(String url) {
        Database db = new Database(url);
        db.initSchema();
        log.info("Database ready: {}", url);
        return db;
    }

    /** A new connection. Always use it in try-with-resources. */
    public Connection connect() throws SQLException {
        if (closed) {
            // Without this, a late background call would silently reopen the file and lock it again.
            throw new SQLException("The database has been closed");
        }
        return DriverManager.getConnection(url, "sa", "");
    }

    private volatile boolean closed;

    /** Runs schema.sql (every statement is CREATE ... IF NOT EXISTS). */
    private void initSchema() {
        String script;
        try (InputStream in = Database.class.getResourceAsStream("/schema.sql")) {
            if (in == null) {
                throw new IllegalStateException("schema.sql missing from the classpath");
            }
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DataAccessException("Could not read schema.sql", e);
        }
        try (Connection c = connect(); Statement st = c.createStatement()) {
            for (String sql : splitStatements(script)) {
                st.execute(sql);
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not create database tables", e);
        }
    }

    /** Removes "--" comments and splits the script on semicolons. */
    static java.util.List<String> splitStatements(String script) {
        StringBuilder withoutComments = new StringBuilder();
        for (String line : script.split("\\R")) {
            int comment = line.indexOf("--");
            withoutComments.append(comment >= 0 ? line.substring(0, comment) : line).append('\n');
        }
        return java.util.Arrays.stream(withoutComments.toString().split(";"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /**
     * Writes a consistent zip backup while the app is running (H2's BACKUP command).
     * Copying the .mv.db file directly could produce a corrupt copy.
     */
    public void backupTo(Path zipFile) {
        try (Connection c = connect(); Statement st = c.createStatement()) {
            String path = zipFile.toAbsolutePath().toString().replace("'", "''");
            st.execute("BACKUP TO '" + path + "'");
            log.info("Database backed up to {}", zipFile);
        } catch (SQLException e) {
            throw new DataAccessException("Backup failed", e);
        }
    }

    // ---- restore -------------------------------------------------------------------------------

    private static final String PENDING_RESTORE = "restore-pending.zip";
    private static final String DB_FILE = "evaluator.mv.db";

    /**
     * Schedules a restore. The open database can't be replaced while the app uses it, so the
     * backup is copied next to it and swapped in the next time the app starts.
     */
    public static void scheduleRestore(Path dataDir, Path backupZip) throws IOException {
        if (!zipContainsDatabase(backupZip)) {
            throw new IOException("This file is not a backup made by this app.");
        }
        Files.copy(backupZip, dataDir.resolve("db").resolve(PENDING_RESTORE),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Called before opening the database: if a restore is pending, keeps the current database as
     * "before-restore-<time>.mv.db" (nothing is lost) and puts the backup's database in its place.
     */
    static void applyPendingRestore(Path dataDir) throws IOException {
        Path dbDir = dataDir.resolve("db");
        Path pending = dbDir.resolve(PENDING_RESTORE);
        if (!Files.isRegularFile(pending)) {
            return;
        }
        Path current = dbDir.resolve(DB_FILE);
        if (Files.exists(current)) {
            String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            Files.move(current, dbDir.resolve("before-restore-" + stamp + ".mv.db"));
        }
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(Files.newInputStream(pending))) {
            for (java.util.zip.ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                if (Path.of(e.getName()).getFileName().toString().equals(DB_FILE)) {
                    Files.copy(zip, current);
                    break;
                }
            }
        }
        Files.delete(pending);
        log.info("Database restored from backup");
    }

    private static boolean zipContainsDatabase(Path zipFile) {
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(Files.newInputStream(zipFile))) {
            for (java.util.zip.ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                if (e.getName().endsWith(DB_FILE)) {
                    return true;
                }
            }
        } catch (IOException e) {
            return false;
        }
        return false;
    }

    /** Closes the database cleanly (flushes everything to disk). */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        try (Connection c = connect(); Statement st = c.createStatement()) {
            st.execute("SHUTDOWN");
        } catch (SQLException e) {
            log.warn("Database shutdown failed", e);
        }
        closed = true;
    }
}
