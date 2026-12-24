package com.lw.modularmachine.block.neovitae;

import com.lw.modularmachine.api.component.ResourceSelectorBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.neovitae.MeteorHatchBlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

public final class MeteorHatchBlock extends MMBaseBlock<MeteorHatchBlockEntity> implements ResourceSelectorBlock {

    public MeteorHatchBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos position, BlockState replacement, boolean moving) {
        if (level instanceof ServerLevel server && !state.is(replacement.getBlock())) {
            var hatch = getBlockEntity(server, position);
            if (hatch != null) {
                hatch.transferLaunch(server);
            }
        }
        super.onRemove(state, level, position, replacement, moving);
    }
}
