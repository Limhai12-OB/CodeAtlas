package dev.codeatlas.engine.java;

import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import dev.codeatlas.engine.common.AnalysisListener;
import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.engine.inventory.ProjectInventory;
import dev.codeatlas.engine.inventory.ProjectInventory.FileKind;
import dev.codeatlas.engine.model.CodeGraph;
import dev.codeatlas.engine.model.Diagnostic;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Java language analyzer: PARSE → declare → RESOLVE → FRAMEWORKS (docs/02-analysis-engine.md §2, stages 3–6).
 *
 * <p>Reads only the Java files listed in the inventory. Nothing is compiled or executed, and no build
 * classpath is used (decision #4): platform types come from the running JDK, library types are named
 * from imports and marked {@code EXTERNAL}.
 */
public final class JavaAnalyzer {

    public static final String STAGE_PARSE = "PARSE";
    public static final String STAGE_RESOLVE = "RESOLVE";
    public static final String STAGE_FRAMEWORKS = SpringDetector.STAGE;

    public record Config(int parseThreads) {
        public static Config defaults() {
            return new Config(Math.min(8, Math.max(1, Runtime.getRuntime().availableProcessors())));
        }
    }

    private final Config config;

    public JavaAnalyzer(Config config) {
        this.config = config;
    }

    public CodeGraph analyze(Path root, ProjectInventory inventory, AnalysisListener listener, CancellationToken cancel) {
        List<SourceParser.Input> inputs = inventory.files().stream()
                .filter(f -> f.language().equals("Java"))
                .filter(f -> f.kind() == FileKind.SOURCE || f.kind() == FileKind.TEST_SOURCE)
                .map(f -> new SourceParser.Input(f.path(), owningModule(f.path(), inventory.modules()),
                        f.kind() == FileKind.TEST_SOURCE))
                .sorted(Comparator.comparing(SourceParser.Input::path))
                .toList();

        listener.stage(STAGE_PARSE);
        SourceParser.Output parsed = new SourceParser(config.parseThreads()).parse(root, inputs, listener, cancel);
        List<ParsedUnit> units = parsed.units().stream().sorted(Comparator.comparing(ParsedUnit::path)).toList();
        cancel.throwIfCancelled();

        listener.stage(STAGE_RESOLVE);
        TypeIndex index = new TypeIndex(units);
        TypeNameResolver names = new TypeNameResolver(index);
        MemberIndex members = new MemberIndex();
        GraphBuilder graph = new GraphBuilder();

        Set<String> usedModules = new HashSet<>();
        units.forEach(u -> usedModules.add(u.modulePath()));
        Declarer declarer = new Declarer(index, names, members, graph);
        declarer.declareModules(root, inventory.modules(), usedModules);
        for (ParsedUnit unit : units) {
            declarer.declare(unit);
        }

        Map<String, TypeDeclaration<?>> byFqn = new HashMap<>();
        for (TypeIndex.TypeEntry entry : index.entries()) {
            byFqn.putIfAbsent(entry.fqn(), entry.declaration());
        }
        JavaSymbolSolver symbolSolver = new JavaSymbolSolver(
                new CombinedTypeSolver(new ReflectionTypeSolver(true), new ParsedSourceTypeSolver(byFqn)));
        units.forEach(u -> symbolSolver.inject(u.cu()));

        ReferenceResolver resolver = new ReferenceResolver(index, names, members, graph);
        parsed.diagnostics().forEach(resolver::diagnostic);
        index.diagnostics.forEach(resolver::diagnostic);
        int done = 0;
        for (ParsedUnit unit : units) {
            cancel.throwIfCancelled();
            resolver.resolve(unit);
            done++;
            listener.onProgress(done, units.size(), "Resolved " + done + " of " + units.size() + " files");
        }

        listener.stage(STAGE_FRAMEWORKS);
        new SpringDetector(graph, resolver::diagnostic).detect();
        cancel.throwIfCancelled();

        List<Diagnostic> diagnostics = new ArrayList<>(resolver.diagnostics());
        diagnostics.sort(Comparator.comparing(Diagnostic::filePath)
                .thenComparingInt(Diagnostic::line)
                .thenComparing(Diagnostic::category)
                .thenComparing(d -> d.subject() == null ? "" : d.subject()));
        return new CodeGraph(graph.nodes(), graph.edges(), diagnostics, resolver.diagnosticCounts(),
                resolver.callStats(), resolver.typeStats(), units.size(), parsed.filesWithErrors());
    }

    /** Nearest enclosing build module of {@code path} ("" when none, i.e. the root/synthetic module). */
    static String owningModule(String path, List<ProjectInventory.ModuleInfo> modules) {
        String best = "";
        for (ProjectInventory.ModuleInfo m : modules) {
            String prefix = m.path();
            if (!prefix.isEmpty() && path.startsWith(prefix + "/") && prefix.length() > best.length()) {
                best = prefix;
            }
        }
        return best;
    }
}
