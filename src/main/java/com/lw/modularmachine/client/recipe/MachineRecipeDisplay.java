package com.lw.modularmachine.client.recipe;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.client.resource.ChemicalDisplay;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;
import com.lw.modularmachine.util.minecraft.energy.EnergyDisplay;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.fluids.FluidStack;

import java.math.BigInteger;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;

/** Shared recipe artwork, quantities and descriptions for JEI and EMI. */
public final class MachineRecipeDisplay {

    private static final GuiTextures.Atlas ICONS = new GuiTextures.Atlas(
            ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/jeirecipeicons_ce.png"),
            256,
            256);

    private MachineRecipeDisplay() {}

    public static void draw(GuiGraphics graphics, MachineRecipe recipe, MachineRecipeLayout layout) {
        drawArtwork(graphics, recipe, layout);
        var text = text(recipe);
        int y = layout.height - textHeight(recipe, text.size());
        int energyLines = energyLines(recipe);
        for (int index = 0; index < text.size(); index++) {
            graphics.drawString(Minecraft.getInstance().font, text.get(index), 4, y, 0xFFFFFFFF, true);
            y += 9;
            if (index < energyLines && index % 2 == 1) {
                y += 2;
            }
        }
    }

    private static void drawArtwork(GuiGraphics graphics, MachineRecipe recipe, MachineRecipeLayout layout) {
        ICONS.draw(graphics, layout.arrowX, layout.arrowY, 72, 0, 22, 15);
        double tick = Util.getMillis() / 50.0;
        int width = (int) Math.ceil((tick % recipe.duration()) / recipe.duration() * 22);
        if (width > 0) {
            ICONS.draw(graphics, layout.arrowX, layout.arrowY, 72, 15, Math.min(22, width), 15);
        }
        for (var part : layout.parts) {
            int x = part.x();
            int y = part.y();
            switch (part.kind()) {
                case ENERGY -> {
                    ICONS.draw(graphics, x, y, 36, 0, 18, 54);
                    ICONS.draw(graphics, x, y, 18, 0, 18, 54);
                }
                case ITEM -> {
                    drawCell(graphics, x, y);
                    if (!layout.alternativeItemSlot(part)) {
                        var item = layout.item(part);
                        drawItem(graphics, item.stack(), item.amount(), x + 1, y + 1);
                    }
                }
                case FLUID -> {
                    drawCell(graphics, x, y);
                    drawFluid(graphics, layout.fluid(part), x, y);
                    ICONS.draw(graphics, x, y, 0, 0, 18, 18);
                }
                case CHEMICAL -> {
                    drawCell(graphics, x, y);
                    drawChemical(graphics, chemical(recipe, part), x + 1, y + 1);
                    ICONS.draw(graphics, x, y, 0, 18, 18, 18);
                }
                default -> layout.resource(part).artwork().draw(graphics, x, y, tick);
            }
        }
    }

    public static List<Component> text(MachineRecipe recipe) {
        var result = new ArrayList<Component>();
        addEnergyText(result, "tooltip.machinery.energy.in", recipe.energyPerTick(), recipe.duration());
        addEnergyText(result, "tooltip.machinery.energy.out", recipe.energyOutputPerTick(), recipe.duration());
        return List.copyOf(result);
    }

    private static void addEnergyText(List<Component> lines, String label, long amount, int duration) {
        if (amount <= 0) {
            return;
        }
        var unit = EnergyDisplay.unitComponent();
        lines.add(
                Component.translatable(label)
                        .append(Component.translatable("tooltip.machinery.energy.tick", EnergyDisplay.format(amount), unit)));
        var total = BigInteger.valueOf(amount).multiply(BigInteger.valueOf(duration));
        lines.add(Component.translatable("tooltip.machinery.energy.total", EnergyDisplay.format(total), unit));
    }

    static int textHeight(MachineRecipe recipe, int lineCount) {
        return lineCount * 9 + energyLines(recipe);
    }

    private static int energyLines(MachineRecipe recipe) {
        return (recipe.energyPerTick() > 0 ? 2 : 0) + (recipe.energyOutputPerTick() > 0 ? 2 : 0);
    }

