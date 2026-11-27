package dev.codeatlas.insights.web;

import dev.codeatlas.graph.api.SnapshotAccess;
import dev.codeatlas.identity.api.AuthenticatedUser;
import dev.codeatlas.insights.api.InsightsService;
import dev.codeatlas.insights.api.InsightsViews.Issue;
import dev.codeatlas.insights.api.InsightsViews.IssueList;
import dev.codeatlas.insights.api.InsightsViews.Report;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Architecture issues and the architecture report of a snapshot. Every request is ownership-checked first. */
@RestController
@RequestMapping("/api/v1/snapshots/{snapshotId}")
class InsightsController {

    private final SnapshotAccess access;
    private final InsightsService insights;

    InsightsController(SnapshotAccess access, InsightsService insights) {
        this.access = access;
        this.insights = insights;
    }

    /** Rule-based issues with evidence, most severe first, plus the rules and thresholds used. */
    @GetMapping("/issues")
    IssueList issues(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId) {
        access.requireReadable(user.id(), snapshotId);
        return insights.issues(snapshotId);
    }

    @GetMapping("/issues/{issueId}")
    Issue issue(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId, @PathVariable String issueId) {
        access.requireReadable(user.id(), snapshotId);
        return insights.issue(snapshotId, issueId);
    }

    /** Deterministic architecture report (the same snapshot always gives the same report). */
    @GetMapping("/report")
    Report report(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId) {
        access.requireReadable(user.id(), snapshotId);
        return insights.report(user.id(), snapshotId);
    }

    /** The report as a Markdown file download. */
    @GetMapping(value = "/report/markdown", produces = "text/markdown")
    ResponseEntity<String> reportMarkdown(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId) {
        access.requireReadable(user.id(), snapshotId);
        String markdown = insights.reportMarkdown(user.id(), snapshotId);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "markdown", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("codeatlas-report-" + snapshotId.toString().substring(0, 8) + ".md").build().toString())
                .body(markdown);
    }
}
