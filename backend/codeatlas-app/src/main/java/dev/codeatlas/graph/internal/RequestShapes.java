package dev.codeatlas.graph.internal;

import dev.codeatlas.graph.api.ArchitectureViews.BodyField;
import dev.codeatlas.graph.api.ArchitectureViews.EndpointView;
import dev.codeatlas.graph.api.ArchitectureViews.ParameterLocation;
import dev.codeatlas.graph.api.ArchitectureViews.RequestBodyShape;
import dev.codeatlas.graph.api.ArchitectureViews.RequestParameter;
import dev.codeatlas.graph.api.ArchitectureViews.RequestShape;
import dev.codeatlas.graph.api.GraphViews.NodeRef;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Derives an endpoint's {@link RequestShape} from its handler's parameters, following Spring MVC's argument
 * resolution: annotated parameters bind where their annotation says, framework types ({@code HttpServletRequest},
 * {@code Principal}, ...) bind nothing, other simple types bind a query parameter and other objects bind query
 * parameters from their fields ({@code @ModelAttribute}). Everything works from source text: no classpath.
 */
final class RequestShapes {

    static final int MAX_SUPERCLASSES = 8;

    /** An annotation as stored in node metadata; attribute values are source expressions. */
    record Annotation(String name, String qualifiedName, Map<String, String> attributes) {
    }

    record Param(String name, String type, String resolvedType, List<Annotation> annotations) {
    }

    record Field(String name, String type, Set<String> modifiers, List<Annotation> annotations) {
    }

    /** A type declared in the repository: its own fields, in source order, and its superclass (qualified), if any. */
    record TypeInfo(NodeRef ref, List<Field> fields, String superclass) {

        boolean isEnum() {
            return ref.kind().equals("ENUM");
        }
    }

    /** Looks up repository types by qualified name. */
    interface Types {
        Optional<TypeInfo> find(String qualifiedName);
    }

    private static final String WEB = "org.springframework.web.bind.annotation.";

    /** Bound by Spring itself, never from the request's parameters or body. */
    private static final Set<String> FRAMEWORK_TYPES = Set.of(
            "java.security.Principal", "java.util.Locale", "java.util.TimeZone", "java.time.ZoneId",
            "java.io.InputStream", "java.io.Reader", "java.io.OutputStream", "java.io.Writer",
            "org.springframework.http.HttpMethod", "org.springframework.http.HttpHeaders",
            "org.springframework.ui.Model", "org.springframework.ui.ModelMap",
            "org.springframework.validation.BindingResult", "org.springframework.validation.Errors",
            "org.springframework.web.context.request.WebRequest", "org.springframework.web.context.request.NativeWebRequest",
            "org.springframework.web.util.UriComponentsBuilder",
            "org.springframework.web.servlet.mvc.support.RedirectAttributes",
            "org.springframework.web.bind.support.SessionStatus",
            "org.springframework.security.core.Authentication");

    private static final Set<String> FRAMEWORK_PACKAGES = Set.of("jakarta.servlet.", "javax.servlet.");

    /** Annotations whose parameters come from somewhere other than the request. */
    private static final Set<String> NON_REQUEST_ANNOTATIONS = Set.of(
            "AuthenticationPrincipal", "CurrentSecurityContext", "RequestAttribute", "SessionAttribute", "Value");

    private static final Set<String> SIMPLE_TYPES = Set.of(
            "boolean", "byte", "short", "int", "long", "float", "double", "char",
            "java.lang.Boolean", "java.lang.Byte", "java.lang.Short", "java.lang.Integer", "java.lang.Long",
            "java.lang.Float", "java.lang.Double", "java.lang.Character", "java.lang.String", "java.lang.CharSequence",
            "java.lang.Number", "java.math.BigDecimal", "java.math.BigInteger", "java.util.UUID", "java.util.Date",
            "java.net.URI", "java.net.URL", "java.time.Instant", "java.time.LocalDate", "java.time.LocalDateTime",
            "java.time.LocalTime", "java.time.OffsetDateTime", "java.time.ZonedDateTime", "java.time.Duration",
            "java.time.Period", "java.time.YearMonth", "java.time.Year");

