package dev.codeatlas.insights.internal;

import dev.codeatlas.graph.api.ArchitectureService;
import dev.codeatlas.graph.api.ArchitectureViews.DependencyEvidence;
import dev.codeatlas.graph.api.GraphFacts.TypeDependency;
import dev.codeatlas.graph.api.GraphFacts.TypeFact;
import dev.codeatlas.insights.api.InsightsViews.IssueEvidence;
import dev.codeatlas.insights.api.InsightsViews.IssueNode;
import dev.codeatlas.insights.api.InsightsViews.IssueType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What detectors work from: production types, their dependencies and access to evidence. */
final class DetectionContext {

    final UUID snapshotId;
    final InsightsProperties properties;
    final ArchitectureService architecture;
    /** Production types by id (test code is not judged by architecture rules). */
    final Map<Long, TypeFact> types = new LinkedHashMap<>();
    /** Dependencies between production types. */
    final List<TypeDependency> dependencies = new ArrayList<>();
    final List<String> notes = new ArrayList<>();

    DetectionContext(UUID snapshotId, InsightsProperties properties, ArchitectureService architecture,
            List<TypeFact> allTypes, List<TypeDependency> allDependencies) {
        this.snapshotId = snapshotId;
        this.properties = properties;
        this.architecture = architecture;
        for (TypeFact t : allTypes) {
            if (!t.test()) {
                types.put(t.id(), t);
            }
        }
        for (TypeDependency d : allDependencies) {
            if (types.containsKey(d.source()) && types.containsKey(d.target())) {
                dependencies.add(d);
            }
        }
    }

    static IssueNode node(TypeFact t) {
        return new IssueNode(t.id(), t.key(), t.kind(), t.name());
    }

    static IssueEvidence declaration(TypeFact t) {
        return new IssueEvidence(t.filePath(), t.startLine() == null ? 1 : t.startLine(), t.name() + " is declared here", t.id());
    }

    /**
     * The most telling code relationships from everything in {@code from} to everything in {@code to}: what the
     * code does (calls, inheritance, injection, references) before imports, which only name a type.
     */
    List<IssueEvidence> evidenceBetween(long from, long to, int limit) {
        List<IssueEvidence> result = new ArrayList<>();
        List<DependencyEvidence> candidates = new ArrayList<>(
                architecture.dependencyEvidence(snapshotId, from, to, false, 0, limit * 4).items());
        candidates.sort(java.util.Comparator.comparingInt((DependencyEvidence e) -> KIND_RANK.getOrDefault(e.kind(), 9)));
        for (DependencyEvidence e : candidates.subList(0, Math.min(limit, candidates.size()))) {
            if (e.evidence().isEmpty() || e.from() == null || e.to() == null) {
                continue;
            }
            var site = e.evidence().getFirst();
            result.add(new IssueEvidence(site.path(), site.line(),
                    e.from().name() + " " + verb(e.kind()) + " " + e.to().name()
                            + (e.occurrences() > 1 ? " (" + e.occurrences() + "×)" : ""),
                    e.from().id()));
        }
        return result;
    }

    private static final Map<String, Integer> KIND_RANK = Map.of(
            "CALLS", 0, "EXTENDS", 1, "IMPLEMENTS", 1, "INJECTS", 2, "ASSOCIATES", 3, "REFERENCES", 4, "IMPORTS", 8);

    static String verb(String kind) {
        return switch (kind) {
            case "CALLS" -> "calls";
            case "REFERENCES" -> "references";
            case "IMPORTS" -> "imports";
            case "EXTENDS" -> "extends";
            case "IMPLEMENTS" -> "implements";
            case "INJECTS" -> "injects";
            case "ASSOCIATES" -> "is associated with";
            default -> kind.toLowerCase();
        };
    }

    /** Stable id: the same issue in a later snapshot of the same code gets the same id. */
    static String fingerprint(IssueType type, Collection<String> keys) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(type.name().getBytes(StandardCharsets.UTF_8));
            keys.stream().sorted().forEach(k -> {
                sha.update((byte) 0);
                sha.update(k.getBytes(StandardCharsets.UTF_8));
            });
            return HexFormat.of().formatHex(sha.digest(), 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
