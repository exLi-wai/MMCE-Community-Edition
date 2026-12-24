package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeModifier.Io;
import com.lw.modularmachine.api.recipe.RecipeModifier.Target;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.WorldPoolRecipeData;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.recipe.execution.RecipeTriggeredResources;
import com.lw.modularmachine.machine.recipe.execution.RecipeTriggeredResources.Timing;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.data.EnergyRecipeData;
import com.lw.modularmachine.machine.recipe.resource.data.FluidRecipeData;
import com.lw.modularmachine.machine.recipe.resource.data.ItemRecipeData;

import net.minecraft.core.HolderLookup;

import java.util.ArrayList;
import java.util.List;

/**
 * Common compilation of Java and script declarations.
 */
public final class MachineRecipeCompiler {

    private MachineRecipeCompiler() {}

    /**
     * Captures component-bearing prototypes before a Java provider regains control.
     */
    public static MachineRecipeDeclaration capture(MachineRecipeDeclaration source, HolderLookup.Provider registries) {
        return RecipeDeclarationSnapshots.capture(source, registries);
    }

    record Defaults(boolean parallelized, RecipeFailureAction failureAction) {}

    static Defaults currentDefaults() {
        return new Defaults(MachineConfig.recipeParallelDefault(), MachineConfig.defaultFailureAction());
    }

    public static MachineRecipe compile(MachineRecipeDeclaration source) {
        return compile(source, List.of(), false, currentDefaults());
    }