    private static final Set<String> CONTAINER_TYPES = Set.of(
            "java.util.Collection", "java.util.List", "java.util.Set", "java.util.SortedSet", "java.util.Map",
            "java.util.SortedMap", "java.lang.Iterable", "org.springframework.util.MultiValueMap");

    private static final String MULTIPART_FILE = "org.springframework.web.multipart.MultipartFile";
    private static final String PAGEABLE = "org.springframework.data.domain.Pageable";
    private static final String SORT = "org.springframework.data.domain.Sort";
    private static final Set<String> ENTITY_WRAPPERS = Set.of("org.springframework.http.HttpEntity", "org.springframework.http.RequestEntity");

    private RequestShapes() {
    }

    static RequestShape build(EndpointView endpoint, List<Param> params, Types types) {
        return new Builder(endpoint, types).build(params);
    }

    private static final class Builder {

        private final EndpointView endpoint;
        private final Types types;
        private final List<RequestParameter> parameters = new ArrayList<>();
        private final Set<String> notes = new LinkedHashSet<>();
        private RequestBodyShape body;

        Builder(EndpointView endpoint, Types types) {
            this.endpoint = endpoint;
            this.types = types;
        }

        RequestShape build(List<Param> params) {
            for (Param p : params) {
                param(p);
            }
            Set<String> declared = new HashSet<>();
            parameters.stream().filter(p -> p.in() == ParameterLocation.PATH).forEach(p -> declared.add(p.name()));
            for (String variable : pathVariables(endpoint.path())) {
                if (declared.add(variable)) {
                    parameters.add(new RequestParameter(variable, ParameterLocation.PATH, "String", true, null, null));
                }
            }
            return new RequestShape(endpoint, List.copyOf(parameters), body, List.copyOf(notes));
        }

        private void param(Param p) {
            if (p.annotations().stream().anyMatch(a -> NON_REQUEST_ANNOTATIONS.contains(a.name()))) {
                return;
            }
            Annotation a;
            if ((a = web(p, "PathVariable")) != null) {
                if (isMap(p)) {
                    notes.add("Parameter '" + p.name() + "' collects every path variable.");
                    return;
                }
                parameters.add(new RequestParameter(name(a, p), ParameterLocation.PATH, p.type(), true, null, p.name()));
            } else if ((a = web(p, "RequestParam")) != null) {
                if (isMap(p)) {
                    notes.add("Parameter '" + p.name() + "' accepts any query parameter.");
                    return;
                }
                ParameterLocation in = isFile(p) ? ParameterLocation.PART : ParameterLocation.QUERY;
                parameters.add(named(a, p, in));
            } else if ((a = web(p, "RequestHeader")) != null) {
                if (isMap(p) || p.resolvedType().equals("org.springframework.http.HttpHeaders")) {
                    notes.add("Parameter '" + p.name() + "' reads every request header.");
                    return;
                }
                parameters.add(named(a, p, ParameterLocation.HEADER));
            } else if ((a = web(p, "CookieValue")) != null) {
                parameters.add(named(a, p, ParameterLocation.COOKIE));
            } else if ((a = web(p, "RequestPart")) != null) {
                parameters.add(named(a, p, ParameterLocation.PART));
            } else if ((a = web(p, "RequestBody")) != null) {
                body = body(p.type(), p.resolvedType(), !"false".equals(a.attributes().get("required")));
            } else if (web(p, "ModelAttribute") != null) {
                modelAttribute(p);
            } else if (ENTITY_WRAPPERS.contains(p.resolvedType())) {
                String inner = typeArgument(p.type());
                body = body(inner == null ? "Object" : inner, null, true);
            } else if (isFramework(p.resolvedType())) {
                // bound by Spring, not from the request
            } else if (p.resolvedType().equals(PAGEABLE)) {
                parameters.add(new RequestParameter("page", ParameterLocation.QUERY, "int", false, "0", p.name()));
                parameters.add(new RequestParameter("size", ParameterLocation.QUERY, "int", false, "20", p.name()));
                parameters.add(new RequestParameter("sort", ParameterLocation.QUERY, "String", false, null, p.name()));
            } else if (p.resolvedType().equals(SORT)) {
                parameters.add(new RequestParameter("sort", ParameterLocation.QUERY, "String", false, null, p.name()));
            } else if (isFile(p)) {
                parameters.add(new RequestParameter(p.name(), ParameterLocation.PART, p.type(), true, null, p.name()));
            } else if (isSimple(p.resolvedType()) || isOptional(p) || isEnum(p.resolvedType())) {
                // Spring treats an unannotated simple type as an optional @RequestParam named after the parameter
                parameters.add(new RequestParameter(p.name(), ParameterLocation.QUERY, p.type(), false, null, p.name()));
            } else {
                modelAttribute(p);
            }
        }

