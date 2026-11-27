package dev.codeatlas.engine.java;

import static dev.codeatlas.engine.java.Fixtures.edge;
import static dev.codeatlas.engine.java.Fixtures.node;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.engine.model.CodeEdge;
import dev.codeatlas.engine.model.CodeGraph;
import dev.codeatlas.engine.model.CodeNode;
import dev.codeatlas.engine.model.Diagnostic;
import dev.codeatlas.engine.model.EdgeKind;
import dev.codeatlas.engine.model.NodeKind;
import dev.codeatlas.engine.model.ParameterInfo;
import dev.codeatlas.engine.model.Resolution;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Spring detection on the {@code spring} fixture; expectations are read from the fixture sources. */
class SpringDetectorTest {

    static final String P = "com.acme.clinic.";
    static CodeGraph g;

    @BeforeAll
    static void analyze() {
        g = Fixtures.analyze("spring");
    }

    static String type(String name) {
        return "type:" + P + name;
    }

    static CodeEdge edgeOf(String source, String target, EdgeKind kind) {
        return edge(g, source, target, kind).orElseThrow(() -> new AssertionError("missing " + kind + " " + source + " -> " + target));
    }

    @Test
    void rolesComeFromStereotypesSpringDataAndCustomAnnotations() {
        assertThat(node(g, type("web.OwnerController")).attributes()).containsEntry("role", "CONTROLLER")
                .containsEntry("layer", "web").containsEntry("restController", "true");
        assertThat(node(g, type("web.LegacyOwnerController")).attributes()).containsEntry("role", "CONTROLLER")
                .doesNotContainKey("restController");
        assertThat(node(g, type("service.OwnerServiceImpl")).attribute("role")).isEqualTo("SERVICE");
        assertThat(node(g, type("service.AuditLog")).attribute("role")).isEqualTo("SERVICE"); // @DomainService is @Service
        assertThat(node(g, type("repo.OwnerRepository")).attributes()).containsEntry("role", "REPOSITORY")
                .containsEntry("layer", "persistence"); // extends JpaRepository, no annotation
        assertThat(node(g, type("domain.Pet")).attribute("layer")).isEqualTo("domain");
        assertThat(node(g, type("config.AppConfig")).attribute("role")).isEqualTo("CONFIGURATION");
        assertThat(node(g, type("ClinicApplication")).attribute("role")).isEqualTo("APPLICATION");
        assertThat(node(g, type("service.OwnerService")).attribute("role")).isNull(); // plain interface
    }

    @Test
    void injectionCoversConstructorsLombokFieldsSettersAndBeanMethods() {
        CodeEdge ctor = edgeOf(type("web.OwnerController"), type("service.OwnerService"), EdgeKind.INJECTS);
        assertThat(ctor.resolution()).isEqualTo(Resolution.RESOLVED);
        assertThat(ctor.evidence().getFirst().origin()).isEqualTo("injection:constructor");
        assertThat(ctor.evidence().getFirst().line()).isEqualTo(19);

        CodeEdge lombok = edgeOf(type("service.OwnerServiceImpl"), type("repo.OwnerRepository"), EdgeKind.INJECTS);
        assertThat(lombok.resolution()).isEqualTo(Resolution.INFERRED); // generated constructor is not in the source
        assertThat(lombok.attributes()).containsEntry("via", "repository");
        // Clock is a JDK type (counted, never an edge); the static and the non-final field are not constructor arguments
        assertThat(g.edges()).filteredOn(e -> e.kind() == EdgeKind.INJECTS && e.sourceKey().equals(type("service.OwnerServiceImpl")))
                .extracting(CodeEdge::targetKey).containsExactly(type("repo.OwnerRepository"));

        assertThat(edgeOf(type("service.AuditLog"), type("repo.OwnerRepository"), EdgeKind.INJECTS).evidence().getFirst().origin())
                .isEqualTo("injection:field");
        assertThat(edgeOf(type("service.AuditLog"), type("service.OwnerService"), EdgeKind.INJECTS).evidence().getFirst().origin())
                .isEqualTo("injection:method"); // @Autowired setter; the plain field is not injection

        assertThat(edgeOf(type("config.AppConfig"), type("service.OwnerService"), EdgeKind.INJECTS).attributes())
                .containsEntry("via", "ownerFacade");
        assertThat(node(g, "method:" + P + "config.AppConfig#clock()").attributes()).containsEntry("bean", "true");
    }

