package dev.codeatlas.insights.internal;

import dev.codeatlas.graph.api.GraphFacts;
import dev.codeatlas.graph.api.GraphFacts.FieldInjection;
import dev.codeatlas.graph.api.GraphFacts.TypeDependency;
import dev.codeatlas.graph.api.GraphFacts.TypeFact;
import dev.codeatlas.insights.api.InsightsViews.Issue;
import dev.codeatlas.insights.api.InsightsViews.IssueEvidence;
import dev.codeatlas.insights.api.InsightsViews.IssueNode;
import dev.codeatlas.insights.api.InsightsViews.IssueType;
import dev.codeatlas.insights.api.InsightsViews.RuleDescription;
import dev.codeatlas.insights.api.InsightsViews.Severity;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Layer violations, coupling, god classes and field injection. */
final class StructureDetectors {

    private StructureDetectors() {
    }

    // ------------------------------------------------------------------ layers

    @Component
    static final class LayerViolations implements IssueDetector {

        /** Target layers each layer must not depend on. Config and component code may depend on anything. */
        static final Map<String, Set<String>> FORBIDDEN = Map.of(
                "domain", Set.of("web", "service", "persistence"),
                "persistence", Set.of("web", "service"),
                "service", Set.of("web"),
                "web", Set.of("persistence"));

        @Override
        public List<RuleDescription> rules(InsightsProperties p) {
            return List.of(new RuleDescription(IssueType.LAYER_VIOLATION, "Layer violation",
                    "Layers come from Spring roles (web: controllers, service, persistence: repositories, domain: entities). "
                            + "Forbidden: domain → web/service/persistence, persistence → web/service, service → web (MEDIUM); "
                            + "web → persistence, a controller using a repository directly (LOW). Types without a role are not judged."));
        }

        @Override
        public List<Issue> detect(DetectionContext ctx) {
            Map<String, List<TypeDependency>> groups = new TreeMap<>();
            for (TypeDependency d : ctx.dependencies) {
                TypeFact s = ctx.types.get(d.source());
                TypeFact t = ctx.types.get(d.target());
                if (s.layer() != null && t.layer() != null && FORBIDDEN.getOrDefault(s.layer(), Set.of()).contains(t.layer())) {
                    groups.computeIfAbsent(s.qualifiedName() + "|" + t.layer(), k -> new ArrayList<>()).add(d);
                }
            }
            List<Issue> issues = new ArrayList<>();
            groups.forEach((k, deps) -> {
                TypeFact source = ctx.types.get(deps.getFirst().source());
                String targetLayer = ctx.types.get(deps.getFirst().target()).layer();
                List<TypeDependency> sorted = deps.stream()
                        .sorted(Comparator.comparingInt(TypeDependency::relationships).reversed()
                                .thenComparing(d -> ctx.types.get(d.target()).name()))
                        .toList();
                List<TypeFact> targets = sorted.stream().map(d -> ctx.types.get(d.target())).toList();
                List<IssueEvidence> evidence = new ArrayList<>();
                for (TypeFact t : targets.subList(0, Math.min(5, targets.size()))) {
                    evidence.addAll(ctx.evidenceBetween(source.id(), t.id(), ctx.properties.evidencePerStep()));
                }
                boolean bypass = source.layer().equals("web") && targetLayer.equals("persistence");
                String names = targets.stream().limit(3).map(TypeFact::name).collect(Collectors.joining(", "))
                        + (targets.size() > 3 ? " and " + (targets.size() - 3) + " more" : "");
                List<IssueNode> nodes = new ArrayList<>();
                nodes.add(DetectionContext.node(source));
                targets.forEach(t -> nodes.add(DetectionContext.node(t)));
                Map<String, String> metrics = new LinkedHashMap<>();
                metrics.put("from layer", source.layer());
                metrics.put("to layer", targetLayer);
                metrics.put("relationships", String.valueOf(deps.stream().mapToInt(TypeDependency::relationships).sum()));
                issues.add(new Issue(
                        DetectionContext.fingerprint(IssueType.LAYER_VIOLATION,
                                List.of(source.key(), "layer:" + targetLayer)),
                        IssueType.LAYER_VIOLATION, bypass ? Severity.LOW : Severity.MEDIUM,
                        bypass ? source.name() + " uses a repository directly (" + names + ")"
                                : source.name() + " (" + source.layer() + ") depends on the " + targetLayer + " layer (" + names + ")",
                        bypass ? "The controller " + source.name() + " depends on " + names + " in the persistence layer, bypassing services."
                                : source.name() + " belongs to the " + source.layer() + " layer but depends on " + names + " in the "
                                        + targetLayer + " layer, against the usual direction of dependencies.",
                        bypass ? "Business rules, validation and transaction boundaries tend to move into controllers and get duplicated. "
                                + "Small applications sometimes do this deliberately (spring-petclinic does); treat it as a convention check."
                                : "Layers keep responsibilities apart: controllers handle HTTP, services hold business logic, repositories "
                                        + "store data and the domain model depends on none of them. A dependency in the wrong direction "
                                        + "couples the inner layer to details it should not know about.",
                        nodes, DetectionContext.node(source), evidence, metrics,
                        bypass ? List.of("Check whether the controller contains business logic (validation, rules, multi-step updates).",
                                "If so, move it into a service the controller calls; otherwise accept the shortcut as a project convention.")
                                : List.of("Review the relationships below: which " + targetLayer + " type is used, and why?",
                                        "Move the code that needs the " + targetLayer + " layer outwards, or let the " + source.layer()
                                                + " layer own an interface that the " + targetLayer + " layer implements.")));
            });
            return issues;
        }
    }