        /** An object bound from query parameters named after its fields. */
        private void modelAttribute(Param p) {
            Optional<TypeInfo> type = types.find(p.resolvedType());
            if (type.isEmpty()) {
                notes.add("Parameter '" + p.name() + "' (" + p.type() + ") is bound from request parameters, but its type is "
                        + "not in the repository, so they cannot be listed.");
                return;
            }
            for (BodyField f : fields(type.get())) {
                parameters.add(new RequestParameter(f.name(), ParameterLocation.QUERY, f.type(), false, null, p.name()));
            }
        }

        private boolean isEnum(String qualified) {
            return types.find(qualified).map(TypeInfo::isEnum).orElse(false);
        }

        private RequestParameter named(Annotation a, Param p, ParameterLocation in) {
            String defaultValue = literal(a.attributes().get("defaultValue"));
            boolean required = !"false".equals(a.attributes().get("required")) && defaultValue == null && !isOptional(p);
            return new RequestParameter(name(a, p), in, p.type(), required, defaultValue, p.name());
        }

        /** The name from the annotation's {@code value} or {@code name}, else the parameter's own name. */
        private String name(Annotation a, Param p) {
            String expression = a.attributes().getOrDefault("value", a.attributes().get("name"));
            if (expression == null) {
                return p.name();
            }
            String literal = literal(expression);
            if (literal == null || literal.isEmpty()) {
                notes.add("The name of parameter '" + p.name() + "' is not a literal (" + expression
                        + "); it is shown under the parameter's own name.");
                return p.name();
            }
            return literal;
        }

        private RequestBodyShape body(String written, String resolved, boolean required) {
            String qualified = resolved != null ? resolved : written;
            if (qualified.endsWith("[]") || CONTAINER_TYPES.contains(qualified) || isSimple(qualified)) {
                return new RequestBodyShape(written, null, required, false, List.of());
            }
            Optional<TypeInfo> type = types.find(qualified);
            if (type.isEmpty() || type.get().isEnum()) {
                return new RequestBodyShape(written, type.map(TypeInfo::ref).orElse(null), required, false, List.of());
            }
            return new RequestBodyShape(written, type.get().ref(), required, true, fields(type.get()));
        }

