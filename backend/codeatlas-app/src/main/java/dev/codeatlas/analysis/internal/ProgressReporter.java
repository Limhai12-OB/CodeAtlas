package dev.codeatlas.analysis.internal;

import dev.codeatlas.analysis.api.Progress;
import dev.codeatlas.engine.common.AnalysisListener;
import dev.codeatlas.ingestion.api.IngestionService;

/**
 * Bridges engine/ingestion progress callbacks to the job row. Writes are throttled (stage changes are
 * always written immediately) so a fast file walk doesn't hammer the database.
 */
final class ProgressReporter implements IngestionService.Listener, AnalysisListener {

    private static final long MIN_INTERVAL_NANOS = 400_000_000L;

    private final SnapshotStore store;
    private final java.util.UUID jobId;
    private final java.util.function.Consumer<String> onStage;
    private volatile String stage;
    private long lastWrite;

    ProgressReporter(SnapshotStore store, java.util.UUID jobId, java.util.function.Consumer<String> onStage) {
        this.store = store;
        this.jobId = jobId;
        this.onStage = onStage;
    }

    @Override
    public synchronized void stage(String newStage) {
        onStage.accept(newStage);
        stage = newStage;
        write(new Progress(newStage, 0, -1, null));
    }

    @Override
    public synchronized void onProgress(long done, long total, String message) {
        long now = System.nanoTime();
        boolean finished = total >= 0 && done >= total;
        if (finished || now - lastWrite >= MIN_INTERVAL_NANOS) {
            write(new Progress(stage, done, total, message));
        }
    }

    String currentStage() {
        return stage;
    }

    private void write(Progress p) {
        lastWrite = System.nanoTime();
        store.progress(jobId, p);
    }
}
