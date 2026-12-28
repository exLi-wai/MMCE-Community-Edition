package com.lw.modularmachine.registry;

import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;

import org.jspecify.annotations.Nullable;

/** The registered holders produced by one block declaration. */
public final class MachineDefinition<B extends Block> {

    private final DeferredBlock<B> block;
    private final @Nullable DeferredItem<? extends Item> item;
    private final @Nullable DeferredHolder<BlockEntityType<?>, ?> entity;

    MachineDefinition(
                      DeferredBlock<B> block,
                      @Nullable DeferredItem<? extends Item> item,
                      @Nullable DeferredHolder<BlockEntityType<?>, ?> entity) {
        this.block = block;
        this.item = item;
        this.entity = entity;
    }

    public DeferredBlock<B> block() {
        return block;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public <I extends Item> @Nullable DeferredItem<I> itemHolder() {
        return (DeferredItem) item;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public <T extends BlockEntity> @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<T>> entityHolder() {
        return (DeferredHolder) entity;
    }
}