    // ------------------------------------------------------------------ coupling

    @Component
    static final class Coupling implements IssueDetector {

        @Override
        public List<RuleDescription> rules(InsightsProperties p) {
            return List.of(
                    new RuleDescription(IssueType.HIGH_COUPLING, "High coupling",
                            "A type that depends on at least " + p.fanOut() + " other repository types (MEDIUM; HIGH from "
                                    + 2 * p.fanOut() + ")."),
                    new RuleDescription(IssueType.WIDELY_USED, "Widely used type",
                            "A concrete type used by at least " + p.fanIn() + " other types (INFO): changes to it ripple widely."));
        }

        @Override
        public List<Issue> detect(DetectionContext ctx) {
            Map<Long, List<TypeDependency>> out = new HashMap<>();
            Map<Long, List<TypeDependency>> in = new HashMap<>();
            for (TypeDependency d : ctx.dependencies) {
                out.computeIfAbsent(d.source(), k -> new ArrayList<>()).add(d);
                in.computeIfAbsent(d.target(), k -> new ArrayList<>()).add(d);
            }
            List<Issue> issues = new ArrayList<>();
            int threshold = ctx.properties.fanOut();
            for (TypeFact t : ctx.types.values()) {
                List<TypeDependency> deps = out.getOrDefault(t.id(), List.of());
                int fanIn = in.getOrDefault(t.id(), List.of()).size();
                if (deps.size() >= threshold) {
                    List<TypeDependency> strongest = deps.stream()
                            .sorted(Comparator.comparingInt(TypeDependency::relationships).reversed()
                                    .thenComparing(d -> ctx.types.get(d.target()).name()))
                            .toList();
                    List<IssueEvidence> evidence = new ArrayList<>();
                    evidence.add(DetectionContext.declaration(t));
                    for (TypeDependency d : strongest.subList(0, Math.min(5, strongest.size()))) {
                        evidence.addAll(ctx.evidenceBetween(t.id(), d.target(), 1));
                    }
                    Map<String, String> metrics = new LinkedHashMap<>();
                    metrics.put("depends on (types)", String.valueOf(deps.size()));
                    metrics.put("used by (types)", String.valueOf(fanIn));
                    metrics.put("lines", String.valueOf(t.lines()));
                    metrics.put("strongest dependencies", strongest.stream().limit(5)
                            .map(d -> ctx.types.get(d.target()).name()).collect(Collectors.joining(", ")));
                    List<IssueNode> nodes = new ArrayList<>(List.of(DetectionContext.node(t)));
                    strongest.stream().limit(20).forEach(d -> nodes.add(DetectionContext.node(ctx.types.get(d.target()))));
                    issues.add(new Issue(DetectionContext.fingerprint(IssueType.HIGH_COUPLING, List.of(t.key())),
                            IssueType.HIGH_COUPLING, deps.size() >= 2 * threshold ? Severity.HIGH : Severity.MEDIUM,
                            t.name() + " depends on " + deps.size() + " other types",
                            t.name() + " uses " + deps.size() + " other types of this repository (threshold " + threshold + ").",
                            "A type with many dependencies is affected by changes in all of them, is hard to test in isolation, "
                                    + "and often mixes several responsibilities.",
                            nodes, DetectionContext.node(t), evidence, metrics,
                            List.of("Group the dependencies by purpose (Relationships tab in the explorer, \"Depends on\").",
                                    "If the groups are unrelated, split the type along them; if it orchestrates on purpose "
                                            + "(e.g. a configuration or facade), document that and accept it.")));
                }
                if (fanIn >= ctx.properties.fanIn() && !t.abstractType()) {
                    Map<String, String> metrics = new LinkedHashMap<>();
                    metrics.put("used by (types)", String.valueOf(fanIn));
                    metrics.put("depends on (types)", String.valueOf(deps.size()));
                    List<IssueEvidence> evidence = new ArrayList<>();
                    evidence.add(DetectionContext.declaration(t));
                    in.get(t.id()).stream().sorted(Comparator.comparingInt(TypeDependency::relationships).reversed()).limit(3)
                            .forEach(d -> evidence.addAll(ctx.evidenceBetween(d.source(), t.id(), 1)));
                    issues.add(new Issue(DetectionContext.fingerprint(IssueType.WIDELY_USED, List.of(t.key())),
                            IssueType.WIDELY_USED, Severity.INFO, t.name() + " is used by " + fanIn + " types",
                            t.name() + " is a concrete type that " + fanIn + " other types depend on (threshold "
                                    + ctx.properties.fanIn() + ").",
                            "Central types are not a problem by themselves, but changes to them ripple widely; they deserve "
                                    + "stable APIs and good tests.",
                            List.of(DetectionContext.node(t)), DetectionContext.node(t), evidence, metrics,
                            List.of("Check that the type's public API is small and stable.",
                                    "If many users need only part of it, consider an interface for that part.")));
                }
            }
            return issues;
        }
    }

