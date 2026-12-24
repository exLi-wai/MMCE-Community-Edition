package com.lw.modularmachine.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import com.mojang.serialization.MapCodec;

import java.util.function.Supplier;

/**
 * A separate entity-bearing block keeps uncoloured components free of block
 * entities.
 */
public final class ColoredStatedMachineComponentBlock extends StatedMachineComponentBlock implements EntityBlock {

    private final Supplier<BlockEntityType<?>> entityType;

    public ColoredStatedMachineComponentBlock(Properties properties, Supplier<BlockEntityType<?>> entityType) {
        super(properties);
        this.entityType = entityType;
    }

    @Override
    protected MapCodec<? extends StatedMachineComponentBlock> codec() {
        return MapCodec.unit(this);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos position, BlockState state) {
        return entityType.get().create(position, state);
    }
}
