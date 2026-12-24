package com.lw.modularmachine.block;

import com.lw.modularmachine.api.component.ResourceSelectorBlock;

import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Native recipe resource anchors whose structure parts can carry an exact
 * selector.
 */
public final class RecipeResourceHatchBlock<T extends BlockEntity> extends MMBaseBlock<T> implements ResourceSelectorBlock {

    public RecipeResourceHatchBlock(Properties properties) {
        super(properties);
    }
}
