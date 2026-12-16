package dev.codeatlas.graph.web;

import dev.codeatlas.graph.api.ArchitectureService;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyEvidencePage;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyLevel;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyView;
import dev.codeatlas.graph.api.ArchitectureViews.EndpointView;
import dev.codeatlas.graph.api.ArchitectureViews.FlowView;
import dev.codeatlas.graph.api.ArchitectureViews.RequestShape;
import dev.codeatlas.graph.api.SnapshotAccess;
import dev.codeatlas.identity.api.AuthenticatedUser;
import dev.codeatlas.shared.error.ApiException;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** HTTP endpoints, request flows and dependency structure of a snapshot. Every request is ownership-checked first. */
@RestController
@RequestMapping("/api/v1/snapshots/{snapshotId}")
class ArchitectureController {

    private static final int MAX_FLOW_STEPS = 12;
    private static final int MAX_PAGE_SIZE = 200;

    private final SnapshotAccess access;
    private final ArchitectureService architecture;

    ArchitectureController(SnapshotAccess access, ArchitectureService architecture) {
        this.access = access;
        this.architecture = architecture;
    }

    /** HTTP endpoints declared by Spring controllers, sorted by path. */
    @GetMapping("/endpoints")
    List<EndpointView> endpoints(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId) {
        access.requireReadable(user.id(), snapshotId);
        return architecture.endpoints(snapshotId);
    }

    /** What a request to the endpoint carries: path, query, header, cookie and multipart parameters and the body. */
    @GetMapping("/endpoints/{endpointId}/request")
    RequestShape request(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @PathVariable long endpointId) {
        access.requireReadable(user.id(), snapshotId);
        return architecture.request(snapshotId, endpointId);
    }

    /** Types a request to the endpoint reaches, following calls from its handler for up to {@code steps} hops. */
    @GetMapping("/endpoints/{endpointId}/flow")
    FlowView flow(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @PathVariable long endpointId, @RequestParam(defaultValue = "6") int steps) {
        access.requireReadable(user.id(), snapshotId);
        if (steps < 1 || steps > MAX_FLOW_STEPS) {
            throw ApiException.badRequest("invalid-steps", "steps must be between 1 and " + MAX_FLOW_STEPS);
        }
        return architecture.flow(snapshotId, endpointId, steps);
    }

    /** Dependency structure at module, package or type level, with coupling metrics and cycles. */
    @GetMapping("/dependencies")
    DependencyView dependencies(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @RequestParam(defaultValue = "PACKAGE") DependencyLevel level, @RequestParam(required = false) Long scope,
            @RequestParam(defaultValue = "false") boolean includeTests) {
        access.requireReadable(user.id(), snapshotId);
        return architecture.dependencies(snapshotId, level, scope, includeTests);
    }

    /** The code relationships behind one dependency cell (from everything in {@code source} to everything in {@code target}). */
    @GetMapping("/dependencies/evidence")
    DependencyEvidencePage dependencyEvidence(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @RequestParam long source, @RequestParam long target,
            @RequestParam(defaultValue = "false") boolean includeTests,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        access.requireReadable(user.id(), snapshotId);
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.badRequest("invalid-page", "page must be ≥ 0 and size between 1 and " + MAX_PAGE_SIZE);
        }
        return architecture.dependencyEvidence(snapshotId, source, target, includeTests, page, size);
    }
}
