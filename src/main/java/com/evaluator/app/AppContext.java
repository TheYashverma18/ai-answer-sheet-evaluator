package com.evaluator.app;

import com.evaluator.ai.AiCallExecutor;
import com.evaluator.ai.AiClient;
import com.evaluator.ai.GeminiAiClient;
import com.evaluator.ai.MockAiClient;
import com.evaluator.ai.PromptLoader;
import com.evaluator.ai.RateLimiter;
import com.evaluator.ai.Sleeper;
import com.evaluator.analytics.AnalyticsService;
import com.evaluator.batch.BatchManager;
import com.evaluator.batch.FileIntake;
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
import com.evaluator.excel.ExcelExporter;
import com.evaluator.grading.BlockGrouper;
import com.evaluator.grading.EvidenceVerifier;
import com.evaluator.grading.GradingService;
import com.evaluator.grading.RegradeService;
import com.evaluator.grading.ResultBuilder;
import com.evaluator.grading.RubricService;
import com.evaluator.grading.SheetPipeline;
import com.evaluator.grading.TranscriptionService;
import com.evaluator.pdf.ImageQualityChecker;
import com.evaluator.pdf.PageImageStore;
import com.evaluator.pdf.PdfRenderer;
import com.evaluator.review.PdfExportService;
import com.evaluator.review.ReviewService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;

/**
 * Creates every shared object once at startup and hands them to the screens.
 *
 * <p>This is "manual dependency injection": no framework, just constructors. Order matters:
 * config, then database, then repositories, then AI, then services.
 */
