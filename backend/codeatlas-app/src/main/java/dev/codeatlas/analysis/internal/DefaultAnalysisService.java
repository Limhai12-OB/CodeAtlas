package dev.codeatlas.analysis.internal;

import dev.codeatlas.analysis.api.AnalysisMetrics;
import dev.codeatlas.analysis.api.AnalysisService;
import dev.codeatlas.analysis.api.CodeSummary;
import dev.codeatlas.analysis.api.InventorySummary;
import dev.codeatlas.analysis.api.SnapshotDetail;
import dev.codeatlas.analysis.api.SnapshotView;
import dev.codeatlas.analysis.api.StartedAnalysis;
import dev.codeatlas.engine.EngineInfo;
import dev.codeatlas.graph.api.SnapshotAccess;
import dev.codeatlas.ingestion.api.GitHubRepositoryRef;
import dev.codeatlas.ingestion.api.UploadStore;
import dev.codeatlas.projects.api.LatestAnalysis;
import dev.codeatlas.projects.api.ProjectCommandService;
import dev.codeatlas.projects.api.ProjectDeletedEvent;
import dev.codeatlas.projects.api.ProjectQueryService;
import dev.codeatlas.projects.api.ProjectRef;
import dev.codeatlas.projects.api.ProjectStatusProvider;
import dev.codeatlas.projects.api.SourceType;
import dev.codeatlas.shared.error.ApiException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Service
class DefaultAnalysisService implements AnalysisService, ProjectStatusProvider, SnapshotAccess {

    private static final int HISTORY_LIMIT = 100;

    private final SnapshotStore store;
    private final ProjectQueryService projects;
    private final ProjectCommandService projectCommands;
    private final UploadStore uploads;
    private final ObjectProvider<AnalysisWorker> worker;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    DefaultAnalysisService(SnapshotStore store, ProjectQueryService projects, ProjectCommandService projectCommands,
            UploadStore uploads, ObjectProvider<AnalysisWorker> worker, TransactionTemplate tx, JsonMapper json) {
        this.store = store;
        this.projects = projects;
        this.projectCommands = projectCommands;
        this.uploads = uploads;
        this.worker = worker;
        this.tx = tx;
        this.json = json;
    }

    // ------------------------------------------------------------------ start

