package com.lw.modularmachine.blockentity.embers;

import com.lw.modularmachine.block.embers.EmberInputHatchBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.buffered.RecipeBufferComponent;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public final class EmberInputHatchBlockEntity extends MMBaseBlockEntity implements RecipeBufferComponent.Host {

    private final RecipeBufferComponent buffer;

    @Override
    public RecipeBufferComponent recipeBuffer() {
        return buffer;
    }

    public static final String STORED_AMOUNT_TAG = "ember_micros";

    public EmberInputHatchBlockEntity(BlockPos position, BlockState state) {
        super(MachineRegistries.EMBER_INPUT_ENTITY.get(), position, state, ClientSync.VISUAL);
        buffer = addComponent(
                new RecipeBufferComponent(
                        this,
                        RecipeResourceDefinitions.EMBER,
                        MachineConfig.emberInputCapacity(((EmberInputHatchBlock) state.getBlock()).tier()) * 1_000_000L,
                        STORED_AMOUNT_TAG,
                        true,
                        Long.MAX_VALUE,
                        null));
    }

    public boolean acceptsVolatile() {
        return ((EmberInputHatchBlock) getBlockState().getBlock()).tier().acceptsVolatile();
    }
}
