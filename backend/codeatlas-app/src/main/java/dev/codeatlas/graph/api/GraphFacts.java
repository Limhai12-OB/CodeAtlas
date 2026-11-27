package dev.codeatlas.graph.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Type-level facts for rule-based analysis (architecture issues, reports). Callers must have authorised the
 * snapshot via {@link SnapshotAccess}. Library types, endpoints and tables are not types here.
 */
public interface GraphFacts {

    /** Every repository type (production and test), including nested types. */
    List<TypeFact> types(UUID snapshotId);

    /**
     * Code dependencies between types: relationships of members are rolled up to their declaring type;
     * relationships between a type and its own nested types, and to library types, are left out.
     */
    List<TypeDependency> typeDependencies(UUID snapshotId);

    /** Fields injected by Spring through {@code @Autowired}/{@code @Inject}/{@code @Resource} on the field itself. */
    List<FieldInjection> fieldInjections(UUID snapshotId);

    /**
     * @param lines        declared lines (end - start + 1), 0 when unknown
     * @param methods      methods declared directly in the type
     * @param outerTypeId  enclosing type for nested types, else null
     */
    record TypeFact(
            long id,
            String key,
            String kind,
            String name,
            String qualifiedName,
            Long packageId,
            String packageName,
            Long outerTypeId,
            String role,
            String layer,
            boolean test,
            boolean abstractType,
            String filePath,
            Integer startLine,
            int lines,
            int methods,
            int constructors,
            int fields) {
    }

    /** @param kinds relationship count per kind */
    record TypeDependency(long source, long target, int relationships, int occurrences, Map<String, Integer> kinds) {
    }

    /** @param fieldNames the injected fields of {@code typeId} that have {@code targetId}'s type */
    record FieldInjection(long typeId, long targetId, String fieldNames, String path, int line) {
    }
}
