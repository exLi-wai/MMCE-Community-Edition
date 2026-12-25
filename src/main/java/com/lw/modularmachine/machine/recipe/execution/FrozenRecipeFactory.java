package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.StorageComponent;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeTriggeredResources.Timing;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.data.ItemRecipeData;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Builds a frozen paid recipe declaration once, before the resource/run commit.
 */
final class FrozenRecipeFactory {

    private FrozenRecipeFactory() {}

    static FrozenRecipeRun freeze(ResourceLocation recipeId, MachineRecipe recipe, long epoch, HolderLookup.Provider registries, List<RecipeHatchSnapshot> hatches, long tick) {
        return freeze(recipeId, recipe, epoch, registries, hatches, tick, UpgradeSnapshot.identity(0));
    }

    static FrozenRecipeRun freeze(ResourceLocation recipeId, MachineRecipe recipe, long epoch, HolderLookup.Provider registries, List<RecipeHatchSnapshot> hatches, long tick, UpgradeSnapshot upgrades) {
        return freeze(recipeId, recipe, epoch, registries, hatches, tick, upgrades, InputGroup.SHARED);
    }

    static FrozenRecipeRun freeze(ResourceLocation recipeId, MachineRecipe recipe, long epoch, HolderLookup.Provider registries, List<RecipeHatchSnapshot> hatches, long tick, UpgradeSnapshot upgrades, int inputGroup) {
        return freeze(recipeId, recipe, epoch, registries, hatches, tick, upgrades, inputGroup, 1);
    }

    static FrozenRecipeRun freeze(ResourceLocation recipeId, MachineRecipe recipe, long epoch, HolderLookup.Provider registries, List<RecipeHatchSnapshot> hatches, long tick, UpgradeSnapshot upgrades, int inputGroup, int parallelInstances) {
        return freeze(recipeId, recipe, epoch, registries, hatches, tick, upgrades, inputGroup, parallelInstances, Map.of());
    }

    static FrozenRecipeRun freeze(ResourceLocation recipeId, MachineRecipe recipe, long epoch, HolderLookup.Provider registries, List<RecipeHatchSnapshot> hatches, long tick, UpgradeSnapshot upgrades, int inputGroup, int parallelInstances, Map<String, Integer> dynamicLengths) {
        return freeze(
                recipeId,
                recipe,
                epoch,
                registries,
                hatches,
                tick,
                upgrades,
                inputGroup,
                parallelInstances,
                dynamicLengths,
                null);
    }

    static FrozenRecipeRun freeze(ResourceLocation recipeId, MachineRecipe recipe, long epoch, HolderLookup.Provider registries, List<RecipeHatchSnapshot> hatches, long tick, UpgradeSnapshot upgrades, int inputGroup, int parallelInstances, Map<String, Integer> dynamicLengths, RecipeItemCallbacks.Context callbackContext) {
        return prepare(
                recipeId,
                recipe,
                epoch,
                registries,
                hatches,
                tick,
                upgrades,
                inputGroup,
                parallelInstances,
                dynamicLengths,
                callbackContext).run();
    }

    static PreparedRecipeStart prepare(ResourceLocation recipeId, MachineRecipe recipe, long epoch, HolderLookup.Provider registries, List<RecipeHatchSnapshot> hatches, long tick, UpgradeSnapshot upgrades, int inputGroup, int parallelInstances, Map<String, Integer> dynamicLengths, RecipeItemCallbacks.Context callbackContext) {
        try (var preparation = beginPrepare(
                recipeId,
                recipe,
                epoch,
                registries,
                hatches,
                tick,
                upgrades,
                inputGroup,
                parallelInstances,
                dynamicLengths,
                callbackContext)) {
            while (!preparation.complete()) {
                preparation.advance(Integer.MAX_VALUE);
            }
            return preparation.result();
        }
    }

