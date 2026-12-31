package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.FactoryParallelStarter;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeCompatibility;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeDefinition;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

final class GameTestUpgradeFixtures {

    private GameTestUpgradeFixtures() {}

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    /** Reach the first upgrade callback without granting any later stage a second work unit. */
    static void advanceToCallback(GameTestHelper helper, FactoryControllerBlockEntity factory, String thread, List<RecipeStartPlan> plans, BooleanSupplier invoked) {
        for (int slice = 0; slice < 1000; slice++) {
            var result = FactoryParallelStarter.commit(factory, thread, plans, 1);
            helper.assertTrue(result == FactoryParallelStarter.Result.CHECK_PENDING,
                    "Expected pending startup before the next upgrade callback, got " + result);
            if (invoked.getAsBoolean()) {
                return;
            }
        }
        helper.fail("One-work startup slices never reached the upgrade callback");
    }

    /** Keep the automatic factory search from racing a manually suspended start. */
    static void resumeManualStart(GameTestHelper helper, FactoryControllerBlockEntity factory, Runnable resume) {
        var lever = factory.getBlockPos().below();
        var level = helper.getLevel();
        helper.assertTrue(level.isEmptyBlock(lever), "Expected a free block under the test factory");
        level.setBlockAndUpdate(lever, Blocks.LEVER.defaultBlockState()
                .setValue(LeverBlock.FACE, AttachFace.CEILING).setValue(LeverBlock.POWERED, true));
        helper.assertTrue(factory.signalPaused(), "The test lever did not pause automatic factory search");
        helper.runAfterDelay(1, () -> {
            level.removeBlock(lever, false);
            helper.assertTrue(!factory.signalPaused(), "The test factory did not resume");
            resume.run();
        });
    }

    static void await(GameTestHelper helper, int remaining, BooleanSupplier reached, Runnable next) {
        helper.runAfterDelay(1, () -> {
            if (reached.getAsBoolean()) {
                next.run();
            } else if (remaining <= 1) {
                helper.fail("Factory did not reach the expected upgrade phase within the tick budget");
            } else {
                await(helper, remaining - 1, reached, next);
            }
        });
    }

    static void install() {
        UpgradeCatalogService.replaceDefinitions(
                List.of(
                        new UpgradeDefinition(
                                id("minecraft:iron_pickaxe"),
                                new UpgradeEntry(id("mmcece:test_component_damage"), 6, 1, 1, 1, 1, 1, 1),
                                UpgradeCompatibility.unrestricted(),
                                Map.<String, Object>of("minecraft:damage", 4)),
                        new UpgradeDefinition(
                                id("minecraft:paper"),
                                new UpgradeEntry(id("mmcece:test_component_data"), 2, 1, 1, 1, 1, 1, 1),
                                UpgradeCompatibility.unrestricted(),
                                Map.<String, Object>of("minecraft:custom_data", "{variant:1}")),
                        new UpgradeDefinition(
                                id("minecraft:paper"),
                                new UpgradeEntry(id("mmcece:test_component_default"), 3, 1, 1, 1, 1, 1, 1),
                                UpgradeCompatibility.unrestricted(),
                                Map.<String, Object>of()),
                        new UpgradeDefinition(
                                id("minecraft:paper"),
                                new UpgradeEntry(id("mmcece:test_component_fallback"), 1, 1, 1, 1, 1, 1, 1),
                                UpgradeCompatibility.unrestricted()),
                        new UpgradeDefinition(
                                id("minecraft:paper"),
                                new UpgradeEntry(id("mmcece:test_component_named"), 4, 1, 1, 1, 1, 1, 1),
                                UpgradeCompatibility.unrestricted(),
                                Map.<String, Object>of("minecraft:custom_name", "{\"text\":\"Exact Upgrade\"}")),
                        new UpgradeDefinition(
                                id("minecraft:blaze_powder"),
                                new UpgradeEntry(id("mmcece:test_dynamic_charge"), 1, 1, 1, 1, 1, 1, 1),
                                new UpgradeCompatibility(Set.of(id("mmcece:test_upgrade_bus_binding")), Set.of()),
                                null,
                                id("mmcece:test_dynamic_effect")),
                        new UpgradeDefinition(
                                id("minecraft:amethyst_shard"),
                                new UpgradeEntry(id("mmcece:test_fixed_parallel"), 2, 1, 1, 3, 2, 1, 2),
                                UpgradeCompatibility.unrestricted()),
                        new UpgradeDefinition(
                                id("minecraft:glowstone_dust"),
                                new UpgradeEntry(id("mmcece:test_lifecycle_upgrade"), 0, 1, 1, 1, 1, 1, 1),
                                new UpgradeCompatibility(Set.of(id("mmcece:test_upgrade_compatibility_run")), Set.of()),
                                null,
                                null,
                                id("mmcece:test_upgrade_observer")),
                        new UpgradeDefinition(
                                id("minecraft:sugar"),
                                new UpgradeEntry(id("mmcece:test_recipe_check_upgrade"), 1, 1, 1, 1, 1, 1, 1),
                                new UpgradeCompatibility(Set.of(id("mmcece:test_upgrade_recipe_checks")), Set.of()),
                                null,
                                null,
                                null,
                                id("mmcece:test_upgrade_recipe_gate")),
                        new UpgradeDefinition(
                                id("minecraft:glow_ink_sac"),
                                new UpgradeEntry(id("mmcece:test_upgrade_bus_data"), 1, 1, 1, 1, 1, 1, 1),
                                new UpgradeCompatibility(Set.of(id("mmcece:test_upgrade_start_costs")), Set.of()),
                                null,
                                id("mmcece:test_bus_data_effect"),
                                null,
                                null,
                                new UpgradeStartCost(0, 1),
                                id("mmcece:test_bus_item_data"),
                                id("mmcece:test_upgrade_bus_data")),
                        new UpgradeDefinition(
                                id("minecraft:echo_shard"),
                                new UpgradeEntry(id("mmcece:test_upgrade_item_data"), 1, 1, 1, 1, 1, 1, 1),
                                new UpgradeCompatibility(Set.of(id("mmcece:test_upgrade_start_costs")), Set.of()),
                                null,
                                id("mmcece:test_item_data_effect"),
                                null,
                                null,
                                new UpgradeStartCost(0, 1),
                                id("mmcece:test_upgrade_item_data"))));
    }
}
