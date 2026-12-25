package com.lw.modularmachine.client.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.client.recipe.MachineRecipeLayout.Part;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/** Geometry can be shared between recipes. Stacks, choices and artwork belong to one recipe. */
public sealed interface RecipeDisplayRow {

    Part part();

    default RecipeDisplayDescriptor descriptor() {
        return part().kind().descriptor();
    }

    final class ItemRow implements RecipeDisplayRow {

        private final Part part;
        private final ItemAmount amount;
        private final IngredientArrayData.Group group;
        private final List<MachineRecipeItemChoices.Entry> choices;
        private final ItemStack display;

        ItemRow(Part part, ItemAmount amount) {
            this.part = part;
            this.amount = amount;
            group = null;
            choices = part.input() ? MachineRecipeItemChoices.ordinary(amount) : List.of();
            display = amount.displayStack();
        }

        ItemRow(Part part, IngredientArrayData.Group group) {
            this.part = part;
            amount = null;
            this.group = group;
            choices = MachineRecipeItemChoices.group(group);
            display = ItemStack.EMPTY;
        }

        @Override
        public Part part() {
            return part;
        }

        public boolean hasAlternatives() {
            // Even an empty tag needs an alternative slot and the no-matches tooltip.
            return group != null || part.input() && amount.matcher().isPresent();
        }

        public List<MachineRecipeItemChoices.Entry> choices() {
            return choices;
        }

        public ItemAmount amount() {
            return Objects.requireNonNull(amount, "An ingredient group has no single item amount");
        }

        @Nullable
        IngredientArrayData.Group group() {
            return group;
        }

        ItemStack display() {
            return display;
        }

        public ItemStack previewStack() {
            return group == null ? amount.previewStack() : ItemStack.EMPTY;
        }
    }

    record FluidRow(Part part, FluidRequirement requirement, boolean perTick, FluidStack stack) implements RecipeDisplayRow {

        FluidRow(Part part, FluidRequirement requirement, boolean perTick) {
            this(part, requirement, perTick, requirement.stack());
        }

        @Override
        public FluidStack stack() {
            return stack.copy();
        }

        FluidStack display() {
            return stack;
        }
    }

    record ChemicalRow(Part part, ChemicalRequirement requirement, boolean perTick) implements RecipeDisplayRow {}

    record ArtworkRow(Part part, LegacyRecipeResources.Entry entry) implements RecipeDisplayRow {

        public ArtworkRow {
            if (part.ingredientSlot()) {
                throw new IllegalArgumentException("Native ingredient cannot be displayed as artwork");
            }
        }

        void draw(GuiGraphics graphics, double tick) {
            entry.artwork().draw(graphics, part.x(), part.y(), tick);
        }

        List<Component> tooltip() {
            return entry.tooltip().get();
        }
    }
}
