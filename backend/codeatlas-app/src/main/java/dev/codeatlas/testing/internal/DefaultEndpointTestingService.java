package dev.codeatlas.testing.internal;

import dev.codeatlas.analysis.api.AnalysisService;
import dev.codeatlas.analysis.api.SnapshotStatus;
import dev.codeatlas.analysis.api.SnapshotView;
import dev.codeatlas.graph.api.ArchitectureService;
import dev.codeatlas.graph.api.ArchitectureViews.EndpointView;
import dev.codeatlas.projects.api.ProjectDeletedEvent;
import dev.codeatlas.shared.error.ApiException;
import dev.codeatlas.testing.api.EndpointTestingService;
import dev.codeatlas.testing.api.TestingViews.AuthHeader;
import dev.codeatlas.testing.api.TestingViews.RunStatus;
import dev.codeatlas.testing.api.TestingViews.StartTestRun;
import dev.codeatlas.testing.api.TestingViews.TestRunDetail;
import dev.codeatlas.testing.api.TestingViews.TestRunView;
import dev.codeatlas.testing.api.TestingViews.TestTargets;
import dev.codeatlas.testing.internal.TestRunner.ActiveRun;
import dev.codeatlas.testing.internal.TestRunner.CancelReason;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;

/**
 * Starts, lists and cancels endpoint-test runs. Runs execute in this process, so the optional auth header never
 * leaves memory; heartbeats let another process fail a run whose process died.
 */
