package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.DynamicUpgrades;
import com.lw.modularmachine.api.upgrade.UpgradeNotifications;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;
import com.lw.modularmachine.integration.kubejs.upgrade.KubeJSUpgradeDeclarations;

import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpgradeScriptHandlersTest {

    @Test
    void firstInstallableCandidateOwnsTheDefinitionCostsAndInlineCallbacks() {
        var registration = KubeJSUpgradeDeclarations.registration();
        DynamicUpgrades.Evaluator losing = context -> context.baseEffect().multipliedBy(2);
        DynamicUpgrades.Evaluator winning = context -> context.baseEffect().multipliedBy(3);
        var fallback = "kubejs:fallback";
        registration.fixedUpgrade("minecraft:mmcece_missing_item", fallback).setDynamicEffect(losing);
        registration.fixedUpgrade("minecraft:paper", fallback).setDynamicEffect(winning).startCost(2, 0).tickCost(3, 0);
        registration.fixedUpgrade("minecraft:stone", fallback).setDynamicEffect(losing);
        registration.fixedUpgrade("minecraft:paper", "kubejs:unrelated").parallelAdd(4);

        var selected = UpgradeScriptHandlers
                .select(registration.snapshot(), RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        var winner = selected.definitions().getFirst();
        assertEquals(
                List.of(id(fallback), id("kubejs:unrelated")),
                selected.definitions().stream().map(definition -> definition.effect().id()).toList());
        assertEquals(id("minecraft:paper"), winner.item());
        assertEquals(new UpgradeStartCost(0, 2), winner.startCost());
        assertEquals(new UpgradeStartCost(0, 3), winner.tickCost());
        assertSame(winning, selected.dynamic().get(winner.dynamicEffect()));
    }

    @Test
    void missingRequiredCallbacksLeaveRoomForLaterCandidates() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:required").recipeCheckHandler("kubejs:absent")
                .addMachinePreTickHandler((context, upgrade) -> {});
        registration.fixedUpgrade("minecraft:stone", "kubejs:required").parallelAdd(3);
        registration.fixedUpgrade("minecraft:paper", "kubejs:restriction").incompatibleUpgrade("kubejs:missing");
        registration.fixedUpgrade("minecraft:stone", "kubejs:restriction").parallelAdd(4);
        registration.fixedUpgrade("minecraft:paper", "kubejs:first").parallelAdd(5);
        registration.fixedUpgrade("minecraft:stone", "kubejs:first").parallelAdd(6);

        var selected = UpgradeScriptHandlers
                .select(registration.snapshot(), RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        assertEquals(
                List.of(3, 4, 5),
                selected.definitions().stream().map(definition -> definition.effect().parallelAdd()).toList());
        assertEquals(id("minecraft:paper"), selected.definitions().getLast().item());
        assertEquals(Map.of(), selected.notifications());
        assertFalse(selected.checks().containsKey(id("kubejs:absent")));
    }

    @Test
    void unusableInlineProviderLeavesEarlierValidUpgradeInstalled() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:dependent").dynamicEffect("kubejs:upgrade_effect/provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:provider").parallelAdd(5);
        registration.fixedUpgrade("minecraft:stone", "kubejs:provider").setDynamicEffect(context -> context.baseEffect())
                .recipeCheckHandler("kubejs:absent");

        var declarations = registration.snapshot();
        var selected = UpgradeScriptHandlers
                .select(declarations, RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        assertEquals(List.of(declarations.candidates().get(1).definition()), selected.definitions());
        assertEquals(5, selected.definitions().getFirst().effect().parallelAdd());
        assertEquals(Map.of(), selected.dynamic());
    }

    @Test
    void invalidTransitiveProviderCannotDisplaceTheOriginalNotificationOwner() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:dependent")
                .notificationHandler("kubejs:upgrade_notifications/provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:provider").parallelAdd(5);
        registration.fixedUpgrade("minecraft:stone", "kubejs:provider").addMachinePreTickHandler((context, upgrade) -> {}).dynamicEffect("kubejs:upgrade_effect/invalid");
        registration.fixedUpgrade("minecraft:stone", "kubejs:invalid").setDynamicEffect(context -> context.baseEffect())
                .recipeCheckHandler("kubejs:absent");

        var declarations = registration.snapshot();
        var selected = UpgradeScriptHandlers
                .select(declarations, RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        assertEquals(List.of(declarations.candidates().get(1).definition()), selected.definitions());
        assertEquals(Map.of(), selected.notifications());
        assertEquals(Map.of(), selected.dynamic());
    }

    @Test
    void replacementCannotDependOnTheCallbackItWouldDisplace() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:existing").dynamicEffect("kubejs:upgrade_effect/provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:dependent")
                .notificationHandler("kubejs:upgrade_notifications/provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:provider").setDynamicEffect(context -> context.baseEffect());
        registration.fixedUpgrade("minecraft:stone", "kubejs:provider").dynamicEffect("kubejs:upgrade_effect/provider")
                .addMachinePreTickHandler((context, upgrade) -> {});

        var declarations = registration.snapshot();
        var selected = UpgradeScriptHandlers
                .select(declarations, RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        var original = declarations.candidates().get(2);
        assertEquals(
                List.of(declarations.candidates().getFirst().definition(), original.definition()),
                selected.definitions());
        assertSame(original.inlineEffect(), selected.dynamic().get(original.definition().dynamicEffect()));
        assertEquals(Map.of(), selected.notifications());
    }

    @Test
    void mutuallyExclusiveProvidersCannotSupplyBothCallbacksToOneDependent() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:dependent").dynamicEffect("kubejs:upgrade_effect/provider")
                .notificationHandler("kubejs:upgrade_notifications/provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:provider").setDynamicEffect(context -> context.baseEffect());
        registration.fixedUpgrade("minecraft:stone", "kubejs:provider").addMachinePreTickHandler((context, upgrade) -> {});

        var declarations = registration.snapshot();
        var selected = UpgradeScriptHandlers
                .select(declarations, RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        var original = declarations.candidates().get(1);
        assertEquals(List.of(original.definition()), selected.definitions());
        assertSame(original.inlineEffect(), selected.dynamic().get(original.definition().dynamicEffect()));
        assertEquals(Map.of(), selected.notifications());
    }

    @Test
    void failedTransitiveProviderTrialRestoresOriginalCallbacksAndConsumer() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:consumer").dynamicEffect("kubejs:upgrade_effect/p");
        registration.fixedUpgrade("minecraft:paper", "kubejs:p").setDynamicEffect(context -> context.baseEffect());
        registration.fixedUpgrade("minecraft:stone", "kubejs:p").addMachinePreTickHandler((context, upgrade) -> {}).dynamicEffect("kubejs:upgrade_effect/q").incompatibleUpgrade("kubejs:x");
        registration.fixedUpgrade("minecraft:paper", "kubejs:bridge").notificationHandler("kubejs:upgrade_notifications/p");
        registration.fixedUpgrade("minecraft:paper", "kubejs:x").notificationHandler("kubejs:upgrade_notifications/q");
        registration.fixedUpgrade("minecraft:paper", "kubejs:q").addMachinePreTickHandler((context, upgrade) -> {});
        registration.fixedUpgrade("minecraft:stone", "kubejs:q").setDynamicEffect(context -> context.baseEffect());

        var declarations = registration.snapshot();
        var selected = UpgradeScriptHandlers
                .select(declarations, RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        var candidates = declarations.candidates();
        assertEquals(
                List.of(
                        candidates.getFirst().definition(),
                        candidates.get(1).definition(),
                        candidates.get(4).definition(),
                        candidates.get(5).definition()),
                selected.definitions());
        assertEquals(Map.of(id("kubejs:upgrade_effect/p"), candidates.get(1).inlineEffect()), selected.dynamic());
        assertEquals(
                Map.of(id("kubejs:upgrade_notifications/q"), candidates.get(5).inlineNotification()),
                selected.notifications());
    }

    @Test
    void compatibleBridgeFallbackKeepsTheWorkingProviderAndConsumer() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:consumer").dynamicEffect("kubejs:upgrade_effect/provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:provider").setDynamicEffect(context -> context.baseEffect());
        registration.fixedUpgrade("minecraft:stone", "kubejs:provider").addMachinePreTickHandler((context, upgrade) -> {});
        registration.fixedUpgrade("minecraft:paper", "kubejs:bridge")
                .notificationHandler("kubejs:upgrade_notifications/provider");
        registration.fixedUpgrade("minecraft:stone", "kubejs:bridge").parallelAdd(3);

        var declarations = registration.snapshot();
        var selected = UpgradeScriptHandlers
                .select(declarations, RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        var candidates = declarations.candidates();
        assertEquals(
                List.of(candidates.getFirst().definition(), candidates.get(1).definition(), candidates.getLast().definition()),
                selected.definitions());
        assertEquals(Map.of(id("kubejs:upgrade_effect/provider"), candidates.get(1).inlineEffect()), selected.dynamic());
        assertEquals(Map.of(), selected.notifications());
    }

    @Test
    void equivalentProvidersKeepTheFirstValidItemCostsAndCallback() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:consumer").dynamicEffect("kubejs:upgrade_effect/provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:provider").parallelAdd(1);
        registration.fixedUpgrade("minecraft:stone", "kubejs:provider").setDynamicEffect(context -> context.baseEffect())
                .tickCost(3, 0);
        registration.fixedUpgrade("minecraft:paper", "kubejs:provider")
                .setDynamicEffect(context -> context.baseEffect().multipliedBy(2)).tickCost(5, 0);

        var declarations = registration.snapshot();
        var selected = UpgradeScriptHandlers
                .select(declarations, RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        var winner = declarations.candidates().get(2);
        assertEquals(
                List.of(declarations.candidates().getFirst().definition(), winner.definition()),
                selected.definitions());
        assertSame(winner.inlineEffect(), selected.dynamic().get(winner.definition().dynamicEffect()));
    }

    @Test
    void duplicateProvidersInAnUnsatisfiableChainKeepAllOriginalUpgrades() {
        int depth = 18;
        var declarations = providerChain(depth, "kubejs:end");
        var selected = UpgradeScriptHandlers.select(declarations, RegistryAccess.EMPTY, item -> true);
        assertEquals(depth + 1, selected.definitions().size());
        for (int i = 0; i < depth; i++) {
            assertSame(declarations.candidates().get(1 + 3 * i).definition(), selected.definitions().get(i));
        }
        var end = declarations.candidates().get(1 + 3 * depth);
        assertSame(end.definition(), selected.definitions().getLast());
        assertEquals(Map.of(), selected.dynamic());
        assertEquals(Map.of(end.definition().notificationHandler(), end.inlineNotification()), selected.notifications());
    }

    @Test
    void losingOneInlineProviderKeepsConsumersOfTheOtherDeclaration() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:consumer").dynamicEffect("kubejs:upgrade_effect/provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:restricted").incompatibleUpgrade("kubejs:provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:provider").setDynamicEffect(context -> context.baseEffect())
                .incompatibleUpgrade("kubejs:tail");
        registration.fixedUpgrade("minecraft:stone", "kubejs:provider").setDynamicEffect(context -> context.baseEffect());
        registration.fixedUpgrade("minecraft:paper", "kubejs:tail").recipeCheckHandler("kubejs:absent");

        var declarations = registration.snapshot();
        var selected = UpgradeScriptHandlers
                .select(declarations, RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        var candidates = declarations.candidates();
        assertEquals(
                List.of(candidates.getFirst().definition(), candidates.get(1).definition(), candidates.get(3).definition()),
                selected.definitions());
        assertSame(candidates.get(3).inlineEffect(), selected.dynamic().get(id("kubejs:upgrade_effect/provider")));
    }

    @Test
    void unresolvedRestrictionsExhaustTheBudgetWithoutReturningAPartialCatalog() {
        var declarations = providerChain(18, "kubejs:head");
        var failure = assertThrows(
                IllegalArgumentException.class,
                () -> UpgradeScriptHandlers.select(declarations, RegistryAccess.EMPTY, item -> true));
        assertTrue(failure.getMessage().contains("Upgrade dependency search exceeded"));
    }

    @Test
    void independentFallbacksShareOneBudgetAndTheNextSelectionStartsFresh() {
        var registration = KubeJSUpgradeDeclarations.registration();
        for (int i = 0; i < 128; i++) {
            registration.fixedUpgrade("minecraft:paper", "kubejs:consumer" + i).dynamicEffect("kubejs:upgrade_effect/p" + i);
            registration.fixedUpgrade("minecraft:paper", "kubejs:p" + i).parallelAdd(1);
            registration.fixedUpgrade("minecraft:stone", "kubejs:p" + i).setDynamicEffect(context -> context.baseEffect());
        }
        var declarations = registration.snapshot();
        var failure = assertThrows(
                IllegalArgumentException.class,
                () -> UpgradeScriptHandlers.select(declarations, RegistryAccess.EMPTY, item -> true));
        assertTrue(failure.getMessage().contains("Upgrade dependency search exceeded"));
        var next = UpgradeScriptHandlers.select(providerChain(8, "kubejs:end"), RegistryAccess.EMPTY, item -> true);
        assertEquals(9, next.definitions().size());
    }

    private static UpgradeScriptHandlers.Declarations providerChain(int depth, String incompatible) {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:head").dynamicEffect("kubejs:upgrade_effect/stage0")
                .notificationHandler("kubejs:upgrade_notifications/end");
        for (int i = 0; i < depth; i++) {
            var stage = "kubejs:stage" + i;
            var next = i == depth - 1 ? "end" : "stage" + (i + 1);
            registration.fixedUpgrade("minecraft:paper", stage).parallelAdd(1);
            for (var item : List.of("minecraft:stone", "minecraft:dirt")) {
                var provider = registration.fixedUpgrade(item, stage);
                if (item.equals("minecraft:dirt")) {
                    provider.incompatibleUpgrade(incompatible);
                }
                if (i % 2 == 0) {
                    provider.setDynamicEffect(context -> context.baseEffect())
                            .notificationHandler("kubejs:upgrade_notifications/" + next);
                } else {
                    provider.addMachinePreTickHandler((context, upgrade) -> {}).dynamicEffect("kubejs:upgrade_effect/" + next);
                }
            }
        }
        registration.fixedUpgrade("minecraft:paper", "kubejs:end").addMachinePreTickHandler((context, upgrade) -> {});
        registration.fixedUpgrade("minecraft:stone", "kubejs:end").setDynamicEffect(context -> context.baseEffect());
        return registration.snapshot();
    }

    @Test
    void nextProviderCanSupplyBothCallbacksAfterAnIncompatibleTrial() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:consumer").dynamicEffect("kubejs:upgrade_effect/provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:provider").setDynamicEffect(context -> context.baseEffect());
        registration.fixedUpgrade("minecraft:stone", "kubejs:provider").addMachinePreTickHandler((context, upgrade) -> {});
        registration.fixedUpgrade("minecraft:paper", "kubejs:bridge")
                .notificationHandler("kubejs:upgrade_notifications/provider");
        registration.fixedUpgrade("minecraft:stone", "kubejs:provider").setDynamicEffect(context -> context.baseEffect())
                .addMachinePreTickHandler((context, upgrade) -> {});

        var declarations = registration.snapshot();
        var selected = UpgradeScriptHandlers
                .select(declarations, RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        var candidates = declarations.candidates();
        var winner = candidates.getLast();
        assertEquals(
                List.of(candidates.getFirst().definition(), candidates.get(3).definition(), winner.definition()),
                selected.definitions());
        assertSame(winner.inlineEffect(), selected.dynamic().get(winner.definition().dynamicEffect()));
        assertSame(winner.inlineNotification(), selected.notifications().get(winner.definition().notificationHandler()));
    }

    @Test
    void laterInlineProviderKeepsDependentUpgradeWhenItsFirstCandidateIsInvalid() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:dependent").dynamicEffect("kubejs:upgrade_effect/provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:provider").dynamicEffect("kubejs:upgrade_effect/provider");
        registration.fixedUpgrade("minecraft:stone", "kubejs:provider")
                .setDynamicEffect(context -> context.baseEffect().multipliedBy(2));

        var selected = UpgradeScriptHandlers
                .select(registration.snapshot(), RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        assertEquals(
                List.of(id("kubejs:dependent"), id("kubejs:provider")),
                selected.definitions().stream().map(definition -> definition.effect().id()).toList());
        assertNotNull(selected.dynamic().get(id("kubejs:upgrade_effect/provider")));
    }

    @Test
    void laterInlineNotificationProviderKeepsDependentUpgrade() {
        var registration = KubeJSUpgradeDeclarations.registration();
        UpgradeNotifications.Listener listener = (context, upgrade) -> {};
        registration.fixedUpgrade("minecraft:paper", "kubejs:dependent")
                .notificationHandler("kubejs:upgrade_notifications/provider");
        registration.fixedUpgrade("minecraft:paper", "kubejs:provider");
        registration.fixedUpgrade("minecraft:stone", "kubejs:provider").addMachinePreTickHandler(listener);

        var declarations = registration.snapshot();
        var selected = UpgradeScriptHandlers
                .select(declarations, RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        assertEquals(
                List.of(id("kubejs:dependent"), id("kubejs:provider")),
                selected.definitions().stream().map(definition -> definition.effect().id()).toList());
        assertEquals(id("minecraft:stone"), selected.definitions().getLast().item());
        var notification = declarations.candidates().getLast().inlineNotification();
        assertNotNull(notification);
        assertSame(notification, selected.notifications().get(id("kubejs:upgrade_notifications/provider")));
    }

    @Test
    void missingRecipeCheckDoesNotReplaceAnAlreadyAvailableInlineProvider() {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:dependent").dynamicEffect("kubejs:upgrade_effect/provider")
                .notificationHandler("kubejs:upgrade_notifications/provider").recipeCheckHandler("kubejs:absent");
        for (var item : List.of("minecraft:paper", "minecraft:stone")) {
            registration.fixedUpgrade(item, "kubejs:provider").setDynamicEffect(context -> context.baseEffect())
                    .addMachinePreTickHandler((context, upgrade) -> {});
        }

        var declarations = registration.snapshot();
        var selected = UpgradeScriptHandlers
                .select(declarations, RegistryAccess.EMPTY, UpgradeScriptHandlersTest::knownItem);
        var first = declarations.candidates().get(1);
        assertEquals(List.of(first.definition()), selected.definitions());
        assertSame(first.inlineEffect(), selected.dynamic().get(first.definition().dynamicEffect()));
        assertSame(first.inlineNotification(), selected.notifications().get(first.definition().notificationHandler()));
    }

    private static boolean knownItem(ResourceLocation item) {
        return item.equals(id("minecraft:paper")) || item.equals(id("minecraft:stone"));
    }

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }
}
