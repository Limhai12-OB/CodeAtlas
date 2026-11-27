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
            @Schema(nullable = true) SourceLocation location,
            @Schema(nullable = true, description = "Spring role (CONTROLLER, SERVICE, REPOSITORY, ENTITY, ...)") String role,
            @Schema(nullable = true, description = "Architectural layer (web, service, persistence, domain, config, component)") String layer) {
    }

    public record NodeRef(long id, String key, String kind, String name) {
    }

    public record AnnotationView(String name, String qualifiedName, Map<String, String> attributes) {
    }

    /** A method or constructor parameter; {@code resolvedType} is the erased fully qualified type when known. */
    public record ParameterView(String name, String type, String resolvedType, boolean varArgs, List<AnnotationView> annotations) {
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
            List<ParameterView> parameters,
            List<RelationCount> outgoing,
            List<RelationCount> incoming) {
    }

    public record EvidenceView(String path, int line, String origin) {
    }

    /**
     * One relationship seen from a node: {@code node} is the other end. Relationships of contained nodes
     * (a type's members, a package's types) are included; {@code via} names the contained node that has
     * the relationship, or is null when it is the selected node itself.
     */
    public record Relation(
            NodeSummary node,
            String kind,
            String resolution,
            int occurrences,
            List<EvidenceView> evidence,
            Map<String, String> attributes,
            @Schema(nullable = true) NodeRef via) {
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
     * Explorer projection request.
     *
     * @param expanded  node ids whose children should be shown (containers render as boxes)
     * @param edgeKinds relationship kinds to include; empty means all
     */
    public record ViewRequest(
            @jakarta.validation.constraints.Size(max = 5000) List<Long> expanded,
            java.util.Set<String> edgeKinds,
            Boolean includeTests,
            Boolean includeExternal) {

        /** Omitted fields mean "no expansion, all kinds, no tests, no libraries". */
        public ViewRequest {
            expanded = expanded == null ? List.of() : List.copyOf(expanded);
            edgeKinds = edgeKinds == null ? java.util.Set.of() : java.util.Set.copyOf(edgeKinds);
            includeTests = Boolean.TRUE.equals(includeTests);
            includeExternal = Boolean.TRUE.equals(includeExternal);
        }
    }

    /**
     * A visible node. {@code kind} is a node kind or {@code LIBRARY} (a group of library types, negative id).
     *
     * @param parentId   containment parent (rendered as the enclosing box when it is visible and expanded)
     * @param expanded   shown as a container whose children are visible
     * @param childCount children that pass the current filters (0 = not expandable)
     */
    public record ViewNode(long id, String key, String kind, String name, @Schema(nullable = true) String qualifiedName,
            @Schema(nullable = true) Long parentId, boolean expanded, int childCount, boolean test,
            @Schema(nullable = true) String role, @Schema(nullable = true) String layer) {
    }

    /**
     * Relationships between two visible nodes, merged from everything they contain.
     *
     * @param relationships number of underlying relationships
     * @param occurrences   number of source locations behind them
     * @param kinds         underlying relationships per kind
     */
    public record ViewEdge(long source, long target, int relationships, int occurrences, Map<String, Integer> kinds,
            int resolved, int inferred, int external) {
    }

    /**
     * @param truncated      more nodes would be visible than the server returns (collapse something)
     * @param candidates     nodes that would be visible without the cap
     * @param edgesTruncated only the strongest edges are returned (the rest exceeded the edge cap)
     * @param edgeCandidates edges between visible nodes before the cap
     */
    public record GraphView(List<ViewNode> nodes, List<ViewEdge> edges, boolean truncated, int candidates,
            boolean edgesTruncated, int edgeCandidates, long elapsedMicros) {
    }

    /**
     * @param truncated the requested range was longer than the per-request line limit
     */
    public record FileContent(String path, String language, int totalLines, int startLine, int endLine, String text,
            boolean truncated) {
    }
}
