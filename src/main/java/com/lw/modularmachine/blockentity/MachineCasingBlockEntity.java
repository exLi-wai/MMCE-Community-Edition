package com.lw.modularmachine.blockentity;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.registry.MachineRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

public class MachineCasingBlockEntity extends BlockEntity implements MachineColorable {
  private final MachineColorState colorState = new MachineColorState();

  public MachineCasingBlockEntity(BlockPos pos, BlockState state) {
    this(MachineRegistries.CASING_ENTITY.get(), pos, state);
  }

  protected MachineCasingBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
    super(type, pos, state);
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
  public void setMachineColor(int color) {
    if (colorState.assign(color)) {
      MachineColorable.update(this);
    }
  }

  @Override
  protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
    super.saveAdditional(tag, registries);
    MachineColorable.save(this, tag, colorState.color());
  }

  @Override
  protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
    super.loadAdditional(tag, registries);
    colorState.restore(tag);
  }

  @Override
  public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
    return saveWithoutMetadata(registries);
  }
}