    static MachineRecipe compile(MachineRecipeDeclaration source, List<RecipeModifier> inherited, boolean durationMultiplier, Defaults defaults) {
        var timing = Timing.DIRECT;
        var resources = canonicalResources(source.resources());
        var groups = source.ingredientArrays();
        var triggers = source.triggeredResources();
        int duration = source.duration();
        var fluid = resources.get(RecipeResourceDefinitions.FLUID);
        var chemical = resources.get(RecipeResourceDefinitions.CHEMICAL);
        validateSource(source, fluid);
        if (!source.modifiers().isEmpty() || !inherited.isEmpty()) {
            var all = ModifierSequence.concat(source.modifiers(), inherited);
            var modifiers = new RecipeModifiers(all);
            duration = modifiers.duration(source.duration());
            var energy = resources.get(RecipeResourceDefinitions.ENERGY);
            var scaledEnergy = new EnergyRecipeData(
                    modifiers.amount(
                            Target.ENERGY,
                            Io.INPUT,
                            energy.inputPerTick(),
                            0,
                            Long.MAX_VALUE,
                            durationMultiplier ? source.duration() : 1,
                            durationMultiplier ? duration : 1),
                    modifiers.amount(Target.ENERGY, Io.OUTPUT, energy.outputPerTick(), 0, Long.MAX_VALUE));
            var scaledFluid = new FluidRecipeData(
                    fluids(fluid.inputs(), Io.INPUT, modifiers),
                    fluids(fluid.outputs(), Io.OUTPUT, modifiers),
                    source.legacyFluidPerTick() ? legacyFluid(
                            fluid,
                            modifiers) : fluids(fluid.perTickInputs(), Io.INPUT, modifiers),
                    fluids(fluid.perTickOutputs(), Io.OUTPUT, modifiers));
            var scaledChemical = new ChemicalRecipeData(
                    chemicals(chemical.inputs(), Io.INPUT, modifiers),
                    chemicals(chemical.outputs(), Io.OUTPUT, modifiers),
                    chemicals(chemical.perTick(), Io.INPUT, modifiers),
                    chemicals(chemical.perTickOutputs(), Io.OUTPUT, modifiers));
            var item = resources.get(RecipeResourceDefinitions.ITEM);
            var scaledItem = new ItemRecipeData(
                    items(item.inputs(), Io.INPUT, modifiers),
                    items(item.outputs(), Io.OUTPUT, modifiers),
                    item.payments());
            var entries = new ArrayList<RecipeResources.Entry<?>>();
            for (var entry : resources.entries()) {
                if (entry.type() == RecipeResourceDefinitions.ITEM) {
                    entries.add(new RecipeResources.Entry<>(RecipeResourceDefinitions.ITEM, scaledItem));
                } else if (entry.type() == RecipeResourceDefinitions.FLUID) {
                    entries.add(new RecipeResources.Entry<>(RecipeResourceDefinitions.FLUID, scaledFluid));
                } else if (entry.type() == RecipeResourceDefinitions.ENERGY) {
                    entries.add(new RecipeResources.Entry<>(RecipeResourceDefinitions.ENERGY, scaledEnergy));
                } else if (entry.type() == RecipeResourceDefinitions.CHEMICAL) {
                    entries.add(new RecipeResources.Entry<>(RecipeResourceDefinitions.CHEMICAL, scaledChemical));
                } else if (entry.type() == RecipeResourceDefinitions.MANA) {
                    entries.add(
                            new RecipeResources.Entry<>(
                                    RecipeResourceDefinitions.MANA,
                                    buffered(resources.get(RecipeResourceDefinitions.MANA), Target.MANA, modifiers)));
                } else if (entry.type() == RecipeResourceDefinitions.LIFE_ESSENCE) {
                    entries.add(
                            new RecipeResources.Entry<>(
                                    RecipeResourceDefinitions.LIFE_ESSENCE,
                                    buffered(resources.get(RecipeResourceDefinitions.LIFE_ESSENCE), Target.LIFE_ESSENCE, modifiers)));
                } else if (entry.type() == RecipeResourceDefinitions.AURA) {
                    entries.add(
                            new RecipeResources.Entry<>(
                                    RecipeResourceDefinitions.AURA,
                                    buffered(resources.get(RecipeResourceDefinitions.AURA), Target.AURA, modifiers)));
                } else if (entry.type() == RecipeResourceDefinitions.AURA_WORLD) {
                    entries.add(
                            new RecipeResources.Entry<>(
                                    RecipeResourceDefinitions.AURA_WORLD,
                                    worldAura(resources.get(RecipeResourceDefinitions.AURA_WORLD), modifiers)));
                } else if (entry.type() == RecipeResourceDefinitions.ESSENTIA) {
                    entries.add(
                            new RecipeResources.Entry<>(
                                    RecipeResourceDefinitions.ESSENTIA,
                                    keyed(resources.get(RecipeResourceDefinitions.ESSENTIA), Target.ESSENTIA, modifiers)));
                } else if (entry.type() == RecipeResourceDefinitions.STARLIGHT) {
                    entries.add(
                            new RecipeResources.Entry<>(
                                    RecipeResourceDefinitions.STARLIGHT,
                                    keyed(resources.get(RecipeResourceDefinitions.STARLIGHT), Target.STARLIGHT, modifiers)));
                } else {
                    entries.add(entry);
                }
            }
            resources = new RecipeResources(entries);
            groups = new IngredientArrayData(
                    groups(groups.inputs(), Io.INPUT, modifiers),
                    groups(groups.randomOutputs(), Io.OUTPUT, modifiers));
            timing = Timing.capture(triggers, source.duration(), duration);
            triggers = triggers(triggers, modifiers, source.duration(), duration);
        }
        return MachineRecipe.effective(
                source,
                duration,
                resources,
                source.failureAction().orElse(defaults.failureAction()),
                source.parallelized().orElse(defaults.parallelized()),
                groups,
                triggers,
                timing);
    }

