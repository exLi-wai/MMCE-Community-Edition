package com.lw.modularmachine.integration.kubejs.upgrade;

import com.lw.modularmachine.api.controller.ControllerOwnership;
import com.lw.modularmachine.api.controller.MachineEvents;
import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.upgrade.DynamicUpgrades;
import com.lw.modularmachine.api.upgrade.UpgradeEvents;
import com.lw.modularmachine.api.upgrade.UpgradeNotifications;
import com.lw.modularmachine.api.upgrade.UpgradeRecipeChecks;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.rhino.ContextFactory;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KubeJSUpgradeDeclarationsTest {

    @Test
    void invalidAndDuplicateCallbacksLeaveTheFirstAndLaterValidHandlers() {
        var registration = KubeJSUpgradeDeclarations.registration();
        UpgradeRecipeChecks.Checker first = (context, upgrade) -> UpgradeRecipeChecks.Decision.ALLOW;
        registration.recipeCheck("kubejs:test", first);
        registration.recipeCheck(null, (context, upgrade) -> UpgradeRecipeChecks.Decision.REJECT);
        registration.recipeCheck("kubejs:test", (context, upgrade) -> UpgradeRecipeChecks.Decision.REJECT);
        registration.recipeCheck("kubejs:later", first);

        assertEquals(
                Map.of(ResourceLocation.parse("kubejs:test"), first, ResourceLocation.parse("kubejs:later"), first),
                registration.snapshot().checks());
    }

    @Test
    void differentKindsCanShareOneCallbackId() {
        var registration = KubeJSUpgradeDeclarations.registration();
        var id = ResourceLocation.parse("kubejs:shared");
        registration.recipeCheck(id.toString(), (context, upgrade) -> UpgradeRecipeChecks.Decision.ALLOW);
        registration.lifecycle(id.toString(), (context, upgrade) -> {});

        var snapshot = registration.snapshot();
        assertTrue(snapshot.checks().containsKey(id));
        assertTrue(snapshot.events().containsKey(id));
    }

    @Test
    void fixedUpgradeBuilderIsCapturedInTheScriptSnapshot() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:amethyst_shard", "kubejs:test_parallel").parallelAdd(2)
                .component("minecraft:custom_name", "Test upgrade").componentNumber("minecraft:damage", 4)
                .componentBoolean("minecraft:unbreakable", true);

        var snapshot = registration.snapshot();
        assertEquals(1, snapshot.candidates().size());
        assertEquals("kubejs:test_parallel", snapshot.candidates().getFirst().definition().effect().id().toString());
        assertThrows(IllegalStateException.class, registration::snapshot);
    }

    @Test
    void fixedUpgradePreservesRatiosUntilTheCompleteStackIsEvaluated() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:amethyst_shard", "kubejs:test_ratios").speed(1100000, 1000000).energy(9, 10)
                .fluid(1, 3);
        var effect = registration.snapshot().candidates().getFirst().definition().effect().multipliedBy(6).snapshot(1);
        assertEquals(177, effect.speedNumerator());
        assertEquals(53, effect.energyPerTick(100));
        assertEquals(1, effect.fluidPerTick(100));
    }

    @Test
    void fixedUpgradeRejectsNonKubeJsIdentifiers() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:amethyst_shard", "example:test_parallel");

        assertTrue(registration.snapshot().candidates().isEmpty());
    }

    @Test
    void keyedModifierAndInlineNotificationsPublishWithDefinitionAndCloseBuilder() {
        var registration = KubeJSUpgradeDeclarations.registration();
        var modifier = new RecipeModifier(
                RecipeModifier.Target.DURATION,
                RecipeModifier.Io.INPUT,
                RecipeModifier.Operation.ADD,
                3,
                false);
        var calls = new AtomicInteger();
        var builder = registration.fixedUpgrade("minecraft:paper", "kubejs:observed").addModifier(false, "once", modifier)
                .addMachinePreTickHandler((context, upgrade) -> calls.incrementAndGet())
                .addMachinePostTickHandler((context, upgrade) -> calls.addAndGet(10))
                .addStructureFormedHandler((context, upgrade) -> {}).addStructureUpdateHandler((context, upgrade) -> {});
        var snapshot = registration.snapshot();
        var candidate = snapshot.candidates().getFirst();
        var definition = candidate.definition();
        assertEquals(List.of(modifier), definition.effect().multipliedBy(16).snapshot(0).recipeModifiers());
        assertNotNull(candidate.inlineNotification());
        var machineEvent = new MachineEvents.Context(
                MachineEvents.Type.MACHINE_PRE_TICK,
                ResourceLocation.parse("test:dimension"),
                BlockPos.ZERO,
                ResourceLocation.parse("test:machine"),
                false,
                2,
                Optional.empty(),
                new MachineEvents.Structure(VerificationState.CONFIRMED, VerificationFailure.NONE, true, 1, Map.of()),
                Optional.empty(),
                new ControllerOwnership(true, Optional.empty(), Optional.empty(), false));
        candidate.inlineNotification().onEvent(
                new UpgradeNotifications.Context(UpgradeNotifications.Type.MACHINE_PRE_TICK, machineEvent),
                new UpgradeEvents.Upgrade(
                        definition.effect().id(),
                        definition.item(),
                        BlockPos.ZERO,
                        0,
                        1,
                        definition.effect(),
                        new CompoundTag()));
        assertEquals(1, calls.get());
        assertThrows(IllegalStateException.class, () -> builder.addMachinePreTickHandler((context, upgrade) -> {}));
        assertThrows(IllegalStateException.class, () -> builder.addModifier(false, "later", modifier));
    }

    @Test
    void duplicateNotificationKeepsFirstRegistration() {
        var registration = KubeJSUpgradeDeclarations.registration();
        UpgradeNotifications.Listener callback = (context, upgrade) -> {};
        registration.notification("kubejs:notifications", callback);
        registration.notification("kubejs:notifications", callback);
        assertEquals(
                Map.of(ResourceLocation.parse("kubejs:notifications"), callback),
                registration.snapshot().notifications());
    }

    @Test
    void rhinoDynamicEffectValidatesTheStackMultiplierBeforeConversion() {
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        for (String count : List
                .of("2.9", "-0.9", "0", "2147483648", "'2.00000000000000001'", "NaN", "Infinity", "2", "'2.0'")) {
            var registration = KubeJSUpgradeDeclarations.registration();
            var builder = registration.fixedUpgrade("minecraft:stone", "kubejs:test").speed(2, 1);
            scope.put(context, "builder", scope, context.javaToJS(builder, scope));
            context.evaluateString(
                    scope,
                    "builder.setDynamicEffect(ctx => ctx.baseEffect().multipliedBy(" + count + "))",
                    "dynamic",
                    1,
                    null);
            var snapshot = registration.snapshot();
            var candidate = snapshot.candidates().getFirst();
            var definition = candidate.definition();
            var evaluator = candidate.inlineEffect();
            var input = new DynamicUpgrades.Context(
                    definition.effect().id(),
                    definition.item(),
                    null,
                    BlockPos.ZERO,
                    0,
                    1,
                    0,
                    definition.effect(),
                    new CompoundTag());
            if (count.equals("2") || count.equals("'2.0'")) {
                assertEquals("4.00", evaluator.evaluate(input).speed().toString());
            } else {
                assertThrows(RuntimeException.class, () -> evaluator.evaluate(input), count);
            }
        }
    }

    @Test
    void rhinoDispatchDoesNotTruncateUpgradeArguments() {
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        for (String call : List.of(
                "speed(1.9,1)",
                "parallelAdd(-0.9)",
                "parallel(0.1)",
                "fluid(1,0.5)",
                "energy(3.1,2)",
                "maxCount(2.5)",
                "tickCost(1.9,0)",
                "speed('1.00000000000000001',1)",
                "recipeModifier('energy','input','add',9007199254740993)",
                "recipeModifier('energy','input','add','0.49999999999999999')")) {
            var registration = KubeJSUpgradeDeclarations.registration();
            var builder = registration.fixedUpgrade("minecraft:stone", "kubejs:test");
            scope.put(context, "builder", scope, context.javaToJS(builder, scope));
            context.evaluateString(scope, "builder." + call + ".parallelAdd(1)", "precision", 1, null);
            assertEquals(List.of(), registration.snapshot().candidates());
        }
        var registration = KubeJSUpgradeDeclarations.registration();
        var builder = registration.fixedUpgrade("minecraft:stone", "kubejs:test");
        scope.put(context, "builder", scope, context.javaToJS(builder, scope));
        context.evaluateString(
                scope,
                "builder.speed(11,10).parallel(2).recipeModifier('energy','input','add',0.1+0.2)",
                "precision",
                1,
                null);
        var effect = registration.snapshot().candidates().getFirst().definition().effect();
        assertEquals("1.10", effect.speed().toString());
        assertEquals(2, effect.parallelAdd());
        assertEquals(0.30000000000000004, effect.recipeModifiers().getFirst().value());
    }
}