    static Preparation beginPrepare(ResourceLocation recipeId, MachineRecipe recipe, long epoch, HolderLookup.Provider registries, List<RecipeHatchSnapshot> hatches, long tick, UpgradeSnapshot upgrades, int inputGroup, int parallelInstances, Map<String, Integer> dynamicLengths, RecipeItemCallbacks.Context callbackContext) {
        return beginPrepare(
                recipeId,
                recipe,
                epoch,
                registries,
                hatches,
                tick,
                upgrades,
                inputGroup,
                parallelInstances,
                dynamicLengths,
                callbackContext,
                Map.of(),
                upgrades.parallelLimit());
    }

    static Preparation beginPrepare(ResourceLocation recipeId, MachineRecipe recipe, long epoch, HolderLookup.Provider registries, List<RecipeHatchSnapshot> hatches, long tick, UpgradeSnapshot upgrades, int inputGroup, int parallelInstances, Map<String, Integer> dynamicLengths, RecipeItemCallbacks.Context callbackContext, Map<String, String> componentSelectors, int parallelBase) {
        if (!recipe.ingredientArrays().inputs().isEmpty()) {
            throw new IllegalArgumentException("Startup ingredient groups must be resolved before freezing a paid run");
        }
        var definition = recipe.saveDefinition(registries);
        UUID runId = UUID.randomUUID();
        long seed = recipe.randomSeed() == 0 ? (runId.getMostSignificantBits() ^ runId
                .getLeastSignificantBits()) & Long.MAX_VALUE : recipe.randomSeed();
        var tag = new CompoundTag();
        tag.putInt("schema", FrozenRecipeRunCodec.SCHEMA);
        tag.putInt("input_group", InputGroup.require(inputGroup));
        tag.putInt("parallel_instances", parallelInstances);
        tag.putInt("parallel_base", parallelBase);
        tag.putUUID("run_id", runId);
        tag.putString("machine", recipe.machineId().toString());
        tag.putString("recipe", recipeId.toString());
        tag.putInt("progress", 0);
        tag.putString("state", "RUNNING");
        tag.putLong("last_progress_tick", tick);
        tag.putBoolean("inputs_committed", true);
        tag.putLong("definition_epoch", epoch);
        tag.putLong("random_seed", seed);
        var mapping = new ListTag();
        var logicalBindings = new LinkedHashMap<String, RecipeHatchSnapshot>();
        var stores = new IdentityHashMap<StorageComponent, String>();
        var tanks = new HashSet<Object>();
        PatternRunSources.Binding patternSource = null;
        var patternKinds = EnumSet.noneOf(HatchKind.class);
        for (var hatch : hatches) {
            if (hatch.patternInput()) {
                var binding = PatternRunSources.Binding.capture(hatch.patternSource());
                if (patternSource != null && !patternSource.equals(binding)) {
                    throw new IllegalArgumentException("Mixed frozen pattern sources");
                }
                patternSource = binding;
                patternKinds.add(hatch.kind());
                continue;
            }
            var id = hatch.logicalPartId();
            var previous = logicalBindings.putIfAbsent(id, hatch);
            var owner = stores.putIfAbsent(hatch.resources().storage(), id);
            if (!tanks.add(hatch.physicalIdentity()) || owner != null && !owner.equals(id)) {
                throw new IllegalArgumentException("Duplicate physical storage in frozen recipe");
            }
            if (previous != null) {
                if (previous.resources() != hatch.resources() || previous.kind() != hatch.kind() || previous.inputGroup() != hatch.inputGroup() || !previous.selector().equals(hatch.selector())) {
                    throw new IllegalArgumentException("Conflicting physical tanks for one logical port");
                }
                continue;
            }
            var entry = new CompoundTag();
            entry.putString("id", id);
            entry.putString("kind", hatch.kind().name());
            entry.putInt("input_group", hatch.inputGroup());
            if (!hatch.selector().isEmpty()) {
                entry.putString("selector", hatch.selector());
            }
            mapping.add(entry);
        }
        tag.put("ports", mapping);
        if (!componentSelectors.isEmpty()) {
            var labels = new CompoundTag();
            componentSelectors.forEach(labels::putString);
            tag.put("component_selectors", labels);
        }
        if (patternSource != null) {
            var pattern = patternSource.save();
            var kinds = new ListTag();
            patternKinds.forEach(kind -> kinds.add(StringTag.valueOf(kind.name())));
            pattern.put("kinds", kinds);
            tag.put("pattern_inputs", pattern);
        }
        if (!dynamicLengths.isEmpty()) {
            var lengths = new CompoundTag();
            dynamicLengths.forEach(lengths::putInt);
            tag.put("dynamic_lengths", lengths);
        }

        return new Preparation(
                recipe,
                definition,
                tag,
                registries,
                callbackContext,
                recipe.energyOutputPerTick() > 0,
                upgrades);
    }

