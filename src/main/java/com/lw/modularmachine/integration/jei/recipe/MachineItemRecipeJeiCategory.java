package com.lw.modularmachine.integration.jei.recipe;

import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.recipe.MachineRecipeDisplay;
import com.lw.modularmachine.client.recipe.MachineRecipeItemChoices;
import com.lw.modularmachine.client.recipe.MachineRecipeLayout;
import com.lw.modularmachine.integration.mekanism.jei.MekanismRecipeIngredients;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.util.Mods;
import com.lw.modularmachine.util.minecraft.registry.RegisteredMachineItems;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.helpers.IJeiHelpers;
import mezz.jei.api.helpers.IPlatformFluidHelper;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class MachineItemRecipeJeiCategory implements IRecipeCategory<MachineRecipeJeiPage> {

    private final ResourceLocation machine;
    private final RecipeType<MachineRecipeJeiPage> type;
    private final Map<MachineRecipe, MachineRecipeLayout> layouts;
    private final int width, height;
    private final IIngredientType<FluidStack> fluidType;
    private final IIngredientRenderer<ItemStack> itemTooltip;
    private final IIngredientRenderer<FluidStack> fluidTooltip;
    private final IDrawable icon;
    // View ownership ends when JEI drops a layout; values retain no view reference.
    private final Map<IRecipeSlotView, Map<ITypedIngredient<?>, MachineRecipeItemChoices.Entry>> displayedChoices = new WeakHashMap<>();

    @SuppressWarnings("unchecked")
    public MachineItemRecipeJeiCategory(IJeiHelpers helpers, ResourceLocation machine, List<MachineRecipe> recipes) {
        this.machine = machine;
        type = new RecipeType<>(
                ResourceLocation.fromNamespaceAndPath("mmcece", "machine/" + machine.getNamespace() + "/" + machine.getPath()),
                MachineRecipeJeiPage.class);
        layouts = MachineRecipeLayout.perRecipe(recipes);
        width = layouts.values().stream().mapToInt(layout -> layout.width).max().orElse(34);
        height = layouts.values().stream().mapToInt(layout -> layout.height).max().orElse(18);
        var gui = helpers.getGuiHelper();
        fluidType = ((IPlatformFluidHelper<FluidStack>) helpers.getPlatformFluidHelper()).getFluidIngredientType();
        var ingredients = helpers.getIngredientManager();
        itemTooltip = ingredients.getIngredientRenderer(VanillaTypes.ITEM_STACK);
        fluidTooltip = new RecipeSlotTooltipRenderer<>(ingredients.getIngredientRenderer(fluidType), 18);
        var registeredController = RegisteredMachineItems.controller(machine);
        icon = registeredController.isEmpty() ? gui.createBlankDrawable(16, 16) : gui
                .createDrawableIngredient(VanillaTypes.ITEM_STACK, registeredController);
    }

    @Override
    public RecipeType<MachineRecipeJeiPage> getRecipeType() {
        return type;
    }

    @Override
    public Component getTitle() {
        return Component.translatable(ClientMachineCatalog.translation(machine));
    }

    @Override
    public IDrawable getIcon() {
        return icon;
    }

    @Override
    public int getWidth() {
        return width;
    }

    @Override
    public int getHeight() {
        return height;
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, MachineRecipeJeiPage page, IFocusGroup focuses) {
        var recipe = page.recipes().getFirst().value();
        var layout = layouts.get(recipe);
        for (var part : layout.parts) {
            if (!part.ingredientSlot()) {
                continue;
            }
            var slot = part.input() ? builder.addInputSlot() : builder.addOutputSlot();
            if (part.kind() == MachineRecipeLayout.Kind.FLUID) {
                slot.setPosition(part.x(), part.y());
            } else {
                slot.setPosition(part.x() + 1, part.y() + 1).setHoverPadding(1, 1, 1, 1);
            }
            switch (part.kind()) {
                case ITEM -> {
                    var alternatives = layout.itemAlternatives(part);
                    if (!layout.alternativeItemSlot(part)) {
                        var amount = part.itemAmount(recipe);
                        var display = amount.displayStack();
                        slot.addItemStack(amount.ingredientStack()).setCustomRenderer(
                                VanillaTypes.ITEM_STACK,
                                new RecipeSlotTooltipRenderer<>(itemTooltip, 16, stack -> display));
                    } else {
                        slot.setSlotName(alternativeSlotName(part));
                        for (var choice : alternatives) {
                            var stack = choice.stack();
                            stack.setCount((int) Math.min(choice.amount(), Integer.MAX_VALUE));
                            slot.addItemStack(stack);
                        }
                        slot.setCustomRenderer(VanillaTypes.ITEM_STACK, new RecipeSlotTooltipRenderer<>(itemTooltip, 16));
                    }
                }
                case FLUID -> slot.addIngredient(fluidType, layout.copyFluid(part)).setCustomRenderer(fluidType, fluidTooltip);
                case CHEMICAL -> {
                    var row = MachineRecipeDisplay.chemical(recipe, part);
                    if (row != null && Mods.MEKANISM.isLoaded()) {
                        MekanismRecipeIngredients.addChemical(slot, row);
                    }
                }
            }
            slot.addRichTooltipCallback((view, tooltip) -> tooltip.addAll(MachineRecipeDisplay.tooltip(recipe, layout, part)));
        }
    }

    @Override
    public void draw(MachineRecipeJeiPage page, IRecipeSlotsView slots, GuiGraphics graphics, double mouseX, double mouseY) {
        var recipe = page.recipes().getFirst().value();
        var layout = layouts.get(recipe);
        MachineRecipeDisplay.draw(graphics, recipe, layout);
        for (var part : layout.parts) {
            var alternatives = layout.itemAlternatives(part);
            if (alternatives.isEmpty()) {
                continue;
            }
            slots.findSlotByName(alternativeSlotName(part))
                    .ifPresent(slot -> slot.getDisplayedIngredient().ifPresent(selected -> {
                        var stack = selected.getIngredient(VanillaTypes.ITEM_STACK).orElseThrow();
                        // Use the original, unfiltered registration order. A focus may narrow
                        // the rotation, and an int stack count cannot preserve long quantities.
                        var mapping = displayedChoices.computeIfAbsent(slot, view -> {
                            var entries = new IdentityHashMap<ITypedIngredient<?>, MachineRecipeItemChoices.Entry>();
                            var original = view.getAllIngredientsList();
                            for (int index = 0; index < Math.min(original.size(), alternatives.size()); index++) {
                                entries.put(original.get(index), alternatives.get(index));
                            }
                            return entries;
                        });
                        var choice = mapping.get(selected);
                        if (choice != null) {
                            var display = stack;
                            if (part.index() < recipe.inputs().size() && !part.itemAmount(recipe).previewStack().isEmpty()) {
                                display = part.itemAmount(recipe).previewStack();
                            }
                            MachineRecipeDisplay.drawItem(graphics, display, choice.amount(), part.x() + 1, part.y() + 1);
                        }
                    }));
        }
    }

    private static String alternativeSlotName(MachineRecipeLayout.Part part) {
        return "item_alternatives_" + part.index();
    }

    @Override
    public void createRecipeExtras(IRecipeExtrasBuilder extras, MachineRecipeJeiPage page, IFocusGroup focuses) {
        var recipe = page.recipes().getFirst().value();
        var layout = layouts.get(recipe);
        layout.addRecipeTooltips(recipe, (lines, x, y, w, h) -> extras.addTooltipArea(x, y, w, h).setTooltip(lines));
        for (var part : layout.parts) {
            if (!part.ingredientSlot()) {
                extras.addTooltipArea(part.x(), part.y(), part.kind().width, part.kind().height)
                        .setTooltip(tooltip -> tooltip.addAll(MachineRecipeDisplay.tooltip(recipe, layout, part)));
            }
        }
    }

    @Override
    public ResourceLocation getRegistryName(MachineRecipeJeiPage page) {
        return page.recipes().getFirst().id();
    }

    @Override
    public List<ResourceLocation> getSourceRecipeIds(MachineRecipeJeiPage page) {
        return page.sourceIds();
    }
}
