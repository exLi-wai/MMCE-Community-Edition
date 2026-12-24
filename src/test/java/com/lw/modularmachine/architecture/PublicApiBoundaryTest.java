package com.lw.modularmachine.architecture;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

final class PublicApiBoundaryTest {

    private static final DescribedPredicate<JavaClass> FORBIDDEN_CONTROLLER_SIGNATURE_TYPE = new DescribedPredicate<>(
            "be an internal controller or structure implementation type") {

        @Override
        public boolean test(JavaClass input) {
            String name = input.getName();

            return name.endsWith(".MachineControllerBlockEntity") || name.endsWith(".FactoryControllerBlockEntity") || name.endsWith(".StructureSubject");
        }
    };

    @Test
    void publicApiMustNotDependOnIntegrationImplementations() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.api..").should().dependOnClassesThat()
                .resideInAnyPackage("com.lw.modularmachine.integration..", "appeng..", "mekanism..").allowEmptyShould(false)
                .check(ArchitectureClasses.mainClasses());
    }

    @Test
    void nonClientPublicApiMustNotDependOnClientPackages() {
        noClasses().that().resideInAPackage("com.lw.modularmachine.api..").and()
                .resideOutsideOfPackage("com.lw.modularmachine.api.client..").should().dependOnClassesThat()
                .resideInAnyPackage(
                        "com.lw.modularmachine.client..",
                        "net.minecraft.client..",
                        "net.neoforged.neoforge.client..")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    @Test
    void publicStateValuesMustNotDependOnImplementationPackages() {
        noClasses().that().haveFullyQualifiedName("com.lw.modularmachine.api.recipe.RecipeRunState").or()
                .haveFullyQualifiedName("com.lw.modularmachine.api.recipe.RecipeRunStatus").or()
                .haveFullyQualifiedName("com.lw.modularmachine.api.controller.VerificationState").or()
                .haveFullyQualifiedName("com.lw.modularmachine.api.controller.VerificationFailure").should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "com.lw.modularmachine.machine..",
                        "com.lw.modularmachine.blockentity..",
                        "com.lw.modularmachine.integration..",
                        "com.lw.modularmachine.registry..",
                        "com.lw.modularmachine.storage..")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    @Test
    void machineControllerApiMustNotExposeInternalImplementationTypesInPublicSignatures() {
        methods().that().areDeclaredIn("com.lw.modularmachine.api.controller.MachineControllerApi").and().arePublic()
                .should(notExposeForbiddenTypesInSignature()).allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    private static ArchCondition<JavaMethod> notExposeForbiddenTypesInSignature() {
        return new ArchCondition<>("not expose internal controller implementation types in public signature") {

            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                if (FORBIDDEN_CONTROLLER_SIGNATURE_TYPE.test(method.getRawReturnType())) {
                    events.add(
                            SimpleConditionEvent
                                    .violated(method, method.getFullName() + " returns " + method.getRawReturnType().getName()));
                }
                for (JavaClass parameterType : method.getRawParameterTypes()) {
                    if (FORBIDDEN_CONTROLLER_SIGNATURE_TYPE.test(parameterType)) {
                        events.add(
                                SimpleConditionEvent.violated(method, method.getFullName() + " accepts " + parameterType.getName()));
                    }
                }
            }
        };
    }
}
