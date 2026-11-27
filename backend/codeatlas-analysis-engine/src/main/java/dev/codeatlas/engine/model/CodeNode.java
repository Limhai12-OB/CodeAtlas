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
 * @param attributes extra facts as strings, sorted (signature, returnType, fieldType, typeParameters, test, ...)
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
        Map<String, String> attributes) {

    public CodeNode {
        modifiers = new TreeSet<>(modifiers);
        annotations = List.copyOf(annotations);
        attributes = new TreeMap<>(attributes);
    }
}
