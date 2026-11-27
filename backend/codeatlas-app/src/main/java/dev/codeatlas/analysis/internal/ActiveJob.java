package dev.codeatlas.analysis.internal;

import dev.codeatlas.engine.common.CancellationToken;
import java.util.UUID;

/** A job running in this process. Its {@link #token()} is what the engine and ingestion poll. */
final class ActiveJob {

    enum CancelReason { USER, TIMEOUT, SHUTDOWN, PROJECT_DELETED }

    private final UUID jobId;
    private final UUID snapshotId;
    private final UUID projectId;
    private final long startedNanos = System.nanoTime();
    private volatile CancelReason cancelReason;

    ActiveJob(UUID jobId, UUID snapshotId, UUID projectId) {
        this.jobId = jobId;
        this.snapshotId = snapshotId;
        this.projectId = projectId;
    }

    UUID jobId() {
        return jobId;
    }

    UUID snapshotId() {
        return snapshotId;
    }

    UUID projectId() {
        return projectId;
    }

    long elapsedNanos() {
        return System.nanoTime() - startedNanos;
    }

    /** First reason wins: a user cancel is not overwritten by a later timeout, and vice versa. */
    synchronized void cancel(CancelReason reason) {
        if (cancelReason == null) {
            cancelReason = reason;
        }
    }

    CancelReason cancelReason() {
        return cancelReason;
    }

    CancellationToken token() {
        return () -> cancelReason != null;
    }
}