    private static void validateSource(MachineRecipeDeclaration source, FluidRecipeData fluid) {
        if (fluid.perTickInputs().stream().anyMatch(FluidRequirement::parallelUnaffected) || fluid.perTickOutputs().stream().anyMatch(FluidRequirement::parallelUnaffected)) {
            throw new IllegalArgumentException("Per-tick fluids scale with every parallel instance");
        }
        if (source.legacyFluidPerTick() && (fluid.perTickInputs().size() != 1 || fluid.perTickInputs().getFirst().chance() != 1 || fluid.perTickInputs().getFirst().selectorSpecified() || fluid.perTickInputs().getFirst().ignoreOutputCheck())) {
            throw new IllegalArgumentException("Legacy per-tick fluid requires one unqualified input");
        }
        if (source.resources().get(RecipeResourceDefinitions.AURA).output() != 0 || source.resources().get(RecipeResourceDefinitions.AURA_WORLD).input().isPresent()) {
            throw new IllegalArgumentException("Aura storage supports input and world aura supports output");
        }
        for (var group : source.ingredientArrays().inputs()) {
            if (!group.recipeModifiers().isEmpty()) {
                new RecipeModifiers(group.recipeModifiers());
            }
        }
        RecipeTriggeredResources.validate(source.triggeredResources(), source.duration());
    }

    /**
     * Keep descriptor order and empty entries identical across all providers and
     * network decoding.
     */
    private static RecipeResources canonicalResources(RecipeResources source) {
        var types = RecipeResourceDefinitions.snapshot();
        for (var entry : source.entries()) {
            RecipeResourceDefinitions.requireRegistered(entry.type());
        }
        var entries = new ArrayList<RecipeResources.Entry<?>>(types.size());
        for (var type : types) {
            entries.add(entry(source, type));
        }
        return new RecipeResources(entries);
    }

    private static <D> RecipeResources.Entry<D> entry(RecipeResources source, RecipeResourceType<D> type) {
        return new RecipeResources.Entry<>(type, source.get(type));
    }

    private static List<ItemAmount> items(List<ItemAmount> rows, Io io, RecipeModifiers modifiers) {
        return rows.stream().map(row -> {
            long amount = modifiers.amount(Target.ITEM, io, row.amount(), 1, Long.MAX_VALUE);
            long minimum = row.maxAmount() == 0 ? 0 : modifiers.amount(Target.ITEM, io, row.minAmount(), 0, Long.MAX_VALUE);
            return row.withAmountsAndChance(
                    amount,
                    modifiers.chance(Target.ITEM, io, row.chance()),
                    Math.min(minimum, amount),
                    row.maxAmount() == 0 ? 0 : amount);
        }).toList();
    }

    private static List<FluidRequirement> fluids(List<FluidRequirement> rows, Io io, RecipeModifiers modifiers) {
        return rows.stream()
                .map(
                        row -> row.withAmountAndChance(
                                (int) modifiers.amount(Target.FLUID, io, row.stack().getAmount(), 1, Integer.MAX_VALUE),
                                modifiers.chance(Target.FLUID, io, row.chance())))
                .toList();
    }

    private static List<FluidRequirement> legacyFluid(FluidRecipeData data, RecipeModifiers modifiers) {
        var row = data.perTickInputs().getFirst();
        int amount = (int) modifiers.amount(Target.FLUID, Io.INPUT, row.stack().getAmount(), 0, Integer.MAX_VALUE);
        return amount == 0 ? List.of() : List.of(row.withAmountAndChance(amount, row.chance()));
    }

    private static List<ChemicalRequirement> chemicals(List<ChemicalRequirement> rows, Io io, RecipeModifiers modifiers) {
        return rows.stream()
                .map(
                        row -> new ChemicalRequirement(
                                row.chemical(),
                                modifiers.amount(Target.CHEMICAL, io, row.amount(), 1, Long.MAX_VALUE),
                                row.selector(),
                                modifiers.chance(Target.CHEMICAL, io, row.chance()),
                                row.ignoreOutputCheck()))
                .toList();
    }

    private static BufferedAmountRecipeData buffered(BufferedAmountRecipeData data, Target target, RecipeModifiers modifiers) {
        return new BufferedAmountRecipeData(
                bufferedRows(data.inputs(), target, Io.INPUT, modifiers),
                bufferedRows(data.outputs(), target, Io.OUTPUT, modifiers),
                bufferedRows(data.perTickInputs(), target, Io.INPUT, modifiers),
                bufferedRows(data.perTickOutputs(), target, Io.OUTPUT, modifiers));
    }

