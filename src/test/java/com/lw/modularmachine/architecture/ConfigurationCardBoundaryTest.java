package com.lw.modularmachine.architecture;

import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

final class ConfigurationCardBoundaryTest {

    @Test
    void sharedCardCodeCannotSelectBusinessImplementations() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.machine.configuration..")
                .or().haveFullyQualifiedName("com.lw.modularmachine.item.ConfigurationCardItem")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.lw.modularmachine.blockentity.*..",
                        "com.lw.modularmachine.machine.factory..",
                        "com.lw.modularmachine.machine.component..",
                        "com.lw.modularmachine.machine.network.pattern..",
                        "com.lw.modularmachine.machine.parallel..",
                        "com.lw.modularmachine.machine.recipe.routing..",
                        "com.lw.modularmachine.client..",
                        "net.minecraft.client..")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    @Test
    void snapshotsAndBlockEntitiesCannotCallTheCardService() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.blockentity..")
                .or().haveSimpleNameEndingWith("ConfigurationData")
                .or().haveSimpleName("ResourceHatchComponent")
                .or().haveSimpleName("HatchCardConfiguration")
                .or().haveSimpleName("HatchInputGroup")
                .or().haveSimpleName("FactoryThreadConfiguration")
                .should().dependOnClassesThat().haveFullyQualifiedName(
                        "com.lw.modularmachine.machine.configuration.ConfigurationCardService")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    @Test
    void assemblyAndHatchHostsDoNotDispatchBusinessSnapshots() {
        noClasses().that().haveSimpleName("MMBaseBlockEntity")
                .or().haveSimpleName("ResourceHatchHost")
                .or().haveSimpleName("NetworkHatchBlockEntity")
                .or().haveSimpleName("MachineHatchBlockEntity")
                .or().haveSimpleName("FactoryControllerBlockEntity")
                .should().dependOnClassesThat().haveNameMatching(".*[.][^.]+ConfigurationData")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }
}
