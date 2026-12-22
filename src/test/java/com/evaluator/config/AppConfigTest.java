package com.evaluator.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppConfigTest {

    @Test
    void defaultsComeFromTheExampleFile() {
        AppConfig config = AppConfig.load(null);

        assertEquals("gemini-3.8-flash", config.geminiModel());
        assertFalse(config.mockMode(), "real Gemini by default; mock is a developer/testing option");
        assertEquals(100, config.batchMaxSize());
        assertEquals(2, config.batchWorkers());
        assertFalse(config.wholeSheetMode());
        assertEquals(60.0, config.getDouble("quality.minBlurScore"));
    }

    @Test
    void temperatureIsNotSentByDefault() {
        // Gemini 3.6+ ignores temperature, so the default is "not set".
        assertNull(AppConfig.load(null).getOptionalDouble("gemini.temperature"));
    }

    @Test
    void localConfigFileOverridesDefaults(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("config.properties");
        Files.writeString(file, "batch.workers=4\nai.mockMode=false\n");

        AppConfig config = AppConfig.load(file);

        assertEquals(4, config.batchWorkers());
        assertFalse(config.mockMode());
        assertEquals(100, config.batchMaxSize(), "keys not in the file keep their default");
    }

    @Test
    void userHomeIsExpandedInPaths() {
        Path dataDir = AppConfig.load(null).dataDir();

        assertEquals(Path.of(System.getProperty("user.home"), "AnswerSheetEvaluator"), dataDir);
    }

    @Test
    void withOverridesIsHandyForTests() {
        Properties p = new Properties();
        p.setProperty("render.dpi", "150");

        assertEquals(150, AppConfig.withOverrides(p).renderDpi());
    }

    @Test
    void keyInstructionsMatchTheOperatingSystem() {
        assertTrue(AppConfig.keySetupStep("Mac OS X").contains("Set API Key.command"));
        assertTrue(AppConfig.keySetupStep("Windows 11").contains("Install.bat"));
    }
}