    /**
     * Owns one unpaid identity while native upgrades/scaling, weighted Item
     * outputs, startup Fluid draws and row decoding share the owner's allowance.
     * Retained callback information is an immutable DTO; source tickets, hatches and
     * world objects never survive the setup visit.
     */
    static final class Preparation implements AutoCloseable {

        private enum Stage {
            ARITHMETIC,
            UPGRADE,
            WEIGHTED_SETUP,
            WEIGHTED,
            RESOURCE_FREEZE,
            SCALE,
            EXECUTION,
            SAMPLING
        }

        private FrozenRecipeRun run;
        private RecipeResources resources;
        private HolderLookup.Provider registries;
        private CompoundTag definition;
        private CompoundTag header;
        private RecipeItemCallbacks.Context callbackContext;
        private RecipeRandomItemOutputs.FreezeCursor weighted;
        private UpgradeCursor upgrading;
        private RecipeTriggeredResources.ArithmeticCursor arithmetic;
        private RecipeResourceExecutionRegistry.DefinitionFreezing resourceFreezing;
        private ScaleCursor scaling;
        private Stage stage = Stage.ARITHMETIC;
        private final boolean energyOutput;
        private final int instances;
        private final UUID runId;
        private final long seed;
        private final long preparationCallbackEpoch;
        private FrozenRecipeSampling.FluidCursor sampling;
        private ListTag sampledRows;
        private List<FluidRequirement> fluidInputs = new ArrayList<>();
        private PreparedRecipeStart result;
        private int rowIndex;
        private boolean closed;

        private Preparation(MachineRecipe recipe, CompoundTag definition, CompoundTag header, HolderLookup.Provider registries, RecipeItemCallbacks.Context callbackContext, boolean energyOutput, UpgradeSnapshot upgrades) {
            this.definition = definition;
            this.header = header;
            this.registries = registries;
            this.callbackContext = callbackContext;
            this.energyOutput = energyOutput;
            instances = header.getInt("parallel_instances");
            runId = header.getUUID("run_id");
            seed = header.getLong("random_seed");
            preparationCallbackEpoch = RecipeItemCallbackService.epoch();
            arithmetic = new RecipeTriggeredResources.ArithmeticCursor(recipe, instances, true, upgrades);
            upgrading = new UpgradeCursor(definition, upgrades, recipe.triggerTiming());
        }

        UUID runId() {
            if (closed) {
                throw new IllegalStateException("Frozen startup preparation is closed");
            }
            return runId;
        }

        long randomSeed() {
            if (closed) {
                throw new IllegalStateException("Frozen startup preparation is closed");
            }
            return seed;
        }

        boolean callbacksCurrent() {
            return !closed && (run == null ? RecipeItemCallbackService.isCurrent(preparationCallbackEpoch) : run
                    .preparedItemCallbacksCurrent());
        }

        FrozenRecipeRun run() {
            if (closed || run == null) {
                throw new IllegalStateException("Frozen startup execution is not prepared or is closed");
            }
            return run;
        }

        boolean complete() {
            return !closed && result != null;
        }