public final class AppContext implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AppContext.class);

    private final AppConfig config;
    private final Database database;

    // repositories
    private final ExamRepository exams;
    private final RubricRepository rubrics;
    private final SheetJobRepository sheetJobs;
    private final TranscriptRepository transcripts;
    private final ResultRepository results;
    private final OverrideRepository overrides;
    private final AiCallLogRepository aiCallLog;
    private final AppStateRepository appState;

    // AI + PDF
    private final AiClient aiClient;
    private final AiCallExecutor aiExecutor;
    private final PdfRenderer renderer;
    private final PageImageStore pageImages;

    // services
    private final RubricService rubricService;
    private final GradingService gradingService;
    private final SheetPipeline pipeline;
    private final RegradeService regradeService;
    private final ReviewService reviewService;
    private final PdfExportService pdfExportService;
    private final FileIntake fileIntake;
    private final BatchManager batchManager;
    private final AnalyticsService analyticsService;
    private final ExcelExporter excelExporter;

    /** Set by the main window once it exists; screens use it to move between each other. */
    private Navigator navigator;

    private AppContext(AppConfig config, Database database, AiClient aiOverride) {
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

        this.aiClient = aiOverride != null ? aiOverride : createAiClient(config);
        boolean mock = "mock".equals(aiClient.modelName());
        // Mock calls cost nothing, so they aren't rate-limited (keeps demos fast).
        RateLimiter limiter = new RateLimiter(mock ? 100_000 : config.requestsPerMinute());
        this.aiExecutor = new AiCallExecutor(aiCallLog, limiter,
                config.getInt("gemini.maxOutputTokens"), config.getInt("gemini.retryMaxOutputTokens"),
                config.getInt("ai.backoff.initialSeconds") * 1000L, config.getInt("ai.backoff.maxRetries"),
                Sleeper.SYSTEM, Clock.systemUTC());
        this.renderer = new PdfRenderer(config.renderDpi(), config.renderMaxLongEdge());
        this.pageImages = new PageImageStore(config.dataDir());

        double legibility = config.getDouble("quality.legibilityThreshold");
        this.rubricService = new RubricService(aiClient, aiExecutor, rubrics, exams, renderer, appState, config.dataDir());
        TranscriptionService transcription = new TranscriptionService(aiClient, aiExecutor, renderer, pageImages,
                new ImageQualityChecker(ImageQualityChecker.Thresholds.from(config)), transcripts,
                config.wholeSheetMode(), legibility);
        ResultBuilder builder = new ResultBuilder(new EvidenceVerifier(config.getDouble("grading.evidenceSimilarity")),
                config.getDouble("grading.confidenceThreshold"));
        this.gradingService = new GradingService(aiClient, aiExecutor, pageImages, transcripts, results, sheetJobs,
                new BlockGrouper(), builder, legibility);
        this.pipeline = new SheetPipeline(transcription, gradingService, sheetJobs, exams, rubrics);
        this.regradeService = new RegradeService(gradingService, sheetJobs, exams, rubrics, transcripts, results);
        this.reviewService = new ReviewService(sheetJobs, exams, rubrics, results, overrides, transcripts, gradingService);
        this.pdfExportService = new PdfExportService(reviewService, pageImages, renderer);
        this.fileIntake = new FileIntake(sheetJobs, config.dataDir(), config.batchMaxSize());
        this.analyticsService = new AnalyticsService(sheetJobs, rubrics, results);
        this.excelExporter = new ExcelExporter(exams, rubrics, sheetJobs, results);
        this.batchManager = new BatchManager(sheetJobs, pipeline, appState, config.batchWorkers(), Clock.systemUTC());
    }

    /** Opens the real file database in {@code data.dir}. */
    public static AppContext create(AppConfig config) {
        AppContext context = new AppContext(config, Database.openFile(config.dataDir()), null);

        // Crash recovery: sheets that were mid-way when the app closed go back to the queue.
        int requeued = context.sheetJobs.requeueInProgress();
        if (requeued > 0) {
            log.info("Re-queued {} sheet(s) left unfinished by the last session", requeued);
        }
        // Continue a batch that was running (or waiting for the quota reset) when the app closed.
        context.batchManager.restoreAfterRestart();
        return context;
    }

    /** Uses a given database (tests use an in-memory one). */
    public static AppContext createWith(AppConfig config, Database database) {
        return new AppContext(config, database, null);
    }

    /** Uses a given database and AI (tests use a counting fake AI). */
    public static AppContext createWith(AppConfig config, Database database, AiClient ai) {
        return new AppContext(config, database, ai);
    }

    /**
     * Live Gemini when the API key is set. Without a key the app still opens, but AI actions
     * stop with a clear message. (ai.mockMode=true is a hidden developer/testing option that
     * returns saved demo fixtures; it is not offered in the app.)
     */
    private static AiClient createAiClient(AppConfig config) {
        if (config.mockMode()) {
            log.warn("ai.mockMode=true: using saved demo answers (developer option)");
            return new MockAiClient(config.mockFixturesDir(), config.mockDelayMs());
        }
        if (config.geminiApiKey() == null) {
            log.warn("GEMINI_API_KEY is not set: AI actions are disabled until it is");
            return new com.evaluator.ai.MissingKeyAiClient();
        }
        log.info("AI: Gemini model {}", config.geminiModel());
        return new GeminiAiClient(config, new PromptLoader());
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
    public AiCallExecutor aiExecutor()        { return aiExecutor; }
    public PdfRenderer renderer()             { return renderer; }
    public PageImageStore pageImages()        { return pageImages; }
    public RubricService rubricService()      { return rubricService; }
    public GradingService gradingService()    { return gradingService; }
    public SheetPipeline pipeline()           { return pipeline; }
    public RegradeService regradeService()    { return regradeService; }
    public ReviewService reviewService()      { return reviewService; }
    public PdfExportService pdfExportService() { return pdfExportService; }
    public FileIntake fileIntake()            { return fileIntake; }
    public BatchManager batchManager()        { return batchManager; }
    public AnalyticsService analyticsService() { return analyticsService; }
    public ExcelExporter excelExporter()      { return excelExporter; }
    public Navigator navigator()              { return navigator; }

    void setNavigator(Navigator navigator) {
        this.navigator = navigator;
    }

    /** True when no API key is set (AI actions are disabled). */
    public boolean isMissingKey() {
        return "no-key".equals(aiClient.modelName());
    }

    /** True if the AI layer returns fixtures instead of calling Gemini (developer option only). */
    public boolean isMockMode() {
        return "mock".equals(aiClient.modelName());
    }

    @Override
    public void close() {
        batchManager.close();   // stop workers first; unfinished sheets are re-queued on the next start
        database.close();
    }
}
