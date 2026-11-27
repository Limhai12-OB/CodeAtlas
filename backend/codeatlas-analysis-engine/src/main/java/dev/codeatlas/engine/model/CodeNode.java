package dev.codeatlas.engine.model;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A node of the code graph.
 *
 * @param key        stable identity, independent of database ids (decision #9), e.g.
 *                   {@code type:com.acme.OrderService}, {@code method:com.acme.OrderService#place(com.acme.Cmd)}
 * @param parentKey  containment parent (module ▸ package ▸ type ▸ member), null for modules/externals roots
 * @param filePath   repository-relative file, null for modules, packages and externals
 * @param attributes extra facts as strings, sorted (signature, returnType, fieldType, typeParameters, test,
 *                   role, layer, constantValue, httpMethod, path, ...)
 * @param parameters method/constructor parameters (empty for other kinds)
 */
public record CodeNode(
        String key,
        NodeKind kind,
        String name,
        String qualifiedName,
        String parentKey,
        String filePath,
        SourceRange range,
        Set<String> modifiers,
        List<AnnotationInfo> annotations,
        Map<String, String> attributes,
        List<ParameterInfo> parameters) {

    public CodeNode {
        modifiers = new TreeSet<>(modifiers);
        annotations = List.copyOf(annotations);
        attributes = new TreeMap<>(attributes);
        parameters = List.copyOf(parameters);
    }

    /** Convenience for nodes without parameters. */
    public CodeNode(String key, NodeKind kind, String name, String qualifiedName, String parentKey, String filePath,
            SourceRange range, Set<String> modifiers, List<AnnotationInfo> annotations, Map<String, String> attributes) {
        this(key, kind, name, qualifiedName, parentKey, filePath, range, modifiers, annotations, attributes, List.of());
    }

    public CodeNode withAttributes(Map<String, String> extra) {
        Map<String, String> merged = new TreeMap<>(attributes);
        merged.putAll(extra);
        return new CodeNode(key, kind, name, qualifiedName, parentKey, filePath, range, modifiers, annotations, merged,
                parameters);
    }

    public String attribute(String name) {
        return attributes.get(name);
    }
}
