package dev.codeatlas.insights.internal;

import dev.codeatlas.insights.api.InsightsViews.Issue;
import dev.codeatlas.insights.api.InsightsViews.RuleDescription;
import java.util.List;

/** One architecture rule (docs/01-architecture.md: {@code IssueDetector} SPI). Deterministic: same graph, same issues. */
interface IssueDetector {

    List<RuleDescription> rules(InsightsProperties properties);

    List<Issue> detect(DetectionContext context);
}
