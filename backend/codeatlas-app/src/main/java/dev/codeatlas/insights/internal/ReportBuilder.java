package dev.codeatlas.insights.internal;

import dev.codeatlas.analysis.api.AnalysisService;
import dev.codeatlas.analysis.api.CodeSummary;
import dev.codeatlas.analysis.api.SnapshotDetail;
import dev.codeatlas.analysis.api.SnapshotStatus;
import dev.codeatlas.graph.api.ArchitectureService;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyLevel;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyView;
import dev.codeatlas.graph.api.ArchitectureViews.EndpointView;
import dev.codeatlas.graph.api.GraphFacts;
import dev.codeatlas.graph.api.GraphFacts.TypeFact;
import dev.codeatlas.insights.api.InsightsViews.IssueList;
import dev.codeatlas.insights.api.InsightsViews.Report;
import dev.codeatlas.insights.api.InsightsViews.ReportCount;
import dev.codeatlas.insights.api.InsightsViews.ReportCycle;
import dev.codeatlas.insights.api.InsightsViews.ReportEndpoint;
import dev.codeatlas.insights.api.InsightsViews.ReportFigure;
import dev.codeatlas.insights.api.InsightsViews.ReportHeader;
import dev.codeatlas.insights.api.InsightsViews.ReportHotspot;
import dev.codeatlas.insights.api.InsightsViews.ReportIssue;
import dev.codeatlas.insights.api.InsightsViews.ReportModule;
import dev.codeatlas.insights.api.InsightsViews.ReportPackage;
import dev.codeatlas.projects.api.ProjectQueryService;
import dev.codeatlas.shared.error.ApiException;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The deterministic architecture report: only facts from the snapshot, in a fixed order, so the same
 * snapshot always yields the same report (decision #49).
 */
@Component
class ReportBuilder {

    static final int MAX_ENDPOINTS = 200;
    static final int MAX_ISSUES = 100;

    /** What the engine does not model, always listed so readers do not over-trust the report. */
    static final List<String> NOT_MODELLED = List.of(
            "Analysis is static: nothing is compiled or executed, and no build classpath is used; library types are named from imports.",
            "Not modelled: reflection, dynamic proxies and AOP, conditional beans (@Conditional, @Profile), beans registered at runtime, "
                    + "functional routes (RouterFunction), and which implementation Spring injects when there are several.",
            "Request flows follow every implementation of an interface method (marked inferred).",
            "Issues are rule-based heuristics with documented thresholds; they point at code worth reviewing, not at verdicts.");

    /** Limitation texts stored by snapshots of earlier versions that are no longer true. */
    static final java.util.Set<String> OBSOLETE = java.util.Set.of(
            "The code graph is stored and queryable through the API; the visual Architecture Explorer arrives in M5.");

    private final AnalysisService analyses;
    private final ProjectQueryService projects;
    private final ArchitectureService architecture;
    private final GraphFacts facts;

    ReportBuilder(AnalysisService analyses, ProjectQueryService projects, ArchitectureService architecture, GraphFacts facts) {
        this.analyses = analyses;
        this.projects = projects;
        this.architecture = architecture;
        this.facts = facts;
    }

    Report build(UUID ownerId, UUID snapshotId, IssueList issues) {
        SnapshotDetail detail = analyses.get(ownerId, snapshotId);
        if (detail.snapshot().status() != SnapshotStatus.COMPLETED || detail.code() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "snapshot-not-completed", "The report needs a completed analysis");
        }
        var snapshot = detail.snapshot();
        String projectName = projects.get(ownerId, snapshot.projectId()).name();
        CodeSummary code = detail.code();
        List<TypeFact> types = facts.types(snapshotId).stream().filter(t -> !t.test()).toList();
        List<EndpointView> endpoints = architecture.endpoints(snapshotId);

        NumberFormat n = NumberFormat.getIntegerInstance(Locale.ROOT);
        List<ReportFigure> figures = new ArrayList<>();
        figures.add(new ReportFigure("Java files analysed", n.format(code.filesParsed())));
        figures.add(new ReportFigure("Production types", n.format(types.size())));
        figures.add(new ReportFigure("Packages", n.format(types.stream().map(TypeFact::packageId).distinct().count())));
        figures.add(new ReportFigure("HTTP endpoints", n.format(endpoints.size())));
        figures.add(new ReportFigure("Relationships", n.format(code.edges().stream().mapToLong(CodeSummary.EdgeKindCount::total).sum())));
        figures.add(new ReportFigure("Calls classified", String.format(Locale.ROOT, "%.1f%%", code.calls().classifiedPercent())));
        figures.add(new ReportFigure("Type references classified",
                String.format(Locale.ROOT, "%.1f%%", code.typeReferences().classifiedPercent())));

        List<ReportModule> modules = detail.summary() == null ? List.of() : detail.summary().modules().stream()
                .map(m -> new ReportModule(m.name(), m.path().isEmpty() ? "." : m.path(), m.buildSystem())).toList();

        Map<String, Long> layers = new TreeMap<>();
        Map<String, Long> roles = new TreeMap<>();
        for (TypeFact t : types) {
            layers.merge(t.layer() == null ? "(none)" : t.layer(), 1L, Long::sum);
            if (t.role() != null) {
                roles.merge(t.role(), 1L, Long::sum);
            }
        }

        List<ReportPackage> packages = new ArrayList<>();
        List<ReportCycle> cycles = new ArrayList<>();
        List<String> limitations = new ArrayList<>();
        try {
            DependencyView deps = architecture.dependencies(snapshotId, DependencyLevel.PACKAGE, null, false);
            Map<Long, String> names = new TreeMap<>();
            deps.units().forEach(u -> names.put(u.id(), u.qualifiedName() == null ? u.name() : u.qualifiedName()));
            deps.units().forEach(u -> packages.add(new ReportPackage(u.id(), names.get(u.id()), u.types(), u.afferent(),
                    u.efferent(), u.instability(), u.abstractness(), u.distance(), u.cycle() >= 0)));
            deps.cycles().forEach(c -> cycles.add(new ReportCycle(c.members().size(), c.path().stream().map(names::get).toList())));
        } catch (ApiException e) {
            limitations.add("Package dependencies are not included: " + e.getMessage());
        }

        // Limitations from this snapshot first (inventory, analyser, diagnostics), then the general ones.
        // (unresolved calls and syntax errors are already among the analyser's own limitations)
        LinkedHashSet<String> fromSnapshot = new LinkedHashSet<>();
        if (detail.summary() != null) {
            fromSnapshot.addAll(detail.summary().limitations());
        }
        fromSnapshot.addAll(code.limitations());
        fromSnapshot.removeIf(OBSOLETE::contains);
        limitations.addAll(fromSnapshot);
        code.diagnostics().stream().filter(d -> d.count() > 0)
                .forEach(d -> limitations.add(n.format(d.count()) + " diagnostic(s) of category " + d.kind() + "."));
        if (code.typeReferences().unresolved() > 0) {
            limitations.add(n.format(code.typeReferences().unresolved()) + " of " + n.format(code.typeReferences().total())
                    + " type references could not be resolved.");
        }
        limitations.addAll(issues.notes());
        limitations.addAll(NOT_MODELLED);

        return new Report(
                new ReportHeader(projectName, snapshotId.toString(), snapshot.ref(), snapshot.commitSha(), snapshot.sourceLabel(),
                        snapshot.engineVersion(), snapshot.finishedAt()),
                figures, modules,
                layers.entrySet().stream().map(e -> new ReportCount(e.getKey(), e.getValue())).toList(),
                roles.entrySet().stream().map(e -> new ReportCount(e.getKey(), e.getValue())).toList(),
                endpoints.stream().limit(MAX_ENDPOINTS)
                        .map(e -> new ReportEndpoint(e.httpMethod(), e.path(), e.controller().name() + "." + e.handler().name() + "()"))
                        .toList(),
                endpoints.size(), packages, cycles,
                code.hotspots().stream().map(h -> new ReportHotspot(h.name(), h.qualifiedName(), h.fanIn(), h.fanOut())).toList(),
                issues.bySeverity(),
                issues.items().stream().limit(MAX_ISSUES).map(i -> new ReportIssue(i.id(), i.severity(), i.type(), i.title(),
                        i.evidence().isEmpty() ? null : i.evidence().getFirst().path() + ":" + i.evidence().getFirst().line()))
                        .collect(Collectors.toList()),
                limitations);
    }
}
