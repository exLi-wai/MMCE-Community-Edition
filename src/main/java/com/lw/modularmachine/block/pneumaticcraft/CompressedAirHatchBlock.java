package com.lw.modularmachine.block.pneumaticcraft;

import com.lw.modularmachine.api.component.ResourceSelectorBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.pneumaticcraft.CompressedAirHatchBlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public final class CompressedAirHatchBlock extends MMBaseBlock<CompressedAirHatchBlockEntity> implements ResourceSelectorBlock {

    public CompressedAirHatchBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos position, Player player, BlockHitResult hit) {
        if (!level.isClientSide) {
            var hatch = getBlockEntity(level, position);
            if (hatch != null) {
                hatch.openMenu(player);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos position, BlockState replacement, boolean moving) {
        if (!level.isClientSide && !state.is(replacement.getBlock())) {
            var hatch = getBlockEntity(level, position);
            if (hatch != null) {
                hatch.dropUpgrades();
            }
        }
        super.onRemove(state, level, position, replacement, moving);
    }
}
