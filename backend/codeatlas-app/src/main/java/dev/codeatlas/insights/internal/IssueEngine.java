package dev.codeatlas.insights.internal;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.codeatlas.graph.api.ArchitectureService;
import dev.codeatlas.graph.api.GraphFacts;
import dev.codeatlas.insights.api.InsightsViews.Issue;
import dev.codeatlas.insights.api.InsightsViews.IssueList;
import dev.codeatlas.insights.api.InsightsViews.IssueType;
import dev.codeatlas.insights.api.InsightsViews.RuleDescription;
import dev.codeatlas.insights.api.InsightsViews.Severity;
import dev.codeatlas.insights.api.InsightsViews.SeverityCount;
import dev.codeatlas.insights.api.InsightsViews.TypeCount;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Runs every {@link IssueDetector} over a snapshot (decision #48: on demand, cached; snapshots never change).
 * A detector that fails is reported in the notes instead of failing the whole list.
 */
@Service
class IssueEngine {

    private static final Logger log = LoggerFactory.getLogger(IssueEngine.class);

    static final Comparator<Issue> ORDER = Comparator.comparing(Issue::severity)
            .thenComparing(Issue::type)
            .thenComparing(Issue::title)
            .thenComparing(Issue::id);

    private final List<IssueDetector> detectors;
    private final GraphFacts facts;
    private final ArchitectureService architecture;
    private final InsightsProperties properties;
    private final Cache<UUID, IssueList> cache;

    IssueEngine(List<IssueDetector> detectors, GraphFacts facts, ArchitectureService architecture, InsightsProperties properties) {
        this.detectors = detectors;
        this.facts = facts;
        this.architecture = architecture;
        this.properties = properties;
        this.cache = Caffeine.newBuilder().maximumSize(properties.cacheSnapshots()).build();
    }

    IssueList issues(UUID snapshotId) {
        IssueList cached = cache.getIfPresent(snapshotId);
        if (cached != null) {
            return cached;
        }
        long start = System.nanoTime();
        var types = facts.types(snapshotId);
        DetectionContext ctx = new DetectionContext(snapshotId, properties, architecture, types, facts.typeDependencies(snapshotId));
        List<Issue> all = new ArrayList<>();
        List<RuleDescription> rules = new ArrayList<>();
        for (IssueDetector detector : detectors) {
            rules.addAll(detector.rules(properties));
            try {
                all.addAll(detector.detect(ctx));
            } catch (RuntimeException e) {
                log.warn("Issue detector {} failed on snapshot {}", detector.getClass().getSimpleName(), snapshotId, e);
                ctx.notes.add(detector.rules(properties).getFirst().name() + " could not be checked (internal error).");
            }
        }
        rules.sort(Comparator.comparing(RuleDescription::type));
        // Keep the most severe issues of each type when a rule fires very often.
        Map<IssueType, List<Issue>> byType = new EnumMap<>(IssueType.class);
        all.forEach(i -> byType.computeIfAbsent(i.type(), k -> new ArrayList<>()).add(i));
        List<Issue> kept = new ArrayList<>();
        byType.forEach((type, list) -> {
            list.sort(ORDER);
            if (list.size() > properties.maxIssuesPerType()) {
                ctx.notes.add(list.size() + " " + type.name().toLowerCase().replace('_', ' ') + " issues found; the "
                        + properties.maxIssuesPerType() + " most severe are listed.");
            }
            kept.addAll(list.subList(0, Math.min(list.size(), properties.maxIssuesPerType())));
        });
        kept.sort(ORDER);
        List<SeverityCount> bySeverity = Arrays.stream(Severity.values())
                .map(s -> new SeverityCount(s, (int) kept.stream().filter(i -> i.severity() == s).count())).toList();
        List<TypeCount> byTypeCount = Arrays.stream(IssueType.values())
                .map(t -> new TypeCount(t, (int) kept.stream().filter(i -> i.type() == t).count())).toList();
        IssueList result = new IssueList(List.copyOf(kept), bySeverity, byTypeCount, rules, List.copyOf(ctx.notes),
                (System.nanoTime() - start) / 1_000_000);
        if (!types.isEmpty()) { // a snapshot without a graph (not completed) must not be cached as clean
            cache.put(snapshotId, result);
        }
        log.info("Detected {} issues on snapshot {} in {} ms", kept.size(), snapshotId, result.elapsedMs());
        return result;
    }
}
