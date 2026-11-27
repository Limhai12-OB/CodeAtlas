package dev.codeatlas.engine.java;

import static dev.codeatlas.engine.java.Fixtures.edge;
import static dev.codeatlas.engine.java.Fixtures.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codeatlas.engine.common.AnalysisCancelledException;
import dev.codeatlas.engine.common.AnalysisListener;
import dev.codeatlas.engine.common.ProgressListener;
import dev.codeatlas.engine.inventory.InventoryConfig;
import dev.codeatlas.engine.inventory.InventoryScanner;
import dev.codeatlas.engine.model.CodeEdge;
import dev.codeatlas.engine.model.CodeGraph;
import dev.codeatlas.engine.model.CodeNode;
import dev.codeatlas.engine.model.Diagnostic;
import dev.codeatlas.engine.model.EdgeKind;
import dev.codeatlas.engine.model.Evidence;
import dev.codeatlas.engine.model.NodeKind;
import dev.codeatlas.engine.model.Resolution;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class JavaAnalyzerTest {

    static final String P = "com.acme.shop.";
    static CodeGraph shop;

    @BeforeAll
    static void analyzeShop() {
        shop = Fixtures.analyze("shop");
    }

    static String type(String name) {
        return "type:" + P + name;
    }

    static CodeEdge calls(String source, String target) {
        return edge(shop, source, target, EdgeKind.CALLS)
                .orElseThrow(() -> new AssertionError("missing CALLS " + source + " -> " + target));
    }

    @Nested
    class Declarations {

        @Test
        void typesAreNestedUnderPackagesAndModules() {
            CodeNode order = node(shop, type("order.Order"));
            assertThat(order.kind()).isEqualTo(NodeKind.CLASS);
            assertThat(order.parentKey()).isEqualTo("package:" + P + "order@");
            assertThat(node(shop, "package:" + P + "order@").parentKey()).isEqualTo("module:.");
            assertThat(order.filePath()).isEqualTo("src/main/java/com/acme/shop/order/Order.java");
            assertThat(order.range().startLine()).isEqualTo(10);
            assertThat(order.attributes()).containsEntry("javadoc", "An order placed by a customer.").containsEntry("test", "false");
        }

        @Test
        void kindsCoverRecordsEnumsInterfacesAndNestedTypes() {
            assertThat(node(shop, type("common.Money")).kind()).isEqualTo(NodeKind.RECORD);
            assertThat(node(shop, type("order.OrderStatus")).kind()).isEqualTo(NodeKind.ENUM);
            assertThat(node(shop, type("order.OrderService")).kind()).isEqualTo(NodeKind.INTERFACE);
            CodeNode line = node(shop, type("order.Order.OrderLine"));
            assertThat(line.kind()).isEqualTo(NodeKind.RECORD);
            assertThat(line.parentKey()).isEqualTo(type("order.Order"));
        }

        @Test
        void membersHaveStableSignatureKeys() {
            CodeNode place = node(shop, "method:" + P + "order.OrderServiceImpl#place(" + P + "order.PlaceOrderCommand,boolean)");
            assertThat(place.kind()).isEqualTo(NodeKind.METHOD);
            assertThat(place.attributes()).containsEntry("signature",
                    "place(PlaceOrderCommand command, boolean express): Order");
            assertThat(node(shop, "ctor:" + P + "order.OrderNotFoundException#<init>(long)").kind())
                    .isEqualTo(NodeKind.CONSTRUCTOR);
            assertThat(node(shop, "field:" + P + "order.OrderStatus#PAID").attributes()).containsEntry("enumConstant", "true");
            assertThat(node(shop, "field:" + P + "common.Money#cents").attributes()).containsEntry("recordComponent", "true");
        }

        @Test
        void annotationsAreResolvedThroughImports() {
            assertThat(node(shop, type("order.Order")).annotations()).singleElement()
                    .satisfies(a -> assertThat(a.qualifiedName()).isEqualTo("jakarta.persistence.Entity"));
            assertThat(node(shop, type("web.OrderController")).annotations())
                    .anySatisfy(a -> {
                        assertThat(a.qualifiedName()).isEqualTo("org.springframework.web.bind.annotation.RequestMapping");
                        assertThat(a.attributes()).containsEntry("value", "\"/api/orders\"");
                    });
        }

        @Test
        void testSourcesAreMarked() {
            assertThat(node(shop, type("order.OrderServiceImplTest")).attributes()).containsEntry("test", "true");
        }
    }

    @Nested
    class TypeRelationships {

        @Test
        void inheritanceInsideTheRepository() {
            assertThat(edge(shop, type("order.Order"), type("common.AbstractEntity"), EdgeKind.EXTENDS))
                    .hasValueSatisfying(e -> assertThat(e.resolution()).isEqualTo(Resolution.RESOLVED));
            assertThat(edge(shop, type("order.OrderServiceImpl"), type("order.OrderService"), EdgeKind.IMPLEMENTS)).isPresent();
        }

        @Test
        void librarySupertypesAreExternalNodes() {
            String jpa = "external:org.springframework.data.jpa.repository.JpaRepository";
            assertThat(edge(shop, type("order.OrderRepository"), jpa, EdgeKind.EXTENDS))
                    .hasValueSatisfying(e -> assertThat(e.resolution()).isEqualTo(Resolution.EXTERNAL));
            assertThat(node(shop, jpa).kind()).isEqualTo(NodeKind.EXTERNAL);
            // Generic arguments of a library supertype still link to repository types.
            assertThat(edge(shop, type("order.OrderRepository"), type("order.Order"), EdgeKind.REFERENCES))
                    .hasValueSatisfying(e -> assertThat(e.evidence()).extracting(Evidence::origin).contains("generic-arg"));
        }

        @Test
        void referencesCarryEvidence() {
            CodeEdge ref = edge(shop, "field:" + P + "order.OrderServiceImpl#payments", type("payment.PaymentGateway"),
                    EdgeKind.REFERENCES).orElseThrow();
            assertThat(ref.evidence()).singleElement().isEqualTo(
                    new Evidence("src/main/java/com/acme/shop/order/OrderServiceImpl.java", 17, "field-type"));
        }

        @Test
        void staticAccessThroughATypeName() {
            assertThat(edge(shop, "method:" + P + "web.OrderController#place(" + P + "order.PlaceOrderCommand)",
                    type("common.Preconditions"), EdgeKind.REFERENCES))
                    .hasValueSatisfying(e -> assertThat(e.evidence()).extracting(Evidence::origin).contains("static-access"));
        }

        @Test
        void importsOfRepositoryAndLibraryTypes() {
            assertThat(edge(shop, type("web.OrderController"), type("order.OrderService"), EdgeKind.IMPORTS)).isPresent();
            assertThat(edge(shop, type("web.OrderController"), "external:org.springframework.http.ResponseEntity",
                    EdgeKind.IMPORTS)).isPresent();
            assertThat(shop.edges()).noneMatch(e -> e.targetKey().startsWith("external:java."));
        }

        @Test
        void singleLibraryWildcardImportIsInferred() {
            assertThat(edge(shop, "method:" + P + "payment.StripePaymentGateway#charge(" + P + "common.Money)",
                    "external:com.stripe.Charge", EdgeKind.REFERENCES))
                    .hasValueSatisfying(e -> assertThat(e.resolution()).isEqualTo(Resolution.INFERRED));
        }
    }

    @Nested
    class Calls {

        static final String PLACE = "method:" + P + "order.OrderServiceImpl#place(" + P + "order.PlaceOrderCommand,boolean)";

        @Test
        void interfaceCallResolvesToTheInterfaceMethod() {
            CodeEdge e = calls("method:" + P + "web.OrderController#place(" + P + "order.PlaceOrderCommand)",
                    "method:" + P + "order.OrderService#place(" + P + "order.PlaceOrderCommand)");
            assertThat(e.resolution()).isEqualTo(Resolution.RESOLVED);
            assertThat(e.evidence()).extracting(Evidence::line).containsExactly(26); // `orders.place(command)`
        }

        @Test
        void overloadsAreDistinguished() {
            assertThat(calls("method:" + P + "order.OrderServiceImpl#place(" + P + "order.PlaceOrderCommand)", PLACE)
                    .resolution()).isEqualTo(Resolution.RESOLVED);
        }

        @Test
        void inheritedRepositoryMethodResolvesToItsDeclaration() {
            assertThat(calls(PLACE, "method:" + P + "common.AbstractEntity#getId()").resolution()).isEqualTo(Resolution.RESOLVED);
        }

        @Test
        void methodInheritedFromALibraryIsInferredToTheRepositoryType() {
            CodeEdge save = calls(PLACE, type("order.OrderRepository"));
            assertThat(save.resolution()).isEqualTo(Resolution.INFERRED);
            assertThat(save.attributes()).containsEntry("methods", "save");
        }

        @Test
        void staticImportedMethod() {
            assertThat(calls(PLACE, "method:" + P + "common.Preconditions#requireNonBlank(java.lang.String)")).isNotNull();
        }

        @Test
        void methodReferenceOnAVariable() {
            assertThat(calls(PLACE, "method:" + P + "order.Order#addLine(" + P + "order.Order.OrderLine)").evidence())
                    .extracting(Evidence::origin).containsExactly("method-reference");
        }

        @Test
        void lombokGetterIsInferredToItsType() {
            CodeEdge getter = calls("method:" + P + "shipping.ShippingService#ship(" + P + "order.Order," + P + "shipping.Parcel)",
                    type("shipping.Parcel"));
            assertThat(getter.resolution()).isEqualTo(Resolution.INFERRED);
            assertThat(getter.attributes()).containsEntry("methods", "getTrackingCode");
        }

        @Test
        void constructorsAndImplicitConstructors() {
            assertThat(calls("method:" + P + "web.OrderController#get(long)", "ctor:" + P + "order.OrderNotFoundException#<init>(long)"))
                    .isNotNull();
            assertThat(calls(PLACE, type("order.Order")).attributes()).containsEntry("methods", "<init>");
        }

        @Test
        void callsFromAnonymousClassesBelongToTheEnclosingMethod() {
            assertThat(calls("method:" + P + "legacy.LegacyAdapter#sync()", "method:" + P + "legacy.LegacyAdapter#helper()"))
                    .isNotNull();
        }

        @Test
        void libraryCallsBecomeExternalEdgesAndJdkCallsAreOnlyCounted() {
            assertThat(calls(PLACE, "external:org.slf4j.Logger").resolution()).isEqualTo(Resolution.EXTERNAL);
            assertThat(calls("field:" + P + "order.OrderServiceImpl#log", "external:org.slf4j.LoggerFactory")).isNotNull();
            assertThat(shop.calls().jdk()).isPositive();
        }

        @Test
        void unresolvableCallsAreReportedNotGuessed() {
            assertThat(shop.diagnostics()).filteredOn(d -> d.category() == Diagnostic.Category.UNRESOLVED_CALL)
                    .singleElement()
                    .satisfies(d -> {
                        assertThat(d.subject()).isEqualTo("UnknownHelper.doThing()");
                        assertThat(d.filePath()).endsWith("legacy/LegacyAdapter.java");
                        assertThat(d.line()).isEqualTo(6);
                    });
            assertThat(shop.calls().unresolved()).isEqualTo(1);
            assertThat(edgesTo("UnknownHelper")).isEmpty();
        }

        @Test
        void resultsOfLibraryInheritedMethodsContinueAsLibraryChains() {
            // repository.findById(id).map(...).filter(...).isPresent(): findById comes from Spring Data,
            // so map/filter/isPresent are provably library calls, not unresolved ones.
            String isPaid = "method:" + P + "order.OrderServiceImpl#isPaid(long)";
            assertThat(shop.diagnostics()).noneMatch(d -> d.subject() != null && d.subject().contains("findById"));
            assertThat(calls(isPaid, type("order.OrderRepository")).attributes()).containsEntry("methods", "findById");
            assertThat(edge(shop, isPaid, type("order.OrderStatus"), EdgeKind.REFERENCES)).isPresent();
        }

        @Test
        void callsOnLibraryResultsAreClassifiedOnlyWhenNoRepositoryMemberMatches() {
            // ResponseEntity.badRequest().build(): no repository method named build(), so provably library.
            assertThat(shop.diagnostics()).noneMatch(d -> d.subject() != null && d.subject().contains("build"));
        }

        private List<CodeEdge> edgesTo(String fragment) {
            return shop.edges().stream().filter(e -> e.targetKey().contains(fragment)).toList();
        }
    }

    @Nested
    class Robustness {

        @Test
        void syntaxErrorsAreDiagnosticsAndOtherFilesStillAnalyse() {
            CodeGraph broken = Fixtures.analyze("broken");
            assertThat(broken.filesWithErrors()).isEqualTo(1);
            assertThat(broken.diagnostics()).filteredOn(d -> d.category() == Diagnostic.Category.PARSE_ERROR)
                    .singleElement().satisfies(d -> {
                        assertThat(d.filePath()).endsWith("Broken.java");
                        assertThat(d.line()).isEqualTo(5);
                    });
            assertThat(node(broken, "type:com.acme.Good").kind()).isEqualTo(NodeKind.CLASS);
        }

        @Test
        void multiModuleSplitPackagesAndDuplicateTypes() {
            CodeGraph multi = Fixtures.analyze("multi");
            assertThat(node(multi, "package:com.acme.common@api").parentKey()).isEqualTo("module:api");
            assertThat(node(multi, "package:com.acme.common@client").parentKey()).isEqualTo("module:client");
            assertThat(multi.diagnostics()).anyMatch(d -> d.category() == Diagnostic.Category.DUPLICATE_TYPE);
            assertThat(edge(multi, "method:com.acme.client.Client#run()", "method:com.acme.api.Greeter#greet(java.lang.String)",
                    EdgeKind.CALLS)).isPresent();
        }

        @Test
        void reportsStagesAndHonoursCancellation() throws Exception {
            Path root = Fixtures.ROOT.resolve("shop").toRealPath();
            var inventory = new InventoryScanner(InventoryConfig.defaults()).scan(root, ProgressListener.NONE, () -> false);
            List<String> stages = new ArrayList<>();
            AnalysisListener listener = new AnalysisListener() {
                @Override
                public void stage(String stage) {
                    stages.add(stage);
                }

                @Override
                public void onProgress(long done, long total, String message) {
                }
            };
            new JavaAnalyzer(JavaAnalyzer.Config.defaults()).analyze(root, inventory, listener, () -> false);
            assertThat(stages).containsExactly("PARSE", "RESOLVE", "FRAMEWORKS");

            assertThatThrownBy(() -> new JavaAnalyzer(JavaAnalyzer.Config.defaults())
                    .analyze(root, inventory, AnalysisListener.NONE, () -> true))
                    .isInstanceOf(AnalysisCancelledException.class);
        }
    }
}
