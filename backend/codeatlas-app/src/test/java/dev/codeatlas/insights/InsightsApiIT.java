package dev.codeatlas.insights;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * M7: architecture issues and the report on a small project built so that each rule fires. Thresholds are
 * lowered so the project can stay small.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "codeatlas.insights.god-class-lines=10000", "codeatlas.insights.god-class-lines-alone=10000",
        "codeatlas.insights.god-class-methods-alone=6", "codeatlas.insights.fan-out=4", "codeatlas.insights.fan-in=4"})
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InsightsApiIT {

    static final String P = "com.acme.app.";

    @LocalServerPort
    int port;

    ApiClient alice;
    String base;
    JsonNode issues;

    @BeforeAll
    void analyse() {
        alice = ApiClient.loggedIn(port, "alice");
        base = upload(alice);
        issues = alice.get(base + "/issues").json();
    }

    String upload(ApiClient client) {
        var started = client.multipart("/api/v1/projects/upload", Map.of("name", "orders-" + UUID.randomUUID()), "archive",
                "orders.zip", zip(project())).json();
        String b = "/api/v1/snapshots/" + started.get("snapshotId").asString();
        ApiClient.await(Duration.ofSeconds(30), () -> client.get(b).json().at("/snapshot/status").asString().equals("COMPLETED"));
        return b;
    }

    @Test
    void eachRuleFindsWhatTheProjectContains() {
        List<String> found = new ArrayList<>();
        issues.get("items").forEach(i -> found.add(i.get("severity").asString() + " " + i.get("type").asString() + ": "
                + i.get("title").asString()));
        assertThat(found).contains(
                "MEDIUM PACKAGE_CYCLE: Packages domain and repo depend on each other",
                "MEDIUM PACKAGE_CYCLE: Packages service and web depend on each other",
                "MEDIUM LAYER_VIOLATION: OrderService (service) depends on the web layer (OrderController)",
                "MEDIUM LAYER_VIOLATION: Order (domain) depends on the persistence layer (OrderRepository)",
                "LOW LAYER_VIOLATION: OrderController uses a repository directly (OrderRepository)",
                "LOW FIELD_INJECTION: OrderService uses field injection (1 field)",
                "MEDIUM GOD_CLASS: Toolbox is large (9 lines, 7 methods)",
                "MEDIUM HIGH_COUPLING: Toolbox depends on 4 other types",
                "INFO WIDELY_USED: Order is used by 4 types");
        assertThat(found).contains("LOW TYPE_CYCLE: OrderService and OrderController depend on each other",
                "LOW TYPE_CYCLE: Order and OrderRepository depend on each other"); // Order.reload uses the repository
        // Test code is never judged: OrderServiceTest has an @Autowired field too.
        assertThat(issues.get("items").toString()).doesNotContain("OrderServiceTest");
        // Most severe first.
        assertThat(issues.at("/items/0/severity").asString()).isEqualTo("MEDIUM");
        assertThat(issues.get("rules")).hasSize(7);
        assertThat(issues.get("rules").toString()).contains("at least 4 other repository types");
    }

    @Test
    void everyIssueLinksToEvidenceThatOpensTheSource() {
        int checked = 0;
        for (JsonNode issue : issues.get("items")) {
            assertThat(issue.get("evidence")).as(issue.get("title").asString()).isNotEmpty();
            assertThat(issue.get("investigationSteps")).isNotEmpty();
            for (JsonNode ev : issue.get("evidence")) {
                int line = ev.get("line").asInt();
                assertThat(line).isPositive();
                JsonNode content = alice.get(base + "/files/content?path=" + enc(ev.get("path").asString())
                        + "&from=" + line + "&to=" + line).json();
                assertThat(content.get("text").asString()).as("%s at %s:%d", issue.get("title"), ev.get("path"), line).isNotBlank();
                checked++;
            }
        }
        assertThat(checked).isGreaterThan(15);
    }

    @Test
    void layerViolationEvidenceNamesTheOffendingRelationship() {
        JsonNode violation = byTitle("OrderService (service) depends on the web layer (OrderController)");
        assertThat(violation.at("/evidence/0/label").asString()).isEqualTo("format calls format");
        assertThat(violation.at("/evidence/0/path").asString()).endsWith("service/OrderService.java");
        assertThat(violation.at("/primaryNode/key").asString()).isEqualTo("type:" + P + "service.OrderService");

        JsonNode injection = byTitle("OrderService uses field injection (1 field)");
        assertThat(injection.at("/evidence/0/line").asInt()).isEqualTo(12); // the injected field
        assertThat(alice.get(base + "/issues/" + injection.get("id").asString()).json().get("title").asString())
                .isEqualTo(injection.get("title").asString());
        assertThat(alice.get(base + "/issues/nope").status()).isEqualTo(404);
    }

    @Test
    void issueIdsAreStableAcrossSnapshotsOfTheSameCode() {
        String again = upload(alice);
        List<String> first = new ArrayList<>();
        List<String> second = new ArrayList<>();
        issues.get("items").forEach(i -> first.add(i.get("id").asString()));
        alice.get(again + "/issues").json().get("items").forEach(i -> second.add(i.get("id").asString()));
        assertThat(second).containsExactlyElementsOf(first);
    }

    @Test
    void reportIsDeterministicAndListsLimitationsFromDiagnostics() {
        JsonNode report = alice.get(base + "/report").json();
        assertThat(report.at("/header/projectName").asString()).startsWith("orders-");
        assertThat(report.get("figures").toString()).contains("Production types").contains("HTTP endpoints");
        assertThat(report.get("endpointCount").asInt()).isEqualTo(1);
        assertThat(report.at("/endpoints/0/handler").asString()).isEqualTo("OrderController.get()");
        assertThat(report.get("cycles")).hasSize(2);
        assertThat(report.get("limitations").toString())
                .contains("diagnostic(s) of category UNRESOLVED")    // Legacy.call() on an unknown type
                .contains("Analysis is static");
        assertThat(alice.get(base + "/report").body()).isEqualTo(alice.get(base + "/report").body());

        ApiClient.Response md = alice.get(base + "/report/markdown");
        assertThat(md.status()).isEqualTo(200);
        assertThat(md.contentType()).startsWith("text/markdown");
        assertThat(md.body()).startsWith("# Architecture report: orders-").contains("## Limitations")
                .contains("| GET | `/orders/{id}` | `OrderController.get()` |").contains("### Package cycles");
    }

    @Test
    void anotherUserCannotReadIssuesOrReport() {
        ApiClient mallory = ApiClient.loggedIn(port, "mallory");
        assertThat(mallory.get(base + "/issues").status()).isEqualTo(404);
        assertThat(mallory.get(base + "/report/markdown").status()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ helpers

    JsonNode byTitle(String title) {
        for (JsonNode i : issues.get("items")) {
            if (i.get("title").asString().equals(title)) {
                return i;
            }
        }
        throw new AssertionError("no issue " + title);
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    static Map<String, String> project() {
        Map<String, String> f = new LinkedHashMap<>();
        String main = "src/main/java/com/acme/app/";
        f.put("pom.xml", "<project><artifactId>orders</artifactId></project>");
        f.put(main + "domain/Order.java", """
                package com.acme.app.domain;

                import com.acme.app.repo.OrderRepository;
                import jakarta.persistence.Entity;

                @Entity
                public class Order {
                    private long id;

                    public static Order reload(OrderRepository repository, long id) {
                        return repository.findById(id).orElseThrow();
                    }
                }
                """);
        f.put(main + "repo/OrderRepository.java", """
                package com.acme.app.repo;

                import com.acme.app.domain.Order;
                import org.springframework.data.jpa.repository.JpaRepository;

                public interface OrderRepository extends JpaRepository<Order, Long> {
                }
                """);
        f.put(main + "service/OrderService.java", """
                package com.acme.app.service;

                import com.acme.app.domain.Order;
                import com.acme.app.repo.OrderRepository;
                import com.acme.app.web.OrderController;
                import org.springframework.beans.factory.annotation.Autowired;
                import org.springframework.stereotype.Service;

                @Service
                public class OrderService {
                    @Autowired
                    private OrderRepository repository;

                    public Order find(long id) {
                        return repository.findById(id).orElseThrow();
                    }

                    public String format(Order order) {
                        return OrderController.format(order);
                    }
                }
                """);
        f.put(main + "web/OrderController.java", """
                package com.acme.app.web;

                import com.acme.app.domain.Order;
                import com.acme.app.repo.OrderRepository;
                import com.acme.app.service.OrderService;
                import org.springframework.web.bind.annotation.GetMapping;
                import org.springframework.web.bind.annotation.PathVariable;
                import org.springframework.web.bind.annotation.RestController;

                @RestController
                public class OrderController {
                    private final OrderService service;
                    private final OrderRepository repository;

                    public OrderController(OrderService service, OrderRepository repository) {
                        this.service = service;
                        this.repository = repository;
                    }

                    @GetMapping("/orders/{id}")
                    public String get(@PathVariable long id) {
                        return service.format(repository.findById(id).orElseThrow());
                    }

                    public static String format(Order order) {
                        return String.valueOf(order);
                    }
                }
                """);
        f.put(main + "util/Toolbox.java", """
                package com.acme.app.util;

                import com.acme.app.domain.Order;
                import com.acme.app.repo.OrderRepository;
                import com.acme.app.service.OrderService;
                import com.acme.app.web.OrderController;

                public class Toolbox {
                    void a(Order o) { }
                    void b(OrderRepository r) { }
                    void c(OrderService s) { }
                    void d(OrderController c) { }
                    void e() { Legacy.call(); }
                    void f() { }
                    void g() { }
                }
                """);
        f.put("src/test/java/com/acme/app/service/OrderServiceTest.java", """
                package com.acme.app.service;

                import org.springframework.beans.factory.annotation.Autowired;

                class OrderServiceTest {
                    @Autowired
                    OrderService service;
                }
                """);
        return f;
    }

    static byte[] zip(Map<String, String> files) {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var e : files.entrySet()) {
                zip.putNextEntry(new ZipEntry("orders/" + e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
