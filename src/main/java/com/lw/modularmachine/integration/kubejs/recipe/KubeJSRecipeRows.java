package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Mutable rows owned by one recipe builder, detached from the script-provided
 * stacks.
 */
final class KubeJSRecipeRows {

    private KubeJSRecipeRows() {}

    abstract static class ResourceRow {

        int triggerTime;
        boolean triggerRepeatable;
        double chance = 1;
        boolean ignoreOutputCheck;
        String selector;

        ResourceRow(String selector) {
            this.selector = selector;
        }

        KubeJSRowEditSupport edits(boolean output, boolean perTick) {
            var trigger = perTick ? null : new KubeJSRowEditSupport.TriggerEditable(
                    triggerTime,
                    this::setTriggerTime,
                    repeatable -> triggerRepeatable = repeatable);
            return KubeJSRowEditSupport.resource(
                    value -> selector = value,
                    value -> chance = value,
                    trigger,
                    output,
                    ignored -> ignoreOutputCheck = ignored);
        }

        private void setTriggerTime(int ticks) {
            if (ticks > 0 && ignoreOutputCheck) {
                throw new IllegalArgumentException(KubeJSRowEditSupport.COMPLETE_SPACE);
            }
            triggerTime = ticks;
        }
    }

    static final class ItemRow extends ResourceRow {

        final ItemStack prototype;
        long amount;
        long minAmount;
        long maxAmount;
        int consumeDurability;
        boolean parallelUnaffected;
        String match = "exact";
        ItemAllocationMode allocation = ItemAllocationMode.AUTO;
        ItemStack preview;
        ResourceLocation checker;
        RecipeItemCallbacks.Checker inlineChecker;
        final List<ResourceLocation> itemModifiers = new ArrayList<>();
        final Map<ResourceLocation, RecipeItemCallbacks.Modifier> inlineModifiers = new LinkedHashMap<>();
        final Map<ResourceLocation, RecipeItemCallbacks.InputModifier> inlineInputModifiers = new LinkedHashMap<>();

        ItemRow(ItemStack prototype, long amount) {
            super("");
            this.prototype = prototype;
            this.amount = amount;
        }
    }

    static final class ChemicalRow extends ResourceRow {

        final ResourceLocation chemical;
        final long amount;

        ChemicalRow(ResourceLocation chemical, long amount) {
            super("");
            this.chemical = chemical;
            this.amount = amount;
        }

        ChemicalRequirement requirement() {
            return new ChemicalRequirement(chemical, amount, selector, chance, ignoreOutputCheck);
        }
    }

    static final class FluidRow extends ResourceRow {

        final FluidStack stack;
        boolean parallelUnaffected;

        FluidRow(FluidStack stack) {
            super(null);
            this.stack = stack;
        }

        FluidRequirement requirement() {
            var requirement = selector == null ?
                    new FluidRequirement(stack, chance, parallelUnaffected) :
                    new FluidRequirement(stack, chance, parallelUnaffected, selector);
            return requirement.withIgnoreOutputCheck(ignoreOutputCheck);
        }
    }
}