    public static List<Component> tooltip(MachineRecipe recipe, MachineRecipeLayout layout, MachineRecipeLayout.Part part) {
        return switch (part.kind()) {
            case ITEM -> {
                var group = layout.itemGroup(part);
                if (group == null) {
                    var lines = new ArrayList<>(itemTooltip(part.itemAmount(recipe), part.input()));
                    if (layout.alternativeItemSlot(part) && layout.itemAlternatives(part).isEmpty()) {
                        lines.add(Component.translatable("jei.mmcece.machine_item.no_matching_items"));
                    }
                    if (part.input() && part.itemAmount(recipe).matcher().isPresent()) {
                        boolean callback = recipe.scriptOptions().itemCallbacks().stream()
                                .anyMatch(binding -> binding.row() == part.index() && binding.io() == RecipeModifier.Io.INPUT);
                        allocationTooltip(lines, part.itemAmount(recipe).allocation().effective(callback));
                    }
                    yield List.copyOf(lines);
                }
                var lines = new ArrayList<Component>();
                groupDetails(lines, group, false);
                if (layout.itemAlternatives(part).isEmpty()) {
                    lines.add(Component.translatable("jei.mmcece.machine_item.no_matching_items"));
                }
                addChanceTooltip(lines, group.chance(), true);
                yield List.copyOf(lines);
            }
            case FLUID -> fluidTooltip(recipe, layout.fluid(part), part.input(), part.index());
            case CHEMICAL -> chemicalTooltip(recipe, part);
            case ENERGY -> List.of(selector(part.input() ? recipe.selectors().energyInput() : recipe.selectors().energyOutput()));
            default -> layout.resource(part).tooltip().get();
        };
    }

    static int chemicalCount(MachineRecipe recipe, boolean input) {
        var chemicals = recipe.chemicals();
        return input ? chemicals.inputs().size() + chemicals.perTick().size() : chemicals.outputs().size() + chemicals
                .perTickOutputs().size();
    }

    public static ChemicalRequirement chemical(MachineRecipe recipe, MachineRecipeLayout.Part part) {
        var chemicals = recipe.chemicals();
        var batch = part.input() ? chemicals.inputs() : chemicals.outputs();
        if (part.index() < batch.size()) {
            return batch.get(part.index());
        }
        int index = part.index() - batch.size();
        var tick = part.input() ? chemicals.perTick() : chemicals.perTickOutputs();
        return index < tick.size() ? tick.get(index) : null;
    }

    private static List<Component> chemicalTooltip(MachineRecipe recipe, MachineRecipeLayout.Part part) {
        var row = chemical(recipe, part);
        boolean perTick = part
                .index() >= (part.input() ? recipe.chemicals().inputs().size() : recipe.chemicals().outputs().size());
        return row == null ? List.of() : chemicalTooltip(row, part.input(), perTick);
    }

    private static void drawCell(GuiGraphics graphics, int x, int y) {
        ICONS.draw(graphics, x, y, 54, 0, 18, 18);
    }

    private static void drawChemical(GuiGraphics graphics, ChemicalRequirement row, int x, int y) {
        ChemicalDisplay.describe(new ChemicalStackData(row.chemical(), row.amount())).draw(graphics, x, y, 16, 16);
    }

    private static void drawFluid(GuiGraphics graphics, FluidStack fluid, int x, int y) {
        var extensions = IClientFluidTypeExtensions.of(fluid.getFluid());
        var texture = extensions.getStillTexture(fluid);
        if (texture == null) {
            return;
        }
        var sprite = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(texture);
        int color = extensions.getTintColor(fluid);
        int alpha = color >>> 24;
        float red = (color >> 16 & 255) / 255F;
        float green = (color >> 8 & 255) / 255F;
        float blue = (color & 255) / 255F;
        float opacity = alpha == 0 ? 1F : alpha / 255F;
        int tileWidth = sprite.contents().width();
        int tileHeight = sprite.contents().height();
        graphics.flush();
        GuiPanelDraw.clipped(graphics, new ScreenRectangle(x, y, 18, 18), () -> {
            // Keep the tank filled and anchor each tile at the lower edge.
            for (int dx = 0; dx < 18; dx += tileWidth) {
                for (int dy = 0; dy < 18; dy += tileHeight) {
                    graphics.blit(x + dx, y + 18 - dy - tileHeight, 0, tileWidth, tileHeight, sprite, red, green, blue, opacity);
                }
            }
            graphics.flush();
        });
    }

