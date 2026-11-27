package dev.codeatlas.engine.model;

import java.util.Map;
import java.util.TreeMap;

/**
 * An annotation as written. {@code qualifiedName} is resolved via imports when possible (else the
 * simple name); attribute values are source text (e.g. {@code "/api/orders"}, {@code RequestMethod.GET}).
 */
public record AnnotationInfo(String name, String qualifiedName, Map<String, String> attributes) {

    public AnnotationInfo {
        attributes = new TreeMap<>(attributes);
    }
}
