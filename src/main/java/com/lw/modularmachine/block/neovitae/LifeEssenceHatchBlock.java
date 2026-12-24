package com.lw.modularmachine.block.neovitae;

import com.lw.modularmachine.api.component.ResourceSelectorBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.neovitae.LifeEssenceHatchBlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public final class LifeEssenceHatchBlock extends MMBaseBlock<LifeEssenceHatchBlockEntity> implements ResourceSelectorBlock {

    public LifeEssenceHatchBlock(Properties properties) {
        super(properties.noOcclusion());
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
                var orb = hatch.removeForDrop();
                if (!orb.isEmpty()) {
                    Containers.dropItemStack(level, position.getX(), position.getY(), position.getZ(), orb);
                }
            }
        }
        super.onRemove(state, level, position, replacement, moving);
    }
}
