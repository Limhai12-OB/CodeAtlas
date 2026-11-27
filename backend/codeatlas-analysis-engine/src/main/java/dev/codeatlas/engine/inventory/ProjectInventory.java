package dev.codeatlas.engine.inventory;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Result of the inventory stage: what is in the repository and how it is structured.
 * All paths are repository-relative and use {@code /} separators. Lists are sorted for determinism.
 */
public record ProjectInventory(
        List<InventoryFile> files,
        List<ModuleInfo> modules,
        List<SourceRoot> sourceRoots,
        BuildSystem buildSystem,
        List<SkippedFile> skippedFiles,
        List<String> excludedDirectories) {

    public ProjectInventory {
        files = List.copyOf(files);
        modules = List.copyOf(modules);
        sourceRoots = List.copyOf(sourceRoots);
        skippedFiles = List.copyOf(skippedFiles);
        excludedDirectories = List.copyOf(excludedDirectories);
    }

    public long totalBytes() {
        return files.stream().mapToLong(InventoryFile::sizeBytes).sum();
    }

    public long count(FileKind kind, String language) {
        return files.stream().filter(f -> f.kind() == kind && f.language().equals(language)).count();
    }

    /** File count and bytes per language, sorted by language name. */
    public Map<String, LanguageStats> languages() {
        Map<String, LanguageStats> stats = new TreeMap<>();
        for (InventoryFile f : files) {
            stats.merge(f.language(), new LanguageStats(1, f.sizeBytes()), LanguageStats::plus);
        }
        return stats;
    }

    public enum BuildSystem { MAVEN, GRADLE, MIXED, NONE }

    public enum FileKind { SOURCE, TEST_SOURCE, BUILD, RESOURCE, DOCUMENTATION, OTHER, BINARY }

    public record InventoryFile(String path, String language, long sizeBytes, FileKind kind) {
    }

    /**
     * A directory holding a build file.
     *
     * @param parentPath path of the nearest enclosing module, or {@code null} for top-level modules
     * @param declaredModules child modules declared in the build file (Maven {@code <modules>},
     *                        Gradle {@code include}), as written there
     */
    public record ModuleInfo(String name, String path, BuildSystem buildSystem, String buildFile, String parentPath,
            List<String> declaredModules) {
        public ModuleInfo {
            declaredModules = List.copyOf(declaredModules);
        }
    }

    public record SourceRoot(String path, String modulePath, String language, boolean test) {
    }

    public record SkippedFile(String path, Reason reason, long sizeBytes) {
        public enum Reason { TOO_LARGE, SYMLINK, NOT_A_REGULAR_FILE, TOO_DEEP, UNREADABLE }
    }

    public record LanguageStats(long files, long bytes) {
        LanguageStats plus(LanguageStats other) {
            return new LanguageStats(files + other.files, bytes + other.bytes);
        }
    }
}