    @Override
    public StartedAnalysis start(UUID ownerId, UUID projectId, String ref) {
        ProjectRef project = projects.requireOwned(ownerId, projectId);
        if (project.sourceType() == SourceType.ZIP) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "upload-required",
                    "Upload a new archive to analyse a ZIP project again");
        }
        String effectiveRef = null;
        String label;
        if (project.sourceType() == SourceType.GITHUB) {
            effectiveRef = ref != null && !ref.isBlank() ? GitHubRepositoryRef.validateRef(ref.trim()) : project.defaultBranch();
            label = GitHubRepositoryRef.parse(project.repositoryUrl()).fullName();
        } else {
            label = project.localPath();
        }
        UUID snapshotId = UUID.randomUUID();
        String finalRef = effectiveRef;
        insert(() -> store.insertQueued(snapshotId, UUID.randomUUID(), projectId, finalRef, label, EngineInfo.version()));
        return new StartedAnalysis(projectId, snapshotId);
    }

    @Override
    public StartedAnalysis startWithUpload(UUID ownerId, UUID projectId, InputStream archive, String fileName) {
        ProjectRef project = projects.requireOwned(ownerId, projectId);
        if (project.sourceType() != SourceType.ZIP) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "upload-not-applicable",
                    "Only ZIP projects accept uploaded archives");
        }
        if (store.hasActive(projectId)) {
            throw inProgress();
        }
        UUID snapshotId = UUID.randomUUID();
        Path stored = uploads.locate(projectId, snapshotId);
        try {
            insert(() -> {
                store.insertQueued(snapshotId, UUID.randomUUID(), projectId, null, label(fileName), EngineInfo.version());
                uploads.store(projectId, snapshotId, archive); // before commit: the job can't be claimed without it
            });
        } catch (RuntimeException e) {
            uploads.delete(stored);
            throw e;
        }
        return new StartedAnalysis(projectId, snapshotId);
    }

    @Override
    public StartedAnalysis importZip(UUID ownerId, String name, String description, InputStream archive, String fileName) {
        UUID snapshotId = UUID.randomUUID();
        UUID[] projectId = new UUID[1];
        try {
            insert(() -> {
                projectId[0] = projectCommands.createZip(ownerId, name, description).id();
                store.insertQueued(snapshotId, UUID.randomUUID(), projectId[0], null, label(fileName), EngineInfo.version());
                uploads.store(projectId[0], snapshotId, archive);
            });
        } catch (RuntimeException e) {
            if (projectId[0] != null) {
                uploads.deleteProject(projectId[0]);
            }
            throw e;
        }
        return new StartedAnalysis(projectId[0], snapshotId);
    }

    // ------------------------------------------------------------------ queries

    @Override
    public List<SnapshotView> list(UUID ownerId, UUID projectId) {
        projects.requireOwned(ownerId, projectId);
        return store.listByProject(projectId, HISTORY_LIMIT).stream().map(SnapshotStore.Row::view).toList();
    }

    @Override
    public SnapshotDetail get(UUID ownerId, UUID snapshotId) {
        SnapshotView view = requireOwned(ownerId, snapshotId);
        String[] results = store.results(snapshotId);
        InventorySummary summary = results[0] == null ? null : json.readValue(results[0], InventorySummary.class);
        CodeSummary code = results[1] == null ? null : json.readValue(results[1], CodeSummary.class);
        AnalysisMetrics metrics = results[2] == null ? null : readMetrics(results[2]);
        return new SnapshotDetail(view, summary, code, metrics);
    }

    @Override
    public SnapshotView requireOwned(UUID ownerId, UUID snapshotId) {
        return store.find(snapshotId)
                .filter(row -> row.ownerId().equals(ownerId))
                .map(SnapshotStore.Row::view)
                .orElseThrow(() -> ApiException.notFound("Analysis"));
    }

    @Override
    public void requireReadable(UUID ownerId, UUID snapshotId) {
        requireOwned(ownerId, snapshotId);
    }

    @Override
    public List<SnapshotView> views(Collection<UUID> snapshotIds) {
        return store.findByIds(snapshotIds).stream().map(SnapshotStore.Row::view).toList();
    }

    @Override
    public Map<UUID, LatestAnalysis> latestFor(Collection<UUID> projectIds) {
        return store.latestFor(projectIds);
    }

    // ------------------------------------------------------------------ cancel

    @Override
    public SnapshotView cancel(UUID ownerId, UUID snapshotId) {
        SnapshotView view = requireOwned(ownerId, snapshotId);
        if (view.status().isTerminal()) {
            throw new ApiException(HttpStatus.CONFLICT, "analysis-finished", "This analysis has already finished");
        }
        store.requestCancel(snapshotId);
        AnalysisWorker local = worker.getIfAvailable();
        if (local != null) {
            local.cancelLocal(snapshotId, ActiveJob.CancelReason.USER);
        }
        return requireOwned(ownerId, snapshotId);
    }

    /** Snapshots are already gone (FK cascade); stop any run in this process and drop stored uploads. */
    @TransactionalEventListener
    void onProjectDeleted(ProjectDeletedEvent event) {
        AnalysisWorker local = worker.getIfAvailable();
        if (local != null) {
            local.cancelProject(event.projectId());
        }
        uploads.deleteProject(event.projectId());
    }

    // ------------------------------------------------------------------ helpers

    /** Snapshots completed before M3 stored fewer metric fields; missing numbers read as 0. */
    private AnalysisMetrics readMetrics(String text) {
        var node = json.readTree(text);
        return new AnalysisMetrics(node.path("fetchMs").asLong(0), node.path("extractMs").asLong(0),
                node.path("inventoryMs").asLong(0), node.path("parseMs").asLong(0), node.path("resolveMs").asLong(0),
                node.path("frameworksMs").asLong(0), node.path("persistMs").asLong(0), node.path("totalMs").asLong(0), node.path("archiveEntries").asLong(0),
                node.path("extractedBytes").asLong(0), node.path("graphNodes").asLong(0), node.path("graphEdges").asLong(0),
                node.path("storedFiles").asLong(0), node.path("storedSourceBytes").asLong(0));
    }

    private void insert(Runnable work) {
        try {
            tx.executeWithoutResult(status -> work.run());
        } catch (DuplicateKeyException e) {
            throw inProgress();
        }
    }

    private static ApiException inProgress() {
        return new ApiException(HttpStatus.CONFLICT, "analysis-in-progress",
                "An analysis is already queued or running for this project");
    }

    /** Client file names are display-only: strip paths and control characters, cap the length. */
    static String label(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "upload.zip";
        }
        String base = fileName.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "").trim();
        if (base.isEmpty()) {
            return "upload.zip";
        }
        return base.length() > 200 ? base.substring(0, 200) : base;
    }
}
