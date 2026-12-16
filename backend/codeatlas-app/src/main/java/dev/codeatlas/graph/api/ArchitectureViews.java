package dev.codeatlas.graph.api;

import dev.codeatlas.graph.api.GraphViews.NodeRef;
import dev.codeatlas.graph.api.GraphViews.NodeSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/** Architecture views derived from the code graph: HTTP endpoints, request flows and dependency structure. */
public final class ArchitectureViews {

    private ArchitectureViews() {
    }

    /**
     * An HTTP endpoint declared by a Spring controller.
     *
     * @param dynamicPath the path contains a part that is not a compile-time constant, shown as {@code {?expr}}
     */
    public record EndpointView(
            long id,
            String httpMethod,
            String path,
            boolean dynamicPath,
            @Schema(nullable = true) String consumes,
            @Schema(nullable = true) String produces,
            NodeSummary handler,
            NodeRef controller) {
    }

    /**
     * What a request to an endpoint carries, derived from the handler's parameters as Spring MVC binds them.
     * Built from source alone, so names that are not literals and types outside the repository are best effort.
     *
     * @param parameters path, query, header, cookie and multipart parameters, in handler order (path variables
     *                   that only appear in the path template come last)
     * @param body       the request body, or null when the handler reads none
     * @param notes      what could not be described exactly (non-literal names, open-ended maps, unknown types);
     *                   a path that is not fully known is flagged by {@link EndpointView#dynamicPath()} instead
     */
    public record RequestShape(
            EndpointView endpoint,
            List<RequestParameter> parameters,
            @Schema(nullable = true) RequestBodyShape body,
            List<String> notes) {
    }

    public enum ParameterLocation { PATH, QUERY, HEADER, COOKIE, PART }

    /**
     * @param type         the Java type as written in the source
     * @param defaultValue Spring's {@code defaultValue}, when it is a literal
     * @param javaName     the handler parameter this comes from; null for a path variable known only from the path
     */
    public record RequestParameter(
            String name,
            ParameterLocation in,
            String type,
            boolean required,
            @Schema(nullable = true) String defaultValue,
            @Schema(nullable = true) String javaName) {
    }

    /**
     * @param type        the Java type as written in the source
     * @param typeNode    the body type when it is declared in the repository
     * @param fieldsKnown whether {@code fields} describes the body (false for library types, collections and maps)
     * @param fields      JSON properties: non-static, non-transient fields including inherited ones, renamed by
     *                    {@code @JsonProperty} and without {@code @JsonIgnore}
     */
    public record RequestBodyShape(
            String type,
            @Schema(nullable = true) NodeRef typeNode,
            boolean required,
            boolean fieldsKnown,
            List<BodyField> fields) {
    }

    /** @param required the field carries {@code @NotNull}, {@code @NotBlank} or {@code @NotEmpty} */
    public record BodyField(String name, String type, boolean required) {
    }

    /**
     * What a request reaches: types visited by following calls from the handler (interface calls continue
     * into their implementations), repositories' entities and the entities' tables.
     */
    public record FlowView(EndpointView endpoint, List<FlowNode> nodes, List<FlowEdge> edges, boolean truncated) {
    }

    /** @param step number of hops from the handler's type (0 = the controller) */
    public record FlowNode(long id, String key, String kind, String name, @Schema(nullable = true) String qualifiedName,
            @Schema(nullable = true) String role, @Schema(nullable = true) String layer, int step) {
    }

    /**
     * @param kind    CALLS, IMPLEMENTED_BY (interface to implementation, inferred dispatch), MANAGES
     *                (repository to entity) or MAPS_TO (entity to table)
     * @param methods methods called along this edge (CALLS only), sorted
     */
    public record FlowEdge(long source, long target, String kind, List<String> methods, boolean inferred) {
    }

    public enum DependencyLevel { MODULE, PACKAGE, TYPE }

    /**
     * Dependency structure at one level. Units are ordered so that dependencies come before their
     * dependants; a cell above the diagonal (a unit depending on a later one) only occurs inside a cycle.
     */
    public record DependencyView(
            DependencyLevel level,
            List<DependencyUnit> units,
            List<DependencyCell> cells,
            List<DependencyCycle> cycles,
            long elapsedMicros) {
    }

    /**
     * A module, package or type with Robert C. Martin's package metrics.
     *
     * @param afferent     units depending on this one (Ca)
     * @param efferent     units this one depends on (Ce)
     * @param instability  Ce / (Ca + Ce); null for an isolated unit (no dependencies either way), where it is undefined
     * @param abstractness abstract types (interfaces, annotations, abstract classes) / types
     * @param distance     |A + I - 1|, distance from the main sequence; null when instability is
     * @param cycle        index into {@link DependencyView#cycles()}, or -1
     */
    public record DependencyUnit(
            long id,
            String key,
            String kind,
            String name,
            @Schema(nullable = true) String qualifiedName,
            int types,
            int abstractTypes,
            int afferent,
            int efferent,
            @Schema(nullable = true) Double instability,
            double abstractness,
            @Schema(nullable = true) Double distance,
            int cycle) {
    }

    /**
     * Relationships from everything in {@code source} to everything in {@code target} (unit ids).
     *
     * @param kinds relationship count per kind
     */
    public record DependencyCell(long source, long target, int relationships, int occurrences, Map<String, Integer> kinds,
            boolean inCycle) {
    }

    /**
     * A strongly connected set of units, with one shortest cycle through it as an example.
     *
     * @param members unit ids
     * @param path    unit ids of an example cycle, first repeated at the end
     */
    public record DependencyCycle(List<Long> members, List<Long> path) {
    }

    /** One code relationship that makes up a dependency between two units. */
    public record DependencyEvidence(
            NodeSummary from,
            NodeSummary to,
            String kind,
            String resolution,
            int occurrences,
            List<GraphViews.EvidenceView> evidence) {
    }

    public record DependencyEvidencePage(List<DependencyEvidence> items, long total, int page, int size) {
    }
}
