package dev.codeatlas.insights.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Architecture issues and the architecture report. */
public final class InsightsViews {

    private InsightsViews() {
    }

    public enum Severity { HIGH, MEDIUM, LOW, INFO }

    public enum IssueType {
        PACKAGE_CYCLE, TYPE_CYCLE, LAYER_VIOLATION, HIGH_COUPLING, WIDELY_USED, GOD_CLASS, FIELD_INJECTION
    }

    /** A code node an issue is about. */
    public record IssueNode(long id, String key, String kind, String name) {
    }

    /**
     * One place in the source that proves the issue.
     *
     * @param nodeId the node the evidence belongs to (for opening it in the explorer), when known
     */
    public record IssueEvidence(String path, int line, String label, @Schema(nullable = true) Long nodeId) {
    }

    /**
     * A rule-based finding. Every issue carries the evidence it was derived from and deterministic
     * investigation steps; nothing is inferred by AI.
     *
     * @param id          stable across snapshots of the same code (derived from the type and the node keys involved)
     * @param metrics     the numbers the rule used, e.g. {@code lines: 812}
     * @param primaryNode the node to open first, when the issue has one
     */
    public record Issue(
            String id,
            IssueType type,
            Severity severity,
            String title,
            String description,
            String whyItMatters,
            List<IssueNode> nodes,
            @Schema(nullable = true) IssueNode primaryNode,
            List<IssueEvidence> evidence,
            Map<String, String> metrics,
            List<String> investigationSteps) {
    }

    public record SeverityCount(Severity severity, int count) {
    }

    public record TypeCount(IssueType type, int count) {
    }

    /**
     * @param rules what each detector checks, with the thresholds in force
     * @param notes coverage limits of this run (e.g. a level that was too large to analyse)
     */
    public record IssueList(
            List<Issue> items,
            List<SeverityCount> bySeverity,
            List<TypeCount> byType,
            List<RuleDescription> rules,
            List<String> notes,
            long elapsedMs) {
    }

    public record RuleDescription(IssueType type, String name, String rule) {
    }

    // ------------------------------------------------------------------ report

    /** Deterministic architecture report of one snapshot: the same snapshot always gives the same report. */
    public record Report(
            ReportHeader header,
            List<ReportFigure> figures,
            List<ReportModule> modules,
            List<ReportCount> layers,
            List<ReportCount> roles,
            List<ReportEndpoint> endpoints,
            int endpointCount,
            List<ReportPackage> packages,
            List<ReportCycle> cycles,
            List<ReportHotspot> hotspots,
            List<SeverityCount> issuesBySeverity,
            List<ReportIssue> issues,
            List<String> limitations) {
    }

    public record ReportHeader(String projectName, String snapshotId, @Schema(nullable = true) String ref,
            @Schema(nullable = true) String commitSha, @Schema(nullable = true) String sourceLabel, String engineVersion,
            @Schema(nullable = true) Instant analysedAt) {
    }

    /** A headline number, e.g. "Types: 1,600". */
    public record ReportFigure(String label, String value) {
    }

    public record ReportModule(String name, String path, String buildSystem) {
    }

    public record ReportCount(String name, long count) {
    }

    public record ReportEndpoint(String httpMethod, String path, String handler) {
    }

    public record ReportPackage(long id, String name, int types, int afferent, int efferent,
            @Schema(nullable = true) Double instability, double abstractness, @Schema(nullable = true) Double distance,
            boolean inCycle) {
    }

    public record ReportCycle(int size, List<String> path) {
    }

    public record ReportHotspot(String name, String qualifiedName, long fanIn, long fanOut) {
    }

    public record ReportIssue(String id, Severity severity, IssueType type, String title,
            @Schema(nullable = true) String location) {
    }
}
