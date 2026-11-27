package dev.codeatlas.analysis;

import static dev.codeatlas.support.ApiClient.await;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.StubGitHub;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AnalysisFlowIT {

    static final Duration TIMEOUT = Duration.ofSeconds(20);
    static final Map<String, String> SHOP = sampleProject();

    @LocalServerPort
    int port;

    ApiClient alice;

    @BeforeEach
    void setUp() {
        alice = ApiClient.loggedIn(port, "alice");
    }

    // ------------------------------------------------------------------ ZIP

    @Nested
    class ZipImport {

        @Test
        void importsAndInventoriesAMavenMultiModuleProject() {
            JsonNode started = importZip(alice, "shop", zip("shop-main/", SHOP)).json();
            String snapshotId = started.get("snapshotId").asString();
            String projectId = started.get("projectId").asString();

            JsonNode detail = awaitTerminal(alice, snapshotId);

            assertThat(detail.at("/snapshot/status").asString()).isEqualTo("COMPLETED");
            assertThat(detail.at("/snapshot/sourceLabel").asString()).isEqualTo("shop.zip");
            assertThat(names(detail.at("/snapshot/stages"))).containsExactly("EXTRACT", "INVENTORY", "PARSE", "RESOLVE", "FRAMEWORKS", "PERSIST");
            JsonNode summary = detail.get("summary");
            assertThat(summary.get("buildSystem").asString()).isEqualTo("MAVEN");
            assertThat(summary.at("/totals/javaSourceFiles").asLong()).isEqualTo(3);
            assertThat(summary.at("/totals/javaTestFiles").asLong()).isEqualTo(1);
            assertThat(names(summary.get("modules"), "name")).containsExactly("shop", "billing", "orders");
            assertThat(names(summary.get("sourceRoots"), "path"))
                    .containsExactly("billing/src/main/java", "orders/src/main/java", "orders/src/test/java");
            assertThat(names(summary.get("stagesCompleted"))).containsExactly("INVENTORY", "PARSE", "RESOLVE", "FRAMEWORKS");
            assertThat(detail.at("/metrics/archiveEntries").asLong()).isPositive();

            JsonNode code = detail.get("code");
            assertThat(code.get("filesParsed").asInt()).isEqualTo(4);
            assertThat(code.at("/calls/resolved").asLong()).as("new OrderService() + service.place()").isEqualTo(2);
            assertThat(code.at("/calls/unresolved").asLong()).isZero();
            assertThat(code.at("/calls/classifiedPercent").asDouble()).isEqualTo(100.0);
            assertThat(names(code.get("nodes"), "kind")).contains("MODULE", "PACKAGE", "CLASS", "METHOD", "FIELD");
            assertThat(code.get("hotspots").get(0).get("name").asString()).isEqualTo("OrderService");
            assertThat(detail.at("/metrics/graphEdges").asLong()).isPositive();

            JsonNode project = alice.get("/api/v1/projects/" + projectId).json();
            assertThat(project.get("sourceType").asString()).isEqualTo("ZIP");
            assertThat(project.at("/latestAnalysis/status").asString()).isEqualTo("COMPLETED");

            // Uploaded archive and job workspace are deleted once the run ends.
            assertThat(listFiles(TestcontainersConfiguration.storageRoot().resolve("uploads").resolve(projectId))).isEmpty();
            await(Duration.ofSeconds(5), () -> listFiles(TestcontainersConfiguration.storageRoot().resolve("workspaces")).isEmpty());
        }

        @Test
        void reanalysingAZipProjectRequiresANewUpload() {
            JsonNode started = importZip(alice, "shop", zip("", SHOP)).json();
            String projectId = started.get("projectId").asString();
            awaitTerminal(alice, started.get("snapshotId").asString());

            assertThat(alice.post("/api/v1/projects/" + projectId + "/analyses", "{}").status()).isEqualTo(400);

            var again = alice.multipart("/api/v1/projects/" + projectId + "/analyses/upload", Map.of(), "archive",
                    "v2.zip", zip("", SHOP));
            assertThat(again.status()).isEqualTo(202);
            JsonNode detail = awaitTerminal(alice, again.json().get("snapshotId").asString());
            assertThat(detail.at("/snapshot/status").asString()).isEqualTo("COMPLETED");
            assertThat(alice.get("/api/v1/projects/" + projectId + "/analyses").json().size()).isEqualTo(2);
        }

        @Test
        void hostileArchiveFailsTheAnalysisWithAClearReason() {
            byte[] slip = zip("", Map.of("ok.txt", "ok", "../evil.txt", "pwned"));
            JsonNode started = importZip(alice, "slip", slip).json();

            JsonNode detail = awaitTerminal(alice, started.get("snapshotId").asString());

            assertThat(detail.at("/snapshot/status").asString()).isEqualTo("FAILED");
            assertThat(detail.at("/snapshot/errorMessage").asString())
                    .isEqualTo("Archive rejected: entry '../evil.txt' escapes the extraction directory");
            assertThat(detail.get("summary").isNull()).isTrue();
            assertThat(detail.get("code").isNull()).isTrue();
            assertThat(TestcontainersConfiguration.storageRoot().resolve("evil.txt")).doesNotExist();
        }

        @Test
        void nonZipUploadIsRejectedUpFront() {
            var res = importZip(alice, "notzip", "just text".getBytes(StandardCharsets.UTF_8));
            assertThat(res.status()).isEqualTo(400);
            assertThat(res.json().get("detail").asString()).isEqualTo("Only .zip archives are supported");
            assertThat(alice.get("/api/v1/projects").json().size()).as("no half-created project").isZero();
        }
    }

    // ------------------------------------------------------------------ GitHub

    @Nested
    class GitHubImport {

        @Test
        void resolvesTheDefaultBranchToACommitAndInventoriesIt() {
            String sha = registerRepo("acme", "shop-" + suffix(), false, 0);
            String projectId = createGitHubProject(alice, "https://github.com/" + lastRepo + ".git");

            var start = alice.post("/api/v1/projects/" + projectId + "/analyses", null);
            assertThat(start.status()).isEqualTo(202);
            JsonNode detail = awaitTerminal(alice, start.json().get("snapshotId").asString());

            assertThat(detail.at("/snapshot/status").asString()).isEqualTo("COMPLETED");
            assertThat(detail.at("/snapshot/commitSha").asString()).isEqualTo(sha);
            assertThat(detail.at("/snapshot/ref").asString()).isEqualTo("main");
            assertThat(names(detail.at("/snapshot/stages"))).containsExactly("FETCH", "EXTRACT", "INVENTORY", "PARSE", "RESOLVE", "FRAMEWORKS", "PERSIST");
            assertThat(detail.at("/summary/totals/javaSourceFiles").asLong()).isEqualTo(3);
            assertThat(alice.get("/api/v1/projects/" + projectId).json().get("repositoryUrl").asString())
                    .isEqualTo("https://github.com/" + lastRepo);
        }

        @Test
        void unknownBranchFails() {
            registerRepo("acme", "shop-" + suffix(), false, 0);
            String projectId = createGitHubProject(alice, "https://github.com/" + lastRepo);

            var start = alice.post("/api/v1/projects/" + projectId + "/analyses", "{\"ref\":\"does-not-exist\"}");
            JsonNode detail = awaitTerminal(alice, start.json().get("snapshotId").asString());

            assertThat(detail.at("/snapshot/status").asString()).isEqualTo("FAILED");
            assertThat(detail.at("/snapshot/errorMessage").asString()).contains("'does-not-exist' was not found");
        }

        @Test
        void missingRepositoryFails() {
            String projectId = createGitHubProject(alice, "https://github.com/acme/nothing-here-" + suffix());
            var start = alice.post("/api/v1/projects/" + projectId + "/analyses", null);
            JsonNode detail = awaitTerminal(alice, start.json().get("snapshotId").asString());
            assertThat(detail.at("/snapshot/errorMessage").asString()).contains("was not found or is not public");
        }

        @Test
        void privateRepositoriesAreRefused() {
            registerRepo("acme", "secret-" + suffix(), true, 0);
            String projectId = createGitHubProject(alice, "https://github.com/" + lastRepo);
            var start = alice.post("/api/v1/projects/" + projectId + "/analyses", null);
            JsonNode detail = awaitTerminal(alice, start.json().get("snapshotId").asString());
            assertThat(detail.at("/snapshot/errorMessage").asString()).isEqualTo("Private repositories are not supported yet");
        }

        @Test
        void invalidRepositoryUrlIsRejectedAtCreation() {
            var res = alice.post("/api/v1/projects", """
                    {"name":"bad","sourceType":"GITHUB","repositoryUrl":"https://evil.example/acme/shop"}""");
            assertThat(res.status()).isEqualTo(400);
            assertThat(res.json().get("type").asString()).isEqualTo("urn:codeatlas:problem:invalid-repository-url");
        }
    }

    // ------------------------------------------------------------------ job control

    @Nested
    class JobControl {

        @Test
        void runningAnalysisCanBeCancelledMidDownload() {
            registerRepo("acme", "slow-" + suffix(), false, 50);
            String projectId = createGitHubProject(alice, "https://github.com/" + lastRepo);
            String snapshotId = alice.post("/api/v1/projects/" + projectId + "/analyses", null).json()
                    .get("snapshotId").asString();

            await(TIMEOUT, () -> {
                JsonNode s = alice.get("/api/v1/snapshots/" + snapshotId).json().get("snapshot");
                return s.get("status").asString().equals("RUNNING") && "FETCH".equals(s.at("/progress/stage").asString());
            });
            var cancel = alice.post("/api/v1/snapshots/" + snapshotId + "/cancel", null);
            assertThat(cancel.status()).isEqualTo(202);
            assertThat(cancel.json().get("cancelRequested").asBoolean()).isTrue();

            JsonNode detail = awaitTerminal(alice, snapshotId);
            assertThat(detail.at("/snapshot/status").asString()).isEqualTo("CANCELLED");
            assertThat(alice.post("/api/v1/snapshots/" + snapshotId + "/cancel", null).status())
                    .as("already finished").isEqualTo(409);
        }

        @Test
        void onlyOneActiveAnalysisPerProject() {
            registerRepo("acme", "slow-" + suffix(), false, 50);
            String projectId = createGitHubProject(alice, "https://github.com/" + lastRepo);
            String first = alice.post("/api/v1/projects/" + projectId + "/analyses", null).json().get("snapshotId").asString();

            var second = alice.post("/api/v1/projects/" + projectId + "/analyses", null);

            assertThat(second.status()).isEqualTo(409);
            assertThat(second.json().get("type").asString()).isEqualTo("urn:codeatlas:problem:analysis-in-progress");
            alice.post("/api/v1/snapshots/" + first + "/cancel", null);
            awaitTerminal(alice, first);
        }

        @Test
        void eventsStreamDeliversProgressAndEndsWithTheTerminalState() {
            JsonNode started = importZip(alice, "streamed", zip("", SHOP)).json();
            String snapshotId = started.get("snapshotId").asString();

            List<String> lines = alice.sseLines("/api/v1/snapshots/" + snapshotId + "/events", TIMEOUT);

            List<String> data = lines.stream().filter(l -> l.startsWith("data:")).toList();
            assertThat(lines).contains("event:snapshot");
            assertThat(data).isNotEmpty();
            assertThat(data.getLast()).contains("\"status\":\"COMPLETED\"").contains(snapshotId);
        }
    }

    // ------------------------------------------------------------------ local + isolation + lifecycle

    @Nested
    class LocalAndLifecycle {

        @Test
        void localDirectoryInsideAllowedRootIsAnalysedInPlace() throws IOException {
            Path dir = TestcontainersConfiguration.LOCAL_ROOT.resolve("shop-" + suffix());
            for (Map.Entry<String, String> f : SHOP.entrySet()) {
                Path p = dir.resolve(f.getKey());
                Files.createDirectories(p.getParent());
                Files.writeString(p, f.getValue());
            }
            var created = alice.post("/api/v1/projects", """
                    {"name":"local-%s","sourceType":"LOCAL","localPath":"%s"}""".formatted(suffix(), dir));
            assertThat(created.status()).isEqualTo(201);
            String projectId = created.json().get("id").asString();

            var start = alice.post("/api/v1/projects/" + projectId + "/analyses", null);
            JsonNode detail = awaitTerminal(alice, start.json().get("snapshotId").asString());

            assertThat(detail.at("/snapshot/status").asString()).isEqualTo("COMPLETED");
            assertThat(detail.at("/summary/totals/javaSourceFiles").asLong()).isEqualTo(3);
            assertThat(dir.resolve("pom.xml")).as("in-place analysis leaves sources untouched").exists();
        }

        @Test
        void localDirectoryOutsideAllowedRootsIsRefused() {
            var res = alice.post("/api/v1/projects", """
                    {"name":"etc","sourceType":"LOCAL","localPath":"/etc"}""");
            assertThat(res.status()).isEqualTo(400);
            assertThat(res.json().get("type").asString()).isEqualTo("urn:codeatlas:problem:local-not-allowed");

            var traversal = alice.post("/api/v1/projects", """
                    {"name":"escape","sourceType":"LOCAL","localPath":"%s/../.."}""".formatted(TestcontainersConfiguration.LOCAL_ROOT));
            assertThat(traversal.status()).isEqualTo(400);
        }

        @Test
        void otherUsersCannotSeeOrControlAnalyses() {
            JsonNode started = importZip(alice, "private-shop", zip("", SHOP)).json();
            String snapshotId = started.get("snapshotId").asString();
            String projectId = started.get("projectId").asString();
            ApiClient bob = ApiClient.loggedIn(port, "bob");

            assertThat(bob.get("/api/v1/snapshots/" + snapshotId).status()).isEqualTo(404);
            assertThat(bob.get("/api/v1/snapshots/" + snapshotId + "/events").status()).isEqualTo(404);
            assertThat(bob.post("/api/v1/snapshots/" + snapshotId + "/cancel", null).status()).isEqualTo(404);
            assertThat(bob.get("/api/v1/projects/" + projectId).status()).isEqualTo(404);
            assertThat(bob.get("/api/v1/projects/" + projectId + "/analyses").status()).isEqualTo(404);
            assertThat(bob.post("/api/v1/projects/" + projectId + "/analyses", null).status()).isEqualTo(404);
            assertThat(bob.patch("/api/v1/projects/" + projectId, "{\"name\":\"mine\"}").status()).isEqualTo(404);
            assertThat(bob.delete("/api/v1/projects/" + projectId).status()).isEqualTo(404);
            awaitTerminal(alice, snapshotId);
        }

        @Test
        void projectCanBeRenamedAndDeleted() {
            registerRepo("acme", "lifecycle-" + suffix(), false, 0);
            String projectId = createGitHubProject(alice, "https://github.com/" + lastRepo);

            var renamed = alice.patch("/api/v1/projects/" + projectId,
                    "{\"name\":\"Renamed\",\"description\":\"Core shop\",\"defaultBranch\":\"develop\"}");
            assertThat(renamed.status()).isEqualTo(200);
            assertThat(renamed.json().get("name").asString()).isEqualTo("Renamed");
            assertThat(renamed.json().get("defaultBranch").asString()).isEqualTo("develop");

            String snapshotId = alice.post("/api/v1/projects/" + projectId + "/analyses", "{\"ref\":\"main\"}").json()
                    .get("snapshotId").asString();
            awaitTerminal(alice, snapshotId);

            assertThat(alice.delete("/api/v1/projects/" + projectId).status()).isEqualTo(204);
            assertThat(alice.get("/api/v1/projects/" + projectId).status()).isEqualTo(404);
            assertThat(alice.get("/api/v1/snapshots/" + snapshotId).status()).isEqualTo(404);
        }

        @Test
        void duplicateProjectNamesAreRejected() {
            registerRepo("acme", "dup-" + suffix(), false, 0);
            String body = """
                    {"name":"same","sourceType":"GITHUB","repositoryUrl":"https://github.com/%s"}""".formatted(lastRepo);
            assertThat(alice.post("/api/v1/projects", body).status()).isEqualTo(201);
            var dup = alice.post("/api/v1/projects", body);
            assertThat(dup.status()).isEqualTo(409);
            assertThat(dup.json().get("type").asString()).isEqualTo("urn:codeatlas:problem:project-name-taken");
        }
    }

    // ------------------------------------------------------------------ helpers

    String lastRepo;

    String registerRepo(String owner, String name, boolean isPrivate, long delayPerChunkMs) {
        String sha = UUID.randomUUID().toString().replace("-", "") + "00000000";
        lastRepo = owner + "/" + name;
        Map<String, String> files = new LinkedHashMap<>(SHOP);
        if (delayPerChunkMs > 0) {
            // Incompressible padding so the slow download spans many chunks.
            byte[] noise = new byte[200_000];
            new java.util.Random(7).nextBytes(noise);
            files.put("assets/noise.txt", java.util.Base64.getEncoder().encodeToString(noise));
        }
        byte[] tarball = StubGitHub.tarball(owner + "-" + name + "-" + sha.substring(0, 7), files);
        StubGitHub.INSTANCE.register(lastRepo, new StubGitHub.Repo("main", isPrivate, sha, tarball, delayPerChunkMs));
        return sha;
    }

    static String createGitHubProject(ApiClient client, String url) {
        var res = client.post("/api/v1/projects", """
                {"name":"gh-%s","sourceType":"GITHUB","repositoryUrl":"%s"}""".formatted(suffix(), url));
        assertThat(res.status()).as(res.body()).isEqualTo(201);
        return res.json().get("id").asString();
    }

    static ApiClient.Response importZip(ApiClient client, String name, byte[] zip) {
        return client.multipart("/api/v1/projects/upload", Map.of("name", name + "-" + suffix()), "archive",
                "shop.zip", zip);
    }

    static JsonNode awaitTerminal(ApiClient client, String snapshotId) {
        JsonNode[] last = new JsonNode[1];
        await(TIMEOUT, () -> {
            last[0] = client.get("/api/v1/snapshots/" + snapshotId).json();
            return List.of("COMPLETED", "FAILED", "CANCELLED").contains(last[0].at("/snapshot/status").asString());
        });
        return last[0];
    }

    static byte[] zip(String prefix, Map<String, String> files) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> f : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(prefix + f.getKey()));
                zip.write(f.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }

    static Map<String, String> sampleProject() {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("pom.xml", "<project><artifactId>shop</artifactId><modules><module>orders</module>"
                + "<module>billing</module></modules></project>");
        files.put("orders/pom.xml", "<project><artifactId>orders</artifactId></project>");
        files.put("orders/src/main/java/com/acme/orders/OrderController.java", """
                package com.acme.orders;

                class OrderController {
                    private final OrderService service = new OrderService();

                    void place() {
                        service.place("sku-1");
                    }
                }
                """);
        files.put("orders/src/main/java/com/acme/orders/OrderService.java", """
                package com.acme.orders;

                class OrderService {
                    void place(String sku) {
                    }
                }
                """);
        files.put("orders/src/test/java/com/acme/orders/OrderServiceTest.java", "class OrderServiceTest {}");
        files.put("orders/src/main/resources/application.yml", "server.port: 8080");
        files.put("billing/pom.xml", "<project><artifactId>billing</artifactId></project>");
        files.put("billing/src/main/java/com/acme/billing/Invoice.java", "class Invoice {}");
        files.put("README.md", "# Shop");
        files.put("target/classes/Stale.class", "binary");
        return files;
    }

    static List<String> names(JsonNode array) {
        return array.valueStream().map(JsonNode::asString).toList();
    }

    static List<String> names(JsonNode array, String field) {
        return array.valueStream().map(n -> n.get(field).asString()).toList();
    }

    static List<Path> listFiles(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.toList();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
