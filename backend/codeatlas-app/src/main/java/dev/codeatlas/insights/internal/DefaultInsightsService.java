package dev.codeatlas.insights.internal;

import dev.codeatlas.insights.api.InsightsService;
import dev.codeatlas.insights.api.InsightsViews.Issue;
import dev.codeatlas.insights.api.InsightsViews.IssueList;
import dev.codeatlas.insights.api.InsightsViews.Report;
import dev.codeatlas.shared.error.ApiException;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class DefaultInsightsService implements InsightsService {

    private final IssueEngine engine;
    private final ReportBuilder reports;

    DefaultInsightsService(IssueEngine engine, ReportBuilder reports) {
        this.engine = engine;
        this.reports = reports;
    }

    @Override
    public IssueList issues(UUID snapshotId) {
        return engine.issues(snapshotId);
    }

    @Override
    public Issue issue(UUID snapshotId, String issueId) {
        return engine.issues(snapshotId).items().stream().filter(i -> i.id().equals(issueId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Issue"));
    }

    @Override
    public Report report(UUID ownerId, UUID snapshotId) {
        return reports.build(ownerId, snapshotId, engine.issues(snapshotId));
    }

    @Override
    public String reportMarkdown(UUID ownerId, UUID snapshotId) {
        return MarkdownReport.render(report(ownerId, snapshotId));
    }
}
