package dev.codeatlas.testing.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Endpoint-test requests and results. */
public final class TestingViews {

    private TestingViews() {
    }

    /** @param targets base URLs requests may be sent to; empty when the operator has not enabled endpoint tests */
    public record TestTargets(boolean enabled, List<String> targets) {
    }

    /**
     * @param target        one of {@link TestTargets#targets()}
     * @param includeWrites also send POST, PUT, PATCH and DELETE requests (they may change data in the target);
     *                      absent means false. Boxed so that a body without it still parses, and the ownership
     *                      check, not a parse error, answers callers who do not own the snapshot
     * @param authHeader    sent with every request of this run only; never stored or logged
     */
    public record StartTestRun(
            String target,
            @Schema(nullable = true) Boolean includeWrites,
            @Schema(nullable = true) AuthHeader authHeader) {

        public boolean writes() {
            return Boolean.TRUE.equals(includeWrites);
        }
    }

    public record AuthHeader(String name, String value) {
        @Override
        public String toString() {
            return "AuthHeader[name=" + name + ", value=***]"; // never let the secret reach a log line
        }
    }

    public enum RunStatus { RUNNING, COMPLETED, FAILED, CANCELLED }

    /**
     * How a request went. PASSED: 2xx/3xx with the declared content type. WARNING: answered, but not as the analysis
     * expects (unexpected content type, 404 on a fixed path, 405). FAILED: 5xx. ERROR: no answer (connection refused,
     * timeout). NEEDS_AUTH: 401/403 or a redirect to a login page. INCONCLUSIVE: the generated sample was rejected
     * (400, 404 for a made-up id, 415, 422, ...). SKIPPED: not sent (write requests not enabled, path not fully known,
     * body format not generated).
     */
    public enum Outcome { PASSED, WARNING, FAILED, ERROR, NEEDS_AUTH, INCONCLUSIVE, SKIPPED }

    /**
     * @param total     endpoints in the run, including skipped ones
     * @param completed results recorded so far
     * @param counts    results per outcome
     */
    public record TestRunView(
            UUID id,
            UUID projectId,
            UUID snapshotId,
            String target,
            boolean includeWrites,
            boolean withAuth,
            RunStatus status,
            int total,
            int completed,
            Map<Outcome, Integer> counts,
            @Schema(nullable = true) String errorMessage,
            Instant startedAt,
            @Schema(nullable = true) Instant finishedAt) {
    }

    /**
     * @param url             path and query sent, relative to the target; null when skipped
     * @param requestBody     the generated body (excerpt), if any
     * @param responseType    the response's Content-Type
     * @param responseExcerpt start of a textual response body
     */
    public record TestResultView(
            long id,
            long endpointId,
            String httpMethod,
            String path,
            @Schema(nullable = true) String url,
            Outcome outcome,
            @Schema(nullable = true) Integer statusCode,
            @Schema(nullable = true) Integer durationMillis,
            String message,
            @Schema(nullable = true) String requestBody,
            @Schema(nullable = true) String responseType,
            @Schema(nullable = true) String responseExcerpt) {
    }

    /** A run with its results in the order the endpoints were planned. */
    public record TestRunDetail(TestRunView run, List<TestResultView> results) {
    }
}
