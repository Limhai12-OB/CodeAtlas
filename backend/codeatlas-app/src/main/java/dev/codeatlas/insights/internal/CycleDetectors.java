package dev.codeatlas.insights.internal;

import dev.codeatlas.graph.api.ArchitectureViews.DependencyCell;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyCycle;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyLevel;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyUnit;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyView;
import dev.codeatlas.graph.api.GraphFacts.TypeDependency;
import dev.codeatlas.graph.api.GraphFacts.TypeFact;
import dev.codeatlas.insights.api.InsightsViews.Issue;
import dev.codeatlas.insights.api.InsightsViews.IssueEvidence;
import dev.codeatlas.insights.api.InsightsViews.IssueNode;
import dev.codeatlas.insights.api.InsightsViews.IssueType;
import dev.codeatlas.insights.api.InsightsViews.RuleDescription;
import dev.codeatlas.insights.api.InsightsViews.Severity;
import dev.codeatlas.shared.error.ApiException;
import dev.codeatlas.shared.graph.StronglyConnected;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Package cycles and type cycles: strongly connected sets of units, each with an example cycle and its evidence. */
final class CycleDetectors {

    private CycleDetectors() {
    }

    private static final String WHY = "Code in a cycle cannot be understood, tested, reused or released separately: "
            + "a change to any part can affect every other part, and builds and refactorings get harder as the cycle grows.";

    @Component
    static final class PackageCycles implements IssueDetector {

        @Override
        public List<RuleDescription> rules(InsightsProperties p) {
            return List.of(new RuleDescription(IssueType.PACKAGE_CYCLE, "Package cycle",
                    "Packages that depend on each other directly or indirectly (production code). HIGH from 5 packages, otherwise MEDIUM."));
        }

        @Override
        public List<Issue> detect(DetectionContext ctx) {
            DependencyView view;
            try {
                view = ctx.architecture.dependencies(ctx.snapshotId, DependencyLevel.PACKAGE, null, false);
            } catch (ApiException e) {
                ctx.notes.add("Package cycles were not checked: " + e.getMessage());
                return List.of();
            }
            Map<Long, DependencyUnit> units = view.units().stream()
                    .collect(Collectors.toMap(DependencyUnit::id, u -> u, (a, b) -> a, LinkedHashMap::new));
            Map<Long, String> labels = shortPackageNames(view.units());
            List<Issue> issues = new ArrayList<>();
            for (DependencyCycle cycle : view.cycles()) {
                Set<Long> members = new HashSet<>(cycle.members());
                List<DependencyCell> inside = view.cells().stream()
                        .filter(c -> members.contains(c.source()) && members.contains(c.target()))
                        .sorted(Comparator.comparingInt(DependencyCell::relationships)
                                .thenComparing(c -> labels.get(c.source())).thenComparing(c -> labels.get(c.target())))
                        .toList();
                List<IssueEvidence> evidence = new ArrayList<>();
                for (int i = 0; i + 1 < cycle.path().size(); i++) {
                    evidence.addAll(ctx.evidenceBetween(cycle.path().get(i), cycle.path().get(i + 1), ctx.properties.evidencePerStep()));
                }
                String path = cycle.path().stream().map(labels::get).collect(Collectors.joining(" → "));
                String lightest = inside.stream().limit(3)
                        .map(c -> labels.get(c.source()) + " → " + labels.get(c.target()) + " (" + c.relationships()
                                + (c.relationships() == 1 ? " relationship)" : " relationships)"))
                        .collect(Collectors.joining(", "));
                int n = members.size();
                List<IssueNode> nodes = cycle.members().stream().map(units::get)
                        .map(u -> new IssueNode(u.id(), u.key(), u.kind(), u.qualifiedName() == null ? u.name() : u.qualifiedName()))
                        .toList();
                Map<String, String> metrics = new LinkedHashMap<>();
                metrics.put("packages", String.valueOf(n));
                metrics.put("dependencies inside the cycle", String.valueOf(inside.size()));
                metrics.put("example cycle", path);
                issues.add(new Issue(
                        DetectionContext.fingerprint(IssueType.PACKAGE_CYCLE, nodes.stream().map(IssueNode::key).toList()),
                        IssueType.PACKAGE_CYCLE, n >= 5 ? Severity.HIGH : Severity.MEDIUM,
                        n == 2 ? "Packages " + labels.get(cycle.path().get(0)) + " and " + labels.get(cycle.path().get(1)) + " depend on each other"
                                : "Cycle between " + n + " packages",
                        n + " packages depend on each other, directly or indirectly. Example: " + path + ".",
                        WHY, nodes, nodes.getFirst(), evidence, metrics,
                        List.of("Review the relationships behind each step of the example cycle (evidence below).",
                                "Start with the lightest dependencies inside the cycle: " + lightest
                                        + ". They are usually the cheapest to remove: move the type to the package that uses it, "
                                        + "depend on an interface owned by the caller, or merge packages that belong together.",
                                "Open Dependencies (Packages) to see all " + inside.size() + " dependencies inside the cycle in red.")));
            }
            return issues;
        }
    }

