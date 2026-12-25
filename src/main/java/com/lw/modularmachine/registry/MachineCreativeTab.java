package com.lw.modularmachine.registry;

import com.lw.modularmachine.registry.MachineBlockCatalog.CreativeSection;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.level.ItemLike;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;

import java.util.function.Consumer;

import static com.lw.modularmachine.registry.MachineRegistries.BLOCK_CATALOG;
import static com.lw.modularmachine.registry.MachineRegistries.BLUEPRINTS;
import static com.lw.modularmachine.registry.MachineRegistries.CONFIGURATION_CARD;
import static com.lw.modularmachine.registry.MachineRegistries.CONTROLLER;
import static com.lw.modularmachine.registry.MachineRegistries.DEDICATED_CONTROLLERS;
import static com.lw.modularmachine.registry.MachineRegistries.DEDICATED_FACTORIES;
import static com.lw.modularmachine.registry.MachineRegistries.MODULARIUM_INGOT;
import static com.lw.modularmachine.registry.MachineRegistries.PROJECTOR;
import static com.lw.modularmachine.registry.MachineRegistries.RANGED_CONSTRUCT_TOOL;
import static com.lw.modularmachine.registry.MachineRegistries.WRENCH;

/**
 * Creative inventory ordering is independent of block registration ordering.
 */
final class MachineCreativeTab {

    private MachineCreativeTab() {}

    static CreativeModeTab create() {
        return CreativeModeTab.builder().title(Component.translatable("itemGroup.mmcece.machines"))
                .icon(() -> CONTROLLER.asItem().getDefaultInstance())
                .displayItems(MachineCreativeTab::displayItems).build();
    }

    private static void displayItems(CreativeModeTab.ItemDisplayParameters parameters, CreativeModeTab.Output output) {
        forEachEntry(
                BLOCK_CATALOG,
                DEDICATED_CONTROLLERS.values(),
                DEDICATED_FACTORIES.values(),
                BLUEPRINTS.values(),
                holder -> output.accept(holder.get()));
    }

    static void forEachEntry(MachineBlockCatalog catalog, Iterable<? extends DeferredBlock<?>> controllers, Iterable<? extends DeferredBlock<?>> factories, Iterable<? extends DeferredItem<?>> blueprints, Consumer<DeferredHolder<?, ? extends ItemLike>> output) {
        for (var section : CreativeSection.values()) {
            catalog.blocks(section).forEach(output);
            if (section == CreativeSection.CONTROLLERS) {
                controllers.forEach(output);
                factories.forEach(output);
            } else if (section == CreativeSection.UPGRADE_BUSES) {
                output.accept(MODULARIUM_INGOT);
                output.accept(WRENCH);
                output.accept(CONFIGURATION_CARD);
                blueprints.forEach(output);
                output.accept(PROJECTOR);
                output.accept(RANGED_CONSTRUCT_TOOL);
            }
        }
    }
}
