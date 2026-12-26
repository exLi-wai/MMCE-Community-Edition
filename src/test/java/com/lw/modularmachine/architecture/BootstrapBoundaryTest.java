package com.lw.modularmachine.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class BootstrapBoundaryTest {

    private static final List<String> EXPLICIT_BOOTSTRAP_HELPERS = List.of(
            "com.lw.modularmachine.ModularMachineClient",
            "com.lw.modularmachine.client.registration.ClientBootstrap",
            "com.lw.modularmachine.client.registration.ClientRenderRegistration",
            "com.lw.modularmachine.client.registration.ClientScreenRegistration",
            "com.lw.modularmachine.client.network.ClientPayloadReceivers",
            "com.lw.modularmachine.registry.MachineBootstrap",
            "com.lw.modularmachine.integration.MachineIntegrations");

    @Test
    void explicitBootstrapHelpersMustExist() {
        JavaClasses classes = ArchitectureClasses.mainClasses();
        for (String className : EXPLICIT_BOOTSTRAP_HELPERS) {
            assertTrue(classes.contain(className), "Expected bootstrap helper missing: " + className);
        }
    }

    @Test
    void mainClassesMustNotUseAutomaticEventBusSubscribers() {
        noClasses().should().beAnnotatedWith("net.neoforged.fml.common.EventBusSubscriber")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    @Test
    void explicitBootstrapHelpersMustNotAutoSubscribeToEventBuses() {
        JavaClasses classes = ArchitectureClasses.mainClasses();
        noClasses().that().haveNameMatching(bootstrapNameRegex()).should()
                .beAnnotatedWith("net.neoforged.fml.common.EventBusSubscriber").allowEmptyShould(false).check(classes);

        noMethods().that().areDeclaredInClassesThat().haveNameMatching(bootstrapNameRegex()).should()
                .beAnnotatedWith("net.neoforged.bus.api.SubscribeEvent").allowEmptyShould(false).check(classes);
    }

    private static String bootstrapNameRegex() {
        return "^(?:" + String
                .join("|", EXPLICIT_BOOTSTRAP_HELPERS.stream().map(name -> name.replace(".", "\\.")).toList()) + ")$";
    }
}
