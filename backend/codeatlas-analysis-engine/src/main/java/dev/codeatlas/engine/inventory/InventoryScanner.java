package dev.codeatlas.engine.inventory;

import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.engine.common.ProgressListener;
import dev.codeatlas.engine.inventory.ProjectInventory.BuildSystem;
import dev.codeatlas.engine.inventory.ProjectInventory.FileKind;
import dev.codeatlas.engine.inventory.ProjectInventory.InventoryFile;
import dev.codeatlas.engine.inventory.ProjectInventory.ModuleInfo;
import dev.codeatlas.engine.inventory.ProjectInventory.SkippedFile;
import dev.codeatlas.engine.inventory.ProjectInventory.SkippedFile.Reason;
import dev.codeatlas.engine.inventory.ProjectInventory.SourceRoot;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.FileVisitor;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stage 1–2 of the engine pipeline (docs/02-analysis-engine.md): walks a repository snapshot and
 * produces a {@link ProjectInventory}: files, modules, source roots and build system.
 *
 * <p>Security: symbolic links are never followed (recorded as skipped), excluded directories are
 * never entered, and file count, size and depth are bounded by {@link InventoryConfig}. Only build
 * files are read, and those are parsed as size-capped data.
 */
public final class InventoryScanner {

    private static final Pattern SOURCE_ROOT =
            Pattern.compile("^((?:.*/)?src/([^/]+)/(java|kotlin|groovy|scala))/");
    private static final int PROGRESS_EVERY = 500;
    private static final int CANCEL_CHECK_EVERY = 64;

    private final InventoryConfig config;

    public InventoryScanner(InventoryConfig config) {
        this.config = config;
    }

