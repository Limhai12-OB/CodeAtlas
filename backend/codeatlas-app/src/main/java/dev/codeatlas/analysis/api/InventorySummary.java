package dev.codeatlas.analysis.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * What the inventory stage found. Stored with the snapshot (lists are capped; counts are exact).
 *
 * @param stagesCompleted engine stages that produced this snapshot
 * @param limitations     things this snapshot does not cover, in plain language
 */
public record InventorySummary(
        String buildSystem,
        Totals totals,
        List<LanguageCount> languages,
        List<Module> modules,
        List<SourceRoot> sourceRoots,
        Skipped skipped,
        Excluded excluded,
        List<String> stagesCompleted,
        List<String> limitations) {

    public record Totals(long files, long bytes, long javaSourceFiles, long javaTestFiles, long sourceFiles,
            long testFiles) {
    }

    public record LanguageCount(String language, long files, long bytes) {
    }

    public record Module(String name, String path, String buildSystem, String buildFile,
            @Schema(nullable = true) String parentPath, List<String> declaredModules) {
    }

    public record SourceRoot(String path, @Schema(nullable = true) String modulePath, String language, boolean test) {
    }

    public record Skipped(long count, List<ReasonCount> byReason, List<SkippedFile> sample) {
    }

    public record ReasonCount(String reason, long count) {
    }

    public record SkippedFile(String path, String reason, long sizeBytes) {
    }

    public record Excluded(long count, List<String> sample) {
    }
}
