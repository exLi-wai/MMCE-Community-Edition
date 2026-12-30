package com.lw.modularmachine.integration.emi.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.client.recipe.MachineRecipeDisplay;
import com.lw.modularmachine.client.recipe.MachineRecipeItemChoices;
import com.lw.modularmachine.client.recipe.MachineRecipeLayout;
import com.lw.modularmachine.client.recipe.RecipeDisplayRow;
import com.lw.modularmachine.client.recipe.RecipeDisplayRow.ArtworkRow;
import com.lw.modularmachine.client.recipe.RecipeDisplayRow.ChemicalRow;
import com.lw.modularmachine.client.recipe.RecipeDisplayRow.FluidRow;
import com.lw.modularmachine.client.recipe.RecipeDisplayRow.ItemRow;
import com.lw.modularmachine.integration.mekanism.emi.MekanismEmiIngredients;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.util.Mods;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import com.google.common.collect.Iterators;
import dev.emi.emi.api.neoforge.NeoForgeEmiStack;
import dev.emi.emi.api.recipe.BasicEmiRecipe;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.stack.Comparison;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.stack.ListEmiIngredient;
import dev.emi.emi.api.widget.SlotWidget;
import dev.emi.emi.api.widget.WidgetHolder;

import java.util.ArrayList;
import java.util.List;

public final class MachineEmiItemRecipe extends BasicEmiRecipe {

    private final MachineRecipe recipe;
    private final MachineRecipeLayout layout;
    private final boolean hasExactCosts;

    public MachineEmiItemRecipe(EmiRecipeCategory category, ResourceLocation id, MachineRecipe recipe, MachineRecipeLayout layout) {
        super(category, id, layout.width, layout.height);
        this.recipe = recipe;
        this.layout = layout;
        inputs = allInputs(recipe, layout);
        outputs = allOutputs(recipe);
        long maxPerTick = Long.MAX_VALUE / recipe.duration();
        var chemicals = recipe.chemicals();
        int itemAndFluidCount = recipe.inputs().size() + recipe.outputs().size() + recipe.fluidInputRequirements().size() + recipe.fluidOutputRequirements().size() + recipe.fluidPerTickInputs().size() + recipe.fluidPerTickOutputs().size();
        int chemicalCount = chemicals.inputs().size() + chemicals.outputs().size() + chemicals.perTick().size() + chemicals.perTickOutputs().size();
        int triggeredCount = recipe.triggeredResources().rows().size();
        var groups = layout.itemInputGroups();
        hasExactCosts = inputs.size() + outputs.size() == itemAndFluidCount + groups.size() + chemicalCount + triggeredCount && inputs.stream().noneMatch(EmiIngredient::isEmpty) && recipe.ingredientArrays().inputs().size() == groups.size() && recipe.ingredientArrays().randomOutputs().isEmpty() && groups.stream().allMatch(MachineEmiItemRecipe::hasFixedAlternatives) && chemicals.perTick().stream().noneMatch(row -> row.amount() > maxPerTick) && chemicals.perTickOutputs().stream().noneMatch(row -> row.amount() > maxPerTick);
    }

    @Override
    public boolean supportsRecipeTree() {
        return super.supportsRecipeTree() && hasExactCosts;
    }

    public MachineRecipe definition() {
        return recipe;
    }

    @Override
    public void addWidgets(WidgetHolder widgets) {
        widgets.addDrawable(0, 0, layout.width, layout.height, (graphics, mouseX, mouseY, delta) -> MachineRecipeDisplay.draw(graphics, recipe, layout));
        // Native slots remain last so tooltips never hide the hovered ingredient
        // from EMI's recipe/uses shortcuts on compact layouts.
        layout.addRecipeTooltips(recipe, widgets::addTooltipText);
        for (var row : layout.rows) {
            var part = row.part();
            var descriptor = row.descriptor();
            switch (row) {
                case ItemRow item -> {
                    if (item.hasAlternatives()) {
                        addAlternativeSlot(widgets, item);
                    } else {
                        var amount = item.amount();
                        addSlot(widgets, item, item(amount), EmiStack.of(amount.displayStack(), amount.amount()));
                    }
                }
                case FluidRow fluid -> {
                    var stack = NeoForgeEmiStack.of(fluid.stack());
                    addSlot(widgets, fluid, stack, stack);
                }
                case ChemicalRow chemical -> {
                    var stack = chemicalStack(chemical.requirement());
                    if (stack.isEmpty()) {
                        widgets.addTooltipText(MachineRecipeDisplay.tooltip(recipe, chemical), part.x(), part.y(), descriptor.width(), descriptor.height());
                    } else {
                        addSlot(widgets, chemical, stack, stack);
                    }
                }
                case ArtworkRow artwork -> widgets.addTooltip(
                        (mouseX, mouseY) -> MachineRecipeDisplay.tooltip(recipe, artwork).stream()
                                .map(line -> ClientTooltipComponent.create(line.getVisualOrderText())).toList(),
                        part.x(),
                        part.y(),
                        descriptor.width(),
                        descriptor.height());
            }
        }
    }