@Service
class DefaultEndpointTestingService implements EndpointTestingService, SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(DefaultEndpointTestingService.class);

    static final Duration HEARTBEAT = Duration.ofSeconds(15);
    static final Duration STALE_AFTER = Duration.ofMinutes(2);
    static final int LIST_LIMIT = 20;

    private final AnalysisService analyses;
    private final ArchitectureService architecture;
    private final TestRunStore store;
    private final TestRunner runner;
    private final TestingProperties config;
    private final Targets targets;
    private final TaskScheduler scheduler;
    private final Map<UUID, ActiveRun> active = new ConcurrentHashMap<>();
    private final List<ScheduledFuture<?>> tasks = new ArrayList<>();
    private volatile ExecutorService executor;
    private volatile boolean running;

    DefaultEndpointTestingService(AnalysisService analyses, ArchitectureService architecture, TestRunStore store,
            TestRunner runner, TestingProperties config, TaskScheduler scheduler) {
        this.analyses = analyses;
        this.architecture = architecture;
        this.store = store;
        this.runner = runner;
        this.config = config;
        this.targets = new Targets(config.targets()); // fails startup on an invalid entry
        this.scheduler = scheduler;
    }

    @Override
    public TestTargets targets() {
        return new TestTargets(targets.enabled(), targets.labels());
    }

    @Override
    public TestRunView start(UUID ownerId, UUID snapshotId, StartTestRun request) {
        SnapshotView snapshot = analyses.requireOwned(ownerId, snapshotId); // 404 before anything else
        if (!targets.enabled()) {
            throw ApiException.badRequest("testing-disabled",
                    "Endpoint tests are not enabled on this server (CODEATLAS_TESTING_TARGETS is empty).");
        }
        if (request == null) {
            throw ApiException.badRequest("invalid-request", "A target is required.");
        }
        Targets.Target target = targets.find(request.target()).orElseThrow(() -> ApiException.badRequest(
                "unknown-target", "The target must be one of the URLs this server allows."));
        AuthHeader auth = validate(request.authHeader());
        if (snapshot.status() != SnapshotStatus.COMPLETED) {
            throw new ApiException(HttpStatus.CONFLICT, "snapshot-not-completed", "The analysis has not completed.");
        }
        if (!running) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "testing-unavailable", "The server is shutting down.");
        }
        if (active.size() >= config.maxActiveRuns()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too-many-runs",
                    "Too many endpoint tests are running on this server. Try again shortly.");
        }

        List<EndpointView> endpoints = TestRunner.order(architecture.endpoints(snapshotId));
        UUID runId = UUID.randomUUID();
        try {
            store.insertRun(runId, snapshot.projectId(), snapshotId, target.label(), request.writes(), auth != null,
                    endpoints.size());
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "test-running", "An endpoint test of this project is already running.");
        }
        ActiveRun run = new ActiveRun(runId, snapshot.projectId(), snapshotId, target, request.writes(), auth);
        active.put(runId, run);
        log.info("Endpoint test run {} started: snapshot {}, {} endpoints, target {}, writes {}, auth header {}",
                runId, snapshotId, endpoints.size(), target.label(), request.writes(), auth != null);
        try {
            executor.execute(() -> {
                try {
                    runner.run(run, endpoints);
                } finally {
                    active.remove(runId);
                }
            });
        } catch (RuntimeException e) {
            active.remove(runId);
            store.finish(runId, RunStatus.FAILED, "The test could not be started.");
            throw e;
        }
        return store.run(snapshotId, runId).orElseThrow();
    }

    /** The header is checked here and then only passed along in memory; error messages never contain its value. */
    static AuthHeader validate(AuthHeader header) {
        if (header == null || ((header.name() == null || header.name().isBlank())
                && (header.value() == null || header.value().isEmpty()))) {
            return null;
        }
        String name = header.name() == null ? "" : header.name().strip();
        if (!Headers.isAllowedName(name)) {
            throw ApiException.badRequest("invalid-auth-header", "The header name is not allowed.");
        }
        if (!Headers.isAllowedValue(header.value())) {
            throw ApiException.badRequest("invalid-auth-header",
                    "The header value must be 1 to " + Headers.MAX_VALUE + " characters without line breaks.");
        }
        return new AuthHeader(name, header.value());
    }

    @Override
    public List<TestRunView> list(UUID ownerId, UUID snapshotId) {
        analyses.requireOwned(ownerId, snapshotId);
        return store.runs(snapshotId, LIST_LIMIT);
    }

    @Override
    public TestRunDetail get(UUID ownerId, UUID snapshotId, UUID runId) {
        analyses.requireOwned(ownerId, snapshotId);
        TestRunView run = store.run(snapshotId, runId).orElseThrow(() -> ApiException.notFound("Test run"));
        return new TestRunDetail(run, store.results(runId));
    }

    @Override
    public TestRunView cancel(UUID ownerId, UUID snapshotId, UUID runId) {
        analyses.requireOwned(ownerId, snapshotId);
        store.run(snapshotId, runId).orElseThrow(() -> ApiException.notFound("Test run"));
        store.requestCancel(runId); // reaches the run's process through its heartbeat if it is not this one
        ActiveRun local = active.get(runId);
        if (local != null) {
            local.cancel(CancelReason.USER);
        }
        return store.run(snapshotId, runId).orElseThrow();
    }

    @EventListener
    void onProjectDeleted(ProjectDeletedEvent event) {
        active.values().stream().filter(r -> r.projectId.equals(event.projectId()))
                .forEach(r -> r.cancel(CancelReason.PROJECT_DELETED));
    }

    // ================================================================== lifecycle

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        executor = Executors.newVirtualThreadPerTaskExecutor(); // a new one on every start: stop() shuts it down
        running = true;
        recover();
        tasks.add(scheduler.scheduleWithFixedDelay(this::heartbeat, HEARTBEAT));
        tasks.add(scheduler.scheduleWithFixedDelay(this::recover, STALE_AFTER));
        if (targets.enabled()) {
            log.info("Endpoint tests enabled for {}", targets.labels());
        }
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        tasks.forEach(t -> t.cancel(false));
        tasks.clear();
        active.values().forEach(r -> r.cancel(CancelReason.SHUTDOWN));
        executor.shutdown();
        try {
            if (!executor.awaitTermination(config.requestTimeout().toSeconds() + 5, TimeUnit.SECONDS)) {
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

    /** Stop before the web server and datasource, so runs can record that they were interrupted. */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE - 1000;
    }

    void heartbeat() {
        if (active.isEmpty()) {
            return;
        }
        try {
            Set<UUID> ids = Set.copyOf(active.keySet());
            store.heartbeat(ids);
            for (UUID id : store.cancelRequested(ids)) {
                ActiveRun run = active.get(id);
                if (run != null) {
                    run.cancel(CancelReason.USER);
                }
            }
        } catch (RuntimeException e) {
            log.warn("Endpoint test heartbeat failed: {}", e.getMessage());
        }
    }

    void recover() {
        try {
            int failed = store.failStale(STALE_AFTER);
            if (failed > 0) {
                log.warn("Failed {} endpoint test run(s) whose process stopped heartbeating", failed);
            }
        } catch (RuntimeException e) {
            log.warn("Endpoint test recovery failed: {}", e.getMessage());
        }
    }
}
