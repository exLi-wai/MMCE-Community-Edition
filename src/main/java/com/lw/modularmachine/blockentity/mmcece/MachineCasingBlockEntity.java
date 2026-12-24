package com.lw.modularmachine.blockentity.mmcece;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public final class MachineCasingBlockEntity extends MMBaseBlockEntity implements MachineColorable {

    private final MachineColorState colorState = addComponent(new MachineColorState(this));

    public MachineCasingBlockEntity(BlockPos pos, BlockState state) {
        super(MachineRegistries.CASING_ENTITY.get(), pos, state, ClientSync.FULL);
    }

    @Override
    public final MachineColorable.Tint machineTint() {
        return colorState.tint();
    }
}
