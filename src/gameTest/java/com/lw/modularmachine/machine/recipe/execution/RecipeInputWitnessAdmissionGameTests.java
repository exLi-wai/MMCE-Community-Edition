package com.lw.modularmachine.machine.recipe.execution;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Reuses only a complete selected one-run joint input proof. */
@GameTestHolder("mmcece_exact_input_index")
@PrefixGameTestTemplate(false)
public final class RecipeInputWitnessAdmissionGameTests {

    private RecipeInputWitnessAdmissionGameTests() {}

    @GameTest(templateNamespace = "mmcece_input_preparation", template = "empty16", batch = "joint_witness_one", timeoutTicks = 100)
    public static void selectedPreparedInputWitnessReusesOneButCannotPayFreshShortage(GameTestHelper helper) {
        RecipeInputPreparationGameTests.selectedJointWitnessAdmitsOneWithoutWorkButStillRejectsFreshShortage(helper);
    }

    @GameTest(templateNamespace = "mmcece_input_preparation", template = "empty16", batch = "joint_witness_missing_tool", timeoutTicks = 100)
    public static void ordinaryOnlyWitnessCannotSkipMissingToolProof(GameTestHelper helper) {
        RecipeInputPreparationGameTests.ordinaryOnlySlicesCannotAdmitAnAbsentToolForFree(helper);
    }
}
