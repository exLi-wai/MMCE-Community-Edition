package com.lw.modularmachine.client.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.client.recipe.RecipeDisplayDescriptor.ColumnPolicy;
import com.lw.modularmachine.client.recipe.RecipeDisplayDescriptor.SlotPresentation;
import com.lw.modularmachine.client.recipe.RecipeDisplayRow.ArtworkRow;
import com.lw.modularmachine.client.recipe.RecipeDisplayRow.ChemicalRow;
import com.lw.modularmachine.client.recipe.RecipeDisplayRow.FluidRow;
import com.lw.modularmachine.client.recipe.RecipeDisplayRow.ItemRow;
import com.lw.modularmachine.machine.recipe.MachineRecipe;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

public final class MachineRecipeLayout {

    private static final List<Kind> KINDS = List.of(Kind.values());

    public enum Kind {

        ENERGY(18, 63, 0, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        MANA(5, 63, 4, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        EMBER(5, 102, 0, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        FLUID(18, 18, 0, ColumnPolicy.FOUR_ROWS, SlotPresentation.FLUID),
        CHEMICAL(18, 18, 0, ColumnPolicy.FOUR_ROWS, SlotPresentation.CHEMICAL),
        AIR(50, 50, 8, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        ENVIRONMENT(16, 16, 4, ColumnPolicy.THREE_COLUMNS, SlotPresentation.ARTWORK),
        ITEM(18, 18, 0, ColumnPolicy.ITEM_GRID, SlotPresentation.ITEM),
        LASER(16, 16, 0, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        HEAT(16, 16, 0, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        AURA(16, 16, 0, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        WILL(16, 16, 0, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        VIS(16, 16, 0, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        FLUX(16, 16, 0, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        LIFE_ESSENCE(18, 18, 0, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        METEOR(16, 16, 0, ColumnPolicy.SINGLE, SlotPresentation.ARTWORK),
        ESSENTIA(16, 16, 0, ColumnPolicy.FOUR_ROWS, SlotPresentation.ARTWORK),
        STARLIGHT(16, 16, 0, ColumnPolicy.FOUR_ROWS, SlotPresentation.ARTWORK),
        CONSTELLATION(58, 58, 0, ColumnPolicy.TWO_ROWS, SlotPresentation.ARTWORK);

        private final RecipeDisplayDescriptor descriptor;

        Kind(int width, int height, int gap, ColumnPolicy columns, SlotPresentation presentation) {
            descriptor = new RecipeDisplayDescriptor(this, width, height, gap, columns, presentation);
        }

        public RecipeDisplayDescriptor descriptor() {
            return descriptor;
        }
    }

    public record Part(Kind kind, boolean input, int index, int x, int y) {

        public boolean ingredientSlot() {
            return kind.descriptor().presentation() != SlotPresentation.ARTWORK;
        }

        public ItemAmount itemAmount(MachineRecipe recipe) {
            return (input ? recipe.inputs() : recipe.outputs()).get(index);
        }
    }

    record Geometry(List<Part> parts, int width, int height, int arrowX, int arrowY, boolean hasAdditional) {}

    private final List<IngredientArrayData.Group> itemInputGroups;
    private final List<ItemRow> itemInputs;
    public final List<RecipeDisplayRow> rows;
    public final int width, height, arrowX, arrowY;

    private MachineRecipeLayout(MachineRecipe recipe, LegacyRecipeResources resources, List<IngredientArrayData.Group> itemInputGroups, Geometry geometry) {
        this.itemInputGroups = itemInputGroups;
        var inputs = new ArrayList<ItemRow>();
        var displayRows = new ArrayList<RecipeDisplayRow>(geometry.parts().size());
        for (var part : geometry.parts()) {
            var row = bind(recipe, resources, itemInputGroups, part);
            displayRows.add(row);
            if (part.input() && row instanceof ItemRow item) {
                inputs.add(item);
            }
        }
        itemInputs = List.copyOf(inputs);
        rows = List.copyOf(displayRows);
        arrowX = geometry.arrowX();
        arrowY = geometry.arrowY();
        var lines = MachineRecipeDisplay.text(recipe);
        int textWidth = lines.stream().mapToInt(Minecraft.getInstance().font::width).max().orElse(0);
        width = Math.max(geometry.width(), textWidth + 4);
        int contentHeight = geometry.height();
        int textHeight = MachineRecipeDisplay.textHeight(recipe, lines.size());
        int detailsHeight = geometry.hasAdditional() ? 9 : 0;
        height = Math.max(18, contentHeight + Math.max(textHeight, detailsHeight));
    }

    public static Map<MachineRecipe, MachineRecipeLayout> perRecipe(List<MachineRecipe> recipes) {
        var layouts = new IdentityHashMap<MachineRecipe, MachineRecipeLayout>();
        var geometries = new HashMap<IntList, Geometry>();
        for (var recipe : recipes) {
            var resources = new LegacyRecipeResources(recipe);
            var itemGroups = recipe.ingredientArrays().inputs().stream()
                    .filter(group -> !group.optional() && group.resource().equals("item")).toList();
            var geometry = geometries
                    .computeIfAbsent(counts(recipe, resources, itemGroups.size()), MachineRecipeLayout::geometry);
            layouts.put(recipe, new MachineRecipeLayout(recipe, resources, itemGroups, geometry));
        }
        return layouts;
    }

    private static IntList counts(MachineRecipe recipe, LegacyRecipeResources resources, int itemGroupCount) {
        var counts = new IntArrayList(KINDS.size() * 2);
        for (boolean input : new boolean[] { true, false }) {
            for (Kind kind : KINDS) {
                counts.add(count(recipe, resources, kind, input, itemGroupCount));
            }
        }
        return counts;
    }

    static Geometry geometry(IntList counts) {
        var result = new ArrayList<Part>();
        int nextX = 4, highest = 0, arrowX = 8;
        for (boolean input : new boolean[] { true, false }) {
            int offset;
            List<Kind> kinds;
            if (input) {
                offset = 0;
                kinds = KINDS;
            } else {
                offset = KINDS.size();
                kinds = KINDS.reversed();
            }
            for (Kind kind : kinds) {
                int count = counts.getInt(offset + kind.ordinal());
                if (count == 0) {
                    continue;
                }
                var descriptor = kind.descriptor();
                int columns = descriptor.columns(count);
                int strideX = descriptor.width() + descriptor.gap();
                int strideY = descriptor.height() + descriptor.gap();
                int start = nextX;
                for (int index = 0; index < count; index++) {
                    int partX = start + index % columns * strideX;
                    int partY = index / columns * strideY;
                    result.add(new Part(kind, input, index, partX, partY));
                    nextX = Math.max(nextX, partX + strideX);
                    highest = Math.max(highest, partY + descriptor.height());
                }
            }
            if (input) {
                arrowX = nextX + 4;
                nextX = arrowX + 26;
            }
        }
        int arrowY = highest / 4;
        boolean hasAdditional = result.stream().anyMatch(part -> part.kind().descriptor().reservesDetailsLine());

        return new Geometry(List.copyOf(result), nextX, Math.max(highest, arrowY + 15), arrowX, arrowY, hasAdditional);
    }

    private static int count(MachineRecipe recipe, LegacyRecipeResources resources, Kind kind, boolean input, int itemGroupCount) {
        return switch (kind.descriptor().presentation()) {
            case ITEM -> input ? recipe.inputs().size() + itemGroupCount : recipe.outputs().size();
            case FLUID -> {
                if (input) {
                    yield recipe.fluidInputRequirements().size() + recipe.fluidPerTickInputs().size();
                }
                yield recipe.fluidOutputRequirements().size() + recipe.fluidPerTickOutputs().size();
            }
            case CHEMICAL -> {
                var chemicals = recipe.chemicals();
                if (input) {
                    yield chemicals.inputs().size() + chemicals.perTick().size();
                }
                yield chemicals.outputs().size() + chemicals.perTickOutputs().size();
            }
            case ARTWORK -> resources.count(kind, input);
        };
    }

    private static RecipeDisplayRow bind(MachineRecipe recipe, LegacyRecipeResources resources, List<IngredientArrayData.Group> groups, Part part) {
        boolean input = part.input();
        int index = part.index();

        return switch (part.kind().descriptor().presentation()) {
            case ITEM -> {
                if (input && index >= recipe.inputs().size()) {
                    yield new ItemRow(part, groups.get(index - recipe.inputs().size()));
                }
                yield new ItemRow(part, part.itemAmount(recipe));
            }
            // Legacy fluids show tick rows first. Chemicals show batch rows first.
            case FLUID -> {
                List<FluidRequirement> tick, batch;
                if (input) {
                    tick = recipe.fluidPerTickInputs();
                    batch = recipe.fluidInputRequirements();
                } else {
                    tick = recipe.fluidPerTickOutputs();
                    batch = recipe.fluidOutputRequirements();
                }
                if (index < tick.size()) {
                    yield new FluidRow(part, tick.get(index), true);
                }
                yield new FluidRow(part, batch.get(index - tick.size()), false);
            }
            case CHEMICAL -> {
                var chemicals = recipe.chemicals();
                List<ChemicalRequirement> batch, tick;
                if (input) {
                    batch = chemicals.inputs();
                    tick = chemicals.perTick();
                } else {
                    batch = chemicals.outputs();
                    tick = chemicals.perTickOutputs();
                }
                if (index >= batch.size()) {
                    yield new ChemicalRow(part, tick.get(index - batch.size()), true);
                }
                yield new ChemicalRow(part, batch.get(index), false);
            }
            case ARTWORK -> new ArtworkRow(part, resources.entry(part));
        };
    }

    public List<IngredientArrayData.Group> itemInputGroups() {
        return itemInputGroups;
    }

    public List<MachineRecipeItemChoices.Entry> itemInputChoices(int index) {
        return itemInputs.get(index).choices();
    }

    @FunctionalInterface
    public interface TooltipArea {

        void add(List<Component> lines, int x, int y, int width, int height);
    }

    public void addRecipeTooltips(MachineRecipe recipe, TooltipArea area) {
        area.add(MachineRecipeDisplay.details(recipe), 0, Math.max(0, height - 9), width, 9);
        area.add(List.of(MachineRecipeDisplay.duration(recipe)), arrowX, arrowY, 22, 15);
    }
}
