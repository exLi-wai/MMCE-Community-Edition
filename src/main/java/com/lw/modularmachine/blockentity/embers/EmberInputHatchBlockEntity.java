package com.lw.modularmachine.blockentity.embers;

import com.lw.modularmachine.blockentity.BufferedRecipeHatchBlockEntity;
import com.lw.modularmachine.block.embers.EmberInputHatchBlock;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.registry.MachineRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public final class EmberInputHatchBlockEntity extends BufferedRecipeHatchBlockEntity {
  public static final String STORED_AMOUNT_TAG = "ember_micros";

  public EmberInputHatchBlockEntity(BlockPos position, BlockState state) {
    super(MachineRegistries.EMBER_INPUT_ENTITY.get(), position, state, MachineConfig.emberInputCapacity(((EmberInputHatchBlock) state.getBlock()).tier()) * 1_000_000L, STORED_AMOUNT_TAG);
  }

  public boolean acceptsVolatile() {
    return ((EmberInputHatchBlock) getBlockState().getBlock()).tier().acceptsVolatile();
  }
}