    private void addSlot(WidgetHolder widgets, RecipeDisplayRow row, EmiStack ingredient, EmiStack tooltipStack) {
        var slot = widgets.add(new RecipeSlot(row.part(), ingredient, tooltipStack, MachineRecipeDisplay.tooltip(recipe, row)));
        if (!row.part().input()) {
            slot.recipeContext(this);
        }
    }

    private void addAlternativeSlot(WidgetHolder widgets, ItemRow item) {
        var part = item.part();
        var stacks = alternativeStacks(item.choices());
        SlotWidget slot;
        if (stacks.isEmpty()) {
            slot = widgets.add(new RecipeSlot(part, EmiStack.EMPTY, EmiStack.EMPTY, List.of()));
        } else if (!item.previewStack().isEmpty()) {
            var amount = item.amount();
            slot = widgets.add(new RecipeSlot(part, groupIngredient(stacks),
                    EmiStack.of(amount.previewStack(), amount.amount()), List.of(),
                    amount.previewStack(), amount.amount()));
        } else if (stacks.stream().allMatch(stack -> stack.getAmount() == stacks.getFirst().getAmount())) {
            slot = widgets.addSlot(groupIngredient(stacks), part.x(), part.y());
        } else {
            // EMI list ingredients draw a shared quantity. Cycle complete stacks for
            // different costs.
            var cycle = Iterators.cycle(stacks);
            slot = widgets.addGeneratedSlot(ignored -> cycle.next(), part.index(), part.x(), part.y());
        }
        slot.drawBack(false);
        MachineRecipeDisplay.tooltip(recipe, item).forEach(slot::appendTooltip);
    }

    private static List<EmiStack> alternativeStacks(List<MachineRecipeItemChoices.Entry> choices) {
        return choices.stream().map(choice -> {
            var stack = EmiStack.of(choice.stack(), choice.amount());
            if (choice.exact()) {
                return stack.comparison(Comparison.compareComponents());
            }
            return stack;
        }).toList();
    }

    private static EmiIngredient groupIngredient(List<EmiStack> stacks) {
        if (stacks.isEmpty()) {
            return EmiStack.EMPTY;
        }
        if (stacks.size() == 1) {
            return stacks.getFirst();
        }
        long amount = stacks.getFirst().getAmount();
        if (stacks.stream().allMatch(stack -> stack.getAmount() == amount)) {
            return new ListEmiIngredient(stacks.stream().map(stack -> stack.copy().setAmount(1)).toList(), amount);
        }
        return new ListEmiIngredient(stacks, 1);
    }

    private static boolean hasFixedAlternatives(IngredientArrayData.Group group) {
        long amount = group.alternatives().getFirst().amount();
        return !group.parallelUnaffected() && group.alternatives().stream().allMatch(
                choice -> choice.amount() == amount && choice.minAmount() == amount && choice.chance() == 1 && choice.checker().isEmpty() && choice.modifiers().isEmpty());
    }

    private static List<EmiIngredient> allInputs(MachineRecipe recipe, MachineRecipeLayout layout) {
        var result = new ArrayList<EmiIngredient>();
        for (int row = 0; row < recipe.inputs().size(); row++) {
            var value = recipe.inputs().get(row);
            EmiIngredient ingredient;
            if (value.matcher().isPresent()) {
                ingredient = groupIngredient(alternativeStacks(layout.itemInputChoices(row)));
            } else {
                ingredient = item(value);
            }
            result.add(ingredient.setChance((float) value.chance()));
        }
        var groups = layout.itemInputGroups();
        for (int group = 0; group < groups.size(); group++) {
            var choices = layout.itemInputChoices(recipe.inputs().size() + group);
            result.add(groupIngredient(alternativeStacks(choices)).setChance((float) groups.get(group).chance()));
        }
        recipe.fluidPerTickInputs().forEach(row -> result.add(perTickFluid(row, recipe.duration())));
        recipe.fluidInputRequirements().forEach(row -> result.add(NeoForgeEmiStack.of(row.stack()).setChance((float) row.chance())));
        recipe.chemicals().inputs().forEach(row -> addChemical(result, row, 1));
        recipe.chemicals().perTick().forEach(row -> addChemical(result, row, recipe.duration()));
        recipe.triggeredResources().rows().stream()
                .filter(row -> row.io() == RecipeModifier.Io.INPUT)
                .forEach(row -> result.add(triggered(row)));

        return List.copyOf(result);
    }

