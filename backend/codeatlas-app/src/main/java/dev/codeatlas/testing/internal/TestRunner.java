package dev.codeatlas.testing.internal;

import dev.codeatlas.graph.api.ArchitectureService;
import dev.codeatlas.graph.api.ArchitectureViews.EndpointView;
import dev.codeatlas.testing.api.TestingViews.AuthHeader;
import dev.codeatlas.testing.api.TestingViews.Outcome;
import dev.codeatlas.testing.api.TestingViews.RunStatus;
import dev.codeatlas.testing.internal.RequestPlanner.Plan;
import dev.codeatlas.testing.internal.RequestPlanner.Send;
import dev.codeatlas.testing.internal.RequestPlanner.Skip;
import dev.codeatlas.testing.internal.TestRunStore.NewResult;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Executes one run: plans a request per endpoint, sends them with bounded concurrency and records each result as
 * it arrives. The auth header is only held by the {@link ActiveRun}; it is never stored, logged or put in a result.
 */
@Component
class TestRunner {

    private static final Logger log = LoggerFactory.getLogger(TestRunner.class);

    enum CancelReason { USER, TIMEOUT, SHUTDOWN, PROJECT_DELETED, STORE_FAILED }

    /** A run in progress in this process. */
    static final class ActiveRun {

        final UUID id;
        final UUID projectId;
        final UUID snapshotId;
        final Targets.Target target;
        final boolean includeWrites;
        final AuthHeader authHeader;
        final long startedNanos = System.nanoTime();
        final AtomicReference<CancelReason> cancelled = new AtomicReference<>();

        ActiveRun(UUID id, UUID projectId, UUID snapshotId, Targets.Target target, boolean includeWrites, AuthHeader authHeader) {
            this.id = id;
            this.projectId = projectId;
            this.snapshotId = snapshotId;
            this.target = target;
            this.includeWrites = includeWrites;
            this.authHeader = authHeader;
        }

        void cancel(CancelReason reason) {
            cancelled.compareAndSet(null, reason);
        }

        long elapsedNanos() {
            return System.nanoTime() - startedNanos;
        }
    }

    private final ArchitectureService architecture;
    private final TestRunStore store;
    private final TestingProperties config;
    private final HttpClient client;

