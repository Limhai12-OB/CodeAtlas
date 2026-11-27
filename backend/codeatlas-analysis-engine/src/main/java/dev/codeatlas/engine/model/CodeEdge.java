package dev.codeatlas.engine.model;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A relationship. Repeated observations of the same (source, target, kind) are merged: {@code occurrences}
 * counts them, {@code evidence} keeps the first {@value #MAX_EVIDENCE} sites, {@code resolution} keeps the
 * strongest.
 *
 * @param attributes e.g. {@code methods} (names called on a type target), {@code ambiguous}
 */
public record CodeEdge(
        String sourceKey,
        String targetKey,
        EdgeKind kind,
        Resolution resolution,
        int occurrences,
        List<Evidence> evidence,
        Map<String, String> attributes) {

    public static final int MAX_EVIDENCE = 10;

    public CodeEdge {
        evidence = List.copyOf(evidence);
        attributes = new TreeMap<>(attributes);
    }
}
