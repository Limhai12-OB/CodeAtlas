package dev.codeatlas.engine.java;

import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import com.github.javaparser.ast.nodeTypes.NodeWithJavadoc;
import com.github.javaparser.ast.nodeTypes.NodeWithModifiers;
import com.github.javaparser.ast.type.ArrayType;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import dev.codeatlas.engine.inventory.ProjectInventory;
import dev.codeatlas.engine.model.AnnotationInfo;
import dev.codeatlas.engine.model.CodeNode;
import dev.codeatlas.engine.model.NodeKind;
import dev.codeatlas.engine.model.ParameterInfo;
import dev.codeatlas.engine.model.SourceRange;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Pass 1 (docs/02-analysis-engine.md, "Declare"): creates module, package, type and member nodes with
 * stable keys and fills the {@link MemberIndex}.
 */
final class Declarer {

    private static final int MAX_ATTRIBUTE = 200;

    private final TypeIndex index;
    private final TypeNameResolver names;
    private final MemberIndex members;
    private final GraphBuilder graph;

    Declarer(TypeIndex index, TypeNameResolver names, MemberIndex members, GraphBuilder graph) {
        this.index = index;
        this.names = names;
        this.members = members;
        this.graph = graph;
    }

    void declareModules(Path root, List<ProjectInventory.ModuleInfo> modules, Set<String> usedModulePaths) {
        Set<String> declared = new HashSet<>();
        for (ProjectInventory.ModuleInfo m : modules) {
            declared.add(m.path());
            graph.addNode(new CodeNode(Keys.module(m.path()), NodeKind.MODULE, m.name(), m.name(),
                    m.parentPath() == null ? null : Keys.module(m.parentPath()), m.buildFile(), null, Set.of(), List.of(),
                    Map.of("buildSystem", m.buildSystem().name(), "path", m.path())));
        }
        // Sources outside any build module (or a repository without build files) get a synthetic root module.
        if (usedModulePaths.contains("") && !declared.contains("")) {
            String name = root.getFileName() == null ? "root" : root.getFileName().toString();
            graph.addNode(new CodeNode(Keys.module(""), NodeKind.MODULE, name, name, null, null, null, Set.of(), List.of(),
                    Map.of("buildSystem", "NONE", "path", "", "synthetic", "true")));
        }
    }

    void declare(ParsedUnit unit) {
        if (unit.cu().getTypes().stream().noneMatch(t -> index.of(t) != null)) {
            return; // e.g. package-info.java, or a partial AST recovered from a syntax error
        }
        String packageKey = Keys.pkg(unit.packageName(), unit.modulePath());
        if (!graph.hasNode(packageKey)) {
            graph.addNode(new CodeNode(packageKey, NodeKind.PACKAGE,
                    unit.packageName().isEmpty() ? "(default package)" : unit.packageName(), unit.packageName(),
                    Keys.module(unit.modulePath()), null, null, Set.of(), List.of(), Map.of()));
        }
        for (TypeDeclaration<?> type : unit.cu().getTypes()) {
            declareType(type, unit, packageKey);
        }
    }

    private void declareType(TypeDeclaration<?> type, ParsedUnit unit, String parentKey) {
        TypeIndex.TypeEntry entry = index.of(type);
        if (entry == null) {
            return;
        }
        Map<String, String> attributes = new TreeMap<>();
        attributes.put("test", String.valueOf(unit.test()));
        javadoc(type).ifPresent(j -> attributes.put("javadoc", j));
        if (type instanceof ClassOrInterfaceDeclaration c && !c.getTypeParameters().isEmpty()) {
            attributes.put("typeParameters", c.getTypeParameters().toString());
        }
        if (entry.outerFqn() != null) {
            attributes.put("nested", "true");
        }
        graph.addNode(new CodeNode(entry.key(), entry.kind(), type.getNameAsString(), entry.fqn(), parentKey, unit.path(),
                range(type), modifiers(type), annotations(type, unit), attributes));
        members.addDeclaration(type, entry.key());

        Set<String> usedKeys = new HashSet<>();
        if (type instanceof RecordDeclaration record) {
            for (Parameter component : record.getParameters()) {
                declareField(entry, unit, component, component.getNameAsString(), component.getType(),
                        Map.of("recordComponent", "true"));
            }
        }
        if (type instanceof EnumDeclaration enumDecl) {
            for (EnumConstantDeclaration constant : enumDecl.getEntries()) {
                declareField(entry, unit, constant, constant.getNameAsString(), null, Map.of("enumConstant", "true"));
            }
        }
        for (BodyDeclaration<?> member : type.getMembers()) {
            switch (member) {
                case TypeDeclaration<?> inner -> declareType(inner, unit, entry.key());
                case FieldDeclaration field -> {
                    for (VariableDeclarator variable : field.getVariables()) {
                        declareField(entry, unit, variable, variable.getNameAsString(), variable.getType(), Map.of());
                    }
                }
                case MethodDeclaration method -> declareCallable(entry, unit, method, usedKeys);
                case ConstructorDeclaration ctor -> declareCallable(entry, unit, ctor, usedKeys);
                default -> { }
            }
        }
    }

