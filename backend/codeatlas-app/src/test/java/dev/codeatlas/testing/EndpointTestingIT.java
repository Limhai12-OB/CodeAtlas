package dev.codeatlas.testing;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.StubTarget;
import dev.codeatlas.support.StubTarget.Received;
import dev.codeatlas.support.StubTarget.Reply;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * Endpoint tests of the engine's {@code spring} fixture against {@link StubTarget}, which plays the user's running
 * application. Endpoints: GET /api/owners, GET /api/owners/ping, GET /api/owners/{id}, POST /api/owners,
 * PATCH and PUT /api/owners/{id} (body Owner: id, pets), DELETE /api/owners/{?Paths.REMOVE}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EndpointTestingIT {

    static final Path FIXTURE = Path.of("../codeatlas-analysis-engine/src/test/resources/fixtures/spring");
    static final String SECRET = "Bearer s3cr3t-t0ken";
    static final StubTarget APP = StubTarget.INSTANCE;

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    ApiClient alice;
    String runs;

    @BeforeAll
    void analyse() {
        alice = ApiClient.loggedIn(port, "alice");
        var started = alice.multipart("/api/v1/projects/upload", Map.of("name", "clinic-" + UUID.randomUUID()), "archive",
                "clinic.zip", zip(FIXTURE)).json();
        String base = "/api/v1/snapshots/" + started.get("snapshotId").asString();
        ApiClient.await(Duration.ofSeconds(30), () -> alice.get(base).json().at("/snapshot/status").asString().equals("COMPLETED"));
        runs = base + "/test-runs";
    }

    @BeforeEach
    void resetApp() {
        APP.reset();
    }

    @Test
    void targetsAreTheOperatorsAllowList() {
        JsonNode targets = alice.get("/api/v1/testing/targets").json();
        assertThat(targets.get("enabled").asBoolean()).isTrue();
        assertThat(targets.at("/targets/0").asString()).isEqualTo(APP.url());
    }

    @Test
    void readOnlyRunSendsReadsAndGradesThem() {
        APP.route("GET /api/owners", r -> Reply.json(200, "[{\"id\":1}]"));
        APP.route("GET /api/owners/ping", r -> Reply.json(500, "{\"error\":\"boom\"}"));
        // GET /api/owners/1 has no route: 404 with a made-up id

        JsonNode started = start("{\"target\":\"" + APP.url() + "\",\"includeWrites\":false}");
        assertThat(started.get("status").asString()).isIn("RUNNING", "COMPLETED");
        assertThat(started.get("total").asInt()).isEqualTo(7);
        JsonNode detail = awaitEnd(started.get("id").asString());

        assertThat(detail.at("/run/status").asString()).isEqualTo("COMPLETED");
        assertThat(lines(detail)).containsExactly(
                "GET /api/owners PASSED 200 /api/owners",
                "GET /api/owners/ping FAILED 500 /api/owners/ping",
                "GET /api/owners/{id} INCONCLUSIVE 404 /api/owners/1",
                "POST /api/owners SKIPPED - -",
                "PATCH /api/owners/{id} SKIPPED - -",
                "PUT /api/owners/{id} SKIPPED - -",
                "DELETE /api/owners/{?Paths.REMOVE} SKIPPED - -");
        assertThat(detail.at("/results/0/responseExcerpt").asString()).isEqualTo("[{\"id\":1}]");
        assertThat(detail.at("/results/0/durationMillis").asInt()).isGreaterThanOrEqualTo(0);
        assertThat(detail.at("/results/3/message").asString()).contains("write requests");
        assertThat(detail.at("/run/counts/PASSED").asInt()).isEqualTo(1);
        assertThat(detail.at("/run/counts/SKIPPED").asInt()).isEqualTo(4);
        assertThat(detail.at("/run/completed").asInt()).isEqualTo(7);
        assertThat(APP.received()).extracting(Received::method).containsOnly("GET").hasSize(3);
    }

    @Test
    void writeRunSendsGeneratedBodiesAndTheAuthHeaderWithoutStoringIt() {
        APP.route("POST /api/owners", r -> Reply.json(201, r.body()));
        for (String m : List.of("PUT", "PATCH")) {
            APP.route(m + " /api/owners/1", r -> SECRET.equals(r.header("Authorization"))
                    ? Reply.json(200, r.body()) : Reply.json(401, "{}"));
        }

        JsonNode started = start("{\"target\":\"" + APP.url() + "\",\"includeWrites\":true,"
                + "\"authHeader\":{\"name\":\"Authorization\",\"value\":\"" + SECRET + "\"}}");
        assertThat(started.get("withAuth").asBoolean()).isTrue();
        JsonNode detail = awaitEnd(started.get("id").asString());

        assertThat(lines(detail)).contains(
                "POST /api/owners PASSED 201 /api/owners",
                "PATCH /api/owners/{id} PASSED 200 /api/owners/1",
                "PUT /api/owners/{id} PASSED 200 /api/owners/1",
                "DELETE /api/owners/{?Paths.REMOVE} SKIPPED - -");
        Received post = APP.received().stream().filter(r -> r.method().equals("POST")).findFirst().orElseThrow();
        assertThat(post.body()).isEqualTo("{\"pets\":[]}"); // Owner's fields; the id is left to the server
        assertThat(post.header("Content-Type")).isEqualTo("application/json");
        Received put = APP.received().stream().filter(r -> r.method().equals("PUT")).findFirst().orElseThrow();
        assertThat(put.body()).isEqualTo("{\"id\":1,\"pets\":[]}");
        assertThat(APP.received()).allSatisfy(r -> assertThat(r.header("Authorization")).isEqualTo(SECRET));

        // The secret is in no stored row and in no response.
        assertThat(jdbc.sql("SELECT count(*) FROM endpoint_test_results r WHERE row_to_json(r)::text LIKE '%s3cr3t%'")
                .query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM endpoint_test_runs r WHERE row_to_json(r)::text LIKE '%s3cr3t%'")
                .query(Long.class).single()).isZero();
        assertThat(alice.get(runs + "/" + started.get("id").asString()).body()).doesNotContain("s3cr3t");
    }

    @Test
    void invalidRequestsAreRefused() {
        var unknown = alice.post(runs, "{\"target\":\"http://169.254.169.254\"}");
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(unknown.body()).contains("unknown-target");

        var injected = alice.post(runs, "{\"target\":\"" + APP.url() + "\",\"authHeader\":{\"name\":\"Authorization\","
                + "\"value\":\"Bearer s3cr3t\\r\\nX-Admin: 1\"}}");
        assertThat(injected.status()).isEqualTo(400);
        assertThat(injected.body()).contains("invalid-auth-header").doesNotContain("s3cr3t");

        var host = alice.post(runs, "{\"target\":\"" + APP.url() + "\",\"authHeader\":{\"name\":\"Host\",\"value\":\"evil\"}}");
        assertThat(host.status()).isEqualTo(400);
        assertThat(alice.post(runs, "").status()).isEqualTo(400);
        assertThat(APP.received()).isEmpty();
    }

    @Test
    void oneRunPerProjectAndRunsCanBeCancelled() {
        APP.route("GET /api/owners", r -> new Reply(200, "application/json", "[]", Map.of(), 1500));
        APP.route("GET /api/owners/ping", r -> new Reply(200, "text/plain", "pong", Map.of(), 1500));

        String id = start("{\"target\":\"" + APP.url() + "\"}").get("id").asString();
        var second = alice.post(runs, "{\"target\":\"" + APP.url() + "\"}");
        assertThat(second.status()).isEqualTo(409);
        assertThat(second.body()).contains("test-running");

        assertThat(alice.post(runs + "/" + id + "/cancel", "{}").status()).isEqualTo(200);
        JsonNode detail = awaitEnd(id);
        assertThat(detail.at("/run/status").asString()).isEqualTo("CANCELLED");

        JsonNode list = alice.get(runs).json();
        assertThat(list.get(0).get("id").asString()).isEqualTo(id); // newest first
        assertThat(alice.get(runs + "/" + UUID.randomUUID()).status()).isEqualTo(404);
    }

    // ================================================================== helpers

    JsonNode start(String body) {
        var r = alice.post(runs, body);
        assertThat(r.status()).as(r.body()).isEqualTo(202);
        return r.json();
    }

    JsonNode awaitEnd(String runId) {
        ApiClient.await(Duration.ofSeconds(30), () -> !alice.get(runs + "/" + runId).json().at("/run/status").asString().equals("RUNNING"));
        return alice.get(runs + "/" + runId).json();
    }

    static List<String> lines(JsonNode detail) {
        List<String> lines = new ArrayList<>();
        detail.get("results").forEach(r -> lines.add(r.get("httpMethod").asString() + " " + r.get("path").asString() + " "
                + r.get("outcome").asString() + " " + (r.get("statusCode").isNull() ? "-" : r.get("statusCode").asInt()) + " "
                + (r.get("url").isNull() ? "-" : r.get("url").asString())));
        return lines;
    }

    static byte[] zip(Path dir) {
        try (var out = new ByteArrayOutputStream(); var zip = new ZipOutputStream(out); Stream<Path> files = Files.walk(dir)) {
            for (Path f : files.filter(Files::isRegularFile).toList()) {
                zip.putNextEntry(new ZipEntry("clinic/" + dir.relativize(f).toString().replace('\\', '/')));
                Files.copy(f, zip);
                zip.closeEntry();
            }
            zip.finish();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
