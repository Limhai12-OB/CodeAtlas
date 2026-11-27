package dev.codeatlas.engine.java;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.TypeParameter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Resolves type names as written in source to repository types, platform types or library types, using
 * Java's scoping rules in order: type parameters, enclosing and inherited member types, single-type
 * imports, the current package, on-demand imports and {@code java.lang}. Deterministic and independent
 * of the symbol solver.
 */
final class TypeNameResolver {

    /** Outcome of resolving a type name. */
    sealed interface Target {
        /** Declared in this repository. */
        record Repo(TypeIndex.TypeEntry entry) implements Target {
        }

        /** A library type. {@code inferred} when chosen from a single on-demand import rather than exactly. */
        record External(String fqn, boolean inferred) implements Target {
        }

        /** A Java platform type ({@code java.*}). */
        record Jdk(String fqn) implements Target {
        }

        /** A type variable such as {@code T}: not a reference to a concrete type. */
        record TypeVariable(String name) implements Target {
        }

        record Unresolved(String name) implements Target {
        }
    }

    private final TypeIndex index;

    TypeNameResolver(TypeIndex index) {
        this.index = index;
    }

    Target resolve(ClassOrInterfaceType type, ParsedUnit unit) {
        return resolve(type.getNameWithScope(), type, unit);
    }

    /** {@code name} as written, possibly qualified ({@code Map.Entry}, {@code java.util.List}). */
    Target resolve(String name, Node context, ParsedUnit unit) {
        String[] parts = name.split("\\.");
        if (parts.length == 1 && typeVariablesInScope(context).contains(name)) {
            return new Target.TypeVariable(name);
        }
        Optional<Target> head = resolveSimple(parts[0], context, unit);
        if (head.isPresent()) {
            return parts.length == 1 ? head.get() : descend(head.get(), parts, name);
        }
        return resolveQualified(name);
    }

    private Target descend(Target head, String[] parts, String written) {
        if (head instanceof Target.Repo repo) {
            String fqn = repo.entry().fqn();
            for (int i = 1; i < parts.length; i++) {
                String inner = index.nestedType(fqn, parts[i]);
                if (inner == null) {
                    return new Target.Unresolved(written);
                }
                fqn = inner;
            }
            return new Target.Repo(index.get(fqn));
        }
        String rest = String.join(".", java.util.Arrays.copyOfRange(parts, 1, parts.length));
        return switch (head) {
            case Target.Jdk jdk -> new Target.Jdk(jdk.fqn() + "." + rest);
            case Target.External ext -> new Target.External(ext.fqn() + "." + rest, ext.inferred());
            default -> new Target.Unresolved(written);
        };
    }

    /** A name whose first segment is not a type in scope: treat it as package-qualified. */
    private Target resolveQualified(String name) {
        if (index.contains(name)) {
            return new Target.Repo(index.get(name));
        }
        // Longest repository-type prefix followed by nested names (com.acme.Outer.Inner).
        String[] parts = name.split("\\.");
        for (int i = parts.length - 1; i > 0; i--) {
            String prefix = String.join(".", java.util.Arrays.copyOfRange(parts, 0, i));
            if (index.contains(prefix)) {
                return descend(new Target.Repo(index.get(prefix)), prefixParts(prefix, parts, i), name);
            }
        }
        if (parts.length > 1 && Character.isLowerCase(parts[0].charAt(0))) {
            return name.startsWith("java.") ? new Target.Jdk(name) : new Target.External(name, false);
        }
        return new Target.Unresolved(name);
    }

    /** Rebuilds parts as [prefix, nested1, nested2...] so {@link #descend} can walk the nested names. */
    private static String[] prefixParts(String prefix, String[] parts, int i) {
        String[] result = new String[parts.length - i + 1];
        result[0] = prefix;
        System.arraycopy(parts, i, result, 1, parts.length - i);
        return result;
    }

