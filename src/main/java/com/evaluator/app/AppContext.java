package com.evaluator.app;

import com.evaluator.ai.AiClient;
import com.evaluator.ai.MockAiClient;
import com.evaluator.config.AppConfig;
import com.evaluator.db.AiCallLogRepository;
import com.evaluator.db.AppStateRepository;
import com.evaluator.db.Database;
import com.evaluator.db.ExamRepository;
import com.evaluator.db.OverrideRepository;
import com.evaluator.db.ResultRepository;
import com.evaluator.db.RubricRepository;
import com.evaluator.db.SheetJobRepository;
import com.evaluator.db.TranscriptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates every shared object once at startup and hands them to the screens.
 *
 * <p>This is "manual dependency injection": no framework, just constructors. Order matters:
 * config, then database, then repositories, then services.
 */
public final class AppContext implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AppContext.class);

    private final AppConfig config;
    private final Database database;
    private final ExamRepository exams;
    private final RubricRepository rubrics;
    private final SheetJobRepository sheetJobs;
    private final TranscriptRepository transcripts;
    private final ResultRepository results;
    private final OverrideRepository overrides;
    private final AiCallLogRepository aiCallLog;
    private final AppStateRepository appState;
    private final AiClient aiClient;

    private AppContext(AppConfig config, Database database) {
        this.config = config;
        this.database = database;
        this.exams = new ExamRepository(database);
        this.rubrics = new RubricRepository(database);
        this.sheetJobs = new SheetJobRepository(database);
        this.transcripts = new TranscriptRepository(database);
        this.results = new ResultRepository(database);
        this.overrides = new OverrideRepository(database);
        this.aiCallLog = new AiCallLogRepository(database);
        this.appState = new AppStateRepository(database);
        this.aiClient = createAiClient(config);
    }

    /** Opens the real file database in {@code data.dir}. */
    public static AppContext create(AppConfig config) {
        AppContext context = new AppContext(config, Database.openFile(config.dataDir()));

        // Crash recovery: sheets that were mid-way when the app closed go back to the queue.
        int requeued = context.sheetJobs.requeueInProgress();
        if (requeued > 0) {
            log.info("Re-queued {} sheet(s) left unfinished by the last session", requeued);
        }
        return context;
    }

    /** Uses a given database (tests use an in-memory one). */
    public static AppContext createWith(AppConfig config, Database database) {
        return new AppContext(config, database);
    }

    private static AiClient createAiClient(AppConfig config) {
        if (!config.mockMode()) {
            // GeminiAiClient is added in Milestone 3. Until then the app always uses mock mode.
            log.warn("ai.mockMode=false, but the Gemini client isn't built yet (Milestone 3). Using mock mode.");
        }
        return new MockAiClient(config.mockFixturesDir(), config.mockDelayMs());
    }

    public AppConfig config()                 { return config; }
    public Database database()                { return database; }
    public ExamRepository exams()             { return exams; }
    public RubricRepository rubrics()         { return rubrics; }
    public SheetJobRepository sheetJobs()     { return sheetJobs; }
    public TranscriptRepository transcripts() { return transcripts; }
    public ResultRepository results()         { return results; }
    public OverrideRepository overrides()     { return overrides; }
    public AiCallLogRepository aiCallLog()    { return aiCallLog; }
    public AppStateRepository appState()      { return appState; }
    public AiClient aiClient()                { return aiClient; }

    /** True if the AI layer returns fixtures instead of calling Gemini. */
    public boolean isMockMode() {
        return "mock".equals(aiClient.modelName());
    }

    @Override
    public void close() {
        database.close();
    }
}
