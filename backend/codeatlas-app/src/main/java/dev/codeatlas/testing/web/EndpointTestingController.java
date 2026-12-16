package dev.codeatlas.testing.web;

import dev.codeatlas.identity.api.AuthenticatedUser;
import dev.codeatlas.testing.api.EndpointTestingService;
import dev.codeatlas.testing.api.TestingViews.StartTestRun;
import dev.codeatlas.testing.api.TestingViews.TestRunDetail;
import dev.codeatlas.testing.api.TestingViews.TestRunView;
import dev.codeatlas.testing.api.TestingViews.TestTargets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Endpoint tests: smoke requests from a snapshot's endpoints to a base URL the operator allows. */
@RestController
class EndpointTestingController {

    private final EndpointTestingService testing;

    EndpointTestingController(EndpointTestingService testing) {
        this.testing = testing;
    }

    /** Base URLs tests may target; {@code enabled} is false when the operator has configured none. */
    @GetMapping("/api/v1/testing/targets")
    TestTargets targets() {
        return testing.targets();
    }

    /** Test runs of the snapshot, newest first (at most 20). */
    @GetMapping("/api/v1/snapshots/{snapshotId}/test-runs")
    List<TestRunView> runs(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId) {
        return testing.list(user.id(), snapshotId);
    }

    /**
     * Starts testing every endpoint of the snapshot against {@code target}. Reads only, unless {@code includeWrites}.
     * The optional auth header is used for this run only and never stored.
     */
    @PostMapping("/api/v1/snapshots/{snapshotId}/test-runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    TestRunView start(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @RequestBody(required = false) StartTestRun request) {
        return testing.start(user.id(), snapshotId, request);
    }

    /** A run with its results. Poll while {@code run.status} is RUNNING. */
    @GetMapping("/api/v1/snapshots/{snapshotId}/test-runs/{runId}")
    TestRunDetail run(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId, @PathVariable UUID runId) {
        return testing.get(user.id(), snapshotId, runId);
    }

    /** Stops sending further requests; requests already in flight finish. */
    @PostMapping("/api/v1/snapshots/{snapshotId}/test-runs/{runId}/cancel")
    TestRunView cancel(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId, @PathVariable UUID runId) {
        return testing.cancel(user.id(), snapshotId, runId);
    }
}
