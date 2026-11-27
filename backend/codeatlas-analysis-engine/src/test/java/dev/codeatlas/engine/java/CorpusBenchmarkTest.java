package dev.codeatlas.engine.java;

import dev.codeatlas.engine.common.AnalysisListener;
import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.engine.common.ProgressListener;
import dev.codeatlas.engine.inventory.InventoryConfig;
import dev.codeatlas.engine.inventory.InventoryScanner;
import dev.codeatlas.engine.inventory.ProjectInventory;
import dev.codeatlas.engine.model.CodeGraph;
import dev.codeatlas.engine.model.Diagnostic;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Opt-in measurement on a real repository checkout (risk R1/R2 tracking):
 * {@code ./mvnw -pl codeatlas-analysis-engine test -Dtest=CorpusBenchmarkTest -Dcodeatlas.corpus=/path/to/repo}.
 * Prints resolution statistics, the most frequent unresolved subjects, timing and heap use.
 */
@EnabledIfSystemProperty(named = "codeatlas.corpus", matches = ".+")
class CorpusBenchmarkTest {

    @Test
    void analyzeCorpus() throws Exception {
        Path root = Path.of(System.getProperty("codeatlas.corpus")).toRealPath();
        long start = System.nanoTime();
        ProjectInventory inventory = new InventoryScanner(InventoryConfig.defaults())
                .scan(root, ProgressListener.NONE, CancellationToken.NONE);
        long inventoryMs = (System.nanoTime() - start) / 1_000_000;
        start = System.nanoTime();
        CodeGraph graph = new JavaAnalyzer(JavaAnalyzer.Config.defaults())
                .analyze(root, inventory, AnalysisListener.NONE, CancellationToken.NONE);
        long analyzeMs = (System.nanoTime() - start) / 1_000_000;
        Runtime rt = Runtime.getRuntime();

        System.out.printf("corpus=%s%nfiles=%d withErrors=%d nodes=%d edges=%d inventoryMs=%d analyzeMs=%d heapUsedMb=%d%n",
                root.getFileName(), graph.filesParsed(), graph.filesWithErrors(), graph.nodes().size(), graph.edges().size(),
                inventoryMs, analyzeMs, (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024));
        System.out.printf("calls=%s classified=%.1f%%%n", graph.calls(), graph.calls().classifiedRatio() * 100);
        System.out.printf("types=%s classified=%.1f%%%n", graph.typeReferences(), graph.typeReferences().classifiedRatio() * 100);
        System.out.println("diagnostics=" + graph.diagnosticCounts());
        Map<String, Long> top = graph.diagnostics().stream()
                .filter(d -> d.category() == Diagnostic.Category.UNRESOLVED_CALL || d.category() == Diagnostic.Category.UNRESOLVED_TYPE)
                .collect(Collectors.groupingBy(d -> d.category() + " " + d.subject(), Collectors.counting()));
        top.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(25)
                .forEach(e -> System.out.println("  " + e.getValue() + "  " + e.getKey()));
        graph.diagnostics().stream().filter(d -> d.category() == Diagnostic.Category.UNRESOLVED_CALL).limit(15)
                .forEach(d -> System.out.println("  at " + d.filePath() + ":" + d.line() + "  " + d.subject()));
        Function<Object, String> unused = Object::toString;
        unused.apply(Comparator.naturalOrder());
    }
}