        int advance(int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed frozen startup preparation or negative work");
            }
            int used = 0;
            try {
                while (!complete() && used < budget) {
                    if (!callbacksCurrent()) {
                        throw new UpgradeRecipeCheckHandlers.StaleException();
                    }
                    if (stage == Stage.ARITHMETIC) {
                        used += arithmetic.advance(budget - used);
                        if (arithmetic.complete()) {
                            if (arithmetic.maximum() < instances) {
                                throw new IllegalArgumentException(
                                        "Combined trigger and per-tick amounts exceed frozen arithmetic limits");
                            }
                            arithmetic.close();
                            arithmetic = null;
                            stage = Stage.UPGRADE;
                        }
                    } else if (stage == Stage.UPGRADE) {
                        used += upgrading.advance(budget - used);
                        if (upgrading.complete()) {
                            upgrading.close();
                            upgrading = null;
                            stage = Stage.WEIGHTED_SETUP;
                        }
                    } else if (stage == Stage.WEIGHTED_SETUP) {
                        used++;
                        weighted = new RecipeRandomItemOutputs.FreezeCursor(definition, seed, instances, registries);
                        stage = Stage.WEIGHTED;
                    } else if (stage == Stage.WEIGHTED) {
                        used += weighted.advance(budget - used);
                        if (weighted.complete()) {
                            weighted.close();
                            weighted = null;
                            stage = Stage.RESOURCE_FREEZE;
                        }
                    } else if (stage == Stage.RESOURCE_FREEZE) {
                        if (resourceFreezing == null) {
                            resourceFreezing = RecipeResourceExecutionRegistry
                                    .beginFreezeDefinition(definition, instances, registries);
                        }
                        used += resourceFreezing.advance(budget - used);
                        if (resourceFreezing.complete()) {
                            resourceFreezing.close();
                            resourceFreezing = null;
                            scaling = new ScaleCursor(definition, instances);
                            stage = Stage.SCALE;
                        }
                    } else if (stage == Stage.SCALE) {
                        used += scaling.advance(budget - used);
                        if (scaling.complete()) {
                            scaling.close();
                            scaling = null;
                            stage = Stage.EXECUTION;
                        }
                    } else if (stage == Stage.EXECUTION) {
                        used++;
                        prepareExecution();
                        stage = Stage.SAMPLING;
                    } else if (sampling != null) {
                        used += sampling.advance(budget - used);
                        if (sampling.complete()) {
                            sampledRows = sampling.takeResult();
                            sampling.close();
                            sampling = null;
                        }
                    } else if (rowIndex < sampledRows.size()) {
                        used++;
                        fluidInputs.add(
                                FluidRequirement.CODEC
                                        .parse(registries.createSerializationContext(NbtOps.INSTANCE), sampledRows.getCompound(rowIndex++))
                                        .getOrThrow());
                    } else {
                        used++;
                        result = new PreparedRecipeStart(run, resources, fluidInputs);
                        sampledRows = null;
                        fluidInputs = List.of();
                    }
                }
                return used;
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        private void prepareExecution() {
            long callbackEpoch = -1;
            var ops = registries.createSerializationContext(NbtOps.INSTANCE);
            resources = RecipeResourceDefinitions.CODEC.codec().parse(ops, definition).getOrThrow();
            var frozenOptions = RecipeScriptOptions.CODEC.codec().parse(NbtOps.INSTANCE, definition).getOrThrow();
            if (!frozenOptions.itemCallbacks().isEmpty()) {
                if (callbackContext == null) {
                    throw new IllegalArgumentException("Item callback recipes require a prepared controller context");
                }
                var items = resources.get(RecipeResourceDefinitions.ITEM);
                var prepared = RecipeItemCallbackService.prepareOutputs(items, frozenOptions, callbackContext, registries)
                        .orElseThrow(() -> new IllegalStateException("Item callback preparation rejected the recipe"));
                resources = resources.with(
                        RecipeResourceDefinitions.ITEM,
                        new ItemRecipeData(items.inputs(), prepared.rows(), items.payments()));
                definition.put("outputs", ItemAmount.CODEC.listOf().encodeStart(ops, prepared.rows()).getOrThrow());
                callbackEpoch = prepared.epoch();
            }
            // Startup claims and the paid execution come from this one selected and
            // scaled declaration. Pure continuation never reruns the callbacks.
            var fluidRows = definition.getList("fluid_inputs", Tag.TAG_COMPOUND);
            definition.put("inputs", new ListTag());
            // Keep display-only text in the recipe catalog.
            definition.remove("recipe_tooltips");
            definition.remove("ingredient_arrays");
            definition.remove("item_payments");
            definition.remove("item_callbacks");
            definition.remove("modifiers");
            header.putInt("duration", definition.getInt("duration"));
            if (definition.contains("triggered_resources", Tag.TAG_LIST)) {
                header.putInt("trigger_progress", 0);
            }
            if (energyOutput) {
                header.putInt("energy_output_progress", 0);
            }
            if (!definition.getCompound("chemicals").getList("per_tick_outputs", Tag.TAG_COMPOUND).isEmpty() || !definition.getList("fluid_per_tick_outputs", Tag.TAG_COMPOUND).isEmpty() || !definition.getList("mana_output_per_tick", Tag.TAG_COMPOUND).isEmpty() || !definition.getList("life_essence_output_per_tick", Tag.TAG_COMPOUND).isEmpty()) {
                header.putInt("resource_output_progress", 0);
            }
            if (callbackEpoch >= 0) {
                header.putLong("item_callback_epoch", callbackEpoch);
            }
            header.put("definition", definition);
            run = FrozenRecipeRun.read(header, registries);
            sampling = new FrozenRecipeSampling.FluidCursor(fluidRows, seed, instances, true);
            definition = null;
            header = null;
            callbackContext = null;
        }

        PreparedRecipeStart result() {
            if (!complete()) {
                throw new IllegalStateException("Frozen startup preparation is incomplete or closed");
            }
            return result;
        }

        @Override
        public void close() {
            closed = true;
            if (sampling != null) {
                sampling.close();
                sampling = null;
            }
            if (weighted != null) {
                weighted.close();
                weighted = null;
            }
            if (upgrading != null) {
                upgrading.close();
                upgrading = null;
            }
            if (arithmetic != null) {
                arithmetic.close();
                arithmetic = null;
            }
            if (resourceFreezing != null) {
                resourceFreezing.close();
                resourceFreezing = null;
            }
            if (scaling != null) {
                scaling.close();
                scaling = null;
            }
            definition = null;
            header = null;
            callbackContext = null;
            run = null;
            resources = null;
            registries = null;
            sampledRows = null;
            fluidInputs = List.of();
            result = null;
        }
    }

