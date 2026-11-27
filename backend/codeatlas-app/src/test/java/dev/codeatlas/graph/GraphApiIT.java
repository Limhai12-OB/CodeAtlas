package dev.codeatlas.graph;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/** M4: the persisted graph and sources, read back through the API (one analysed project shared by all tests). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GraphApiIT {

    static final String PKG = "com.acme.billing";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    ApiClient alice;
    String snapshot;
    String base;

    @BeforeAll
    void analyse() {
        alice = ApiClient.loggedIn(port, "alice");
        var started = alice.multipart("/api/v1/projects/upload", Map.of("name", "billing-" + UUID.randomUUID()), "archive",
                "billing.zip", zip(project())).json();
        snapshot = started.get("snapshotId").asString();
        base = "/api/v1/snapshots/" + snapshot;
        ApiClient.await(Duration.ofSeconds(30), () ->
                alice.get(base).json().at("/snapshot/status").asString().equals("COMPLETED"));
    }

    // ------------------------------------------------------------------ tree and nodes

    @Test
    void treeWalksModulePackageTypeMembers() {
        JsonNode roots = alice.get(base + "/tree").json();
        assertThat(roots).hasSize(1);
        assertThat(roots.get(0).get("kind").asString()).isEqualTo("MODULE");
        assertThat(roots.get(0).get("name").asString()).isEqualTo("billing");

        JsonNode packages = children(roots.get(0));
        assertThat(names(packages)).containsExactly(PKG);

        JsonNode types = children(packages.get(0));
        assertThat(names(types)).containsExactly("Invoice", "InvoiceController", "InvoiceRepository", "InvoiceService",
                "InvoiceServiceImpl");

        JsonNode members = children(find(types, "InvoiceServiceImpl"));
        assertThat(kinds(members)).containsExactly("FIELD", "CONSTRUCTOR", "METHOD", "METHOD"); // IDE outline order
        JsonNode method = find(members, "total");
        assertThat(method.at("/location/path").asString()).isEqualTo("src/main/java/com/acme/billing/InvoiceServiceImpl.java");
        assertThat(method.at("/location/startLine").asInt()).as("range starts at @Override").isEqualTo(18);
    }

    @Test
    void nodeDetailHasAncestorsAnnotationsAndRelationCounts() {
        long id = byKey("type:" + PKG + ".InvoiceController").get("id").asLong();
        JsonNode detail = alice.get(base + "/nodes/" + id).json();

        assertThat(names(detail.get("ancestors"))).containsExactly("billing", PKG);
        assertThat(detail.get("annotations").get(0).get("qualifiedName").asString())
                .isEqualTo("org.springframework.web.bind.annotation.RestController");
        assertThat(detail.get("modifiers").toString()).contains("public");
        assertThat(detail.at("/attributes/test").asString()).isEqualTo("false");
        assertThat(detail.get("outgoing").toString()).contains("IMPORTS");
        // Counts roll up the class's members: the call made by total(long) belongs to the controller too.
        assertThat(detail.get("outgoing").toString()).contains("CALLS");
    }

    @Test
    void typeRelationsIncludeTheirMembersWithVia() {
        long controller = byKey("type:" + PKG + ".InvoiceController").get("id").asLong();
        JsonNode calls = alice.get(base + "/nodes/" + controller + "/relations?kinds=CALLS").json();
        assertThat(calls.get("total").asLong()).isEqualTo(1);
        assertThat(calls.at("/items/0/node/key").asString()).isEqualTo("method:" + PKG + ".InvoiceService#total(long)");
        assertThat(calls.at("/items/0/via/name").asString()).isEqualTo("total");

        // Relationships internal to the node (constructor -> own field type etc.) are excluded; own ones have no via.
        JsonNode imports = alice.get(base + "/nodes/" + controller + "/relations?kinds=IMPORTS").json();
        assertThat(imports.at("/items/0/via").isNull()).isTrue();

        long pkg = byKey("type:" + PKG + ".InvoiceController").get("parentId").asLong();
        JsonNode packageOut = alice.get(base + "/nodes/" + pkg + "/relations?direction=out").json();
        assertThat(packageOut.get("items").toString()).as("only edges leaving the package")
                .doesNotContain("\"key\":\"type:" + PKG + ".InvoiceService\"");
    }

    @Test
    void nodeLookupByStableKey() {
        JsonNode node = byKey("method:" + PKG + ".InvoiceServiceImpl#total(long)");
        assertThat(node.get("kind").asString()).isEqualTo("METHOD");
        assertThat(alice.get(base + "/nodes/by-key?key=" + enc("type:does.not.Exist")).status()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ explorer projection

    @Test
    void projectionExpandsLevelByLevel() {
        JsonNode module = alice.get(base + "/tree").json().get(0);
        JsonNode collapsed = alice.post(base + "/graph/view", "{\"expanded\":[]}").json();
        assertThat(names(collapsed.get("nodes"))).containsExactly("billing");

        long moduleId = module.get("id").asLong();
        long pkgId = children(module).get(0).get("id").asLong();
        JsonNode types = alice.post(base + "/graph/view", "{\"expanded\":[" + moduleId + "," + pkgId + "]}").json();
        assertThat(names(types.get("nodes"))).containsExactly("billing", PKG, "Invoice", "InvoiceController",
                "InvoiceRepository", "InvoiceService", "InvoiceServiceImpl");
        long controller = find(types.get("nodes"), "InvoiceController").get("id").asLong();
        long service = find(types.get("nodes"), "InvoiceService").get("id").asLong();
        JsonNode edge = types.get("edges").valueStream()
                .filter(e -> e.get("source").asLong() == controller && e.get("target").asLong() == service)
                .findFirst().orElseThrow();
        assertThat(edge.at("/kinds/CALLS").asInt()).isEqualTo(1);
        assertThat(edge.get("resolved").asInt()).isPositive();
        assertThat(types.get("truncated").asBoolean()).isFalse();

        JsonNode withLibraries = alice.post(base + "/graph/view",
                "{\"expanded\":[" + moduleId + "," + pkgId + "],\"includeExternal\":true}").json();
        assertThat(withLibraries.get("nodes").toString()).contains("\"kind\":\"LIBRARY\"", "org.springframework");

        assertThat(alice.post(base + "/graph/view", "{\"expanded\":[],\"edgeKinds\":[\"TELEPORTS\"]}").status())
                .isEqualTo(400);
        assertThat(alice.post(base + "/graph/view", "{\"expanded\":[]}", false).status()).as("CSRF required").isEqualTo(403);
        assertThat(ApiClient.loggedIn(port, "eve").post(base + "/graph/view", "{\"expanded\":[]}").status()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ relations

    @Test
    void outgoingCallsCarryEvidence() {
        long id = byKey("method:" + PKG + ".InvoiceController#total(long)").get("id").asLong();
        JsonNode page = alice.get(base + "/nodes/" + id + "/relations?direction=out&kinds=CALLS").json();

        assertThat(page.get("total").asLong()).isEqualTo(1);
        JsonNode call = page.get("items").get(0);
        assertThat(call.at("/node/key").asString()).isEqualTo("method:" + PKG + ".InvoiceService#total(long)");
        assertThat(call.get("resolution").asString()).isEqualTo("RESOLVED");
        assertThat(call.at("/evidence/0/path").asString()).isEqualTo("src/main/java/com/acme/billing/InvoiceController.java");
        assertThat(call.at("/evidence/0/line").asInt()).isEqualTo(18); // `return service.total(id);`
        assertThat(call.at("/evidence/0/origin").asString()).isEqualTo("method-call");
    }

    @Test
    void incomingRelationsAndLibraryTargets() {
        long service = byKey("type:" + PKG + ".InvoiceService").get("id").asLong();
        JsonNode incoming = alice.get(base + "/nodes/" + service + "/relations?direction=in").json();
        assertThat(incoming.get("items").toString()).contains("IMPLEMENTS", "InvoiceServiceImpl");

        long repo = byKey("type:" + PKG + ".InvoiceRepository").get("id").asLong();
        JsonNode extendsLib = alice.get(base + "/nodes/" + repo + "/relations?direction=out&kinds=EXTENDS").json();
        assertThat(extendsLib.at("/items/0/node/kind").asString()).isEqualTo("EXTERNAL");
        assertThat(extendsLib.at("/items/0/resolution").asString()).isEqualTo("EXTERNAL");

        long impl = byKey("method:" + PKG + ".InvoiceServiceImpl#total(long)").get("id").asLong();
        JsonNode inferred = alice.get(base + "/nodes/" + impl + "/relations?kinds=CALLS").json();
        assertThat(inferred.get("items").toString()).contains("\"resolution\":\"INFERRED\"", "findById");
    }

    @Test
    void relationsArePagedAndValidated() {
        long id = byKey("type:" + PKG + ".InvoiceController").get("id").asLong();
        JsonNode first = alice.get(base + "/nodes/" + id + "/relations?direction=out&size=1&page=0").json();
        JsonNode second = alice.get(base + "/nodes/" + id + "/relations?direction=out&size=1&page=1").json();
        assertThat(first.get("total").asLong()).isGreaterThan(1);
        assertThat(first.get("items")).hasSize(1);
        assertThat(first.at("/items/0/node/id")).isNotEqualTo(second.at("/items/0/node/id"));

        assertThat(alice.get(base + "/nodes/" + id + "/relations?kinds=TELEPORTS").status()).isEqualTo(400);
        assertThat(alice.get(base + "/nodes/" + id + "/relations?direction=sideways").status()).isEqualTo(400);
        assertThat(alice.get(base + "/nodes/" + id + "/relations?size=1000").status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ search

    @Test
    void searchRanksExactAndPrefixMatchesFirst() {
        JsonNode hits = alice.get(base + "/search?q=InvoiceService").json();
        assertThat(names(hits).subList(0, 2)).containsExactly("InvoiceService", "InvoiceServiceImpl");

        assertThat(names(alice.get(base + "/search?q=total&kinds=METHOD").json())).containsOnly("total");
        assertThat(alice.get(base + "/search?q=JpaRepository").json()).isEmpty();
        assertThat(names(alice.get(base + "/search?q=JpaRepository&includeExternal=true").json())).contains("JpaRepository");
        assertThat(alice.get(base + "/search?q=%25").json()).as("LIKE wildcards are escaped").isEmpty();
        assertThat(alice.get(base + "/search?q=").status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ sources

    @Test
    void filesAreListedLikeDirectories() {
        assertThat(names(alice.get(base + "/files").json())).containsExactly("src", "pom.xml");
        JsonNode billing = alice.get(base + "/files?dir=src/main/java/com/acme/billing").json();
        assertThat(names(billing)).contains("Invoice.java", "InvoiceController.java");
        assertThat(billing.get(0).get("lineCount").asInt()).isPositive();
    }

    @Test
    void fileContentByLineRange() {
        String path = enc("src/main/java/com/acme/billing/InvoiceController.java");
        JsonNode content = alice.get(base + "/files/content?path=" + path + "&from=16&to=18").json();
        assertThat(content.get("startLine").asInt()).isEqualTo(16);
        assertThat(content.get("endLine").asInt()).isEqualTo(18);
        assertThat(content.get("text").asString()).contains("service.total(id)");
        assertThat(content.get("text").asString().split("\n")).hasSize(3);
        assertThat(content.get("language").asString()).isEqualTo("Java");

        assertThat(alice.get(base + "/files/content?path=" + path + "&from=999").status()).isEqualTo(400);
        assertThat(alice.get(base + "/files/content?path=" + enc("../../../../etc/passwd")).status()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ isolation and lifecycle

    @Test
    void otherUsersCannotReadTheGraph() {
        ApiClient bob = ApiClient.loggedIn(port, "bob");
        long id = byKey("type:" + PKG + ".InvoiceController").get("id").asLong();
        for (String path : List.of("/tree", "/nodes/" + id, "/nodes/" + id + "/relations", "/search?q=Invoice", "/files",
                "/files/content?path=pom.xml", "/nodes/by-key?key=" + enc("type:" + PKG + ".Invoice"))) {
            assertThat(bob.get(base + path).status()).as(path).isEqualTo(404);
        }
    }

    @Test
    void nodeIdsFromAnotherSnapshotAreInvisible() {
        // Bob analyses his own project, then asks his snapshot for one of Alice's node ids.
        ApiClient bob = ApiClient.loggedIn(port, "bob2");
        String bobSnapshot = bob.multipart("/api/v1/projects/upload", Map.of("name", "bob-" + UUID.randomUUID()), "archive",
                "b.zip", zip(Map.of("src/main/java/B.java", "class B {}"))).json().get("snapshotId").asString();
        ApiClient.await(Duration.ofSeconds(30), () ->
                bob.get("/api/v1/snapshots/" + bobSnapshot).json().at("/snapshot/status").asString().equals("COMPLETED"));
        long aliceNode = byKey("type:" + PKG + ".InvoiceController").get("id").asLong();

        assertThat(bob.get("/api/v1/snapshots/" + bobSnapshot + "/nodes/" + aliceNode).status()).isEqualTo(404);
        assertThat(bob.get("/api/v1/snapshots/" + bobSnapshot + "/nodes/" + aliceNode + "/relations").status()).isEqualTo(404);
    }

    @Test
    void metricsReportPersistence() {
        JsonNode metrics = alice.get(base).json().get("metrics");
        assertThat(metrics.get("graphNodes").asLong()).isPositive();
        assertThat(metrics.get("storedFiles").asLong()).isEqualTo(6); // 5 Java files + pom.xml
        assertThat(alice.get(base).json().at("/snapshot/stages").toString()).contains("PERSIST");
    }

    @Test
    void deletingTheProjectRemovesItsGraph() {
        ApiClient carol = ApiClient.loggedIn(port, "carol");
        JsonNode started = carol.multipart("/api/v1/projects/upload", Map.of("name", "tmp-" + UUID.randomUUID()), "archive",
                "t.zip", zip(project())).json();
        String snap = started.get("snapshotId").asString();
        ApiClient.await(Duration.ofSeconds(30), () ->
                carol.get("/api/v1/snapshots/" + snap).json().at("/snapshot/status").asString().equals("COMPLETED"));
        assertThat(countRows(snap)).isPositive();

        assertThat(carol.delete("/api/v1/projects/" + started.get("projectId").asString()).status()).isEqualTo(204);
        assertThat(countRows(snap)).isZero();
    }

    // ------------------------------------------------------------------ helpers

    long countRows(String snap) {
        UUID id = UUID.fromString(snap);
        return jdbc.queryForObject("SELECT (SELECT count(*) FROM code_nodes WHERE snapshot_id = ?) "
                + "+ (SELECT count(*) FROM code_edges WHERE snapshot_id = ?) "
                + "+ (SELECT count(*) FROM source_files WHERE snapshot_id = ?)", Long.class, id, id, id);
    }

    JsonNode children(JsonNode node) {
        return alice.get(base + "/tree?parentId=" + node.get("id").asLong()).json();
    }

    JsonNode byKey(String key) {
        var res = alice.get(base + "/nodes/by-key?key=" + enc(key));
        assertThat(res.status()).as(key).isEqualTo(200);
        return res.json();
    }

    static JsonNode find(JsonNode array, String name) {
        return array.valueStream().filter(n -> n.get("name").asString().equals(name)).findFirst().orElseThrow();
    }

    static List<String> names(JsonNode array) {
        return array.valueStream().map(n -> n.get("name").asString()).toList();
    }

    static List<String> kinds(JsonNode array) {
        return array.valueStream().map(n -> n.get("kind").asString()).toList();
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    static Map<String, String> project() {
        String p = "package " + PKG + ";\n\n";
        Map<String, String> files = new LinkedHashMap<>();
        files.put("pom.xml", "<project><artifactId>billing</artifactId></project>");
        files.put("src/main/java/com/acme/billing/Invoice.java", p + """
                public record Invoice(long id, long cents) {
                }
                """);
        files.put("src/main/java/com/acme/billing/InvoiceRepository.java", p + """
                import org.springframework.data.jpa.repository.JpaRepository;

                public interface InvoiceRepository extends JpaRepository<Invoice, Long> {
                }
                """);
        files.put("src/main/java/com/acme/billing/InvoiceService.java", p + """
                public interface InvoiceService {
                    long total(long id);
                }
                """);
        files.put("src/main/java/com/acme/billing/InvoiceServiceImpl.java", p + """
                import org.springframework.stereotype.Service;

                @Service
                public class InvoiceServiceImpl implements InvoiceService {

                    private final InvoiceRepository repository;

                    public InvoiceServiceImpl(InvoiceRepository repository) {
                        this.repository = repository;
                    }

                    private long zero() {
                        return 0;
                    }

                    @Override
                    public long total(long id) {
                        return repository.findById(id).map(Invoice::cents).orElse(zero());
                    }
                }
                """);
        files.put("src/main/java/com/acme/billing/InvoiceController.java", p + """
                import org.springframework.web.bind.annotation.GetMapping;
                import org.springframework.web.bind.annotation.PathVariable;
                import org.springframework.web.bind.annotation.RestController;

                @RestController
                public class InvoiceController {

                    private final InvoiceService service;

                    public InvoiceController(InvoiceService service) {
                        this.service = service;
                    }

                    @GetMapping("/invoices/{id}/total")
                    public long total(@PathVariable long id) {
                        return service.total(id);
                    }
                }
                """);
        return files;
    }

    static byte[] zip(Map<String, String> files) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> f : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(f.getKey()));
                zip.write(f.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }
}
