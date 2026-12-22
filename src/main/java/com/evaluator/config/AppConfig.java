package com.evaluator.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Application settings.
 *
 * <p>Loading order (later wins):
 * <ol>
 *   <li>{@code config.properties.example} on the classpath: the built-in defaults</li>
 *   <li>{@code config.properties} in the working directory: the team's local overrides (git-ignored)</li>
 * </ol>
 *
 * <p>The Gemini API key is read only from the {@code GEMINI_API_KEY} environment variable,
 * never from a file, so it can't be committed by mistake.
 */
public final class AppConfig {

    public static final String API_KEY_ENV = "GEMINI_API_KEY";

    private final Properties props;

    private AppConfig(Properties props) {
        this.props = props;
    }

    /** Loads defaults plus {@code ./config.properties} if it exists. */
    public static AppConfig load() {
        return load(Path.of("config.properties"));
    }

    /** Loads defaults plus the given override file (ignored if missing). */
    public static AppConfig load(Path overrideFile) {
        Properties props = new Properties();
        try (InputStream in = AppConfig.class.getResourceAsStream("/config.properties.example")) {
            if (in == null) {
                throw new IllegalStateException("config.properties.example is missing from the classpath");
            }
            props.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Could not read built-in defaults", e);
        }
        if (overrideFile != null && Files.isRegularFile(overrideFile)) {
            try (Reader r = Files.newBufferedReader(overrideFile, StandardCharsets.UTF_8)) {
                props.load(r);
            } catch (IOException e) {
                throw new IllegalStateException("Could not read " + overrideFile.toAbsolutePath(), e);
            }
        }
        return new AppConfig(props);
    }

    /** Builds a config from explicit values on top of the defaults. Used by tests. */
    public static AppConfig withOverrides(Properties overrides) {
        AppConfig base = load(null);
        base.props.putAll(overrides);
        return base;
    }

    /**
     * Saves one setting into the local {@code config.properties} (created if missing), keeping
     * the other settings in it. Takes effect the next time the app starts.
     */
    public static void saveLocalSetting(Path file, String key, String value) {
        Properties local = new Properties();
        if (Files.isRegularFile(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                local.load(r);
            } catch (IOException e) {
                throw new IllegalStateException("Could not read " + file.toAbsolutePath(), e);
            }
        }
        local.setProperty(key, value);
        try (java.io.Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            local.store(w, "Local settings (git-ignored). Defaults: src/main/resources/config.properties.example");
        } catch (IOException e) {
            throw new IllegalStateException("Could not write " + file.toAbsolutePath(), e);
        }
    }

    // ---- generic typed getters ------------------------------------------------

    public String getString(String key) {
        String value = props.getProperty(key);
        if (value == null) {
            throw new IllegalArgumentException("Missing config key: " + key);
        }
        // Allow ${user.home} in paths so the example file works on Windows and macOS.
        return value.trim().replace("${user.home}", System.getProperty("user.home"));
    }

    public int getInt(String key) {
        return Integer.parseInt(getString(key));
    }

    public double getDouble(String key) {
        return Double.parseDouble(getString(key));
    }

    public boolean getBoolean(String key) {
        return Boolean.parseBoolean(getString(key));
    }

    /** Returns null when the key is empty, for "optional" settings like temperature. */
    public Double getOptionalDouble(String key) {
        String value = props.getProperty(key, "").trim();
        return value.isEmpty() ? null : Double.valueOf(value);
    }

    public String getOptionalString(String key) {
        String value = props.getProperty(key, "").trim();
        return value.isEmpty() ? null : value;
    }

    // ---- named settings used across the app ------------------------------------

    public String geminiModel()          { return getString("gemini.model"); }
    public boolean mockMode()            { return getBoolean("ai.mockMode"); }
    public Path mockFixturesDir()        { return Path.of(getString("ai.mockFixturesDir")); }
    public long mockDelayMs()            { return getInt("ai.mockDelayMs"); }
    public int requestsPerMinute()       { return getInt("ai.requestsPerMinute"); }
    public int batchMaxSize()            { return getInt("batch.maxSize"); }
    public int batchWorkers()            { return getInt("batch.workers"); }
    public boolean wholeSheetMode()      { return getBoolean("batch.wholeSheetMode"); }
    public int renderDpi()               { return getInt("render.dpi"); }
    public int renderMaxLongEdge()       { return getInt("render.maxLongEdge"); }

    /** Folder for the H2 database, the page-image cache and logs. */
    public Path dataDir()                { return Path.of(getString("data.dir")); }

    /** The API key from the environment, or null if it isn't set. */
    public String geminiApiKey() {
        String key = System.getenv(API_KEY_ENV);
        return (key == null || key.isBlank()) ? null : key.trim();
    }

    /** How to add the API key on this computer: the Windows and Mac downloads do it differently. */
    public static String keySetupStep() {
        return keySetupStep(System.getProperty("os.name", ""));
    }

    static String keySetupStep(String osName) {
        return osName.startsWith("Mac")
                ? "double-click \"Set API Key.command\" (it came with the app) and paste the key"
                : "run Install.bat again (it asks for the key)";
    }
}