    @Test
    void endpointsCombineClassAndMethodMappingsWithConstants() {
        List<String> endpoints = g.nodes().stream().filter(n -> n.kind() == NodeKind.ENDPOINT).map(CodeNode::name).sorted().toList();
        assertThat(endpoints).containsExactly(
                "DELETE /api/owners/{?Paths.REMOVE}",
                "GET /api/owners",
                "GET /api/owners/ping",
                "GET /api/owners/{id}",
                "PATCH /api/owners/{id}",
                "POST /api/owners",
                "PUT /api/owners/{id}");

        CodeNode get = node(g, "endpoint:GET /api/owners/{id}");
        assertThat(get.attributes()).containsEntry("httpMethod", "GET").containsEntry("path", "/api/owners/{id}")
                .containsEntry("handler", "method:" + P + "web.OwnerController#get(long)")
                .containsEntry("responseBody", "true");
        assertThat(edgeOf("method:" + P + "web.OwnerController#get(long)", get.key(), EdgeKind.EXPOSES).resolution())
                .isEqualTo(Resolution.RESOLVED);
        assertThat(node(g, "endpoint:POST /api/owners").attribute("consumes")).isEqualTo("application/json");
        assertThat(node(g, "endpoint:GET /api/owners/ping").attribute("handler")).endsWith("LegacyOwnerController#ping()");
    }

    @Test
    void nonConstantPathsAndDuplicatesAreDiagnosedNotGuessed() {
        CodeNode dynamic = node(g, "endpoint:DELETE /api/owners/{?Paths.REMOVE}");
        assertThat(dynamic.attributes()).containsEntry("dynamicPath", "true");
        assertThat(g.diagnostics()).anyMatch(d -> d.category() == Diagnostic.Category.DYNAMIC_PATH && d.subject().equals("Paths.REMOVE"));

        // LegacyOwnerController ("/api/owners/" + "") and OwnerController.list() both map GET /api/owners
        assertThat(node(g, "endpoint:GET /api/owners").attribute("handler")).endsWith("LegacyOwnerController#list()");
        assertThat(g.diagnostics()).filteredOn(d -> d.category() == Diagnostic.Category.DUPLICATE_ENDPOINT)
                .singleElement().satisfies(d -> {
                    assertThat(d.subject()).isEqualTo("GET /api/owners");
                    assertThat(d.filePath()).endsWith("web/OwnerController.java");
                });
    }

    @Test
    void handlerParametersKeepTheirAnnotations() {
        List<ParameterInfo> params = node(g, "method:" + P + "web.OwnerController#create(" + P + "domain.Owner)").parameters();
        assertThat(params).singleElement().satisfies(p -> {
            assertThat(p.name()).isEqualTo("owner");
            assertThat(p.resolvedType()).isEqualTo(P + "domain.Owner");
            assertThat(p.annotations()).extracting(a -> a.name()).containsExactly("Valid", "RequestBody");
        });
        ParameterInfo id = node(g, "method:" + P + "web.OwnerController#update(long," + P + "domain.Owner)").parameters().getFirst();
        assertThat(id.annotations().getFirst().attributes()).containsEntry("value", "\"id\"");
    }

    @Test
    void entitiesMapToTablesAndAssociateWithEachOther() {
        CodeEdge owners = edgeOf(type("domain.Owner"), "table:owners", EdgeKind.MAPS_TO);
        assertThat(owners.resolution()).isEqualTo(Resolution.RESOLVED);
        assertThat(edgeOf(type("domain.Pet"), "table:pet", EdgeKind.MAPS_TO).resolution()).isEqualTo(Resolution.INFERRED);
        assertThat(node(g, type("domain.PetType")).attributes()).containsEntry("table", "pet_kind") // @Entity(name)
                .containsEntry("tableSource", "default naming (snake_case)");
        assertThat(node(g, "table:owners").kind()).isEqualTo(NodeKind.TABLE);

        assertThat(edgeOf(type("domain.Owner"), type("domain.Pet"), EdgeKind.ASSOCIATES).attributes().get("association"))
                .isEqualTo("pets: ONE_TO_MANY (mappedBy=\"owner\", cascade=CascadeType.ALL)");
        assertThat(edgeOf(type("domain.Pet"), type("domain.Owner"), EdgeKind.ASSOCIATES).attributes().get("association"))
                .isEqualTo("owner: MANY_TO_ONE");
        assertThat(edge(g, type("domain.Pet"), type("domain.PetType"), EdgeKind.ASSOCIATES)).isPresent();
    }

    @Test
    void snakeCaseFollowsSpringBootNaming() {
        assertThat(SpringDetector.snakeCase("PetType")).isEqualTo("pet_type");
        assertThat(SpringDetector.snakeCase("HTTPRequestLog")).isEqualTo("http_request_log");
        assertThat(SpringDetector.join("/api/owners/", "")).isEqualTo("/api/owners");
        assertThat(SpringDetector.join("", "")).isEqualTo("/");
    }
}
