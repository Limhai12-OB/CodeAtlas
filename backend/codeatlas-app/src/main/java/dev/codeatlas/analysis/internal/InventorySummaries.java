package dev.codeatlas.analysis.internal;

import dev.codeatlas.analysis.api.InventorySummary;
import dev.codeatlas.engine.inventory.ProjectInventory;
import dev.codeatlas.engine.inventory.ProjectInventory.FileKind;
import dev.codeatlas.engine.inventory.ProjectInventory.SkippedFile;
import dev.codeatlas.ingestion.api.IngestionService.PreparedSource;
import dev.codeatlas.projects.api.SourceType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Maps an engine {@link ProjectInventory} to the stored, size-capped {@link InventorySummary}. */
final class InventorySummaries {

    static final int MAX_MODULES = 500;
    static final int MAX_SOURCE_ROOTS = 1000;
    static final int SAMPLE = 50;

    private InventorySummaries() {
    }

    static InventorySummary from(ProjectInventory inv, PreparedSource source, SourceType sourceType,
            long maxSourceFileBytes) {
        long sourceFiles = inv.files().stream().filter(f -> f.kind() == FileKind.SOURCE).count();
        long testFiles = inv.files().stream().filter(f -> f.kind() == FileKind.TEST_SOURCE).count();
        var totals = new InventorySummary.Totals(inv.files().size(), inv.totalBytes(),
                inv.count(FileKind.SOURCE, "Java"), inv.count(FileKind.TEST_SOURCE, "Java"), sourceFiles, testFiles);

        List<InventorySummary.LanguageCount> languages = inv.languages().entrySet().stream()
                .map(e -> new InventorySummary.LanguageCount(e.getKey(), e.getValue().files(), e.getValue().bytes()))
                .sorted(Comparator.comparingLong(InventorySummary.LanguageCount::files).reversed()
                        .thenComparing(InventorySummary.LanguageCount::language))
                .toList();

        List<InventorySummary.Module> modules = inv.modules().stream().limit(MAX_MODULES)
                .map(m -> new InventorySummary.Module(m.name(), m.path(), m.buildSystem().name(), m.buildFile(),
                        m.parentPath(), m.declaredModules()))
                .toList();
        List<InventorySummary.SourceRoot> roots = inv.sourceRoots().stream().limit(MAX_SOURCE_ROOTS)
                .map(r -> new InventorySummary.SourceRoot(r.path(), r.modulePath(), r.language(), r.test()))
                .toList();

        Map<String, Long> byReason = new TreeMap<>();
        inv.skippedFiles().forEach(s -> byReason.merge(s.reason().name(), 1L, Long::sum));
        var skipped = new InventorySummary.Skipped(inv.skippedFiles().size(),
                byReason.entrySet().stream().map(e -> new InventorySummary.ReasonCount(e.getKey(), e.getValue())).toList(),
                inv.skippedFiles().stream().limit(SAMPLE)
                        .map(s -> new InventorySummary.SkippedFile(s.path(), s.reason().name(), s.sizeBytes())).toList());
        var excluded = new InventorySummary.Excluded(inv.excludedDirectories().size(),
                inv.excludedDirectories().stream().limit(SAMPLE).toList());

        return new InventorySummary(inv.buildSystem().name(), totals, languages, modules, roots, skipped, excluded,
                List.of("INVENTORY"), limitations(inv, source, sourceType, maxSourceFileBytes));
    }

    private static List<String> limitations(ProjectInventory inv, PreparedSource source, SourceType sourceType,
            long maxSourceFileBytes) {
        List<String> notes = new ArrayList<>();
        notes.add("Source code has not been parsed yet (planned for M3): this snapshot contains the file inventory "
                + "and project structure only, with no classes, dependencies or endpoints.");
        notes.add(".gitignore rules are not applied. Standard build, dependency and IDE directories are excluded.");
        long tooLarge = inv.skippedFiles().stream().filter(s -> s.reason() == SkippedFile.Reason.TOO_LARGE).count();
        if (tooLarge > 0) {
            notes.add(tooLarge + " file(s) larger than " + (maxSourceFileBytes / 1024) + " KB were skipped.");
        }
        long links = inv.skippedFiles().stream().filter(s -> s.reason() == SkippedFile.Reason.SYMLINK).count()
                + source.skippedLinks();
        if (links > 0) {
            notes.add(links + " symbolic or hard link(s) were not followed.");
        }
        if (inv.files().stream().noneMatch(f -> f.language().equals("Java"))) {
            notes.add("No Java source files were found. CodeAtlas currently analyses Java / Spring Boot projects.");
        }
        if (sourceType == SourceType.LOCAL) {
            notes.add("Analysed in place from a server directory; files changed during the analysis may be inconsistent.");
        }
        return notes;
    }
}
