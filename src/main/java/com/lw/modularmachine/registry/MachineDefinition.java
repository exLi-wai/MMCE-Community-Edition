package com.lw.modularmachine.registry;

import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;

import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** The registered holders produced by one block declaration. */
public final class MachineDefinition<B extends Block> {

    private final DeferredBlock<B> block;
    private final @Nullable DeferredItem<? extends Item> item;
    private final @Nullable DeferredHolder<BlockEntityType<?>, ?> entity;
    private final Map<String, DeferredHolder<MenuType<?>, ?>> menus;

    MachineDefinition(
                      DeferredBlock<B> block,
                      @Nullable DeferredItem<? extends Item> item,
                      @Nullable DeferredHolder<BlockEntityType<?>, ?> entity,
                      Map<String, DeferredHolder<MenuType<?>, ?>> menus) {
        this.block = block;
        this.item = item;
        this.entity = entity;
        this.menus = Collections.unmodifiableMap(new LinkedHashMap<>(menus));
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

    public <T extends AbstractContainerMenu> @Nullable DeferredHolder<MenuType<?>, MenuType<T>> menuHolder() {
        if (menus.isEmpty()) {
            return null;
        }
        return menuHolder(menus.keySet().stream().reduce((first, second) -> second).orElseThrow());
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public <T extends AbstractContainerMenu> @Nullable DeferredHolder<MenuType<?>, MenuType<T>> menuHolder(String name) {
        var holder = menus.get(name);
        if (holder == null) {
            return null;
        }
        return (DeferredHolder) holder;
    }
}
