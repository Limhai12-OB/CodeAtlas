package dev.codeatlas.testing.api;

import dev.codeatlas.testing.api.TestingViews.StartTestRun;
import dev.codeatlas.testing.api.TestingViews.TestRunDetail;
import dev.codeatlas.testing.api.TestingViews.TestRunView;
import dev.codeatlas.testing.api.TestingViews.TestTargets;
import java.util.List;
import java.util.UUID;

/** Endpoint tests of an analysed snapshot. Every method checks that the caller owns the snapshot (404 otherwise). */
public interface EndpointTestingService {

    TestTargets targets();

    /** Starts a run in the background; refused while another run of the same project is in progress. */
    TestRunView start(UUID ownerId, UUID snapshotId, StartTestRun request);

    /** Runs of the snapshot, newest first. */
    List<TestRunView> list(UUID ownerId, UUID snapshotId);

    TestRunDetail get(UUID ownerId, UUID snapshotId, UUID runId);

    TestRunView cancel(UUID ownerId, UUID snapshotId, UUID runId);
}
