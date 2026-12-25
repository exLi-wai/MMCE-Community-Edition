package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.restoreEnergy;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class EnergyDebitGameTest {

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void fees_use_ordered_matching_stocks_and_remaining_throughput(GameTestHelper helper) {
        var throttled = hatch(helper, 1, "energy_input_hatch_normal");
        var second = hatch(helper, 2, "energy_input_hatch_normal");
        var unlabelled = hatch(helper, 3, "energy_input_hatch_normal");
        var output = hatch(helper, 4, "energy_output_hatch_normal");
        var energy = throttled.resources().energy();
        restoreEnergy(throttled, Long.MAX_VALUE);
        try (var lease = energy.acquire(energy.revision())) {
            helper
                    .assertTrue(lease.extractExact(energy.transferLimit() - 30), "Could not reserve the initial tick throughput");
            lease.resolve(true);
            lease.publish();
        }
        restoreEnergy(second, 25);
        restoreEnergy(unlabelled, 100);
        restoreEnergy(output, 100);
        var firstHatch = snapshot(throttled, "line");
        var otherHatch = snapshot(unlabelled, "");
        var outputHatch = snapshot(output, "line");
        var secondHatch = snapshot(second, "line");
        helper.assertTrue(firstHatch.energy() > 50 && firstHatch.energyExtractable() == 30, "Missing throughput fixture");
        var line = new EnergyTickPlanning.InputAllocation("line", 50);
        helper.assertTrue(take(line, otherHatch) == 0 && take(line, outputHatch) == 0, "Wrong selector or direction");
        helper.assertTrue(
                take(line, firstHatch) == 30 && take(line, secondHatch) == 20 && line.status() == EnergyTickPlanning.InputStatus.READY,
                "Fee did not split 30 + 20 in capture order");
        var plain = new EnergyTickPlanning.InputAllocation("", 50);
        helper.assertTrue(take(plain, firstHatch) == 0 && take(plain, otherHatch) == 50, "Empty selector leaked");
        restoreEnergy(second, 19);
        var shortage = new EnergyTickPlanning.InputAllocation("line", 50);
        helper.assertTrue(
                take(shortage, firstHatch) == 30 && take(shortage, snapshot(second, "line")) == 19 && shortage.status() == EnergyTickPlanning.InputStatus.INSUFFICIENT,
                "30 + 19 incorrectly covered a 50 FE fee");
        helper.assertTrue(
                second.resources().energy().stored() == 19 && energy.extractableNow() == 30,
                "Planning changed live hatches");
        helper.assertTrue(
                new EnergyTickPlanning.InputAllocation("", 0).status() == EnergyTickPlanning.InputStatus.READY,
                "Zero fee required an energy hatch");
        helper.succeed();
    }

    private static long take(EnergyTickPlanning.InputAllocation allocation, RecipeHatchSnapshot hatch) {
        return allocation.take(hatch.kind(), hatch.selector(), hatch.energyExtractable());
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, int x, String path) {
        var pos = new BlockPos(x, 2, 2);
        helper.setBlock(pos, MachineRegistries.HATCHES.get(path).get());
        return (MachineHatchBlockEntity) helper.getBlockEntity(pos);
    }

    private static RecipeHatchSnapshot snapshot(MachineHatchBlockEntity hatch, String selector) {
        return new RecipeHatchSnapshot(
                "energy",
                hatch.getBlockPos(),
                hatch,
                (ServerLevel) hatch.getLevel(),
                selector,
                0,
                1,
                null);
    }
}
