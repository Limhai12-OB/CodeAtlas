package dev.codeatlas.engine.java;

import dev.codeatlas.engine.model.CodeEdge;
import dev.codeatlas.engine.model.CodeNode;
import dev.codeatlas.engine.model.EdgeKind;
import dev.codeatlas.engine.model.Evidence;
import dev.codeatlas.engine.model.NodeKind;
import dev.codeatlas.engine.model.Resolution;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Accumulates nodes and merged edges. Merging is order-independent (evidence kept as the smallest
 * {@link CodeEdge#MAX_EVIDENCE} sites in sorted order) so output never depends on traversal order.
 */
final class GraphBuilder {

    private record EdgeId(String source, String target, EdgeKind kind) {
    }

    private static final class EdgeAcc {
        Resolution resolution;
        int occurrences;
        final TreeSet<Evidence> evidence = new TreeSet<>();
        final TreeSet<String> methods = new TreeSet<>();
        final Map<String, TreeSet<String>> extra = new TreeMap<>();
        boolean ambiguous;
    }

    private static final int MAX_METHOD_NAMES = 50;

    private final Map<String, CodeNode> nodes = new TreeMap<>();
    private final Map<EdgeId, EdgeAcc> edges = new TreeMap<>(
            Comparator.comparing(EdgeId::source).thenComparing(EdgeId::kind).thenComparing(EdgeId::target));

    boolean addNode(CodeNode node) {
        return nodes.putIfAbsent(node.key(), node) == null;
    }

    boolean hasNode(String key) {
        return nodes.containsKey(key);
    }

    CodeNode node(String key) {
        return nodes.get(key);
    }

    void replaceNode(CodeNode node) {
        nodes.put(node.key(), node);
    }

    /** Library type node, created on first reference. */
    String external(String fqn) {
        String key = Keys.external(fqn);
        if (!nodes.containsKey(key)) {
            int dot = fqn.lastIndexOf('.');
            nodes.put(key, new CodeNode(key, NodeKind.EXTERNAL, dot < 0 ? fqn : fqn.substring(dot + 1), fqn, null, null,
                    null, Set.of(), List.of(), Map.of("package", dot < 0 ? "" : fqn.substring(0, dot))));
        }
        return key;
    }

    /**
     * @param method name of the method called when the target is a type (not a method node); may be null
     */
    void edge(String source, String target, EdgeKind kind, Resolution resolution, Evidence evidence, String method,
            boolean ambiguous) {
        if (source == null || target == null || source.equals(target)) {
            return;
        }
        EdgeAcc acc = edges.computeIfAbsent(new EdgeId(source, target, kind), id -> new EdgeAcc());
        acc.resolution = acc.resolution == null ? resolution : acc.resolution.strongest(resolution);
        acc.occurrences++;
        acc.evidence.add(evidence);
        if (acc.evidence.size() > CodeEdge.MAX_EVIDENCE) {
            acc.evidence.pollLast();
        }
        if (method != null && acc.methods.size() < MAX_METHOD_NAMES) {
            acc.methods.add(method);
        }
        acc.ambiguous |= ambiguous;
    }

    /** As {@link #edge}, plus free-form attributes; repeated values for one key are merged ("; "-joined, sorted). */
    void edge(String source, String target, EdgeKind kind, Resolution resolution, Evidence evidence,
            Map<String, String> attributes) {
        edge(source, target, kind, resolution, evidence, null, false);
        EdgeAcc acc = edges.get(new EdgeId(source, target, kind));
        if (acc != null) {
            attributes.forEach((k, v) -> acc.extra.computeIfAbsent(k, x -> new TreeSet<>()).add(v));
        }
    }

    List<CodeNode> nodes() {
        return List.copyOf(nodes.values());
    }

    List<CodeEdge> edges() {
        List<CodeEdge> result = new ArrayList<>(edges.size());
        edges.forEach((id, acc) -> {
            Map<String, String> attributes = new TreeMap<>();
            if (!acc.methods.isEmpty()) {
                attributes.put("methods", String.join(",", acc.methods));
            }
            if (acc.ambiguous) {
                attributes.put("ambiguous", "true");
            }
            acc.extra.forEach((k, values) -> attributes.put(k, String.join("; ", values)));
            result.add(new CodeEdge(id.source(), id.target(), id.kind(), acc.resolution, acc.occurrences,
                    List.copyOf(acc.evidence), attributes));
        });
        return result;
    }
}