    @Component
    static final class TypeCycles implements IssueDetector {

        @Override
        public List<RuleDescription> rules(InsightsProperties p) {
            return List.of(new RuleDescription(IssueType.TYPE_CYCLE, "Type cycle",
                    "Classes and interfaces that depend on each other directly or indirectly (production code, nested types roll up "
                            + "to their outer type only for nesting). HIGH from 10 types, MEDIUM from 3, LOW for a mutual dependency."));
        }

        @Override
        public List<Issue> detect(DetectionContext ctx) {
            List<Long> ids = new ArrayList<>(ctx.types.keySet());
            Map<Long, Integer> index = new HashMap<>();
            for (int i = 0; i < ids.size(); i++) {
                index.put(ids.get(i), i);
            }
            List<List<Integer>> adjacency = new ArrayList<>();
            ids.forEach(x -> adjacency.add(new ArrayList<>()));
            for (TypeDependency d : ctx.dependencies) {
                adjacency.get(index.get(d.source())).add(index.get(d.target()));
            }
            List<List<Integer>> sccs = StronglyConnected.components(ids.size(), adjacency);
            int[] component = new int[ids.size()];
            for (int c = 0; c < sccs.size(); c++) {
                for (int u : sccs.get(c)) {
                    component[u] = c;
                }
            }
            List<Issue> issues = new ArrayList<>();
            for (List<Integer> scc : sccs) {
                if (scc.size() < 2) {
                    continue;
                }
                List<TypeFact> members = scc.stream().map(u -> ctx.types.get(ids.get(u)))
                        .sorted(Comparator.comparing(TypeFact::qualifiedName)).toList();
                List<Integer> path = StronglyConnected.shortestCycle(index.get(members.getFirst().id()), adjacency, component);
                List<TypeFact> pathTypes = path.stream().map(u -> ctx.types.get(ids.get(u))).toList();
                List<IssueEvidence> evidence = new ArrayList<>();
                for (int i = 0; i + 1 < pathTypes.size(); i++) {
                    evidence.addAll(ctx.evidenceBetween(pathTypes.get(i).id(), pathTypes.get(i + 1).id(), 2));
                }
                String example = pathTypes.stream().map(TypeFact::name).collect(Collectors.joining(" → "));
                int n = members.size();
                Severity severity = n >= 10 ? Severity.HIGH : n >= 3 ? Severity.MEDIUM : Severity.LOW;
                List<IssueNode> nodes = members.stream().limit(100).map(DetectionContext::node).toList();
                Map<String, String> metrics = new LinkedHashMap<>();
                metrics.put("types", String.valueOf(n));
                metrics.put("example cycle", example);
                boolean entities = members.stream().allMatch(t -> "ENTITY".equals(t.role()));
                issues.add(new Issue(
                        DetectionContext.fingerprint(IssueType.TYPE_CYCLE, members.stream().map(TypeFact::key).toList()),
                        IssueType.TYPE_CYCLE, severity,
                        n == 2 ? members.get(0).name() + " and " + members.get(1).name() + " depend on each other"
                                : "Cycle between " + n + " types",
                        n + " types depend on each other, directly or indirectly. Example: " + example + "."
                                + (entities ? " All of them are JPA entities; bidirectional associations are a common, deliberate reason." : ""),
                        WHY, nodes, DetectionContext.node(pathTypes.getFirst()), evidence, metrics,
                        List.of("Review the relationships behind each step of the example cycle (evidence below).",
                                "Ask which direction is essential. The other direction can often be replaced by a callback "
                                        + "interface, an event, or by passing data instead of the object.",
                                n > 2 ? "Open Dependencies (Types) for the package of " + members.getFirst().name()
                                        + " to see the dependencies inside the cycle." : "If the mutual dependency is intended "
                                        + "(e.g. a bidirectional association), no change is needed.")));
            }
            issues.sort(Comparator.comparingInt((Issue i) -> -Integer.parseInt(i.metrics().get("types"))));
            return issues;
        }
    }

    /** "com.acme.shop.web" → "web" when all packages share "com.acme.shop". */
    static Map<Long, String> shortPackageNames(List<DependencyUnit> units) {
        List<String[]> split = units.stream().map(u -> (u.qualifiedName() == null ? u.name() : u.qualifiedName()).split("\\.")).toList();
        int common = 0;
        if (split.size() > 1) {
            String[] first = split.getFirst();
            while (common < first.length) {
                int c = common;
                if (!split.stream().allMatch(s -> s.length > c && s[c].equals(first[c]))) {
                    break;
                }
                common++;
            }
        }
        Map<Long, String> labels = new HashMap<>();
        for (int i = 0; i < units.size(); i++) {
            String[] parts = split.get(i);
            String rest = String.join(".", java.util.Arrays.copyOfRange(parts, Math.min(common, parts.length), parts.length));
            labels.put(units.get(i).id(), rest.isEmpty() ? String.join(".", parts) : rest);
        }
        return labels;
    }
}
