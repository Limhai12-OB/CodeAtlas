package dev.codeatlas.graph;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.engine.model.CodeEdge;
import dev.codeatlas.engine.model.CodeGraph;
import dev.codeatlas.engine.model.CodeNode;
import dev.codeatlas.engine.model.EdgeKind;
import dev.codeatlas.engine.model.Evidence;
import dev.codeatlas.engine.model.NodeKind;
import dev.codeatlas.engine.model.Resolution;
import dev.codeatlas.engine.model.ResolutionStats;
import dev.codeatlas.engine.model.SourceRange;
import dev.codeatlas.graph.api.GraphStore;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** M4 exit criterion: a 50k-edge snapshot persists in under 10 s (locally, Testcontainers Postgres). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class GraphPersistencePerformanceIT {

    static final int TYPES = 2_000;
    static final int MEMBERS_PER_TYPE = 9;
    static final int EDGES = 50_000;

    @Autowired
    GraphStore store;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    @TempDir
    Path root;

    @Test
    void fiftyThousandEdgesPersistWithinTenSeconds() throws Exception {
        UUID snapshot = snapshotRow();
        List<GraphStore.SourceFile> files = new ArrayList<>();
        List<CodeNode> nodes = new ArrayList<>();
        nodes.add(node("module:.", NodeKind.MODULE, "perf", null, null));
        nodes.add(node("package:com.perf@", NodeKind.PACKAGE, "com.perf", "module:.", null));
        List<String> memberKeys = new ArrayList<>();
        for (int t = 0; t < TYPES; t++) {
            String file = "src/main/java/com/perf/T" + t + ".java";
            Files.createDirectories(root.resolve(file).getParent());
            Files.writeString(root.resolve(file), ("class T" + t + " {\n    void m() {}\n}\n").repeat(10));
            files.add(new GraphStore.SourceFile(file, "Java", Files.size(root.resolve(file))));
            String type = "type:com.perf.T" + t;
            nodes.add(node(type, NodeKind.CLASS, "T" + t, "package:com.perf@", file));
            for (int m = 0; m < MEMBERS_PER_TYPE; m++) {
                String key = "method:com.perf.T" + t + "#m" + m + "()";
                nodes.add(node(key, NodeKind.METHOD, "m" + m, type, file));
                memberKeys.add(key);
            }
        }
        Random random = new Random(1);
        Set<String> seen = new java.util.HashSet<>();
        List<CodeEdge> edges = new ArrayList<>();
        while (edges.size() < EDGES) {
            String a = memberKeys.get(random.nextInt(memberKeys.size()));
            String b = memberKeys.get(random.nextInt(memberKeys.size()));
            if (a.equals(b) || !seen.add(a + b)) {
                continue;
            }
            edges.add(new CodeEdge(a, b, EdgeKind.CALLS, Resolution.RESOLVED, 1,
                    List.of(new Evidence("src/main/java/com/perf/T1.java", 2, "method-call")), Map.of()));
        }
        CodeGraph graph = new CodeGraph(nodes, edges, List.of(), Map.of(), ResolutionStats.EMPTY, ResolutionStats.EMPTY,
                TYPES, 0);

        long start = System.nanoTime();
        GraphStore.PersistResult result = tx.execute(status -> store.persist(snapshot, root, files, graph));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        System.out.printf("Persisted %d nodes, %d edges, %d files in %d ms%n", result.nodes(), result.edges(),
                result.files(), elapsedMs);

        assertThat(result.edges()).isEqualTo(EDGES);
        assertThat(result.nodes()).isEqualTo(nodes.size());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM code_edges WHERE snapshot_id = ?", Long.class, snapshot))
                .isEqualTo(EDGES);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM code_nodes c JOIN code_nodes p ON p.id = c.parent_id
                 WHERE c.snapshot_id = ? AND c.kind = 'METHOD' AND p.kind = 'CLASS'""", Long.class, snapshot))
                .as("parent references written in one pass").isEqualTo((long) TYPES * MEMBERS_PER_TYPE);
        assertThat(elapsedMs).isLessThan(10_000);
    }

    private static CodeNode node(String key, NodeKind kind, String name, String parent, String file) {
        return new CodeNode(key, kind, name, name, parent, file, file == null ? null : new SourceRange(1, 1, 3, 1), Set.of(),
                List.of(), Map.of("test", "false"));
    }

    private UUID snapshotRow() {
        UUID user = UUID.randomUUID();
        UUID project = UUID.randomUUID();
        UUID snapshot = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email, display_name) VALUES (?, ?, 'Perf')", user, "perf-" + user + "@example.test");
        jdbc.update("INSERT INTO projects (id, owner_id, name, source_type) VALUES (?, ?, 'perf', 'ZIP')", project, user);
        jdbc.update("INSERT INTO analysis_snapshots (id, project_id, status, engine_version) VALUES (?, ?, 'RUNNING', 'test')",
                snapshot, project);
        return snapshot;
    }
}
