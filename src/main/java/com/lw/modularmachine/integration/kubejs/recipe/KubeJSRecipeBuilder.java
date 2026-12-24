package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemPaymentData;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.integration.kubejs.KubeJSNumbers;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSRecipeRows.ChemicalRow;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSRecipeRows.FluidRow;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSRecipeRows.ItemRow;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeDeclaredObservers;
import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers;
import com.lw.modularmachine.machine.recipe.RecipeRejections;
import com.lw.modularmachine.machine.recipe.RecipeScriptCallbacks;
import com.lw.modularmachine.machine.recipe.ingredient.ItemStackSnapshots;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.data.EnergyRecipeData;
import com.lw.modularmachine.machine.recipe.resource.data.FluidRecipeData;
import com.lw.modularmachine.machine.recipe.resource.data.ItemRecipeData;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.fluids.FluidStack;

import dev.latvian.mods.kubejs.recipe.RecipesKubeEvent;
import dev.latvian.mods.kubejs.script.KubeJSContext;
import dev.latvian.mods.kubejs.script.ScriptType;
import dev.latvian.mods.rhino.Context;
import dev.latvian.mods.rhino.util.HideFromJS;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Internal server-recipe facade; only build attaches a native declaration. */
public final class KubeJSRecipeBuilder {

    private KubeJSRecipeBuilder() {}

    public static RecipeItemCallbacks.ItemRequirement itemRequirement(ItemStack stack, Number amount) {
        return RecipeItemCallbacks.requirement(stack, amount);
    }

    public static RecipeItemCallbacks.ItemRequirement itemRequirement(ItemStack stack, String amount) {
        return RecipeItemCallbacks.requirement(stack, amount);
    }

    public static ChemicalRequirement chemical(String chemical, Number amount) {
        return chemical(chemical, KubeJSRecipeArguments.integer(amount, "chemical amount", 1, Long.MAX_VALUE));
    }

    public static ChemicalRequirement chemical(String chemical, String amount) {
        return chemical(chemical, KubeJSRecipeArguments.integer(amount, "chemical amount", 1, Long.MAX_VALUE));
    }

    private static ChemicalRequirement chemical(String chemical, long amount) {
        return new ChemicalRequirement(KubeJSRecipeArguments.identifier(chemical, "chemical"), amount, "");
    }

    public static RecipeBuilder newBuilder(Context context, RecipesKubeEvent event, String recipeName, String machineName, Number processingTickTime) {
        return newBuilder(context, event, recipeName, machineName, processingTickTime, 0);
    }

