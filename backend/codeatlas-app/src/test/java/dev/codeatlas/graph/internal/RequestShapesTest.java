package dev.codeatlas.graph.internal;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.graph.api.ArchitectureViews.BodyField;
import dev.codeatlas.graph.api.ArchitectureViews.EndpointView;
import dev.codeatlas.graph.api.ArchitectureViews.ParameterLocation;
import dev.codeatlas.graph.api.ArchitectureViews.RequestParameter;
import dev.codeatlas.graph.api.ArchitectureViews.RequestShape;
import dev.codeatlas.graph.api.GraphViews.NodeRef;
import dev.codeatlas.graph.api.GraphViews.NodeSummary;
import dev.codeatlas.graph.internal.RequestShapes.Annotation;
import dev.codeatlas.graph.internal.RequestShapes.Field;
import dev.codeatlas.graph.internal.RequestShapes.Param;
import dev.codeatlas.graph.internal.RequestShapes.TypeInfo;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RequestShapesTest {

    static final String WEB = "org.springframework.web.bind.annotation.";

    static final TypeInfo BASE = type("com.acme.Base", "CLASS", null,
            field("id", "Long"), field("createdAt", "Instant"));
    static final TypeInfo OWNER = type("com.acme.Owner", "CLASS", "com.acme.Base",
            field("name", "String", ann("NotBlank")),
            field("email", "String", ann("JsonProperty", "value", "\"e-mail\"")),
            field("password", "String", ann("JsonIgnore")),
            new Field("COUNT", "int", Set.of("static", "final"), List.of()),
            new Field("cache", "Object", Set.of("transient"), List.of()),
            field("pets", "List<Pet>", ann("NotNull")));
    static final TypeInfo FILTER = type("com.acme.OwnerFilter", "RECORD", null, field("city", "String"), field("q", "String"));
    static final TypeInfo STATUS = type("com.acme.Status", "ENUM", null, field("ACTIVE", "Object"), field("GONE", "Object"));
    static final RequestShapes.Types TYPES = q -> Arrays.stream(new TypeInfo[] {BASE, OWNER, FILTER, STATUS})
            .filter(t -> t.ref().key().equals("type:" + q)).findFirst();

    @Test
    void annotatedParametersBindWhereTheirAnnotationSays() {
        RequestShape shape = build("GET", "/owners/{id}/pets/{petId:\\d+}",
                param("id", "long", "long", web("PathVariable")),
                param("pet", "int", "int", web("PathVariable", "value", "\"petId\"")),
                param("limit", "int", "int", web("RequestParam", "defaultValue", "\"20\"")),
                param("q", "String", "java.lang.String", web("RequestParam", "required", "false")),
                param("sort", "Optional<String>", "java.util.Optional", web("RequestParam")),
                param("tenant", "String", "java.lang.String", web("RequestHeader", "name", "\"X-Tenant\"")),
                param("session", "String", "java.lang.String", web("CookieValue", "value", "\"SID\"")));

        assertThat(shape.parameters()).containsExactly(
                new RequestParameter("id", ParameterLocation.PATH, "long", true, null, "id"),
                new RequestParameter("petId", ParameterLocation.PATH, "int", true, null, "pet"),
                new RequestParameter("limit", ParameterLocation.QUERY, "int", false, "20", "limit"),
                new RequestParameter("q", ParameterLocation.QUERY, "String", false, null, "q"),
                new RequestParameter("sort", ParameterLocation.QUERY, "Optional<String>", false, null, "sort"),
                new RequestParameter("X-Tenant", ParameterLocation.HEADER, "String", true, null, "tenant"),
                new RequestParameter("SID", ParameterLocation.COOKIE, "String", true, null, "session"));
        assertThat(shape.body()).isNull();
        assertThat(shape.notes()).isEmpty();
    }

    @Test
    void bodyFieldsIncludeInheritedOnesAndFollowJackson() {
        RequestShape shape = build("POST", "/owners",
                param("owner", "Owner", "com.acme.Owner", ann("Valid"), web("RequestBody")));

        assertThat(shape.body().type()).isEqualTo("Owner");
        assertThat(shape.body().typeNode().key()).isEqualTo("type:com.acme.Owner");
        assertThat(shape.body().required()).isTrue();
        assertThat(shape.body().fieldsKnown()).isTrue();
        assertThat(shape.body().fields()).containsExactly(
                new BodyField("id", "Long", false),
                new BodyField("createdAt", "Instant", false),
                new BodyField("name", "String", true),
                new BodyField("e-mail", "String", false),
                new BodyField("pets", "List<Pet>", true));
    }

    @Test
    void bodiesThatAreNotRepositoryObjectsHaveNoFields() {
        assertThat(build("POST", "/x", param("b", "List<Owner>", "java.util.List", web("RequestBody"))).body().fieldsKnown()).isFalse();
        assertThat(build("POST", "/x", param("b", "JsonNode", "com.fasterxml.jackson.databind.JsonNode",
                web("RequestBody", "required", "false"))).body())
                .satisfies(b -> {
                    assertThat(b.fieldsKnown()).isFalse();
                    assertThat(b.required()).isFalse();
                    assertThat(b.typeNode()).isNull();
                });
        RequestShape entity = build("PUT", "/x", param("e", "HttpEntity<Owner>", "org.springframework.http.HttpEntity"));
        assertThat(entity.body().type()).isEqualTo("Owner");
        assertThat(entity.body().fieldsKnown()).isFalse(); // the type argument is unresolved source text
    }

    @Test
    void frameworkArgumentsAreNotPartOfTheRequest() {
        RequestShape shape = build("GET", "/me",
                param("request", "HttpServletRequest", "jakarta.servlet.http.HttpServletRequest"),
                param("principal", "Principal", "java.security.Principal"),
                param("user", "User", "com.acme.User", ann("AuthenticationPrincipal")),
                param("model", "Model", "org.springframework.ui.Model"),
                param("errors", "BindingResult", "org.springframework.validation.BindingResult"));
        assertThat(shape.parameters()).isEmpty();
        assertThat(shape.notes()).isEmpty();
    }

    @Test
    void unannotatedArgumentsFollowSpringDefaults() {
        RequestShape shape = build("GET", "/owners",
                param("city", "String", "java.lang.String"),
                param("status", "Status", "com.acme.Status"),
                param("filter", "OwnerFilter", "com.acme.OwnerFilter"),
                param("page", "Pageable", "org.springframework.data.domain.Pageable"),
                param("avatar", "MultipartFile", "org.springframework.web.multipart.MultipartFile"),
                param("unknown", "Criteria", "org.vendor.Criteria"));
        assertThat(shape.parameters()).extracting(p -> p.in() + " " + p.name() + (p.required() ? "!" : ""))
                .containsExactly("QUERY city", "QUERY status", "QUERY city", "QUERY q",
                        "QUERY page", "QUERY size", "QUERY sort", "PART avatar!");
        assertThat(shape.notes()).singleElement().asString().contains("'unknown'", "not in the repository");
    }

    @Test
    void openEndedAndNonLiteralParametersAreNoted() {
        RequestShape shape = build("GET", "/x/{id}",
                param("all", "Map<String, String>", "java.util.Map", web("RequestParam")),
                param("headers", "HttpHeaders", "org.springframework.http.HttpHeaders", web("RequestHeader")),
                param("id", "long", "long", web("PathVariable", "value", "Names.ID")));
        assertThat(shape.parameters()).containsExactly(new RequestParameter("id", ParameterLocation.PATH, "long", true, null, "id"));
        assertThat(shape.notes()).hasSize(3);
        assertThat(shape.notes().get(2)).contains("Names.ID");
    }

    @Test
    void pathVariablesMissingFromTheHandlerComeFromTheTemplate() {
        RequestShape shape = build("GET", "/a/{x}/{y:[a-z]{2}}/{*rest}", param("x", "String", "java.lang.String", web("PathVariable")));
        assertThat(shape.parameters()).extracting(RequestParameter::name).containsExactly("x", "y", "rest");
        assertThat(shape.parameters().get(1).javaName()).isNull();
        assertThat(RequestShapes.pathVariables("/a/{?Paths.REMOVE}")).isEmpty();
    }

    @Test
    void literalsAreReadFromSourceExpressions() {
        assertThat(RequestShapes.literal("\"id\"")).isEqualTo("id");
        assertThat(RequestShapes.literal(" \"a\" ")).isEqualTo("a");
        assertThat(RequestShapes.literal("\"a\" + \"b\"")).isNull();
        assertThat(RequestShapes.literal("ID")).isNull();
        assertThat(RequestShapes.literal(null)).isNull();
    }

    // ================================================================== fixtures

    static RequestShape build(String method, String path, Param... params) {
        NodeSummary handler = new NodeSummary(2, "method:H#h()", "METHOD", "h", "H#h()", 1L, 0, false, null, null, null);
        EndpointView endpoint = new EndpointView(9, method, path, path.contains("{?"), null, null, handler,
                new NodeRef(1, "type:H", "CLASS", "H"));
        return RequestShapes.build(endpoint, List.of(params), TYPES);
    }

    static Param param(String name, String type, String resolved, Annotation... annotations) {
        return new Param(name, type, resolved, List.of(annotations));
    }

    static Annotation web(String name, String... attributes) {
        return new Annotation(name, WEB + name, map(attributes));
    }

    static Annotation ann(String name, String... attributes) {
        return new Annotation(name, name, map(attributes));
    }

    static Field field(String name, String type, Annotation... annotations) {
        return new Field(name, type, Set.of("private"), List.of(annotations));
    }

    static TypeInfo type(String fqn, String kind, String superclass, Field... fields) {
        String simple = fqn.substring(fqn.lastIndexOf('.') + 1);
        return new TypeInfo(new NodeRef(fqn.hashCode(), "type:" + fqn, kind, simple), List.of(fields), superclass);
    }

    static Map<String, String> map(String... kv) {
        java.util.LinkedHashMap<String, String> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }
}
