package com.lw.modularmachine.block.pneumaticcraft;

import com.lw.modularmachine.blockentity.pneumaticcraft.CompressedAirHatchBlockEntity;
import com.lw.modularmachine.block.TickingRecipeHatchBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public final class CompressedAirHatchBlock extends TickingRecipeHatchBlock {
  public CompressedAirHatchBlock(Properties properties) {
    super(properties, CompressedAirHatchBlockEntity::new);
  }

  @Override
  protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos position, Player player, BlockHitResult hit) {
    if (!level.isClientSide && level.getBlockEntity(position) instanceof CompressedAirHatchBlockEntity hatch) {
      hatch.openMenu(player);
    }
    return InteractionResult.sidedSuccess(level.isClientSide);
  }

  @Override
  protected void onRemove(BlockState state, Level level, BlockPos position, BlockState replacement, boolean moving) {
    if (!level.isClientSide
        && !state.is(replacement.getBlock())
        && level.getBlockEntity(position) instanceof CompressedAirHatchBlockEntity hatch) {
      hatch.dropUpgrades();
    }
    super.onRemove(state, level, position, replacement, moving);
  }
}
