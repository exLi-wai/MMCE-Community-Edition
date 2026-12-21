package com.lw.modularmachine.block.astralsorcery;

import com.lw.modularmachine.blockentity.astralsorcery.StarlightInputHatch;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightOutputHatch;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightComponent;
import com.lw.modularmachine.block.TickingRecipeHatchBlock;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.StarlightInputTier;
import hellfirepvp.astralsorcery.common.lib.BlocksAS;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public final class StarlightHatchBlock extends TickingRecipeHatchBlock {
  private final boolean input;

  public StarlightHatchBlock(Properties properties, boolean input) {
    super(properties, input ? StarlightInputHatch::new : StarlightOutputHatch::new);
    this.input = input;
  }

  @Override
  public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
    if (!input) {
      return;
    }
    var tier = StarlightComponent.inputTier(defaultBlockState());
    int capacity = MachineConfig.starlightInputCapacity(tier);
    tooltip
        .add(Component.translatable("tooltip.mmcece.starlight_input_hatch", capacity).withStyle(ChatFormatting.GRAY));
    if (capacity == tier.capacity()) {
      var altar = tier == StarlightInputTier.BASIC ? BlocksAS.ALTAR_RESONANCE.get() : BlocksAS.ALTAR_RADIANCE.get();
      String comparison = tier == StarlightInputTier.BRILLIANT ? "tooltip.mmcece.starlight_input_hatch.four_times" : "tooltip.mmcece.starlight_input_hatch.same";
      tooltip.add(Component.translatable(comparison, altar.getName()).withStyle(ChatFormatting.GRAY));
    }
  }

  @Override
  protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos position, Player player, BlockHitResult hit) {
    if (!level.isClientSide && level.getBlockEntity(position) instanceof StarlightComponent.Host hatch) {
      hatch.keyedPort().openMenu(player);
    }
    return InteractionResult.sidedSuccess(level.isClientSide);
  }

  @Override
  protected void onRemove(BlockState state, Level level, BlockPos position, BlockState replacement, boolean moving) {
    if (!state.is(replacement.getBlock()) && level.getBlockEntity(position) instanceof StarlightComponent.Host hatch) {
      hatch.keyedPort().owner().onTileEntityRemove(level, position);
    }
    super.onRemove(state, level, position, replacement, moving);
  }
}
