package com.lw.modularmachine.blockentity.mekanism;

import com.lw.modularmachine.blockentity.BufferedRecipeHatchBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.registry.MachineRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public final class LaserInputHatchBlockEntity extends BufferedRecipeHatchBlockEntity {
  public LaserInputHatchBlockEntity(BlockPos position, BlockState state) {
    super(MachineRegistries.LASER_INPUT_ENTITY.get(), position, state, MachineConfig.laserInputCapacity(), "laser_energy");
  }
}
