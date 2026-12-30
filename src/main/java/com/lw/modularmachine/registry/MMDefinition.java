package com.lw.modularmachine.registry;

import com.lw.modularmachine.block.MMBaseBlock;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Supplier;

/** A submitted declaration. Object resolution stays with NeoForge. */
public interface MMDefinition<R, T extends R> extends Supplier<T> {

    DeferredHolder<R, T> holder();

    default ResourceLocation id() {
        return holder().getId();
    }

    default boolean isBound() {
        return holder().isBound();
    }

    @Override
    default T get() {
        return holder().get();
    }

    record Entry<R, T extends R>(DeferredHolder<R, T> holder) implements MMDefinition<R, T> {}

    record ItemEntry<I extends Item>(DeferredItem<I> holder) implements MMDefinition<Item, I>, ItemLike {

        @Override
        public I asItem() {
            return get();
        }
    }

    sealed class BlockEntry<B extends Block, I extends BlockItem> implements MMDefinition<Block, B>, ItemLike {

        private final DeferredBlock<B> holder;
        private final @Nullable ItemEntry<I> item;
        private final List<MachineMenu<?>> menus;

        BlockEntry(DeferredBlock<B> holder, @Nullable ItemEntry<I> item, List<MachineMenu<?>> menus) {
            this.holder = holder;
            this.item = item;
            this.menus = List.copyOf(menus);
        }

        @Override
        public DeferredBlock<B> holder() {
            return holder;
        }

        @Override
        public Item asItem() {
            return get().asItem();
        }

        public @Nullable ItemEntry<I> item() {
            return item;
        }

        public DeferredItem<I> itemHolder() {
            if (item == null) {
                throw new IllegalStateException("No block item declared for " + id());
            }
            return item.holder();
        }

        public List<MachineMenu<?>> menus() {
            return menus;
        }

        public <M extends AbstractContainerMenu> MachineMenu<M> menu(MachineMenu<M> key) {
            if (!menus.contains(key)) {
                throw new IllegalArgumentException("Menu " + key.name() + " does not belong to " + id());
            }
            return key;
        }
    }

    final class EntityBlockEntry<B extends MMBaseBlock<T>, T extends BlockEntity, I extends BlockItem> extends BlockEntry<B, I> {

        private final Entry<BlockEntityType<?>, BlockEntityType<T>> entity;

        EntityBlockEntry(DeferredBlock<B> holder, @Nullable ItemEntry<I> item, List<MachineMenu<?>> menus,
                         Entry<BlockEntityType<?>, BlockEntityType<T>> entity) {
            super(holder, item, menus);
            this.entity = entity;
        }

        public Entry<BlockEntityType<?>, BlockEntityType<T>> entity() {
            return entity;
        }

        public BlockEntityType<T> entityType() {
            return entity.get();
        }

        public DeferredHolder<BlockEntityType<?>, BlockEntityType<T>> entityHolder() {
            return entity.holder();
        }
    }
}
