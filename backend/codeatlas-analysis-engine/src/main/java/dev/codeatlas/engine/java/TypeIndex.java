package dev.codeatlas.engine.java;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import dev.codeatlas.engine.model.Diagnostic;
import dev.codeatlas.engine.model.NodeKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every named (top-level or member) type declared in the repository, by fully qualified name (nested
 * types use dots: {@code com.acme.Outer.Inner}). Local and anonymous classes are not indexed: they are
 * part of the member that declares them.
 */
final class TypeIndex {

    record TypeEntry(String fqn, String key, NodeKind kind, TypeDeclaration<?> declaration, ParsedUnit unit,
            String outerFqn) {
    }

    private final Map<String, TypeEntry> byFqn = new HashMap<>();
    private final Map<TypeDeclaration<?>, TypeEntry> byDeclaration = new IdentityHashMap<>();
    private final Map<String, Map<String, String>> nested = new HashMap<>();
    private final Map<String, Set<String>> packageTypes = new HashMap<>();
    private final Set<String> packages = new HashSet<>();
    final List<Diagnostic> diagnostics = new ArrayList<>();

    TypeIndex(List<ParsedUnit> units) {
        for (ParsedUnit unit : units) {
            packages.add(unit.packageName());
            for (TypeDeclaration<?> type : unit.cu().getTypes()) {
                register(type, unit, unit.packageName().isEmpty() ? "" : unit.packageName() + ".", null);
            }
        }
    }

    private void register(TypeDeclaration<?> type, ParsedUnit unit, String prefix, String outerFqn) {
        String fqn = prefix + type.getNameAsString();
        String key = Keys.type(fqn);
        if (byFqn.containsKey(fqn)) {
            TypeEntry existing = byFqn.get(fqn);
            diagnostics.add(new Diagnostic(Diagnostic.Category.DUPLICATE_TYPE, unit.path(),
                    type.getBegin().map(p -> p.line).orElse(0),
                    "Type " + fqn + " is also declared in " + existing.unit().path(), fqn));
            key = Keys.type(fqn) + "@" + (unit.modulePath().isEmpty() ? "." : unit.modulePath()) + ":" + unit.path();
        }
        TypeEntry entry = new TypeEntry(fqn, key, kindOf(type), type, unit, outerFqn);
        byFqn.putIfAbsent(fqn, entry);
        byDeclaration.put(type, entry);
        if (outerFqn == null) {
            packageTypes.computeIfAbsent(unit.packageName(), p -> new HashSet<>()).add(type.getNameAsString());
        } else {
            nested.computeIfAbsent(outerFqn, o -> new HashMap<>()).put(type.getNameAsString(), fqn);
        }
        for (Node member : type.getMembers()) {
            if (member instanceof TypeDeclaration<?> inner) {
                register(inner, unit, fqn + ".", fqn);
            }
        }
    }

    static NodeKind kindOf(TypeDeclaration<?> type) {
        return switch (type) {
            case ClassOrInterfaceDeclaration c -> c.isInterface() ? NodeKind.INTERFACE : NodeKind.CLASS;
            case EnumDeclaration e -> NodeKind.ENUM;
            case RecordDeclaration r -> NodeKind.RECORD;
            case AnnotationDeclaration a -> NodeKind.ANNOTATION;
            default -> NodeKind.CLASS;
        };
    }

    TypeEntry get(String fqn) {
        return byFqn.get(fqn);
    }

    TypeEntry of(TypeDeclaration<?> declaration) {
        return byDeclaration.get(declaration);
    }

    boolean contains(String fqn) {
        return byFqn.containsKey(fqn);
    }

    String nestedType(String outerFqn, String simpleName) {
        return nested.getOrDefault(outerFqn, Map.of()).get(simpleName);
    }

    boolean packageHasType(String pkg, String simpleName) {
        return packageTypes.getOrDefault(pkg, Set.of()).contains(simpleName);
    }

    boolean isRepositoryPackage(String pkg) {
        return packages.contains(pkg);
    }

    Iterable<TypeEntry> entries() {
        return byDeclaration.values();
    }
}
