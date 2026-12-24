package com.lw.modularmachine.block.ae2;

import com.lw.modularmachine.api.component.ResourceSelectorBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

import java.util.List;

public final class PatternMirrorBlock extends MMBaseBlock<PatternMirrorBlockEntity> implements ResourceSelectorBlock {

    public PatternMirrorBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        var drops = super.getDrops(state, params);
        var mirror = matchingEntity(params.getOptionalParameter(LootContextParams.BLOCK_ENTITY));
        if (mirror != null) {
            writeDropData(drops, mirror, stack -> mirror.saveWithoutMetadata(params.getLevel().registryAccess()));
        }
        return drops;
    }
}
