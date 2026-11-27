package dev.codeatlas.graph.internal;

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Immutable, array-based copy of one snapshot's graph, optimised for repeated explorer projections
 * (decision #10). Snapshots never change once completed, so instances are cached without invalidation.
 * Node indexes are positions in these arrays; {@code parent[i] == -1} for roots and library types.
 */
final class SnapshotGraph {

    static final List<String> NODE_KINDS = List.of("MODULE", "PACKAGE", "CLASS", "INTERFACE", "ENUM", "RECORD",
            "ANNOTATION", "METHOD", "CONSTRUCTOR", "FIELD", "EXTERNAL");
    static final List<String> EDGE_KINDS = List.of("IMPORTS", "EXTENDS", "IMPLEMENTS", "CALLS", "REFERENCES");
    static final List<String> RESOLUTIONS = List.of("RESOLVED", "INFERRED", "EXTERNAL");
    static final byte MODULE = 0;
    static final byte EXTERNAL = 10;

    record NodeRow(long id, Long parentId, String kind, String key, String name, String qualifiedName, boolean test) {
    }

    record EdgeRow(long source, long target, String kind, String resolution, int occurrences) {
    }

    final int size;
    final long[] ids;
    final int[] parent;
    final byte[] kind;
    final String[] keys;
    final String[] names;
    final String[] qualifiedNames;
    final boolean[] test;
    /** A test node, or a container whose every type descendant is a test (hidden with the "tests" filter). */
    final boolean[] testOnly;
    final int[] depth;
    final int[][] children;
    /** Node indexes in display order: depth, then parent, then outline kind order, then name. */
    final int[] order;
    final Map<Long, Integer> indexById;

    final int[] edgeSource;
    final int[] edgeTarget;
    final byte[] edgeKind;
    final byte[] edgeResolution;
    final int[] edgeOccurrences;

    SnapshotGraph(List<NodeRow> nodes, List<EdgeRow> edges) {
        size = nodes.size();
        ids = new long[size];
        parent = new int[size];
        kind = new byte[size];
        keys = new String[size];
        names = new String[size];
        qualifiedNames = new String[size];
        test = new boolean[size];
        indexById = new HashMap<>(size * 2);
        for (int i = 0; i < size; i++) {
            NodeRow n = nodes.get(i);
            ids[i] = n.id();
            indexById.put(n.id(), i);
            kind[i] = (byte) NODE_KINDS.indexOf(n.kind());
            keys[i] = n.key();
            names[i] = n.name();
            qualifiedNames[i] = n.qualifiedName();
            test[i] = n.test();
        }
        int[] childCounts = new int[size];
        for (int i = 0; i < size; i++) {
            Long p = nodes.get(i).parentId();
            parent[i] = p == null ? -1 : indexById.getOrDefault(p, -1);
            if (parent[i] >= 0) {
                childCounts[parent[i]]++;
            }
        }
        children = new int[size][];
        int[] fill = new int[size];
        for (int i = 0; i < size; i++) {
            children[i] = new int[childCounts[i]];
        }
        for (int i = 0; i < size; i++) {
            if (parent[i] >= 0) {
                children[parent[i]][fill[parent[i]]++] = i;
            }
        }

        depth = new int[size];
        for (int i = 0; i < size; i++) {
            int d = 0;
            for (int p = parent[i]; p >= 0 && d < 64; p = parent[p]) {
                d++;
            }
            depth[i] = d;
        }
        order = IntStream.range(0, size).boxed()
                .sorted(Comparator.<Integer>comparingInt(i -> depth[i])
                        .thenComparingInt(i -> parent[i])
                        .thenComparingInt(i -> outlineRank(kind[i]))
                        .thenComparing(i -> names[i])
                        .thenComparingLong(i -> ids[i]))
                .mapToInt(Integer::intValue).toArray();

        // testOnly bottom-up (reverse display order visits children before parents).
        testOnly = new boolean[size];
        boolean[] hasProduction = new boolean[size];
        for (int k = size - 1; k >= 0; k--) {
            int i = order[k];
            boolean container = kind[i] == MODULE || kind[i] == 1;
            if (!container) {
                hasProduction[i] = !test[i];
                testOnly[i] = test[i];
            } else {
                boolean production = false;
                for (int c : children[i]) {
                    production |= hasProduction[c];
                }
                hasProduction[i] = production;
                testOnly[i] = children[i].length > 0 && !production;
            }
        }

        int edgeCount = edges.size();
        edgeSource = new int[edgeCount];
        edgeTarget = new int[edgeCount];
        edgeKind = new byte[edgeCount];
        edgeResolution = new byte[edgeCount];
        edgeOccurrences = new int[edgeCount];
        int e = 0;
        for (EdgeRow row : edges) {
            Integer s = indexById.get(row.source());
            Integer t = indexById.get(row.target());
            if (s == null || t == null) {
                continue;
            }
            edgeSource[e] = s;
            edgeTarget[e] = t;
            edgeKind[e] = (byte) EDGE_KINDS.indexOf(row.kind());
            edgeResolution[e] = (byte) RESOLUTIONS.indexOf(row.resolution());
            edgeOccurrences[e] = row.occurrences();
            e++;
        }
        if (e < edgeCount) {
            throw new IllegalStateException("Edges reference unknown nodes");
        }
    }

    /** Outline order within a parent: containers, types, fields, constructors, methods, libraries. */
    static int outlineRank(byte kind) {
        return switch (kind) {
            case 0 -> 0;          // MODULE
            case 1 -> 1;          // PACKAGE
            case 9 -> 3;          // FIELD
            case 8 -> 4;          // CONSTRUCTOR
            case 7 -> 5;          // METHOD
            case EXTERNAL -> 6;
            default -> 2;         // types
        };
    }

    boolean isAncestor(int ancestor, int node) {
        int n = node;
        while (n >= 0 && depth[n] > depth[ancestor]) {
            n = parent[n];
        }
        return n == ancestor;
    }

    long approximateBytes() {
        return (long) size * 120 + Arrays.stream(keys).mapToLong(k -> k.length() * 2L).sum() + edgeSource.length * 14L;
    }
}