    private void declareField(TypeIndex.TypeEntry owner, ParsedUnit unit, Node declaration, String name, Type type,
            Map<String, String> extra) {
        String key = Keys.field(owner.fqn(), name);
        Map<String, String> attributes = new TreeMap<>(extra);
        if (type != null) {
            attributes.put("fieldType", truncate(type.asString()));
        }
        constantValue(declaration, type).ifPresent(v -> attributes.put("constantValue", v));
        Node modifierSource = declaration instanceof VariableDeclarator v ? v.getParentNode().orElse(v) : declaration;
        graph.addNode(new CodeNode(key, NodeKind.FIELD, name, owner.fqn() + "." + name, owner.key(), unit.path(),
                range(declaration), modifiers(modifierSource), annotations(modifierSource, unit), attributes));
        members.addField(declaration, new MemberIndex.FieldInfo(owner.fqn(), name, key, type, unit, declaration));
    }

    private void declareCallable(TypeIndex.TypeEntry owner, ParsedUnit unit, CallableDeclaration<?> callable,
            Set<String> usedKeys) {
        List<String> params = callable.getParameters().stream()
                .map(p -> erasure(p.getType(), p, unit) + (p.isVarArgs() ? "[]" : "")).toList();
        boolean ctor = callable instanceof ConstructorDeclaration;
        String key = ctor ? Keys.constructor(owner.fqn(), params) : Keys.method(owner.fqn(), callable.getNameAsString(), params);
        String unique = key;
        for (int i = 2; !usedKeys.add(unique); i++) {
            unique = key + "~" + i; // invalid-but-parsed duplicate signatures
        }
        Map<String, String> attributes = new TreeMap<>();
        String paramText = callable.getParameters().stream()
                .map(p -> p.getType().asString() + (p.isVarArgs() ? "..." : "") + " " + p.getNameAsString())
                .collect(Collectors.joining(", "));
        Type returnType = callable instanceof MethodDeclaration m ? m.getType() : null;
        attributes.put("signature", truncate(callable.getNameAsString() + "(" + paramText + ")"
                + (returnType == null ? "" : ": " + returnType.asString())));
        if (returnType != null) {
            attributes.put("returnType", truncate(returnType.asString()));
        }
        javadoc(callable).ifPresent(j -> attributes.put("javadoc", j));
        boolean varargs = !callable.getParameters().isEmpty() && callable.getParameters().getLast().orElseThrow().isVarArgs();
        String name = ctor ? owner.declaration().getNameAsString() : callable.getNameAsString();
        List<ParameterInfo> parameters = callable.getParameters().stream()
                .map(p -> new ParameterInfo(p.getNameAsString(), truncate(p.getType().asString()),
                        erasure(p.getType(), p, unit), p.isVarArgs(), annotations(p, unit)))
                .toList();
        graph.addNode(new CodeNode(unique, ctor ? NodeKind.CONSTRUCTOR : NodeKind.METHOD, name,
                owner.fqn() + "#" + callable.getSignature().asString(), owner.key(), unit.path(), range(callable),
                modifiers(callable), annotations(callable, unit), attributes, parameters));
        members.addMethod(callable, new MemberIndex.MethodInfo(owner.fqn(), callable.getNameAsString(),
                callable.getParameters().size(), varargs, unique, returnType, unit, ctor));
    }

    /** Erased type for keys: resolved FQN when known, type-variable or written name otherwise. */
    String erasure(Type type, Node context, ParsedUnit unit) {
        return switch (type) {
            case ArrayType array -> erasure(array.getComponentType(), context, unit) + "[]";
            case ClassOrInterfaceType cit -> switch (names.resolve(cit, unit)) {
                case TypeNameResolver.Target.Repo r -> r.entry().fqn();
                case TypeNameResolver.Target.Jdk j -> j.fqn();
                case TypeNameResolver.Target.External e -> e.fqn();
                case TypeNameResolver.Target.TypeVariable v -> v.name();
                case TypeNameResolver.Target.Unresolved u -> u.name();
            };
            default -> type.asString();
        };
    }

