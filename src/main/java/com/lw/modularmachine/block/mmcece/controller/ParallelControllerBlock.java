package com.lw.modularmachine.block.mmcece.controller;

import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.mmcece.controller.ParallelControllerBlockEntity;
import com.lw.modularmachine.machine.parallel.ParallelControllerTier;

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

import java.util.List;

public final class ParallelControllerBlock extends MMBaseBlock<ParallelControllerBlockEntity> {

    private final ParallelControllerTier tier;

    public ParallelControllerBlock(Properties properties, ParallelControllerTier tier) {
        super(properties);
        this.tier = tier;
    }

    public ParallelControllerTier tier() {
        return tier;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        String key = "tooltip.mmcece.parallel_controller" + (tier.configurable() ? "" : ".fixed");
        tooltip.add(Component.translatable(key, tier.maximum()).withStyle(ChatFormatting.GRAY));
        if (tier == ParallelControllerTier.PIG) {
            tooltip.add(
                    Component.translatable("tooltip.mmcece.parallel_controller.pig.description").withStyle(ChatFormatting.GRAY));
            tooltip.add(
                    Component.translatable("tooltip.mmcece.parallel_controller.pig.technology").withStyle(ChatFormatting.BLACK));
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos position, Player player, BlockHitResult hit) {
        if (!tier.configurable()) {
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return openMenu(level, position, player, ParallelControllerBlockEntity::schemaSupported);
    }
}
