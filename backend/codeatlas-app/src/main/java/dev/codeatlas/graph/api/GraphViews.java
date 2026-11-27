package dev.codeatlas.graph.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/** Read models of the persisted code graph. Node ids are snapshot-scoped database ids. */
public final class GraphViews {

    private GraphViews() {
    }

    public record SourceLocation(String path, @Schema(nullable = true) Integer startLine,
            @Schema(nullable = true) Integer endLine) {
    }

    public record NodeSummary(
            long id,
            String key,
            String kind,
            String name,
            @Schema(nullable = true) String qualifiedName,
            @Schema(nullable = true) Long parentId,
            int childCount,
            boolean test,
            @Schema(nullable = true) SourceLocation location) {
    }

    public record NodeRef(long id, String key, String kind, String name) {
    }

    public record AnnotationView(String name, String qualifiedName, Map<String, String> attributes) {
    }

    public record RelationCount(String kind, long count) {
    }

    /**
     * @param ancestors containment path from the root module down to the parent
     */
    public record NodeDetail(
            NodeSummary node,
            List<NodeRef> ancestors,
            List<String> modifiers,
            List<AnnotationView> annotations,
            Map<String, String> attributes,
            List<RelationCount> outgoing,
            List<RelationCount> incoming) {
    }

    public record EvidenceView(String path, int line, String origin) {
    }

    /** One relationship seen from a node: {@code node} is the other end. */
    public record Relation(
            NodeSummary node,
            String kind,
            String resolution,
            int occurrences,
            List<EvidenceView> evidence,
            Map<String, String> attributes) {
    }

    public record RelationPage(List<Relation> items, long total, int page, int size) {
    }

    public record FileEntry(
            String name,
            String path,
            boolean directory,
            @Schema(nullable = true) String language,
            @Schema(nullable = true) Long sizeBytes,
            @Schema(nullable = true) Integer lineCount) {
    }

    /**
     * @param truncated the requested range was longer than the per-request line limit
     */
    public record FileContent(String path, String language, int totalLines, int startLine, int endLine, String text,
            boolean truncated) {
    }
}
