package dev.codeatlas.graph.internal;

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import dev.codeatlas.engine.model.EdgeKind;
import dev.codeatlas.engine.model.NodeKind;
import dev.codeatlas.engine.model.Resolution;

/**
 * Immutable, array-based copy of one snapshot's graph, optimised for repeated explorer projections
 * (decision #10). Snapshots never change once completed, so instances are cached without invalidation.
 * Node indexes are positions in these arrays; {@code parent[i] == -1} for roots and library types.
 */
final class SnapshotGraph {

    /** Byte codes are the engine enum ordinals, so the lists can never drift from the engine. */
    static final List<String> NODE_KINDS = Arrays.stream(NodeKind.values()).map(Enum::name).toList();
    static final List<String> EDGE_KINDS = Arrays.stream(EdgeKind.values()).map(Enum::name).toList();
    static final List<String> RESOLUTIONS = Arrays.stream(Resolution.values()).map(Enum::name).toList();
    static final byte MODULE = (byte) NodeKind.MODULE.ordinal();
    static final byte PACKAGE = (byte) NodeKind.PACKAGE.ordinal();
    static final byte EXTERNAL = (byte) NodeKind.EXTERNAL.ordinal();
    static final byte METHOD = (byte) NodeKind.METHOD.ordinal();
    static final byte CONSTRUCTOR = (byte) NodeKind.CONSTRUCTOR.ordinal();
    static final byte FIELD = (byte) NodeKind.FIELD.ordinal();
    static final byte ENDPOINT = (byte) NodeKind.ENDPOINT.ordinal();
    static final byte TABLE = (byte) NodeKind.TABLE.ordinal();

    record NodeRow(long id, Long parentId, String kind, String key, String name, String qualifiedName, boolean test,
            String role, String layer, boolean abstractType) {

        NodeRow(long id, Long parentId, String kind, String key, String name, String qualifiedName, boolean test) {
            this(id, parentId, kind, key, name, qualifiedName, test, null, null, false);
        }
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
    /** Spring role and architectural layer of type nodes (null when none). */
    final String[] role;
    final String[] layer;
    /** Interfaces, annotations and abstract classes (for the abstractness metric). */
    final boolean[] abstractType;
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
        role = new String[size];
        layer = new String[size];
        abstractType = new boolean[size];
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
            role[i] = n.role();
            layer[i] = n.layer();
            abstractType[i] = n.abstractType();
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
            boolean container = kind[i] == MODULE || kind[i] == PACKAGE;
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

        // Compressed adjacency (edge indexes per node) for traversals: flows, dependency analysis.
        outStart = new int[size + 1];
        inStart = new int[size + 1];
        for (int k = 0; k < edgeCount; k++) {
            outStart[edgeSource[k] + 1]++;
            inStart[edgeTarget[k] + 1]++;
        }
        for (int i = 0; i < size; i++) {
            outStart[i + 1] += outStart[i];
            inStart[i + 1] += inStart[i];
        }
        outEdges = new int[edgeCount];
        inEdges = new int[edgeCount];
        int[] outFill = Arrays.copyOf(outStart, size);
        int[] inFill = Arrays.copyOf(inStart, size);
        for (int k = 0; k < edgeCount; k++) {
            outEdges[outFill[edgeSource[k]]++] = k;
            inEdges[inFill[edgeTarget[k]]++] = k;
        }
    }

    final int[] outStart;
    final int[] outEdges;
    final int[] inStart;
    final int[] inEdges;

    /** Edge indexes leaving node {@code i}. */
    int[] out(int i) {
        return Arrays.copyOfRange(outEdges, outStart[i], outStart[i + 1]);
    }

    /** Edge indexes entering node {@code i}. */
    int[] in(int i) {
        return Arrays.copyOfRange(inEdges, inStart[i], inStart[i + 1]);
    }

    /** Signature part of a member key ({@code method:a.B#run(int)} → {@code run(int)}), or null. */
    String memberSignature(int i) {
        int hash = keys[i].indexOf('#');
        return hash < 0 ? null : keys[i].substring(hash + 1);
    }

    /** Outline order within a parent: containers, types, fields, constructors, methods, libraries. */
    static int outlineRank(byte kind) {
        if (kind == MODULE) {
            return 0;
        }
        if (kind == PACKAGE) {
            return 1;
        }
        if (kind == FIELD) {
            return 3;
        }
        if (kind == CONSTRUCTOR) {
            return 4;
        }
        if (kind == METHOD) {
            return 5;
        }
        return kind >= EXTERNAL ? 6 : 2; // libraries, endpoints, tables / types
    }

    boolean isType(int i) {
        return kind[i] > PACKAGE && kind[i] < METHOD;
    }

    /** Nearest ancestor-or-self of {@code i} with the given kind, or -1. */
    int ancestorOfKind(int i, byte k) {
        int n = i;
        while (n >= 0 && kind[n] != k) {
            n = parent[n];
        }
        return n;
    }

    /** Nearest ancestor-or-self that is a type (members roll up to their declaring type; nested types stay). */
    int typeOf(int i) {
        int n = i;
        while (n >= 0 && !isType(n)) {
            n = parent[n];
        }
        return n;
    }

    boolean isAncestor(int ancestor, int node) {
        int n = node;
        while (n >= 0 && depth[n] > depth[ancestor]) {
            n = parent[n];
        }
        return n == ancestor;
    }

    long approximateBytes() {
        return (long) size * 140 + Arrays.stream(keys).mapToLong(k -> k.length() * 2L).sum() + edgeSource.length * 22L;
    }
}
