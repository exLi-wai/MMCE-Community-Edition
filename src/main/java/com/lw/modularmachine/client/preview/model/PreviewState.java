package com.lw.modularmachine.client.preview.model;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;

import org.jetbrains.annotations.Nullable;

/** Internal client-thread capture. Workers use item identity only, never a block or item callback. */
public record PreviewState(boolean air, @Nullable Item material, boolean entity) {

    public static PreviewState capture(BlockState state) {
        var item = state.getBlock().asItem();

        return new PreviewState(state.isAir(), item == Items.AIR ? null : item, entityCandidate(state));
    }

    public static boolean entityCandidate(BlockState state) {
        return state.hasBlockEntity() || state.getRenderShape() == RenderShape.ENTITYBLOCK_ANIMATED;
    }
}
