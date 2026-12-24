package com.lw.modularmachine.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

final class ArchitectureClasses {

    static final String ROOT_PACKAGE = "com.lw.modularmachine";
    private static final JavaClasses MAIN_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages(ROOT_PACKAGE);

    private ArchitectureClasses() {}

    static JavaClasses mainClasses() {
        return MAIN_CLASSES;
    }
}
