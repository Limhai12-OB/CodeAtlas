package dev.codeatlas.engine.java;

import dev.codeatlas.engine.common.AnalysisListener;
import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.engine.common.ProgressListener;
import dev.codeatlas.engine.inventory.InventoryConfig;
import dev.codeatlas.engine.inventory.InventoryScanner;
import dev.codeatlas.engine.inventory.ProjectInventory;
import dev.codeatlas.engine.model.CodeEdge;
import dev.codeatlas.engine.model.CodeGraph;
import dev.codeatlas.engine.model.CodeNode;
import dev.codeatlas.engine.model.EdgeKind;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/** Runs the analyzer on the hand-written fixture repositories under {@code src/test/resources/fixtures}. */
final class Fixtures {

    static final Path ROOT = Path.of("src/test/resources/fixtures");

    private Fixtures() {
    }

    static CodeGraph analyze(String fixture) {
        try {
            Path root = ROOT.resolve(fixture).toRealPath();
            ProjectInventory inventory = new InventoryScanner(InventoryConfig.defaults())
                    .scan(root, ProgressListener.NONE, CancellationToken.NONE);
            return new JavaAnalyzer(JavaAnalyzer.Config.defaults())
                    .analyze(root, inventory, AnalysisListener.NONE, CancellationToken.NONE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static CodeNode node(CodeGraph graph, String key) {
        return graph.nodes().stream().filter(n -> n.key().equals(key)).findFirst()
                .orElseThrow(() -> new AssertionError("no node " + key));
    }

    static Optional<CodeEdge> edge(CodeGraph graph, String source, String target, EdgeKind kind) {
        return graph.edges().stream()
                .filter(e -> e.sourceKey().equals(source) && e.targetKey().equals(target) && e.kind() == kind)
                .findFirst();
    }

    static List<CodeEdge> edgesFrom(CodeGraph graph, String source) {
        return graph.edges().stream().filter(e -> e.sourceKey().equals(source)).toList();
    }
}