        /** JSON properties of a repository type: its fields and its superclasses', superclass fields first. */
        private List<BodyField> fields(TypeInfo type) {
            List<TypeInfo> chain = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (TypeInfo t = type; t != null && chain.size() <= MAX_SUPERCLASSES; ) {
                if (!seen.add(t.ref().key())) {
                    break;
                }
                chain.addFirst(t);
                t = t.superclass() == null ? null : types.find(t.superclass()).orElse(null);
            }
            List<BodyField> result = new ArrayList<>();
            Set<String> names = new HashSet<>();
            for (TypeInfo t : chain) {
                for (Field f : t.fields()) {
                    if (f.modifiers().contains("static") || f.modifiers().contains("transient") || has(f, "JsonIgnore")) {
                        continue;
                    }
                    String name = f.annotations().stream().filter(a -> a.name().equals("JsonProperty")).findFirst()
                            .map(a -> literal(a.attributes().getOrDefault("value", a.attributes().get("name"))))
                            .filter(n -> !n.isEmpty())
                            .orElse(f.name());
                    if (names.add(name)) {
                        boolean required = has(f, "NotNull") || has(f, "NotBlank") || has(f, "NotEmpty");
                        result.add(new BodyField(name, f.type(), required));
                    }
                }
            }
            return result;
        }
    }

    // ================================================================== helpers

    private static Annotation web(Param p, String simple) {
        for (Annotation a : p.annotations()) {
            if (a.name().equals(simple) && (a.qualifiedName().equals(WEB + simple) || !a.qualifiedName().contains("."))) {
                return a;
            }
        }
        return null;
    }

    private static boolean has(Field f, String simple) {
        return f.annotations().stream().anyMatch(a -> a.name().equals(simple));
    }

    private static boolean isFramework(String type) {
        return FRAMEWORK_TYPES.contains(type) || FRAMEWORK_PACKAGES.stream().anyMatch(type::startsWith);
    }

    private static boolean isSimple(String type) {
        return SIMPLE_TYPES.contains(type);
    }

    private static boolean isOptional(Param p) {
        return p.resolvedType().equals("java.util.Optional");
    }

    private static boolean isMap(Param p) {
        return p.resolvedType().equals("java.util.Map") || p.resolvedType().equals("org.springframework.util.MultiValueMap");
    }

    private static boolean isFile(Param p) {
        return p.resolvedType().equals(MULTIPART_FILE) || p.resolvedType().equals(MULTIPART_FILE + "[]")
                || p.resolvedType().equals("jakarta.servlet.http.Part");
    }

    /** The value of a string literal expression ({@code "id"}), or null for anything else. */
    static String literal(String expression) {
        if (expression == null) {
            return null;
        }
        String e = expression.strip();
        if (e.length() < 2 || e.charAt(0) != '"' || e.charAt(e.length() - 1) != '"') {
            return null;
        }
        String body = e.substring(1, e.length() - 1);
        if (body.contains("\"")) {
            return null; // a concatenation such as "a" + "b"
        }
        return body.replace("\\n", "\n").replace("\\t", "\t").replace("\\\\", "\\");
    }

    /** The single type argument of a written type such as {@code HttpEntity<Owner>}, or null. */
    static String typeArgument(String written) {
        int open = written.indexOf('<');
        int close = written.lastIndexOf('>');
        return open < 0 || close <= open + 1 ? null : written.substring(open + 1, close).strip();
    }

    /**
     * Variable names in a path template: {@code {id}}, {@code {id:\d+}} (regex) and {@code {*rest}} (catch-all).
     * Dynamic parts written as {@code {?expr}} are not variables.
     */
    static List<String> pathVariables(String path) {
        List<String> result = new ArrayList<>();
        int i = 0;
        while ((i = path.indexOf('{', i)) >= 0) {
            int depth = 0;
            int end = i;
            for (; end < path.length(); end++) {
                char c = path.charAt(end);
                if (c == '{') {
                    depth++;
                } else if (c == '}' && --depth == 0) {
                    break;
                }
            }
            if (end >= path.length()) {
                break;
            }
            String inner = path.substring(i + 1, end);
            if (!inner.startsWith("?")) {
                String name = inner.startsWith("*") ? inner.substring(1) : inner;
                int colon = name.indexOf(':');
                name = (colon >= 0 ? name.substring(0, colon) : name).strip();
                if (!name.isEmpty() && !result.contains(name)) {
                    result.add(name);
                }
            }
            i = end + 1;
        }
        return result;
    }
}
