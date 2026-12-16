package dev.codeatlas.graph;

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
import java.util.List;
import java.util.Map;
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
 * M6: endpoints, request flow and dependency structure of the engine's {@code spring} fixture, uploaded and
 * analysed through the real pipeline. Expected values are read from the fixture sources.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ArchitectureApiIT {

    static final Path FIXTURE = Path.of("../codeatlas-analysis-engine/src/test/resources/fixtures/spring");
    static final String P = "com.acme.clinic.";

    @LocalServerPort
    int port;

    ApiClient alice;
    String base;

    @BeforeAll
    void analyse() {
        alice = ApiClient.loggedIn(port, "alice");
        var started = alice.multipart("/api/v1/projects/upload", Map.of("name", "clinic-" + UUID.randomUUID()), "archive",
                "clinic.zip", zip(FIXTURE)).json();
        base = "/api/v1/snapshots/" + started.get("snapshotId").asString();
        ApiClient.await(Duration.ofSeconds(30), () ->
                alice.get(base).json().at("/snapshot/status").asString().equals("COMPLETED"));
    }

    @Test
    void endpointsAreListedByPathWithTheirHandlers() {
        JsonNode endpoints = alice.get(base + "/endpoints").json();
        List<String> names = new ArrayList<>();
        endpoints.forEach(e -> names.add(e.get("httpMethod").asString() + " " + e.get("path").asString()));
        assertThat(names).containsExactly(
                "GET /api/owners", "POST /api/owners", "GET /api/owners/ping", "DELETE /api/owners/{?Paths.REMOVE}",
                "GET /api/owners/{id}", "PATCH /api/owners/{id}", "PUT /api/owners/{id}");

        JsonNode get = find(endpoints, "GET", "/api/owners/{id}");
        assertThat(get.at("/handler/key").asString()).isEqualTo("method:" + P + "web.OwnerController#get(long)");
        assertThat(get.at("/handler/location/startLine").asInt()).isEqualTo(28); // range starts at @GetMapping
        assertThat(get.at("/controller/name").asString()).isEqualTo("OwnerController");
        assertThat(get.get("dynamicPath").asBoolean()).isFalse();
        assertThat(find(endpoints, "POST", "/api/owners").get("consumes").asString()).isEqualTo("application/json");
        assertThat(find(endpoints, "DELETE", "/api/owners/{?Paths.REMOVE}").get("dynamicPath").asBoolean()).isTrue();
    }

    @Test
    void handlerDetailCarriesRoleAndParameters() {
        long handler = find(alice.get(base + "/endpoints").json(), "POST", "/api/owners").at("/handler/id").asLong();
        JsonNode detail = alice.get(base + "/nodes/" + handler).json();
        assertThat(detail.at("/parameters/0/name").asString()).isEqualTo("owner");
        assertThat(detail.at("/parameters/0/resolvedType").asString()).isEqualTo(P + "domain.Owner");
        assertThat(detail.at("/parameters/0/annotations/1/name").asString()).isEqualTo("RequestBody");

        JsonNode controller = alice.get(base + "/nodes/by-key?key=" + enc("type:" + P + "web.OwnerController")).json();
        assertThat(controller.get("role").asString()).isEqualTo("CONTROLLER");
        assertThat(controller.get("layer").asString()).isEqualTo("web");
    }

    @Test
    void requestShapeDescribesParametersAndBody() {
        JsonNode endpoints = alice.get(base + "/endpoints").json();

        JsonNode get = alice.get(base + "/endpoints/" + find(endpoints, "GET", "/api/owners/{id}").get("id").asLong() + "/request").json();
        assertThat(get.at("/endpoint/path").asString()).isEqualTo("/api/owners/{id}");
        assertThat(get.get("parameters")).hasSize(1);
        assertThat(get.at("/parameters/0/name").asString()).isEqualTo("id");
        assertThat(get.at("/parameters/0/in").asString()).isEqualTo("PATH");
        assertThat(get.at("/parameters/0/type").asString()).isEqualTo("long");
        assertThat(get.at("/parameters/0/required").asBoolean()).isTrue();
        assertThat(get.get("body").isNull()).isTrue();
        assertThat(get.get("notes")).isEmpty();

        JsonNode put = alice.get(base + "/endpoints/" + find(endpoints, "PUT", "/api/owners/{id}").get("id").asLong() + "/request").json();
        assertThat(put.at("/parameters/0/name").asString()).isEqualTo("id"); // @PathVariable("id")
        assertThat(put.at("/body/type").asString()).isEqualTo("Owner");
        assertThat(put.at("/body/typeNode/key").asString()).isEqualTo("type:" + P + "domain.Owner");
        assertThat(put.at("/body/fieldsKnown").asBoolean()).isTrue();
        List<String> fields = new ArrayList<>();
        put.at("/body/fields").forEach(f -> fields.add(f.get("name").asString() + ":" + f.get("type").asString()));
        assertThat(fields).containsExactly("id:Long", "pets:List<Pet>");

        JsonNode delete = alice.get(base + "/endpoints/"
                + find(endpoints, "DELETE", "/api/owners/{?Paths.REMOVE}").get("id").asLong() + "/request").json();
        assertThat(delete.at("/parameters/0/name").asString()).isEqualTo("reason");
        assertThat(delete.at("/parameters/0/in").asString()).isEqualTo("QUERY");
        assertThat(delete.at("/parameters/0/required").asBoolean()).isFalse();
        assertThat(delete.get("notes")).isEmpty(); // the unknown path is flagged by endpoint.dynamicPath

        assertThat(alice.get(base + "/endpoints/999999999/request").status()).isEqualTo(404);
    }

    @Test
    void flowFollowsCallsThroughImplementationsToTables() {
        long id = find(alice.get(base + "/endpoints").json(), "GET", "/api/owners/{id}").get("id").asLong();
        JsonNode flow = alice.get(base + "/endpoints/" + id + "/flow").json();

        List<String> nodes = new ArrayList<>();
        flow.get("nodes").forEach(n -> nodes.add(n.get("step").asInt() + ":" + n.get("name").asString()));
        assertThat(nodes).containsExactly("0:OwnerController", "1:OwnerService", "2:OwnerServiceImpl",
                "3:OwnerRepository", "4:Owner", "5:owners");

        List<String> edges = new ArrayList<>();
        Map<Long, String> names = new java.util.HashMap<>();
        flow.get("nodes").forEach(n -> names.put(n.get("id").asLong(), n.get("name").asString()));
        flow.get("edges").forEach(e -> edges.add(names.get(e.get("source").asLong()) + " -" + e.get("kind").asString() + "-> "
                + names.get(e.get("target").asLong()) + (e.get("inferred").asBoolean() ? " (inferred)" : "")));
        assertThat(edges).containsExactlyInAnyOrder(
                "OwnerController -CALLS-> OwnerService",
                "OwnerService -IMPLEMENTED_BY-> OwnerServiceImpl (inferred)",
                "OwnerServiceImpl -CALLS-> OwnerRepository (inferred)", // findById is inherited from Spring Data
                "OwnerRepository -MANAGES-> Owner",
                "Owner -MAPS_TO-> owners");
        assertThat(flow.get("truncated").asBoolean()).isFalse();
        assertThat(alice.get(base + "/endpoints/" + id + "/flow?steps=2").json().get("truncated").asBoolean()).isTrue();
        assertThat(alice.get(base + "/endpoints/" + id + "/flow?steps=99").status()).isEqualTo(400);
    }

    @Test
    void packageDependenciesHaveMetricsAndTheServiceConfigCycle() {
        JsonNode deps = alice.get(base + "/dependencies").json();
        List<String> order = new ArrayList<>();
        deps.get("units").forEach(u -> order.add(u.get("qualifiedName").asString().replace("com.acme.clinic", "~")));
        assertThat(order).containsExactlyInAnyOrder("~", "~.web", "~.service", "~.config", "~.repo", "~.domain");
        assertThat(order.indexOf("~.domain")).isLessThan(order.indexOf("~.repo"));
        assertThat(order.indexOf("~.repo")).isLessThan(order.indexOf("~.service"));
        assertThat(order.indexOf("~.service")).isLessThan(order.indexOf("~.web"));

        JsonNode cycles = deps.get("cycles");
        assertThat(cycles).hasSize(1);
        long service = unit(deps, "service").get("id").asLong();
        long config = unit(deps, "config").get("id").asLong();
        assertThat(ids(cycles.get(0).get("members"))).containsExactlyInAnyOrder(service, config);
        assertThat(ids(cycles.get(0).get("path"))).containsExactly(config, service, config);
        assertThat(unit(deps, "service").get("cycle").asInt()).isZero();
        assertThat(unit(deps, "web").get("cycle").asInt()).isEqualTo(-1);

        JsonNode domain = unit(deps, "domain"); // Owner, Pet, PetType; used by web, service, repo
        assertThat(domain.get("types").asInt()).isEqualTo(3);
        assertThat(domain.get("afferent").asInt()).isEqualTo(3);
        assertThat(domain.get("efferent").asInt()).isZero();
        assertThat(domain.get("instability").asDouble()).isZero();
        assertThat(domain.get("distance").asDouble()).isEqualTo(1.0); // concrete and stable
        JsonNode root = unit(deps, "clinic"); // ClinicApplication only: no dependencies either way
        assertThat(root.get("instability").isNull()).as("instability is undefined for an isolated unit").isTrue();
        assertThat(root.get("distance").isNull()).isTrue();
        JsonNode serviceUnit = unit(deps, "service"); // OwnerService is an interface: 1 of 3 types abstract
        assertThat(serviceUnit.get("abstractness").asDouble()).isEqualTo(0.333);

        JsonNode cell = null;
        for (JsonNode c : deps.get("cells")) {
            if (c.get("source").asLong() == config && c.get("target").asLong() == service) {
                cell = c;
            }
        }
        assertThat(cell).isNotNull();
        assertThat(cell.get("inCycle").asBoolean()).isTrue();
        assertThat(cell.at("/kinds/INJECTS").asInt()).isEqualTo(1); // AppConfig's @Bean method receives OwnerService
    }

    @Test
    void dependencyEvidenceListsTheRelationshipsBehindACell() {
        JsonNode deps = alice.get(base + "/dependencies").json();
        long service = unit(deps, "service").get("id").asLong();
        long config = unit(deps, "config").get("id").asLong();
        JsonNode evidence = alice.get(base + "/dependencies/evidence?source=" + service + "&target=" + config).json();
        assertThat(evidence.get("total").asLong()).isPositive();
        assertThat(evidence.get("items").toString()).contains("\"key\":\"type:" + P + "config.DomainService\"")
                .contains("AuditLog.java");
    }

    @Test
    void typeLevelCanBeScopedAndModuleLevelWorks() {
        JsonNode deps = alice.get(base + "/dependencies").json();
        long domain = unit(deps, "domain").get("id").asLong();
        JsonNode types = alice.get(base + "/dependencies?level=TYPE&scope=" + domain).json();
        List<String> names = new ArrayList<>();
        types.get("units").forEach(u -> names.add(u.get("name").asString()));
        assertThat(names).containsExactlyInAnyOrder("Owner", "Pet", "PetType");
        assertThat(types.get("cycles")).hasSize(1); // Owner <-> Pet (bidirectional association)

        assertThat(alice.get(base + "/dependencies?level=MODULE").json().get("units")).hasSize(1);
        assertThat(alice.get(base + "/dependencies?level=TYPE&scope=" + find(alice.get(base + "/endpoints").json(),
                "GET", "/api/owners").at("/handler/id").asLong()).status()).isEqualTo(400); // not a module/package
    }

    @Test
    void anotherUserCannotReadTheArchitecture() {
        ApiClient mallory = ApiClient.loggedIn(port, "mallory");
        assertThat(mallory.get(base + "/endpoints").status()).isEqualTo(404);
        assertThat(mallory.get(base + "/dependencies").status()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ helpers

    static JsonNode find(JsonNode endpoints, String method, String path) {
        for (JsonNode e : endpoints) {
            if (e.get("httpMethod").asString().equals(method) && e.get("path").asString().equals(path)) {
                return e;
            }
        }
        throw new AssertionError("no endpoint " + method + " " + path);
    }

    static JsonNode unit(JsonNode deps, String lastSegment) {
        for (JsonNode u : deps.get("units")) {
            if (u.get("qualifiedName").asString().endsWith("." + lastSegment)) {
                return u;
            }
        }
        throw new AssertionError("no unit " + lastSegment);
    }

    static List<Long> ids(JsonNode array) {
        List<Long> ids = new ArrayList<>();
        array.forEach(n -> ids.add(n.asLong()));
        return ids;
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    static byte[] zip(Path root) {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes); Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                zip.putNextEntry(new ZipEntry("clinic/" + root.relativize(file).toString().replace('\\', '/')));
                zip.write(Files.readAllBytes(file));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
