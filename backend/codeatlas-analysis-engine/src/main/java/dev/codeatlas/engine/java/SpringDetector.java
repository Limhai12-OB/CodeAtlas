package dev.codeatlas.engine.java;

import com.github.javaparser.ParseProblemException;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import dev.codeatlas.engine.model.AnnotationInfo;
import dev.codeatlas.engine.model.CodeEdge;
import dev.codeatlas.engine.model.CodeNode;
import dev.codeatlas.engine.model.Diagnostic;
import dev.codeatlas.engine.model.EdgeKind;
import dev.codeatlas.engine.model.Evidence;
import dev.codeatlas.engine.model.NodeKind;
import dev.codeatlas.engine.model.Resolution;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Spring framework detection (docs/02-analysis-engine.md §4), run after resolution on the evidence-backed
 * graph: roles and layers, dependency injection, HTTP endpoints, JPA tables and associations.
 *
 * <p>Only what is declared is modelled. Conditional beans, profiles, AOP and runtime registration are not
 * evaluated; request-mapping paths are evaluated only when they are compile-time constants, otherwise a
 * {@link Diagnostic.Category#DYNAMIC_PATH} diagnostic is reported.
 */
final class SpringDetector {

    static final String STAGE = "FRAMEWORKS";

    private static final String WEB = "org.springframework.web.bind.annotation.";

    /** Annotation → role. Unresolved annotations (no package) fall back to {@link #SIMPLE_STEREOTYPES}. */
    private static final Map<String, String> STEREOTYPES = Map.ofEntries(
            Map.entry(WEB + "RestController", "CONTROLLER"),
            Map.entry("org.springframework.stereotype.Controller", "CONTROLLER"),
            Map.entry(WEB + "RestControllerAdvice", "CONTROLLER_ADVICE"),
            Map.entry(WEB + "ControllerAdvice", "CONTROLLER_ADVICE"),
            Map.entry("org.springframework.stereotype.Service", "SERVICE"),
            Map.entry("org.springframework.stereotype.Repository", "REPOSITORY"),
            Map.entry("org.springframework.stereotype.Component", "COMPONENT"),
            Map.entry("org.springframework.context.annotation.Configuration", "CONFIGURATION"),
            Map.entry("org.springframework.boot.SpringBootConfiguration", "CONFIGURATION"),
            Map.entry("org.springframework.boot.autoconfigure.SpringBootApplication", "APPLICATION"),
            Map.entry("jakarta.persistence.Entity", "ENTITY"),
            Map.entry("javax.persistence.Entity", "ENTITY"),
            Map.entry("jakarta.persistence.Embeddable", "EMBEDDABLE"),
            Map.entry("javax.persistence.Embeddable", "EMBEDDABLE"),
            Map.entry("jakarta.persistence.MappedSuperclass", "MAPPED_SUPERCLASS"),
            Map.entry("javax.persistence.MappedSuperclass", "MAPPED_SUPERCLASS"));

    private static final Map<String, String> SIMPLE_STEREOTYPES = Map.ofEntries(
            Map.entry("RestController", "CONTROLLER"), Map.entry("Controller", "CONTROLLER"),
            Map.entry("RestControllerAdvice", "CONTROLLER_ADVICE"), Map.entry("ControllerAdvice", "CONTROLLER_ADVICE"),
            Map.entry("Service", "SERVICE"), Map.entry("Repository", "REPOSITORY"), Map.entry("Component", "COMPONENT"),
            Map.entry("Configuration", "CONFIGURATION"), Map.entry("SpringBootApplication", "APPLICATION"),
            Map.entry("Entity", "ENTITY"), Map.entry("Embeddable", "EMBEDDABLE"),
            Map.entry("MappedSuperclass", "MAPPED_SUPERCLASS"));

    /** When a type carries several stereotypes, the most specific wins. */
    private static final List<String> ROLE_PRIORITY = List.of("CONTROLLER", "CONTROLLER_ADVICE", "SERVICE", "REPOSITORY",
            "ENTITY", "EMBEDDABLE", "MAPPED_SUPERCLASS", "APPLICATION", "CONFIGURATION", "COMPONENT");

    static final Map<String, String> LAYERS = Map.of(
            "CONTROLLER", "web", "CONTROLLER_ADVICE", "web", "SERVICE", "service", "REPOSITORY", "persistence",
            "ENTITY", "domain", "EMBEDDABLE", "domain", "MAPPED_SUPERCLASS", "domain",
            "CONFIGURATION", "config", "APPLICATION", "config", "COMPONENT", "component");

    private static final Set<String> BEAN_ROLES = Set.of("CONTROLLER", "CONTROLLER_ADVICE", "SERVICE", "REPOSITORY",
            "COMPONENT", "CONFIGURATION", "APPLICATION");

    private static final Map<String, String> MAPPINGS = Map.of(
            "GetMapping", "GET", "PostMapping", "POST", "PutMapping", "PUT", "DeleteMapping", "DELETE",
            "PatchMapping", "PATCH", "RequestMapping", "");

    private static final Set<String> INJECT = Set.of("Autowired", "Inject", "Resource");
    private static final Set<String> ASSOCIATIONS = Set.of("OneToOne", "OneToMany", "ManyToOne", "ManyToMany");

    private final GraphBuilder graph;
    private final Consumer<Diagnostic> diagnostics;
    private final Map<String, CodeNode> nodes = new HashMap<>();
    private final Map<String, List<CodeNode>> children = new HashMap<>();
    private final Map<String, List<CodeEdge>> outgoing = new HashMap<>();
    private final Map<String, List<String>> typesBySimpleName = new HashMap<>();

    SpringDetector(GraphBuilder graph, Consumer<Diagnostic> diagnostics) {
        this.graph = graph;
        this.diagnostics = diagnostics;
    }

    void detect() {
        for (CodeNode n : graph.nodes()) {
            nodes.put(n.key(), n);
            if (n.parentKey() != null) {
                children.computeIfAbsent(n.parentKey(), k -> new ArrayList<>()).add(n);
            }
            if (n.kind().isType()) {
                typesBySimpleName.computeIfAbsent(n.name(), k -> new ArrayList<>()).add(n.key());
            }
        }
        for (CodeEdge e : graph.edges()) {
            outgoing.computeIfAbsent(e.sourceKey(), k -> new ArrayList<>()).add(e);
        }
        assignRoles();
        for (String key : sortedTypeKeys()) {
            CodeNode type = nodes.get(key);
            String role = type.attribute("role");
            if (role == null) {
                continue;
            }
            if (BEAN_ROLES.contains(role) && type.kind() != NodeKind.INTERFACE) {
                detectInjection(type);
            }
            if (role.equals("CONTROLLER")) {
                detectEndpoints(type);
            }
            if (role.equals("ENTITY")) {
                detectTable(type);
            }
            if (role.equals("ENTITY") || role.equals("MAPPED_SUPERCLASS") || role.equals("EMBEDDABLE")) {
                detectAssociations(type);
            }
        }
    }

    /** Type keys in sorted order, so results (e.g. which handler is the duplicate) never depend on hashing. */
    private List<String> sortedTypeKeys() {
        return nodes.values().stream().filter(n -> n.kind().isType()).map(CodeNode::key).sorted().toList();
    }

    // =================================================================== roles

    private void assignRoles() {
        // Custom stereotypes: annotation types that are themselves annotated with a stereotype.
        Map<String, String> custom = new HashMap<>();
        for (CodeNode n : nodes.values()) {
            if (n.kind() == NodeKind.ANNOTATION) {
                roleFromAnnotations(n.annotations(), Map.of()).ifPresent(role -> custom.put(n.qualifiedName(), role));
            }
        }
        for (String key : sortedTypeKeys()) {
            CodeNode n = nodes.get(key);
            if (n.kind() == NodeKind.ANNOTATION) {
                continue;
            }
            Optional<String> role = roleFromAnnotations(n.annotations(), custom);
            if (role.isEmpty() && n.kind() == NodeKind.INTERFACE && isSpringDataRepository(n.key(), new LinkedHashSet<>())) {
                role = Optional.of("REPOSITORY");
            }
            role.ifPresent(r -> {
                Map<String, String> attrs = new LinkedHashMap<>();
                attrs.put("role", r);
                attrs.put("layer", LAYERS.get(r));
                if (hasAnnotation(n.annotations(), "RestController") || hasAnnotation(n.annotations(), "RestControllerAdvice")) {
                    attrs.put("restController", "true");
                }
                update(n.withAttributes(attrs));
            });
        }
    }

    private Optional<String> roleFromAnnotations(List<AnnotationInfo> annotations, Map<String, String> custom) {
        String best = null;
        for (AnnotationInfo a : annotations) {
            String role = STEREOTYPES.get(a.qualifiedName());
            if (role == null && !a.qualifiedName().contains(".")) {
                role = SIMPLE_STEREOTYPES.get(a.name());
            }
            if (role == null) {
                role = custom.get(a.qualifiedName());
            }
            if (role != null && (best == null || ROLE_PRIORITY.indexOf(role) < ROLE_PRIORITY.indexOf(best))) {
                best = role;
            }
        }
        return Optional.ofNullable(best);
    }

    /** Interface extending (transitively) one of Spring Data's {@code *Repository} interfaces. */
    private boolean isSpringDataRepository(String typeKey, Set<String> seen) {
        if (!seen.add(typeKey)) {
            return false;
        }
        for (CodeEdge e : outgoing.getOrDefault(typeKey, List.of())) {
            if (e.kind() != EdgeKind.EXTENDS) {
                continue;
            }
            CodeNode target = nodes.get(e.targetKey());
            if (target == null) {
                continue;
            }
            if (target.kind() == NodeKind.EXTERNAL && target.qualifiedName().startsWith("org.springframework.data.")
                    && target.name().endsWith("Repository")) {
                return true;
            }
            if (target.kind() == NodeKind.INTERFACE && isSpringDataRepository(target.key(), seen)) {
                return true;
            }
        }
        return false;
    }

    // =================================================================== injection

    private void detectInjection(CodeNode type) {
        List<CodeNode> members = children.getOrDefault(type.key(), List.of());
        for (CodeNode field : members) {
            if (field.kind() == NodeKind.FIELD && hasAnyAnnotation(field.annotations(), INJECT)) {
                inject(type, field, "field-type", "injection:field", false);
            }
        }
        List<CodeNode> constructors = members.stream().filter(m -> m.kind() == NodeKind.CONSTRUCTOR).toList();
        List<CodeNode> autowired = constructors.stream().filter(c -> hasAnyAnnotation(c.annotations(), INJECT)).toList();
        List<CodeNode> injecting = !autowired.isEmpty() ? autowired : constructors.size() == 1 ? constructors : List.of();
        for (CodeNode ctor : injecting) {
            inject(type, ctor, "param-type", "injection:constructor", false);
        }
        if (constructors.isEmpty()) {
            boolean required = hasAnnotation(type.annotations(), "RequiredArgsConstructor");
            boolean all = hasAnnotation(type.annotations(), "AllArgsConstructor");
            if (required || all) {
                for (CodeNode field : members) {
                    boolean candidate = field.kind() == NodeKind.FIELD && !field.modifiers().contains("static")
                            && (all || field.modifiers().contains("final"));
                    if (candidate) {
                        inject(type, field, "field-type", "injection:lombok-constructor", true);
                    }
                }
            }
        }
        for (CodeNode method : members) {
            if (method.kind() != NodeKind.METHOD) {
                continue;
            }
            if (hasAnyAnnotation(method.annotations(), INJECT)) {
                inject(type, method, "param-type", "injection:method", false);
            }
            if (hasAnnotation(method.annotations(), "Bean")) {
                update(method.withAttributes(Map.of("bean", "true")));
                inject(type, method, "param-type", "injection:bean-method", false);
            }
        }
    }

    /** Turns the member's declared-type references into INJECTS edges from the bean type. */
    private void inject(CodeNode type, CodeNode member, String typeOrigin, String origin, boolean inferred) {
        for (CodeEdge ref : outgoing.getOrDefault(member.key(), List.of())) {
            if (ref.kind() != EdgeKind.REFERENCES) {
                continue;
            }
            for (Evidence ev : ref.evidence()) {
                if (ev.origin().equals(typeOrigin)) {
                    Resolution resolution = inferred && ref.resolution() != Resolution.EXTERNAL ? Resolution.INFERRED
                            : ref.resolution();
                    graph.edge(type.key(), ref.targetKey(), EdgeKind.INJECTS, resolution,
                            new Evidence(ev.filePath(), ev.line(), origin),
                            Map.of("via", member.kind() == NodeKind.CONSTRUCTOR ? "constructor" : member.name()));
                }
            }
        }
    }

    // =================================================================== endpoints

    private void detectEndpoints(CodeNode controller) {
        List<String> prefixes = controller.annotations().stream()
                .filter(a -> isWebAnnotation(a, "RequestMapping"))
                .findFirst()
                .map(a -> paths(a, controller))
                .orElse(List.of(""));
        for (CodeNode method : children.getOrDefault(controller.key(), List.of())) {
            if (method.kind() != NodeKind.METHOD) {
                continue;
            }
            for (AnnotationInfo a : method.annotations()) {
                String simple = MAPPINGS.keySet().stream().filter(m -> isWebAnnotation(a, m)).findFirst().orElse(null);
                if (simple == null) {
                    continue;
                }
                List<String> httpMethods = simple.equals("RequestMapping") ? requestMethods(a) : List.of(MAPPINGS.get(simple));
                List<String> paths = paths(a, method);
                Set<String> mapped = new LinkedHashSet<>(); // "/x" and "/x/" normalise to one endpoint
                for (String prefix : prefixes) {
                    for (String path : paths) {
                        for (String http : httpMethods) {
                            if (mapped.add(http + " " + join(prefix, path))) {
                                endpoint(controller, method, a, http, join(prefix, path));
                            }
                        }
                    }
                }
                break; // one mapping annotation per handler
            }
        }
    }

    private void endpoint(CodeNode controller, CodeNode handler, AnnotationInfo mapping, String http, String path) {
        String name = http + " " + path;
        String key = "endpoint:" + name;
        int line = handler.range() == null ? 0 : handler.range().startLine();
        if (graph.hasNode(key)) {
            diagnostics.accept(new Diagnostic(Diagnostic.Category.DUPLICATE_ENDPOINT, handler.filePath(), line,
                    name + " is also mapped by " + nodes.getOrDefault(key, graph.node(key)).attribute("handler"), name));
            return;
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("httpMethod", http);
        attrs.put("path", path);
        attrs.put("handler", handler.key());
        attrs.put("controller", controller.key());
        evaluate(mapping.attributes().get("consumes"), controller).ifPresent(v -> attrs.put("consumes", String.join(", ", v)));
        evaluate(mapping.attributes().get("produces"), controller).ifPresent(v -> attrs.put("produces", String.join(", ", v)));
        if (path.contains("{?")) {
            attrs.put("dynamicPath", "true");
        }
        if ("true".equals(controller.attribute("restController"))) {
            attrs.put("responseBody", "true");
        }
        CodeNode node = new CodeNode(key, NodeKind.ENDPOINT, name, name, null, handler.filePath(), handler.range(), Set.of(),
                List.of(), attrs);
        graph.addNode(node);
        nodes.put(key, node);
        graph.edge(handler.key(), key, EdgeKind.EXPOSES, path.contains("{?") ? Resolution.INFERRED : Resolution.RESOLVED,
                new Evidence(handler.filePath(), line, "request-mapping"), null, false);
    }

    /** Paths of a mapping annotation ({@code value} or {@code path}); "" when it declares none. */
    private List<String> paths(AnnotationInfo mapping, CodeNode owner) {
        String text = mapping.attributes().getOrDefault("value", mapping.attributes().get("path"));
        if (text == null) {
            return List.of("");
        }
        Optional<List<String>> values = evaluate(text, owner);
        if (values.isPresent()) {
            return values.get().isEmpty() ? List.of("") : values.get();
        }
        diagnostics.accept(new Diagnostic(Diagnostic.Category.DYNAMIC_PATH, owner.filePath(),
                owner.range() == null ? 0 : owner.range().startLine(),
                "Request mapping path is not a compile-time constant: " + text, text));
        return List.of("{?" + text.replaceAll("\\s+", "") + "}");
    }

    private static List<String> requestMethods(AnnotationInfo mapping) {
        String text = mapping.attributes().get("method");
        if (text == null) {
            return List.of("ANY");
        }
        List<String> methods = new ArrayList<>();
        try {
            collectNames(parseAttribute(text), methods);
        } catch (ParseProblemException e) {
            return List.of("ANY");
        }
        return methods.isEmpty() ? List.of("ANY") : methods;
    }

    /** Parses an annotation attribute value; array values ({@code {"a", "b"}}) are not standalone expressions. */
    static Expression parseAttribute(String text) {
        String trimmed = text.strip();
        if (trimmed.startsWith("{")) {
            return StaticJavaParser.parseExpression("new Object[]" + trimmed).asArrayCreationExpr().getInitializer()
                    .<Expression>map(i -> i).orElseThrow(() -> new ParseProblemException(List.of()));
        }
        return StaticJavaParser.parseExpression(trimmed);
    }

    private static void collectNames(Expression e, List<String> out) {
        switch (e) {
            case ArrayInitializerExpr array -> array.getValues().forEach(v -> collectNames(v, out));
            case FieldAccessExpr f -> out.add(f.getNameAsString());
            case NameExpr n -> out.add(n.getNameAsString());
            default -> { }
        }
    }

    /**
     * Evaluates an annotation attribute expression to string values: literals, {@code +} concatenation,
     * arrays and {@code static final String} constants of repository types. Empty when not constant.
     */
    Optional<List<String>> evaluate(String text, CodeNode owner) {
        if (text == null) {
            return Optional.empty();
        }
        try {
            return eval(parseAttribute(text), owner);
        } catch (ParseProblemException e) {
            return Optional.empty();
        }
    }

    private Optional<List<String>> eval(Expression e, CodeNode owner) {
        return switch (e) {
            case StringLiteralExpr s -> Optional.of(List.of(s.asString()));
            case EnclosedExpr enclosed -> eval(enclosed.getInner(), owner);
            case ArrayInitializerExpr array -> {
                List<String> all = new ArrayList<>();
                for (Expression v : array.getValues()) {
                    Optional<List<String>> part = eval(v, owner);
                    if (part.isEmpty()) {
                        yield Optional.empty();
                    }
                    all.addAll(part.get());
                }
                yield Optional.of(all);
            }
            case BinaryExpr b when b.getOperator() == BinaryExpr.Operator.PLUS -> {
                Optional<List<String>> left = eval(b.getLeft(), owner);
                Optional<List<String>> right = eval(b.getRight(), owner);
                if (left.isEmpty() || right.isEmpty()) {
                    yield Optional.empty();
                }
                List<String> combined = new ArrayList<>();
                left.get().forEach(l -> right.get().forEach(r -> combined.add(l + r)));
                yield Optional.of(combined);
            }
            case NameExpr n -> constant(declaringType(owner), n.getNameAsString(), new LinkedHashSet<>()).map(List::of);
            case FieldAccessExpr f -> {
                String typeName = f.getScope().toString();
                List<String> candidates = typesBySimpleName.getOrDefault(
                        typeName.substring(typeName.lastIndexOf('.') + 1), List.of());
                Optional<String> fqn = nodes.containsKey(Keys.type(typeName)) ? Optional.of(typeName)
                        : candidates.size() == 1 ? Optional.of(nodes.get(candidates.getFirst()).qualifiedName()) : Optional.empty();
                yield fqn.flatMap(t -> constant(t, f.getNameAsString(), new LinkedHashSet<>())).map(List::of);
            }
            default -> Optional.empty();
        };
    }

    private String declaringType(CodeNode node) {
        if (node.kind().isType()) {
            return node.qualifiedName();
        }
        CodeNode parent = node.parentKey() == null ? null : nodes.get(node.parentKey());
        return parent == null ? null : parent.qualifiedName();
    }

    /** Constant {@code name} declared in {@code typeFqn}, its enclosing types or its repository supertypes. */
    private Optional<String> constant(String typeFqn, String name, Set<String> seen) {
        if (typeFqn == null || !seen.add(typeFqn)) {
            return Optional.empty();
        }
        CodeNode field = nodes.get(Keys.field(typeFqn, name));
        if (field != null && field.attribute("constantValue") != null) {
            return Optional.of(field.attribute("constantValue"));
        }
        String typeKey = Keys.type(typeFqn);
        for (CodeEdge e : outgoing.getOrDefault(typeKey, List.of())) {
            if ((e.kind() == EdgeKind.EXTENDS || e.kind() == EdgeKind.IMPLEMENTS) && nodes.containsKey(e.targetKey())) {
                Optional<String> inherited = constant(nodes.get(e.targetKey()).qualifiedName(), name, seen);
                if (inherited.isPresent()) {
                    return inherited;
                }
            }
        }
        CodeNode type = nodes.get(typeKey);
        CodeNode outer = type == null || type.parentKey() == null ? null : nodes.get(type.parentKey());
        return outer != null && outer.kind().isType() ? constant(outer.qualifiedName(), name, seen) : Optional.empty();
    }

    static String join(String prefix, String path) {
        String joined = ("/" + prefix + "/" + path).replaceAll("/+", "/");
        return joined.length() > 1 && joined.endsWith("/") ? joined.substring(0, joined.length() - 1) : joined;
    }

    // =================================================================== JPA

    private void detectTable(CodeNode entity) {
        String name = null;
        String source = null;
        for (AnnotationInfo a : entity.annotations()) {
            if (isJpa(a, "Table")) {
                Optional<List<String>> v = evaluate(a.attributes().get("name"), entity);
                if (v.isPresent() && !v.get().isEmpty() && !v.get().getFirst().isBlank()) {
                    name = v.get().getFirst();
                    source = "@Table";
                }
            }
        }
        if (name == null) {
            Optional<String> entityName = entity.annotations().stream().filter(a -> isJpa(a, "Entity"))
                    .flatMap(a -> evaluate(a.attributes().get("name"), entity).stream())
                    .flatMap(List::stream).filter(s -> !s.isBlank()).findFirst();
            name = snakeCase(entityName.orElse(entity.name()));
            source = "default naming (snake_case)";
        }
        String key = "table:" + name.toLowerCase(Locale.ROOT);
        if (!graph.hasNode(key)) {
            CodeNode table = new CodeNode(key, NodeKind.TABLE, name, name, null, null, null, Set.of(), List.of(), Map.of());
            graph.addNode(table);
            nodes.put(key, table);
        }
        update(entity.withAttributes(Map.of("table", name, "tableSource", source)));
        int line = entity.range() == null ? 0 : entity.range().startLine();
        graph.edge(entity.key(), key, EdgeKind.MAPS_TO,
                source.equals("@Table") ? Resolution.RESOLVED : Resolution.INFERRED,
                new Evidence(entity.filePath(), line, "entity-mapping"), Map.of("source", source));
    }

    private void detectAssociations(CodeNode entity) {
        for (CodeNode field : children.getOrDefault(entity.key(), List.of())) {
            if (field.kind() != NodeKind.FIELD) {
                continue;
            }
            for (AnnotationInfo a : field.annotations()) {
                String association = ASSOCIATIONS.stream().filter(n -> isJpa(a, n)).findFirst().orElse(null);
                if (association == null) {
                    continue;
                }
                StringBuilder detail = new StringBuilder(field.name()).append(": ")
                        .append(association.replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase(Locale.ROOT));
                List<String> options = new ArrayList<>();
                for (String option : List.of("mappedBy", "fetch", "cascade", "optional", "orphanRemoval")) {
                    String v = a.attributes().get(option);
                    if (v != null) {
                        options.add(option + "=" + v);
                    }
                }
                if (!options.isEmpty()) {
                    detail.append(" (").append(String.join(", ", options)).append(")");
                }
                for (CodeEdge ref : outgoing.getOrDefault(field.key(), List.of())) {
                    CodeNode target = nodes.get(ref.targetKey());
                    boolean declaredType = ref.evidence().stream()
                            .anyMatch(ev -> ev.origin().equals("field-type") || ev.origin().equals("generic-arg"));
                    if (ref.kind() == EdgeKind.REFERENCES && declaredType && target != null
                            && "ENTITY".equals(target.attribute("role"))) {
                        int line = field.range() == null ? 0 : field.range().startLine();
                        graph.edge(entity.key(), target.key(), EdgeKind.ASSOCIATES, ref.resolution(),
                                new Evidence(field.filePath(), line, "jpa-association"), Map.of("association", detail.toString()));
                    }
                }
            }
        }
    }

    static String snakeCase(String name) {
        return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").replaceAll("([A-Z])([A-Z][a-z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    // =================================================================== helpers

    private void update(CodeNode node) {
        nodes.put(node.key(), node);
        graph.replaceNode(node);
        if (node.parentKey() != null) {
            List<CodeNode> siblings = children.get(node.parentKey());
            if (siblings != null) {
                for (int i = 0; i < siblings.size(); i++) { // set() keeps iterations over the list valid
                    if (siblings.get(i).key().equals(node.key())) {
                        siblings.set(i, node);
                    }
                }
            }
        }
    }

    private static boolean isWebAnnotation(AnnotationInfo a, String simple) {
        return a.qualifiedName().equals(WEB + simple) || (!a.qualifiedName().contains(".") && a.name().equals(simple));
    }

    private static boolean isJpa(AnnotationInfo a, String simple) {
        return a.qualifiedName().equals("jakarta.persistence." + simple) || a.qualifiedName().equals("javax.persistence." + simple)
                || (!a.qualifiedName().contains(".") && a.name().equals(simple));
    }

    private static boolean hasAnnotation(List<AnnotationInfo> annotations, String simple) {
        return annotations.stream().anyMatch(a -> a.name().equals(simple));
    }

    private static boolean hasAnyAnnotation(List<AnnotationInfo> annotations, Set<String> simple) {
        return annotations.stream().anyMatch(a -> simple.contains(a.name()));
    }
}