    private static List<EmiStack> allOutputs(MachineRecipe recipe) {
        var result = new ArrayList<EmiStack>();
        recipe.outputs().forEach(value -> result.add(item(value)));
        recipe.fluidOutputRequirements().forEach(row -> result.add(NeoForgeEmiStack.of(row.stack()).setChance((float) row.chance())));
        recipe.fluidPerTickOutputs().forEach(row -> result.add(perTickFluid(row, recipe.duration())));
        recipe.chemicals().outputs().forEach(row -> addChemical(result, row, 1));
        recipe.chemicals().perTickOutputs().forEach(row -> addChemical(result, row, recipe.duration()));
        recipe.triggeredResources().rows().stream()
                .filter(row -> row.io() == RecipeModifier.Io.OUTPUT)
                .forEach(row -> addTriggeredOutput(result, row));

        return List.copyOf(result);
    }

    private static EmiStack item(ItemAmount amount) {
        var stack = EmiStack.of(amount.ingredientStack(), amount.amount()).setChance((float) amount.chance());
        if (amount.ignoresComponents()) {
            return stack;
        }

        return stack.comparison(Comparison.compareComponents());
    }

    /** The recipe tree needs the full run's quantity; slots display one tick. */
    private static EmiStack perTickFluid(FluidRequirement row, int duration) {
        var stack = row.stack();
        return NeoForgeEmiStack.of(stack).setAmount((long) stack.getAmount() * duration).setChance((float) row.chance());
    }

    private static void addChemical(List<? super EmiStack> result, ChemicalRequirement row, int ticks) {
        var stack = chemicalStack(row);
        if (!stack.isEmpty()) {
            // The ingredient remains searchable when the full run exceeds EMI's quantity
            // range.
            if (row.amount() <= Long.MAX_VALUE / ticks) {
                stack.setAmount(row.amount() * ticks);
            }
            stack.setChance((float) row.chance());
            result.add(stack);
        }
    }

    private static EmiIngredient triggered(TriggeredResourceData.Row row) {
        return switch (row.resource()) {
            case "item" -> {
                var stack = EmiStack.of(row.item().orElseThrow(), row.amount()).setChance((float) row.chance());
                if (row.match().equals("item")) {
                    yield stack;
                }
                yield stack.comparison(Comparison.compareComponents());
            }
            case "fluid" -> NeoForgeEmiStack.of(row.fluid().orElseThrow().copyWithAmount(Math.toIntExact(row.amount())))
                    .setChance((float) row.chance());
            case "chemical" -> chemical(row);
            default -> EmiStack.EMPTY;
        };
    }

    private static void addTriggeredOutput(List<EmiStack> result, TriggeredResourceData.Row row) {
        EmiIngredient ingredient = triggered(row);
        if (ingredient instanceof EmiStack stack && !stack.isEmpty()) {
            result.add(stack);
        }
    }

    private static EmiIngredient chemical(TriggeredResourceData.Row row) {
        var stack = chemicalStack(
                new ChemicalRequirement(row.chemical().orElseThrow(), row.amount(), row.selector(), row.chance()));
        if (!stack.isEmpty()) {
            stack.setChance((float) row.chance());
        }

        return stack;
    }

    private static EmiStack chemicalStack(ChemicalRequirement row) {
        if (Mods.MEKANISM.isLoaded()) {
            return MekanismEmiIngredients.stack(row);
        }

        return EmiStack.EMPTY;
    }

    /** The shared display paints the slot. EMI handles ingredient interactions. */
    private static final class RecipeSlot extends SlotWidget {

        private final EmiStack tooltipStack;
        private final ItemStack preview;
        private final long previewAmount;

        RecipeSlot(MachineRecipeLayout.Part part, EmiStack ingredient, EmiStack tooltipStack, List<Component> descriptions) {
            this(part, ingredient, tooltipStack, descriptions, ItemStack.EMPTY, 0);
        }

        RecipeSlot(MachineRecipeLayout.Part part, EmiIngredient ingredient, EmiStack tooltipStack, List<Component> descriptions, ItemStack preview, long previewAmount) {
            super(ingredient, part.x(), part.y());
            this.tooltipStack = tooltipStack;
            this.preview = preview;
            this.previewAmount = previewAmount;
            drawBack(false);
            descriptions.forEach(this::appendTooltip);
        }

        @Override
        public void drawStack(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
            if (!preview.isEmpty()) {
                MachineRecipeDisplay.drawItem(graphics, preview, previewAmount, x + 1, y + 1);
            }
        }

        @Override
        public List<ClientTooltipComponent> getTooltip(int mouseX, int mouseY) {
            var result = new ArrayList<>(tooltipStack.getTooltip());
            addSlotTooltip(result);

            return result;
        }
    }
}
