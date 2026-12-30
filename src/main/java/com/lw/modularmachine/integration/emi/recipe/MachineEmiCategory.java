package com.lw.modularmachine.integration.emi.recipe;

import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.render.EmiRenderable;

public final class MachineEmiCategory extends EmiRecipeCategory {

    private final ClientMachineCatalog.Machine machine;
    private final boolean structure;

    public MachineEmiCategory(ResourceLocation id, EmiRenderable icon, ClientMachineCatalog.Machine machine, boolean structure) {
        super(id, icon);
        this.machine = machine;
        this.structure = structure;
    }

    @Override
    public Component getName() {
        if (structure) {
            return Component.translatable("emi.category.mmcece.structure");
        }

        return Component.translatable(
                "emi.category.mmcece.recipe",
                Component.translatable(ClientMachineCatalog.translation(machine.id())));
    }
}
