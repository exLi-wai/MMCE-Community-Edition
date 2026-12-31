package com.lw.modularmachine.blockentity.mekanism;

import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.buffered.RecipeBufferComponent;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public final class LaserInputHatchBlockEntity extends MMBaseBlockEntity implements RecipeBufferComponent.Host {

    private final RecipeBufferComponent buffer;

    @Override
    public RecipeBufferComponent recipeBuffer() {
        return buffer;
    }

    public LaserInputHatchBlockEntity(BlockPos position, BlockState state) {
        super(MachineRegistries.LASER_INPUT_HATCH.entityType(), position, state, ClientSync.VISUAL);
        buffer = addComponent(
                new RecipeBufferComponent(
                        this,
                        RecipeResourceDefinitions.LASER,
                        MachineConfig.laserInputCapacity(),
                        "laser_energy",
                        true,
                        Long.MAX_VALUE,
                        null));
    }
}