    private static List<BufferedAmountRecipeData.Amount> bufferedRows(List<BufferedAmountRecipeData.Amount> rows, Target target, Io io, RecipeModifiers modifiers) {
        return rows.stream().map(row -> row.withAmount(modifiers.amount(target, io, row.amount(), 1, Long.MAX_VALUE)))
                .toList();
    }

    private static KeyedAmountRecipeData keyed(KeyedAmountRecipeData data, Target target, RecipeModifiers modifiers) {
        return new KeyedAmountRecipeData(
                keyedRows(data.inputRows(), target, Io.INPUT, modifiers),
                keyedRows(data.outputRows(), target, Io.OUTPUT, modifiers));
    }

    private static List<KeyedAmountRecipeData.Amount> keyedRows(List<KeyedAmountRecipeData.Amount> rows, Target target, Io io, RecipeModifiers modifiers) {
        return rows.stream().map(row -> row.withAmount(modifiers.amount(target, io, row.amount(), 1, Long.MAX_VALUE)))
                .toList();
    }

    private static WorldPoolRecipeData worldAura(WorldPoolRecipeData data, RecipeModifiers modifiers) {
        return new WorldPoolRecipeData(
                data.input().map(claim -> worldAuraClaim(claim, Io.INPUT, modifiers)),
                data.output().map(claim -> worldAuraClaim(claim, Io.OUTPUT, modifiers)));
    }

    private static WorldPoolRecipeData.Claim worldAuraClaim(WorldPoolRecipeData.Claim claim, Io io, RecipeModifiers modifiers) {
        return new WorldPoolRecipeData.Claim(
                claim.kind(),
                modifiers.amount(Target.AURA, io, claim.amount(), 1, Long.MAX_VALUE),
                claim.multichunk(),
                claim.radius(),
                claim.limit(),
                claim.selector());
    }

    private static List<IngredientArrayData.Group> groups(List<IngredientArrayData.Group> groups, Io io, RecipeModifiers modifiers) {
        return groups.stream().map(group -> {
            var target = Target.parse(group.resource());
            long limit = target == Target.FLUID ? Integer.MAX_VALUE : Long.MAX_VALUE;
            var choices = group.alternatives().stream().map(choice -> {
                long amount = modifiers.amount(target, io, choice.amount(), 1, limit);
                long minimum = choice.minAmount() == choice.amount() ? amount : modifiers
                        .amount(target, io, choice.minAmount(), 0, limit);
                double chance = io == Io.INPUT ? modifiers.groupChance(target, group.chance(), choice.chance()) : choice
                        .chance();
                return new IngredientArrayData.Choice(
                        choice.resource(),
                        choice.prototype(),
                        choice.chemical(),
                        amount,
                        chance,
                        choice.checker(),
                        choice.modifiers(),
                        minimum,
                        amount,
                        choice.match(),
                        choice.ingredient(),
                        choice.allocation());
            }).toList();
            return new IngredientArrayData.Group(
                    choices,
                    io == Io.INPUT ? 1 : modifiers.chance(Target.ITEM, io, group.chance()),
                    group.parallelUnaffected(),
                    group.selector(),
                    group.optional(),
                    group.tooltips(),
                    group.recipeModifiers());
        }).toList();
    }

    private static TriggeredResourceData triggers(TriggeredResourceData data, RecipeModifiers modifiers, int before, int after) {
        return new TriggeredResourceData(data.rows().stream().map(row -> {
            var target = Target.parse(row.resource());
            long amount = modifiers
                    .amount(target, row.io(), row.amount(), 1, target == Target.FLUID ? Integer.MAX_VALUE : Long.MAX_VALUE);
            return new TriggeredResourceData.Row(
                    row.resource(),
                    row.io(),
                    RecipeTriggeredResources.scaledTick(row.tick(), before, after),
                    row.repeatable(),
                    amount,
                    modifiers.chance(target, row.io(), row.chance()),
                    row.selector(),
                    row.prototype(),
                    row.chemical(),
                    row.parallelUnaffected(),
                    row.match());
        }).toList());
    }
}
