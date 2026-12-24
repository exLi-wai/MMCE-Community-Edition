package com.lw.modularmachine.api.recipe.adapter;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemPaymentData;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceBuilderDeclarations;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Closed, immutable additions to each original declaration produced by an
 * adapter.
 */
public record RecipeAdapterCustomization(
                                         List<RecipeModifier> modifiers,
                                         List<FluidRequirement> fluidInputs,
                                         List<FluidRequirement> fluidOutputs,
                                         Optional<FluidRequirement> fluidPerTick,
                                         List<ChemicalRequirement> chemicalInputs,
                                         List<ChemicalRequirement> chemicalOutputs,
                                         List<ChemicalRequirement> chemicalPerTick,
                                         List<ItemAmount> itemOutputs,
                                         Map<Phase, String> selectors,
                                         Optional<Boolean> parallelized,
                                         Optional<RecipeFailureAction> failureAction,
                                         long energyOutputPerTick,
                                         Optional<String> threadName,
                                         Optional<Integer> maxThreads,
                                         List<String> tooltips,
                                         List<CallbackBinding> itemCallbacks,
                                         List<ItemParallelism> itemParallelism,
                                         List<ChemicalRequirement> chemicalPerTickOutputs,
                                         List<FluidRequirement> fluidPerTickInputs,
                                         List<FluidRequirement> fluidPerTickOutputs,
                                         ResourceAdditions resourceAdditions,
                                         List<PreparationBinding> preparationHandlers) {

    public static final RecipeAdapterCustomization NONE = new RecipeAdapterCustomization(
            List.of(),
            List.of(),
            List.of(),
            Optional.empty(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            Map.of(),
            Optional.empty(),
            Optional.empty(),
            0,
            Optional.empty(),
            Optional.empty(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of());

    public RecipeAdapterCustomization(List<RecipeModifier> modifiers, List<FluidRequirement> fluidInputs, List<FluidRequirement> fluidOutputs, Optional<FluidRequirement> fluidPerTick, List<ChemicalRequirement> chemicalInputs, List<ChemicalRequirement> chemicalOutputs, List<ChemicalRequirement> chemicalPerTick, List<ItemAmount> itemOutputs, Map<Phase, String> selectors, Optional<Boolean> parallelized, Optional<RecipeFailureAction> failureAction, long energyOutputPerTick, Optional<String> threadName, Optional<Integer> maxThreads, List<String> tooltips, List<CallbackBinding> itemCallbacks, List<ItemParallelism> itemParallelism, List<ChemicalRequirement> chemicalPerTickOutputs, List<FluidRequirement> fluidPerTickInputs, List<FluidRequirement> fluidPerTickOutputs) {
        this(modifiers, fluidInputs, fluidOutputs, fluidPerTick, chemicalInputs, chemicalOutputs, chemicalPerTick,
                itemOutputs, selectors, parallelized, failureAction, energyOutputPerTick, threadName, maxThreads, tooltips,
                itemCallbacks, itemParallelism, chemicalPerTickOutputs, fluidPerTickInputs, fluidPerTickOutputs,
                ResourceAdditions.NONE);
    }

    public RecipeAdapterCustomization(List<RecipeModifier> modifiers, List<FluidRequirement> fluidInputs, List<FluidRequirement> fluidOutputs, Optional<FluidRequirement> fluidPerTick, List<ChemicalRequirement> chemicalInputs, List<ChemicalRequirement> chemicalOutputs, List<ChemicalRequirement> chemicalPerTick, List<ItemAmount> itemOutputs, Map<Phase, String> selectors, Optional<Boolean> parallelized, Optional<RecipeFailureAction> failureAction, long energyOutputPerTick, Optional<String> threadName, Optional<Integer> maxThreads, List<String> tooltips, List<CallbackBinding> itemCallbacks, List<ItemParallelism> itemParallelism, List<ChemicalRequirement> chemicalPerTickOutputs, List<FluidRequirement> fluidPerTickInputs, List<FluidRequirement> fluidPerTickOutputs, ResourceAdditions resourceAdditions) {
        this(modifiers, fluidInputs, fluidOutputs, fluidPerTick, chemicalInputs, chemicalOutputs, chemicalPerTick,
                itemOutputs, selectors, parallelized, failureAction, energyOutputPerTick, threadName, maxThreads, tooltips,
                itemCallbacks, itemParallelism, chemicalPerTickOutputs, fluidPerTickInputs, fluidPerTickOutputs,
                resourceAdditions, List.of());
    }

    public RecipeAdapterCustomization(List<RecipeModifier> modifiers, List<FluidRequirement> fluidInputs, List<FluidRequirement> fluidOutputs, Optional<FluidRequirement> fluidPerTick, List<ChemicalRequirement> chemicalInputs, List<ChemicalRequirement> chemicalOutputs, List<ChemicalRequirement> chemicalPerTick, List<ItemAmount> itemOutputs, Map<Phase, String> selectors, Optional<Boolean> parallelized, Optional<RecipeFailureAction> failureAction, long energyOutputPerTick, Optional<String> threadName, Optional<Integer> maxThreads, List<String> tooltips, List<CallbackBinding> itemCallbacks, List<ItemParallelism> itemParallelism) {
        this(modifiers, fluidInputs, fluidOutputs, fluidPerTick, chemicalInputs, chemicalOutputs, chemicalPerTick,
                itemOutputs, selectors, parallelized, failureAction, energyOutputPerTick, threadName, maxThreads, tooltips,
                itemCallbacks, itemParallelism, List.of(), List.of(), List.of());
    }

    public RecipeAdapterCustomization(List<RecipeModifier> modifiers, List<FluidRequirement> fluidInputs, List<FluidRequirement> fluidOutputs, Optional<FluidRequirement> fluidPerTick, List<ChemicalRequirement> chemicalInputs, List<ChemicalRequirement> chemicalOutputs, List<ChemicalRequirement> chemicalPerTick, List<ItemAmount> itemOutputs, Map<Phase, String> selectors, Optional<Boolean> parallelized, Optional<RecipeFailureAction> failureAction) {
        this(modifiers, fluidInputs, fluidOutputs, fluidPerTick, chemicalInputs, chemicalOutputs, chemicalPerTick,
                itemOutputs, selectors, parallelized, failureAction, 0, Optional.empty(), Optional.empty(), List.of(),
                List.of(), List.of());
    }

    public RecipeAdapterCustomization {
        modifiers = List.copyOf(modifiers);
        fluidInputs = List.copyOf(fluidInputs);
        fluidOutputs = List.copyOf(fluidOutputs);
        Objects.requireNonNull(fluidPerTick, "fluidPerTick");
        chemicalInputs = List.copyOf(chemicalInputs);
        chemicalOutputs = List.copyOf(chemicalOutputs);
        chemicalPerTick = List.copyOf(chemicalPerTick);
        chemicalPerTickOutputs = List.copyOf(chemicalPerTickOutputs);
        fluidPerTickInputs = tickFluids(fluidPerTickInputs);
        fluidPerTickOutputs = tickFluids(fluidPerTickOutputs);
        itemOutputs = List.copyOf(itemOutputs);
        Objects.requireNonNull(resourceAdditions, "resourceAdditions");
        selectors = Map.copyOf(selectors);
        selectors.values().forEach(ResourceSelector::require);
        Objects.requireNonNull(parallelized, "parallelized");
        Objects.requireNonNull(failureAction, "failureAction");
        Objects.requireNonNull(threadName, "threadName");
        Objects.requireNonNull(maxThreads, "maxThreads");
        new RecipeExecutionOptions(threadName.orElse(""), maxThreads.orElse(0));
        tooltips = new RecipeScriptOptions(tooltips, List.of()).tooltips();
        itemCallbacks = List.copyOf(itemCallbacks);
        itemParallelism = List.copyOf(itemParallelism);
        preparationHandlers = List.copyOf(preparationHandlers);
        if (preparationHandlers.stream().map(PreparationBinding::id).distinct().count() != preparationHandlers.size()) {
            throw new IllegalArgumentException("Duplicate adapter preparation callback identity");
        }

        if (energyOutputPerTick < 0) {
            throw new IllegalArgumentException("Adapter energy output cannot be negative");
        }
    }

    /**
     * Charge the captured component payload, independently of declaration and
     * matcher cardinality.
     */
    public void validateCaptureSize(HolderLookup.Provider registries) {
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        for (var rows : List
                .of(fluidInputs, fluidOutputs, fluidPerTickInputs, fluidPerTickOutputs, fluidPerTick.stream().toList())) {
            for (var row : rows) {
                requireSize(encodedSize(FluidRequirement.CODEC, ops, row));
            }
        }
        for (var row : itemOutputs) {
            requireSize(encodedSize(ItemStack.SINGLE_ITEM_CODEC, ops, row.ingredientStack()));
            if (!row.previewStack().isEmpty()) {
                requireSize(encodedSize(ItemStack.SINGLE_ITEM_CODEC, ops, row.previewStack()));
            }
        }
        var extra = resourceAdditions;
        var components = new ComponentBudget();
        for (var row : extra.inputs()) {
            components.include(ItemAmount.CODEC.encodeStart(ops, row).getOrThrow(IllegalArgumentException::new));
        }
        for (var groups : List.of(extra.groups().inputs(), extra.groups().randomOutputs())) {
            for (var group : groups) {
                for (var choice : group.alternatives()) {
                    components.include(
                            IngredientArrayData.Choice.CODEC.encodeStart(ops, choice).getOrThrow(IllegalArgumentException::new));
                }
            }
        }
        for (var trigger : extra.triggers()) {
            components.include(
                    TriggeredResourceData.Row.CODEC.encodeStart(ops, trigger.row()).getOrThrow(IllegalArgumentException::new));
        }
        for (var nativeResource : extra.nativeResources().values()) {
            components.include(RecipeResourceBuilderDeclarations.encode(nativeResource.entry(), registries));
        }
    }

    private static final class ComponentBudget {

        private long length;

        void include(Tag value) {
            if (value instanceof CompoundTag object) {
                for (var key : object.getAllKeys()) {
                    if (key.equals("components")) {
                        length = Math.addExact(length, object.get(key).toString().length());
                        requireSize(length);
                    } else {
                        include(object.get(key));
                    }
                }
            } else if (value instanceof ListTag list) {
                list.forEach(this::include);
            }
        }
    }

    private static <T> int encodedSize(Codec<T> codec, DynamicOps<Tag> ops, T value) {
        return codec.encodeStart(ops, value).getOrThrow(IllegalArgumentException::new).toString().length();
    }

    private static void requireSize(long size) {
        if (size > 65_536) {
            throw new IllegalArgumentException("Adapter resource component data is too large");
        }
    }

    public enum Phase {

        FLUID_INPUT("fluid_input"),
        FLUID_OUTPUT("fluid_output"),
        FLUID_PER_TICK("fluid_per_tick"),
        ENERGY_INPUT("energy_input"),
        ENERGY_OUTPUT("energy_output");

        private final String field;

        Phase(String field) {
            this.field = field;
        }

        public String field() {
            return field;
        }
    }

    public record ResourceAdditions(
                                    List<ItemAmount> inputs,
                                    IngredientArrayData groups,
                                    ItemPaymentData payments,
                                    List<Trigger> triggers,
                                    Optional<Boolean> loadJei,
                                    Map<ResourceLocation, NativeResource> nativeResources) {

        public static final ResourceAdditions NONE = new ResourceAdditions(
                List.of(),
                IngredientArrayData.NONE,
                ItemPaymentData.NONE,
                List.of(),
                Optional.empty(),
                Map.of());

        public ResourceAdditions {
            inputs = List.copyOf(inputs);
            triggers = List.copyOf(triggers);
            Objects.requireNonNull(groups);
            Objects.requireNonNull(payments);
            Objects.requireNonNull(loadJei);
            nativeResources = Map.copyOf(nativeResources);

            nativeResources.forEach((id, value) -> {
                if (!id.equals(value.entry().type().id())) {
                    throw new IllegalArgumentException("Adapter resource identity differs: " + id);
                }
            });
        }
    }

    /** Appended fluid triggers may inherit their target recipe's phase selector. */
    public record Trigger(TriggeredResourceData.Row row, boolean inheritsSelector) {

        public Trigger {
            Objects.requireNonNull(row);
            if (inheritsSelector && !row.resource().equals("fluid")) {
                throw new IllegalArgumentException("Only triggered fluid rows inherit the phase selector");
            }
        }
    }

    public record NativeResource(RecipeResources.Entry<?> entry, boolean replace) {

        public NativeResource {
            Objects.requireNonNull(entry);
            requireResource(entry);
        }

        private static <D> void requireResource(RecipeResources.Entry<D> entry) {
            RecipeResourceBuilderDeclarations.capture(entry.type(), entry.data());
        }
    }

    /**
     * Output bindings may address this customization's appended rows before the
     * source row count is known.
     */
    public record CallbackBinding(RecipeScriptOptions.ItemCallbacks callback, boolean addedOutput) {

        public CallbackBinding {
            Objects.requireNonNull(callback, "callback");
            if (addedOutput && callback.io() != RecipeModifier.Io.OUTPUT) {
                throw new IllegalArgumentException("Relative adapter item callbacks require output rows");
            }
        }
    }

    /**
     * Explicitly edits the parallel flag of a source item row without changing its
     * actual resource.
     */
    public record ItemParallelism(RecipeModifier.Io io, int row, boolean unaffected) {

        public ItemParallelism {
            Objects.requireNonNull(io, "io");
            if (row < 0) {
                throw new IllegalArgumentException("Invalid adapter source item parallel row");
            }
        }
    }

    /** Pure identity; the function is installed only with the validated catalog. */
    public record PreparationBinding(ResourceLocation id, RecipePreparationEvents.Type type, boolean factoryOnly) {

        public PreparationBinding {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(type, "type");
            if (!id.getNamespace().equals("kubejs") || id.toString().length() > 256) {
                throw new IllegalArgumentException("Adapter preparation callbacks require bounded kubejs IDs");
            }
        }
    }

    private static List<FluidRequirement> tickFluids(List<FluidRequirement> values) {
        var checked = List.copyOf(values);
        for (var value : checked) {
            if (value.parallelUnaffected()) {
                throw new IllegalArgumentException("Per-tick fluid quantities always scale with instances");
            }
        }
        return checked;
    }
}
