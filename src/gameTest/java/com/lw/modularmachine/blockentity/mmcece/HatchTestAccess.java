package com.lw.modularmachine.blockentity.mmcece;

import com.lw.modularmachine.machine.component.ResourceHatchComponent;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.BiFunction;

/**
 * Construct a real registered hatch with a per-instance instrumented storage
 * component.
 */
public final class HatchTestAccess {

    private HatchTestAccess() {}

    public static MachineHatchBlockEntity create(BlockPos pos, BlockState state, BiFunction<MachineHatchBlockEntity, BlockState, ResourceHatchComponent> factory) {
        return new MachineHatchBlockEntity(pos, state, factory);
    }
}
