package com.lw.modularmachine.architecture;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.Test;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
                        "com.lw.modularmachine.api.client..",
                        "com.lw.modularmachine.client..",
                        "net.minecraft.client..",
                        "net.neoforged.neoforge.client..")
                .allowEmptyShould(false).check(ArchitectureClasses.mainClasses());
    }

    @Test
    void menusAndRegistriesMustNotDependOnClientApi() {
        noClasses().that().resideInAnyPackage("com.lw.modularmachine.menu..", "com.lw.modularmachine.registry..")
                .should().dependOnClassesThat().resideInAPackage("com.lw.modularmachine.api.client..")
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

    @Test
    void hatchApiPublicSignaturesMustNotExposeInternalImplementationTypes() {
        assertPublicApiSignatures("com.lw.modularmachine.api.hatch", "Expected public types in com.lw.modularmachine.api.hatch");
    }

    @Test
    void clientGuiApiPublicSignaturesMustNotExposeInternalImplementationTypes() {
        assertPublicApiSignatures("com.lw.modularmachine.api.client.gui", "Expected public types in com.lw.modularmachine.api.client.gui");
    }

    private static void assertPublicApiSignatures(String packageName, String expectedTypes) {
        var apiTypes = ArchitectureClasses.mainClasses().stream()
                .filter(type -> type.getPackageName().equals(packageName) || type.getPackageName().startsWith(packageName + "."))
                .map(type -> type.getName())
                .filter(typeName -> Modifier.isPublic(load(typeName).getModifiers()))
                .toList();
        assertTrue(!apiTypes.isEmpty(), expectedTypes);
        for (String typeName : apiTypes) {
            Class<?> type = load(typeName);
            var violations = new HashSet<String>();
            inspect(type, type.getGenericSuperclass(), violations);
            for (var implemented : type.getGenericInterfaces()) {
                inspect(type, implemented, violations);
            }
            for (var variable : type.getTypeParameters()) {
                inspect(type, variable, violations);
            }
            for (var field : type.getFields()) {
                inspect(type, field.getGenericType(), violations);
            }
            for (var constructor : type.getConstructors()) {
                for (var parameter : constructor.getGenericParameterTypes()) {
                    inspect(type, parameter, violations);
                }
                for (var exception : constructor.getGenericExceptionTypes()) {
                    inspect(type, exception, violations);
                }
                for (var variable : constructor.getTypeParameters()) {
                    inspect(type, variable, violations);
                }
            }
            for (var method : type.getMethods()) {
                inspect(type, method.getGenericReturnType(), violations);
                for (var parameter : method.getGenericParameterTypes()) {
                    inspect(type, parameter, violations);
                }
                for (var exception : method.getGenericExceptionTypes()) {
                    inspect(type, exception, violations);
                }
                for (var variable : method.getTypeParameters()) {
                    inspect(type, variable, violations);
                }
            }
            if (type.isRecord()) {
                for (RecordComponent component : type.getRecordComponents()) {
                    inspect(type, component.getGenericType(), violations);
                }
            }
            assertTrue(violations.isEmpty(), () -> typeName + " exposes internal types " + violations);
        }
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName(name, false, PublicApiBoundaryTest.class.getClassLoader());
        } catch (ClassNotFoundException exception) {
            throw new AssertionError("Could not load public API type " + name, exception);
        }
    }

    private static void inspect(Class<?> owner, Type type, Set<String> violations) {
        Deque<Type> pending = new ArrayDeque<>();
        Set<Type> visited = new HashSet<>();
        if (type == null) {
            return;
        }
        pending.add(type);
        while (!pending.isEmpty()) {
            Type next = pending.removeFirst();
            if (!visited.add(next)) {
                continue;
            }
            if (next instanceof Class<?> raw) {
                if (raw.isArray()) {
                    pending.add(raw.getComponentType());
                } else if (isForbidden(raw.getName()) || owner.getPackageName().startsWith("com.lw.modularmachine.api.client.gui") && !allowedGuiType(raw)) {
                    violations.add(owner.getName() + " -> " + raw.getName());
                }
            } else if (next instanceof ParameterizedType parameterized) {
                pending.add(parameterized.getRawType());
                if (parameterized.getOwnerType() != null) {
                    pending.add(parameterized.getOwnerType());
                }
                for (var argument : parameterized.getActualTypeArguments()) {
                    pending.add(argument);
                }
            } else if (next instanceof WildcardType wildcard) {
                for (var bound : wildcard.getUpperBounds()) {
                    pending.add(bound);
                }
                for (var bound : wildcard.getLowerBounds()) {
                    pending.add(bound);
                }
            } else if (next instanceof TypeVariable<?> variable) {
                for (var bound : variable.getBounds()) {
                    pending.add(bound);
                }
            } else if (next instanceof GenericArrayType array) {
                pending.add(array.getGenericComponentType());
            }
        }
    }

    private static boolean allowedGuiType(Class<?> type) {
        String name = type.getName();
        return type.isPrimitive() || name.startsWith("java.") || name.startsWith("com.lw.modularmachine.api.client.gui.") || Set.of("net.minecraft.client.gui.GuiGraphics", "net.minecraft.client.gui.Font", "net.minecraft.client.gui.navigation.ScreenRectangle",
                "net.minecraft.network.chat.Component", "net.minecraft.resources.ResourceLocation").contains(name);
    }

    private static boolean isForbidden(String name) {
        String root = "com.lw.modularmachine.";
        for (String segment : new String[] {
                "block.", "blockentity.", "machine.", "menu.", "client.", "registry.", "integration.", "storage." }) {
            if (name.startsWith(root + segment)) {
                return true;
            }
        }
        return false;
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
