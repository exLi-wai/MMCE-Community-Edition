package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.DynamicUpgrades;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;
import com.lw.modularmachine.integration.kubejs.upgrade.KubeJSUpgradeDeclarations;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

@GameTestHolder("mmcece_adapter_preparation_publication")
@PrefixGameTestTemplate(false)
public final class UpgradeScriptSelectionGameTests {

    private UpgradeScriptSelectionGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void firstInstallableCandidateOwnsTheDefinitionCostsAndInlineCallbacks(GameTestHelper helper) {
        var registration = KubeJSUpgradeDeclarations.registration();
        DynamicUpgrades.Evaluator losing = context -> context.baseEffect().multipliedBy(2);
        DynamicUpgrades.Evaluator winning = context -> context.baseEffect().multipliedBy(3);
        var fallback = "kubejs:fallback";
        registration.fixedUpgrade("minecraft:mmcece_missing_item", fallback).setDynamicEffect(losing);
        registration.fixedUpgrade("minecraft:paper", fallback).setDynamicEffect(winning).startCost(2, 0).tickCost(3, 0);
        registration.fixedUpgrade("minecraft:stone", fallback).setDynamicEffect(losing);
        registration.fixedUpgrade("minecraft:paper", "kubejs:unrelated").parallelAdd(4);

        var selected = UpgradeScriptHandlers
                .select(registration.snapshot(), helper.getLevel().registryAccess(), UpgradeCatalogService::knownItem);
        var winner = selected.definitions().getFirst();
        helper.assertValueEqual(
                selected.definitions().stream().map(definition -> definition.effect().id()).toList(),
                List.of(id(fallback), id("kubejs:unrelated")),
                "Valid upgrade IDs");
        helper.assertValueEqual(winner.item(), id("minecraft:paper"), "Winner item");
        helper.assertValueEqual(winner.startCost(), new UpgradeStartCost(0, 2), "Winner start cost");
        helper.assertValueEqual(winner.tickCost(), new UpgradeStartCost(0, 3), "Winner tick cost");
        helper.assertTrue(winning == selected.dynamic().get(winner.dynamicEffect()), "Winner callback identity");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void invalidComponentsAndRequiredCallbacksLeaveRoomForLaterCandidates(GameTestHelper helper) {
        var registration = KubeJSUpgradeDeclarations.registration();
        registration.fixedUpgrade("minecraft:paper", "kubejs:matcher").component("minecraft:damage", "invalid");
        registration.fixedUpgrade("minecraft:stone", "kubejs:matcher").parallelAdd(2);
        registration.fixedUpgrade("minecraft:paper", "kubejs:required").recipeCheckHandler("kubejs:absent")
                .addMachinePreTickHandler((context, upgrade) -> {});
        registration.fixedUpgrade("minecraft:stone", "kubejs:required").parallelAdd(3);
        registration.fixedUpgrade("minecraft:paper", "kubejs:restriction").incompatibleUpgrade("kubejs:missing");
        registration.fixedUpgrade("minecraft:stone", "kubejs:restriction").parallelAdd(4);
        registration.fixedUpgrade("minecraft:paper", "kubejs:first").parallelAdd(5);
        registration.fixedUpgrade("minecraft:stone", "kubejs:first").parallelAdd(6);

        var selected = UpgradeScriptHandlers
                .select(registration.snapshot(), helper.getLevel().registryAccess(), UpgradeCatalogService::knownItem);
        helper.assertValueEqual(
                selected.definitions().stream().map(definition -> definition.effect().parallelAdd()).toList(),
                List.of(2, 3, 4, 5),
                "Winning upgrade effects");
        helper.assertValueEqual(selected.definitions().getLast().item(), id("minecraft:paper"), "First valid item");
        helper.assertTrue(selected.notifications().isEmpty(), "Rejected callback is absent");
        helper.assertTrue(!selected.checks().containsKey(id("kubejs:absent")), "Missing handler remains absent");
        helper.succeed();
    }

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }
}