    Optional<Target> resolveSimple(String simple, Node context, ParsedUnit unit) {
        // 1. Enclosing types, their member types, and member types inherited from repository supertypes.
        for (TypeIndex.TypeEntry enclosing : enclosingTypes(context)) {
            if (enclosing.declaration().getNameAsString().equals(simple)) {
                return Optional.of(new Target.Repo(enclosing));
            }
            Optional<TypeIndex.TypeEntry> member = memberType(enclosing, simple);
            if (member.isPresent()) {
                return Optional.of(new Target.Repo(member.get()));
            }
        }
        // 2. Single-type imports.
        String imported = unit.singleImports().get(simple);
        if (imported != null) {
            return Optional.of(classify(imported, false));
        }
        // 3. Same package.
        if (index.packageHasType(unit.packageName(), simple)) {
            return Optional.of(new Target.Repo(index.get(qualify(unit.packageName(), simple))));
        }
        // 4. On-demand imports that name repository types (packages or outer types).
        for (String wildcard : unit.wildcards()) {
            String candidate = wildcard + "." + simple;
            if (index.contains(candidate)) {
                return Optional.of(new Target.Repo(index.get(candidate)));
            }
        }
        // 5. java.lang and platform on-demand imports, checked against the running JDK.
        if (JdkTypes.isJavaLang(simple)) {
            return Optional.of(new Target.Jdk("java.lang." + simple));
        }
        for (String wildcard : unit.wildcards()) {
            if (wildcard.startsWith("java.") && JdkTypes.exists(wildcard + "." + simple)) {
                return Optional.of(new Target.Jdk(wildcard + "." + simple));
            }
        }
        // 6. A single library on-demand import is the only possible origin: inferred.
        List<String> libraryWildcards = unit.wildcards().stream()
                .filter(w -> !w.startsWith("java.") && !index.isRepositoryPackage(w) && !index.contains(w))
                .toList();
        if (libraryWildcards.size() == 1) {
            return Optional.of(new Target.External(libraryWildcards.getFirst() + "." + simple, true));
        }
        return Optional.empty();
    }

    Target classify(String fqn, boolean inferred) {
        if (index.contains(fqn)) {
            return new Target.Repo(index.get(fqn));
        }
        if (fqn.startsWith("java.")) {
            return new Target.Jdk(fqn);
        }
        return new Target.External(fqn, inferred);
    }

    /** Member type named {@code simple} declared in {@code type} or inherited from its repository supertypes. */
    private Optional<TypeIndex.TypeEntry> memberType(TypeIndex.TypeEntry type, String simple) {
        Deque<TypeIndex.TypeEntry> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(type);
        while (!queue.isEmpty() && seen.size() < 32) {
            TypeIndex.TypeEntry current = queue.poll();
            if (!seen.add(current.fqn())) {
                continue;
            }
            String nested = index.nestedType(current.fqn(), simple);
            if (nested != null) {
                return Optional.of(index.get(nested));
            }
            for (ClassOrInterfaceType sup : supertypes(current.declaration())) {
                // Resolve the supertype in its own unit, without member-type lookup (avoids cycles).
                String supName = sup.getNameWithScope();
                String imported = current.unit().singleImports().get(supName);
                String fqn = imported != null ? imported
                        : index.packageHasType(current.unit().packageName(), supName)
                                ? qualify(current.unit().packageName(), supName) : supName;
                TypeIndex.TypeEntry entry = index.get(fqn);
                if (entry != null) {
                    queue.add(entry);
                }
            }
        }
        return Optional.empty();
    }

    static List<ClassOrInterfaceType> supertypes(TypeDeclaration<?> type) {
        if (type instanceof ClassOrInterfaceDeclaration c) {
            var all = new java.util.ArrayList<>(c.getExtendedTypes());
            all.addAll(c.getImplementedTypes());
            return all;
        }
        if (type instanceof com.github.javaparser.ast.body.EnumDeclaration e) {
            return e.getImplementedTypes();
        }
        if (type instanceof RecordDeclaration r) {
            return r.getImplementedTypes();
        }
        return List.of();
    }

    /** Repository types enclosing {@code node}, innermost first. */
    List<TypeIndex.TypeEntry> enclosingTypes(Node node) {
        java.util.ArrayList<TypeIndex.TypeEntry> result = new java.util.ArrayList<>();
        Optional<Node> current = Optional.of(node);
        while (current.isPresent()) {
            if (current.get() instanceof TypeDeclaration<?> td) {
                TypeIndex.TypeEntry entry = index.of(td);
                if (entry != null) {
                    result.add(entry);
                }
            }
            current = current.get().getParentNode();
        }
        return result;
    }

    private static Set<String> typeVariablesInScope(Node node) {
        Set<String> names = new HashSet<>();
        Optional<Node> current = Optional.of(node);
        while (current.isPresent()) {
            Node n = current.get();
            List<TypeParameter> params = switch (n) {
                case CallableDeclaration<?> c -> c.getTypeParameters();
                case ClassOrInterfaceDeclaration c -> c.getTypeParameters();
                case RecordDeclaration r -> r.getTypeParameters();
                default -> List.of();
            };
            params.forEach(p -> names.add(p.getNameAsString()));
            current = n.getParentNode();
        }
        return names;
    }

    private static String qualify(String pkg, String simple) {
        return pkg.isEmpty() ? simple : pkg + "." + simple;
    }
}