    TestRunner(ArchitectureService architecture, TestRunStore store, TestingProperties config) {
        this.architecture = architecture;
        this.store = store;
        this.config = config;
        this.client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER) // a redirect could lead anywhere: never followed
                .proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(config.connectTimeout())
                .version(HttpClient.Version.HTTP_1_1)
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build();
    }

    /**
     * Endpoints in the order they are tested: reads first, then creates, updates and deletes last, so that writes
     * (when enabled) disturb the reads as little as possible.
     */
    static List<EndpointView> order(List<EndpointView> endpoints) {
        List<EndpointView> sorted = new ArrayList<>(endpoints);
        sorted.sort(Comparator.comparingInt((EndpointView e) -> switch (e.httpMethod().toUpperCase(Locale.ROOT)) {
            case "GET", "HEAD", "OPTIONS" -> 0;
            case "POST" -> 1;
            case "PUT", "PATCH" -> 2;
            case "DELETE" -> 3;
            default -> 4;
        }).thenComparing(EndpointView::path).thenComparing(EndpointView::httpMethod));
        return sorted;
    }

    void run(ActiveRun run, List<EndpointView> endpoints) {
        RunStatus status = RunStatus.COMPLETED;
        String error = null;
        try {
            execute(run, endpoints);
            CancelReason reason = run.cancelled.get();
            if (reason != null) {
                status = reason == CancelReason.USER ? RunStatus.CANCELLED : RunStatus.FAILED;
                error = switch (reason) {
                    case USER -> null;
                    case TIMEOUT -> "Stopped after the time limit of " + config.runTimeout().toMinutes() + " minutes.";
                    case SHUTDOWN -> "Interrupted: the server shut down.";
                    case PROJECT_DELETED -> "The project was deleted.";
                    case STORE_FAILED -> "Results could not be stored.";
                };
            }
        } catch (RuntimeException e) {
            log.warn("Endpoint test run {} failed: {}", run.id, e.toString());
            status = RunStatus.FAILED;
            error = "The test run failed unexpectedly.";
        }
        try {
            store.finish(run.id, status, error);
        } catch (DataAccessException e) {
            log.warn("Could not record the end of endpoint test run {}: {}", run.id, e.getMessage());
        }
    }

    private void execute(ActiveRun run, List<EndpointView> endpoints) {
        Semaphore inFlight = new Semaphore(config.concurrency());
        try (ExecutorService requests = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int seq = 0; seq < endpoints.size(); seq++) {
                if (stopping(run)) {
                    break;
                }
                EndpointView endpoint = endpoints.get(seq);
                Plan plan = seq < config.maxEndpoints()
                        ? RequestPlanner.plan(architecture.request(run.snapshotId, endpoint.id()), run.target, run.includeWrites)
                        : new Skip("Over the limit of " + config.maxEndpoints() + " endpoints per run.");
                int s = seq;
                switch (plan) {
                    case Skip skip -> record(run, skipped(s, endpoint, skip.reason()));
                    case Send send -> {
                        try {
                            inFlight.acquire();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            run.cancel(CancelReason.SHUTDOWN);
                            break;
                        }
                        requests.execute(() -> {
                            try {
                                if (!stopping(run)) {
                                    record(run, send(run, s, endpoint, send));
                                }
                            } finally {
                                inFlight.release();
                            }
                        });
                    }
                }
            }
        } // waits for requests in flight
    }

    private boolean stopping(ActiveRun run) {
        if (run.cancelled.get() == null && run.elapsedNanos() > config.runTimeout().toNanos()) {
            run.cancel(CancelReason.TIMEOUT);
        }
        return run.cancelled.get() != null;
    }

    private void record(ActiveRun run, NewResult result) {
        try {
            store.addResult(run.id, result);
        } catch (DataAccessException e) { // e.g. the project was deleted meanwhile
            log.warn("Endpoint test run {} could not store a result: {}", run.id, e.getMessage());
            run.cancel(CancelReason.STORE_FAILED);
        }
    }

    private NewResult skipped(int seq, EndpointView e, String reason) {
        return new NewResult(seq, e.id(), e.httpMethod(), e.path(), null, Outcome.SKIPPED, null, null, reason, null, null, null);
    }

    NewResult send(ActiveRun run, int seq, EndpointView e, Send send) {
        HttpRequest.Builder request = HttpRequest.newBuilder(send.uri())
                .timeout(config.requestTimeout())
                .method(send.method(), send.body() == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(send.body(), StandardCharsets.UTF_8))
                .header("User-Agent", "CodeAtlas-EndpointTest");
        send.headers().forEach((name, value) -> {
            if (!(run.authHeader != null && name.equalsIgnoreCase(run.authHeader.name()))) {
                request.header(name, value);
            }
        });
        if (run.authHeader != null) {
            String value = run.authHeader.value();
            String generated = send.headers().get("Cookie");
            if (generated != null && run.authHeader.name().equalsIgnoreCase("Cookie")) {
                value = value + "; " + generated;
            }
            request.header(run.authHeader.name(), value);
        }
        String requestBody = excerpt(send.body());
        long start = System.nanoTime();
        try {
            HttpResponse<InputStream> response = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
            byte[] bytes;
            try (InputStream in = response.body()) {
                bytes = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, config.maxResponseBytes().toBytes()));
            }
            int millis = millisSince(start);
            String contentType = response.headers().firstValue("Content-Type").orElse(null);
            Classifier.Verdict verdict = Classifier.classify(response.statusCode(), contentType, e.produces(),
                    send.hasPathVariables(), response.headers().firstValue("Location").orElse(null), run.authHeader != null);
            return new NewResult(seq, e.id(), e.httpMethod(), e.path(), send.pathAndQuery(), verdict.outcome(),
                    response.statusCode(), millis, verdict.message(), requestBody, clean(contentType),
                    responseExcerpt(bytes, contentType));
        } catch (HttpTimeoutException ex) {
            return error(seq, e, send, requestBody, start, "No response within " + config.requestTimeout().toSeconds() + " s.");
        } catch (ConnectException ex) {
            return error(seq, e, send, requestBody, start, "Could not connect to " + run.target.label() + ": is the app running?");
        } catch (IOException ex) {
            return error(seq, e, send, requestBody, start, "The request failed: " + describe(ex));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            run.cancel(CancelReason.SHUTDOWN);
            return error(seq, e, send, requestBody, start, "Interrupted.");
        }
    }

    private NewResult error(int seq, EndpointView e, Send send, String requestBody, long start, String message) {
        return new NewResult(seq, e.id(), e.httpMethod(), e.path(), send.pathAndQuery(), Outcome.ERROR, null,
                millisSince(start), message, requestBody, null, null);
    }

    private static String describe(IOException e) {
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m == null || m.isBlank() ? "" : " (" + clean(m) + ")");
    }

    private static int millisSince(long start) {
        return (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - start) / 1_000_000);
    }

    private String responseExcerpt(byte[] bytes, String contentType) {
        if (bytes.length == 0) {
            return null;
        }
        if (!isText(contentType)) {
            return "[" + bytes.length + (bytes.length >= config.maxResponseBytes().toBytes() ? "+" : "") + " bytes, not text]";
        }
        return excerpt(new String(bytes, StandardCharsets.UTF_8));
    }

    static boolean isText(String contentType) {
        if (contentType == null) {
            return false;
        }
        String t = contentType.toLowerCase(Locale.ROOT);
        return t.startsWith("text/") || t.contains("json") || t.contains("xml") || t.contains("javascript")
                || t.contains("x-www-form-urlencoded") || t.contains("yaml");
    }

    private String excerpt(String text) {
        if (text == null) {
            return null;
        }
        String t = clean(text);
        return t.length() <= config.excerptChars() ? t : t.substring(0, config.excerptChars()) + "…";
    }

    /** PostgreSQL text cannot hold NUL characters. */
    private static String clean(String s) {
        return s == null ? null : s.replace("\u0000", "");
    }
}
