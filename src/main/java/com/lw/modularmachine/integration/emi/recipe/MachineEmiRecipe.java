package com.lw.modularmachine.integration.emi.recipe;

import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.screen.StructureThumbnail;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.minecraft.registry.RegisteredMachineItems;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import dev.emi.emi.api.recipe.BasicEmiRecipe;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.WidgetHolder;

import java.util.ArrayList;
import java.util.List;

public final class MachineEmiRecipe extends BasicEmiRecipe {

    private final ClientMachineCatalog.Machine machine;

    public MachineEmiRecipe(EmiRecipeCategory category, ClientMachineCatalog.Machine machine) {
        super(category,
                ResourceLocation.fromNamespaceAndPath(machine.id().getNamespace(), "/structure/" + machine.id().getPath()),
                StructureThumbnail.WIDTH, StructureThumbnail.HEIGHT);
        this.machine = machine;
    }

    @Override
    public List<EmiIngredient> getCatalysts() {
        var result = new ArrayList<EmiIngredient>();
        result.add(EmiStack.of(MachineRegistries.CONTROLLER.get()));
        result.add(EmiStack.of(MachineRegistries.FACTORY_CONTROLLER.get()));
        add(result, RegisteredMachineItems.controller(machine.id()));
        add(result, RegisteredMachineItems.factory(machine.id()));
        add(result, RegisteredMachineItems.blueprint(machine.id()));
        return result;
    }

    private static void add(List<EmiIngredient> result, ItemStack stack) {
        if (!stack.isEmpty()) {
            result.add(EmiStack.of(stack));
        }
    }

    @Override
    public void addWidgets(WidgetHolder widgets) {
        widgets.add(new EmiStructurePreviewWidget(machine, 0, 0, getDisplayWidth(), getDisplayHeight()));
    }
}
