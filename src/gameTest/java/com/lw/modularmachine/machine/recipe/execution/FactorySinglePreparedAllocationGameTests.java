package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.gametest.FactoryOutputPlanningGameTests;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Isolated single-start coverage without loading the global machine fixtures twice. */
@GameTestHolder("mmcece_factory_single_prepared")
@PrefixGameTestTemplate(false)
public final class FactorySinglePreparedAllocationGameTests {

    private FactorySinglePreparedAllocationGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void single_start_rebinds_item_only_components_and_debits_once(GameTestHelper helper) {
        FactoryOutputPlanningGameTests.locked_item_only_restart_debits_current_components_in_mixed_catalog(helper);
    }

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void single_start_replans_changed_slots_and_group_routes(GameTestHelper helper) {
        FactoryOutputPlanningGameTests.locked_restart_replans_changed_slots_and_falls_back_for_grouped_routes(helper);
    }
}
