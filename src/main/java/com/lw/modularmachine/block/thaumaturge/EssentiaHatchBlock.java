package com.lw.modularmachine.block.thaumaturge;

import com.lw.modularmachine.api.component.ResourceSelectorBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.thaumaturge.EssentiaComponent;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import com.leclowndu93150.thaumaturge.content.item.PhialItem;

public final class EssentiaHatchBlock<T extends BlockEntity> extends MMBaseBlock<T> implements ResourceSelectorBlock {

    public EssentiaHatchBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos position, Player player, InteractionHand hand, BlockHitResult hit) {
        if (!(stack.getItem() instanceof PhialItem) || player.isSecondaryUseActive()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (player.isSpectator() || !player.mayBuild() || !level.mayInteract(player, position)) {
            return ItemInteractionResult.FAIL;
        }
        if (level.isClientSide) {
            return ItemInteractionResult.SUCCESS;
        }
        return getBlockEntity(level, position) instanceof EssentiaComponent.Host hatch && hatch.transferPhial(stack, player, hand) ? ItemInteractionResult.CONSUME : ItemInteractionResult.FAIL;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos position, Player player, BlockHitResult hit) {
        if (!player.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide && !player.isSpectator() && player.mayBuild() && level.mayInteract(player, position) && getBlockEntity(level, position) instanceof EssentiaComponent.Host hatch) {
            hatch.recoverContents();
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos position, BlockState replacement, boolean moving) {
        if (!level.isClientSide && !state.is(replacement.getBlock()) && getBlockEntity(level, position) instanceof EssentiaComponent.Host hatch) {
            hatch.dropContents();
        }
        super.onRemove(state, level, position, replacement, moving);
    }
}
