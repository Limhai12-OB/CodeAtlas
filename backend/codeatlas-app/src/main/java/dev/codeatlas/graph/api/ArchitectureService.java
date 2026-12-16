package dev.codeatlas.graph.api;

import dev.codeatlas.graph.api.ArchitectureViews.DependencyEvidencePage;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyLevel;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyView;
import dev.codeatlas.graph.api.ArchitectureViews.EndpointView;
import dev.codeatlas.graph.api.ArchitectureViews.FlowView;
import dev.codeatlas.graph.api.ArchitectureViews.RequestShape;
import java.util.List;
import java.util.UUID;

/** Architecture views of a snapshot. Callers must have authorised the snapshot via {@link SnapshotAccess}. */
public interface ArchitectureService {

    List<EndpointView> endpoints(UUID snapshotId);

    RequestShape request(UUID snapshotId, long endpointId);

    FlowView flow(UUID snapshotId, long endpointId, int maxSteps);

    /**
     * @param scopeId for {@link DependencyLevel#TYPE}: only types inside this module or package (required when the
     *                snapshot has more types than the unit limit)
     */
    DependencyView dependencies(UUID snapshotId, DependencyLevel level, Long scopeId, boolean includeTests);

    DependencyEvidencePage dependencyEvidence(UUID snapshotId, long sourceUnitId, long targetUnitId, boolean includeTests,
            int page, int size);
}
