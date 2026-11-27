package dev.codeatlas.analysis.internal;

import dev.codeatlas.ingestion.api.WorkspaceManager;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Drains the job queue (worker role). Runs up to {@code concurrency} analyses on dedicated threads,
 * heartbeats them, relays cancellation requests and enforces the per-job time limit. Jobs left
 * RUNNING by a crashed process are failed once their heartbeat goes stale.
 */
@Component
class AnalysisWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(AnalysisWorker.class);

    private final SnapshotStore store;
    private final AnalysisRunner runner;
    private final WorkspaceManager workspaces;
    private final AnalysisProperties.Worker config;
    private final TaskScheduler scheduler;
    private final String workerId;
    private final Map<UUID, ActiveJob> active = new ConcurrentHashMap<>();
    private final List<ScheduledFuture<?>> tasks = new ArrayList<>();
    private ExecutorService executor;
    private volatile boolean running;

    AnalysisWorker(SnapshotStore store, AnalysisRunner runner, WorkspaceManager workspaces,
            AnalysisProperties properties, TaskScheduler scheduler) {
        this.store = store;
        this.runner = runner;
        this.workspaces = workspaces;
        this.config = properties.worker();
        this.scheduler = scheduler;
        this.workerId = hostName() + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @Override
    public synchronized void start() {
        if (!config.enabled() || running) {
            log.info("Analysis worker disabled in this process");
            return;
        }
        executor = Executors.newFixedThreadPool(config.concurrency(), threadFactory());
        running = true;
        recover();
        tasks.add(scheduler.scheduleWithFixedDelay(this::poll, config.pollInterval()));
        tasks.add(scheduler.scheduleWithFixedDelay(this::heartbeat, config.heartbeatInterval()));
        tasks.add(scheduler.scheduleWithFixedDelay(this::recover, config.staleAfter()));
        log.info("Analysis worker {} started (concurrency {})", workerId, config.concurrency());
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        tasks.forEach(t -> t.cancel(false));
        tasks.clear();
        active.values().forEach(job -> job.cancel(ActiveJob.CancelReason.SHUTDOWN));
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Stop before the web server and datasource shut down, so jobs can record their final state. */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE - 1000;
    }

    // ------------------------------------------------------------------ in-process cancellation

    void cancelLocal(UUID snapshotId, ActiveJob.CancelReason reason) {
        active.values().stream().filter(j -> j.snapshotId().equals(snapshotId)).forEach(j -> j.cancel(reason));
    }

    void cancelProject(UUID projectId) {
        active.values().stream().filter(j -> j.projectId().equals(projectId))
                .forEach(j -> j.cancel(ActiveJob.CancelReason.PROJECT_DELETED));
    }

    // ------------------------------------------------------------------ scheduled tasks

    void poll() {
        if (!running) {
            return;
        }
        try {
            while (running && active.size() < config.concurrency()) {
                Optional<SnapshotStore.ClaimedJob> claimed = store.claimNext(workerId);
                if (claimed.isEmpty()) {
                    return;
                }
                SnapshotStore.ClaimedJob c = claimed.get();
                ActiveJob job = new ActiveJob(c.jobId(), c.snapshotId(), c.projectId());
                active.put(c.jobId(), job);
                log.info("Worker {} claimed job {} (snapshot {})", workerId, c.jobId(), c.snapshotId());
                executor.execute(() -> {
                    try {
                        runner.run(job);
                    } finally {
                        active.remove(c.jobId());
                    }
                });
            }
        } catch (RuntimeException e) {
            log.warn("Polling the analysis queue failed: {}", e.getMessage());
        }
    }

    void heartbeat() {
        if (active.isEmpty()) {
            return;
        }
        try {
            Set<UUID> ids = Set.copyOf(active.keySet());
            store.heartbeat(ids);
            for (UUID id : store.cancelRequested(ids)) {
                ActiveJob job = active.get(id);
                if (job != null) {
                    job.cancel(ActiveJob.CancelReason.USER);
                }
            }
            long limit = config.jobTimeout().toNanos();
            active.values().stream().filter(j -> j.elapsedNanos() > limit)
                    .forEach(j -> j.cancel(ActiveJob.CancelReason.TIMEOUT));
        } catch (RuntimeException e) {
            log.warn("Analysis heartbeat failed: {}", e.getMessage());
        }
    }

    /** Fails jobs abandoned by dead workers and removes their leftover workspaces. */
    void recover() {
        try {
            int failed = store.failStale(config.staleAfter());
            if (failed > 0) {
                log.warn("Failed {} analysis job(s) whose worker stopped heartbeating", failed);
            }
            int swept = workspaces.sweep(store.runningJobIds());
            if (swept > 0) {
                log.info("Removed {} orphaned workspace(s)", swept);
            }
        } catch (RuntimeException e) {
            log.warn("Analysis recovery failed: {}", e.getMessage());
        }
    }

    private static ThreadFactory threadFactory() {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, "analysis-worker-" + n.incrementAndGet());
            t.setDaemon(false);
            return t;
        };
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "worker";
        }
    }
}
