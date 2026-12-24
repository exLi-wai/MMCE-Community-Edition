package com.lw.modularmachine.blockentity.mekanism;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.recipe.resource.buffered.RecipeBufferComponent;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public final class LaserInputHatchBlockEntity extends MMBaseBlockEntity implements MachineColorable, RecipeBufferComponent.Host {

    private final RecipeBufferComponent buffer;
    private final MachineColorState colorState = addComponent(new MachineColorState(this));

    @Override
    public MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    @Override
    public RecipeBufferComponent recipeBuffer() {
        return buffer;
    }

    public LaserInputHatchBlockEntity(BlockPos position, BlockState state) {
        super(MachineRegistries.LASER_INPUT_ENTITY.get(), position, state, ClientSync.VISUAL);
        buffer = addComponent(
                new RecipeBufferComponent(
                        this,
                        MachineConfig.laserInputCapacity(),
                        "laser_energy",
                        true,
                        Long.MAX_VALUE,
                        null));
    }
}
