package dev.codeatlas.graph.internal;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.graph.api.GraphViews.GraphView;
import dev.codeatlas.graph.api.GraphViews.ViewEdge;
import dev.codeatlas.graph.api.GraphViews.ViewNode;
import dev.codeatlas.graph.api.GraphViews.ViewRequest;
import dev.codeatlas.graph.internal.SnapshotGraph.EdgeRow;
import dev.codeatlas.graph.internal.SnapshotGraph.NodeRow;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GraphProjectorTest {

    // module(1) > pkgA(2) > A(4) > a1(6) ; pkgB(3) > B(5) > b1(7) ; pkgTest(8) > ATest(9) ; library X(10), Y(11)
    static final SnapshotGraph G = new SnapshotGraph(List.of(
            new NodeRow(1, null, "MODULE", "module:.", "shop", "shop", false),
            new NodeRow(2, 1L, "PACKAGE", "package:a@", "com.acme.a", "com.acme.a", false),
            new NodeRow(3, 1L, "PACKAGE", "package:b@", "com.acme.b", "com.acme.b", false),
            new NodeRow(4, 2L, "CLASS", "type:com.acme.a.A", "A", "com.acme.a.A", false),
            new NodeRow(5, 3L, "CLASS", "type:com.acme.b.B", "B", "com.acme.b.B", false),
            new NodeRow(6, 4L, "METHOD", "method:A#a1()", "a1", "A#a1()", false),
            new NodeRow(7, 5L, "METHOD", "method:B#b1()", "b1", "B#b1()", false),
            new NodeRow(8, 1L, "PACKAGE", "package:t@", "com.acme.t", "com.acme.t", false),
            new NodeRow(9, 8L, "CLASS", "type:com.acme.t.ATest", "ATest", "com.acme.t.ATest", true),
            new NodeRow(10, null, "EXTERNAL", "external:org.lib.X", "X", "org.lib.X", false),
            new NodeRow(11, null, "EXTERNAL", "external:org.lib.sub.Y", "Y", "org.lib.sub.Y", false)),
            List.of(
                    new EdgeRow(6, 7, "CALLS", "RESOLVED", 3),
                    new EdgeRow(4, 10, "EXTENDS", "EXTERNAL", 1),
                    new EdgeRow(6, 11, "CALLS", "EXTERNAL", 1),
                    new EdgeRow(9, 4, "REFERENCES", "RESOLVED", 2),
                    new EdgeRow(4, 6, "REFERENCES", "INFERRED", 1),
                    new EdgeRow(5, 4, "IMPORTS", "RESOLVED", 1)));

    static GraphView view(List<Long> expanded, Set<String> kinds, boolean tests, boolean external) {
        return GraphProjector.project(G, new ViewRequest(expanded, kinds, tests, external), 400);
    }

    static List<String> names(GraphView v) {
        return v.nodes().stream().map(ViewNode::name).toList();
    }

    static ViewEdge edge(GraphView v, long source, long target) {
        return v.edges().stream().filter(e -> e.source() == source && e.target() == target).findFirst()
                .orElseThrow(() -> new AssertionError("no edge " + source + " -> " + target + " in " + v.edges()));
    }

    @Test
    void collapsedRootShowsOnlyTheModule() {
        GraphView v = view(List.of(), Set.of(), false, false);
        assertThat(names(v)).containsExactly("shop");
        assertThat(v.nodes().getFirst().childCount()).as("test-only package not counted").isEqualTo(2);
        assertThat(v.edges()).isEmpty();
    }

    @Test
    void packageLevelRollsUpMemberEdgesAndHidesTestOnlyPackages() {
        GraphView v = view(List.of(1L), Set.of(), false, false);
        assertThat(names(v)).containsExactly("shop", "com.acme.a", "com.acme.b");
        assertThat(v.nodes().getFirst().expanded()).isTrue();
        ViewEdge ab = edge(v, 2, 3);
        assertThat(ab.relationships()).isEqualTo(1);
        assertThat(ab.occurrences()).isEqualTo(3);
        assertThat(ab.kinds()).containsEntry("CALLS", 1);
        assertThat(edge(v, 3, 2).kinds()).containsEntry("IMPORTS", 1);
    }

    @Test
    void testsCanBeIncluded() {
        GraphView v = view(List.of(1L), Set.of(), true, false);
        assertThat(names(v)).contains("com.acme.t");
        assertThat(edge(v, 8, 2).kinds()).containsEntry("REFERENCES", 1);
    }

    @Test
    void expandingDownToMembers() {
        GraphView v = view(List.of(1L, 2L, 4L), Set.of(), false, false);
        assertThat(names(v)).containsExactly("shop", "com.acme.a", "com.acme.b", "A", "a1");
        assertThat(v.nodes().stream().filter(n -> n.name().equals("a1")).findFirst().orElseThrow().parentId()).isEqualTo(4L);
        assertThat(edge(v, 6, 3).resolved()).isEqualTo(1);
        assertThat(v.edges()).as("A -> a1 is containment, not drawn").noneMatch(e -> e.source() == 4 && e.target() == 6);
        assertThat(edge(v, 3, 4).kinds()).containsEntry("IMPORTS", 1);
    }

    @Test
    void librariesAreGroupedWhenRequested() {
        GraphView hidden = view(List.of(1L, 2L), Set.of(), false, false);
        assertThat(hidden.nodes()).noneMatch(n -> n.kind().equals("LIBRARY"));

        GraphView v = view(List.of(1L, 2L), Set.of(), false, true);
        ViewNode lib = v.nodes().stream().filter(n -> n.kind().equals("LIBRARY")).findFirst().orElseThrow();
        assertThat(lib.name()).isEqualTo("org.lib");
        assertThat(lib.childCount()).isEqualTo(2);
        assertThat(lib.id()).isNegative();
        ViewEdge toLib = edge(v, 4, lib.id());
        assertThat(toLib.relationships()).isEqualTo(2); // A extends X + a1 calls Y, both rolled onto A
        assertThat(toLib.external()).isEqualTo(2);
    }

    @Test
    void edgeKindFilter() {
        GraphView v = view(List.of(1L), Set.of("IMPORTS"), false, false);
        assertThat(v.edges()).singleElement().satisfies(e -> {
            assertThat(e.source()).isEqualTo(3);
            assertThat(e.kinds()).containsOnlyKeys("IMPORTS");
        });
    }

    @Test
    void unknownExpandedIdsAreIgnored() {
        assertThat(names(view(List.of(1L, 999L), Set.of(), false, false))).hasSize(3);
    }

    @Test
    void largeViewsAreTruncatedParentsFirst() {
        GraphView v = GraphProjector.project(G, new ViewRequest(List.of(1L, 2L, 3L), Set.of(), false, false), 3);
        assertThat(v.truncated()).isTrue();
        assertThat(v.candidates()).isEqualTo(5);
        assertThat(names(v)).containsExactly("shop", "com.acme.a", "com.acme.b");
    }

    @Test
    void projectionOfALargeGraphIsFast() {
        // ~2,500 types with 10 members each, 100k edges: larger than the "~2k classes" target repository.
        List<NodeRow> nodes = new ArrayList<>();
        nodes.add(new NodeRow(1, null, "MODULE", "module:.", "big", "big", false));
        long id = 2;
        List<Long> members = new ArrayList<>();
        List<Long> packages = new ArrayList<>();
        for (int p = 0; p < 50; p++) {
            long pkg = id++;
            packages.add(pkg);
            nodes.add(new NodeRow(pkg, 1L, "PACKAGE", "package:p" + p, "p" + p, "p" + p, false));
            for (int t = 0; t < 50; t++) {
                long type = id++;
                nodes.add(new NodeRow(type, pkg, "CLASS", "type:p" + p + ".T" + t, "T" + t, "p" + p + ".T" + t, false));
                for (int m = 0; m < 10; m++) {
                    long member = id++;
                    members.add(member);
                    nodes.add(new NodeRow(member, type, "METHOD", "method:" + member, "m" + m, "m" + m, false));
                }
            }
        }
        Random random = new Random(3);
        List<EdgeRow> edges = new ArrayList<>();
        for (int e = 0; e < 100_000; e++) {
            edges.add(new EdgeRow(members.get(random.nextInt(members.size())), members.get(random.nextInt(members.size())),
                    "CALLS", "RESOLVED", 1));
        }
        SnapshotGraph big = new SnapshotGraph(nodes, edges);
        List<Long> expanded = new ArrayList<>(List.of(1L));
        expanded.addAll(packages.subList(0, 5)); // module + 5 packages open: ~300 visible nodes

        GraphProjector.project(big, new ViewRequest(expanded, Set.of(), false, false), 400); // warm-up
        long start = System.nanoTime();
        GraphView v = GraphProjector.project(big, new ViewRequest(expanded, Set.of(), false, false), 400, 1500);
        long ms = (System.nanoTime() - start) / 1_000_000;
        System.out.printf("Projected %d nodes / %d edges from %d nodes / %d edges in %d ms%n", v.nodes().size(),
                v.edges().size(), big.size, edges.size(), ms);

        assertThat(v.nodes()).hasSize(1 + 50 + 5 * 50);
        assertThat(v.truncated()).isFalse();
        assertThat(v.edgesTruncated()).isTrue();
        assertThat(v.edges()).hasSize(1500);
        assertThat(v.edges().getFirst().relationships()).isGreaterThanOrEqualTo(v.edges().getLast().relationships());
        assertThat(ms).isLessThan(150);
    }
}
