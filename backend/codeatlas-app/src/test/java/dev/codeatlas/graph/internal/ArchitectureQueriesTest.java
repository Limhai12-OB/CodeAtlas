package dev.codeatlas.graph.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ArchitectureQueriesTest {

    static List<List<Integer>> graph(int n, int[][] edges) {
        List<List<Integer>> adjacency = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            adjacency.add(new ArrayList<>());
        }
        for (int[] e : edges) {
            adjacency.get(e[0]).add(e[1]);
        }
        return adjacency;
    }

    @Test
    void tarjanFindsComponentsDependenciesFirst() {
        // 0 -> 1 -> 2 -> 1 (cycle {1,2}), 2 -> 3, 4 isolated
        var adjacency = graph(5, new int[][] {{0, 1}, {1, 2}, {2, 1}, {2, 3}});
        List<List<Integer>> sccs = ArchitectureQueries.tarjan(5, adjacency);
        assertThat(sccs).hasSize(4);
        List<Integer> position = new ArrayList<>(List.of(0, 0, 0, 0, 0));
        for (int c = 0; c < sccs.size(); c++) {
            for (int u : sccs.get(c)) {
                position.set(u, c);
            }
        }
        assertThat(position.get(1)).isEqualTo(position.get(2));
        assertThat(position.get(3)).as("3 is a dependency of the cycle").isLessThan(position.get(1));
        assertThat(position.get(1)).as("the cycle is a dependency of 0").isLessThan(position.get(0));
    }

    @Test
    void shortestCycleStaysInsideTheComponent() {
        // 0 -> 1 -> 2 -> 0 and the shortcut 0 -> 2 -> 0
        var adjacency = graph(3, new int[][] {{0, 1}, {1, 2}, {2, 0}, {0, 2}});
        int[] component = {0, 0, 0};
        assertThat(ArchitectureQueries.shortestCycle(0, adjacency, component)).containsExactly(0, 2, 0);
    }

    @Test
    void tarjanIsIterativeOnLongChains() {
        int n = 200_000; // a recursive implementation would overflow the stack
        int[][] edges = new int[n][];
        for (int i = 0; i < n; i++) {
            edges[i] = new int[] {i, (i + 1) % n};
        }
        assertThat(ArchitectureQueries.tarjan(n, graph(n, edges))).singleElement().satisfies(c -> assertThat(c).hasSize(n));
    }

    @Test
    void randomGraphsAgreeWithReachability() {
        Random random = new Random(42);
        for (int round = 0; round < 50; round++) {
            int n = 2 + random.nextInt(12);
            List<int[]> edges = new ArrayList<>();
            for (int i = 0; i < n * 2; i++) {
                edges.add(new int[] {random.nextInt(n), random.nextInt(n)});
            }
            var adjacency = graph(n, edges.toArray(int[][]::new));
            boolean[][] reach = new boolean[n][n];
            for (int i = 0; i < n; i++) {
                reach[i][i] = true;
                for (int j : adjacency.get(i)) {
                    reach[i][j] = true;
                }
            }
            for (int k = 0; k < n; k++) {
                for (int i = 0; i < n; i++) {
                    for (int j = 0; j < n; j++) {
                        reach[i][j] |= reach[i][k] && reach[k][j];
                    }
                }
            }
            int[] component = new int[n];
            var sccs = ArchitectureQueries.tarjan(n, adjacency);
            for (int c = 0; c < sccs.size(); c++) {
                for (int u : sccs.get(c)) {
                    component[u] = c;
                }
            }
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    assertThat(component[i] == component[j]).isEqualTo(reach[i][j] && reach[j][i]);
                    if (reach[i][j] && component[i] != component[j]) {
                        assertThat(component[j]).as("dependencies first").isLessThan(component[i]);
                    }
                }
            }
        }
    }
}