    /** Ordinary batches multiply each rounded input row by the instance count. */
    static int aggregateFluidTickLimit(int limit, int fluidInput, UpgradeSnapshot upgrades) {
        try {
            long fluid = upgrades.fluidPerTick(fluidInput);
            return fluid == 0 ? limit : (int) Math.min(limit, Integer.MAX_VALUE / fluid);
        } catch (ArithmeticException overflow) {
            // Even one upgraded run cannot be represented by the frozen definition.
            return 0;
        }
    }

    /** Both ordinary batches and factory runs sum the same per-run energy fees. */
    static int energyTickLimit(int limit, long energyInput, long energyOutput, UpgradeSnapshot upgrades) {
        try {
            long energy = upgrades.energyPerTick(energyInput);
            if (energy > 0) {
                limit = (int) Math.min(limit, Long.MAX_VALUE / energy);
            }
            if (energyOutput > 0) {
                limit = (int) Math.min(limit, Long.MAX_VALUE / energyOutput);
            }
        } catch (ArithmeticException overflow) {
            return 0;
        }

        return limit;
    }

    static CompoundTag applyUpgrades(CompoundTag source, UpgradeSnapshot upgrades) {
        var definition = source.copy();
        try (var cursor = new UpgradeCursor(definition, upgrades)) {
            while (!cursor.complete()) {
                cursor.advance(Integer.MAX_VALUE);
            }
        }
        return definition;
    }

