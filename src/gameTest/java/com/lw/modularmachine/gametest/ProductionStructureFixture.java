package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

public final class ProductionStructureFixture {

    private record Part(BlockPos offset, String hatch) {}

    private static final List<Part> RECIPE_PARTS = List.of(
            new Part(new BlockPos(-1, 0, 1), "item_input_bus_normal"),
            new Part(new BlockPos(1, 0, 1), "item_output_bus_normal"),
            new Part(new BlockPos(0, 1, 1), "fluid_input_hatch_normal"),
            new Part(new BlockPos(0, -1, 1), "fluid_output_hatch_normal"),
            new Part(new BlockPos(-1, 1, 1), "energy_input_hatch_normal"),
            new Part(new BlockPos(1, -1, 1), "energy_output_hatch_normal"));

    private ProductionStructureFixture() {}

    /** Bounded structure work only. The caller owns the assertion and any world tick delay. */
    public static void advanceUntilReady(GameTestHelper helper, MachineControllerBlockEntity controller) {
        for (int attempt = 0; attempt < 200 && !controller.canCommitProduction(); attempt++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        }
    }

    public static MachineHatchBlockEntity hatch(GameTestHelper helper, MachineControllerBlockEntity controller, String part) {
        var pattern = controller.registration().pattern;
        for (int i = 0; i < pattern.definition.parts().size(); i++) {
            if (pattern.definition.parts().get(i).id().equals(part)) {
                return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(pattern.position(i));
            }
        }
        throw new IllegalArgumentException(part);
    }

    public static MachineControllerBlockEntity placeRecipeResources(GameTestHelper helper, BlockPos origin, MachineOrientation orientation) {
        helper.getLevel().setBlockAndUpdate(
                origin,
                MachineControllerBlock.withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), orientation));
        for (var part : RECIPE_PARTS) {
            helper.getLevel().setBlockAndUpdate(
                    origin.offset(orientation.toWorldOffset(part.offset())),
                    MachineRegistries.HATCHES.get(part.hatch()).get().defaultBlockState());
        }
        var controller = (MachineControllerBlockEntity) helper.getLevel().getBlockEntity(origin);
        controller.bindMachine(ResourceLocation.fromNamespaceAndPath("mmcece", "test_recipe_resources"));
        return controller;
    }

    static MachineControllerBlockEntity buildRecipeResources(GameTestHelper helper, BlockPos origin, MachineOrientation orientation) {
        var controller = placeRecipeResources(helper, origin, orientation);
        confirm(helper, controller);
        return controller;
    }

    static void confirm(GameTestHelper helper, MachineControllerBlockEntity controller) {
        advanceUntilReady(helper, controller);
        helper.assertTrue(controller.canCommitProduction(), "Not confirmed: " + controller.statusMessage().getString());
    }

    static void clearRecipeResources(GameTestHelper helper, BlockPos origin, MachineOrientation orientation) {
        for (var part : RECIPE_PARTS) {
            helper.getLevel().setBlockAndUpdate(origin.offset(orientation.toWorldOffset(part.offset())), Blocks.AIR.defaultBlockState());
        }
        helper.getLevel().setBlockAndUpdate(origin, Blocks.AIR.defaultBlockState());
    }
}
