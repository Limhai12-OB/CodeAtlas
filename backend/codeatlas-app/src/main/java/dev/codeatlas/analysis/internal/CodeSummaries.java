package dev.codeatlas.analysis.internal;

import dev.codeatlas.analysis.api.CodeSummary;
import dev.codeatlas.engine.model.CodeEdge;
import dev.codeatlas.engine.model.CodeGraph;
import dev.codeatlas.engine.model.CodeNode;
import dev.codeatlas.engine.model.Diagnostic;
import dev.codeatlas.engine.model.NodeKind;
import dev.codeatlas.engine.model.Resolution;
import dev.codeatlas.engine.model.ResolutionStats;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Maps the engine's {@link CodeGraph} to the stored, size-capped {@link CodeSummary}. */
final class CodeSummaries {

    static final int TOP_UNRESOLVED = 20;
    static final int DIAGNOSTIC_SAMPLE = 50;
    static final int HOTSPOTS = 10;

    private CodeSummaries() {
    }

    static CodeSummary from(CodeGraph graph) {
        Map<NodeKind, Long> nodeCounts = new EnumMap<>(NodeKind.class);
        graph.nodes().forEach(n -> nodeCounts.merge(n.kind(), 1L, Long::sum));

        Map<String, long[]> edgeCounts = new TreeMap<>();
        for (CodeEdge e : graph.edges()) {
            long[] c = edgeCounts.computeIfAbsent(e.kind().name(), k -> new long[4]);
            c[0]++;
            c[e.resolution() == Resolution.RESOLVED ? 1 : e.resolution() == Resolution.INFERRED ? 2 : 3]++;
        }

        Map<String, Long> unresolved = graph.diagnostics().stream()
                .filter(d -> d.category() == Diagnostic.Category.UNRESOLVED_CALL
                        || d.category() == Diagnostic.Category.UNRESOLVED_TYPE)
                .filter(d -> d.subject() != null)
                .collect(Collectors.groupingBy(d -> d.category().name() + "\u0000" + d.subject(), Collectors.counting()));
        List<CodeSummary.SubjectCount> topUnresolved = unresolved.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry::getKey))
                .limit(TOP_UNRESOLVED)
                .map(e -> {
                    String[] parts = e.getKey().split("\u0000", 2);
                    return new CodeSummary.SubjectCount(parts[0], parts[1], e.getValue());
                })
                .toList();

        List<CodeSummary.DiagnosticSample> sample = graph.diagnostics().stream()
                .sorted(Comparator.comparing((Diagnostic d) -> d.category() != Diagnostic.Category.PARSE_ERROR)
                        .thenComparing(Diagnostic::filePath).thenComparingInt(Diagnostic::line))
                .limit(DIAGNOSTIC_SAMPLE)
                .map(d -> new CodeSummary.DiagnosticSample(d.category().name(), d.filePath(), d.line(), d.message()))
                .toList();

        return new CodeSummary(
                graph.filesParsed(),
                graph.filesWithErrors(),
                nodeCounts.entrySet().stream().map(e -> new CodeSummary.KindCount(e.getKey().name(), e.getValue())).toList(),
                edgeCounts.entrySet().stream()
                        .map(e -> new CodeSummary.EdgeKindCount(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2],
                                e.getValue()[3]))
                        .toList(),
                counts(graph.calls()),
                counts(graph.typeReferences()),
                graph.diagnosticCounts().entrySet().stream()
                        .map(e -> new CodeSummary.KindCount(e.getKey().name(), e.getValue())).toList(),
                topUnresolved,
                sample,
                hotspots(graph),
                limitations(graph));
    }

    private static CodeSummary.ResolutionCounts counts(ResolutionStats s) {
        double percent = Math.round(s.classifiedRatio() * 1000) / 10.0;
        return new CodeSummary.ResolutionCounts(s.total(), s.resolved(), s.inferred(), s.external(), s.jdk(), s.unresolved(),
                percent);
    }

    /** Fan-in/out between repository types: member-level edges are rolled up to their owning type. */
    private static List<CodeSummary.TypeHotspot> hotspots(CodeGraph graph) {
        Map<String, CodeNode> byKey = new HashMap<>();
        graph.nodes().forEach(n -> byKey.put(n.key(), n));
        Map<String, Set<String>> incoming = new HashMap<>();
        Map<String, Set<String>> outgoing = new HashMap<>();
        for (CodeEdge e : graph.edges()) {
            String from = owningType(e.sourceKey(), byKey);
            String to = owningType(e.targetKey(), byKey);
            if (from == null || to == null || from.equals(to)) {
                continue;
            }
            incoming.computeIfAbsent(to, k -> new HashSet<>()).add(from);
            outgoing.computeIfAbsent(from, k -> new HashSet<>()).add(to);
        }
        List<CodeSummary.TypeHotspot> result = new ArrayList<>();
        incoming.forEach((key, sources) -> {
            CodeNode n = byKey.get(key);
            result.add(new CodeSummary.TypeHotspot(key, n.name(), n.qualifiedName(), n.kind().name(), sources.size(),
                    outgoing.getOrDefault(key, Set.of()).size()));
        });
        result.sort(Comparator.comparingLong(CodeSummary.TypeHotspot::fanIn).reversed()
                .thenComparing(CodeSummary.TypeHotspot::key));
        return result.stream().limit(HOTSPOTS).toList();
    }

    /** Nearest enclosing top-level-or-nested repository type of a node, or null (packages, externals). */
    private static String owningType(String key, Map<String, CodeNode> byKey) {
        CodeNode n = byKey.get(key);
        while (n != null && !n.kind().isType()) {
            n = n.parentKey() == null ? null : byKey.get(n.parentKey());
        }
        return n == null ? null : n.key();
    }

    private static List<String> limitations(CodeGraph graph) {
        List<String> notes = new ArrayList<>();
        notes.add("The code graph is stored and queryable through the API; the visual Architecture Explorer arrives in M5.");
        notes.add("No build classpath is used: library calls are classified by the declared or imported type, and "
                + "members generated at compile time (e.g. Lombok accessors) are inferred, not resolved exactly.");
        notes.add("Calls through interfaces point at the interface method; implementations are linked by IMPLEMENTS, "
                + "dynamic dispatch is not guessed.");
        ResolutionStats calls = graph.calls();
        if (calls.unresolved() > 0) {
            notes.add(calls.unresolved() + " of " + calls.total() + " call sites ("
                    + Math.round((1 - calls.classifiedRatio()) * 1000) / 10.0 + "%) could not be resolved; they are listed "
                    + "as diagnostics instead of being guessed.");
        }
        if (graph.filesWithErrors() > 0) {
            notes.add(graph.filesWithErrors() + " file(s) have syntax errors; only what could be recovered was analysed.");
        }
        return notes;
    }
}
