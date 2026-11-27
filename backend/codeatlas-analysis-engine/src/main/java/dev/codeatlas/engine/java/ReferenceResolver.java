package dev.codeatlas.engine.java;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayCreationExpr;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.ClassExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.InstanceOfExpr;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.SuperExpr;
import com.github.javaparser.ast.expr.TextBlockLiteralExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import com.github.javaparser.ast.expr.TypeExpr;
import com.github.javaparser.ast.expr.TypePatternExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithStatements;
import com.github.javaparser.ast.stmt.CatchClause;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.stmt.ForEachStmt;
import com.github.javaparser.ast.stmt.ForStmt;
import com.github.javaparser.ast.stmt.TryStmt;
import com.github.javaparser.ast.type.ArrayType;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.ast.type.TypeParameter;
import com.github.javaparser.ast.type.WildcardType;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.types.ResolvedType;
import dev.codeatlas.engine.java.TypeNameResolver.Target;
import dev.codeatlas.engine.model.Diagnostic;
import dev.codeatlas.engine.model.EdgeKind;
import dev.codeatlas.engine.model.Evidence;
import dev.codeatlas.engine.model.Resolution;
import dev.codeatlas.engine.model.ResolutionStats;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Pass 2 ("Resolve"): turns the ASTs into evidence-backed relationships.
 *
 * <p>Type references use {@link TypeNameResolver}. Calls try JavaSymbolSolver first (exact, including
 * overloads, {@link Resolution#RESOLVED}); when it cannot resolve (library supertypes, missing classpath,
 * Lombok) a deterministic fallback infers the receiver type from declarations and matches the method by
 * name and arity ({@link Resolution#INFERRED}). Library targets become {@link Resolution#EXTERNAL} edges,
 * {@code java.*} targets are counted only, and anything else is reported as a diagnostic, never guessed.
 */
final class ReferenceResolver {

    static final int MAX_DIAGNOSTICS_PER_CATEGORY = 2000;

    /**
     * {@code LIBRARY}: the receiver type is unknown, but it comes from a library call chain (or an untyped
     * lambda parameter) and no repository member has this name and arity, so the callee is provably outside
     * the repository. Counted as external; no edge, because the library type itself is unknown.
     */
    private enum Kind { REPO_METHOD, REPO_TYPE, LOCAL, EXTERNAL, LIBRARY, JDK, UNRESOLVED }

    /** Result of resolving one call; {@code returns} is the static type of the call expression when known. */
    private record CallOutcome(Kind kind, String targetKey, Resolution resolution, String externalFqn,
            boolean ambiguous, Target returns, String subject, boolean libraryResult) {

        CallOutcome(Kind kind, String targetKey, Resolution resolution, String externalFqn, boolean ambiguous,
                Target returns, String subject) {
            this(kind, targetKey, resolution, externalFqn, ambiguous, returns, subject, false);
        }
    }

    private static final class Counter {
        long total;
        long resolved;
        long inferred;
        long external;
        long jdk;
        long unresolved;

        ResolutionStats toStats() {
            return new ResolutionStats(total, resolved, inferred, external, jdk, unresolved);
        }
    }

    private final TypeIndex index;
    private final TypeNameResolver names;
    private final MemberIndex members;
    private final GraphBuilder graph;
    private final Counter calls = new Counter();
    private final Counter typeRefs = new Counter();
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private final Map<Diagnostic.Category, Long> diagnosticCounts = new EnumMap<>(Diagnostic.Category.class);
    private final Map<MethodCallExpr, CallOutcome> callCache = new IdentityHashMap<>();
    private final Set<MethodCallExpr> inProgress = java.util.Collections.newSetFromMap(new IdentityHashMap<>());

    ReferenceResolver(TypeIndex index, TypeNameResolver names, MemberIndex members, GraphBuilder graph) {
        this.index = index;
        this.names = names;
        this.members = members;
        this.graph = graph;
    }

    ResolutionStats callStats() {
        return calls.toStats();
    }

    ResolutionStats typeStats() {
        return typeRefs.toStats();
    }

    List<Diagnostic> diagnostics() {
        return diagnostics;
    }

    Map<Diagnostic.Category, Long> diagnosticCounts() {
        return diagnosticCounts;
    }

    void diagnostic(Diagnostic d) {
        long count = diagnosticCounts.merge(d.category(), 1L, Long::sum);
        if (count <= MAX_DIAGNOSTICS_PER_CATEGORY) {
            diagnostics.add(d);
        }
    }

    // =================================================================== traversal

    void resolve(ParsedUnit unit) {
        CompilationUnit cu = unit.cu();
        List<String> topLevel = cu.getTypes().stream().map(index::of).filter(e -> e != null)
                .map(TypeIndex.TypeEntry::key).toList();
        for (ImportDeclaration imp : cu.getImports()) {
            if (imp.isAsterisk()) {
                continue;
            }
            String name = imp.getNameAsString();
            String typeName = imp.isStatic() && name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
            Target target = names.classify(typeName, false);
            Evidence ev = evidence(unit, imp, "import");
            for (String source : topLevel) {
                switch (target) {
                    case Target.Repo r -> graph.edge(source, r.entry().key(), EdgeKind.IMPORTS, Resolution.RESOLVED, ev, null, false);
                    case Target.External e -> graph.edge(source, graph.external(e.fqn()), EdgeKind.IMPORTS,
                            Resolution.EXTERNAL, ev, null, false);
                    default -> { }
                }
            }
        }
        for (TypeDeclaration<?> type : cu.getTypes()) {
            resolveType(type, unit);
        }
    }

    private void resolveType(TypeDeclaration<?> type, ParsedUnit unit) {
        TypeIndex.TypeEntry entry = index.of(type);
        if (entry == null) {
            return;
        }
        String self = entry.key();
        if (type instanceof ClassOrInterfaceDeclaration c) {
            c.getExtendedTypes().forEach(t -> supertype(self, t, EdgeKind.EXTENDS, "extends", unit));
            c.getImplementedTypes().forEach(t -> supertype(self, t, EdgeKind.IMPLEMENTS, "implements", unit));
            c.getTypeParameters().forEach(p -> walk(p, self, unit));
        } else if (type instanceof EnumDeclaration e) {
            e.getImplementedTypes().forEach(t -> supertype(self, t, EdgeKind.IMPLEMENTS, "implements", unit));
            for (EnumConstantDeclaration constant : e.getEntries()) {
                walkChildren(constant, keyOr(constant, self), unit);
            }
        } else if (type instanceof RecordDeclaration r) {
            r.getImplementedTypes().forEach(t -> supertype(self, t, EdgeKind.IMPLEMENTS, "implements", unit));
            r.getTypeParameters().forEach(p -> walk(p, self, unit));
            for (Parameter component : r.getParameters()) {
                walk(component, keyOr(component, self), unit);
            }
        }
        for (BodyDeclaration<?> member : type.getMembers()) {
            switch (member) {
                case TypeDeclaration<?> inner -> resolveType(inner, unit);
                case FieldDeclaration field -> {
                    for (VariableDeclarator variable : field.getVariables()) {
                        walk(variable, keyOr(variable, self), unit);
                    }
                }
                case CallableDeclaration<?> callable -> walkChildren(callable, keyOr(callable, self), unit);
                default -> walkChildren(member, self, unit); // initializers, compact constructors, annotation members
            }
        }
    }

    private String keyOr(Node declaration, String fallback) {
        String key = members.keyOf(declaration);
        return key != null ? key : fallback;
    }

    private void walkChildren(Node node, String source, ParsedUnit unit) {
        for (Node child : node.getChildNodes()) {
            walk(child, source, unit);
        }
    }

    /**
     * Visits {@code root} and everything below it, attributing relationships to {@code source}. Member
     * types are skipped (they are resolved on their own); local and anonymous classes belong to the
     * enclosing member.
     */
    private void walk(Node root, String source, ParsedUnit unit) {
        Deque<Node> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            Node node = stack.pop();
            if (node instanceof AnnotationExpr) {
                continue;
            }
            if (node instanceof TypeDeclaration<?> td && index.of(td) != null) {
                continue;
            }
            if (node instanceof ClassOrInterfaceType type) {
                boolean createdType = node.getParentNode().filter(p -> p instanceof ObjectCreationExpr o && o.getType() == node)
                        .isPresent();
                // `x::m` parses `x` as a type even when it is a variable; emitMethodReference decides.
                boolean methodReferenceScope = node.getParentNode()
                        .filter(p -> p instanceof TypeExpr && p.getParentNode().filter(g -> g instanceof MethodReferenceExpr)
                                .isPresent())
                        .isPresent();
                if (!createdType && !methodReferenceScope) {
                    typeReference(type, source, unit);
                }
                type.getTypeArguments().ifPresent(args -> args.forEach(stack::push));
                continue;
            }
            switch (node) {
                case MethodCallExpr call -> emitCall(call, source, unit);
                case ObjectCreationExpr creation -> emitCreation(creation, source, unit);
                case ExplicitConstructorInvocationStmt ctorCall -> emitConstructorCall(ctorCall, source, unit);
                case MethodReferenceExpr reference -> emitMethodReference(reference, source, unit);
                case FieldAccessExpr access -> staticAccess(access, source, unit);
                default -> { }
            }
            List<Node> children = node.getChildNodes();
            for (int i = children.size() - 1; i >= 0; i--) {
                stack.push(children.get(i));
            }
        }
    }

    // =================================================================== type references

    private void supertype(String self, ClassOrInterfaceType type, EdgeKind kind, String origin, ParsedUnit unit) {
        Target target = names.resolve(type, unit);
        count(typeRefs, target);
        Evidence ev = evidence(unit, type, origin);
        switch (target) {
            case Target.Repo r -> graph.edge(self, r.entry().key(), kind, Resolution.RESOLVED, ev, null, false);
            case Target.External e -> graph.edge(self, graph.external(e.fqn()), kind, Resolution.EXTERNAL, ev, null, false);
            case Target.Unresolved u -> unresolvedType(unit, type, u.name());
            default -> { }
        }
        type.getTypeArguments().ifPresent(args -> args.forEach(arg -> walk(arg, self, unit)));
    }

    private void typeReference(ClassOrInterfaceType type, String source, ParsedUnit unit) {
        Target target = names.resolve(type, unit);
        if (target instanceof Target.TypeVariable) {
            return;
        }
        count(typeRefs, target);
        Evidence ev = evidence(unit, type, origin(type));
        switch (target) {
            case Target.Repo r -> {
                if (!r.entry().key().equals(ownTypeKey(type))) {
                    graph.edge(source, r.entry().key(), EdgeKind.REFERENCES, Resolution.RESOLVED, ev, null, false);
                }
            }
            case Target.External e -> graph.edge(source, graph.external(e.fqn()), EdgeKind.REFERENCES,
                    e.inferred() ? Resolution.INFERRED : Resolution.EXTERNAL, ev, null, false);
            case Target.Unresolved u -> unresolvedType(unit, type, u.name());
            default -> { }
        }
    }

    /** {@code Constants.MAX}, {@code OrderStatus.NEW}: static member access through a type name. */
    private void staticAccess(FieldAccessExpr access, String source, ParsedUnit unit) {
        if (!(access.getScope() instanceof NameExpr scope) || isMethodCallScope(access)) {
            return;
        }
        String name = scope.getNameAsString();
        if (variableType(name, access, unit).isPresent() || !Character.isUpperCase(name.charAt(0))) {
            return;
        }
        Target target = names.resolve(name, access, unit);
        if (target instanceof Target.Unresolved || target instanceof Target.TypeVariable) {
            return;
        }
        count(typeRefs, target);
        Evidence ev = evidence(unit, access, "static-access");
        switch (target) {
            case Target.Repo r -> {
                if (!r.entry().key().equals(ownTypeKey(access))) {
                    graph.edge(source, r.entry().key(), EdgeKind.REFERENCES, Resolution.RESOLVED, ev, null, false);
                }
            }
            case Target.External e -> graph.edge(source, graph.external(e.fqn()), EdgeKind.REFERENCES,
                    Resolution.EXTERNAL, ev, null, false);
            default -> { }
        }
    }

    private static boolean isMethodCallScope(FieldAccessExpr access) {
        return access.getParentNode().filter(p -> p instanceof MethodCallExpr m && m.getScope().orElse(null) == access)
                .isPresent();
    }

    private static String origin(ClassOrInterfaceType type) {
        Node child = type;
        Node parent = type.getParentNode().orElse(null);
        while (parent instanceof ArrayType || parent instanceof WildcardType) {
            child = parent;
            parent = parent.getParentNode().orElse(null);
        }
        if (parent == null) {
            return "type-reference";
        }
        Node c = child;
        return switch (parent) {
            case Parameter p -> p.getParentNode().filter(n -> n instanceof CatchClause).isPresent() ? "catch" : "param-type";
            case MethodDeclaration m -> m.getThrownExceptions().stream().anyMatch(t -> t == c) ? "throws" : "return-type";
            case CallableDeclaration<?> callable -> "throws";
            case VariableDeclarator v -> v.findAncestor(FieldDeclaration.class).isPresent() ? "field-type" : "local-var-type";
            case VariableDeclarationExpr v -> "local-var-type";
            case CastExpr cast -> "cast";
            case InstanceOfExpr i -> "instanceof";
            case TypePatternExpr p -> "instanceof";
            case ClassExpr ce -> "class-literal";
            case ClassOrInterfaceType outer -> "generic-arg";
            case TypeParameter tp -> "type-bound";
            case TypeExpr te -> "method-reference";
            case ArrayCreationExpr ac -> "array-creation";
            case MethodCallExpr mc -> "generic-arg";
            case ObjectCreationExpr oc -> "generic-arg";
            default -> "type-reference";
        };
    }

    // =================================================================== calls

    private void emitCall(MethodCallExpr call, String source, ParsedUnit unit) {
        CallOutcome outcome = outcome(call, unit);
        emit(outcome, source, evidence(unit, call, "method-call"), call.getNameAsString(), unit, call);
    }

    private void emit(CallOutcome outcome, String source, Evidence ev, String method, ParsedUnit unit, Node at) {
        calls.total++;
        switch (outcome.kind()) {
            case REPO_METHOD -> {
                bump(calls, outcome.resolution());
                graph.edge(source, outcome.targetKey(), EdgeKind.CALLS, outcome.resolution(), ev, null, false);
            }
            case REPO_TYPE -> {
                bump(calls, outcome.resolution());
                graph.edge(source, outcome.targetKey(), EdgeKind.CALLS, outcome.resolution(), ev, method, outcome.ambiguous());
            }
            case LOCAL -> calls.resolved++;
            case EXTERNAL -> {
                calls.external++;
                graph.edge(source, graph.external(outcome.externalFqn()), EdgeKind.CALLS, Resolution.EXTERNAL, ev, method,
                        false);
            }
            case LIBRARY -> calls.external++;
            case JDK -> calls.jdk++;
            case UNRESOLVED -> {
                calls.unresolved++;
                diagnostic(new Diagnostic(Diagnostic.Category.UNRESOLVED_CALL, unit.path(), line(at),
                        "Could not resolve the target of " + outcome.subject(), outcome.subject()));
            }
        }
    }

    private CallOutcome outcome(MethodCallExpr call, ParsedUnit unit) {
        CallOutcome cached = callCache.get(call);
        if (cached != null) {
            return cached;
        }
        if (!inProgress.add(call)) {
            return unresolved(call); // defensive: cyclic inference
        }
        try {
            CallOutcome result = viaSymbolSolver(call).orElseGet(() -> viaInference(call, unit));
            callCache.put(call, result);
            return result;
        } finally {
            inProgress.remove(call);
        }
    }

    private Optional<CallOutcome> viaSymbolSolver(MethodCallExpr call) {
        try {
            ResolvedMethodDeclaration declaration = call.resolve();
            Target returns = targetOf(declaration.getReturnType());
            Optional<Node> ast = declaration.toAst();
            if (ast.isPresent()) {
                MemberIndex.MethodInfo method = members.method(ast.get());
                if (method != null) {
                    return Optional.of(new CallOutcome(Kind.REPO_METHOD, method.key(), Resolution.RESOLVED, null, false,
                            returns, null));
                }
                return Optional.of(new CallOutcome(Kind.LOCAL, null, Resolution.RESOLVED, null, false, returns, null));
            }
            String declaring = declaration.declaringType().getQualifiedName();
            TypeIndex.TypeEntry repoType = index.get(declaring);
            if (repoType != null) { // implicit members: record accessors, enum values()/valueOf()
                return Optional.of(new CallOutcome(Kind.REPO_TYPE, repoType.key(), Resolution.RESOLVED, null, false,
                        returns, null));
            }
            if (declaring.startsWith("java.")) {
                return Optional.of(new CallOutcome(Kind.JDK, null, Resolution.RESOLVED, null, false, returns, null));
            }
            return Optional.of(new CallOutcome(Kind.EXTERNAL, null, Resolution.EXTERNAL, declaring, false, returns, null));
        } catch (RuntimeException | StackOverflowError unresolvable) {
            return Optional.empty();
        }
    }

    private CallOutcome viaInference(MethodCallExpr call, ParsedUnit unit) {
        String name = call.getNameAsString();
        int arity = call.getArguments().size();
        Optional<Target> receiver = receiverType(call, unit);
        if (receiver.isEmpty()) {
            boolean libraryReceiver = call.getScope().isPresent()
                    ? fromLibraryChain(call.getScope().get(), unit)
                    : hasLibraryStaticWildcard(unit); // e.g. status() from `import static ...MockMvcResultMatchers.*`
            if (libraryReceiver && !repositoryDeclares(name, arity)) {
                return new CallOutcome(Kind.LIBRARY, null, Resolution.EXTERNAL, null, false, null, null);
            }
            return unresolved(call);
        }
        return switch (receiver.get()) {
            case Target.Repo r -> {
                List<MemberIndex.MethodInfo> found = findMethods(r.entry(), name, arity, false);
                if (found.size() == 1) {
                    MemberIndex.MethodInfo m = found.getFirst();
                    yield new CallOutcome(Kind.REPO_METHOD, m.key(), Resolution.INFERRED, null, false, returnTarget(m), null);
                }
                // Several overloads, an implicit member (record accessor, Lombok accessor), or a method
                // inherited from a library supertype.
                Target returns = found.isEmpty() && arity == 0 ? implicitAccessorType(r.entry(), name) : null;
                // No repository declaration and no implicit accessor: the method is inherited from a library
                // supertype (e.g. Spring Data's findById), so its result is a library type too.
                boolean inheritedFromLibrary = found.isEmpty() && returns == null && librarySupertype(r.entry()).isPresent();
                yield new CallOutcome(Kind.REPO_TYPE, r.entry().key(), Resolution.INFERRED, null, found.size() > 1,
                        returns, null, inheritedFromLibrary);
            }
            case Target.External e -> new CallOutcome(Kind.EXTERNAL, null, Resolution.EXTERNAL, e.fqn(), false, null, null);
            case Target.Jdk j -> new CallOutcome(Kind.JDK, null, Resolution.RESOLVED, null, false, null, null);
            default -> unresolved(call);
        };
    }

    private static final Set<String> LOMBOK_ACCESSORS = Set.of("Getter", "Data", "Value", "lombok.Getter",
            "lombok.Data", "lombok.Value");

    /**
     * Return type of a member that exists without a declaration: record component accessors
     * ({@code name()}) and Lombok getters ({@code getName()}/{@code isActive()} on {@code @Getter},
     * {@code @Data} or {@code @Value} types). Null when neither applies.
     */
    private Target implicitAccessorType(TypeIndex.TypeEntry type, String method) {
        if (type.declaration() instanceof RecordDeclaration) {
            MemberIndex.FieldInfo component = members.field(type.fqn(), method);
            if (component != null && component.type() != null) {
                return typeOf(component.type(), component.unit());
            }
        }
        boolean lombok = type.declaration().getAnnotations().stream()
                .anyMatch(a -> LOMBOK_ACCESSORS.contains(a.getNameAsString()));
        String property = method.startsWith("get") && method.length() > 3 ? method.substring(3)
                : method.startsWith("is") && method.length() > 2 ? method.substring(2) : null;
        if (lombok && property != null) {
            String field = Character.toLowerCase(property.charAt(0)) + property.substring(1);
            MemberIndex.FieldInfo info = members.field(type.fqn(), field);
            if (info != null && info.type() != null) {
                return typeOf(info.type(), info.unit());
            }
        }
        return null;
    }

    /** Receiver comes from a library/JDK call result or a variable whose type cannot be known. */
    private boolean fromLibraryChain(Expression scope, ParsedUnit unit) {
        return switch (scope) {
            case EnclosedExpr e -> fromLibraryChain(e.getInner(), unit);
            case MethodCallExpr m -> {
                CallOutcome outcome = outcome(m, unit);
                Kind kind = outcome.kind();
                yield kind == Kind.EXTERNAL || kind == Kind.JDK || kind == Kind.LIBRARY || outcome.libraryResult();
            }
            case NameExpr n -> variableType(n.getNameAsString(), n, unit).filter(t -> t instanceof Target.Unresolved)
                    .isPresent();
            default -> false;
        };
    }

    private boolean hasLibraryStaticWildcard(ParsedUnit unit) {
        return unit.staticWildcards().stream().anyMatch(type -> !index.contains(type));
    }

    private Set<String> repositoryMemberNames;

    /** Whether any repository type declares (explicitly or implicitly) a method {@code name} taking {@code arity} args. */
    private boolean repositoryDeclares(String name, int arity) {
        if (repositoryMemberNames == null) {
            repositoryMemberNames = new HashSet<>();
            for (TypeIndex.TypeEntry type : index.entries()) {
                for (MemberIndex.MethodInfo m : members.methods(type.fqn())) {
                    repositoryMemberNames.add(m.varargs() ? m.name() + "/*" : m.name() + "/" + m.parameterCount());
                }
                if (type.declaration() instanceof RecordDeclaration record) {
                    record.getParameters().forEach(p -> repositoryMemberNames.add(p.getNameAsString() + "/0"));
                }
                boolean lombok = type.declaration().getAnnotations().stream()
                        .anyMatch(a -> LOMBOK_ACCESSORS.contains(a.getNameAsString()));
                if (lombok) {
                    type.declaration().getFields().forEach(f -> f.getVariables().forEach(v -> {
                        String property = Character.toUpperCase(v.getNameAsString().charAt(0)) + v.getNameAsString().substring(1);
                        repositoryMemberNames.add("get" + property + "/0");
                        repositoryMemberNames.add("is" + property + "/0");
                    }));
                }
            }
        }
        return repositoryMemberNames.contains(name + "/" + arity) || repositoryMemberNames.contains(name + "/*");
    }

    private static CallOutcome unresolved(MethodCallExpr call) {
        String scope = call.getScope().map(Node::toString).orElse("");
        if (scope.length() > 60) {
            scope = scope.substring(0, 57) + "...";
        }
        String subject = (scope.isEmpty() ? "" : scope + ".") + call.getNameAsString() + "()";
        return new CallOutcome(Kind.UNRESOLVED, null, null, null, false, null, subject);
    }

    /** Static type of a call's receiver, when it can be established without guessing. */
    private Optional<Target> receiverType(MethodCallExpr call, ParsedUnit unit) {
        Optional<Expression> scope = call.getScope();
        if (scope.isPresent()) {
            return expressionType(scope.get(), unit).filter(t -> !(t instanceof Target.Unresolved));
        }
        String name = call.getNameAsString();
        int arity = call.getArguments().size();
        List<TypeIndex.TypeEntry> enclosing = names.enclosingTypes(call);
        for (TypeIndex.TypeEntry type : enclosing) {
            if (!findMethods(type, name, arity, false).isEmpty()) {
                return Optional.of(new Target.Repo(type));
            }
        }
        String staticType = unit.staticSingle().get(name);
        if (staticType != null) {
            return Optional.of(names.classify(staticType, false));
        }
        for (String type : unit.staticWildcards()) {
            TypeIndex.TypeEntry entry = index.get(type);
            if (entry != null && !findMethods(entry, name, arity, false).isEmpty()) {
                return Optional.of(new Target.Repo(entry));
            }
        }
        // Not declared in the repository hierarchy: inherited from a library supertype, if there is one.
        for (TypeIndex.TypeEntry type : enclosing) {
            Optional<Target> library = librarySupertype(type);
            if (library.isPresent()) {
                return library;
            }
        }
        return Optional.empty();
    }

    private Optional<Target> librarySupertype(TypeIndex.TypeEntry type) {
        Deque<TypeIndex.TypeEntry> queue = new ArrayDeque<>(List.of(type));
        Set<String> seen = new HashSet<>();
        while (!queue.isEmpty()) {
            TypeIndex.TypeEntry current = queue.poll();
            if (!seen.add(current.fqn())) {
                continue;
            }
            for (ClassOrInterfaceType sup : TypeNameResolver.supertypes(current.declaration())) {
                switch (names.resolve(sup, current.unit())) {
                    case Target.Repo r -> queue.add(r.entry());
                    case Target.External e -> {
                        return Optional.of(e);
                    }
                    default -> { }
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Methods named {@code name} accepting {@code arity} arguments, from the nearest level of the
     * repository type hierarchy that declares any (so overrides shadow inherited declarations).
     */
    private List<MemberIndex.MethodInfo> findMethods(TypeIndex.TypeEntry type, String name, int arity, boolean anyArity) {
        List<TypeIndex.TypeEntry> level = List.of(type);
        Set<String> seen = new HashSet<>();
        for (int depth = 0; depth < 16 && !level.isEmpty(); depth++) {
            List<MemberIndex.MethodInfo> matches = new ArrayList<>();
            List<TypeIndex.TypeEntry> next = new ArrayList<>();
            for (TypeIndex.TypeEntry t : level) {
                if (!seen.add(t.fqn())) {
                    continue;
                }
                for (MemberIndex.MethodInfo m : members.methods(t.fqn())) {
                    if (!m.constructor() && m.name().equals(name) && (anyArity || m.accepts(arity))) {
                        matches.add(m);
                    }
                }
                for (ClassOrInterfaceType sup : TypeNameResolver.supertypes(t.declaration())) {
                    if (names.resolve(sup, t.unit()) instanceof Target.Repo r) {
                        next.add(r.entry());
                    }
                }
            }
            if (!matches.isEmpty()) {
                return matches;
            }
            level = next;
        }
        return List.of();
    }

    private Target returnTarget(MemberIndex.MethodInfo method) {
        if (method.returnType() instanceof ClassOrInterfaceType cit) {
            Target t = names.resolve(cit, method.unit());
            return t instanceof Target.TypeVariable ? null : t;
        }
        return null;
    }

    private Target targetOf(ResolvedType type) {
        try {
            if (type.isReferenceType()) {
                return names.classify(type.asReferenceType().getQualifiedName(), false);
            }
        } catch (RuntimeException ignored) {
            // unknown return type: chains stop here
        }
        return null;
    }

    // =================================================================== receiver inference

    private Optional<Target> expressionType(Expression expression, ParsedUnit unit) {
        return switch (expression) {
            case ThisExpr t -> t.getTypeName()
                    .map(n -> Optional.of(names.resolve(n.asString(), t, unit)))
                    .orElseGet(() -> innermost(t).map(Target.Repo::new));
            case SuperExpr s -> innermost(s).flatMap(this::superclass);
            case NameExpr n -> {
                Optional<Target> variable = variableType(n.getNameAsString(), n, unit);
                if (variable.isPresent()) {
                    yield variable;
                }
                Target type = names.resolve(n.getNameAsString(), n, unit);
                yield type instanceof Target.Unresolved ? Optional.empty() : Optional.of(type);
            }
            case FieldAccessExpr f -> fieldAccessType(f, unit);
            case MethodCallExpr m -> Optional.ofNullable(outcome(m, unit).returns());
            case ObjectCreationExpr o -> Optional.of(names.resolve(o.getType(), unit));
            case EnclosedExpr e -> expressionType(e.getInner(), unit);
            case CastExpr c -> c.getType() instanceof ClassOrInterfaceType cit
                    ? Optional.of(names.resolve(cit, unit)) : Optional.empty();
            case StringLiteralExpr s -> Optional.of(new Target.Jdk("java.lang.String"));
            case TextBlockLiteralExpr s -> Optional.of(new Target.Jdk("java.lang.String"));
            case ClassExpr c -> Optional.of(new Target.Jdk("java.lang.Class"));
            default -> Optional.empty();
        };
    }

    private Optional<Target> fieldAccessType(FieldAccessExpr access, ParsedUnit unit) {
        String field = access.getNameAsString();
        if (access.getScope() instanceof ThisExpr thisExpr) {
            for (TypeIndex.TypeEntry type : names.enclosingTypes(thisExpr)) {
                Optional<Target> t = fieldType(type, field);
                if (t.isPresent()) {
                    return t;
                }
            }
            return Optional.empty();
        }
        // Qualified type name (Outer.Inner, java.util.Map.Entry) whose first segment is not a variable.
        String written = access.toString();
        String first = written.substring(0, written.indexOf('.'));
        if (variableType(first, access, unit).isEmpty()) {
            Target type = names.resolve(written, access, unit);
            if (!(type instanceof Target.Unresolved)) {
                return Optional.of(type);
            }
        }
        Optional<Target> scope = expressionType(access.getScope(), unit);
        if (scope.isPresent() && scope.get() instanceof Target.Repo r) {
            return fieldType(r.entry(), field);
        }
        return Optional.empty();
    }

    private Optional<Target> fieldType(TypeIndex.TypeEntry type, String name) {
        Deque<TypeIndex.TypeEntry> queue = new ArrayDeque<>(List.of(type));
        Set<String> seen = new HashSet<>();
        while (!queue.isEmpty()) {
            TypeIndex.TypeEntry current = queue.poll();
            if (!seen.add(current.fqn())) {
                continue;
            }
            MemberIndex.FieldInfo f = members.field(current.fqn(), name);
            if (f != null) {
                if (f.type() == null) { // enum constant: its type is the enum
                    return Optional.of(new Target.Repo(current));
                }
                return Optional.of(typeOf(f.type(), f.unit()));
            }
            for (ClassOrInterfaceType sup : TypeNameResolver.supertypes(current.declaration())) {
                if (names.resolve(sup, current.unit()) instanceof Target.Repo r) {
                    queue.add(r.entry());
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Declared type of the variable {@code name} visible at {@code from}: locals, parameters, lambda and
     * catch parameters, pattern variables, then fields of enclosing types. An empty result means "not a
     * variable"; a variable of unknown type yields {@link Target.Unresolved} (so it is never mistaken for
     * a type name).
     */
    private Optional<Target> variableType(String name, Node from, ParsedUnit unit) {
        Optional<Node> current = from.getParentNode();
        while (current.isPresent()) {
            Node node = current.get();
            Optional<Target> found = switch (node) {
                case NodeWithStatements<?> block -> declaredIn(block.getStatements(), name, unit);
                case ForEachStmt f -> declaredIn(f.getVariable(), name, unit);
                case ForStmt f -> f.getInitialization().stream()
                        .filter(e -> e instanceof VariableDeclarationExpr)
                        .map(e -> declaredIn((VariableDeclarationExpr) e, name, unit))
                        .flatMap(Optional::stream).findFirst();
                case TryStmt t -> t.getResources().stream()
                        .filter(e -> e instanceof VariableDeclarationExpr)
                        .map(e -> declaredIn((VariableDeclarationExpr) e, name, unit))
                        .flatMap(Optional::stream).findFirst();
                case CatchClause c -> c.getParameter().getNameAsString().equals(name)
                        ? Optional.of(typeOf(c.getParameter().getType(), unit)) : Optional.empty();
                case LambdaExpr l -> l.getParameters().stream()
                        .filter(p -> p.getNameAsString().equals(name)).findFirst()
                        .map(p -> p.getType().isUnknownType() ? new Target.Unresolved(name) : typeOf(p.getType(), unit));
                case CallableDeclaration<?> c -> {
                    Optional<Target> param = c.getParameters().stream()
                            .filter(p -> p.getNameAsString().equals(name)).findFirst()
                            .map(p -> typeOf(p.getType(), unit));
                    yield param.isPresent() ? param : c.findAll(TypePatternExpr.class).stream()
                            .filter(p -> p.getNameAsString().equals(name)).findFirst()
                            .map(p -> typeOf(p.getType(), unit));
                }
                case TypeDeclaration<?> td -> {
                    TypeIndex.TypeEntry entry = index.of(td);
                    yield entry == null ? Optional.empty() : fieldType(entry, name);
                }
                default -> Optional.empty();
            };
            if (found.isPresent()) {
                return found;
            }
            current = node.getParentNode();
        }
        return Optional.empty();
    }

    private Optional<Target> declaredIn(List<? extends Node> statements, String name, ParsedUnit unit) {
        for (Node statement : statements) {
            if (statement instanceof com.github.javaparser.ast.stmt.ExpressionStmt es
                    && es.getExpression() instanceof VariableDeclarationExpr v) {
                Optional<Target> t = declaredIn(v, name, unit);
                if (t.isPresent()) {
                    return t;
                }
            }
        }
        return Optional.empty();
    }

    private Optional<Target> declaredIn(VariableDeclarationExpr declaration, String name, ParsedUnit unit) {
        for (VariableDeclarator v : declaration.getVariables()) {
            if (v.getNameAsString().equals(name)) {
                if (v.getType().isVarType()) {
                    return Optional.of(v.getInitializer()
                            .flatMap(init -> expressionType(init, unit))
                            .orElse(new Target.Unresolved(name)));
                }
                return Optional.of(typeOf(v.getType(), unit));
            }
        }
        return Optional.empty();
    }

    private Target typeOf(Type type, ParsedUnit unit) {
        if (type instanceof ClassOrInterfaceType cit) {
            Target t = names.resolve(cit, unit);
            return t instanceof Target.TypeVariable ? new Target.Unresolved(cit.getNameAsString()) : t;
        }
        if (type instanceof ArrayType) {
            return new Target.Jdk("java.lang.Object"); // arrays: only Object methods / length
        }
        return new Target.Unresolved(type.asString()); // primitives have no methods
    }

    private Optional<TypeIndex.TypeEntry> innermost(Node node) {
        List<TypeIndex.TypeEntry> enclosing = names.enclosingTypes(node);
        return enclosing.isEmpty() ? Optional.empty() : Optional.of(enclosing.getFirst());
    }

    private Optional<Target> superclass(TypeIndex.TypeEntry type) {
        if (type.declaration() instanceof ClassOrInterfaceDeclaration c && !c.getExtendedTypes().isEmpty()) {
            return Optional.of(names.resolve(c.getExtendedTypes().getFirst().orElseThrow(), type.unit()));
        }
        return Optional.of(new Target.Jdk("java.lang.Object"));
    }

    // =================================================================== constructors and method references

    private void emitCreation(ObjectCreationExpr creation, String source, ParsedUnit unit) {
        Evidence ev = evidence(unit, creation, "object-creation");
        Target type = names.resolve(creation.getType(), unit);
        CallOutcome outcome = switch (type) {
            case Target.Repo r -> constructorOutcome(r.entry(), creation.getArguments().size(), () -> creation.resolve().toAst());
            case Target.External e -> new CallOutcome(Kind.EXTERNAL, null, Resolution.EXTERNAL, e.fqn(), false, null, null);
            case Target.Jdk j -> new CallOutcome(Kind.JDK, null, Resolution.RESOLVED, null, false, null, null);
            default -> new CallOutcome(Kind.UNRESOLVED, null, null, null, false, null,
                    "new " + creation.getType().getNameWithScope() + "()");
        };
        emit(outcome, source, ev, "<init>", unit, creation);
    }

    private void emitConstructorCall(ExplicitConstructorInvocationStmt call, String source, ParsedUnit unit) {
        Evidence ev = evidence(unit, call, "constructor-call");
        Optional<TypeIndex.TypeEntry> self = innermost(call);
        if (self.isEmpty()) {
            return;
        }
        Target target = call.isThis() ? new Target.Repo(self.get()) : superclass(self.get()).orElseThrow();
        CallOutcome outcome = switch (target) {
            case Target.Repo r -> constructorOutcome(r.entry(), call.getArguments().size(), () -> call.resolve().toAst());
            case Target.External e -> new CallOutcome(Kind.EXTERNAL, null, Resolution.EXTERNAL, e.fqn(), false, null, null);
            default -> new CallOutcome(Kind.JDK, null, Resolution.RESOLVED, null, false, null, null);
        };
        emit(outcome, source, ev, "<init>", unit, call);
    }

    private CallOutcome constructorOutcome(TypeIndex.TypeEntry type, int arity,
            java.util.function.Supplier<Optional<? extends Node>> solve) {
        try {
            Optional<? extends Node> ast = solve.get();
            if (ast.isPresent() && members.method(ast.get()) != null) {
                return new CallOutcome(Kind.REPO_METHOD, members.method(ast.get()).key(), Resolution.RESOLVED, null,
                        false, new Target.Repo(type), null);
            }
        } catch (RuntimeException | StackOverflowError fallThrough) {
            // inferred below
        }
        List<MemberIndex.MethodInfo> ctors = members.methods(type.fqn()).stream().filter(MemberIndex.MethodInfo::constructor)
                .toList();
        if (ctors.isEmpty()) { // implicit default/canonical constructor
            return new CallOutcome(Kind.REPO_TYPE, type.key(), Resolution.RESOLVED, null, false, new Target.Repo(type), null);
        }
        List<MemberIndex.MethodInfo> matching = ctors.stream().filter(c -> c.accepts(arity)).toList();
        if (matching.size() == 1) {
            return new CallOutcome(Kind.REPO_METHOD, matching.getFirst().key(), Resolution.INFERRED, null, false,
                    new Target.Repo(type), null);
        }
        return new CallOutcome(Kind.REPO_TYPE, type.key(), Resolution.INFERRED, null, matching.size() > 1,
                new Target.Repo(type), null);
    }

    private void emitMethodReference(MethodReferenceExpr reference, String source, ParsedUnit unit) {
        Evidence ev = evidence(unit, reference, "method-reference");
        String name = reference.getIdentifier();
        Optional<Target> scope;
        if (reference.getScope() instanceof TypeExpr typeExpr && typeExpr.getType() instanceof ClassOrInterfaceType cit) {
            Optional<Target> variable = cit.getScope().isEmpty()
                    ? variableType(cit.getNameAsString(), reference, unit) : Optional.empty();
            if (variable.isPresent()) {
                scope = variable;
            } else {
                typeReference(cit, source, unit);
                scope = Optional.of(names.resolve(cit, unit));
            }
        } else {
            scope = expressionType(reference.getScope(), unit);
        }
        CallOutcome outcome;
        if (scope.isEmpty() || scope.get() instanceof Target.Unresolved || scope.get() instanceof Target.TypeVariable) {
            outcome = new CallOutcome(Kind.UNRESOLVED, null, null, null, false, null, reference.toString());
        } else {
            outcome = switch (scope.get()) {
                case Target.Repo r -> {
                    if (name.equals("new")) {
                        yield new CallOutcome(Kind.REPO_TYPE, r.entry().key(), Resolution.INFERRED, null, false, null, null);
                    }
                    List<MemberIndex.MethodInfo> found = findMethods(r.entry(), name, 0, true);
                    yield found.size() == 1
                            ? new CallOutcome(Kind.REPO_METHOD, found.getFirst().key(), Resolution.INFERRED, null, false, null, null)
                            : new CallOutcome(Kind.REPO_TYPE, r.entry().key(), Resolution.INFERRED, null, found.size() > 1,
                                    null, null);
                }
                case Target.External e -> new CallOutcome(Kind.EXTERNAL, null, Resolution.EXTERNAL, e.fqn(), false, null, null);
                default -> new CallOutcome(Kind.JDK, null, Resolution.RESOLVED, null, false, null, null);
            };
        }
        emit(outcome, source, ev, name, unit, reference);
    }

    // =================================================================== helpers

    private String ownTypeKey(Node node) {
        return innermost(node).map(TypeIndex.TypeEntry::key).orElse(null);
    }

    private void unresolvedType(ParsedUnit unit, Node at, String name) {
        diagnostic(new Diagnostic(Diagnostic.Category.UNRESOLVED_TYPE, unit.path(), line(at),
                "Could not resolve type " + name, name));
    }

    private static void count(Counter counter, Target target) {
        counter.total++;
        switch (target) {
            case Target.Repo r -> counter.resolved++;
            case Target.External e -> {
                if (e.inferred()) {
                    counter.inferred++;
                } else {
                    counter.external++;
                }
            }
            case Target.Jdk j -> counter.jdk++;
            case Target.Unresolved u -> counter.unresolved++;
            case Target.TypeVariable v -> counter.total--;
        }
    }

    private static void bump(Counter counter, Resolution resolution) {
        if (resolution == Resolution.RESOLVED) {
            counter.resolved++;
        } else {
            counter.inferred++;
        }
    }

    private static Evidence evidence(ParsedUnit unit, Node node, String origin) {
        return new Evidence(unit.path(), line(node), origin);
    }

    private static int line(Node node) {
        return node.getBegin().map(p -> p.line).orElse(0);
    }
}