    private static List<Component> itemTooltip(ItemAmount amount, boolean input) {
        var result = new ArrayList<Component>();
        result.add(
                amount.minimumAmount() == amount.amount() ? Component
                        .translatable("jei.mmcece.machine_item.amount", amount.amount()) :
                        Component
                                .translatable("jei.mmcece.machine_item.amount_range", amount.minimumAmount(), amount.amount()));
        addChanceTooltip(result, amount.chance(), input);
        result.add(selector(amount.selector()));
        amount.matcher().ifPresent(matcher -> result.add(matcherName(matcher)));

        return List.copyOf(result);
    }

    static List<FluidStack> fluids(MachineRecipe recipe, boolean input) {
        var result = new ArrayList<FluidStack>();
        (input ? recipe.fluidPerTickInputs() : recipe.fluidPerTickOutputs()).forEach(row -> result.add(row.stack()));
        result.addAll(input ? recipe.fluidInputs() : recipe.fluidOutputs());

        return List.copyOf(result);
    }

    private static List<Component> fluidTooltip(MachineRecipe recipe, FluidStack fluid, boolean input, int index) {
        var tickRows = input ? recipe.fluidPerTickInputs() : recipe.fluidPerTickOutputs();
        boolean perTick = index < tickRows.size();
        var row = perTick ? tickRows
                .get(index) :
                (input ? recipe.fluidInputRequirements() : recipe.fluidOutputRequirements())
                        .get(index - tickRows.size());
        String selector;
        if (perTick) {
            selector = input ? row.selector(recipe.selectors().fluidPerTick()) : row.selector();
        } else {
            selector = row.selector(input ? recipe.selectors().fluidInput() : recipe.selectors().fluidOutput());
        }
        var result = new ArrayList<Component>();
        result.add(
                Component.translatable(
                        perTick ? "jei.mmcece.legacy.fluid_tick" : "jei.mmcece.machine_item.fluid_amount",
                        fluid.getAmount()));
        result.add(selector(selector));
        addChanceTooltip(result, row.chance(), input);
        if (!fluid.getComponentsPatch().isEmpty()) {
            result.add(
                    Component.translatable("jei.mmcece.machine_item.fluid_components", fluid.getComponentsPatch().toString()));
        }

        return List.copyOf(result);
    }

    public static List<Component> details(MachineRecipe recipe) {
        var result = new ArrayList<Component>();
        result.add(Component.translatable("jei.mmcece.machine_item.priority", recipe.priority()));
        result.add(Component.translatable("jei.mmcece.machine_item.input_groups"));
        recipe.scriptOptions().tooltips().forEach(line -> result.add(Component.literal(line)));
        recipe.ingredientArrays().inputs().forEach(group -> groupDetails(result, group, false));
        recipe.ingredientArrays().randomOutputs().forEach(group -> groupDetails(result, group, true));
        for (var tool : recipe.itemPayments().tools()) {
            result.add(
                    Component.translatable(
                            "jei.mmcece.machine_item.durability",
                            recipe.inputs().get(tool.row()).displayStack().getHoverName(),
                            tool.durability()));
        }
        for (var row : recipe.triggeredResources().rows()) {
            Component name = switch (row.resource()) {
                case "item" -> row.item().orElseThrow().getHoverName();
                case "fluid" -> row.fluid().orElseThrow().getHoverName();
                default -> ChemicalDisplay.describe(new ChemicalStackData(row.chemical().orElseThrow(), row.amount())).name();
            };
            result.add(
                    Component.translatable(
                            "jei.mmcece.machine_item.trigger",
                            row.tick(),
                            row.io() == RecipeModifier.Io.INPUT ? "→" : "←",
                            name,
                            row.amount()));
            if (row.repeatable()) {
                result.add(Component.translatable("jei.mmcece.machine_item.trigger_repeatable"));
            }
            result.add(selector(row.selector()));
        }
        return List.copyOf(result);
    }

