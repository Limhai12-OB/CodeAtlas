package dev.codeatlas.analysis.internal;

import dev.codeatlas.analysis.api.AnalysisMetrics;
import dev.codeatlas.analysis.api.InventorySummary;
import dev.codeatlas.analysis.api.SnapshotStatus;
import dev.codeatlas.engine.common.AnalysisCancelledException;
import dev.codeatlas.engine.inventory.InventoryLimitExceededException;
import dev.codeatlas.engine.inventory.InventoryScanner;
import dev.codeatlas.engine.inventory.ProjectInventory;
import dev.codeatlas.engine.java.JavaAnalyzer;
import dev.codeatlas.engine.model.CodeGraph;
import dev.codeatlas.graph.api.GraphStore;
import java.util.Comparator;
import java.util.List;
import org.springframework.transaction.support.TransactionTemplate;
import dev.codeatlas.analysis.api.CodeSummary;
import dev.codeatlas.ingestion.api.GitHubRepositoryRef;
import dev.codeatlas.ingestion.api.IngestionException;
import dev.codeatlas.ingestion.api.IngestionService;
import dev.codeatlas.ingestion.api.IngestionService.PreparedSource;
import dev.codeatlas.ingestion.api.SourceSpec;
import dev.codeatlas.ingestion.api.UploadStore;
import dev.codeatlas.ingestion.api.WorkspaceManager;
import dev.codeatlas.projects.api.SourceType;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Executes one claimed job: FETCH → EXTRACT → INVENTORY → PARSE → RESOLVE → FRAMEWORKS → PERSIST.
 * Every outcome ends the snapshot in a terminal state, and the workspace and uploaded archive are
 * always deleted.
 */
@Component
class AnalysisRunner {

    private static final Logger log = LoggerFactory.getLogger(AnalysisRunner.class);

    private final SnapshotStore store;
    private final IngestionService ingestion;
    private final WorkspaceManager workspaces;
    private final UploadStore uploads;
    private final AnalysisProperties properties;
    private final JsonMapper json;
    private final GraphStore graphStore;
    private final TransactionTemplate tx;

    AnalysisRunner(SnapshotStore store, IngestionService ingestion, WorkspaceManager workspaces, UploadStore uploads,
            AnalysisProperties properties, JsonMapper json, GraphStore graphStore, TransactionTemplate tx) {
        this.store = store;
        this.ingestion = ingestion;
        this.workspaces = workspaces;
        this.uploads = uploads;
        this.properties = properties;
        this.json = json;
        this.graphStore = graphStore;
        this.tx = tx;
    }

