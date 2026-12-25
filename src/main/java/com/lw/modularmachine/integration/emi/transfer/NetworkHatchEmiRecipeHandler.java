package com.lw.modularmachine.integration.emi.transfer;

import com.lw.modularmachine.integration.emi.recipe.MachineEmiItemRecipe;
import com.lw.modularmachine.machine.network.NetworkHatchRecipePlan;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.network.chat.Component;

import dev.emi.emi.api.EmiApi;
import dev.emi.emi.api.recipe.EmiPlayerInventory;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.handler.EmiCraftContext;
import dev.emi.emi.api.recipe.handler.EmiRecipeHandler;
import dev.emi.emi.api.stack.EmiStack;

import java.util.List;

public final class NetworkHatchEmiRecipeHandler implements EmiRecipeHandler<NetworkHatchMenu> {

    @Override
    public EmiPlayerInventory getInventory(AbstractContainerScreen<NetworkHatchMenu> screen) {
        var items = Minecraft.getInstance().player.getInventory().items;
        return new EmiPlayerInventory(items.stream().filter(stack -> !stack.isEmpty()).map(EmiStack::of).toList());
    }

    @Override
    public boolean alwaysDisplaySupport(EmiRecipe recipe) {
        return false;
    }

    @Override
    public boolean supportsRecipe(EmiRecipe recipe) {
        var screen = EmiApi.getHandledScreen();
        return recipe instanceof MachineEmiItemRecipe && screen != null && screen.getMenu() instanceof NetworkHatchMenu menu && menu.hatch().resources().kind().isInput();
    }

    @Override
    public boolean canCraft(EmiRecipe recipe, EmiCraftContext<NetworkHatchMenu> context) {
        return preview(recipe, context).error() == NetworkHatchRecipePlan.Error.NONE;
    }

    @Override
    public boolean craft(EmiRecipe recipe, EmiCraftContext<NetworkHatchMenu> context) {
        var plan = preview(recipe, context);
        return plan.error() == NetworkHatchRecipePlan.Error.NONE && context.getScreenHandler().requestRecipe(recipe.getId(), 0, plan.targets());
    }

    @Override
    public List<ClientTooltipComponent> getTooltip(EmiRecipe recipe, EmiCraftContext<NetworkHatchMenu> context) {
        var message = Component.translatable(preview(recipe, context).error().tooltipKey());
        return List.of(ClientTooltipComponent.create(message.getVisualOrderText()));
    }

    private static NetworkHatchRecipePlan preview(EmiRecipe recipe, EmiCraftContext<NetworkHatchMenu> context) {
        if (context.getType() != EmiCraftContext.Type.FILL_BUTTON || !(recipe instanceof MachineEmiItemRecipe machine)) {
            return NetworkHatchRecipePlan.unavailable();
        }
        return context.getScreenHandler().previewRecipe(machine.definition());
    }
}
