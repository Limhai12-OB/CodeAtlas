package dev.codeatlas.security;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * M9 security review: every operation in the published API contract is called with another user's real ids
 * (must never succeed) and anonymously (must be refused). Driven by the contract, so endpoints added later
 * are covered automatically; an unknown path parameter fails the test until it is mapped here.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthorizationMatrixIT {

    static final Path FIXTURE = Path.of("../codeatlas-analysis-engine/src/test/resources/fixtures/spring");
    /** Reachable without a session by design. */
    static final Set<String> PUBLIC = Set.of("GET /api/v1/auth/csrf", "POST /api/v1/auth/login", "POST /api/v1/auth/register");
    /** Multipart uploads: checked separately below with a real archive. */
    static final Set<String> MULTIPART = Set.of("POST /api/v1/projects/upload", "POST /api/v1/projects/{projectId}/analyses/upload");

    @LocalServerPort
    int port;

    ApiClient alice;
    ApiClient mallory;
    final Map<String, String> ids = new LinkedHashMap<>();
    String nodeKey;
    JsonNode contract;

    @BeforeAll
    void aliceOwnsAnAnalysedProject() {
        alice = ApiClient.loggedIn(port, "alice");
        mallory = ApiClient.loggedIn(port, "mallory");
        var started = alice.multipart("/api/v1/projects/upload", Map.of("name", "private-" + UUID.randomUUID()), "archive",
                "clinic.zip", zip()).json();
        String snapshot = started.get("snapshotId").asString();
        String base = "/api/v1/snapshots/" + snapshot;
        ApiClient.await(Duration.ofSeconds(30), () -> alice.get(base).json().at("/snapshot/status").asString().equals("COMPLETED"));
        ids.put("projectId", started.get("projectId").asString());
        ids.put("snapshotId", snapshot);
        nodeKey = "type:com.acme.clinic.web.OwnerController";
        ids.put("nodeId", alice.get(base + "/nodes/by-key?key=" + enc(nodeKey)).json().get("id").asString());
        ids.put("endpointId", alice.get(base + "/endpoints").json().get(0).get("id").asString());
        JsonNode issues = alice.get(base + "/issues").json().get("items");
        ids.put("issueId", issues.isEmpty() ? "0000000000000000" : issues.get(0).get("id").asString());
        ids.put("runId", UUID.randomUUID().toString()); // mallory is refused at the snapshot, before the run is looked up
        ids.put("sessionId", alice.post(base + "/chat/sessions", "{}").json().get("id").asString());
        contract = alice.get("/api/v1/openapi.json").json();
    }

    record Operation(String method, String template, String url, String body) {
        String name() {
            return method + " " + template;
        }
    }

    List<Operation> operations() {
        List<Operation> ops = new ArrayList<>();
        contract.get("paths").properties().forEach(path -> path.getValue().properties().forEach(op -> {
            String method = op.getKey().toUpperCase();
            if (!Set.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(method)) {
                return;
            }
            String url = path.getKey();
            for (var param : iterable(op.getValue().path("parameters"))) {
                String name = param.get("name").asString();
                if (param.get("in").asString().equals("path")) {
                    assertThat(ids).as("unmapped path parameter {%s} in %s %s", name, method, path.getKey()).containsKey(name);
                    url = url.replace("{" + name + "}", ids.get(name));
                }
            }
            List<String> query = new ArrayList<>();
            for (var param : iterable(op.getValue().path("parameters"))) {
                if (param.get("in").asString().equals("query") && param.path("required").asBoolean(false)) {
                    String name = param.get("name").asString();
                    query.add(name + "=" + enc(switch (name) {
                        case "q" -> "owner";
                        case "path" -> "pom.xml";
                        case "key" -> nodeKey;
                        case "source", "target" -> ids.get("nodeId");
                        default -> "1";
                    }));
                }
            }
            if (!query.isEmpty()) {
                url += "?" + String.join("&", query);
            }
            String body = method.equals("GET") || method.equals("DELETE") ? null
                    : path.getKey().endsWith("/messages") ? "{\"content\":\"What does OwnerController do?\"}"
                    : method.equals("PATCH") ? "{\"name\":\"stolen\",\"aiExternalConsent\":true}" : "{}";
            ops.add(new Operation(method, path.getKey(), url, body));
        }));
        return ops;
    }

    @Test
    void anotherUserCanNeverReachAliceData() {
        List<String> violations = new ArrayList<>();
        int checked = 0;
        for (Operation op : operations()) {
            if (PUBLIC.contains(op.name()) || MULTIPART.contains(op.name()) || !op.template().contains("{")) {
                continue;
            }
            ApiClient.Response r = call(mallory, op);
            checked++;
            if (r.status() != 404 && r.status() != 403) {
                violations.add(op.name() + " -> " + r.status());
            }
        }
        assertThat(violations).as("operations that did not refuse another user").isEmpty();
        assertThat(checked).isGreaterThanOrEqualTo(28);

        // Alice's data is unchanged and still hers.
        JsonNode project = alice.get("/api/v1/projects/" + ids.get("projectId")).json();
        assertThat(project.get("name").asString()).startsWith("private-");
        assertThat(project.get("aiExternalConsent").asBoolean()).isFalse();
        assertThat(alice.get("/api/v1/snapshots/" + ids.get("snapshotId") + "/chat/sessions/" + ids.get("sessionId")).status())
                .isEqualTo(200);
        // Collections without ids are scoped to the caller.
        assertThat(mallory.get("/api/v1/projects").body()).doesNotContain(ids.get("projectId"));
    }

    @Test
    void anonymousCallersAreRefusedEverywhereButSignIn() {
        ApiClient anonymous = new ApiClient(port);
        anonymous.refreshCsrf(); // a session with a CSRF token, but no login
        List<String> violations = new ArrayList<>();
        for (Operation op : operations()) {
            if (PUBLIC.contains(op.name())) {
                continue;
            }
            int status = call(anonymous, op).status();
            if (status != 401 && status != 403) {
                violations.add(op.name() + " -> " + status);
            }
        }
        assertThat(violations).as("operations reachable without signing in").isEmpty();
    }

    @Test
    void mutationsWithoutCsrfTokenAreRejected() {
        var r = alice.post("/api/v1/snapshots/" + ids.get("snapshotId") + "/chat/sessions", "{}", false);
        assertThat(r.status()).isEqualTo(403);
    }

    @Test
    void uploadsIntoSomeoneElsesProjectAreRefused() {
        var r = mallory.multipart("/api/v1/projects/" + ids.get("projectId") + "/analyses/upload", Map.of(), "archive", "x.zip", zip());
        assertThat(r.status()).isIn(403, 404);
    }

    @Test
    void theContractCoversEveryOperationThisTestKnows() {
        assertThat(operations()).hasSizeGreaterThanOrEqualTo(35);
    }

    ApiClient.Response call(ApiClient client, Operation op) {
        return switch (op.method()) {
            case "GET" -> client.get(op.url());
            case "POST" -> client.post(op.url(), op.body());
            case "PATCH" -> client.patch(op.url(), op.body());
            case "DELETE" -> client.delete(op.url());
            default -> throw new IllegalStateException(op.method());
        };
    }

    static Iterable<JsonNode> iterable(JsonNode array) {
        List<JsonNode> list = new ArrayList<>();
        array.forEach(list::add);
        return list;
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    static byte[] zip() {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes); Stream<Path> files = Files.walk(FIXTURE)) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                zip.putNextEntry(new ZipEntry("clinic/" + FIXTURE.relativize(file).toString().replace('\\', '/')));
                zip.write(Files.readAllBytes(file));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
