package com.lw.modularmachine.machine.recipe.execution;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Same startup load as the quantity test, captured only after stock reaches
 * six.
 */
@GameTestHolder("mmcece_input_fresh_control")
@PrefixGameTestTemplate(false)
public final class RecipeInputFreshControlGameTests {

    private RecipeInputFreshControlGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void fresh_six_item_control_preserves_the_original_inventory_read_bound(GameTestHelper helper) {
        FragmentedItemPaymentGameTests.freshSixItemFactoryControl(helper);
    }
}
