package dev.codeatlas.testing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.graph.api.ArchitectureViews.BodyField;
import dev.codeatlas.graph.api.ArchitectureViews.EndpointView;
import dev.codeatlas.graph.api.ArchitectureViews.ParameterLocation;
import dev.codeatlas.graph.api.ArchitectureViews.RequestBodyShape;
import dev.codeatlas.graph.api.ArchitectureViews.RequestParameter;
import dev.codeatlas.graph.api.ArchitectureViews.RequestShape;
import dev.codeatlas.graph.api.GraphViews.NodeRef;
import dev.codeatlas.graph.api.GraphViews.NodeSummary;
import dev.codeatlas.testing.internal.RequestPlanner.Plan;
import dev.codeatlas.testing.internal.RequestPlanner.Send;
import dev.codeatlas.testing.internal.RequestPlanner.Skip;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RequestPlannerTest {

    static final Targets.Target TARGET = Targets.parse("http://localhost:8080/app");

    @Test
    void requiredParametersGetSamplesAndOptionalOnesAreLeftOut() {
        Send send = send(shape("GET", "/owners/{id}/visits", null, null,
                param("id", ParameterLocation.PATH, "Long", true),
                param("from", ParameterLocation.QUERY, "LocalDate", true),
                param("q", ParameterLocation.QUERY, "String", false),
                param("X-Tenant", ParameterLocation.HEADER, "String", true),
                param("SID", ParameterLocation.COOKIE, "String", true)), false);
        assertThat(send.uri().toString()).isEqualTo("http://localhost:8080/app/owners/1/visits?from=2024-01-01");
        assertThat(send.pathAndQuery()).isEqualTo("/owners/1/visits?from=2024-01-01");
        assertThat(send.headers()).containsEntry("X-Tenant", "test").containsEntry("Cookie", "SID=test")
                .containsEntry("Accept", "*/*");
        assertThat(send.body()).isNull();
        assertThat(send.hasPathVariables()).isTrue();
    }

    @Test
    void writesAreSkippedUnlessEnabled() {
        RequestShape post = shape("POST", "/owners", null, body(), param("dummy", ParameterLocation.QUERY, "String", false));
        assertThat(RequestPlanner.plan(post, TARGET, false)).isInstanceOf(Skip.class)
                .extracting(p -> ((Skip) p).reason()).asString().contains("write requests");
        Send send = send(post, true);
        assertThat(send.body()).isEqualTo("{\"name\":\"test\",\"age\":1,\"tags\":[],\"owner\":{},\"nick\":null}"); // no id
        assertThat(send.headers()).containsEntry("Content-Type", "application/json");
        assertThat(send(shape("PUT", "/owners/{id}", null, body(), param("id", ParameterLocation.PATH, "long", true)), true).body())
                .startsWith("{\"id\":1,");
        assertThat(RequestPlanner.plan(shape("TRACE", "/x", null, null), TARGET, true)).isInstanceOf(Skip.class);
    }

    @Test
    void unsupportedRequestsAreSkippedWithAReason() {
        assertThat(reason(shape("DELETE", "/a/{?Paths.REMOVE}", null, null))).contains("compile-time constant");
        assertThat(reason(shape("POST", "/upload", null, null, param("file", ParameterLocation.PART, "MultipartFile", true))))
                .contains("Multipart");
        assertThat(reason(shape("POST", "/form", "application/x-www-form-urlencoded", body()))).contains("only JSON");
        assertThat(reason(shape("GET", "/x", null, null, param("Host", ParameterLocation.HEADER, "String", true))))
                .contains("cannot be set");
        assertThat(reason(shape("GET", "/a/../admin", null, null))).contains("'..'");
    }

    @Test
    void theRepositoryCannotChangeTheHostContacted() {
        for (String path : List.of("//evil.example/x", "@evil.example/x", "/%2F%2Fevil.example", "http://evil.example/",
                "/x?y=http://evil.example", "/x#@evil.example", "/{id}")) {
            Plan plan = RequestPlanner.plan(shape("GET", path, null, null,
                    param("id", ParameterLocation.PATH, "String", true)), TARGET, false);
            if (plan instanceof Send send) {
                assertThat(send.uri().getHost()).as(path).isEqualTo("localhost");
                assertThat(send.uri().getPort()).as(path).isEqualTo(8080);
                assertThat(send.uri().getRawPath()).as(path).startsWith("/app/");
                assertThat(send.uri().getRawQuery()).as(path).isNull();
                assertThat(send.uri().getRawFragment()).as(path).isNull();
            }
        }
    }

    @Test
    void pathVariablesHonourTheirRegex() {
        assertThat(RequestPlanner.path("/v/{code:[a-z]+}/{n:\\d+}/{*rest}", Map.of("code", "String", "n", "int")))
                .isEqualTo("/v/a/1/1");
        assertThat(RequestPlanner.path("/files/{name}", Map.of("name", "String"))).isEqualTo("/files/1");
        assertThat(RequestPlanner.path("/a b/ü", Map.of())).isEqualTo("/a%20b/%C3%BC");
    }

    @Test
    void bodiesForNonObjectTypes() {
        RequestBodyShape list = new RequestBodyShape("List<Owner>", null, true, false, List.of());
        assertThat(RequestPlanner.json(list, "POST")).isEqualTo("[]");
        assertThat(RequestPlanner.json(new RequestBodyShape("String", null, true, false, List.of()), "POST")).isEqualTo("\"test\"");
        assertThat(RequestPlanner.jsonContentType("application/xml, application/vnd.acme+json")).isEqualTo("application/vnd.acme+json");
        assertThat(Samples.quote("a\"b\\c\n")).isEqualTo("\"a\\\"b\\\\c\\n\"");
        assertThat(Samples.json("Optional<Integer>", false)).isEqualTo("1");
    }

    @Test
    void authHeadersAreValidatedWithoutEchoingTheirValue() {
        assertThat(Headers.isAllowedName("Authorization")).isTrue();
        assertThat(Headers.isAllowedName("X-Api-Key")).isTrue();
        assertThat(Headers.isAllowedName("Host")).isFalse();
        assertThat(Headers.isAllowedName("Bad Name")).isFalse();
        assertThat(Headers.isAllowedValue("Bearer abc")).isTrue();
        assertThat(Headers.isAllowedValue("Bearer abc\r\nX-Evil: 1")).isFalse();
        assertThat(new dev.codeatlas.testing.api.TestingViews.AuthHeader("Authorization", "secret").toString())
                .doesNotContain("secret");
    }

    // ================================================================== fixtures

    static String reason(RequestShape shape) {
        Plan plan = RequestPlanner.plan(shape, TARGET, true);
        assertThat(plan).isInstanceOf(Skip.class);
        return ((Skip) plan).reason();
    }

    static Send send(RequestShape shape, boolean writes) {
        Plan plan = RequestPlanner.plan(shape, TARGET, writes);
        assertThat(plan).isInstanceOf(Send.class);
        return (Send) plan;
    }

    static RequestBodyShape body() {
        return new RequestBodyShape("Owner", null, true, true, List.of(
                new BodyField("id", "Long", false), new BodyField("name", "String", true), new BodyField("age", "int", false),
                new BodyField("tags", "List<String>", false), new BodyField("owner", "Person", true),
                new BodyField("nick", "Nickname", false)));
    }

    static RequestParameter param(String name, ParameterLocation in, String type, boolean required) {
        return new RequestParameter(name, in, type, required, null, name);
    }

    static RequestShape shape(String method, String path, String consumes, RequestBodyShape body, RequestParameter... params) {
        NodeSummary handler = new NodeSummary(2, "method:H#h()", "METHOD", "h", "H#h()", 1L, 0, false, null, null, null);
        EndpointView endpoint = new EndpointView(9, method, path, path.contains("{?"), consumes, null, handler,
                new NodeRef(1, "type:H", "CLASS", "H"));
        return new RequestShape(endpoint, List.of(params), body, List.of());
    }
}
