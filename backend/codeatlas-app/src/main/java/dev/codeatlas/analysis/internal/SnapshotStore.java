package dev.codeatlas.analysis.internal;

import dev.codeatlas.analysis.api.Progress;
import dev.codeatlas.analysis.api.SnapshotStatus;
import dev.codeatlas.analysis.api.SnapshotView;
import dev.codeatlas.projects.api.LatestAnalysis;
import dev.codeatlas.projects.api.SourceType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Persistence for snapshots and the Postgres-backed job queue (decision #5). Explicit SQL: the queue
 * relies on {@code FOR UPDATE SKIP LOCKED}, and summaries are jsonb.
 */
@Repository
class SnapshotStore {

    private static final String VIEW_SELECT = """
            SELECT s.id, s.project_id, p.owner_id, p.source_type, s.status, s.ref, s.commit_sha, s.source_label,
                   s.engine_version, s.error_message, s.created_at, s.started_at, s.finished_at,
                   j.id AS job_id, j.stage, j.progress::text AS progress, j.cancel_requested
              FROM analysis_snapshots s
              JOIN projects p ON p.id = s.project_id
              LEFT JOIN analysis_jobs j ON j.snapshot_id = s.id
            """;

    /** A snapshot view plus the authorisation/queue facts the service needs. */
    record Row(SnapshotView view, UUID ownerId, UUID jobId, SourceType sourceType) {
    }

    record ClaimedJob(UUID jobId, UUID snapshotId, UUID projectId) {
    }

    /** Everything the runner needs to fetch sources, read at run time. */
    record RunContext(UUID snapshotId, UUID projectId, SourceType sourceType, String repositoryUrl, String ref,
            String localPath) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    SnapshotStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ------------------------------------------------------------------ snapshot lifecycle

    void insertQueued(UUID snapshotId, UUID jobId, UUID projectId, String ref, String sourceLabel, String engineVersion) {
        jdbc.sql("""
                INSERT INTO analysis_snapshots (id, project_id, status, ref, source_label, engine_version)
                VALUES (:id, :project, 'QUEUED', :ref, :label, :engine)""")
                .param("id", snapshotId).param("project", projectId).param("ref", ref)
                .param("label", sourceLabel).param("engine", engineVersion)
                .update();
        jdbc.sql("INSERT INTO analysis_jobs (id, snapshot_id, state) VALUES (:id, :snapshot, 'QUEUED')")
                .param("id", jobId).param("snapshot", snapshotId)
                .update();
    }

    boolean hasActive(UUID projectId) {
        return jdbc.sql("SELECT count(*) FROM analysis_snapshots WHERE project_id = :p AND status IN ('QUEUED','RUNNING')")
                .param("p", projectId).query(Long.class).single() > 0;
    }

    Optional<Row> find(UUID snapshotId) {
        return jdbc.sql(VIEW_SELECT + " WHERE s.id = :id").param("id", snapshotId).query(this::mapRow).optional();
    }

    List<Row> listByProject(UUID projectId, int limit) {
        return jdbc.sql(VIEW_SELECT + " WHERE s.project_id = :p ORDER BY s.created_at DESC LIMIT :limit")
                .param("p", projectId).param("limit", limit).query(this::mapRow).list();
    }

    List<Row> findByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(VIEW_SELECT + " WHERE s.id IN (:ids)").param("ids", ids).query(this::mapRow).list();
    }

    /** {@code [summaryJson, codeSummaryJson, metricsJson]}, any may be null. */
    String[] results(UUID snapshotId) {
        return jdbc.sql("""
                SELECT summary::text AS summary, code_summary::text AS code, metrics::text AS metrics
                  FROM analysis_snapshots WHERE id = :id""")
                .param("id", snapshotId)
                .query((rs, n) -> new String[] {rs.getString("summary"), rs.getString("code"), rs.getString("metrics")})
                .optional().orElse(new String[3]);
    }

    Map<UUID, LatestAnalysis> latestFor(Collection<UUID> projectIds) {
        Map<UUID, LatestAnalysis> result = new HashMap<>();
        if (projectIds.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                SELECT DISTINCT ON (project_id) project_id, id, status, commit_sha, created_at, finished_at
                  FROM analysis_snapshots WHERE project_id IN (:ids)
                 ORDER BY project_id, created_at DESC""")
                .param("ids", projectIds)
                .query((ResultSet rs) -> {
                    result.put(rs.getObject("project_id", UUID.class), new LatestAnalysis(
                            rs.getObject("id", UUID.class), rs.getString("status"), rs.getString("commit_sha"),
                            instant(rs, "created_at"), instant(rs, "finished_at")));
                });
        return result;
    }

    // ------------------------------------------------------------------ queue

    /** Claims the oldest queued job and marks its snapshot RUNNING, atomically. */
    @Transactional
    Optional<ClaimedJob> claimNext(String workerId) {
        Optional<ClaimedJob> claimed = jdbc.sql("""
                WITH next AS (
                    SELECT id FROM analysis_jobs
                     WHERE state = 'QUEUED' AND available_at <= now()
                     ORDER BY created_at
                     FOR UPDATE SKIP LOCKED
                     LIMIT 1)
                UPDATE analysis_jobs j
                   SET state = 'RUNNING', worker_id = :worker, heartbeat_at = now(), attempts = attempts + 1,
                       updated_at = now()
                  FROM next, analysis_snapshots s
                 WHERE j.id = next.id AND s.id = j.snapshot_id
                RETURNING j.id, j.snapshot_id, s.project_id""")
                .param("worker", workerId)
                .query((rs, n) -> new ClaimedJob(rs.getObject("id", UUID.class), rs.getObject("snapshot_id", UUID.class),
                        rs.getObject("project_id", UUID.class)))
                .optional();
        claimed.ifPresent(c -> jdbc.sql("""
                UPDATE analysis_snapshots SET status = 'RUNNING', started_at = now()
                 WHERE id = :id AND status = 'QUEUED'""").param("id", c.snapshotId()).update());
        return claimed;
    }

    Optional<RunContext> runContext(UUID snapshotId) {
        return jdbc.sql("""
                SELECT s.id, s.project_id, p.source_type, p.repository_url, s.ref, p.local_path
                  FROM analysis_snapshots s JOIN projects p ON p.id = s.project_id
                 WHERE s.id = :id""")
                .param("id", snapshotId)
                .query((rs, n) -> new RunContext(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                        SourceType.valueOf(rs.getString("source_type")), rs.getString("repository_url"),
                        rs.getString("ref"), rs.getString("local_path")))
                .optional();
    }

    void heartbeat(Collection<UUID> jobIds) {
        if (!jobIds.isEmpty()) {
            jdbc.sql("UPDATE analysis_jobs SET heartbeat_at = now() WHERE id IN (:ids) AND state = 'RUNNING'")
                    .param("ids", jobIds).update();
        }
    }

    Set<UUID> cancelRequested(Collection<UUID> jobIds) {
        if (jobIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("SELECT id FROM analysis_jobs WHERE id IN (:ids) AND cancel_requested")
                .param("ids", jobIds).query(UUID.class).list());
    }

    void progress(UUID jobId, Progress progress) {
        jdbc.sql("""
                UPDATE analysis_jobs SET stage = :stage, progress = CAST(:progress AS jsonb), updated_at = now()
                 WHERE id = :id AND state = 'RUNNING'""")
                .param("stage", progress.stage()).param("progress", json.writeValueAsString(progress)).param("id", jobId)
                .update();
    }

    /** Records the resolved source (shown in the UI as soon as it is known). */
    void sourceResolved(UUID snapshotId, String ref, String commitSha) {
        jdbc.sql("UPDATE analysis_snapshots SET ref = :ref, commit_sha = :sha WHERE id = :id")
                .param("ref", ref).param("sha", commitSha).param("id", snapshotId).update();
    }

    @Transactional
    void complete(UUID snapshotId, UUID jobId, String summaryJson, String codeJson, String metricsJson) {
        jdbc.sql("""
                UPDATE analysis_snapshots
                   SET status = 'COMPLETED', finished_at = now(),
                       summary = CAST(:summary AS jsonb), code_summary = CAST(:code AS jsonb),
                       metrics = CAST(:metrics AS jsonb)
                 WHERE id = :id""")
                .param("summary", summaryJson).param("code", codeJson).param("metrics", metricsJson)
                .param("id", snapshotId).update();
        jdbc.sql("UPDATE analysis_jobs SET state = 'SUCCEEDED', updated_at = now() WHERE id = :id")
                .param("id", jobId).update();
    }

    /** Ends a run as FAILED or CANCELLED. */
    @Transactional
    void finish(UUID snapshotId, UUID jobId, SnapshotStatus status, String errorMessage) {
        jdbc.sql("""
                UPDATE analysis_snapshots SET status = :status, finished_at = now(), error_message = :error
                 WHERE id = :id AND status IN ('QUEUED', 'RUNNING')""")
                .param("status", status.name()).param("error", errorMessage).param("id", snapshotId).update();
        jdbc.sql("UPDATE analysis_jobs SET state = :state, updated_at = now() WHERE id = :id")
                .param("state", status == SnapshotStatus.CANCELLED ? "CANCELLED" : "FAILED").param("id", jobId).update();
    }

    /**
     * Requests cancellation. A queued run is cancelled immediately; a running one is flagged and the
     * worker stops it at its next checkpoint.
     */
    @Transactional
    void requestCancel(UUID snapshotId) {
        int cancelledQueued = jdbc.sql("""
                UPDATE analysis_snapshots SET status = 'CANCELLED', finished_at = now()
                 WHERE id = :id AND status = 'QUEUED'""").param("id", snapshotId).update();
        if (cancelledQueued > 0) {
            jdbc.sql("UPDATE analysis_jobs SET state = 'CANCELLED', updated_at = now() WHERE snapshot_id = :id")
                    .param("id", snapshotId).update();
            return;
        }
        jdbc.sql("""
                UPDATE analysis_jobs SET cancel_requested = true, updated_at = now()
                 WHERE snapshot_id = :id AND state = 'RUNNING'""").param("id", snapshotId).update();
    }

    /** Fails RUNNING jobs whose worker stopped heartbeating (crash, kill -9, lost connection). */
    @Transactional
    int failStale(Duration staleAfter) {
        List<UUID> snapshots = jdbc.sql("""
                UPDATE analysis_jobs SET state = 'FAILED', updated_at = now()
                 WHERE state = 'RUNNING' AND heartbeat_at < now() - make_interval(secs => :secs)
                RETURNING snapshot_id""")
                .param("secs", staleAfter.toSeconds()).query(UUID.class).list();
        if (!snapshots.isEmpty()) {
            jdbc.sql("""
                    UPDATE analysis_snapshots
                       SET status = 'FAILED', finished_at = now(),
                           error_message = 'The analysis worker stopped unexpectedly. Start the analysis again.'
                     WHERE id IN (:ids) AND status IN ('QUEUED', 'RUNNING')""")
                    .param("ids", snapshots).update();
        }
        return snapshots.size();
    }

    Set<UUID> runningJobIds() {
        return new HashSet<>(jdbc.sql("SELECT id FROM analysis_jobs WHERE state = 'RUNNING'").query(UUID.class).list());
    }

    // ------------------------------------------------------------------ mapping

    private Row mapRow(ResultSet rs, int rowNum) throws SQLException {
        SourceType sourceType = SourceType.valueOf(rs.getString("source_type"));
        String progressJson = rs.getString("progress");
        Progress progress = progressJson == null || progressJson.equals("{}")
                ? Progress.NONE : json.readValue(progressJson, Progress.class);
        SnapshotView view = new SnapshotView(
                rs.getObject("id", UUID.class),
                rs.getObject("project_id", UUID.class),
                SnapshotStatus.valueOf(rs.getString("status")),
                stagesFor(sourceType),
                progress,
                rs.getBoolean("cancel_requested"),
                rs.getString("ref"),
                rs.getString("commit_sha"),
                rs.getString("source_label"),
                rs.getString("engine_version"),
                rs.getString("error_message"),
                instant(rs, "created_at"),
                instant(rs, "started_at"),
                instant(rs, "finished_at"));
        return new Row(view, rs.getObject("owner_id", UUID.class), rs.getObject("job_id", UUID.class), sourceType);
    }

    static List<String> stagesFor(SourceType type) {
        return switch (type) {
            case GITHUB -> List.of("FETCH", "EXTRACT", "INVENTORY", "PARSE", "RESOLVE", "FRAMEWORKS", "PERSIST");
            case ZIP -> List.of("EXTRACT", "INVENTORY", "PARSE", "RESOLVE", "FRAMEWORKS", "PERSIST");
            case LOCAL -> List.of("FETCH", "INVENTORY", "PARSE", "RESOLVE", "FRAMEWORKS", "PERSIST");
        };
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
}
