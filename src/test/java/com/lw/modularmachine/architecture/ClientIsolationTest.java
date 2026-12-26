package com.lw.modularmachine.architecture;

import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

final class ClientIsolationTest {

    @Test
    void menusMustNotDependOnClientPackages() {
        noClasses().that().resideInAPackage("..menu..").should().dependOnClassesThat()
                .resideInAnyPackage("..client..", "..api.client..", "..util.client..")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    @Test
    void registryMustNotDependOnClientPackages() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.registry..").should().dependOnClassesThat()
                .resideInAPackage("..client..").allowEmptyShould(false)
                .check(ArchitectureClasses.mainClasses());
    }

    @Test
    void sharedClientRecipesMustNotDependOnRecipeViewerImplementations() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.client.recipe..").should().dependOnClassesThat()
                .resideInAnyPackage("com.lw.modularmachine.integration.jei..", "com.lw.modularmachine.integration.emi..")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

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

    @Test
    void networkMustNotDependOnClientPackages() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.network..").should().dependOnClassesThat()
                .resideInAnyPackage("..client..", "..api.client..", "..util.client..")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }
}
