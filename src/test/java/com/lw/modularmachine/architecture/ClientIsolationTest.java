package com.lw.modularmachine.architecture;

import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

final class ClientIsolationTest {

    @Test
    void sharedClientPreviewMustNotDependOnIntegrationImplementations() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.client.preview..").should().dependOnClassesThat()
                .resideInAPackage("com.lw.modularmachine.integration..").allowEmptyShould(false)
                .check(ArchitectureClasses.mainClasses());
    }

    @Test
    void clientNetworkReceiversMustNotDependOnRecipeViewerImplementations() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.client.network..").should().dependOnClassesThat()
                .resideInAnyPackage("com.lw.modularmachine.integration.jei..", "com.lw.modularmachine.integration.emi..")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }
}
