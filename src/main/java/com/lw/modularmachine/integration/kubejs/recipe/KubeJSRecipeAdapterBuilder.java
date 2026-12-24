package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.DefinitionNames;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemPaymentData;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterCustomization;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.integration.kubejs.KubeJSNumbers;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSAdapterCallbackBindings.CallbackRow;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSAdapterCallbackBindings.ModifierEntry;
import com.lw.modularmachine.machine.recipe.RecipeDeclarationSnapshots;
import com.lw.modularmachine.machine.recipe.RecipeRejections;
import com.lw.modularmachine.machine.recipe.RecipeScriptCallbacks;
import com.lw.modularmachine.machine.recipe.adapter.compilation.RecipeAdapterNativeResources;
import com.lw.modularmachine.machine.recipe.ingredient.ItemStackSnapshots;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;
import com.lw.modularmachine.util.math.ExactIntegers;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.fluids.FluidStack;

import dev.latvian.mods.rhino.Context;
import dev.latvian.mods.rhino.util.HideFromJS;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * One CRT-style adapter import; its registration owns the event window.
 */
public final class KubeJSRecipeAdapterBuilder extends KubeJSResourceRecipeBuilder<KubeJSRecipeAdapterBuilder> {

    private enum LastRequirement {
        NONE,
        ITEM_INPUT,
        INGREDIENT_ARRAY,
        RANDOM_OUTPUT,
        ITEM_OUTPUT,
        FLUID_INPUT,
        FLUID_OUTPUT,
        FLUID_PER_TICK,
        FLUID_PER_TICK_OUTPUT,
        CHEMICAL,
        ENERGY,
        ENERGY_OUTPUT
    }

    private enum TriggerPhase {

        ITEM_INPUT("item", RecipeModifier.Io.INPUT),
        ITEM_OUTPUT("item", RecipeModifier.Io.OUTPUT),
        FLUID_INPUT("fluid", RecipeModifier.Io.INPUT),
        FLUID_OUTPUT("fluid", RecipeModifier.Io.OUTPUT),
        CHEMICAL_INPUT("chemical", RecipeModifier.Io.INPUT),
        CHEMICAL_OUTPUT("chemical", RecipeModifier.Io.OUTPUT);

        private final String resource;
        private final RecipeModifier.Io io;

        TriggerPhase(String resource, RecipeModifier.Io io) {
            this.resource = resource;
            this.io = io;
        }
    }

    /** Mutable only while the script is editing its own unregistered row. */
    private static final class ItemRow {

        final ItemStack prototype;
        long amount, minimum, maximum;
        double chance = 1;
        String selector = "";
        boolean fixed, ignoreOutputCheck;
        ItemAllocationMode allocation = ItemAllocationMode.AUTO;
        ItemStack preview = ItemStack.EMPTY;

        ItemRow(ItemStack source, long amount, HolderLookup.Provider registries) {
            prototype = ItemStackSnapshots.detached(source.copyWithCount(1), registries);
            this.amount = amount;
        }

        ItemAmount freeze(HolderLookup.Provider registries) {
            return new ItemAmount(
                    prototype,
                    amount,
                    chance,
                    selector,
                    "exact",
                    preview,
                    fixed,
                    minimum,
                    maximum,
                    ignoreOutputCheck).withAllocation(allocation).capture(registries);
        }
    }

    private record TriggerTarget(TriggerPhase phase, int row) {}

    private record TriggerSettings(int tick, boolean repeatable) {

        private static final TriggerSettings NONE = new TriggerSettings(0, false);
    }

    private record Preparation(
                               RecipePreparationEvents.Type type,
                               boolean factoryOnly,
                               RecipePreparationEvents.Handler callback) {}

    private final KubeJSRecipeAdapterRegistration owner;
    private final ResourceLocation machine;
    private final ResourceLocation adapter;
    private String id;
    private boolean allRecipes = true;
    private List<ResourceLocation> recipes = List.of();
    private int duration;
    private long energyPerTick;
    private long energyOutputPerTick;
    private int energyRequirements;
    private int energyOutputRequirements;
    private int priority;
    private boolean prioritySpecified;
    private final List<RecipeModifier> modifiers = new ArrayList<>();
    private final List<FluidRequirement> fluidInputs = new ArrayList<>(), fluidOutputs = new ArrayList<>();
    private final List<FluidRequirement> fluidPerTickInputs = new ArrayList<>(), fluidPerTickOutputs = new ArrayList<>();
    private final List<ChemicalRequirement> chemicalInputs = new ArrayList<>(), chemicalOutputs = new ArrayList<>(),
            chemicalPerTick = new ArrayList<>(), chemicalPerTickOutputs = new ArrayList<>();
    private final List<ItemRow> itemOutputs = new ArrayList<>();
    private final List<ItemRow> itemInputs = new ArrayList<>();
    private final Map<Integer, Integer> durableInputs = new LinkedHashMap<>();
    private final List<IngredientArrayData.Group> ingredientArrays = new ArrayList<>(),
            randomItemOutputs = new ArrayList<>();
    private final List<KubeJSIngredientArrayBuilder.GroupCallbacks> arrayCallbacks = new ArrayList<>();
    private Optional<Boolean> loadJei = Optional.empty();
    private final Map<RecipeAdapterCustomization.Phase, String> selectors = new EnumMap<>(
            RecipeAdapterCustomization.Phase.class);
    private Optional<Boolean> parallelized = Optional.empty();
    private Optional<RecipeFailureAction> failureAction = Optional.empty();
    private Optional<String> threadName = Optional.empty();
    private Optional<Integer> maxThreads = Optional.empty();
    private final List<String> tooltips = new ArrayList<>();
    private final KubeJSAdapterCallbackBindings callbacks = new KubeJSAdapterCallbackBindings();
    private final List<Preparation> preparationHandlers = new ArrayList<>();
    private final List<RecipeAdapterCustomization.ItemParallelism> itemParallelism = new ArrayList<>();
    private LastRequirement last = LastRequirement.NONE;
    private List<ChemicalRequirement> lastChemicals;
    private boolean built;
    private final Map<TriggerTarget, TriggerSettings> triggers = new LinkedHashMap<>();
    private List<RecipeAdapterCustomization.Trigger> capturedTriggers;

    public KubeJSRecipeAdapterBuilder setTriggerTime(Number ticks) {
        return edit(() -> {
            int tick = (int) owner.integer(ticks, "trigger time", 0, Integer.MAX_VALUE);
            var target = triggerTarget();
            var previous = triggers.getOrDefault(target, TriggerSettings.NONE);
            triggers.put(target, new TriggerSettings(tick, previous.repeatable()));
            return this;
        }, ticks);
    }

    public KubeJSRecipeAdapterBuilder setTriggerRepeatable(boolean repeatable) {
        return edit(() -> {
            var target = triggerTarget();
            var previous = triggers.getOrDefault(target, TriggerSettings.NONE);
            triggers.put(target, new TriggerSettings(previous.tick(), repeatable));
            return this;
        });
    }

    private TriggerTarget triggerTarget() {
        return switch (last) {
            case ITEM_INPUT -> new TriggerTarget(TriggerPhase.ITEM_INPUT, itemInputs.size() - 1);
            case ITEM_OUTPUT -> new TriggerTarget(TriggerPhase.ITEM_OUTPUT, itemOutputs.size() - 1);
            case FLUID_INPUT -> new TriggerTarget(TriggerPhase.FLUID_INPUT, fluidInputs.size() - 1);
            case FLUID_OUTPUT -> new TriggerTarget(TriggerPhase.FLUID_OUTPUT, fluidOutputs.size() - 1);
            case CHEMICAL -> {
                if (lastChemicals == chemicalPerTick || lastChemicals == chemicalPerTickOutputs) {
                    throw owner.reject("Trigger time requires startup/final IO; per-tick rows already execute each tick");
                }
                yield new TriggerTarget(
                        lastChemicals == chemicalInputs ? TriggerPhase.CHEMICAL_INPUT : TriggerPhase.CHEMICAL_OUTPUT,
                        lastChemicals.size() - 1);
            }
            default -> throw owner.reject("Trigger time requires a last appended item, fluid or chemical startup/final row");
        };
    }

