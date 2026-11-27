package dev.codeatlas.graph.internal;

import dev.codeatlas.graph.api.GraphViews.GraphView;
import dev.codeatlas.graph.api.GraphViews.ViewEdge;
import dev.codeatlas.graph.api.GraphViews.ViewNode;
import dev.codeatlas.graph.api.GraphViews.ViewRequest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Hierarchical projection ("visible set" aggregation, docs/02-analysis-engine.md §5).
 *
 * <p>A node is visible when it is a root module, or its parent is visible and expanded. Every edge is
 * moved onto the nearest visible ancestor-or-self of each endpoint and merged; self-loops and edges
 * between a node and its own descendant are dropped. Library types are optionally shown as one group
 * per library (first two package segments). One pass over nodes and one over edges: O(N + E).
 */
final class GraphProjector {

    private GraphProjector() {
    }

    private static final class Agg {
        int relationships;
        int occurrences;
        final int[] byKind = new int[SnapshotGraph.EDGE_KINDS.size()];
        final int[] byResolution = new int[SnapshotGraph.RESOLUTIONS.size()];
    }

    static GraphView project(SnapshotGraph g, ViewRequest request, int maxNodes) {
        return project(g, request, maxNodes, Integer.MAX_VALUE);
    }

    /** @param maxEdges keeps the edges with the most underlying relationships when exceeded */
    static GraphView project(SnapshotGraph g, ViewRequest request, int maxNodes, int maxEdges) {
        long start = System.nanoTime();
        int n = g.size;
        boolean[] expanded = new boolean[n];
        for (Long id : request.expanded()) {
            Integer i = g.indexById.get(id);
            if (i != null) {
                expanded[i] = true;
            }
        }
        boolean[] kindAllowed = new boolean[SnapshotGraph.EDGE_KINDS.size()];
        if (request.edgeKinds().isEmpty()) {
            Arrays.fill(kindAllowed, true);
        } else {
            request.edgeKinds().forEach(k -> {
                int idx = SnapshotGraph.EDGE_KINDS.indexOf(k);
                if (idx >= 0) {
                    kindAllowed[idx] = true;
                }
            });
        }

        // Visibility and representatives in display order (parents before children).
        boolean[] visible = new boolean[n];
        int[] rep = new int[n];
        Arrays.fill(rep, -1);
        int visibleCount = 0;
        int totalCandidates = 0;
        boolean truncated = false;
        for (int i : g.order) {
            if (g.kind[i] == SnapshotGraph.EXTERNAL || (!request.includeTests() && g.testOnly[i])) {
                continue; // libraries are grouped below; hidden tests contribute nothing
            }
            int p = g.parent[i];
            boolean candidate = p < 0 ? g.kind[i] == SnapshotGraph.MODULE : visible[p] && expanded[p];
            if (candidate) {
                totalCandidates++;
                if (visibleCount < maxNodes) {
                    visible[i] = true;
                    visibleCount++;
                    rep[i] = i;
                    continue;
                }
                truncated = true;
            }
            rep[i] = p >= 0 ? rep[p] : -1;
        }

        // Library groups get indexes after the node range.
        Map<String, Integer> groupIndex = new LinkedHashMap<>();
        Map<Integer, Integer> groupMembers = new HashMap<>();
        if (request.includeExternal()) {
            for (int i = 0; i < n; i++) {
                if (g.kind[i] == SnapshotGraph.EXTERNAL) {
                    String group = libraryGroup(g.qualifiedNames[i]);
                    int gi = groupIndex.computeIfAbsent(group, k -> n + groupIndex.size());
                    rep[i] = gi;
                    groupMembers.merge(gi, 1, Integer::sum);
                }
            }
        }

        Map<Long, Agg> merged = new TreeMap<>();
        for (int e = 0; e < g.edgeSource.length; e++) {
            if (!kindAllowed[g.edgeKind[e]]) {
                continue;
            }
            int a = rep[g.edgeSource[e]];
            int b = rep[g.edgeTarget[e]];
            if (a < 0 || b < 0 || a == b) {
                continue;
            }
            if (a < n && b < n && (g.isAncestor(a, b) || g.isAncestor(b, a))) {
                continue;
            }
            Agg agg = merged.computeIfAbsent(((long) a << 32) | (b & 0xffffffffL), k -> new Agg());
            agg.relationships++;
            agg.occurrences += g.edgeOccurrences[e];
            agg.byKind[g.edgeKind[e]]++;
            agg.byResolution[g.edgeResolution[e]]++;
        }

        List<ViewNode> nodes = new ArrayList<>(visibleCount + groupIndex.size());
        for (int i : g.order) {
            if (!visible[i]) {
                continue;
            }
            int visibleChildren = 0;
            for (int c : g.children[i]) {
                if (request.includeTests() || !g.testOnly[c]) {
                    visibleChildren++;
                }
            }
            int p = g.parent[i];
            nodes.add(new ViewNode(g.ids[i], g.keys[i], SnapshotGraph.NODE_KINDS.get(g.kind[i]), g.names[i],
                    g.qualifiedNames[i], p >= 0 ? g.ids[p] : null, expanded[i] && visibleChildren > 0, visibleChildren,
                    g.test[i], g.role[i], g.layer[i]));
        }
        groupIndex.forEach((group, gi) -> nodes.add(new ViewNode(groupId(gi, n), "library:" + group, "LIBRARY", group, group,
                null, false, groupMembers.get(gi), false, null, null)));

        List<ViewEdge> edges = new ArrayList<>(merged.size());
        merged.forEach((pair, agg) -> {
            int a = (int) (pair >> 32);
            int b = (int) (long) pair;
            Map<String, Integer> kinds = new LinkedHashMap<>();
            for (int k = 0; k < agg.byKind.length; k++) {
                if (agg.byKind[k] > 0) {
                    kinds.put(SnapshotGraph.EDGE_KINDS.get(k), agg.byKind[k]);
                }
            }
            edges.add(new ViewEdge(idOf(g, a), idOf(g, b), agg.relationships, agg.occurrences, kinds, agg.byResolution[0],
                    agg.byResolution[1], agg.byResolution[2]));
        });

        int edgeCandidates = edges.size();
        boolean edgesTruncated = edgeCandidates > maxEdges;
        List<ViewEdge> kept = edges;
        if (edgesTruncated) {
            kept = edges.stream()
                    .sorted(java.util.Comparator.comparingInt(ViewEdge::relationships).reversed()
                            .thenComparingLong(ViewEdge::source).thenComparingLong(ViewEdge::target))
                    .limit(maxEdges)
                    .toList();
        }
        long micros = (System.nanoTime() - start) / 1000;
        return new GraphView(nodes, kept, truncated, totalCandidates, edgesTruncated, edgeCandidates, micros);
    }

    private static long idOf(SnapshotGraph g, int index) {
        return index < g.size ? g.ids[index] : groupId(index, g.size);
    }

    /** Library groups use negative ids so they never collide with database ids. */
    private static long groupId(int index, int nodeCount) {
        return -(index - nodeCount + 1L);
    }

    static String libraryGroup(String qualifiedName) {
        if (qualifiedName == null) {
            return "unknown";
        }
        String[] parts = qualifiedName.split("\\.");
        return parts.length <= 2 ? String.join(".", Arrays.copyOf(parts, Math.max(1, parts.length - 1)))
                : parts[0] + "." + parts[1];
    }
}
