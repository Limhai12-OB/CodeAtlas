package dev.codeatlas.engine.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codeatlas.engine.common.AnalysisCancelledException;
import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.engine.common.ProgressListener;
import dev.codeatlas.engine.inventory.ProjectInventory.BuildSystem;
import dev.codeatlas.engine.inventory.ProjectInventory.FileKind;
import dev.codeatlas.engine.inventory.ProjectInventory.ModuleInfo;
import dev.codeatlas.engine.inventory.ProjectInventory.SkippedFile;
import dev.codeatlas.engine.inventory.ProjectInventory.SourceRoot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InventoryScannerTest {

    @TempDir
    Path root;

    private final InventoryScanner scanner = new InventoryScanner(InventoryConfig.defaults());

    @Test
    void mavenMultiModuleProject() throws IOException {
        write("pom.xml", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <artifactId>shop-parent</artifactId>
                  <modules><module>order-service</module><module>common</module></modules>
                </project>""");
        write("order-service/pom.xml", "<project><parent><artifactId>shop-parent</artifactId></parent>"
                + "<artifactId>order-service</artifactId></project>");
        write("order-service/src/main/java/com/acme/order/OrderService.java", "class OrderService {}");
        write("order-service/src/main/java/com/acme/order/OrderController.java", "class OrderController {}");
        write("order-service/src/main/resources/application.yml", "server.port: 8080");
        write("order-service/src/test/java/com/acme/order/OrderServiceTest.java", "class OrderServiceTest {}");
        write("order-service/src/integrationTest/java/com/acme/order/OrderIT.java", "class OrderIT {}");
        write("common/pom.xml", "<project><artifactId>common</artifactId></project>");
        write("common/src/main/java/com/acme/common/Money.java", "record Money() {}");
        write("README.md", "# Shop");

        ProjectInventory inv = scan();

        assertThat(inv.buildSystem()).isEqualTo(BuildSystem.MAVEN);
        assertThat(inv.modules()).extracting(ModuleInfo::name, ModuleInfo::path, ModuleInfo::parentPath)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("shop-parent", "", null),
                        org.assertj.core.groups.Tuple.tuple("common", "common", ""),
                        org.assertj.core.groups.Tuple.tuple("order-service", "order-service", ""));
        assertThat(inv.modules().get(0).declaredModules()).containsExactly("order-service", "common");

        assertThat(inv.count(FileKind.SOURCE, "Java")).isEqualTo(3);
        assertThat(inv.count(FileKind.TEST_SOURCE, "Java")).isEqualTo(2);
        assertThat(inv.sourceRoots()).extracting(SourceRoot::path, SourceRoot::modulePath, SourceRoot::test)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("common/src/main/java", "common", false),
                        org.assertj.core.groups.Tuple.tuple("order-service/src/integrationTest/java", "order-service", true),
                        org.assertj.core.groups.Tuple.tuple("order-service/src/main/java", "order-service", false),
                        org.assertj.core.groups.Tuple.tuple("order-service/src/test/java", "order-service", true));
        assertThat(kindOf(inv, "order-service/src/main/resources/application.yml")).isEqualTo(FileKind.RESOURCE);
        assertThat(kindOf(inv, "README.md")).isEqualTo(FileKind.DOCUMENTATION);
        assertThat(kindOf(inv, "pom.xml")).isEqualTo(FileKind.BUILD);
    }

    @Test
    void gradleSettingsProvideRootNameAndIncludes() throws IOException {
        write("settings.gradle.kts", """
                rootProject.name = "inventory"
                include("api", "core")
                include(":worker")
                """);
        write("build.gradle.kts", "plugins { java }");
        write("api/build.gradle.kts", "");
        write("api/src/main/kotlin/Api.kt", "class Api");
        write("core/build.gradle", "");
        write("core/src/main/java/Core.java", "class Core {}");

        ProjectInventory inv = scan();

        assertThat(inv.buildSystem()).isEqualTo(BuildSystem.GRADLE);
        ModuleInfo rootModule = inv.modules().get(0);
        assertThat(rootModule.name()).isEqualTo("inventory");
        assertThat(rootModule.buildFile()).isEqualTo("build.gradle.kts");
        assertThat(rootModule.declaredModules()).containsExactly("api", "core", ":worker");
        assertThat(inv.sourceRoots()).extracting(SourceRoot::path, SourceRoot::language)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("api/src/main/kotlin", "Kotlin"),
                        org.assertj.core.groups.Tuple.tuple("core/src/main/java", "Java"));
    }

    @Test
    void excludesBuildOutputVcsAndDependencyDirectories() throws IOException {
        write("src/main/java/App.java", "class App {}");
        write("target/classes/App.class", "x");
        write("target/generated-sources/Gen.java", "class Gen {}");
        write(".git/HEAD", "ref: refs/heads/main");
        write("node_modules/lib/index.js", "x");
        write("frontend/node_modules/lib/index.js", "x");
        write(".idea/workspace.xml", "x");

        ProjectInventory inv = scan();

        assertThat(inv.files()).extracting(ProjectInventory.InventoryFile::path).containsExactly("src/main/java/App.java");
        assertThat(inv.excludedDirectories())
                .containsExactly(".git", ".idea", "frontend/node_modules", "node_modules", "target");
        assertThat(inv.buildSystem()).isEqualTo(BuildSystem.NONE);
    }

    @Test
    void symlinksAreRecordedButNeverFollowed() throws IOException {
        Path outside = Files.createTempDirectory("outside");
        Files.writeString(outside.resolve("Secret.java"), "class Secret {}");
        write("src/main/java/App.java", "class App {}");
        Files.createSymbolicLink(root.resolve("src/main/java/linked-dir"), outside);
        Files.createSymbolicLink(root.resolve("src/main/java/Linked.java"), outside.resolve("Secret.java"));

        ProjectInventory inv = scan();

        assertThat(inv.files()).extracting(ProjectInventory.InventoryFile::path).containsExactly("src/main/java/App.java");
        assertThat(inv.skippedFiles()).extracting(SkippedFile::path, SkippedFile::reason).containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple("src/main/java/Linked.java", SkippedFile.Reason.SYMLINK),
                org.assertj.core.groups.Tuple.tuple("src/main/java/linked-dir", SkippedFile.Reason.SYMLINK));
    }

    @Test
    void oversizedSourceFilesAreSkippedButBinariesAreCounted() throws IOException {
        InventoryScanner small = new InventoryScanner(
                new InventoryConfig(1000, 100, 64, InventoryConfig.DEFAULT_EXCLUDED_DIRS));
        write("src/main/java/Huge.java", "x".repeat(101));
        write("src/main/java/Ok.java", "class Ok {}");
        write("lib/vendor.jar", "x".repeat(500));

        ProjectInventory inv = small.scan(root, ProgressListener.NONE, CancellationToken.NONE);

        assertThat(inv.skippedFiles()).singleElement().satisfies(s -> {
            assertThat(s.path()).isEqualTo("src/main/java/Huge.java");
            assertThat(s.reason()).isEqualTo(SkippedFile.Reason.TOO_LARGE);
            assertThat(s.sizeBytes()).isEqualTo(101);
        });
        assertThat(kindOf(inv, "lib/vendor.jar")).isEqualTo(FileKind.BINARY);
        assertThat(kindOf(inv, "src/main/java/Ok.java")).isEqualTo(FileKind.SOURCE);
    }

    @Test
    void failsClearlyWhenFileLimitIsExceeded() throws IOException {
        InventoryScanner tiny = new InventoryScanner(new InventoryConfig(3, 1000, 64, Set.of()));
        for (int i = 0; i < 4; i++) {
            write("f" + i + ".txt", "x");
        }
        assertThatThrownBy(() -> tiny.scan(root, ProgressListener.NONE, CancellationToken.NONE))
                .isInstanceOf(InventoryLimitExceededException.class)
                .hasMessageContaining("more than 3 files");
    }

    @Test
    void stopsWhenCancelled() throws IOException {
        for (int i = 0; i < 200; i++) {
            write("src/F" + i + ".java", "class F {}");
        }
        AtomicInteger checks = new AtomicInteger();
        CancellationToken cancelAfterFirstCheck = () -> checks.incrementAndGet() > 1;

        assertThatThrownBy(() -> scanner.scan(root, ProgressListener.NONE, cancelAfterFirstCheck))
                .isInstanceOf(AnalysisCancelledException.class);
    }

    @Test
    void reportsProgress() throws IOException {
        for (int i = 0; i < 1200; i++) {
            write("src/F" + i + ".java", "");
        }
        AtomicInteger calls = new AtomicInteger();
        scanner.scan(root, (done, total, message) -> calls.incrementAndGet(), CancellationToken.NONE);
        assertThat(calls.get()).isGreaterThanOrEqualTo(3); // every 500 files + final
    }

    @Test
    void maliciousPomWithExternalEntityIsNotResolved() throws IOException {
        Path secret = Files.createTempFile("secret", ".txt");
        Files.writeString(secret, "TOP-SECRET");
        write("pom.xml", """
                <?xml version="1.0"?>
                <!DOCTYPE project [<!ENTITY xxe SYSTEM "%s">]>
                <project><artifactId>&xxe;</artifactId></project>""".formatted(secret.toUri()));

        ProjectInventory inv = scan();

        assertThat(inv.modules()).singleElement().satisfies(m -> {
            assertThat(m.name()).doesNotContain("TOP-SECRET").isEqualTo(root.toRealPath().getFileName().toString());
        });
    }

    @Test
    void outputIsDeterministic() throws IOException {
        write("b/B.java", "");
        write("a/A.java", "");
        write("c/pom.xml", "<project><artifactId>c</artifactId></project>");
        assertThat(scan()).isEqualTo(scan());
    }

    private ProjectInventory scan() throws IOException {
        return scanner.scan(root, ProgressListener.NONE, CancellationToken.NONE);
    }

    private FileKind kindOf(ProjectInventory inv, String path) {
        return inv.files().stream().filter(f -> f.path().equals(path)).findFirst().orElseThrow().kind();
    }

    private void write(String rel, String content) throws IOException {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
    }
}