    void run(ActiveJob job) {
        var context = store.runContext(job.snapshotId()).orElse(null);
        if (context == null) {
            log.info("Snapshot {} disappeared before it ran (project deleted)", job.snapshotId());
            return;
        }
        Path archive = context.sourceType() == SourceType.ZIP ? uploads.locate(context.projectId(), job.snapshotId()) : null;
        Timer timer = new Timer();
        ProgressReporter reporter = new ProgressReporter(store, job.jobId(), timer::enter);
        try {
            Path workspace = workspaces.create(job.jobId());
            PreparedSource source = ingestion.prepare(spec(context, archive), workspace, reporter, job.token());
            if (source.commitSha() != null) {
                store.sourceResolved(job.snapshotId(), source.ref(), source.commitSha());
            }

            reporter.stage("INVENTORY");
            InventoryScanner scanner = new InventoryScanner(properties.inventoryConfig());
            ProjectInventory inventory = scanner.scan(source.root(), reporter, job.token());
            job.token().throwIfCancelled();

            CodeGraph graph = new JavaAnalyzer(JavaAnalyzer.Config.defaults())
                    .analyze(source.root(), inventory, reporter, job.token());
            job.token().throwIfCancelled();
            timer.enter(null);
            CodeSummary code = CodeSummaries.from(graph);

            InventorySummary summary = InventorySummaries.from(inventory, source, context.sourceType(),
                    properties.inventoryConfig().maxSourceFileBytes());
            reporter.stage("PERSIST");
            List<GraphStore.SourceFile> files = storableFiles(inventory);
            // One transaction: the snapshot becomes COMPLETED only together with its stored graph.
            tx.executeWithoutResult(status -> {
                job.token().throwIfCancelled();
                GraphStore.PersistResult persisted = graphStore.persist(job.snapshotId(), source.root(), files, graph);
                AnalysisMetrics metrics = new AnalysisMetrics(timer.ms("FETCH"), timer.ms("EXTRACT"), timer.ms("INVENTORY"),
                        timer.ms("PARSE"), timer.ms("RESOLVE"), timer.ms("FRAMEWORKS"), persisted.elapsedMs(),
                        TimeUnit.NANOSECONDS.toMillis(job.elapsedNanos()), source.archiveEntries(), source.extractedBytes(),
                        persisted.nodes(), persisted.edges(), persisted.files(), persisted.storedBytes());
                store.complete(job.snapshotId(), job.jobId(), json.writeValueAsString(summary),
                        json.writeValueAsString(code), json.writeValueAsString(metrics));
            });
            log.info("Analysis {} completed: {} files, {} nodes, {} edges, calls {}% classified", job.snapshotId(),
                    summary.totals().files(), graph.nodes().size(), graph.edges().size(), code.calls().classifiedPercent());
        } catch (AnalysisCancelledException e) {
            endCancelled(job);
        } catch (java.io.IOException e) {
            log.warn("Analysis {} could not read sources", job.snapshotId(), e);
            store.finish(job.snapshotId(), job.jobId(), SnapshotStatus.FAILED, "Could not read the repository files");
        } catch (IngestionException | InventoryLimitExceededException e) {
            log.info("Analysis {} failed: {}", job.snapshotId(), e.getMessage());
            store.finish(job.snapshotId(), job.jobId(), SnapshotStatus.FAILED, e.getMessage());
        } catch (RuntimeException | Error e) {
            if (job.cancelReason() != null) {
                // e.g. an I/O error caused by interrupting a download during cancellation
                endCancelled(job);
            } else {
                log.error("Analysis {} failed unexpectedly (job {})", job.snapshotId(), job.jobId(), e);
                store.finish(job.snapshotId(), job.jobId(), SnapshotStatus.FAILED,
                        "Analysis failed due to an internal error (reference " + job.jobId() + ")");
            }
            if (e instanceof Error error) {
                throw error;
            }
        } finally {
            workspaces.delete(job.jobId());
            if (archive != null) {
                uploads.delete(archive);
            }
        }
    }

    /** Text files worth keeping for previews and evidence: Java first, then other non-binary files by path. */
    static List<GraphStore.SourceFile> storableFiles(ProjectInventory inventory) {
        return inventory.files().stream()
                .filter(f -> f.kind() != ProjectInventory.FileKind.BINARY)
                .sorted(Comparator.comparing((ProjectInventory.InventoryFile f) -> !f.language().equals("Java"))
                        .thenComparing(ProjectInventory.InventoryFile::path))
                .map(f -> new GraphStore.SourceFile(f.path(), f.language(), f.sizeBytes()))
                .toList();
    }

    private void endCancelled(ActiveJob job) {
        ActiveJob.CancelReason reason = job.cancelReason();
        switch (reason == null ? ActiveJob.CancelReason.USER : reason) {
            case TIMEOUT -> store.finish(job.snapshotId(), job.jobId(), SnapshotStatus.FAILED,
                    "Analysis exceeded the time limit of " + properties.worker().jobTimeout().toMinutes() + " minutes");
            case SHUTDOWN -> store.finish(job.snapshotId(), job.jobId(), SnapshotStatus.FAILED,
                    "Analysis was interrupted by a server restart. Start it again.");
            case USER, PROJECT_DELETED -> store.finish(job.snapshotId(), job.jobId(), SnapshotStatus.CANCELLED, null);
        }
    }

    private static SourceSpec spec(SnapshotStore.RunContext context, Path archive) {
        return switch (context.sourceType()) {
            case GITHUB -> new SourceSpec.GitHub(GitHubRepositoryRef.parse(context.repositoryUrl()), context.ref());
            case ZIP -> new SourceSpec.Archive(archive);
            case LOCAL -> new SourceSpec.Local(context.localPath());
        };
    }

    /** Wall-clock time per stage. */
    private static final class Timer {
        private final Map<Stage, Long> totals = new EnumMap<>(Stage.class);
        private Stage current;
        private long since;

        enum Stage { FETCH, EXTRACT, INVENTORY, PARSE, RESOLVE, FRAMEWORKS, PERSIST }

        void enter(String stage) {
            long now = System.nanoTime();
            if (current != null) {
                totals.merge(current, now - since, Long::sum);
            }
            current = stage == null ? null : Stage.valueOf(stage);
            since = now;
        }

        long ms(String stage) {
            return TimeUnit.NANOSECONDS.toMillis(totals.getOrDefault(Stage.valueOf(stage), 0L));
        }
    }
}