    // ------------------------------------------------------------------ god classes

    @Component
    static final class GodClasses implements IssueDetector {

        @Override
        public List<RuleDescription> rules(InsightsProperties p) {
            return List.of(new RuleDescription(IssueType.GOD_CLASS, "Large class",
                    "A class or enum with at least " + p.godClassLines() + " lines and " + p.godClassMethods() + " methods, or "
                            + p.godClassLinesAlone() + " lines, or " + p.godClassMethodsAlone() + " methods (MEDIUM; HIGH at twice "
                            + "the single limits)."));
        }

        @Override
        public List<Issue> detect(DetectionContext ctx) {
            Map<Long, Integer> fanOut = new HashMap<>();
            ctx.dependencies.forEach(d -> fanOut.merge(d.source(), 1, Integer::sum));
            InsightsProperties p = ctx.properties;
            List<Issue> issues = new ArrayList<>();
            for (TypeFact t : ctx.types.values()) {
                if (!t.kind().equals("CLASS") && !t.kind().equals("ENUM")) {
                    continue;
                }
                boolean candidate = (t.lines() >= p.godClassLines() && t.methods() >= p.godClassMethods())
                        || t.lines() >= p.godClassLinesAlone() || t.methods() >= p.godClassMethodsAlone();
                if (!candidate) {
                    continue;
                }
                boolean high = t.lines() >= 2 * p.godClassLinesAlone() || t.methods() >= 2 * p.godClassMethodsAlone();
                Map<String, String> metrics = new LinkedHashMap<>();
                metrics.put("lines", String.valueOf(t.lines()));
                metrics.put("methods", String.valueOf(t.methods()));
                metrics.put("fields", String.valueOf(t.fields()));
                metrics.put("depends on (types)", String.valueOf(fanOut.getOrDefault(t.id(), 0)));
                issues.add(new Issue(DetectionContext.fingerprint(IssueType.GOD_CLASS, List.of(t.key())),
                        IssueType.GOD_CLASS, high ? Severity.HIGH : Severity.MEDIUM,
                        t.name() + " is large (" + t.lines() + " lines, " + t.methods() + " methods)",
                        t.name() + " has " + t.lines() + " lines, " + t.methods() + " methods and " + t.fields() + " fields.",
                        "Very large classes usually carry several responsibilities: they are hard to understand, every change "
                                + "risks unrelated behaviour, and they attract even more code.",
                        List.of(DetectionContext.node(t)), DetectionContext.node(t), List.of(DetectionContext.declaration(t)), metrics,
                        List.of("Open the class in the explorer and expand it: look for groups of methods that use the same fields.",
                                "Each such group is a candidate for its own class; generated or data-only classes can be accepted as they are.")));
            }
            return issues;
        }
    }

