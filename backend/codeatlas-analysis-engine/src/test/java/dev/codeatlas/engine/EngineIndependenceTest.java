package dev.codeatlas.engine;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** The engine must stay a plain library: reusable from a CLI, CI plugin or test without a container. */
@AnalyzeClasses(packages = "dev.codeatlas.engine", importOptions = ImportOption.DoNotIncludeTests.class)
class EngineIndependenceTest {

    @ArchTest
    static final ArchRule noFrameworkOrPersistence = noClasses()
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework..", "jakarta.persistence..", "java.sql..", "javax.sql..",
                    "dev.codeatlas.identity..", "dev.codeatlas.projects..", "dev.codeatlas.shared..")
            .allowEmptyShould(true);
}
