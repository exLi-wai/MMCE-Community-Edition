package com.lw.modularmachine.blockentity.mmcece;

import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public final class MachineCasingBlockEntity extends MMBaseBlockEntity {

    public MachineCasingBlockEntity(BlockPos pos, BlockState state) {
        super(MachineRegistries.CASING_ENTITY.get(), pos, state, ClientSync.FULL);
    }
}
