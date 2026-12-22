package com.lw.modularmachine.block.mmcece;

import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.mmcece.SmartInterfaceBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.ChatFormatting;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.TooltipFlag;
import java.util.List;

public final class SmartInterfaceBlock extends MMBaseBlock<SmartInterfaceBlockEntity> {

  public SmartInterfaceBlock(Properties properties) {
    super(properties);
  }

  @Override
  public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
    tooltip.add(Component.translatable("tooltip.mmcece.smart_interface").withStyle(ChatFormatting.GRAY));
  }

  @Override
  protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
    return openMenu(level, pos, player);
  }
}