    static void scaleDefinition(CompoundTag definition, int instances) {
        try (var cursor = new ScaleCursor(definition, instances)) {
            while (!cursor.complete()) {
                cursor.advance(Integer.MAX_VALUE);
            }
        }
    }

    /**
     * Mutates only the caller's detached unpaid declaration, one native row per
     * work.
     */
    static final class UpgradeCursor implements AutoCloseable {

        private enum Stage {
            DURATION,
            TRIGGERS,
            SCALARS,
            FLUID_INPUTS,
            DONE
        }

        private CompoundTag definition;
        private UpgradeSnapshot upgrades;
        private ListTag rows;
        private Stage stage = Stage.DURATION;
        private Timing timing;
        private int originalDuration;
        private int duration;
        private int rowIndex;
        private boolean closed;

        UpgradeCursor(CompoundTag definition, UpgradeSnapshot upgrades) {
            this(definition, upgrades, Timing.DIRECT);
        }

        UpgradeCursor(CompoundTag definition, UpgradeSnapshot upgrades, Timing timing) {
            this.timing = timing;
            this.definition = definition;
            this.upgrades = upgrades;
        }

        boolean complete() {
            return !closed && stage == Stage.DONE;
        }

        int advance(int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed frozen upgrade cursor or negative work");
            }
            int used = 0;
            while (!complete() && used < budget) {
                if (stage == Stage.TRIGGERS && rowIndex == rows.size()) {
                    stage = Stage.SCALARS;
                    rows = null;
                    continue;
                }
                if (stage == Stage.FLUID_INPUTS && rowIndex == rows.size()) {
                    stage = Stage.DONE;
                    rows = null;
                    continue;
                }
                used++;
                switch (stage) {
                    case DURATION -> {
                        originalDuration = definition.getInt("duration");
                        duration = upgrades.durationFor(originalDuration);
                        rows = definition.getList("triggered_resources", Tag.TAG_COMPOUND);
                        timing.checkSize(rows.size());
                        rowIndex = 0;
                        stage = Stage.TRIGGERS;
                    }
                    case TRIGGERS -> {
                        var row = rows.getCompound(rowIndex);
                        row.putInt("tick", timing.finalTick(rowIndex, row.getInt("tick"), originalDuration, duration));
                        rowIndex++;
                    }
                    case SCALARS -> {
                        definition.putInt("duration", duration);
                        if (definition.contains("energy_per_tick", Tag.TAG_ANY_NUMERIC)) {
                            definition.putLong("energy_per_tick", upgrades.energyPerTick(definition.getLong("energy_per_tick")));
                        }
                        if (definition.contains("fluid_per_tick", Tag.TAG_COMPOUND)) {
                            upgradeFluidInput(definition.getCompound("fluid_per_tick"));
                        }
                        rows = definition.getList("fluid_per_tick_inputs", Tag.TAG_COMPOUND);
                        rowIndex = 0;
                        stage = rows.isEmpty() ? Stage.DONE : Stage.FLUID_INPUTS;
                    }
                    case FLUID_INPUTS -> {
                        upgradeFluidInput(rows.getCompound(rowIndex++));
                        if (rowIndex == rows.size()) {
                            stage = Stage.DONE;
                        }
                    }
                    case DONE -> {}
                }
            }
            return used;
        }

        private void upgradeFluidInput(CompoundTag row) {
            row.putInt("amount", Math.toIntExact(upgrades.fluidPerTick(row.getInt("amount"))));
        }

        @Override
        public void close() {
            closed = true;
            definition = null;
            upgrades = null;
            timing = null;
            rows = null;
        }
    }

