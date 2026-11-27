package dev.codeatlas.insights.api;

import dev.codeatlas.insights.api.InsightsViews.Issue;
import dev.codeatlas.insights.api.InsightsViews.IssueList;
import dev.codeatlas.insights.api.InsightsViews.Report;
import java.util.UUID;

/** Architecture issues and report of a completed snapshot. Callers must have authorised the snapshot. */
public interface InsightsService {

    IssueList issues(UUID snapshotId);

    Issue issue(UUID snapshotId, String issueId);

    /** @param ownerId the requesting user, for reading the snapshot's analysis summary */
    Report report(UUID ownerId, UUID snapshotId);

    String reportMarkdown(UUID ownerId, UUID snapshotId);
}
