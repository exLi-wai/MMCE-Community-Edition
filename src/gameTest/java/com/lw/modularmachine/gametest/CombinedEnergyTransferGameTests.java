package com.lw.modularmachine.gametest;

import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static com.lw.modularmachine.gametest.ExternalHatchGameTestAddon.requireRegisteredHatches;

@GameTestHolder("mmcece_external_port")
@PrefixGameTestTemplate(false)
public final class CombinedEnergyTransferGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_combined_transfer");

    @GameTest(template = "empty16", timeoutTicks = 200)
    public static void fixedTransferUsesExactChannelsAndPaysOncePerTick(GameTestHelper helper) {
        var sequence = helper.startSequence();
        var extra = requireRegisteredHatches();
        for (int layout = 0; layout < 4; layout++) {
            boolean combinedInput = (layout & 1) != 0;
            boolean combinedOutput = (layout & 2) != 0;
            var origin = helper.absolutePos(new BlockPos(3 + (layout % 2) * 7, 3, 3 + (layout / 2) * 7));
            var controller = build(helper, origin,
                    combinedInput ? extra.poweredBus().get() : ordinary("energy_input"),
                    combinedOutput ? extra.energyFluidHatch().get() : ordinary("energy_output"),
                    ordinary("fluid_input"));
            var source = hatch(helper, origin.west()).resources(combinedInput ? "supply" : "main").energy();
            var target = hatch(helper, origin.east()).resources(combinedOutput ? "energy" : "main").energy();
            sequence.thenWaitUntil(() -> confirmed(helper, controller)).thenExecute(() -> {
                helper.assertTrue(source.receiveEnergy(127, false) == 127, "Failed to seed the source");
                controller.serverTick();
                helper.assertTrue(source.stored() == 127 && target.stored() == 0, "Partial payment at " + origin);
                helper.assertTrue(source.receiveEnergy(129, false) == 129, "Failed to complete two payments");
                controller.serverTick();
                controller.serverTick();
                helper.assertTrue(source.stored() == 128 && target.stored() == 128 && controller.successfulTransfers() == 1,
                        "Expected exactly one transfer for combined input=" + combinedInput + ", output=" + combinedOutput);
            });
        }
        sequence.thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 240)
    public static void dynamicExtraOutputPausesAndRemovingItRestoresTransfer(GameTestHelper helper) {
        var origin = helper.absolutePos(new BlockPos(5, 3, 5));
        var extra = requireRegisteredHatches();
        var controller = build(helper, origin, extra.poweredBus().get(), ordinary("energy_output"), extra.energyFluidHatch().get());
        var source = hatch(helper, origin.west()).resources("supply").energy();
        var initial = hatch(helper, origin.east()).resources("main").energy();
        var dynamic = hatch(helper, origin.above()).resources("energy").energy();
        helper.startSequence().thenWaitUntil(() -> confirmed(helper, controller)).thenExecute(() -> {
            helper.assertTrue(controller.registration().roles().channels(2).size() == 2, "Dynamic alias discarded a channel");
            helper.assertTrue(source.receiveEnergy(128, false) == 128, "Failed to seed combined source");
            controller.serverTick();
            helper.assertTrue(source.stored() == 128 && initial.stored() == 0 && dynamic.stored() == 0, "Selected one of two outputs");
            helper.getLevel().setBlockAndUpdate(origin.east(), Blocks.STONE.defaultBlockState());
        }).thenWaitUntil(() -> confirmed(helper, controller)).thenExecute(() -> {
            controller.serverTick();
            helper.assertTrue(source.stored() == 128 && dynamic.stored() == 0, "Used a dynamic-only output");
            helper.getLevel().setBlockAndUpdate(origin.east(), extra.energyFluidHatch().get().defaultBlockState());
            helper.getLevel().setBlockAndUpdate(origin.above(), ordinary("fluid_input").defaultBlockState());
            controller.serverTick();
            helper.assertTrue(source.stored() == 128, "Paid before structural revalidation");
        }).thenWaitUntil(() -> {
            confirmed(helper, controller);
            var target = hatch(helper, origin.east()).resources("energy").energy();
            helper.assertTrue(source.stored() == 0 && target.stored() == 128 && controller.successfulTransfers() == 1, "New output did not resume automatically");
        }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 200)
    public static void duplicateInputsAndCoLocatedPortsCannotTransfer(GameTestHelper helper) {
        var origin = helper.absolutePos(new BlockPos(5, 3, 5));
        var extra = requireRegisteredHatches();
        var controller = build(helper, origin, extra.dualInput().get(), ordinary("energy_output"), ordinary("fluid_input"));
        var left = hatch(helper, origin.west()).resources("left").energy();
        var right = hatch(helper, origin.west()).resources("right").energy();
        helper.startSequence().thenWaitUntil(() -> confirmed(helper, controller)).thenExecute(() -> {
            left.receiveEnergy(128, false);
            right.receiveEnergy(128, false);
            controller.serverTick();
            helper.assertTrue(left.stored() == 128 && right.stored() == 128 && controller.successfulTransfers() == 0, "Ambiguous input was debited");
            helper.getLevel().setBlockAndUpdate(origin.west(), extra.energyPair().get().defaultBlockState());
            helper.getLevel().setBlockAndUpdate(origin.east(), Blocks.STONE.defaultBlockState());
        }).thenWaitUntil(() -> confirmed(helper, controller)).thenExecute(() -> {
            var pair = hatch(helper, origin.west());
            var source = pair.resources("supply").energy();
            source.receiveEnergy(128, false);
            controller.serverTick();
            helper.assertTrue(source.stored() == 128 && pair.resources("return_power").energy().stored() == 0, "Transferred within one host");
        }).thenSucceed();
    }

    private static MachineControllerBlockEntity build(GameTestHelper helper, BlockPos origin, Block input, Block output, Block fluid) {
        var level = helper.getLevel();
        helper.assertTrue(StructureService.definition(MACHINE) != null, "Dynamic fluid alias prevented machine loading");
        level.setBlockAndUpdate(origin.west(), input.defaultBlockState());
        level.setBlockAndUpdate(origin.east(), output.defaultBlockState());
        level.setBlockAndUpdate(origin.above(), fluid.defaultBlockState());
        level.setBlockAndUpdate(origin, MachineRegistries.CONTROLLER.get().defaultBlockState().setValue(MachineControllerBlock.FACING, Direction.NORTH));
        var controller = (MachineControllerBlockEntity) level.getBlockEntity(origin);
        controller.bindMachine(MACHINE);
        return controller;
    }

    private static Block ordinary(String type) {
        return MachineRegistries.HATCHES.get(type + "_hatch_normal").get();
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, BlockPos position) {
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
    }

    private static void confirmed(GameTestHelper helper, MachineControllerBlockEntity controller) {
        helper.assertTrue(controller.canCommitProduction(), "Expected a confirmed structure at " + controller.getBlockPos());
    }
}
