package dev.codeatlas.analysis.api;

import java.util.List;

/**
 * What the Java analyzer found (stored per snapshot; lists are capped, counts are exact).
 *
 * @param hotspots repository types referenced by the most other types (fan-in), a first look at what is
 *                 central before the explorer exists
 */
public record CodeSummary(
        int filesParsed,
        int filesWithErrors,
        List<KindCount> nodes,
        List<EdgeKindCount> edges,
        ResolutionCounts calls,
        ResolutionCounts typeReferences,
        List<KindCount> diagnostics,
        List<SubjectCount> topUnresolved,
        List<DiagnosticSample> diagnosticSample,
        List<TypeHotspot> hotspots,
        List<String> limitations) {

    public record KindCount(String kind, long count) {
    }

    public record EdgeKindCount(String kind, long total, long resolved, long inferred, long external) {
    }

    /** @param classifiedPercent share of references that are not unresolved (0–100) */
    public record ResolutionCounts(long total, long resolved, long inferred, long external, long jdk, long unresolved,
            double classifiedPercent) {
    }

    public record SubjectCount(String category, String subject, long count) {
    }

    public record DiagnosticSample(String category, String filePath, int line, String message) {
    }

    public record TypeHotspot(String key, String name, String qualifiedName, String kind, long fanIn, long fanOut) {
    }
}
