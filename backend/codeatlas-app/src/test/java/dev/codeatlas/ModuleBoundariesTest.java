package dev.codeatlas;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.util.List;

/**
 * Enforces the modular-monolith rules from docs/01-architecture.md:
 * a module's {@code internal} and {@code web} packages are private to that module,
 * and {@code shared} depends on no feature module.
 */
@AnalyzeClasses(packages = "dev.codeatlas", importOptions = ImportOption.DoNotIncludeTests.class)
class ModuleBoundariesTest {

    /** Add each new feature module here as it is created. */
    static final List<String> MODULES = List.of("identity", "projects", "ingestion", "analysis", "graph", "insights", "assistant",
            "testing");

    @ArchTest
    void internalsArePrivateToTheirModule(JavaClasses classes) {
        for (String module : MODULES) {
            String base = "dev.codeatlas." + module;
            noClasses().that().resideOutsideOfPackage(base + "..")
                    .should().dependOnClassesThat().resideInAnyPackage(base + ".internal..", base + ".web..")
                    .because(module + " internals are only reachable through " + base + ".api")
                    .check(classes);
        }
    }

    @ArchTest
    static final ArchRule sharedDependsOnNoFeatureModule = noClasses()
            .that().resideInAPackage("dev.codeatlas.shared..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    MODULES.stream().map(m -> "dev.codeatlas." + m + "..").toArray(String[]::new));

    @ArchTest
    static final ArchRule apiPackagesDoNotExposePersistence = noClasses()
            .that().resideInAPackage("..api..")
            .should().dependOnClassesThat().resideInAPackage("jakarta.persistence..");
}