    /**
     * Preserves native field/row order and all original fixed-quantity and overflow
     * rules.
     */
    static final class ScaleCursor implements AutoCloseable {

        private static final List<String> FIELDS = List
                .of("inputs", "fluid_inputs", "fluid_outputs", "fluid_per_tick_inputs", "fluid_per_tick_outputs");

        private enum Stage {
            SCALARS,
            ROWS,
            TRIGGERS,
            LEGACY_FLUID,
            DONE
        }

        private CompoundTag definition;
        private final int instances;
        private Stage stage;
        private int fieldIndex;
        private int rowIndex;
        private boolean closed;

        ScaleCursor(CompoundTag definition, int instances) {
            if (instances < 1) {
                throw new IllegalArgumentException("Invalid parallel instances");
            }
            this.definition = definition;
            this.instances = instances;
            stage = instances == 1 ? Stage.DONE : Stage.SCALARS;
        }

        boolean complete() {
            return !closed && stage == Stage.DONE;
        }

        int advance(int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed frozen scale cursor or negative work");
            }
            int used = 0;
            while (!complete() && used < budget) {
                if (stage == Stage.ROWS) {
                    if (fieldIndex == FIELDS.size()) {
                        stage = Stage.TRIGGERS;
                        rowIndex = 0;
                        continue;
                    }
                    var rows = definition.getList(FIELDS.get(fieldIndex), Tag.TAG_COMPOUND);
                    if (rowIndex == rows.size()) {
                        fieldIndex++;
                        rowIndex = 0;
                        continue;
                    }
                } else if (stage == Stage.TRIGGERS && rowIndex == definition.getList("triggered_resources", Tag.TAG_COMPOUND).size()) {
                    stage = Stage.LEGACY_FLUID;
                    continue;
                }
                used++;
                switch (stage) {
                    case SCALARS -> {
                        if (definition.contains("energy_per_tick", Tag.TAG_ANY_NUMERIC)) {
                            definition
                                    .putLong("energy_per_tick", Math.multiplyExact(definition.getLong("energy_per_tick"), instances));
                        }
                        if (definition.contains("energy_output_per_tick", Tag.TAG_ANY_NUMERIC)) {
                            definition.putLong(
                                    "energy_output_per_tick",
                                    Math.multiplyExact(definition.getLong("energy_output_per_tick"), instances));
                        }
                        stage = Stage.ROWS;
                    }
                    case ROWS -> scaleRow(FIELDS.get(fieldIndex));
                    case TRIGGERS -> {
                        var row = definition.getList("triggered_resources", Tag.TAG_COMPOUND).getCompound(rowIndex++);
                        RecipeTriggeredResources.scaleRow(row, instances);
                    }
                    case LEGACY_FLUID -> {
                        if (definition.contains("fluid_per_tick", Tag.TAG_COMPOUND)) {
                            var fee = definition.getCompound("fluid_per_tick");
                            fee.putInt("amount", Math.toIntExact(Math.multiplyExact(fee.getInt("amount"), instances)));
                        }
                        stage = Stage.DONE;
                    }
                    case DONE -> {}
                }
            }
            return used;
        }

        private void scaleRow(String field) {
            var row = definition.getList(field, Tag.TAG_COMPOUND).getCompound(rowIndex++);
            if (row.getBoolean("parallel_unaffected")) {
                return;
            }
            long amount = Math.multiplyExact(row.getLong("amount"), instances);
            if (field.startsWith("fluid_")) {
                row.putInt("amount", Math.toIntExact(amount));
            } else {
                row.putLong("amount", amount);
                if (row.contains("max_amount", Tag.TAG_ANY_NUMERIC) && row.getLong("max_amount") > 0) {
                    row.putLong("min_amount", Math.multiplyExact(row.getLong("min_amount"), instances));
                    row.putLong("max_amount", amount);
                }
            }
        }

        @Override
        public void close() {
            closed = true;
            definition = null;
        }
    }
}
