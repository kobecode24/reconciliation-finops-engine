package com.finops.worker;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** Rules that a reviewer would otherwise have to remember. */
@AnalyzeClasses(packages = "com.finops.worker", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule modelCannotWrite = noClasses().that().resideInAPackage("..ai..")
            .should().dependOnClassesThat().resideInAnyPackage("..domain..", "..service..", "..storage..", "..workflow..", "org.springframework.kafka..")
            .orShould().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
            .because("the model only suggests. Whatever it says, a service checks it and a person decides");

    @ArchTest
    static final ArchRule matchingIsPure = classes().that().resideInAPackage("..matching..")
            .should().onlyDependOnClassesThat().resideInAnyPackage("..matching..", "java..", "org.apache.commons.text..", "jakarta.validation..")
            .because("the same input must always give the same matches, and the tests need no database");

    @ArchTest
    static final ArchRule parsersOnlyRead = noClasses().that().resideInAnyPackage("..parser..", "..pdf..")
            .should().dependOnClassesThat().resideInAnyPackage("..domain..", "..service..", "..storage..", "org.springframework.jdbc..")
            .because("they get files from strangers");

    @ArchTest
    static final ArchRule controllersSendNothing = noClasses().that().resideInAPackage("..controller..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework.kafka..", "io.temporal..")
            .because("events go through the outbox, so that they are stored together with the change");

    @ArchTest
    static final ArchRule lowerLayersKnowNothingOfTheUpperOnes = noClasses().that()
            .resideInAnyPackage("..matching..", "..parser..", "..pdf..", "..domain..", "..storage..", "..ai..")
            .should().dependOnClassesThat().resideInAnyPackage("..controller..", "..consumer..", "..workflow..", "..service..", "..report..");

    /** Workflow code is replayed, so the time and random numbers have to come from Temporal. */
    @ArchTest
    static final ArchRule workflowsAreDeterministic = noClasses().that().haveSimpleNameEndingWith("WorkflowImpl")
            .should().callMethod(java.time.Instant.class, "now").orShould().callMethod(java.time.LocalDate.class, "now")
            .orShould().callMethod(java.util.UUID.class, "randomUUID").orShould().callMethod(Thread.class, "sleep", long.class)
            .orShould().dependOnClassesThat().resideInAnyPackage("..service..", "..domain..", "org.springframework..");
}