    private int[] prepareTriggeredResources() {
        var captured = new ArrayList<RecipeAdapterCustomization.Trigger>();
        var removals = new HashMap<TriggerPhase, Set<Integer>>();
        for (var entry : triggers.entrySet()) {
            if (entry.getValue().tick() == 0) {
                continue;
            }
            captured.add(captureTriggeredRow(entry.getKey(), entry.getValue()));
            removals.computeIfAbsent(entry.getKey().phase(), ignored -> new HashSet<>()).add(entry.getKey().row());
        }
        var removedOutputs = removals.getOrDefault(TriggerPhase.ITEM_OUTPUT, Set.of());
        int[] outputRows = new int[itemOutputs.size()];
        int nextRow = 0;
        for (int index = 0; index < outputRows.length; index++) {
            outputRows[index] = removedOutputs.contains(index) ? -1 : nextRow++;
        }
        removals.forEach(this::removeTriggeredRows);
        capturedTriggers = captured;
        return outputRows;
    }

    private RecipeAdapterCustomization.Trigger captureTriggeredRow(TriggerTarget target, TriggerSettings timing) {
        if (duration > 0 && timing.tick() > duration) {
            throw owner.reject("Trigger time exceeds the explicit adapter duration");
        }
        var phase = target.phase();
        int index = target.row();
        var io = phase.io;
        boolean inherited = false;
        TriggeredResourceData.Row row;
        if (phase == TriggerPhase.ITEM_INPUT || phase == TriggerPhase.ITEM_OUTPUT) {
            var item = (io == RecipeModifier.Io.INPUT ? itemInputs : itemOutputs).get(index);
            if (item.maximum != 0 || io == RecipeModifier.Io.INPUT && durableInputs.containsKey(index)) {
                throw owner.reject("Triggered items cannot combine random quantities or durability payment");
            }
            if (item.allocation != ItemAllocationMode.AUTO) {
                throw owner.reject("Triggered items cannot use ordinary input allocation policies");
            }
            if (!item.preview.isEmpty()) {
                throw owner.reject("Triggered item rows cannot use an item preview");
            }
            if (item.ignoreOutputCheck) {
                throw owner.reject("Triggered outputs require complete output space");
            }
            row = new TriggeredResourceData.Row(
                    "item",
                    io,
                    timing.tick(),
                    timing.repeatable(),
                    item.amount,
                    item.chance,
                    item.selector,
                    Optional.of(item.prototype),
                    Optional.empty(),
                    Optional.empty(),
                    item.fixed,
                    "exact");
        } else if (phase == TriggerPhase.FLUID_INPUT || phase == TriggerPhase.FLUID_OUTPUT) {
            var fluid = (io == RecipeModifier.Io.INPUT ? fluidInputs : fluidOutputs).get(index);
            if (fluid.ignoreOutputCheck()) {
                throw owner.reject("Triggered outputs require complete output space");
            }
            var prototype = fluid.stack();
            row = new TriggeredResourceData.Row(
                    "fluid",
                    io,
                    timing.tick(),
                    timing.repeatable(),
                    prototype.getAmount(),
                    fluid.chance(),
                    fluid.selector(),
                    Optional.empty(),
                    Optional.of(prototype),
                    Optional.empty(),
                    fluid.parallelUnaffected(),
                    "exact");
            inherited = !fluid.selectorSpecified();
        } else {
            var chemical = (io == RecipeModifier.Io.INPUT ? chemicalInputs : chemicalOutputs).get(index);
            if (chemical.ignoreOutputCheck()) {
                throw owner.reject("Triggered outputs require complete output space");
            }
            row = new TriggeredResourceData.Row(
                    "chemical",
                    io,
                    timing.tick(),
                    timing.repeatable(),
                    chemical.amount(),
                    chemical.chance(),
                    chemical.selector(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.of(chemical.chemical()),
                    false,
                    "exact");
        }
        return new RecipeAdapterCustomization.Trigger(row.capture(registries()), inherited);
    }

    private void removeTriggeredRows(TriggerPhase phase, Set<Integer> removed) {
        if (phase == TriggerPhase.ITEM_INPUT && !durableInputs.isEmpty()) {
            var indexed = new LinkedHashMap<Integer, Integer>();
            durableInputs.forEach((index, damage) -> {
                if (removed.contains(index)) {
                    throw owner.reject("A triggered input cannot also pay durability");
                }
                int shifted = index - (int) removed.stream().filter(row -> row < index).count();
                indexed.put(shifted, damage);
            });
            durableInputs.clear();
            durableInputs.putAll(indexed);
        }
        List<?> rows = switch (phase) {
            case ITEM_INPUT -> itemInputs;
            case ITEM_OUTPUT -> itemOutputs;
            case FLUID_INPUT -> fluidInputs;
            case FLUID_OUTPUT -> fluidOutputs;
            case CHEMICAL_INPUT -> chemicalInputs;
            case CHEMICAL_OUTPUT -> chemicalOutputs;
        };
        removed.stream().sorted(Comparator.reverseOrder()).forEach(index -> rows.remove((int) index));
    }

    KubeJSRecipeAdapterBuilder(KubeJSRecipeAdapterRegistration owner, ResourceLocation machine, ResourceLocation adapter, String id) {
        this.owner = owner;
        this.machine = machine;
        this.adapter = adapter;
        this.id = id;
        if (id == null) {
            rejectDeclaration("create", "Invalid import identity");
        }
    }

    @Override
    void reportInvalid(String phase, String reason) {
        if (id != null) {
            RecipeRejections.warn("KubeJS import from " + adapter, machine, id, phase, reason);
        }
    }

    @Override
    void requireMutable() {
        owner.requireOpen();
        if (built || capturedTriggers != null) {
            throw new IllegalStateException("Recipe adapter builder has already been finalized");
        }
    }

    @Override
    HolderLookup.Provider resourceRegistries() {
        return registries();
    }

    @Override
    void requireResourceOverride(ResourceLocation id) {
        RecipeAdapterNativeResources.requireCustomizable(id);
    }

    @Override
    KubeJSRecipeAdapterBuilder clearLastResourceRow() {
        clearNativeResourceRow();
        last = LastRequirement.NONE;
        lastChemicals = null;
        return this;
    }

    public KubeJSRecipeAdapterBuilder consumeDurability(Number durability) {
        return edit(() -> {
            if (last != LastRequirement.ITEM_INPUT) {
                throw owner.reject("consumeDurability requires the last appended item input");
            }
            if (itemInputs.getLast().allocation != ItemAllocationMode.AUTO) {
                throw owner.reject("Durability payment cannot use ordinary input allocation policies");
            }
            int amount = (int) owner.integer(durability, "tool durability", 0, Integer.MAX_VALUE);
            var prototype = itemInputs.getLast().prototype;
            if (amount > 0 && !prototype.isDamageableItem()) {
                throw owner.reject("consumeDurability requires a damageable item");
            }
            if (amount == 0) {
                durableInputs.remove(itemInputs.size() - 1);
            } else {
                durableInputs.put(itemInputs.size() - 1, amount);
            }
            return this;
        }, durability);
    }

    private ItemPaymentData itemPayments() {
        var tools = durableInputs.entrySet().stream()
                .map(entry -> new ItemPaymentData.Tool(entry.getKey(), entry.getValue())).toList();
        return new ItemPaymentData(tools);
    }

    public KubeJSRecipeAdapterBuilder addEnergyPerTickInput(Number amount) {
        return edit(() -> addEnergy(owner.integer(amount, "FE/t", 0, Long.MAX_VALUE)), amount);
    }

    public KubeJSRecipeAdapterBuilder addEnergyPerTickInput(String amount) {
        return edit(() -> addEnergy(decimalInteger(amount, "FE/t", 0)), amount);
    }

    private KubeJSRecipeAdapterBuilder addEnergy(long addition) {
        requireMutable();
        if (!selectors.getOrDefault(RecipeAdapterCustomization.Phase.ENERGY_INPUT, "").isEmpty()) {
            throw owner.reject("Additional energy requirements cannot change a tagged energy cohort");
        }
        try {
            energyPerTick = Math.addExact(energyPerTick, addition);
            energyRequirements = Math.incrementExact(energyRequirements);
        } catch (ArithmeticException overflow) {
            throw owner.reject("Recipe adapter total FE/t exceeds the long range");
        }
        last = LastRequirement.ENERGY;

        return this;
    }

    public KubeJSRecipeAdapterBuilder addEnergyPerTickOutput(Number amount) {
        return edit(() -> addEnergyOutput(owner.integer(amount, "FE output/t", 0, Long.MAX_VALUE)), amount);
    }

    public KubeJSRecipeAdapterBuilder addEnergyPerTickOutput(String amount) {
        return edit(() -> addEnergyOutput(decimalInteger(amount, "FE output/t", 0)), amount);
    }

    private KubeJSRecipeAdapterBuilder addEnergyOutput(long amount) {
        requireMutable();
        if (!selectors.getOrDefault(RecipeAdapterCustomization.Phase.ENERGY_OUTPUT, "").isEmpty()) {
            throw owner.reject("Additional energy outputs cannot change a tagged energy cohort");
        }
        try {
            energyOutputPerTick = Math.addExact(energyOutputPerTick, amount);
            energyOutputRequirements = Math.incrementExact(energyOutputRequirements);
        } catch (ArithmeticException overflow) {
            throw owner.reject("Recipe adapter total FE output/t exceeds the long range");
        }
        last = LastRequirement.ENERGY_OUTPUT;

        return this;
    }

    public KubeJSRecipeAdapterBuilder addModifier(RecipeModifier modifier) {
        return edit(() -> {
            if (modifier == null) {
                throw owner.reject("Missing adapter modifier");
            }
            modifiers.add(modifier);

            return this;
        }, modifier);
    }

    public KubeJSRecipeAdapterBuilder addModifiers(List<RecipeModifier> values) {
        return edit(() -> {
            requireList(values, "modifiers");
            values.forEach(this::addModifier);

            return this;
        }, values);
    }

    public KubeJSRecipeAdapterBuilder addFluidInput(FluidStack fluid) {
        return edit(() -> {
            add(fluidInputs, captureFluid(fluid), "fluid input");
            last = LastRequirement.FLUID_INPUT;

            return this;
        }, fluid);
    }

    public KubeJSRecipeAdapterBuilder addFluidInputs(List<FluidStack> fluids) {
        return edit(() -> {
            requireList(fluids, "fluid inputs");
            fluids.forEach(this::addFluidInput);
            clearNativeResourceRow();
            last = LastRequirement.NONE;

            return this;
        }, fluids);
    }

    public KubeJSRecipeAdapterBuilder addFluidOutput(FluidStack fluid) {
        return edit(() -> {
            add(fluidOutputs, captureFluid(fluid), "fluid output");
            last = LastRequirement.FLUID_OUTPUT;

            return this;
        }, fluid);
    }

    public KubeJSRecipeAdapterBuilder addFluidOutputs(List<FluidStack> fluids) {
        return edit(() -> {
            requireList(fluids, "fluid outputs");
            fluids.forEach(this::addFluidOutput);
            clearNativeResourceRow();
            last = LastRequirement.NONE;

            return this;
        }, fluids);
    }

    public KubeJSRecipeAdapterBuilder addFluidPerTickInput(FluidStack fluid) {
        return edit(() -> {
            add(fluidPerTickInputs, captureFluid(fluid), "fluid-per-tick input");
            last = LastRequirement.FLUID_PER_TICK;

            return this;
        }, fluid);
    }

    public KubeJSRecipeAdapterBuilder addFluidPerTickOutput(FluidStack fluid) {
        return edit(() -> {
            add(fluidPerTickOutputs, captureFluid(fluid), "fluid-per-tick output");
            last = LastRequirement.FLUID_PER_TICK_OUTPUT;

            return this;
        }, fluid);
    }

    public KubeJSRecipeAdapterBuilder addFluidPerTickInputs(List<FluidStack> fluids) {
        return edit(() -> {
            requireList(fluids, "fluid-per-tick inputs");
            fluids.forEach(this::addFluidPerTickInput);
            clearNativeResourceRow();
            last = LastRequirement.NONE;

            return this;
        }, fluids);
    }

    public KubeJSRecipeAdapterBuilder addFluidPerTickOutputs(List<FluidStack> fluids) {
        return edit(() -> {
            requireList(fluids, "fluid-per-tick outputs");
            fluids.forEach(this::addFluidPerTickOutput);
            clearNativeResourceRow();
            last = LastRequirement.NONE;

            return this;
        }, fluids);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalInput(String chemical, Number amount) {
        return edit(() -> addChemical(chemicalInputs, chemical, chemicalAmount(amount)), chemical, amount);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalInput(String chemical, String amount) {
        return edit(
                () -> addChemical(chemicalInputs, chemical, decimalInteger(amount, "chemical amount", 1)),
                chemical,
                amount);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalOutput(String chemical, Number amount) {
        return edit(() -> addChemical(chemicalOutputs, chemical, chemicalAmount(amount)), chemical, amount);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalOutput(String chemical, String amount) {
        return edit(
                () -> addChemical(chemicalOutputs, chemical, decimalInteger(amount, "chemical amount", 1)),
                chemical,
                amount);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalPerTickInput(String chemical, Number amount) {
        return edit(() -> addChemical(chemicalPerTick, chemical, chemicalAmount(amount)), chemical, amount);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalPerTickInput(String chemical, String amount) {
        return edit(
                () -> addChemical(chemicalPerTick, chemical, decimalInteger(amount, "chemical amount", 1)),
                chemical,
                amount);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalPerTickOutput(String chemical, Number amount) {
        return edit(() -> addChemical(chemicalPerTickOutputs, chemical, chemicalAmount(amount)), chemical, amount);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalPerTickOutput(String chemical, String amount) {
        return edit(
                () -> addChemical(chemicalPerTickOutputs, chemical, decimalInteger(amount, "chemical amount", 1)),
                chemical,
                amount);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalInput(ChemicalRequirement chemical) {
        return edit(() -> addChemical(chemicalInputs, chemical), chemical);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalOutput(ChemicalRequirement chemical) {
        return edit(() -> addChemical(chemicalOutputs, chemical), chemical);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalPerTickInput(ChemicalRequirement chemical) {
        return edit(() -> addChemical(chemicalPerTick, chemical), chemical);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalPerTickOutput(ChemicalRequirement chemical) {
        return edit(() -> addChemical(chemicalPerTickOutputs, chemical), chemical);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalInputs(List<ChemicalRequirement> chemicals) {
        return edit(() -> addChemicals(chemicalInputs, chemicals), chemicals);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalOutputs(List<ChemicalRequirement> chemicals) {
        return edit(() -> addChemicals(chemicalOutputs, chemicals), chemicals);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalPerTickInputs(List<ChemicalRequirement> chemicals) {
        return edit(() -> addChemicals(chemicalPerTick, chemicals), chemicals);
    }

    @Override
    public KubeJSRecipeAdapterBuilder addChemicalPerTickOutputs(List<ChemicalRequirement> chemicals) {
        return edit(() -> addChemicals(chemicalPerTickOutputs, chemicals), chemicals);
    }

    private KubeJSRecipeAdapterBuilder addChemical(List<ChemicalRequirement> rows, ChemicalRequirement chemical) {
        requireMutable();
        add(rows, chemical, "chemical");
        lastChemicals = rows;
        last = LastRequirement.CHEMICAL;

        return this;
    }

    private KubeJSRecipeAdapterBuilder addChemicals(List<ChemicalRequirement> rows, List<ChemicalRequirement> chemicals) {
        requireMutable();
        requireList(chemicals, "chemicals");
        for (var chemical : chemicals) {
            addChemical(rows, chemical);
        }
        clearNativeResourceRow();
        last = LastRequirement.NONE;
        lastChemicals = null;

        return this;
    }

    private KubeJSRecipeAdapterBuilder addChemical(List<ChemicalRequirement> rows, String chemical, long amount) {
        requireMutable();
        add(rows, new ChemicalRequirement(owner.identifier(chemical, "chemical"), amount, ""), "chemical");
        lastChemicals = rows;
        last = LastRequirement.CHEMICAL;

        return this;
    }

    public KubeJSRecipeAdapterBuilder addItemOutput(ItemStack stack) {
        return edit(() -> addItemOutput(stack, stack == null ? null : stack.getCount()), stack);
    }

    public KubeJSRecipeAdapterBuilder addItemInput(Context context, Object ingredient) {
        return edit(() -> addScriptItemInput(context, ingredient, null), ingredient);
    }

    public KubeJSRecipeAdapterBuilder addItemInput(Context context, Object ingredient, Object amount) {
        return edit(() -> {
            if (amount == null) {
                throw owner.reject("Recipe adapter item input amount is missing");
            }
            return addScriptItemInput(context, ingredient, amount);
        }, ingredient, amount);
    }

    private KubeJSRecipeAdapterBuilder addScriptItemInput(Context context, Object value, Object amount) {
        requireMutable();
        try {
            var ingredient = KubeJSRecipeArguments.itemIngredient(value);
            if (ingredient != null) {
                long count = amount == null ? 1L : KubeJSRecipeArguments.itemAmount(amount);
                return addIngredientArrayInput(
                        KubeJSIngredientArrayBuilder.newBuilder().addIngredient(ingredient, Long.valueOf(count)));
            }
            var stack = KubeJSRecipeArguments.itemStack(context, value);
            return addItemInput(stack, amount == null ? stack.getCount() : KubeJSRecipeArguments.itemAmount(amount));
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw owner.reject("Invalid adapter item input: " + invalid.getMessage());
        }
    }

    @HideFromJS
    public KubeJSRecipeAdapterBuilder addItemInput(ItemStack stack) {
        return edit(() -> addItemInput(stack, stack == null ? null : stack.getCount()), stack);
    }

    @HideFromJS
    public KubeJSRecipeAdapterBuilder addItemInput(ItemStack stack, Number amount) {
        return edit(
                () -> addItemInput(stack, owner.integer(amount, "item input amount", 1, Long.MAX_VALUE)),
                stack,
                amount);
    }

    @HideFromJS
    public KubeJSRecipeAdapterBuilder addItemInput(ItemStack stack, String amount) {
        return edit(() -> addItemInput(stack, decimalInteger(amount, "item input amount", 1)), stack, amount);
    }

    private KubeJSRecipeAdapterBuilder addItemInput(ItemStack stack, long amount) {
        requireMutable();
        if (stack == null || stack.isEmpty()) {
            throw owner.reject("Adapter item inputs require a nonempty stack");
        }
        itemInputs.add(new ItemRow(stack, amount, owner.registries()));
        last = LastRequirement.ITEM_INPUT;

        return this;
    }

    public KubeJSRecipeAdapterBuilder addItemInputs(Context context, List<?> stacks) {
        return edit(() -> {
            requireList(stacks, "item inputs");
            stacks.forEach(value -> addItemInput(context, value));
            clearNativeResourceRow();
            last = LastRequirement.NONE;

            return this;
        }, stacks);
    }

    @HideFromJS
    public KubeJSRecipeAdapterBuilder addItemInputs(List<ItemStack> stacks) {
        return edit(() -> addItemInputs(null, stacks), stacks);
    }

    public KubeJSRecipeAdapterBuilder addInput(Context context, Object resource) {
        return edit(
                () -> resource instanceof FluidStack fluid ? addFluidInput(fluid) : addItemInput(context, resource),
                resource);
    }

    @HideFromJS
    public KubeJSRecipeAdapterBuilder addInput(ItemStack stack) {
        return edit(() -> addItemInput(stack), stack);
    }

    public KubeJSRecipeAdapterBuilder addIngredientArrayInput(KubeJSIngredientArrayBuilder.IngredientArrayPrimer ingredients) {
        return edit(() -> {
            var group = ingredients.snapshot(owner.registries());
            add(ingredientArrays, group, "ingredient array");
            arrayCallbacks.add(ingredients.callbacksFor(group));
            last = LastRequirement.INGREDIENT_ARRAY;

            return this;
        }, ingredients);
    }

    public KubeJSRecipeAdapterBuilder addCatalystInput(Context context, Object ingredient, List<String> hints, List<RecipeModifier> rules) {
        return edit(() -> {
            try {
                return addCatalystInput(KubeJSRecipeArguments.catalyst(context, ingredient), hints, rules);
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                throw owner.reject("Invalid adapter catalyst input: " + invalid.getMessage());
            }
        }, ingredient, hints, rules);
    }

    @HideFromJS
    public KubeJSRecipeAdapterBuilder addCatalystInput(ItemStack ingredient, List<String> hints, List<RecipeModifier> rules) {
        return edit(
                () -> addCatalystInput(KubeJSIngredientArrayBuilder.newBuilder().addIngredient(ingredient), hints, rules),
                ingredient,
                hints,
                rules);
    }

    @HideFromJS
    public KubeJSRecipeAdapterBuilder addCatalystInput(FluidStack ingredient, List<String> hints, List<RecipeModifier> rules) {
        return edit(
                () -> addCatalystInput(KubeJSIngredientArrayBuilder.newBuilder().addIngredient(ingredient), hints, rules),
                ingredient,
                hints,
                rules);
    }

    @HideFromJS
    public KubeJSRecipeAdapterBuilder addCatalystInput(ChemicalRequirement ingredient, List<String> hints, List<RecipeModifier> rules) {
        return edit(
                () -> addCatalystInput(KubeJSIngredientArrayBuilder.newBuilder().addIngredient(ingredient), hints, rules),
                ingredient,
                hints,
                rules);
    }

    @HideFromJS
    public KubeJSRecipeAdapterBuilder addCatalystInput(KubeJSIngredientArrayBuilder.IngredientArrayPrimer ingredients, List<String> hints, List<RecipeModifier> rules) {
        return edit(() -> {
            addIngredientArrayInput(ingredients);
            KubeJSIngredientArrayBuilder.makeLastGroupCatalyst(ingredientArrays, hints, rules);

            return this;
        }, ingredients, hints, rules);
    }

    public KubeJSRecipeAdapterBuilder addRandomItemOutput(KubeJSIngredientArrayBuilder.IngredientArrayPrimer ingredients) {
        return edit(() -> {
            var group = ingredients.snapshotForOutput(owner.registries());
            IngredientArrayData.validateRandomOutput(group);
            add(randomItemOutputs, group, "random output group");
            arrayCallbacks.add(ingredients.callbacksFor(group));
            last = LastRequirement.RANDOM_OUTPUT;

            return this;
        }, ingredients);
    }

    public KubeJSRecipeAdapterBuilder setMinMaxAmount(Number minimum, Number maximum) {
        return edit(
                () -> setItemRange(
                        owner.integer(minimum, "minimum item amount", 0, Long.MAX_VALUE),
                        owner.integer(maximum, "maximum item amount", 1, Long.MAX_VALUE)),
                minimum,
                maximum);
    }

    public KubeJSRecipeAdapterBuilder setInputAllocation(String allocation) {
        return edit(() -> {
            try {
                var mode = ItemAllocationMode.parse(allocation);
                if (last == LastRequirement.INGREDIENT_ARRAY) {
                    KubeJSIngredientArrayBuilder.setLastGroupAllocation(ingredientArrays, mode, owner::reject);
                } else if (last == LastRequirement.ITEM_INPUT && !durableInputs.containsKey(itemInputs.size() - 1) && triggers.getOrDefault(triggerTarget(), TriggerSettings.NONE).tick() == 0) {
                    itemInputs.getLast().allocation = mode;
                } else {
                    throw owner.reject("Allocation policy requires an ordinary item input");
                }
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                throw owner.reject("Invalid adapter input allocation: " + invalid.getMessage());
            }
            return this;
        }, allocation);
    }

    public KubeJSRecipeAdapterBuilder setMinMaxAmount(String minimum, String maximum) {
        return edit(
                () -> setItemRange(
                        decimalInteger(minimum, "minimum item amount", 0),
                        decimalInteger(maximum, "maximum item amount", 1)),
                minimum,
                maximum);
    }

    private KubeJSRecipeAdapterBuilder setItemRange(long min, long max) {
        requireMutable();
        if (min > max) {
            throw owner.reject("Minimum item amount exceeds maximum");
        }
        if (last != LastRequirement.ITEM_INPUT && last != LastRequirement.ITEM_OUTPUT) {
            throw owner.reject("setMinMaxAmount requires an appended item row");
        }
        var row = (last == LastRequirement.ITEM_INPUT ? itemInputs : itemOutputs).getLast();
        row.amount = max;
        row.minimum = min;
        row.maximum = max;

        return this;
    }

    public KubeJSRecipeAdapterBuilder setLoadJEI(boolean load) {
        return edit(() -> {
            loadJei = Optional.of(load);

            return this;
        });
    }

    public KubeJSRecipeAdapterBuilder addItemOutput(ItemStack stack, Number amount) {
        return edit(
                () -> addItemOutput(stack, owner.integer(amount, "item output amount", 1, Long.MAX_VALUE)),
                stack,
                amount);
    }

    public KubeJSRecipeAdapterBuilder addItemOutput(ItemStack stack, String amount) {
        return edit(() -> addItemOutput(stack, decimalInteger(amount, "item output amount", 1)), stack, amount);
    }

    private KubeJSRecipeAdapterBuilder addItemOutput(ItemStack stack, long amount) {
        requireMutable();
        if (stack == null || stack.isEmpty()) {
            throw owner.reject("Recipe adapter item output must not be empty");
        }
        try {
            add(itemOutputs, new ItemRow(stack, amount, registries()), "item output");
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw owner.reject("Invalid recipe adapter item output: " + invalid.getMessage());
        }
        last = LastRequirement.ITEM_OUTPUT;

        return this;
    }

    public KubeJSRecipeAdapterBuilder addItemOutputs(List<ItemStack> stacks) {
        return edit(() -> {
            requireList(stacks, "item outputs");
            stacks.forEach(this::addItemOutput);
            clearNativeResourceRow();
            last = LastRequirement.NONE;

            return this;
        }, stacks);
    }

    public KubeJSRecipeAdapterBuilder setChance(Object chance) {
        return edit(() -> {
            final double probability;
            try {
                probability = KubeJSNumbers.probability(chance);
            } catch (IllegalArgumentException invalid) {
                throw owner.reject(invalid.getMessage());
            }
            if (last == LastRequirement.ITEM_INPUT) {
                itemInputs.getLast().chance = probability;
            } else if (last == LastRequirement.RANDOM_OUTPUT) {
                KubeJSIngredientArrayBuilder.setLastGroupChance(randomItemOutputs, probability);
            } else if (last == LastRequirement.INGREDIENT_ARRAY) {
                KubeJSIngredientArrayBuilder.setLastGroupChance(ingredientArrays, probability);
            } else if (last == LastRequirement.ITEM_OUTPUT) {
                itemOutputs.getLast().chance = probability;
            } else if (last == LastRequirement.CHEMICAL) {
                var previous = lastChemicals.getLast();
                lastChemicals.set(
                        lastChemicals.size() - 1,
                        new ChemicalRequirement(
                                previous.chemical(),
                                previous.amount(),
                                previous.selector(),
                                probability,
                                previous.ignoreOutputCheck()));
            } else if (last == LastRequirement.FLUID_INPUT || last == LastRequirement.FLUID_OUTPUT || last == LastRequirement.FLUID_PER_TICK || last == LastRequirement.FLUID_PER_TICK_OUTPUT) {
                editLastFluid(row -> row.withAmountAndChance(row.stack().getAmount(), probability));
            } else {
                throw owner.reject("Adapter chance requires the last single item output, chemical or fluid row");
            }

            return this;
        }, chance);
    }

    /** The native overflow contract applies only to appended completion rows. */
    public KubeJSRecipeAdapterBuilder setIgnoreOutputCheck(boolean ignored) {
        return edit(() -> {
            if (last == LastRequirement.ITEM_OUTPUT) {
                rejectTriggeredOverflow(TriggerPhase.ITEM_OUTPUT, itemOutputs.size() - 1, ignored);
                itemOutputs.getLast().ignoreOutputCheck = ignored;
            } else if (last == LastRequirement.FLUID_OUTPUT) {
                rejectTriggeredOverflow(TriggerPhase.FLUID_OUTPUT, fluidOutputs.size() - 1, ignored);
                editLastFluid(row -> row.withIgnoreOutputCheck(ignored));
            } else if (last == LastRequirement.CHEMICAL && lastChemicals == chemicalOutputs) {
                rejectTriggeredOverflow(TriggerPhase.CHEMICAL_OUTPUT, chemicalOutputs.size() - 1, ignored);
                var row = lastChemicals.getLast();
                lastChemicals.set(
                        lastChemicals.size() - 1,
                        new ChemicalRequirement(row.chemical(), row.amount(), row.selector(), row.chance(), ignored));
            } else if (ignored && (last == LastRequirement.ENERGY_OUTPUT || last == LastRequirement.FLUID_PER_TICK_OUTPUT || last == LastRequirement.RANDOM_OUTPUT || last == LastRequirement.NONE || last == LastRequirement.CHEMICAL && lastChemicals == chemicalPerTickOutputs)) {
                throw owner.reject("Ignoring output capacity requires one completion item, fluid or chemical row");
            }
            return this;
        });
    }

    private void rejectTriggeredOverflow(TriggerPhase phase, int row, boolean ignored) {
        if (ignored && triggers.getOrDefault(new TriggerTarget(phase, row), TriggerSettings.NONE).tick() > 0) {
            throw owner.reject("Triggered outputs require complete output space");
        }
    }

    public KubeJSRecipeAdapterBuilder addPreCheckHandler(RecipePreparationEvents.Handler handler) {
        return edit(() -> addPreparationHandler(RecipePreparationEvents.Type.PRE_CHECK, false, handler), handler);
    }

    public KubeJSRecipeAdapterBuilder addPostCheckHandler(RecipePreparationEvents.Handler handler) {
        return edit(() -> addPreparationHandler(RecipePreparationEvents.Type.POST_CHECK, false, handler), handler);
    }

    @Deprecated
    public KubeJSRecipeAdapterBuilder addCheckHandler(RecipePreparationEvents.Handler handler) {
        return edit(() -> {
            addPreCheckHandler(handler);
            return addPostCheckHandler(handler);
        }, handler);
    }

    public KubeJSRecipeAdapterBuilder addPreTickHandler(RecipePreparationEvents.Handler handler) {
        return edit(() -> addPreparationHandler(RecipePreparationEvents.Type.PRE_TICK, false, handler), handler);
    }

    public KubeJSRecipeAdapterBuilder addFactoryPreTickHandler(RecipePreparationEvents.Handler handler) {
        return edit(() -> addPreparationHandler(RecipePreparationEvents.Type.PRE_TICK, true, handler), handler);
    }

    private KubeJSRecipeAdapterBuilder addPreparationHandler(RecipePreparationEvents.Type type, boolean factoryOnly, RecipePreparationEvents.Handler handler) {
        requireMutable();
        if (handler == null) {
            throw owner.reject("Adapter preparation requires a callback");
        }
        preparationHandlers.add(new Preparation(type, factoryOnly, handler));
        return this;
    }

    private ResourceLocation preparationIdentity(int index) {
        return KubeJSCallbackIds.identity(machine, "adapter/" + adapter + "/" + id + "/preparation/" + index);
    }

    private List<RecipeAdapterCustomization.PreparationBinding> capturePreparation() {
        var bindings = new ArrayList<RecipeAdapterCustomization.PreparationBinding>();
        for (int index = 0; index < preparationHandlers.size(); index++) {
            var handler = preparationHandlers.get(index);
            bindings.add(
                    new RecipeAdapterCustomization.PreparationBinding(
                            preparationIdentity(index),
                            handler.type(),
                            handler.factoryOnly()));
        }
        return List.copyOf(bindings);
    }

    public KubeJSRecipeAdapterBuilder setTag(String selector) {
        return edit(() -> {
            try {
                ResourceSelector.require(selector);
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                throw owner.reject("Invalid adapter selector: " + invalid.getMessage());
            }
            if (last == LastRequirement.NONE && trySetResourceTag(selector)) {
                return this;
            }
            switch (last) {
                case RANDOM_OUTPUT -> KubeJSIngredientArrayBuilder.setLastGroupSelector(randomItemOutputs, selector);
                case ITEM_INPUT -> itemInputs.getLast().selector = selector;
                case INGREDIENT_ARRAY -> KubeJSIngredientArrayBuilder.setLastGroupSelector(ingredientArrays, selector);
                case ITEM_OUTPUT -> {
                    itemOutputs.getLast().selector = selector;
                }
                case CHEMICAL -> {
                    var previous = lastChemicals.getLast();
                    lastChemicals.set(
                            lastChemicals.size() - 1,
                            new ChemicalRequirement(
                                    previous.chemical(),
                                    previous.amount(),
                                    selector,
                                    previous.chance(),
                                    previous.ignoreOutputCheck()));
                }
                case FLUID_INPUT, FLUID_OUTPUT, FLUID_PER_TICK, FLUID_PER_TICK_OUTPUT -> editLastFluid(
                        row -> new FluidRequirement(row.stack(), row.chance(), row.parallelUnaffected(), selector)
                                .withIgnoreOutputCheck(row.ignoreOutputCheck()));
                case ENERGY -> {
                    if (energyRequirements != 1) {
                        throw owner.reject("Adapter energy tags require one energy requirement");
                    }
                    cohort(RecipeAdapterCustomization.Phase.ENERGY_INPUT, selector);
                }
                case ENERGY_OUTPUT -> {
                    if (energyOutputRequirements != 1) {
                        throw owner.reject("Adapter energy output tags require one output requirement");
                    }
                    cohort(RecipeAdapterCustomization.Phase.ENERGY_OUTPUT, selector);
                }
                default -> throw owner.reject("Adapter tag requires a preceding resource requirement");
            }

            return this;
        }, selector);
    }

    private void editLastFluid(UnaryOperator<FluidRequirement> edit) {
        var rows = switch (last) {
            case FLUID_INPUT -> fluidInputs;
            case FLUID_OUTPUT -> fluidOutputs;
            case FLUID_PER_TICK -> fluidPerTickInputs;
            case FLUID_PER_TICK_OUTPUT -> fluidPerTickOutputs;
            default -> throw owner.reject("No last fluid requirement");
        };
        rows.set(rows.size() - 1, edit.apply(rows.getLast()));
    }

    public KubeJSRecipeAdapterBuilder setFluidInputTag(String selector) {
        return edit(() -> phase(RecipeAdapterCustomization.Phase.FLUID_INPUT, selector), selector);
    }

    public KubeJSRecipeAdapterBuilder setFluidOutputTag(String selector) {
        return edit(() -> phase(RecipeAdapterCustomization.Phase.FLUID_OUTPUT, selector), selector);
    }

    public KubeJSRecipeAdapterBuilder setFluidPerTickTag(String selector) {
        return edit(() -> phase(RecipeAdapterCustomization.Phase.FLUID_PER_TICK, selector), selector);
    }

    public KubeJSRecipeAdapterBuilder setEnergyInputTag(String selector) {
        return edit(() -> phase(RecipeAdapterCustomization.Phase.ENERGY_INPUT, selector), selector);
    }

    public KubeJSRecipeAdapterBuilder setEnergyOutputTag(String selector) {
        return edit(() -> phase(RecipeAdapterCustomization.Phase.ENERGY_OUTPUT, selector), selector);
    }

    private KubeJSRecipeAdapterBuilder phase(RecipeAdapterCustomization.Phase phase, String selector) {
        requireMutable();
        try {
            cohort(phase, ResourceSelector.require(selector));
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw owner.reject("Invalid adapter phase selector: " + invalid.getMessage());
        }

        return this;
    }

    private void cohort(RecipeAdapterCustomization.Phase phase, String selector) {
        var previous = selectors.putIfAbsent(phase, selector);
        if (previous != null && !previous.equals(selector)) {
            throw owner.reject("Adapter fluid/energy selectors apply to the entire phase, not independent rows");
        }
    }

    public KubeJSRecipeAdapterBuilder setParallelized(boolean enabled) {
        return edit(() -> {
            parallelized = Optional.of(enabled);

            return this;
        });
    }

    public KubeJSRecipeAdapterBuilder setParallelizeUnaffected(boolean enabled) {
        return edit(() -> {
            if (last == LastRequirement.RANDOM_OUTPUT) {
                KubeJSIngredientArrayBuilder.setLastGroupParallelUnaffected(randomItemOutputs, enabled);
            } else if (last == LastRequirement.INGREDIENT_ARRAY) {
                KubeJSIngredientArrayBuilder.setLastGroupParallelUnaffected(ingredientArrays, enabled);
            } else if (last == LastRequirement.ITEM_INPUT) {
                itemInputs.getLast().fixed = enabled;
            } else if (last == LastRequirement.ITEM_OUTPUT) {
                itemOutputs.getLast().fixed = enabled;
            } else if (last == LastRequirement.FLUID_INPUT || last == LastRequirement.FLUID_OUTPUT) {
                editLastFluid(
                        row -> (row.selectorSpecified() ? new FluidRequirement(
                                row.stack(),
                                row.chance(),
                                enabled,
                                row.selector()) : new FluidRequirement(row.stack(), row.chance(), enabled))
                                .withIgnoreOutputCheck(row.ignoreOutputCheck()));
            } else {
                throw owner
                        .reject("Adapter parallel-unaffected applies only to the last single item or startup/output fluid row");
            }

            return this;
        });
    }

    public KubeJSRecipeAdapterBuilder setItemInputParallelizeUnaffected(Number row, boolean enabled) {
        return edit(() -> itemParallelism(RecipeModifier.Io.INPUT, row, enabled), row);
    }

    public KubeJSRecipeAdapterBuilder setItemOutputParallelizeUnaffected(Number row, boolean enabled) {
        return edit(() -> itemParallelism(RecipeModifier.Io.OUTPUT, row, enabled), row);
    }

    private KubeJSRecipeAdapterBuilder itemParallelism(RecipeModifier.Io io, Number row, boolean enabled) {
        requireMutable();
        int index = Math.toIntExact(owner.integer(row, "source item parallel row", 0, Long.MAX_VALUE));
        itemParallelism.removeIf(value -> value.io() == io && value.row() == index);
        add(
                itemParallelism,
                new RecipeAdapterCustomization.ItemParallelism(io, index, enabled),
                "source item parallel flags");

        return this;
    }

    public KubeJSRecipeAdapterBuilder setFailureAction(String action) {
        return edit(() -> {
            try {
                failureAction = Optional.of(RecipeFailureAction.parse(action));
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                throw owner.reject("Invalid adapter failure action: " + invalid.getMessage());
            }

            return this;
        }, action);
    }

    public KubeJSRecipeAdapterBuilder setThreadName(String name) {
        return edit(() -> {
            try {
                new RecipeExecutionOptions(name, maxThreads.orElse(0));
                threadName = Optional.of(name);
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                throw owner.reject("Invalid adapter thread name: " + invalid.getMessage());
            }

            return this;
        }, name);
    }

    public KubeJSRecipeAdapterBuilder setMaxThreads(Number limit) {
        return edit(() -> {
            int value = (int) owner.integer(limit, "maximum recipe threads", 0, Integer.MAX_VALUE);
            maxThreads = Optional.of(value);

            return this;
        }, limit);
    }

    public KubeJSRecipeAdapterBuilder addRecipeTooltip(String... lines) {
        return edit(() -> {
            if (lines == null) {
                throw owner.reject("Adapter recipe tooltip lines must not be null");
            }

            return addRecipeTooltips(List.of(lines));
        }, (Object) lines);
    }

    public KubeJSRecipeAdapterBuilder addRecipeTooltips(List<String> lines) {
        return edit(() -> {
            requireList(lines, "tooltip");
            var combined = new ArrayList<>(tooltips);
            combined.addAll(lines);
            try {
                var valid = new RecipeScriptOptions(combined, List.of()).tooltips();
                tooltips.clear();
                tooltips.addAll(valid);
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                throw owner.reject("Invalid adapter recipe tooltip: " + invalid.getMessage());
            }

            return this;
        }, lines);
    }

    public KubeJSRecipeAdapterBuilder setPreviewStack(ItemStack preview) {
        return edit(() -> {
            if (last != LastRequirement.ITEM_OUTPUT || preview == null || preview.isEmpty()) {
                throw owner.reject("Adapter preview requires a last appended item output and a nonempty display stack");
            }
            try {
                itemOutputs.getLast().preview = ItemStackSnapshots.detached(preview.copyWithCount(1), registries());
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                throw owner.reject("Invalid adapter preview stack: " + invalid.getMessage());
            }

            return this;
        }, preview);
    }

    /**
     * Preview custom data affects only the last appended item's artwork and hover
     * text.
     */
    public KubeJSRecipeAdapterBuilder setPreViewNBT(CompoundTag data) {
        return edit(() -> {
            if (last != LastRequirement.ITEM_OUTPUT || data == null) {
                throw owner.reject("Adapter preview NBT requires a last appended item output and compound data");
            }
            try {
                var row = itemOutputs.getLast();
                var copy = ItemStackSnapshots.detached(row.prototype, registries());
                copy.set(DataComponents.CUSTOM_DATA, CustomData.of(data.copy()));
                row.preview = copy;
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                throw owner.reject("Invalid adapter preview NBT: " + invalid.getMessage());
            }

            return this;
        }, data);
    }

    @HideFromJS
    public KubeJSRecipeAdapterBuilder addInput(FluidStack fluid) {
        return addFluidInput(fluid);
    }

    @HideFromJS
    public KubeJSRecipeAdapterBuilder addInputs(List<?> resources) {
        return edit(() -> addInputs(null, resources), resources);
    }

    public KubeJSRecipeAdapterBuilder addInputs(Context context, List<?> resources) {
        return edit(() -> {
            requireList(resources, "resource inputs");
            for (var resource : resources) {
                addInput(context, resource);
            }
            clearNativeResourceRow();
            last = LastRequirement.NONE;

            return this;
        }, resources);
    }

    public KubeJSRecipeAdapterBuilder addOutput(ItemStack item) {
        return edit(() -> addItemOutput(item), item);
    }

    public KubeJSRecipeAdapterBuilder addOutput(FluidStack fluid) {
        return addFluidOutput(fluid);
    }

    public KubeJSRecipeAdapterBuilder addOutputs(List<?> resources) {
        return edit(() -> {
            requireList(resources, "resource outputs");
            for (var resource : resources) {
                if (resource instanceof ItemStack item) {
                    addItemOutput(item);
                } else if (resource instanceof FluidStack fluid) {
                    addFluidOutput(fluid);
                } else {
                    throw owner.reject("Mixed adapter outputs require Item.of(...) or Fluid.of(...) values");
                }
            }
            clearNativeResourceRow();
            last = LastRequirement.NONE;

            return this;
        }, resources);
    }

    public KubeJSRecipeAdapterBuilder setNBTChecker(String checker) {
        return setItemInputChecker(0, checker);
    }

    public KubeJSRecipeAdapterBuilder setNBTChecker(RecipeItemCallbacks.Checker checker) {
        return setItemInputChecker(0, checker);
    }

    public KubeJSRecipeAdapterBuilder setItemInputChecker(Number row, String checker) {
        return edit(() -> {
            var binding = callbackRow(RecipeModifier.Io.INPUT, row, false);
            binding.checker = Optional.of(owner.identifier(checker, "item checker"));
            binding.inlineChecker = null;

            return this;
        }, row, checker);
    }

    public KubeJSRecipeAdapterBuilder setItemInputChecker(Number row, RecipeItemCallbacks.Checker checker) {
        return edit(() -> {
            var binding = callbackRow(RecipeModifier.Io.INPUT, row, false);
            if (checker == null) {
                throw owner.reject("Adapter item checker must not be null");
            }
            binding.checker = Optional.empty();
            binding.inlineChecker = checker;

            return this;
        }, row, checker);
    }

    public KubeJSRecipeAdapterBuilder addItemModifier(String modifier) {
        return edit(() -> addOutputModifier(lastAddedOutput(), modifier), modifier);
    }

    public KubeJSRecipeAdapterBuilder addItemModifier(RecipeItemCallbacks.Modifier modifier) {
        return edit(() -> addOutputModifier(lastAddedOutput(), modifier), modifier);
    }

    public KubeJSRecipeAdapterBuilder addItemOutputModifier(Number sourceRow, String modifier) {
        return edit(
                () -> addOutputModifier(callbackRow(RecipeModifier.Io.OUTPUT, sourceRow, false), modifier),
                sourceRow,
                modifier);
    }

    public KubeJSRecipeAdapterBuilder addItemOutputModifier(Number sourceRow, RecipeItemCallbacks.Modifier modifier) {
        return edit(
                () -> addOutputModifier(callbackRow(RecipeModifier.Io.OUTPUT, sourceRow, false), modifier),
                sourceRow,
                modifier);
    }

    public KubeJSRecipeAdapterBuilder addItemInputModifier(Number sourceRow, String modifier) {
        return edit(() -> {
            var binding = callbackRow(RecipeModifier.Io.INPUT, sourceRow, false);
            addModifierEntry(binding, new ModifierEntry(owner.identifier(modifier, "input item modifier"), null, null));

            return this;
        }, sourceRow, modifier);
    }

    public KubeJSRecipeAdapterBuilder addItemInputModifier(Number sourceRow, RecipeItemCallbacks.InputModifier modifier) {
        return edit(() -> {
            var binding = callbackRow(RecipeModifier.Io.INPUT, sourceRow, false);
            if (modifier == null) {
                throw owner.reject("Adapter input item modifier must not be null");
            }
            addModifierEntry(binding, new ModifierEntry(null, null, modifier));

            return this;
        }, sourceRow, modifier);
    }

    public KubeJSRecipeAdapterBuilder addInputItemModifier(String modifier) {
        return addItemInputModifier(0, modifier);
    }

    public KubeJSRecipeAdapterBuilder addInputItemModifier(RecipeItemCallbacks.InputModifier modifier) {
        return addItemInputModifier(0, modifier);
    }

    public KubeJSRecipeAdapterBuilder addInputItemModifier(Number sourceRow, String modifier) {
        return addItemInputModifier(sourceRow, modifier);
    }

    public KubeJSRecipeAdapterBuilder addInputItemModifier(Number sourceRow, RecipeItemCallbacks.InputModifier modifier) {
        return addItemInputModifier(sourceRow, modifier);
    }

    private KubeJSRecipeAdapterBuilder addOutputModifier(CallbackRow binding, String modifier) {
        addModifierEntry(binding, new ModifierEntry(owner.identifier(modifier, "output item modifier"), null, null));

        return this;
    }

    private KubeJSRecipeAdapterBuilder addOutputModifier(CallbackRow binding, RecipeItemCallbacks.Modifier modifier) {
        if (modifier == null) {
            throw owner.reject("Adapter output item modifier must not be null");
        }
        addModifierEntry(binding, new ModifierEntry(null, modifier, null));

        return this;
    }

    private void addModifierEntry(CallbackRow binding, ModifierEntry entry) {
        binding.modifiers.add(entry);
    }

    private CallbackRow lastAddedOutput() {
        requireMutable();
        if (last != LastRequirement.ITEM_OUTPUT) {
            throw owner.reject("Adapter item modifier requires a last appended item output; select source rows explicitly");
        }

        return callbackRow(RecipeModifier.Io.OUTPUT, itemOutputs.size() - 1, true);
    }

    private CallbackRow callbackRow(RecipeModifier.Io io, Number row, boolean addedOutput) {
        requireMutable();
        int index = Math.toIntExact(owner.integer(row, "item callback row", 0, Long.MAX_VALUE));
        return callbacks.row(io, index, addedOutput);
    }

    private long chemicalAmount(Number amount) {
        if (ExactIntegers.unsafeFloatingInteger(amount)) {
            throw owner.reject("Large adapter chemical amounts require an exact decimal string");
        }

        return owner.integer(amount, "chemical amount", 1, Long.MAX_VALUE);
    }

    private long decimalInteger(String amount, String field, long minimum) {
        requireMutable();
        try {
            return owner.integer(new BigDecimal(amount), field, minimum, Long.MAX_VALUE);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw owner.reject("Adapter " + field + " requires an exact decimal integer");
        }
    }

    private FluidRequirement captureFluid(FluidStack fluid) {
        if (fluid == null || fluid.isEmpty()) {
            throw owner.reject("Recipe adapter fluid requirement must not be empty");
        }
        try {
            return new FluidRequirement(fluid, 1).capture(registries());
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw owner.reject("Invalid recipe adapter fluid: " + invalid.getMessage());
        }
    }

    private HolderLookup.Provider registries() {
        return owner.registries();
    }

    private <T> void add(List<T> rows, T row, String field) {
        if (row == null) {
            throw owner.reject("Missing adapter " + field + " requirements");
        }
        rows.add(row);
    }

    private void requireList(List<?> rows, String field) {
        if (rows == null) {
            throw owner.reject("Adapter " + field + " list must not be null");
        }
    }

    /** Extension: overrides native duration; CRT supplied duration modifiers. */
    public KubeJSRecipeAdapterBuilder setDuration(Number ticks) {
        return edit(() -> {
            duration = (int) owner.integer(ticks, "duration", 1, Integer.MAX_VALUE);

            return this;
        }, ticks);
    }

    /** Extension: native priority remains an explicit import setting. */
    public KubeJSRecipeAdapterBuilder setPriority(Number priority) {
        return edit(() -> {
            this.priority = (int) owner.integer(priority, "priority", Integer.MIN_VALUE, Integer.MAX_VALUE);
            prioritySpecified = true;

            return this;
        }, priority);
    }

    /** Extension: limits this declaration to the selected source recipe IDs. */
    public KubeJSRecipeAdapterBuilder setSourceRecipes(List<String> sourceIds) {
        return edit(() -> {
            if (sourceIds == null) {
                throw owner.reject("Recipe adapter source ID list must not be null");
            }
            var selected = new ArrayList<ResourceLocation>(sourceIds.size());
            var seen = new HashSet<ResourceLocation>();
            for (String source : sourceIds) {
                var parsed = owner.identifier(source, "source recipe");
                if (!seen.add(parsed)) {
                    throw owner.reject("Duplicate recipe adapter source " + source);
                }
                selected.add(parsed);
            }
            recipes = List.copyOf(selected);
            allRecipes = false;

            return this;
        }, sourceIds);
    }

    /** Extension: distinguishes multiple imports from the same adapter. */
    public KubeJSRecipeAdapterBuilder setImportId(String id) {
        return edit(() -> {
            if (!DefinitionNames.validLocalId(id)) {
                throw owner.reject(
                        "Recipe adapter import ID must use 1..64 letters, digits, underscores, dots or hyphens with optional internal spaces");
            }
            this.id = id;

            return this;
        }, id);
    }

    public void build() {
        requireMutable();
        built = true;
        if (rejected()) {
            return;
        }
        RecipeAdapterImport declaration;
        RecipeScriptCallbacks.AdapterBindings bindings;
        try {
            int[] retainedOutputRows = prepareTriggeredResources();
            var compiledCallbacks = callbacks.compile(machine, adapter, id, retainedOutputRows);
            var groups = RecipeDeclarationSnapshots
                    .captureGroups(new IngredientArrayData(ingredientArrays, randomItemOutputs), registries());
            var customization = new RecipeAdapterCustomization(
                    modifiers,
                    fluidInputs,
                    fluidOutputs,
                    Optional.empty(),
                    chemicalInputs,
                    chemicalOutputs,
                    chemicalPerTick,
                    itemOutputs.stream().map(row -> row.freeze(registries())).toList(),
                    selectors,
                    parallelized,
                    failureAction,
                    energyOutputPerTick,
                    threadName,
                    maxThreads,
                    tooltips,
                    compiledCallbacks.bindings(),
                    itemParallelism,
                    chemicalPerTickOutputs,
                    fluidPerTickInputs,
                    fluidPerTickOutputs,
                    new RecipeAdapterCustomization.ResourceAdditions(
                            itemInputs.stream().map(row -> row.freeze(registries())).toList(),
                            groups,
                            itemPayments(),
                            capturedTriggers,
                            loadJei,
                            captureAdapterResources()),
                    capturePreparation());
            customization.validateCaptureSize(registries());
            declaration = new RecipeAdapterImport(
                    id,
                    adapter,
                    recipes,
                    allRecipes,
                    duration,
                    energyPerTick,
                    priority,
                    customization,
                    prioritySpecified);
            var checkers = new LinkedHashMap<>(compiledCallbacks.checkers());
            var itemModifiers = new LinkedHashMap<>(compiledCallbacks.modifiers());
            for (var group : arrayCallbacks) {
                checkers.putAll(group.checkers());
                itemModifiers.putAll(group.modifiers());
            }
            var preparation = new LinkedHashMap<ResourceLocation, RecipePreparationEvents.Handler>();
            for (int index = 0; index < preparationHandlers.size(); index++) {
                preparation.put(preparationIdentity(index), preparationHandlers.get(index).callback());
            }
            bindings = new RecipeScriptCallbacks.AdapterBindings(
                    new RecipeScriptCallbacks.Bindings(
                            checkers,
                            itemModifiers,
                            compiledCallbacks.inputModifiers(),
                            List.of(),
                            List.of()),
                    preparation);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            rejectDeclaration("build", invalid.getMessage());
            return;
        }
        owner.register(machine, declaration, bindings);
    }
}
