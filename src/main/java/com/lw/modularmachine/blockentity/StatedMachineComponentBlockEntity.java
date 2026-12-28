package com.lw.modularmachine.blockentity;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

public final class StatedMachineComponentBlockEntity extends MMBaseBlockEntity {

    public StatedMachineComponentBlockEntity(BlockEntityType<?> type, BlockPos position, BlockState state) {
        super(type, position, state, ClientSync.FULL);
    }
}
