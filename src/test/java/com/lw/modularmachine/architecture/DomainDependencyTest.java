package com.lw.modularmachine.architecture;

import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

final class DomainDependencyTest {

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