    private static void groupDetails(List<Component> result, IngredientArrayData.Group group, boolean output) {
        String key = output ? "random_output" : group.optional() ? "catalyst" : "alternatives";
        result.add(Component.translatable("jei.mmcece.machine_item." + key));
        int shown = Math.min(8, group.alternatives().size());
        for (int index = 0; index < shown; index++) {
            var choice = group.alternatives().get(index);
            Component name = switch (choice.resource()) {
                case "item" -> matcherName(choice.itemMatcher());
                case "fluid" -> choice.fluid().orElseThrow().getHoverName();
                default -> ChemicalDisplay.describe(new ChemicalStackData(choice.chemical().orElseThrow(), choice.amount())).name();
            };
            String amount = choice.minAmount() == choice.maxAmount() ? Long
                    .toString(choice.amount()) : choice.minAmount() + ".." + choice.maxAmount();
            var line = Component.literal("  ").append(name).append(" ×" + amount);
            if (output) {
                line.append(Component.translatable("jei.mmcece.machine_item.weight", choice.chance()));
            }
            result.add(line);
            if (!output && choice.ingredient().isPresent()) {
                allocationTooltip(
                        result,
                        choice.allocation().effective(choice.checker().isPresent() || !choice.modifiers().isEmpty()));
            }
        }
        if (shown < group.alternatives().size()) {
            result.add(
                    Component.translatable("jei.mmcece.machine_item.more_alternatives", group.alternatives().size() - shown));
        }
        group.tooltips().forEach(line -> result.add(Component.literal(line)));
    }

    private static Component matcherName(ItemInputMatcher matcher) {
        if (matcher instanceof ItemInputMatcher.Tag tag) {
            return Component.translatable("jei.mmcece.machine_item.matcher_tag", tag.id().toString());
        }
        if (matcher instanceof ItemInputMatcher.AnyOf union) {
            return Component.translatable("jei.mmcece.machine_item.matcher_any_of", union.values().size());
        }
        var candidates = matcher.candidates();
        if (candidates.isEmpty() || candidates.getFirst().isEmpty()) {
            return Component.translatable("jei.mmcece.machine_item.no_matching_items");
        }
        return candidates.getFirst().getHoverName();
    }

    private static void allocationTooltip(List<Component> lines, ItemAllocationMode allocation) {
        String key = allocation == ItemAllocationMode.SINGLE_KEY ? "allocation_single_key" : "allocation_mixed";
        lines.add(Component.translatable("jei.mmcece.machine_item." + key));
    }

    private static List<Component> chemicalTooltip(ChemicalRequirement row, boolean input, boolean perTick) {
        var result = new ArrayList<Component>();
        var name = ChemicalDisplay.describe(new ChemicalStackData(row.chemical(), row.amount())).name();
        result.add(Component.literal(input ? "→ " : "← ").append(name).append(" ×" + row.amount() + (perTick ? "/t" : "")));
        result.add(selector(row.selector()));
        addChanceTooltip(result, row.chance(), input);

        return List.copyOf(result);
    }

    private static void addChanceTooltip(List<Component> lines, double probability, boolean input) {
        if (probability >= 1) {
            return;
        }
        var format = NumberFormat.getNumberInstance();
        format.setMaximumFractionDigits(2);
        String chance = probability < .0001D ? "< 0.01%" : format.format(probability * 100) + "%";
        String key;
        if (input) {
            key = probability == 0 ? "tooltip.machinery.chance.in.never" : "tooltip.machinery.chance.in";
        } else {
            key = probability == 0 ? "tooltip.machinery.chance.out.never" : "tooltip.machinery.chance.out";
        }
        lines.add(Component.translatable(key, chance));
    }

    public static Component duration(MachineRecipe recipe) {
        return Component.literal(
                I18n.get("tooltip.machinery.duration.seconds", recipe.duration() / 20.0F) + I18n
                        .get("tooltip.machinery.duration.tick", recipe.duration()));
    }

    private static Component selector(String selector) {
        return Component.translatable("jei.mmcece.machine_item.selector", selector.isEmpty() ? "-" : selector);
    }

    public static void drawItem(GuiGraphics graphics, ItemStack stack, long amount, int x, int y) {
        if (stack.isEmpty()) {
            return;
        }
        var font = Minecraft.getInstance().font;
        graphics.renderItem(stack, x, y);
        graphics.renderItemDecorations(font, stack, x, y, "");
        if (amount <= 1) {
            return;
        }
        String text = Screen.hasShiftDown() ? Long.toString(amount) : abbreviated(amount);
        float scale = amount >= 1000 ? .5F : 1F;
        int right = x + (scale == .5F ? 16 : 17);
        int top = y + (scale == .5F ? 12 : 9);
        GuiPanelDraw.quantity(graphics, font, text, right, top, scale);
    }

    private static String abbreviated(long value) {
        String[] suffixes = { "", "K", "M", "G", "T", "P", "E" };
        long number = value;
        int tier = 0;
        while (number >= 1000 && tier < suffixes.length - 1) {
            number /= 1000;
            tier++;
        }

        return tier == 0 ? Long.toString(value) : Long.toString(number) + suffixes[tier];
    }
}
