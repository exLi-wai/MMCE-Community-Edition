package com.lw.modularmachine.client.registration;

import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.item.MachineBlueprintItem;
import com.lw.modularmachine.item.controller.DedicatedControllerItem;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;

/** Registered items survive reloads. Only offer machines in the last complete server catalog. */
final class ClientMachineItems {

    private ClientMachineItems() {}

    static void filterCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTab() != MachineRegistries.TAB.get()) {
            return;
        }
        var hidden = event.getParentEntries().stream().filter(stack -> unavailable(stack.getItem())).toList();
        for (var stack : hidden) {
            event.remove(stack, CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
        }
    }

    static boolean unavailable(Item item) {
        if (!ClientMachineCatalog.hasPublishedGeneration()) {
            return false;
        }
        var machines = ClientMachineCatalog.machines();

        return switch (item) {
            case MachineBlueprintItem blueprint -> !machines.containsKey(blueprint.machineId());
            case DedicatedControllerItem controller -> !machines.containsKey(controller.entry().machine());
            default -> false;
        };
    }
}
