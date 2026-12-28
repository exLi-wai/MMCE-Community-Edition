package com.lw.modularmachine.block.mmcece.controller;

import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class ControllerBlockGeometry {

    private ControllerBlockGeometry() {}

    static VoxelShape shape(BlockGetter level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof ControllerServices.Host controller) || controller.verificationState() != VerificationState.CONFIRMED) {
            return Shapes.block();
        }
        MachineDefinition definition = StructureService.definition(controller.structureMachineId());
        if (definition == null) {
            return Shapes.block();
        }
        AABB box = definition.controllerBoundingBox();
        return Shapes.box(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
    }
}
