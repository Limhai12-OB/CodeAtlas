package dev.codeatlas.engine.model;

import java.util.List;

/**
 * A method or constructor parameter.
 *
 * @param type         type as written (generics included)
 * @param resolvedType erased fully qualified type when resolvable, otherwise the written name
 */
public record ParameterInfo(String name, String type, String resolvedType, boolean varArgs,
        List<AnnotationInfo> annotations) {

    public ParameterInfo {
        annotations = List.copyOf(annotations);
    }
}