    public static RecipeBuilder newBuilder(Context context, RecipesKubeEvent event, String recipeName, String machineName, Number processingTickTime, Number sortingPriority) {
        requireServerScript(context);
        Objects.requireNonNull(event, "recipe event");
        var registration = ((MachineItemRecipeKubeJSSources.RecipeEvent) event).MMCECE$registration();
        registration.requireOpen();
        try {
            var id = KubeJSRecipeArguments.identifier(recipeName, "recipe");
            if (recipeName.indexOf(':') < 0) {
                id = ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, id.getPath());
            }
            return new RecipeBuilder(
                    event,
                    id,
                    KubeJSRecipeArguments.identifier(machineName, "machine"),
                    (int) KubeJSRecipeArguments.integer(processingTickTime, "processing tick time", 1, Integer.MAX_VALUE),
                    (int) KubeJSRecipeArguments
                            .integer(sortingPriority, "sorting priority", Integer.MIN_VALUE, Integer.MAX_VALUE));
        } catch (IllegalArgumentException invalid) {
            RecipeRejections.warn("KubeJS recipe", machineName, recipeName, "newBuilder", invalid.getMessage());
            return new RecipeBuilder(event, null, null, 0, 0);
        }
    }

    private static void requireServerScript(Context context) {
        if (!(context instanceof KubeJSContext kubeContext) || kubeContext.getType() != ScriptType.SERVER) {
            throw new IllegalStateException("Machine recipe builders require a server recipe script");
        }
    }

    public static final class RecipeBuilder extends KubeJSResourceRecipeBuilder<RecipeBuilder> {

        private enum LastRequirement {
            NONE,
            ITEM,
            ENERGY,
            ENERGY_OUTPUT,
            FLUID_INPUT,
            FLUID_OUTPUT,
            FLUID_PER_TICK,
            FLUID_PER_TICK_OUTPUT,
            INGREDIENT_ARRAY,
            RANDOM_OUTPUT,
            CHEMICAL
        }

        private final RecipesKubeEvent event;
        private final ResourceLocation id, machine;
        private final int duration, priority;
        private final Thread owner = Thread.currentThread();
        private final List<ItemRow> inputs = new ArrayList<>(), outputs = new ArrayList<>();
        private final List<FluidRow> fluidInputs = new ArrayList<>(), fluidOutputs = new ArrayList<>(),
                fluidPerTickInputs = new ArrayList<>(), fluidPerTickOutputs = new ArrayList<>();
        private final List<ChemicalRow> chemicalInputs = new ArrayList<>(), chemicalOutputs = new ArrayList<>(),
                chemicalPerTick = new ArrayList<>(), chemicalPerTickOutputs = new ArrayList<>();
        private final List<RecipeModifier> modifiers = new ArrayList<>();
        private final List<String> tooltips = new ArrayList<>();
        private final List<RecipeDeclaredObservers.Handler> lifecycleHandlers = new ArrayList<>();
        private final List<RecipePreparationHandlers.Handler> preparationHandlers = new ArrayList<>();
        private final List<IngredientArrayData.Group> ingredientArrays = new ArrayList<>();
        private final List<IngredientArrayData.Group> randomItemOutputs = new ArrayList<>();
        private final List<KubeJSIngredientArrayBuilder.GroupCallbacks> ingredientArrayCallbacks = new ArrayList<>();
        private long energyPerTick;
        private long energyOutputPerTick;
        private int energyRequirements;
        private int energyOutputRequirements;
        private String energySelector = "";
        private String energyOutputSelector = "";
        private String threadName = "";
        private int maxThreads;
        private String fluidInputSelector = "", fluidOutputSelector = "", fluidPerTickSelector = "";
        private boolean fluidInputTagged, fluidOutputTagged, fluidPerTickTagged, energyTagged;
        private boolean energyOutputTagged;
        private long randomSeed;
        private boolean loadJei = true;
        private Boolean parallelized;
        private RecipeFailureAction failureAction;
        private LastRequirement last = LastRequirement.NONE;
        private ItemRow lastItem;
        private ChemicalRow lastChemical;
        private FluidRow lastFluid;
        private boolean built;

        private RecipeBuilder(RecipesKubeEvent event, ResourceLocation id, ResourceLocation machine, int duration, int priority) {
            this.event = event;
            this.id = id;
            this.machine = machine;
            this.duration = duration;
            this.priority = priority;
            if (id == null) {
                rejectDeclaration("newBuilder", "Invalid recipe identity");
            }
        }

        @Override
        void requireMutable() {
            ((MachineItemRecipeKubeJSSources.RecipeEvent) event).MMCECE$registration().requireOpen();
            if (built || Thread.currentThread() != owner) {
                throw new IllegalStateException("Machine recipe builder is built or used outside its recipe thread");
            }
        }

        @Override
        void reportInvalid(String phase, String reason) {
            if (id != null) {
                RecipeRejections.warn("KubeJS recipe", machine, id, phase, reason);
            }
        }

        @Override
        HolderLookup.Provider resourceRegistries() {
            return event.registries.access();
        }

        @Override
        RecipeBuilder clearLastResourceRow() {
            clearNativeResourceRow();
            last = LastRequirement.NONE;
            lastItem = null;
            lastChemical = null;
            lastFluid = null;
            return this;
        }

        public RecipeBuilder addItemInput(Context context, Object ingredient) {
            return edit(() -> addScriptItem(context, inputs, ingredient, null), ingredient);
        }

        public RecipeBuilder addItemInput(Context context, Object ingredient, Object amount) {
            return edit(
                    () -> addScriptItem(context, inputs, ingredient, KubeJSRecipeArguments.itemAmount(amount)),
                    ingredient,
                    amount);
        }

        // Rhino gives ItemStack and Ingredient equal conversion priority for script
        // strings.
        private RecipeBuilder addScriptItem(Context context, List<ItemRow> rows, Object value, Long amount) {
            var ingredient = KubeJSRecipeArguments.itemIngredient(value);
            if (ingredient != null) {
                long count = amount == null ? 1L : amount;
                if (rows == inputs) {
                    return addIngredientArrayInput(
                            KubeJSIngredientArrayBuilder.newBuilder().addIngredient(ingredient, Long.valueOf(count)));
                }
                var prototype = KubeJSIngredientArrayBuilder.itemCandidates(ingredient, event.registries.access()).getFirst();
                return addItem(outputs, prototype, count);
            }
            var stack = KubeJSRecipeArguments.itemStack(context, value);
            return addItem(rows, stack, amount == null ? stack.getCount() : amount);
        }

        public RecipeBuilder addIngredientArrayInput(KubeJSIngredientArrayBuilder.IngredientArrayPrimer ingredients) {
            return edit(() -> {
                Objects.requireNonNull(ingredients, "ingredient array");
                var group = ingredients.snapshot(event.registries.access());
                ingredientArrays.add(group);
                ingredientArrayCallbacks.add(ingredients.callbacksFor(group));
                last = LastRequirement.INGREDIENT_ARRAY;
                lastItem = null;
                lastChemical = null;
                lastFluid = null;

                return this;
            }, ingredients);
        }

        public RecipeBuilder addInput(Context context, Object value) {
            return edit(() -> value instanceof FluidStack fluid ? addFluidInput(fluid) : addItemInput(context, value), value);
        }

        @HideFromJS
        public RecipeBuilder addInput(ItemStack stack) {
            return edit(() -> addItem(inputs, stack, stack.getCount()), stack);
        }

        public RecipeBuilder addRandomItemOutput(KubeJSIngredientArrayBuilder.IngredientArrayPrimer ingredients) {
            return edit(() -> {
                var group = Objects.requireNonNull(ingredients, "random output ingredients")
                        .snapshotForOutput(event.registries.access());
                IngredientArrayData.validateRandomOutput(group);
                randomItemOutputs.add(group);
                ingredientArrayCallbacks.add(ingredients.callbacksFor(group));
                last = LastRequirement.RANDOM_OUTPUT;
                lastItem = null;

                return this;
            }, ingredients);
        }

        public RecipeBuilder addCatalystInput(Context context, Object value, List<String> hints, List<RecipeModifier> rules) {
            return edit(
                    () -> addCatalystInput(KubeJSRecipeArguments.catalyst(context, value), hints, rules),
                    value,
                    hints,
                    rules);
        }

        @HideFromJS
        public RecipeBuilder addCatalystInput(ItemStack ingredient, List<String> hints, List<RecipeModifier> rules) {
            return edit(
                    () -> addCatalystInput(KubeJSIngredientArrayBuilder.newBuilder().addIngredient(ingredient), hints, rules),
                    ingredient,
                    hints,
                    rules);
        }

        @HideFromJS
        public RecipeBuilder addCatalystInput(FluidStack ingredient, List<String> hints, List<RecipeModifier> rules) {
            return edit(
                    () -> addCatalystInput(KubeJSIngredientArrayBuilder.newBuilder().addIngredient(ingredient), hints, rules),
                    ingredient,
                    hints,
                    rules);
        }

        @HideFromJS
        public RecipeBuilder addCatalystInput(ChemicalRequirement ingredient, List<String> hints, List<RecipeModifier> rules) {
            return edit(
                    () -> addCatalystInput(KubeJSIngredientArrayBuilder.newBuilder().addIngredient(ingredient), hints, rules),
                    ingredient,
                    hints,
                    rules);
        }

        @HideFromJS
        public RecipeBuilder addCatalystInput(KubeJSIngredientArrayBuilder.IngredientArrayPrimer ingredients, List<String> hints, List<RecipeModifier> rules) {
            return edit(() -> {
                addIngredientArrayInput(ingredients);
                KubeJSIngredientArrayBuilder.makeLastGroupCatalyst(ingredientArrays, hints, rules);

                return this;
            }, ingredients, hints, rules);
        }

        @HideFromJS
        public RecipeBuilder addInput(FluidStack stack) {
            return addFluidInput(stack);
        }

        public RecipeBuilder addOutput(ItemStack stack) {
            return edit(() -> addItem(outputs, stack, stack.getCount()), stack);
        }

        public RecipeBuilder addOutput(FluidStack stack) {
            return addFluidOutput(stack);
        }

        public RecipeBuilder addInputs(Context context, List<?> stacks) {
            return edit(() -> {
                for (var value : Objects.requireNonNull(stacks, "resources")) {
                    addInput(context, value);
                }
                clearNativeResourceRow();
                last = LastRequirement.NONE;
                lastItem = null;
                lastFluid = null;
                return this;
            }, stacks);
        }

        @HideFromJS
        public RecipeBuilder addInputs(List<?> stacks) {
            return edit(() -> addInputs(null, stacks), stacks);
        }

        public RecipeBuilder addOutputs(List<?> stacks) {
            return edit(() -> {
                for (Object value : Objects.requireNonNull(stacks, "resources")) {
                    if (value instanceof ItemStack item) {
                        addItem(outputs, item, item.getCount());
                    } else if (value instanceof FluidStack fluid) {
                        addFluidOutput(fluid);
                    } else {
                        throw new IllegalArgumentException("Mixed resources require Item.of(...) or Fluid.of(...) values");
                    }
                }
                clearNativeResourceRow();
                last = LastRequirement.NONE;
                lastItem = null;
                lastFluid = null;
                return this;
            }, stacks);
        }

        public RecipeBuilder consumeDurability(Number durability) {
            return edit(() -> {
                if (last != LastRequirement.ITEM || lastItem == null || !inputs.contains(lastItem)) {
                    throw new IllegalArgumentException("consumeDurability requires the last item input");
                }
                int amount = (int) KubeJSRecipeArguments.integer(durability, "tool durability", 0, Integer.MAX_VALUE);
                if (amount > 0 && !lastItem.prototype.isDamageableItem()) {
                    throw new IllegalArgumentException("consumeDurability requires a damageable item");
                }
                lastItem.consumeDurability = amount;
                return this;
            }, durability);
        }

        public RecipeBuilder addItemInputIgnoringComponents(Context context, Object value) {
            return edit(() -> addScriptItemIgnoringComponents(context, value, null), value);
        }

        public RecipeBuilder addItemInputIgnoringComponents(Context context, Object value, Object amount) {
            return edit(
                    () -> addScriptItemIgnoringComponents(context, value, KubeJSRecipeArguments.itemAmount(amount)),
                    value,
                    amount);
        }

        private RecipeBuilder addScriptItemIgnoringComponents(Context context, Object value, Long amount) {
            var ingredient = KubeJSRecipeArguments.itemIngredient(value);
            if (ingredient != null) {
                // Native ingredient alternatives already match each candidate by item identity.
                return addScriptItem(context, inputs, ingredient, amount);
            }
            var stack = KubeJSRecipeArguments.itemStack(context, value);
            return addItemIgnoringComponents(stack, amount == null ? stack.getCount() : amount);
        }

        @HideFromJS
        public RecipeBuilder addItemInputIgnoringComponents(ItemStack stack) {
            return edit(() -> addItemInputIgnoringComponents(stack, stack == null ? null : stack.getCount()), stack);
        }

        @HideFromJS
        public RecipeBuilder addItemInputIgnoringComponents(ItemStack stack, Number amount) {
            return edit(
                    () -> addItemIgnoringComponents(
                            stack,
                            KubeJSRecipeArguments.integer(amount, "item amount", 1, Long.MAX_VALUE)),
                    stack,
                    amount);
        }

        @HideFromJS
        public RecipeBuilder addItemInputIgnoringComponents(ItemStack stack, String amount) {
            return edit(
                    () -> addItemIgnoringComponents(
                            stack,
                            KubeJSRecipeArguments.integer(amount, "item amount", 1, Long.MAX_VALUE)),
                    stack,
                    amount);
        }

        private RecipeBuilder addItemIgnoringComponents(ItemStack stack, long amount) {
            requireMutable();
            addItem(inputs, stack, amount);
            lastItem.match = "item";
            return this;
        }

        public RecipeBuilder addItemOutput(Context context, Object ingredient) {
            return edit(() -> addScriptItem(context, outputs, ingredient, null), ingredient);
        }

        public RecipeBuilder addItemOutput(Context context, Object ingredient, Object amount) {
            return edit(
                    () -> addScriptItem(context, outputs, ingredient, KubeJSRecipeArguments.itemAmount(amount)),
                    ingredient,
                    amount);
        }

        public RecipeBuilder addItemInputs(Context context, List<?> values) {
            return edit(() -> {
                for (var value : values) {
                    addItemInput(context, value);
                }
                clearNativeResourceRow();
                last = LastRequirement.NONE;
                lastItem = null;
                return this;
            }, values);
        }

        @HideFromJS
        public RecipeBuilder addItemInputs(List<ItemStack> stacks) {
            return edit(() -> addItems(inputs, stacks), stacks);
        }

        public RecipeBuilder addItemOutputs(List<ItemStack> stacks) {
            return edit(() -> addItems(outputs, stacks), stacks);
        }

        private RecipeBuilder addItems(List<ItemRow> rows, List<ItemStack> stacks) {
            requireMutable();
            Objects.requireNonNull(stacks, "item requirements");
            for (var stack : stacks) {
                addItem(rows, stack, stack == null ? 0 : stack.getCount());
            }
            clearNativeResourceRow();
            last = LastRequirement.NONE;
            lastItem = null;
            return this;
        }

        private RecipeBuilder addItem(List<ItemRow> rows, ItemStack stack, long amount) {
            requireMutable();
            if (stack == null || stack.isEmpty() || amount <= 0) {
                throw new IllegalArgumentException("Machine recipe item requirement must not be empty");
            }
            var row = new ItemRow(ItemStackSnapshots.detached(stack.copyWithCount(1), event.registries.access()), amount);
            rows.add(row);
            last = LastRequirement.ITEM;
            lastItem = row;
            return this;
        }

        public RecipeBuilder addEnergyPerTickInput(Number amount) {
            return edit(() -> addEnergy(KubeJSRecipeArguments.integer(amount, "FE/t", 0, Long.MAX_VALUE)), amount);
        }

        public RecipeBuilder addEnergyPerTickInput(String amount) {
            return edit(() -> addEnergy(KubeJSRecipeArguments.integer(amount, "FE/t", 0, Long.MAX_VALUE)), amount);
        }

        private RecipeBuilder addEnergy(long amount) {
            requireMutable();
            if (!energySelector.isEmpty()) {
                throw new IllegalArgumentException("Additional energy requirements cannot change a tagged energy cohort");
            }
            energyPerTick = Math.addExact(energyPerTick, amount);
            energyRequirements = Math.incrementExact(energyRequirements);
            last = LastRequirement.ENERGY;
            lastItem = null;
            return this;
        }

        public RecipeBuilder addEnergyPerTickOutput(Number amount) {
            return edit(
                    () -> addEnergyOutput(KubeJSRecipeArguments.integer(amount, "output FE/t", 0, Long.MAX_VALUE)),
                    amount);
        }

        public RecipeBuilder addEnergyPerTickOutput(String amount) {
            return edit(
                    () -> addEnergyOutput(KubeJSRecipeArguments.integer(amount, "output FE/t", 0, Long.MAX_VALUE)),
                    amount);
        }

        private RecipeBuilder addEnergyOutput(long amount) {
            requireMutable();
            if (!energyOutputSelector.isEmpty()) {
                throw new IllegalArgumentException("Additional energy requirements cannot change a tagged energy cohort");
            }
            energyOutputPerTick = Math.addExact(energyOutputPerTick, amount);
            energyOutputRequirements = Math.incrementExact(energyOutputRequirements);
            last = LastRequirement.ENERGY_OUTPUT;
            lastItem = null;
            return this;
        }

        public RecipeBuilder addFluidInput(FluidStack fluid) {
            return edit(() -> {
                lastFluid = new FluidRow(detachedFluid(fluid));
                fluidInputs.add(lastFluid);
                last = LastRequirement.FLUID_INPUT;
                lastItem = null;
                return this;
            }, fluid);
        }

        public RecipeBuilder addFluidOutput(FluidStack fluid) {
            return edit(() -> {
                lastFluid = new FluidRow(detachedFluid(fluid));
                fluidOutputs.add(lastFluid);
                last = LastRequirement.FLUID_OUTPUT;
                lastItem = null;
                return this;
            }, fluid);
        }

        public RecipeBuilder addFluidPerTickInput(FluidStack fluid) {
            return edit(() -> addTickFluid(fluidPerTickInputs, fluid, false), fluid);
        }

        public RecipeBuilder addFluidPerTickOutput(FluidStack fluid) {
            return edit(() -> addTickFluid(fluidPerTickOutputs, fluid, true), fluid);
        }

        public RecipeBuilder addFluidPerTickInputs(List<FluidStack> fluids) {
            return edit(() -> addTickFluids(fluids, false), fluids);
        }

        public RecipeBuilder addFluidPerTickOutputs(List<FluidStack> fluids) {
            return edit(() -> addTickFluids(fluids, true), fluids);
        }

        private RecipeBuilder addTickFluid(List<FluidRow> rows, FluidStack fluid, boolean output) {
            requireMutable();
            lastFluid = new FluidRow(detachedFluid(fluid));
            lastFluid.selector = output ? "" : fluidPerTickSelector;
            rows.add(lastFluid);
            last = output ? LastRequirement.FLUID_PER_TICK_OUTPUT : LastRequirement.FLUID_PER_TICK;
            lastItem = null;
            lastChemical = null;

            return this;
        }

        private RecipeBuilder addTickFluids(List<FluidStack> fluids, boolean output) {
            requireMutable();
            Objects.requireNonNull(fluids, "fluid-per-tick requirements");
            for (var fluid : fluids) {
                if (output) {
                    addFluidPerTickOutput(fluid);
                } else {
                    addFluidPerTickInput(fluid);
                }
            }
            clearNativeResourceRow();
            last = LastRequirement.NONE;
            lastFluid = null;

            return this;
        }

        public RecipeBuilder addFluidInputs(List<FluidStack> fluids) {
            return edit(() -> addFluids(fluidInputs, fluids, false), fluids);
        }

        public RecipeBuilder addFluidOutputs(List<FluidStack> fluids) {
            return edit(() -> addFluids(fluidOutputs, fluids, true), fluids);
        }

        private RecipeBuilder addFluids(List<FluidRow> rows, List<FluidStack> fluids, boolean output) {
            requireMutable();
            Objects.requireNonNull(fluids, "fluid requirements");
            for (var fluid : fluids) {
                if (output) {
                    addFluidOutput(fluid);
                } else {
                    addFluidInput(fluid);
                }
            }
            clearNativeResourceRow();
            last = LastRequirement.NONE;
            lastItem = null;
            return this;
        }

        @Override
        public RecipeBuilder addChemicalInput(String chemical, Number amount) {
            return edit(() -> addChemical(chemicalInputs, chemical, chemicalAmount(amount)), chemical, amount);
        }

        @Override
        public RecipeBuilder addChemicalInput(String chemical, String amount) {
            return edit(() -> addChemical(chemicalInputs, chemical, chemicalAmount(amount)), chemical, amount);
        }

        @Override
        public RecipeBuilder addChemicalOutput(String chemical, Number amount) {
            return edit(() -> addChemical(chemicalOutputs, chemical, chemicalAmount(amount)), chemical, amount);
        }

        @Override
        public RecipeBuilder addChemicalOutput(String chemical, String amount) {
            return edit(() -> addChemical(chemicalOutputs, chemical, chemicalAmount(amount)), chemical, amount);
        }

        @Override
        public RecipeBuilder addChemicalPerTickInput(String chemical, Number amount) {
            return edit(() -> addChemical(chemicalPerTick, chemical, chemicalAmount(amount)), chemical, amount);
        }

        @Override
        public RecipeBuilder addChemicalPerTickInput(String chemical, String amount) {
            return edit(() -> addChemical(chemicalPerTick, chemical, chemicalAmount(amount)), chemical, amount);
        }

        @Override
        public RecipeBuilder addChemicalPerTickOutput(String chemical, Number amount) {
            return edit(() -> addChemical(chemicalPerTickOutputs, chemical, chemicalAmount(amount)), chemical, amount);
        }

        @Override
        public RecipeBuilder addChemicalPerTickOutput(String chemical, String amount) {
            return edit(() -> addChemical(chemicalPerTickOutputs, chemical, chemicalAmount(amount)), chemical, amount);
        }

        @Override
        public RecipeBuilder addChemicalInput(ChemicalRequirement chemical) {
            return edit(() -> addChemical(chemicalInputs, chemical), chemical);
        }

        @Override
        public RecipeBuilder addChemicalOutput(ChemicalRequirement chemical) {
            return edit(() -> addChemical(chemicalOutputs, chemical), chemical);
        }

        @Override
        public RecipeBuilder addChemicalPerTickInput(ChemicalRequirement chemical) {
            return edit(() -> addChemical(chemicalPerTick, chemical), chemical);
        }

        @Override
        public RecipeBuilder addChemicalPerTickOutput(ChemicalRequirement chemical) {
            return edit(() -> addChemical(chemicalPerTickOutputs, chemical), chemical);
        }

        @Override
        public RecipeBuilder addChemicalInputs(List<ChemicalRequirement> chemicals) {
            return edit(() -> addChemicals(chemicalInputs, chemicals), chemicals);
        }

        @Override
        public RecipeBuilder addChemicalOutputs(List<ChemicalRequirement> chemicals) {
            return edit(() -> addChemicals(chemicalOutputs, chemicals), chemicals);
        }

        @Override
        public RecipeBuilder addChemicalPerTickInputs(List<ChemicalRequirement> chemicals) {
            return edit(() -> addChemicals(chemicalPerTick, chemicals), chemicals);
        }

        @Override
        public RecipeBuilder addChemicalPerTickOutputs(List<ChemicalRequirement> chemicals) {
            return edit(() -> addChemicals(chemicalPerTickOutputs, chemicals), chemicals);
        }

        private RecipeBuilder addChemical(List<ChemicalRow> rows, ChemicalRequirement chemical) {
            Objects.requireNonNull(chemical, "chemical requirement");
            addChemical(rows, chemical.chemical().toString(), chemical.amount());
            lastChemical.selector = chemical.selector();
            lastChemical.chance = chemical.chance();
            lastChemical.ignoreOutputCheck = chemical.ignoreOutputCheck();

            return this;
        }

        private RecipeBuilder addChemicals(List<ChemicalRow> rows, List<ChemicalRequirement> chemicals) {
            requireMutable();
            Objects.requireNonNull(chemicals, "chemical requirements");
            for (var chemical : chemicals) {
                addChemical(rows, chemical);
            }
            clearNativeResourceRow();
            last = LastRequirement.NONE;
            lastChemical = null;

            return this;
        }

        private RecipeBuilder addChemical(List<ChemicalRow> rows, String chemical, long amount) {
            requireMutable();
            var row = new ChemicalRow(KubeJSRecipeArguments.identifier(chemical, "chemical"), amount);
            rows.add(row);
            last = LastRequirement.CHEMICAL;
            lastChemical = row;
            lastItem = null;
            return this;
        }

        private static long chemicalAmount(Number value) {
            return KubeJSRecipeArguments.integer(value, "chemical amount", 1, Long.MAX_VALUE);
        }

        private static long chemicalAmount(String value) {
            return KubeJSRecipeArguments.integer(value, "chemical amount", 1, Long.MAX_VALUE);
        }

        private FluidStack detachedFluid(FluidStack fluid) {
            if (fluid == null || fluid.isEmpty()) {
                throw new IllegalArgumentException("Machine recipe fluid requirement must not be empty");
            }
            return new FluidRequirement(fluid, 1).capture(event.registries.access()).stack();
        }

        public RecipeBuilder setParallelized(boolean enabled) {
            return edit(() -> {
                parallelized = enabled;
                return this;
            });
        }

        public RecipeBuilder addModifier(RecipeModifier modifier) {
            return edit(() -> {
                modifiers.add(Objects.requireNonNull(modifier, "modifier"));
                return this;
            }, modifier);
        }

        public RecipeBuilder addModifiers(List<RecipeModifier> rules) {
            return edit(() -> {
                Objects.requireNonNull(rules, "modifiers");
                for (var rule : rules) {
                    addModifier(rule);
                }
                return this;
            }, rules);
        }

        public RecipeBuilder setRandomSeed(Number seed) {
            return edit(() -> {
                randomSeed = KubeJSRecipeArguments.integer(seed, "random seed", 0, Long.MAX_VALUE);
                return this;
            }, seed);
        }

        public RecipeBuilder setRandomSeed(String seed) {
            return edit(() -> {
                randomSeed = KubeJSRecipeArguments.integer(seed, "random seed", 0, Long.MAX_VALUE);
                return this;
            }, seed);
        }

        public RecipeBuilder setTriggerTime(Number ticks) {
            return edit(() -> {
                int tick = (int) KubeJSRecipeArguments.integer(ticks, "trigger time", 0, duration);
                if (tick > 0 && (last == LastRequirement.ITEM && lastItem != null && lastItem.ignoreOutputCheck || (last == LastRequirement.FLUID_INPUT || last == LastRequirement.FLUID_OUTPUT) && lastFluid != null && lastFluid.ignoreOutputCheck || last == LastRequirement.CHEMICAL && lastChemical != null && lastChemical.ignoreOutputCheck)) {
                    throw new IllegalArgumentException("Triggered outputs require complete output space");
                }
                switch (last) {
                    case ITEM -> lastItem.triggerTime = tick;
                    case FLUID_INPUT, FLUID_OUTPUT -> lastFluid.triggerTime = tick;
                    case CHEMICAL -> {
                        if (chemicalPerTick.contains(lastChemical) || chemicalPerTickOutputs.contains(lastChemical)) {
                            throw new IllegalArgumentException(
                                    "Trigger time applies to startup/final resource IO; per-tick rows already execute every tick");
                        }
                        lastChemical.triggerTime = tick;
                    }
                    default -> throw new IllegalArgumentException(
                            "Trigger time requires a last item, fluid or chemical startup/final row");
                }
                return this;
            }, ticks);
        }

        public RecipeBuilder setTriggerRepeatable(boolean repeatable) {
            return edit(() -> {
                switch (last) {
                    case ITEM -> lastItem.triggerRepeatable = repeatable;
                    case FLUID_INPUT, FLUID_OUTPUT -> lastFluid.triggerRepeatable = repeatable;
                    case CHEMICAL -> {
                        if (chemicalPerTick.contains(lastChemical) || chemicalPerTickOutputs.contains(lastChemical)) {
                            throw new IllegalArgumentException("Trigger repeatability requires a startup/final resource row");
                        }
                        lastChemical.triggerRepeatable = repeatable;
                    }
                    default -> throw new IllegalArgumentException(
                            "Trigger repeatability requires a last item, fluid or chemical startup/final row");
                }
                return this;
            });
        }

        public RecipeBuilder setChance(Object chance) {
            return edit(() -> {
                double value = KubeJSNumbers.probability(chance);
                if (last == LastRequirement.ITEM && lastItem != null) {
                    lastItem.chance = value;
                } else if (last == LastRequirement.RANDOM_OUTPUT) {
                    KubeJSIngredientArrayBuilder.setLastGroupChance(randomItemOutputs, value);
                } else if (last == LastRequirement.INGREDIENT_ARRAY) {
                    KubeJSIngredientArrayBuilder.setLastGroupChance(ingredientArrays, value);
                } else if (last == LastRequirement.CHEMICAL && lastChemical != null) {
                    lastChemical.chance = value;
                } else if ((last == LastRequirement.FLUID_INPUT || last == LastRequirement.FLUID_OUTPUT || last == LastRequirement.FLUID_PER_TICK || last == LastRequirement.FLUID_PER_TICK_OUTPUT) && lastFluid != null) {
                    lastFluid.chance = value;
                } else {
                    throw new IllegalArgumentException("Chance requires the last item, chemical or fluid requirement");
                }
                return this;
            }, chance);
        }

        public RecipeBuilder setParallelizeUnaffected(boolean unaffected) {
            return edit(() -> {
                if (last == LastRequirement.ITEM && lastItem != null) {
                    lastItem.parallelUnaffected = unaffected;
                } else if (last == LastRequirement.RANDOM_OUTPUT) {
                    KubeJSIngredientArrayBuilder.setLastGroupParallelUnaffected(randomItemOutputs, unaffected);
                } else if (last == LastRequirement.INGREDIENT_ARRAY) {
                    if (ingredientArrays.getLast().resource().equals("chemical")) {
                        throw new IllegalArgumentException("Fixed parallel quantities are not supported for chemical ingredients");
                    }
                    KubeJSIngredientArrayBuilder.setLastGroupParallelUnaffected(ingredientArrays, unaffected);
                } else if ((last == LastRequirement.FLUID_INPUT || last == LastRequirement.FLUID_OUTPUT) && lastFluid != null) {
                    lastFluid.parallelUnaffected = unaffected;
                } else {
                    throw new IllegalArgumentException(
                            "Fixed parallel quantities require the last item or start/output fluid row");
                }
                return this;
            });
        }

        public RecipeBuilder setIgnoreOutputCheck(boolean ignored) {
            return edit(() -> {
                if (last == LastRequirement.ITEM && lastItem != null) {
                    if (outputs.contains(lastItem)) {
                        if (lastItem.triggerTime > 0 && ignored) {
                            throw new IllegalArgumentException("Triggered outputs require complete output space");
                        }
                        lastItem.ignoreOutputCheck = ignored;
                    }
                } else if (last == LastRequirement.FLUID_OUTPUT && lastFluid != null) {
                    if (lastFluid.triggerTime > 0 && ignored) {
                        throw new IllegalArgumentException("Triggered outputs require complete output space");
                    }
                    lastFluid.ignoreOutputCheck = ignored;
                } else if (last == LastRequirement.CHEMICAL && lastChemical != null) {
                    if (chemicalOutputs.contains(lastChemical)) {
                        if (lastChemical.triggerTime > 0 && ignored) {
                            throw new IllegalArgumentException("Triggered outputs require complete output space");
                        }
                        lastChemical.ignoreOutputCheck = ignored;
                    } else if (chemicalPerTickOutputs.contains(lastChemical) && ignored) {
                        throw new IllegalArgumentException("Per-tick outputs require complete output space");
                    }
                } else if (last == LastRequirement.ENERGY_OUTPUT || last == LastRequirement.FLUID_PER_TICK_OUTPUT || last == LastRequirement.RANDOM_OUTPUT || last == LastRequirement.NONE) {
                    if (ignored) {
                        throw new IllegalArgumentException(
                                "Ignoring output capacity requires one completion item, fluid or chemical row");
                    }
                }

                return this;
            });
        }

        public RecipeBuilder setTag(String selector) {
            return edit(() -> {
                ResourceSelector.require(selector);
                if (last == LastRequirement.NONE && trySetResourceTag(selector)) {
                    return this;
                }
                if (last == LastRequirement.ITEM && lastItem != null) {
                    lastItem.selector = selector;
                } else if (last == LastRequirement.RANDOM_OUTPUT) {
                    KubeJSIngredientArrayBuilder.setLastGroupSelector(randomItemOutputs, selector);
                } else if (last == LastRequirement.INGREDIENT_ARRAY) {
                    KubeJSIngredientArrayBuilder.setLastGroupSelector(ingredientArrays, selector);
                } else if (last == LastRequirement.ENERGY && energyRequirements == 1) {
                    setEnergyInputTag(selector);
                } else if (last == LastRequirement.ENERGY_OUTPUT && energyOutputRequirements == 1) {
                    setEnergyOutputTag(selector);
                } else if (last == LastRequirement.CHEMICAL && lastChemical != null) {
                    lastChemical.selector = selector;
                } else if (last == LastRequirement.FLUID_INPUT || last == LastRequirement.FLUID_OUTPUT || last == LastRequirement.FLUID_PER_TICK || last == LastRequirement.FLUID_PER_TICK_OUTPUT) {
                    lastFluid.selector = selector;
                } else {
                    throw new IllegalArgumentException("Tags require a last item, chemical, fluid, or unique energy requirement");
                }
                return this;
            }, selector);
        }

        public RecipeBuilder setFluidInputTag(String selector) {
            return edit(() -> {
                fluidInputSelector = phaseTag(fluidInputSelector, fluidInputTagged, selector);
                fluidInputTagged = true;
                return this;
            }, selector);
        }

        public RecipeBuilder setFluidOutputTag(String selector) {
            return edit(() -> {
                fluidOutputSelector = phaseTag(fluidOutputSelector, fluidOutputTagged, selector);
                fluidOutputTagged = true;
                return this;
            }, selector);
        }

        public RecipeBuilder setFluidPerTickTag(String selector) {
            return edit(() -> {
                fluidPerTickSelector = phaseTag(fluidPerTickSelector, fluidPerTickTagged, selector);
                fluidPerTickTagged = true;
                fluidPerTickInputs.forEach(row -> row.selector = selector);
                return this;
            }, selector);
        }

        public RecipeBuilder setEnergyInputTag(String selector) {
            return edit(() -> {
                energySelector = phaseTag(energySelector, energyTagged, selector);
                energyTagged = true;
                return this;
            }, selector);
        }

        public RecipeBuilder setEnergyOutputTag(String selector) {
            return edit(() -> {
                energyOutputSelector = phaseTag(energyOutputSelector, energyOutputTagged, selector);
                energyOutputTagged = true;
                return this;
            }, selector);
        }

        private static String phaseTag(String previous, boolean assigned, String selector) {
            ResourceSelector.require(selector);
            if (assigned && !previous.equals(selector)) {
                throw new IllegalArgumentException("All requirements in one fluid/energy phase must share a selector");
            }
            return selector;
        }

        public RecipeBuilder setFailureAction(String action) {
            return edit(() -> {
                failureAction = RecipeFailureAction.parse(action);
                return this;
            }, action);
        }

        public RecipeBuilder setThreadName(String name) {
            return edit(() -> {
                threadName = new RecipeExecutionOptions(name, maxThreads).threadName();
                return this;
            }, name);
        }

        public RecipeBuilder setMaxThreads(Number maximum) {
            return edit(() -> {
                maxThreads = (int) KubeJSRecipeArguments.integer(maximum, "maximum recipe threads", 0, Integer.MAX_VALUE);
                return this;
            }, maximum);
        }

        public RecipeBuilder addRecipeTooltip(String... lines) {
            return edit(() -> addRecipeTooltips(List.of(lines)), (Object) lines);
        }

        public RecipeBuilder addRecipeTooltips(List<String> lines) {
            return edit(() -> {
                var next = new ArrayList<>(tooltips);
                next.addAll(lines);
                new RecipeScriptOptions(next, List.of());
                tooltips.clear();
                tooltips.addAll(next);
                return this;
            }, lines);
        }

        private ItemRow requireLastItem() {
            requireMutable();
            if (last != LastRequirement.ITEM || lastItem == null) {
                throw new IllegalArgumentException("An item callback or preview requires the last item requirement");
            }
            return lastItem;
        }

        public RecipeBuilder setPreViewNBT(CompoundTag nbt) {
            return edit(() -> {
                var row = requireLastItem();
                row.preview = row.prototype.copy();
                row.preview.set(DataComponents.CUSTOM_DATA, CustomData.of(Objects.requireNonNull(nbt, "preview NBT").copy()));
                row.preview = ItemStackSnapshots.detached(row.preview, event.registries.access());
                return this;
            }, nbt);
        }

        public RecipeBuilder setPreviewStack(ItemStack stack) {
            return edit(() -> {
                var row = requireLastItem();
                if (stack == null || stack.isEmpty()) {
                    throw new IllegalArgumentException("Recipe preview must not be empty");
                }
                row.preview = ItemStackSnapshots.detached(stack.copyWithCount(1), event.registries.access());
                return this;
            }, stack);
        }

        public RecipeBuilder setNBTChecker(String handler) {
            return edit(() -> {
                var row = requireInputItem();
                row.checker = KubeJSRecipeArguments.identifier(handler, "item checker");
                row.inlineChecker = null;
                return this;
            }, handler);
        }

        public RecipeBuilder setNBTChecker(RecipeItemCallbacks.Checker checker) {
            return edit(() -> {
                var row = requireInputItem();
                row.checker = KubeJSCallbackIds.identity(id, "input/" + inputs.indexOf(row) + "/checker");
                row.inlineChecker = Objects.requireNonNull(checker, "item checker");
                return this;
            }, checker);
        }

        private ItemRow requireInputItem() {
            var row = requireLastItem();
            if (!inputs.contains(row)) {
                throw new IllegalArgumentException("Item checks require an input row");
            }
            return row;
        }

        private ResourceLocation modifierIdentity(ItemRow row) {
            boolean input = inputs.contains(row);
            return KubeJSCallbackIds.identity(
                    id,
                    (input ? "input/" : "output/") + (input ? inputs.indexOf(row) : outputs
                            .indexOf(row)) + "/modifier/" + row.itemModifiers.size());
        }

        public RecipeBuilder addItemModifier(String handler) {
            return edit(() -> {
                var row = requireLastItem();
                modifierIdentity(row);
                var callback = KubeJSRecipeArguments.identifier(handler, "item modifier");
                if (row.itemModifiers.contains(callback)) {
                    throw new IllegalArgumentException("Duplicate item modifier in one row");
                }
                row.itemModifiers.add(callback);
                return this;
            }, handler);
        }

        public RecipeBuilder addItemModifier(RecipeItemCallbacks.Modifier modifier) {
            return edit(() -> {
                var row = requireLastItem();
                var callback = modifierIdentity(row);
                row.itemModifiers.add(callback);
                row.inlineModifiers.put(callback, Objects.requireNonNull(modifier, "item modifier"));
                return this;
            }, modifier);
        }

        public RecipeBuilder addInputItemModifier(RecipeItemCallbacks.InputModifier modifier) {
            return edit(() -> {
                var row = requireInputItem();
                var callback = modifierIdentity(row);
                row.itemModifiers.add(callback);
                row.inlineInputModifiers.put(callback, Objects.requireNonNull(modifier, "input item modifier"));
                return this;
            }, modifier);
        }

        public RecipeBuilder addInputItemModifier(String handler) {
            return edit(() -> {
                requireInputItem();
                return addItemModifier(handler);
            }, handler);
        }

        public RecipeBuilder addStartHandler(RecipeLifecycleEvents.Listener handler) {
            return edit(() -> addLifecycleHandler(RecipeLifecycleEvents.Type.STARTED, false, handler), handler);
        }

        public RecipeBuilder addPreCheckHandler(RecipePreparationEvents.Handler handler) {
            return edit(() -> addPreparationHandler(RecipePreparationEvents.Type.PRE_CHECK, false, handler), handler);
        }

        public RecipeBuilder addPostCheckHandler(RecipePreparationEvents.Handler handler) {
            return edit(() -> addPreparationHandler(RecipePreparationEvents.Type.POST_CHECK, false, handler), handler);
        }

        /** Original deprecated entry receives both check phases. */
        @Deprecated
        public RecipeBuilder addCheckHandler(RecipePreparationEvents.Handler handler) {
            return edit(() -> {
                addPreCheckHandler(handler);
                return addPostCheckHandler(handler);
            }, handler);
        }

        public RecipeBuilder addPreTickHandler(RecipePreparationEvents.Handler handler) {
            return edit(() -> addPreparationHandler(RecipePreparationEvents.Type.PRE_TICK, false, handler), handler);
        }

        public RecipeBuilder addFactoryPreTickHandler(RecipePreparationEvents.Handler handler) {
            return edit(() -> addPreparationHandler(RecipePreparationEvents.Type.PRE_TICK, true, handler), handler);
        }

        private RecipeBuilder addPreparationHandler(RecipePreparationEvents.Type type, boolean factoryOnly, RecipePreparationEvents.Handler handler) {
            requireMutable();
            preparationHandlers.add(
                    new RecipePreparationHandlers.Handler(
                            KubeJSCallbackIds.identity(id, "preparation/" + preparationHandlers.size()),
                            machine,
                            id,
                            type,
                            factoryOnly,
                            Objects.requireNonNull(handler, "recipe preparation handler")));
            return this;
        }

        public RecipeBuilder addPostTickHandler(RecipeLifecycleEvents.Listener handler) {
            return edit(() -> addLifecycleHandler(RecipeLifecycleEvents.Type.TICK, false, handler), handler);
        }

        public RecipeBuilder addFinishHandler(RecipeLifecycleEvents.Listener handler) {
            return edit(() -> addLifecycleHandler(RecipeLifecycleEvents.Type.FINISHED, false, handler), handler);
        }

        public RecipeBuilder addFactoryStartHandler(RecipeLifecycleEvents.Listener handler) {
            return edit(() -> addLifecycleHandler(RecipeLifecycleEvents.Type.STARTED, true, handler), handler);
        }

        public RecipeBuilder addFactoryFinishHandler(RecipeLifecycleEvents.Listener handler) {
            return edit(() -> addLifecycleHandler(RecipeLifecycleEvents.Type.FINISHED, true, handler), handler);
        }

        public RecipeBuilder addFailureHandler(RecipeLifecycleEvents.Listener handler) {
            return edit(() -> addLifecycleHandler(RecipeLifecycleEvents.Type.RESOURCE_FAILURE, false, handler), handler);
        }

        public RecipeBuilder addFactoryFailureHandler(RecipeLifecycleEvents.Listener handler) {
            return edit(() -> addLifecycleHandler(RecipeLifecycleEvents.Type.RESOURCE_FAILURE, true, handler), handler);
        }

        public RecipeBuilder addFactoryPostTickHandler(RecipeLifecycleEvents.Listener handler) {
            return edit(() -> addLifecycleHandler(RecipeLifecycleEvents.Type.TICK, true, handler), handler);
        }

        private RecipeBuilder addLifecycleHandler(RecipeLifecycleEvents.Type type, boolean factoryOnly, RecipeLifecycleEvents.Listener handler) {
            requireMutable();
            lifecycleHandlers.add(
                    new RecipeDeclaredObservers.Handler(
                            KubeJSCallbackIds.identity(id, "lifecycle/" + lifecycleHandlers.size()),
                            machine,
                            id,
                            type,
                            factoryOnly,
                            Objects.requireNonNull(handler, "recipe listener")));
            return this;
        }

        public RecipeBuilder setMinMaxAmount(Number minimum, Number maximum) {
            return edit(
                    () -> setItemRange(
                            KubeJSRecipeArguments.integer(minimum, "minimum item amount", 0, Long.MAX_VALUE),
                            KubeJSRecipeArguments.integer(maximum, "maximum item amount", 1, Long.MAX_VALUE)),
                    minimum,
                    maximum);
        }

        public RecipeBuilder setInputAllocation(String allocation) {
            return edit(() -> {
                var mode = ItemAllocationMode.parse(allocation);
                if (last == LastRequirement.INGREDIENT_ARRAY) {
                    KubeJSIngredientArrayBuilder.setLastGroupAllocation(ingredientArrays, mode, IllegalArgumentException::new);
                } else if (last == LastRequirement.ITEM && lastItem != null && inputs.contains(lastItem) && lastItem.triggerTime == 0) {
                    lastItem.allocation = mode;
                } else {
                    throw new IllegalArgumentException("Allocation policy requires an ordinary item input");
                }
                return this;
            }, allocation);
        }

        public RecipeBuilder setMinMaxAmount(String minimum, String maximum) {
            return edit(
                    () -> setItemRange(
                            KubeJSRecipeArguments.integer(minimum, "minimum item amount", 0, Long.MAX_VALUE),
                            KubeJSRecipeArguments.integer(maximum, "maximum item amount", 1, Long.MAX_VALUE)),
                    minimum,
                    maximum);
        }

        private RecipeBuilder setItemRange(long min, long max) {
            requireMutable();
            if (min > max) {
                throw new IllegalArgumentException("Minimum item amount exceeds maximum");
            }
            if (last == LastRequirement.INGREDIENT_ARRAY) {
                var group = ingredientArrays.getLast();
                if (!group.resource().equals("item")) {
                    throw new IllegalArgumentException("Quantity ranges require an item ingredient group");
                }
                var choices = group.alternatives().stream()
                        .map(
                                choice -> new IngredientArrayData.Choice(
                                        choice.resource(),
                                        choice.prototype(),
                                        choice.chemical(),
                                        max,
                                        choice.chance(),
                                        choice.checker(),
                                        choice.modifiers(),
                                        min,
                                        max,
                                        choice.match(),
                                        choice.ingredient(),
                                        choice.allocation()))
                        .toList();
                ingredientArrays.set(
                        ingredientArrays.size() - 1,
                        new IngredientArrayData.Group(
                                choices,
                                group.chance(),
                                group.parallelUnaffected(),
                                group.selector(),
                                group.optional(),
                                group.tooltips(),
                                group.recipeModifiers()));
                return this;
            }
            if (last != LastRequirement.ITEM || lastItem == null) {
                throw new IllegalArgumentException("setMinMaxAmount requires an item row");
            }
            lastItem.amount = max;
            lastItem.minAmount = min;
            lastItem.maxAmount = max;

            return this;
        }

        public RecipeBuilder setLoadJEI(boolean load) {
            return edit(() -> {
                loadJei = load;

                return this;
            });
        }

        private RecipeScriptOptions scriptOptions() {
            var callbacks = new ArrayList<RecipeScriptOptions.ItemCallbacks>();
            collectCallbacks(callbacks, inputs, RecipeModifier.Io.INPUT);
            collectCallbacks(callbacks, outputs, RecipeModifier.Io.OUTPUT);
            return new RecipeScriptOptions(tooltips, callbacks, loadJei);
        }

        private void collectCallbacks(List<RecipeScriptOptions.ItemCallbacks> callbacks, List<ItemRow> rows, RecipeModifier.Io io) {
            int visibleIndex = 0;
            for (int index = 0; index < rows.size(); index++) {
                var row = rows.get(index);
                if (row.triggerTime > 0) {
                    if (row.checker != null || !row.itemModifiers.isEmpty()) {
                        throw new IllegalArgumentException("Triggered item rows cannot attach item callbacks");
                    }
                    continue;
                }
                if (row.checker != null || !row.itemModifiers.isEmpty()) {
                    callbacks.add(
                            new RecipeScriptOptions.ItemCallbacks(
                                    io,
                                    visibleIndex,
                                    Optional.ofNullable(row.checker),
                                    row.itemModifiers));
                }
                visibleIndex++;
            }
        }

        private RecipeScriptCallbacks.Bindings callbacks() {
            var checkers = new LinkedHashMap<ResourceLocation, RecipeItemCallbacks.Checker>();
            var modifiers = new LinkedHashMap<ResourceLocation, RecipeItemCallbacks.Modifier>();
            var inputModifiers = new LinkedHashMap<ResourceLocation, RecipeItemCallbacks.InputModifier>();
            for (var group : ingredientArrayCallbacks) {
                checkers.putAll(group.checkers());
                modifiers.putAll(group.modifiers());
            }
            for (var rows : List.of(inputs, outputs)) {
                for (var row : rows) {
                    if (row.inlineChecker != null) {
                        checkers.put(row.checker, row.inlineChecker);
                    }
                    modifiers.putAll(row.inlineModifiers);
                    inputModifiers.putAll(row.inlineInputModifiers);
                }
            }
            return new RecipeScriptCallbacks.Bindings(
                    checkers,
                    modifiers,
                    inputModifiers,
                    lifecycleHandlers,
                    preparationHandlers);
        }

        public void build(Context context) {
            requireMutable();
            requireServerScript(context);
            built = true;
            if (rejected()) {
                return;
            }
            var registries = event.registries.access();
            MachineRecipeDeclaration source;
            RecipeScriptCallbacks.Bindings bindings;
            try {
                source = MachineRecipeCompiler.capture(declaration(), registries);
                MachineRecipeCompiler.compile(source);
                bindings = callbacks();
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                rejectDeclaration("build", invalid.getMessage());
                return;
            }
            var registration = ((MachineItemRecipeKubeJSSources.RecipeEvent) event).MMCECE$registration();
            registration.submit(id, source, bindings);
        }

        private MachineRecipeDeclaration declaration() {
            var tools = new ArrayList<ItemPaymentData.Tool>();
            int visibleToolRow = 0;
            for (int row = 0; row < inputs.size(); row++) {
                if (inputs.get(row).triggerTime > 0) {
                    if (inputs.get(row).consumeDurability > 0) {
                        throw new IllegalArgumentException("Triggered inputs cannot combine durability payment");
                    }
                    continue;
                }
                if (inputs.get(row).consumeDurability > 0) {
                    tools.add(new ItemPaymentData.Tool(visibleToolRow, inputs.get(row).consumeDurability));
                }
                visibleToolRow++;
            }
            var items = new ItemRecipeData(itemRows(inputs), itemRows(outputs), new ItemPaymentData(tools));
            var fluids = new FluidRecipeData(
                    ordinaryFluids(fluidInputs),
                    ordinaryFluids(fluidOutputs),
                    fluidPerTickInputs.stream().map(FluidRow::requirement).toList(),
                    fluidPerTickOutputs.stream().map(FluidRow::requirement).toList());
            var chemicals = new ChemicalRecipeData(
                    chemicalInputs.stream().filter(row -> row.triggerTime == 0).map(ChemicalRow::requirement).toList(),
                    chemicalOutputs.stream().filter(row -> row.triggerTime == 0).map(ChemicalRow::requirement).toList(),
                    chemicalPerTick.stream().map(ChemicalRow::requirement).toList(),
                    chemicalPerTickOutputs.stream().map(ChemicalRow::requirement).toList());
            return new MachineRecipeDeclaration(
                    machine,
                    priority,
                    duration,
                    resources(
                            new RecipeResources.Entry<>(RecipeResourceDefinitions.ITEM, items),
                            new RecipeResources.Entry<>(RecipeResourceDefinitions.FLUID, fluids),
                            new RecipeResources.Entry<>(
                                    RecipeResourceDefinitions.ENERGY,
                                    new EnergyRecipeData(energyPerTick, energyOutputPerTick)),
                            new RecipeResources.Entry<>(RecipeResourceDefinitions.CHEMICAL, chemicals)),
                    Optional.ofNullable(failureAction),
                    Optional.ofNullable(parallelized),
                    randomSeed,
                    new RecipeSelectors(
                            fluidInputSelector,
                            fluidOutputSelector,
                            energySelector,
                            fluidPerTickSelector,
                            energyOutputSelector),
                    new RecipeExecutionOptions(threadName, maxThreads),
                    scriptOptions(),
                    new IngredientArrayData(ingredientArrays, randomItemOutputs),
                    triggeredRows(),
                    modifiers,
                    false);
        }

        private static List<ItemAmount> itemRows(List<ItemRow> rows) {
            return rows.stream().filter(row -> row.triggerTime == 0)
                    .map(
                            row -> new ItemAmount(
                                    row.prototype,
                                    row.amount,
                                    row.chance,
                                    row.selector,
                                    row.match,
                                    Objects.requireNonNullElse(row.preview, ItemStack.EMPTY),
                                    row.parallelUnaffected,
                                    row.minAmount,
                                    row.maxAmount,
                                    row.ignoreOutputCheck).withAllocation(row.allocation))
                    .toList();
        }

        private static List<FluidRequirement> ordinaryFluids(List<FluidRow> rows) {
            return rows.stream().filter(row -> row.triggerTime == 0).map(FluidRow::requirement).toList();
        }

        private TriggeredResourceData triggeredRows() {
            var rows = new ArrayList<TriggeredResourceData.Row>();
            for (var source : List.of(inputs, outputs)) {
                for (var row : source) {
                    if (row.triggerTime > 0) {
                        if (row.preview != null) {
                            throw new IllegalArgumentException("Triggered item rows cannot use an item preview");
                        }
                        if (row.minAmount != 0 || row.maxAmount != 0 || row.consumeDurability != 0) {
                            throw new IllegalArgumentException(
                                    "Triggered item rows cannot combine random quantities or durability payment");
                        }
                        rows.add(
                                new TriggeredResourceData.Row(
                                        "item",
                                        source == inputs ? RecipeModifier.Io.INPUT : RecipeModifier.Io.OUTPUT,
                                        row.triggerTime,
                                        row.triggerRepeatable,
                                        row.amount,
                                        row.chance,
                                        row.selector,
                                        Optional.of(row.prototype),
                                        Optional.empty(),
                                        Optional.empty(),
                                        row.parallelUnaffected,
                                        row.match));
                    }
                }
            }
            for (var source : List.of(fluidInputs, fluidOutputs)) {
                for (var row : source) {
                    if (row.triggerTime > 0) {
                        rows.add(
                                new TriggeredResourceData.Row(
                                        "fluid",
                                        source == fluidInputs ? RecipeModifier.Io.INPUT : RecipeModifier.Io.OUTPUT,
                                        row.triggerTime,
                                        row.triggerRepeatable,
                                        row.stack.getAmount(),
                                        row.chance,
                                        Objects.requireNonNullElse(
                                                row.selector,
                                                source == fluidInputs ? fluidInputSelector : fluidOutputSelector),
                                        Optional.empty(),
                                        Optional.of(row.stack.copyWithAmount(1)),
                                        Optional.empty(),
                                        row.parallelUnaffected,
                                        "exact"));
                    }
                }
            }
            for (var source : List.of(chemicalInputs, chemicalOutputs)) {
                for (var row : source) {
                    if (row.triggerTime > 0) {
                        rows.add(
                                new TriggeredResourceData.Row(
                                        "chemical",
                                        source == chemicalInputs ? RecipeModifier.Io.INPUT : RecipeModifier.Io.OUTPUT,
                                        row.triggerTime,
                                        row.triggerRepeatable,
                                        row.amount,
                                        row.chance,
                                        row.selector,
                                        Optional.empty(),
                                        Optional.empty(),
                                        Optional.of(row.chemical),
                                        false,
                                        "exact"));
                    }
                }
            }
            return new TriggeredResourceData(rows);
        }
    }
}