    // ------------------------------------------------------------------ field injection

    @Component
    static final class FieldInjections implements IssueDetector {

        private final GraphFacts facts;

        FieldInjections(GraphFacts facts) {
            this.facts = facts;
        }

        @Override
        public List<RuleDescription> rules(InsightsProperties p) {
            return List.of(new RuleDescription(IssueType.FIELD_INJECTION, "Field injection",
                    "A production bean with @Autowired/@Inject/@Resource fields (LOW). Test classes are not checked."));
        }

        @Override
        public List<Issue> detect(DetectionContext ctx) {
            Map<Long, List<FieldInjection>> byType = new LinkedHashMap<>();
            for (FieldInjection f : facts.fieldInjections(ctx.snapshotId)) {
                if (ctx.types.containsKey(f.typeId())) {
                    byType.computeIfAbsent(f.typeId(), k -> new ArrayList<>()).add(f);
                }
            }
            List<Issue> issues = new ArrayList<>();
            byType.forEach((typeId, fields) -> {
                TypeFact t = ctx.types.get(typeId);
                List<IssueEvidence> evidence = fields.stream()
                        .map(f -> new IssueEvidence(f.path(), f.line(), "Field injection of "
                                + (ctx.types.containsKey(f.targetId()) ? ctx.types.get(f.targetId()).name() : "a library type"), typeId))
                        .toList();
                List<IssueNode> nodes = new ArrayList<>(List.of(DetectionContext.node(t)));
                fields.stream().map(f -> ctx.types.get(f.targetId())).filter(java.util.Objects::nonNull)
                        .forEach(x -> nodes.add(DetectionContext.node(x)));
                issues.add(new Issue(DetectionContext.fingerprint(IssueType.FIELD_INJECTION, List.of(t.key())),
                        IssueType.FIELD_INJECTION, Severity.LOW,
                        t.name() + " uses field injection (" + fields.size() + (fields.size() == 1 ? " field)" : " fields)"),
                        t.name() + " receives " + fields.size() + (fields.size() == 1 ? " dependency" : " dependencies")
                                + " through injected fields.",
                        "Field injection hides a class's dependencies, prevents final fields and makes the class hard to create "
                                + "in a plain unit test. Spring recommends constructor injection.",
                        nodes, DetectionContext.node(t), evidence, Map.of("injected fields", String.valueOf(fields.size())),
                        List.of("Replace the injected fields with constructor parameters (final fields; with Lombok, @RequiredArgsConstructor).",
                                "A long constructor afterwards is a sign the class does too much.")));
            });
            return issues;
        }
    }
}