    public ProjectInventory scan(Path root, ProgressListener progress, CancellationToken cancel) throws IOException {
        Path base = root.toRealPath();
        if (!Files.isDirectory(base, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Not a directory: " + root);
        }
        Walker walker = new Walker(base, progress, cancel);
        Files.walkFileTree(base, EnumSet.noneOf(java.nio.file.FileVisitOption.class), Integer.MAX_VALUE, walker);
        progress.onProgress(walker.visited, walker.visited, "Scanned " + walker.visited + " files");

        walker.files.sort(Comparator.comparing(InventoryFile::path));
        walker.skipped.sort(Comparator.comparing(SkippedFile::path));
        List<ModuleInfo> modules = buildModules(base, walker.buildFilesByDir);
        return new ProjectInventory(
                walker.files,
                modules,
                sourceRoots(walker.files, modules),
                overallBuildSystem(modules),
                walker.skipped,
                walker.excludedDirs.stream().sorted().toList());
    }

    private final class Walker implements FileVisitor<Path> {
        final Path base;
        final ProgressListener progress;
        final CancellationToken cancel;
        final List<InventoryFile> files = new ArrayList<>();
        final List<SkippedFile> skipped = new ArrayList<>();
        final List<String> excludedDirs = new ArrayList<>();
        /** directory (relative, "" for root) → build file names present in it */
        final Map<String, TreeSet<String>> buildFilesByDir = new TreeMap<>();
        long visited;

        Walker(Path base, ProgressListener progress, CancellationToken cancel) {
            this.base = base;
            this.progress = progress;
            this.cancel = cancel;
        }

        @Override
        public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
            if (dir.equals(base)) {
                return FileVisitResult.CONTINUE;
            }
            String rel = relative(dir);
            if (config.excludedDirNames().contains(dir.getFileName().toString())) {
                excludedDirs.add(rel);
                return FileVisitResult.SKIP_SUBTREE;
            }
            if (base.relativize(dir).getNameCount() > config.maxDepth()) {
                skipped.add(new SkippedFile(rel, Reason.TOO_DEEP, 0));
                return FileVisitResult.SKIP_SUBTREE;
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
            if (++visited > config.maxFiles()) {
                throw new InventoryLimitExceededException(
                        "Repository has more than " + config.maxFiles() + " files (after exclusions)");
            }
            if (visited % CANCEL_CHECK_EVERY == 0) {
                cancel.throwIfCancelled();
            }
            if (visited % PROGRESS_EVERY == 0) {
                progress.onProgress(visited, -1, "Scanned " + visited + " files");
            }

            String rel = relative(file);
            if (attrs.isSymbolicLink()) {
                skipped.add(new SkippedFile(rel, Reason.SYMLINK, 0));
                return FileVisitResult.CONTINUE;
            }
            if (!attrs.isRegularFile()) {
                skipped.add(new SkippedFile(rel, Reason.NOT_A_REGULAR_FILE, 0));
                return FileVisitResult.CONTINUE;
            }

            FileClassifier.Classification c = FileClassifier.classify(rel);
            long size = attrs.size();
            if (c.kind() != FileKind.BINARY && size > config.maxSourceFileBytes()) {
                skipped.add(new SkippedFile(rel, Reason.TOO_LARGE, size));
                return FileVisitResult.CONTINUE;
            }
            files.add(new InventoryFile(rel, c.language(), size, c.kind()));

            String name = file.getFileName().toString();
            if (isModuleMarker(name)) {
                buildFilesByDir.computeIfAbsent(parentOf(rel), k -> new TreeSet<>()).add(name);
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFileFailed(Path file, IOException exc) {
            skipped.add(new SkippedFile(relative(file), Reason.UNREADABLE, 0));
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult postVisitDirectory(Path dir, IOException exc) {
            return FileVisitResult.CONTINUE;
        }

        private String relative(Path p) {
            return base.relativize(p).toString().replace('\\', '/');
        }
    }

    private static boolean isModuleMarker(String fileName) {
        return switch (fileName) {
            case "pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts" -> true;
            default -> false;
        };
    }

    private static List<ModuleInfo> buildModules(Path base, Map<String, TreeSet<String>> buildFilesByDir) {
        List<ModuleInfo> modules = new ArrayList<>();
        for (Map.Entry<String, TreeSet<String>> e : buildFilesByDir.entrySet()) {
            String dir = e.getKey();
            TreeSet<String> names = e.getValue();
            Path dirPath = dir.isEmpty() ? base : base.resolve(dir);
            boolean maven = names.contains("pom.xml");
            boolean gradle = names.stream().anyMatch(n -> n.contains("gradle"));

            String defaultName = dir.isEmpty() ? base.getFileName().toString() : dir.substring(dir.lastIndexOf('/') + 1);
            String name = defaultName;
            List<String> declared = new ArrayList<>();
            String buildFile;
            if (maven) {
                BuildFileParser.MavenModel model = BuildFileParser.parseMaven(dirPath.resolve("pom.xml"));
                name = model.artifactId().orElse(defaultName);
                declared.addAll(model.modules());
                buildFile = "pom.xml";
            } else {
                buildFile = names.contains("build.gradle.kts") ? "build.gradle.kts"
                        : names.contains("build.gradle") ? "build.gradle"
                        : names.first();
            }
            if (gradle) {
                Optional<String> settings = names.stream().filter(n -> n.startsWith("settings.gradle")).findFirst();
                if (settings.isPresent()) {
                    BuildFileParser.GradleSettings s = BuildFileParser.parseGradleSettings(dirPath.resolve(settings.get()));
                    if (!maven) {
                        name = s.rootProjectName().orElse(name);
                    }
                    declared.addAll(s.includes());
                }
            }
            BuildSystem system = maven && gradle ? BuildSystem.MIXED : maven ? BuildSystem.MAVEN : BuildSystem.GRADLE;
            String path = dir;
            modules.add(new ModuleInfo(name, path, system, path.isEmpty() ? buildFile : path + "/" + buildFile,
                    nearestAncestor(path, buildFilesByDir), declared));
        }
        return modules;
    }

    private static String nearestAncestor(String path, Map<String, ?> dirs) {
        if (path.isEmpty()) {
            return null;
        }
        String current = parentOf(path);
        while (true) {
            if (dirs.containsKey(current)) {
                return current;
            }
            if (current.isEmpty()) {
                return null;
            }
            current = parentOf(current);
        }
    }

    private static List<SourceRoot> sourceRoots(List<InventoryFile> files, List<ModuleInfo> modules) {
        Map<String, SourceRoot> roots = new TreeMap<>();
        Map<String, ModuleInfo> moduleByPath = new TreeMap<>();
        modules.forEach(m -> moduleByPath.put(m.path(), m));
        for (InventoryFile f : files) {
            if (f.kind() != FileKind.SOURCE && f.kind() != FileKind.TEST_SOURCE) {
                continue;
            }
            Matcher m = SOURCE_ROOT.matcher(f.path());
            if (m.find()) {
                String rootPath = m.group(1);
                roots.computeIfAbsent(rootPath, p -> new SourceRoot(p,
                        owningModule(p, moduleByPath), languageOf(m.group(3)), FileClassifier.isTestSourceSet(m.group(2))));
            }
        }
        return List.copyOf(roots.values());
    }

    private static String owningModule(String path, Map<String, ModuleInfo> moduleByPath) {
        String current = path;
        while (true) {
            if (moduleByPath.containsKey(current)) {
                return current;
            }
            if (current.isEmpty()) {
                return null;
            }
            current = parentOf(current);
        }
    }

    private static String languageOf(String dirName) {
        return switch (dirName) {
            case "java" -> "Java";
            case "kotlin" -> "Kotlin";
            case "groovy" -> "Groovy";
            default -> "Scala";
        };
    }

    private static BuildSystem overallBuildSystem(List<ModuleInfo> modules) {
        boolean maven = modules.stream().anyMatch(m -> m.buildSystem() != BuildSystem.GRADLE);
        boolean gradle = modules.stream().anyMatch(m -> m.buildSystem() != BuildSystem.MAVEN);
        if (maven && gradle) {
            return BuildSystem.MIXED;
        }
        return maven ? BuildSystem.MAVEN : gradle ? BuildSystem.GRADLE : BuildSystem.NONE;
    }

    private static String parentOf(String rel) {
        int slash = rel.lastIndexOf('/');
        return slash < 0 ? "" : rel.substring(0, slash);
    }
}
