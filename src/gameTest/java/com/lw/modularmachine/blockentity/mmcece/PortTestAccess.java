package com.lw.modularmachine.blockentity.mmcece;

import com.lw.modularmachine.machine.component.ResourcePortComponent;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.BiFunction;

/**
 * Construct a real registered port with a per-instance instrumented storage
 * component.
 */
public final class PortTestAccess {

    private PortTestAccess() {}

    public static MachinePortBlockEntity create(BlockPos pos, BlockState state, BiFunction<MachinePortBlockEntity, BlockState, ResourcePortComponent> factory) {
        return new MachinePortBlockEntity(pos, state, factory);
    }
}
