package com.lw.modularmachine.blockentity;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

public final class StatedMachineComponentBlockEntity extends BlockEntity implements MachineColorable {
  private final MachineColorState colorState = new MachineColorState();

  public StatedMachineComponentBlockEntity(BlockEntityType<?> type, BlockPos position, BlockState state) {
    super(type, position, state);
  }

  @Override
  public int machineColor() {
    return colorState.color();
  }

  @Override
  public boolean machineColorAssigned() {
    return colorState.assigned();
  }

  @Override
  public void setMachineColor(int value) {
    if (colorState.assign(value)) {
      MachineColorable.update(this);
    }
  }

  @Override
  protected void saveAdditional(CompoundTag data, HolderLookup.Provider registries) {
    super.saveAdditional(data, registries);
    MachineColorable.save(this, data, colorState.color());
  }

  @Override
  protected void loadAdditional(CompoundTag data, HolderLookup.Provider registries) {
    super.loadAdditional(data, registries);
    colorState.restore(data);
  }

  @Override
  public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
    return saveWithoutMetadata(registries);
  }
}
