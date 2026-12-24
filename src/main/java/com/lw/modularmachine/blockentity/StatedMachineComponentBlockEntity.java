package com.lw.modularmachine.blockentity;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.machine.appearance.MachineColorState;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

public final class StatedMachineComponentBlockEntity extends MMBaseBlockEntity implements MachineColorable {

    private final MachineColorState colorState = addComponent(new MachineColorState(this));

    public StatedMachineComponentBlockEntity(BlockEntityType<?> type, BlockPos position, BlockState state) {
        super(type, position, state, ClientSync.FULL);
    }

    @Override
    public final MachineColorable.Tint machineTint() {
        return colorState.tint();
    }
}
