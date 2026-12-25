package com.lw.modularmachine.architecture;

import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

final class IntegrationBoundaryTest {

    @Test
    void machineDomainMustNotDependOnThirdPartyModPackagesDirectly() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.machine..").should().dependOnClassesThat()
                .resideInAnyPackage("appeng..", "mekanism..", "dev.latvian..").allowEmptyShould(false)
                .check(ArchitectureClasses.mainClasses());
    }

    @Test
    void machineDomainMustNotAddNewDirectDependenciesOnIntegrationPackage() {
        // Baseline debt: HatchAutoTransfer (ExternalEnergyProtocols) and
        // WorldPoolResources (three pool access bridges).
        noClasses().that().resideInAPackage("com.lw.modularmachine.machine..").and()
                .doNotHaveFullyQualifiedName("com.lw.modularmachine.machine.component.HatchAutoTransfer").and()
                .doNotHaveFullyQualifiedName("com.lw.modularmachine.machine.recipe.resource.world.WorldPoolResources").should()
                .dependOnClassesThat().resideInAPackage("com.lw.modularmachine.integration..").allowEmptyShould(false)
                .check(ArchitectureClasses.mainClasses());
    }
}
