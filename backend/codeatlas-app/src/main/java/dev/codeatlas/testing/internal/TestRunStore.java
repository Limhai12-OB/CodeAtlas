package dev.codeatlas.testing.internal;

import dev.codeatlas.testing.api.TestingViews.Outcome;
import dev.codeatlas.testing.api.TestingViews.RunStatus;
import dev.codeatlas.testing.api.TestingViews.TestResultView;
import dev.codeatlas.testing.api.TestingViews.TestRunView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Runs and results of endpoint tests. */
@Component
class TestRunStore {

    /** A result before it is stored. Text is already cut to the excerpt length. */
    record NewResult(int seq, long endpointId, String httpMethod, String path, String url, Outcome outcome,
            Integer statusCode, Integer durationMillis, String message, String requestBody, String responseType,
            String responseExcerpt) {
    }

    private static final String RUN_COLUMNS = "id, project_id, snapshot_id, target, include_writes, with_auth, status,"
            + " total, completed, counts::text AS counts, error_message, started_at, finished_at";

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    TestRunStore(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** @throws org.springframework.dao.DuplicateKeyException when the project already has a running test */
    void insertRun(UUID id, UUID projectId, UUID snapshotId, String target, boolean includeWrites, boolean withAuth,
            int total) {
        jdbc.sql("INSERT INTO endpoint_test_runs (id, project_id, snapshot_id, target, include_writes, with_auth, status, total)"
                        + " VALUES (:id, :p, :s, :t, :w, :a, 'RUNNING', :total)")
                .param("id", id).param("p", projectId).param("s", snapshotId).param("t", target)
                .param("w", includeWrites).param("a", withAuth).param("total", total)
                .update();
    }

    /** Stores a result and advances the run's progress, atomically. */
    @Transactional
    void addResult(UUID runId, NewResult r) {
        jdbc.sql("INSERT INTO endpoint_test_results (run_id, seq, endpoint_id, http_method, path, url, outcome, status_code,"
                        + " duration_ms, message, request_body, response_type, response_excerpt)"
                        + " VALUES (:run, :seq, :ep, :m, :path, :url, :o, :sc, :d, :msg, :rb, :rt, :re)")
                .param("run", runId).param("seq", r.seq()).param("ep", r.endpointId()).param("m", r.httpMethod())
                .param("path", r.path()).param("url", r.url()).param("o", r.outcome().name())
                .param("sc", r.statusCode()).param("d", r.durationMillis()).param("msg", r.message())
                .param("rb", r.requestBody()).param("rt", r.responseType()).param("re", r.responseExcerpt())
                .update();
        jdbc.sql("UPDATE endpoint_test_runs SET completed = completed + 1, heartbeat_at = now(),"
                        + " counts = jsonb_set(counts, ARRAY[:o], to_jsonb(coalesce((counts->>:o)::int, 0) + 1))"
                        + " WHERE id = :id")
                .param("o", r.outcome().name()).param("id", runId)
                .update();
    }

    /** Ends a run that is still running; a run already ended (e.g. failed as stale) keeps its state. */
    void finish(UUID runId, RunStatus status, String errorMessage) {
        jdbc.sql("UPDATE endpoint_test_runs SET status = :st, error_message = :e, finished_at = now()"
                        + " WHERE id = :id AND status = 'RUNNING'")
                .param("st", status.name()).param("e", errorMessage).param("id", runId)
                .update();
    }

    void requestCancel(UUID runId) {
        jdbc.sql("UPDATE endpoint_test_runs SET cancel_requested = true WHERE id = :id AND status = 'RUNNING'")
                .param("id", runId).update();
    }

    void heartbeat(Collection<UUID> runIds) {
        if (!runIds.isEmpty()) {
            jdbc.sql("UPDATE endpoint_test_runs SET heartbeat_at = now() WHERE id IN (:ids) AND status = 'RUNNING'")
                    .param("ids", runIds).update();
        }
    }

    Set<UUID> cancelRequested(Collection<UUID> runIds) {
        if (runIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("SELECT id FROM endpoint_test_runs WHERE id IN (:ids) AND cancel_requested")
                .param("ids", runIds).query(UUID.class).list());
    }

    /** Fails runs whose process stopped heartbeating (it crashed or was restarted). */
    int failStale(Duration staleAfter) {
        return jdbc.sql("UPDATE endpoint_test_runs SET status = 'FAILED', finished_at = now(),"
                        + " error_message = 'Interrupted: the server stopped while the test was running.'"
                        + " WHERE status = 'RUNNING' AND heartbeat_at < now() - make_interval(secs => :secs)")
                .param("secs", (double) staleAfter.toSeconds())
                .update();
    }

    Optional<TestRunView> run(UUID snapshotId, UUID runId) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + " FROM endpoint_test_runs WHERE id = :id AND snapshot_id = :s")
                .param("id", runId).param("s", snapshotId)
                .query(this::run).optional();
    }

    List<TestRunView> runs(UUID snapshotId, int limit) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + " FROM endpoint_test_runs WHERE snapshot_id = :s"
                        + " ORDER BY created_at DESC, id LIMIT :limit")
                .param("s", snapshotId).param("limit", limit)
                .query(this::run).list();
    }

    List<TestResultView> results(UUID runId) {
        return jdbc.sql("SELECT id, endpoint_id, http_method, path, url, outcome, status_code, duration_ms, message,"
                        + " request_body, response_type, response_excerpt FROM endpoint_test_results"
                        + " WHERE run_id = :run ORDER BY seq")
                .param("run", runId)
                .query((rs, i) -> new TestResultView(rs.getLong("id"), rs.getLong("endpoint_id"), rs.getString("http_method"),
                        rs.getString("path"), rs.getString("url"), Outcome.valueOf(rs.getString("outcome")),
                        (Integer) rs.getObject("status_code"), (Integer) rs.getObject("duration_ms"), rs.getString("message"),
                        rs.getString("request_body"), rs.getString("response_type"), rs.getString("response_excerpt")))
                .list();
    }

    private TestRunView run(ResultSet rs, int i) throws SQLException {
        Map<Outcome, Integer> counts = new EnumMap<>(Outcome.class);
        JsonNode c = json.readTree(rs.getString("counts"));
        for (Outcome o : Outcome.values()) {
            counts.put(o, c.path(o.name()).asInt(0));
        }
        return new TestRunView(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getObject("snapshot_id", UUID.class), rs.getString("target"), rs.getBoolean("include_writes"),
                rs.getBoolean("with_auth"), RunStatus.valueOf(rs.getString("status")), rs.getInt("total"),
                rs.getInt("completed"), counts, rs.getString("error_message"),
                rs.getTimestamp("started_at").toInstant(),
                rs.getTimestamp("finished_at") == null ? null : rs.getTimestamp("finished_at").toInstant());
    }
}
