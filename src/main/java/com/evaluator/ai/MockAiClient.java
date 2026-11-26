package com.evaluator.ai;

import com.evaluator.ai.dto.GradingResponse;
import com.evaluator.ai.dto.RubricResponse;
import com.evaluator.ai.dto.TranscriptionResponse;
import com.evaluator.util.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Returns saved JSON fixtures instead of calling Gemini. Used for mock mode, unit tests and
 * a safe live demo when there's no Wi-Fi.
 *
 * <p>Fixture layout (under {@code ai.mockFixturesDir}):
 * <pre>
 *   rubric.json                            rubric for every exam
 *   sheets/&lt;sheetKey&gt;/transcription.json   Step A, all pages of that sheet
 *   sheets/&lt;sheetKey&gt;/grading.json         Step B, all questions of that sheet
 * </pre>
 * {@code sheetKey} is the PDF file name without ".pdf", e.g. "1RV23CS001_Asha_Rao".
 * Unknown sheets fall back to the alphabetically first sheet folder, so any PDF works in mock mode.
 */
public class MockAiClient implements AiClient {

    private static final Logger log = LoggerFactory.getLogger(MockAiClient.class);

    private final Path fixturesDir;
    private final long delayMs;

    public MockAiClient(Path fixturesDir, long delayMs) {
        this.fixturesDir = fixturesDir;
        this.delayMs = delayMs;
    }

    @Override
    public String modelName() {
        return "mock";
    }

    @Override
    public AiResult<RubricResponse> generateRubric(RubricRequest request) {
        long start = System.currentTimeMillis();
        String raw = readFixture(fixturesDir.resolve("rubric.json"));
        RubricResponse response = Json.read(raw, RubricResponse.class);
        return finish(response, start);
    }

    @Override
    public AiResult<TranscriptionResponse> transcribe(TranscriptionRequest request) {
        long start = System.currentTimeMillis();
        Path file = sheetDir(request.sheetKey()).resolve("transcription.json");
        TranscriptionResponse all = Json.read(readFixture(file), TranscriptionResponse.class);

        // Return only the pages that were asked for. A page with no fixture comes back empty.
        List<TranscriptionResponse.Page> pages = request.pages().stream()
                .map(p -> all.pages().stream()
                        .filter(fp -> fp.page() == p.pageNo())
                        .findFirst()
                        .orElse(emptyPage(p.pageNo())))
                .toList();
        return finish(new TranscriptionResponse(pages), start);
    }

    @Override
    public AiResult<GradingResponse> grade(GradingRequest request) {
        long start = System.currentTimeMillis();
        Path file = sheetDir(request.sheetKey()).resolve("grading.json");
        GradingResponse all = Json.read(readFixture(file), GradingResponse.class);

        // Return only the questions that were asked for (supports per-question re-grading).
        Set<String> wanted = request.items().stream()
                .map(item -> item.question().label().toLowerCase())
                .collect(Collectors.toSet());
        List<GradingResponse.QuestionGrade> questions = all.questions().stream()
                .filter(q -> wanted.contains(q.question().toLowerCase()))
                .toList();
        GradingResponse filtered = new GradingResponse(questions, all.strengths(), all.improvements(),
                all.suspicious(), all.suspiciousReason());
        return finish(filtered, start);
    }

    // ---- helpers ------------------------------------------------------------------

    private <T> AiResult<T> finish(T value, long start) {
        pretendToThink();
        return new AiResult<>(value, Json.write(value), modelName(), "STOP", System.currentTimeMillis() - start);
    }

    /** Folder for this sheet's fixtures, or the first sheet folder if there's none. */
    Path sheetDir(String sheetKey) {
        Path sheets = fixturesDir.resolve("sheets");
        Path dir = sheets.resolve(sheetKey == null ? "" : sheetKey);
        if (sheetKey != null && Files.isDirectory(dir)) {
            return dir;
        }
        try (Stream<Path> list = Files.list(sheets)) {
            Path fallback = list.filter(Files::isDirectory).sorted().findFirst()
                    .orElseThrow(() -> new AiCallException("No mock sheet fixtures in " + sheets, null));
            log.debug("No fixtures for '{}', using {}", sheetKey, fallback.getFileName());
            return fallback;
        } catch (IOException e) {
            throw new AiCallException("Mock fixtures folder not found: " + sheets.toAbsolutePath(), e);
        }
    }

    private static TranscriptionResponse.Page emptyPage(int pageNo) {
        return new TranscriptionResponse.Page(pageNo, 0, 1.0, true, "", "", List.of());
    }

    private static String readFixture(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AiCallException("Mock fixture not found: " + file.toAbsolutePath(), e);
        }
    }

    private void pretendToThink() {
        if (delayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
