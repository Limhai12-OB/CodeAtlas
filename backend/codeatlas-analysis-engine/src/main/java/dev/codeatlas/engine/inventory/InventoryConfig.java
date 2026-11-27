package dev.codeatlas.engine.inventory;

import java.util.Set;

/**
 * Limits and exclusions for {@link InventoryScanner}.
 *
 * @param maxFiles           hard cap on regular files visited; exceeding it fails the scan
 * @param maxSourceFileBytes files larger than this are recorded as skipped (not analysed)
 * @param maxDepth           directory depth limit
 * @param excludedDirNames   directory names never descended into (build output, VCS, dependencies, IDE)
 */
public record InventoryConfig(int maxFiles, long maxSourceFileBytes, int maxDepth, Set<String> excludedDirNames) {

    public static final Set<String> DEFAULT_EXCLUDED_DIRS = Set.of(
            ".git", ".hg", ".svn",
            "target", "build", "out", ".gradle",
            "node_modules", "bower_components", "dist", "coverage",
            ".idea", ".vscode", ".settings", ".fleet",
            "__pycache__", ".venv", "venv", ".next");

    public InventoryConfig {
        if (maxFiles <= 0 || maxSourceFileBytes <= 0 || maxDepth <= 0) {
            throw new IllegalArgumentException("limits must be positive");
        }
        excludedDirNames = Set.copyOf(excludedDirNames);
    }

    public static InventoryConfig defaults() {
        return new InventoryConfig(100_000, 2L * 1024 * 1024, 64, DEFAULT_EXCLUDED_DIRS);
    }
}
