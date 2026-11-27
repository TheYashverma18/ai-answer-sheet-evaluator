package com.evaluator.batch;

import com.evaluator.ai.QuotaExhaustedException;
import com.evaluator.db.AppStateRepository;
import com.evaluator.db.SheetJobRepository;
import com.evaluator.grading.SheetPipeline;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Runs an exam's queue in the background so the teacher can start 100 sheets and walk away.
 *
 * <pre>
 *   start() ─► N worker threads ─► each: claimNext() → SheetPipeline.process() → repeat
 *                                         (until the queue is empty or the batch is paused)
 *   daily quota used up ─► QUOTA_PAUSED, resume scheduled for the reset time
 * </pre>
 *
 * The queue itself lives in the database, so closing the app loses nothing: on the next start
 * {@link #restoreAfterRestart()} continues a batch that was running (or quota-paused).
 */
public class BatchManager implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(BatchManager.class);
    private static final String KEY_EXAM = "batch.examId";
    private static final String KEY_PAUSED_UNTIL = "batch.pausedUntil";

    /** What the batch is doing. */
    public enum State { IDLE, RUNNING, PAUSING, PAUSED, QUOTA_PAUSED }

    /** A snapshot for the Batch screen. */
    public record Progress(State state, Long examId, int total, int done, int queued, int working, int failed,
                           Instant resumeAt, Duration eta) {
    }

    private final SheetJobRepository jobs;
    private final SheetPipeline pipeline;
    private final AppStateRepository appState;
    private final int workers;
    private final Clock clock;
    private final ScheduledExecutorService scheduler;
    private final AtomicInteger activeWorkers = new AtomicInteger();
    private final List<Runnable> changeListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<Long>> finishListeners = new CopyOnWriteArrayList<>();

    private volatile State state = State.IDLE;
    private volatile Long examId;
    private volatile Instant resumeAt;
    private ScheduledFuture<?> resumeTask;
    // For the time-left estimate: when this run started and how many sheets it has finished.
    private volatile Instant runStart;
    private final AtomicInteger finishedThisRun = new AtomicInteger();

    public BatchManager(SheetJobRepository jobs, SheetPipeline pipeline, AppStateRepository appState,
                        int workers, Clock clock) {
        this.jobs = jobs;
        this.pipeline = pipeline;
        this.appState = appState;
        this.workers = Math.max(1, workers);
        this.clock = clock;
        // One thread per worker plus one for the scheduled quota resume.
        this.scheduler = Executors.newScheduledThreadPool(this.workers + 1, r -> {
            Thread t = new Thread(r, "batch-worker");
            t.setDaemon(true);
            return t;
        });
    }

    public void addChangeListener(Runnable listener) {
        changeListeners.add(listener);
    }

    /** Called (on a worker thread) when the queue is empty: argument = exam id. */
    public void addFinishListener(Consumer<Long> listener) {
        finishListeners.add(listener);
    }

    public State state() {
        return state;
    }

    // ---- controls ------------------------------------------------------------------------------

    /** Starts (or continues) processing the queued sheets of an exam. */
    public synchronized void start(long examId) {
        if (state == State.RUNNING || state == State.PAUSING) {
            return;
        }
        cancelResumeTask();
        this.examId = examId;
        this.state = State.RUNNING;
        this.resumeAt = null;
        this.runStart = clock.instant();
        this.finishedThisRun.set(0);
        appState.put(KEY_EXAM, String.valueOf(examId));
        appState.remove(KEY_PAUSED_UNTIL);
        for (int i = 0; i < workers; i++) {
            activeWorkers.incrementAndGet();
            scheduler.submit(this::workerLoop);
        }
        log.info("Batch started for exam {} with {} worker(s)", examId, workers);
        fireChange();
    }

    /** Stops taking new sheets; sheets being processed right now finish their current work. */
    public synchronized void pause() {
        if (state == State.RUNNING) {
            state = activeWorkers.get() > 0 ? State.PAUSING : State.PAUSED;
            fireChange();
        }
    }

    public synchronized void resume() {
        if (examId != null && (state == State.PAUSED || state == State.QUOTA_PAUSED || state == State.PAUSING)) {
            state = State.IDLE;   // let start() run again
            start(examId);
        }
    }

    /** Stops the batch and marks the sheets still waiting as CANCELLED (they can be retried later). */
    public synchronized void cancel() {
        if (examId == null) {
            return;
        }
        state = State.IDLE;
        cancelResumeTask();
        for (SheetJob j : jobs.findByExam(examId)) {
            if (j.status() == SheetStatus.QUEUED) {
                jobs.updateStatus(j.id(), SheetStatus.CANCELLED);
            }
        }
        appState.remove(KEY_EXAM);
        appState.remove(KEY_PAUSED_UNTIL);
        fireChange();
    }

    /** Puts a failed or cancelled sheet back in the queue (it continues from its last saved step). */
    public void retry(long sheetId) {
        jobs.retry(sheetId);
        fireChange();
    }

    public void retryAllFailed(long examId) {
        for (SheetJob j : jobs.findByExam(examId)) {
            if (j.status() == SheetStatus.FAILED || j.status() == SheetStatus.CANCELLED
                    || j.status() == SheetStatus.BAD_SCAN) {
                jobs.retry(j.id());
            }
        }
        fireChange();
    }

    /**
     * After the app restarts: continue a batch that was running, or wait for the quota reset if
     * it was paused for the daily limit. (Unfinished sheets were already re-queued at startup.)
     */
    public synchronized void restoreAfterRestart() {
        Optional<Long> exam = appState.get(KEY_EXAM).map(Long::valueOf);
        if (exam.isEmpty()) {
            return;
        }
        Optional<Instant> pausedUntil = appState.get(KEY_PAUSED_UNTIL).map(Instant::parse);
        if (pausedUntil.isPresent() && pausedUntil.get().isAfter(clock.instant())) {
            examId = exam.get();
            quotaPause(pausedUntil.get());
        } else {
            log.info("Continuing the batch for exam {} after restart", exam.get());
            start(exam.get());
        }
    }

    // ---- the worker ----------------------------------------------------------------------------

    private void workerLoop() {
        try {
            while (state == State.RUNNING) {
                Optional<SheetJob> next = jobs.claimNext(examId);
                if (next.isEmpty()) {
                    break;
                }
                fireChange();
                try {
                    pipeline.process(next.get().id());
                    finishedThisRun.incrementAndGet();
                } catch (QuotaExhaustedException e) {
                    quotaPause(e.resetAt());   // the sheet is already back in the queue
                } catch (Throwable t) {
                    // The pipeline handles normal errors itself; this is a last safety net.
                    log.error("Unexpected error in batch worker for sheet {}", next.get().id(), t);
                    jobs.markFailed(next.get().id(), "Unexpected error: " + t.getClass().getSimpleName());
                }
                fireChange();
            }
        } finally {
            if (activeWorkers.decrementAndGet() == 0) {
                lastWorkerStopped();
            }
        }
    }

    private synchronized void lastWorkerStopped() {
        if (state == State.PAUSING) {
            state = State.PAUSED;
        } else if (state == State.RUNNING) {
            // Nothing left to claim: the batch is finished.
            state = State.IDLE;
            appState.remove(KEY_EXAM);
            Long finishedExam = examId;
            log.info("Batch finished for exam {}", finishedExam);
            finishListeners.forEach(l -> l.accept(finishedExam));
        }
        fireChange();
    }

    /** Daily quota used up: stop until the reset, then resume by ourselves. Never fails sheets. */
    private synchronized void quotaPause(Instant reset) {
        if (state == State.QUOTA_PAUSED && resumeAt != null && !reset.isAfter(resumeAt)) {
            return;   // another worker already did this
        }
        state = State.QUOTA_PAUSED;
        resumeAt = reset;
        appState.put(KEY_EXAM, String.valueOf(examId));
        appState.put(KEY_PAUSED_UNTIL, reset.toString());
        cancelResumeTask();
        long delay = Math.max(0, Duration.between(clock.instant(), reset).toMillis());
        resumeTask = scheduler.schedule(this::resume, delay, TimeUnit.MILLISECONDS);
        log.info("Daily quota used up; batch paused until {}", reset);
        fireChange();
    }

    private void cancelResumeTask() {
        if (resumeTask != null) {
            resumeTask.cancel(false);
            resumeTask = null;
        }
    }

    // ---- progress --------------------------------------------------------------------------------

    /** Counts for the exam shown on the Batch screen (or the running one if examId is null). */
    public Progress progress(Long forExam) {
        Long exam = forExam != null ? forExam : examId;
        if (exam == null) {
            return new Progress(state, null, 0, 0, 0, 0, 0, resumeAt, null);
        }
        Map<SheetStatus, Integer> c = jobs.countByStatus(exam);
        int queued = c.getOrDefault(SheetStatus.QUEUED, 0);
        int working = c.getOrDefault(SheetStatus.TRANSCRIBING, 0) + c.getOrDefault(SheetStatus.GRADING, 0);
        int failed = c.getOrDefault(SheetStatus.FAILED, 0) + c.getOrDefault(SheetStatus.BAD_SCAN, 0)
                + c.getOrDefault(SheetStatus.WRONG_FILE, 0);
        int total = c.values().stream().mapToInt(Integer::intValue).sum() - c.getOrDefault(SheetStatus.CANCELLED, 0);
        int done = total - queued - working;
        State shown = exam.equals(examId) ? state : State.IDLE;
        return new Progress(shown, exam, total, done, queued, working, failed,
                exam.equals(examId) ? resumeAt : null, eta(queued + working));
    }

    /** Time left = remaining sheets × average time per sheet so far in this run. */
    private Duration eta(int remaining) {
        int finished = finishedThisRun.get();
        if (state != State.RUNNING || runStart == null || finished == 0 || remaining == 0) {
            return null;
        }
        long perSheetMs = Duration.between(runStart, clock.instant()).toMillis() / finished;
        return Duration.ofMillis(perSheetMs * remaining);
    }

    private void fireChange() {
        changeListeners.forEach(Runnable::run);
    }

    @Override
    public void close() {
        state = State.IDLE;
        scheduler.shutdownNow();
    }
}
