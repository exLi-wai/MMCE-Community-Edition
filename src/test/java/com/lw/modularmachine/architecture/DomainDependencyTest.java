package com.lw.modularmachine.architecture;

import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

final class DomainDependencyTest {

    @Test
    void hatchDeclarationsAreIndependentOfRuntimeBindings() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.api.hatch..")
                .and().doNotHaveSimpleName("HatchRegistration")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.lw.modularmachine.machine..", "com.lw.modularmachine.block..",
                        "com.lw.modularmachine.blockentity..", "com.lw.modularmachine.integration..",
                        "com.lw.modularmachine.menu..", "com.lw.modularmachine.client..",
                        "com.lw.modularmachine.registry..", "com.lw.modularmachine.config..",
                        "net.minecraft.client..", "net.neoforged.neoforge..")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
        noClasses().that().haveSimpleName("HatchSpec")
                .should().dependOnClassesThat().haveNameMatching(
                        ".*[.](HatchResourceAccess|ResourceTypeRegistry|ChemicalPlatform|FluidUtil|ResourceHatchComponent)(?:[$].*)?")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
        noClasses().that().haveSimpleName("MachineHatchBlockEntity")
                .should().dependOnClassesThat().haveSimpleName("ItemStorageComponent")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    @Test
    void hatchEntrypointsCannotBypassResourceAdapters() {
        noClasses().that().haveSimpleName("MachineHatchBlock")
                .or().haveSimpleName("MachinePayloadActions")
                .or().haveSimpleName("MachineStatusSnapshots")
                .or().haveSimpleName("HatchMenuModules")
                .or().haveSimpleName("HatchUiActions")
                .should().dependOnClassesThat().haveNameMatching(
                        ".*[.](ChemicalPlatform|FluidUtil|TransactionalItemStackHandler|(?:Fluid|Chemical|Item|Energy)StorageComponent)(?:[$].*)?")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    @Test
    void serverDomainsMustNotDependOnClientPackages() {
        noClasses().that().resideInAnyPackage("com.lw.modularmachine.machine..", "com.lw.modularmachine.storage..").should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "com.lw.modularmachine.client..",
                        "net.minecraft.client..",
                        "net.neoforged.neoforge.client..")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    @Test
    void storageMustNotDependOnMachineBlockEntityOrItemDomains() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.storage..").should().dependOnClassesThat()
                .resideInAnyPackage(
                        "com.lw.modularmachine.machine..",
                        "com.lw.modularmachine.blockentity..",
                        "com.lw.modularmachine.item..",
                        "com.lw.modularmachine.integration..",
                        "appeng..",
                        "mekanism..",
                        "dev.latvian..")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    @Test
    void sharedUpgradesMustNotDependOnFactoryImplementation() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.machine.upgrade..").should().dependOnClassesThat()
                .resideInAPackage("com.lw.modularmachine.machine.factory..").allowEmptyShould(false)
                .check(ArchitectureClasses.mainClasses());
    }
}