    private List<AnnotationInfo> annotations(Node node, ParsedUnit unit) {
        if (!(node instanceof NodeWithAnnotations<?> annotated)) {
            return List.of();
        }
        List<AnnotationInfo> result = new ArrayList<>();
        for (AnnotationExpr a : annotated.getAnnotations()) {
            String written = a.getNameAsString();
            String qualified = switch (names.resolve(written, a, unit)) {
                case TypeNameResolver.Target.Repo r -> r.entry().fqn();
                case TypeNameResolver.Target.Jdk j -> j.fqn();
                case TypeNameResolver.Target.External e -> e.fqn();
                default -> written;
            };
            Map<String, String> values = new LinkedHashMap<>();
            if (a instanceof SingleMemberAnnotationExpr single) {
                values.put("value", truncate(single.getMemberValue().toString()));
            } else if (a instanceof NormalAnnotationExpr normal) {
                normal.getPairs().forEach(p -> values.put(p.getNameAsString(), truncate(p.getValue().toString())));
            }
            result.add(new AnnotationInfo(written.substring(written.lastIndexOf('.') + 1), qualified, values));
        }
        return result;
    }

    private static Set<String> modifiers(Node node) {
        if (node instanceof NodeWithModifiers<?> withModifiers) {
            return withModifiers.getModifiers().stream().map(m -> m.getKeyword().asString()).collect(Collectors.toSet());
        }
        return Set.of();
    }

    private static java.util.Optional<String> javadoc(Node node) {
        if (node instanceof NodeWithJavadoc<?> withJavadoc) {
            return withJavadoc.getJavadoc()
                    .map(j -> j.getDescription().toText().strip().replaceAll("\\s+", " "))
                    .filter(s -> !s.isEmpty())
                    .map(Declarer::firstSentence);
        }
        return java.util.Optional.empty();
    }

    private static String firstSentence(String text) {
        int end = text.indexOf(". ");
        String sentence = end > 0 ? text.substring(0, end + 1) : text;
        return truncate(sentence);
    }

    /**
     * Value of a {@code static final String} field initialised with a literal or a concatenation of literals
     * (used to evaluate request-mapping paths such as {@code @GetMapping(PATH)}).
     */
    private static java.util.Optional<String> constantValue(Node declaration, Type type) {
        if (!(declaration instanceof VariableDeclarator v) || type == null || !type.asString().equals("String")) {
            return java.util.Optional.empty();
        }
        boolean constant = v.getParentNode()
                .filter(p -> isModifier(p, Modifier.Keyword.STATIC) && isModifier(p, Modifier.Keyword.FINAL)).isPresent()
                || v.findAncestor(com.github.javaparser.ast.body.ClassOrInterfaceDeclaration.class)
                        .filter(c -> c.isInterface()).isPresent(); // interface fields are implicitly static final
        if (!constant || v.getInitializer().isEmpty()) {
            return java.util.Optional.empty();
        }
        return literalString(v.getInitializer().get());
    }

    static java.util.Optional<String> literalString(com.github.javaparser.ast.expr.Expression e) {
        if (e instanceof com.github.javaparser.ast.expr.StringLiteralExpr s) {
            return java.util.Optional.of(s.asString());
        }
        if (e instanceof com.github.javaparser.ast.expr.BinaryExpr b
                && b.getOperator() == com.github.javaparser.ast.expr.BinaryExpr.Operator.PLUS) {
            var left = literalString(b.getLeft());
            var right = literalString(b.getRight());
            if (left.isPresent() && right.isPresent()) {
                return java.util.Optional.of(left.get() + right.get());
            }
        }
        if (e instanceof com.github.javaparser.ast.expr.EnclosedExpr enclosed) {
            return literalString(enclosed.getInner());
        }
        return java.util.Optional.empty();
    }

    static SourceRange range(Node node) {
        return node.getRange()
                .map(r -> new SourceRange(r.begin.line, r.begin.column, r.end.line, r.end.column))
                .orElse(null);
    }

    private static String truncate(String s) {
        return s.length() > MAX_ATTRIBUTE ? s.substring(0, MAX_ATTRIBUTE - 3) + "..." : s;
    }

    static boolean isModifier(Node node, Modifier.Keyword keyword) {
        return node instanceof NodeWithModifiers<?> m && m.hasModifier(keyword);
    }
}
