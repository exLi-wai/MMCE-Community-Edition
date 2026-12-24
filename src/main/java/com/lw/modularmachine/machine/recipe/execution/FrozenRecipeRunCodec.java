package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeRunState;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Schema 5 decoding and persistence checks, without live recipe lookup. */
final class FrozenRecipeRunCodec {

    static final int SCHEMA = 5;
    private static final Set<String> FIELDS = Set.of(
            "schema",
            "run_id",
            "machine",
            "recipe",
            "duration",
            "progress",
            "state",
            "inputs_committed",
            "definition_epoch",
            "definition",
            "ports",
            "component_selectors",
            "pattern_inputs",
            "dynamic_lengths",
            "input_group",
            "parallel_instances",
            "parallel_base",
            "outputs",
            "fluid_outputs",
            "last_progress_tick",
            "random_seed",
            "item_callback_epoch",
            "energy_output_progress",
            "resource_output_progress",
            "trigger_progress");

    private FrozenRecipeRunCodec() {}

    record Header(
                  int schema,
                  UUID runId,
                  ResourceLocation machineId,
                  ResourceLocation recipeId,
                  int duration,
                  int progress,
                  RecipeRunState state,
                  long lastProgressTick,
                  long randomSeed,
                  long itemCallbackEpoch,
                  int parallelInstances,
                  int parallelBase) {}

    record Definition(
                      long energyPerTick,
                      long energyOutputPerTick,
                      int energyOutputProgress,
                      int resourceOutputProgress,
                      boolean tickResourceOutputs,
                      RecipeExecutionOptions executionOptions,
                      RecipeFailureAction failureAction,
                      RecipeSelectors selectors,
                      ChemicalRecipeData chemicals,
                      CompoundTag fluidPerTickData,
                      FluidStack fluidPerTick) {}

    static Header readHeader(CompoundTag source) {
        if (!source.contains("schema", Tag.TAG_INT) || source.getInt("schema") != SCHEMA) {
            throw new IllegalArgumentException(
                    "Unsupported paid-run schema: " + source.get("schema") + "; expected " + SCHEMA);
        }
        for (String key : source.getAllKeys()) {
            if (!FIELDS.contains(key)) {
                throw new IllegalArgumentException("Unknown run field: " + key);
            }
        }
        if (!source.hasUUID("run_id") || !source.contains("machine", Tag.TAG_STRING) || !source.contains("recipe", Tag.TAG_STRING) || !source.contains("duration", Tag.TAG_INT) || !source.contains("progress", Tag.TAG_INT) || !source.contains("state", Tag.TAG_STRING) || !source.contains("inputs_committed", Tag.TAG_BYTE) || source.getByte("inputs_committed") != 1 || !source.contains("definition_epoch", Tag.TAG_LONG) || source.getLong("definition_epoch") < 0 || !source.contains("definition", Tag.TAG_COMPOUND) || !source.contains("ports", Tag.TAG_LIST)) {
            throw new IllegalArgumentException("Invalid or future run header");
        }
        int schema = source.getInt("schema");
        if (source.contains("item_callback_epoch") && (!source.contains("item_callback_epoch", Tag.TAG_LONG) || source.getLong("item_callback_epoch") < 0)) {
            throw new IllegalArgumentException("Invalid prepared item callback epoch");
        }
        long itemCallbackEpoch = source.contains("item_callback_epoch") ? source.getLong("item_callback_epoch") : -1;
        int parallelInstances = source.contains("parallel_instances") ? source.getInt("parallel_instances") : 1;
        if (parallelInstances < 1 || source.contains("parallel_instances") && !source.contains("parallel_instances", Tag.TAG_INT)) {
            throw new IllegalArgumentException("Invalid parallel instances");
        }
        int parallelBase = source.contains("parallel_base") ? source.getInt("parallel_base") : 1;
        if (parallelBase < 1 || source.contains("parallel_base") && !source.contains("parallel_base", Tag.TAG_INT)) {
            throw new IllegalArgumentException("Invalid frozen parallel baseline");
        }
        UUID runId = source.getUUID("run_id");
        ResourceLocation machineId = ResourceLocation.parse(source.getString("machine"));
        ResourceLocation recipeId = ResourceLocation.parse(source.getString("recipe"));
        int duration = source.getInt("duration");
        int progress = source.getInt("progress");
        if (duration <= 0 || progress < 0 || progress > duration) {
            throw new IllegalArgumentException("Invalid run progress");
        }
        RecipeRunState state = RecipeRunState.valueOf(source.getString("state"));
        if (!source.contains("last_progress_tick", Tag.TAG_LONG)) {
            throw new IllegalArgumentException("Missing run tick stamp");
        }
        long lastProgressTick = source.getLong("last_progress_tick");
        if (!source.contains("random_seed", Tag.TAG_LONG) || source.getLong("random_seed") < 0) {
            throw new IllegalArgumentException("Missing or invalid run random seed");
        }
        return new Header(
                schema,
                runId,
                machineId,
                recipeId,
                duration,
                progress,
                state,
                lastProgressTick,
                source.getLong("random_seed"),
                itemCallbackEpoch,
                parallelInstances,
                parallelBase);
    }

    static Definition readDefinition(CompoundTag source, Header run, FrozenRecipeBindings bindings, HolderLookup.Provider registries) {
        var definition = source.getCompound("definition");
        if (!definition.contains("failure_action", Tag.TAG_STRING) || !definition.contains("parallelized", Tag.TAG_BYTE) || definition.getByte("parallelized") < 0 || definition.getByte("parallelized") > 1) {
            throw new IllegalArgumentException("Frozen recipe is missing resolved defaults");
        }
        if (!definition.getString("type").equals(MachineRecipe.TYPE_ID) || !definition.getString("machine").equals(run.machineId().toString()) || integer(definition, "duration") != run.duration()) {
            throw new IllegalArgumentException("Run/definition mismatch");
        }
        validatePaidRows(definition, run.duration());
        var selectors = definition.contains("selectors") ? RecipeSelectors.CODEC
                .parse(NbtOps.INSTANCE, definition.get("selectors"))
                .getOrThrow(IllegalArgumentException::new) : RecipeSelectors.NONE;
        var chemicals = definition.contains("chemicals") ? ChemicalRecipeData.CODEC
                .parse(NbtOps.INSTANCE, definition.get("chemicals"))
                .getOrThrow(IllegalArgumentException::new) : ChemicalRecipeData.NONE;
        bindings.validateResources(definition, selectors, chemicals);
        long energyPerTick = definition.getLong("energy_per_tick");
        long energyOutputPerTick = definition.getLong("energy_output_per_tick");
        if (energyOutputPerTick > 0 && !source.contains("energy_output_progress", Tag.TAG_INT) || source.contains("energy_output_progress") && !source.contains("energy_output_progress", Tag.TAG_INT)) {
            throw new IllegalArgumentException("Missing or invalid energy output progress");
        }
        int energyOutputProgress = source.getInt("energy_output_progress");
        if (energyOutputProgress < 0 || energyOutputProgress > run.duration() || energyOutputPerTick > 0 && energyOutputProgress < run.progress() || energyOutputPerTick == 0 && energyOutputProgress != 0) {
            throw new IllegalArgumentException("Invalid energy output progress");
        }
        boolean tickResourceOutputs = !chemicals.perTickOutputs().isEmpty() || definition.contains("fluid_per_tick_outputs", Tag.TAG_LIST) && !definition.getList("fluid_per_tick_outputs", Tag.TAG_COMPOUND).isEmpty() || scalarTickOutputs(definition, "mana_output_per_tick") || scalarTickOutputs(definition, "life_essence_output_per_tick");
        if (tickResourceOutputs && !source.contains("resource_output_progress", Tag.TAG_INT) || source.contains("resource_output_progress") && !source.contains("resource_output_progress", Tag.TAG_INT)) {
            throw new IllegalArgumentException("Missing or invalid tick resource output progress");
        }
        int resourceOutputProgress = source.getInt("resource_output_progress");
        if (resourceOutputProgress < 0 || resourceOutputProgress > run.duration() || tickResourceOutputs && resourceOutputProgress < run.progress() || !tickResourceOutputs && resourceOutputProgress != 0) {
            throw new IllegalArgumentException("Invalid tick resource output progress");
        }
        RecipeExecutionOptions executionOptions = RecipeExecutionOptions.CODEC.parse(NbtOps.INSTANCE, definition)
                .getOrThrow(IllegalArgumentException::new);
        RecipeFailureAction failureAction = RecipeFailureAction.parse(definition.getString("failure_action"));
        CompoundTag fluidPerTickData;
        FluidStack fluidPerTick;
        if (definition.contains("fluid_per_tick", Tag.TAG_COMPOUND)) {
            fluidPerTickData = definition.getCompound("fluid_per_tick").copy();
            fluidPerTick = registries == null ? null : decodeFluidPerTick(fluidPerTickData, registries);
        } else {
            fluidPerTickData = new CompoundTag();
            fluidPerTick = null;
        }
        return new Definition(
                energyPerTick,
                energyOutputPerTick,
                energyOutputProgress,
                resourceOutputProgress,
                tickResourceOutputs,
                executionOptions,
                failureAction,
                selectors,
                chemicals,
                fluidPerTickData,
                fluidPerTick);
    }

    // Read paid data without resolving a live recipe or requiring an item registry.
    // NBT numeric getters narrow silently, so check quantities before sampling or
    // routing.
    private static void validatePaidRows(CompoundTag data, int duration) {
        if (!(data.get("inputs") instanceof ListTag inputs) || !inputs.isEmpty() || !data.contains("outputs", Tag.TAG_LIST) || data.contains("ingredient_arrays") || data.contains("random_item_outputs") || data.contains("item_payments") || data.contains("item_callbacks") || data.contains("modifiers")) {
            throw new IllegalArgumentException("Invalid paid recipe startup state");
        }
        for (var key : data.getAllKeys()) {
            if (!PAID_FIELDS.contains(key) && !RecipeResourceDefinitions.Fields.contains(key)) {
                throw new IllegalArgumentException("Unknown paid recipe field: " + key);
            }
        }
        for (var field : List.of("energy_per_tick", "energy_output_per_tick", "random_seed", "max_threads")) {
            if (data.contains(field) && integer(data, field) < 0) {
                throw new IllegalArgumentException("Invalid paid recipe " + field);
            }
        }
        if (data.contains("priority")) {
            Math.toIntExact(integer(data, "priority"));
        }
        if (data.contains("max_threads")) {
            Math.toIntExact(integer(data, "max_threads"));
        }
        flag(data, "load_jei");
        if (data.contains("selectors")) {
            requireFields(data.getCompound("selectors"), SELECTOR_FIELDS, "selectors");
        }
        if (data.contains("fluid_per_tick")) {
            var fee = data.getCompound("fluid_per_tick");
            if (data.contains("fluid_per_tick_inputs") || integer(fee, "amount") <= 0 || fee.getLong("amount") > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Invalid frozen fluid fee");
            }
            requireStack(fee, FLUID_STACK_FIELDS, "fluid_per_tick");
        }
        boolean output = data.getLong("energy_output_per_tick") > 0;
        for (var key : List.of(
                "outputs",
                "fluid_inputs",
                "fluid_outputs",
                "fluid_per_tick_inputs",
                "fluid_per_tick_outputs",
                "triggered_resources")) {
            if (!data.contains(key)) {
                continue;
            }
            var rows = rows(data, key);
            if (key.startsWith("fluid") && rows.isEmpty()) {
                throw new IllegalArgumentException("Empty frozen fluid rows");
            }
            for (var value : rows) {
                var row = (CompoundTag) value;
                validateRow(row, key.equals("outputs") || key.equals("fluid_outputs"));
                flag(row, "parallel_unaffected");
                if (key.equals("outputs")) {
                    output = true;
                    requireFields(row, ITEM_OUTPUT_FIELDS, key);
                    requireStack(row.getCompound("stack"), ITEM_STACK_FIELDS, "stack");
                    if (row.contains("preview_stack")) {
                        requireStack(row.getCompound("preview_stack"), ITEM_STACK_FIELDS, "preview_stack");
                    }
                    if (row.contains("match") && !row.getString("match").equals("exact") || (row.contains("min_amount") || row.contains("max_amount")) && (integer(row, "min_amount") < 0 || integer(row, "max_amount") != row.getLong("amount") || row.getLong("min_amount") > row.getLong("amount"))) {
                        throw new IllegalArgumentException("Invalid frozen item output");
                    }
                } else if (key.equals("triggered_resources")) {
                    output |= validateTrigger(row, duration) == RecipeModifier.Io.OUTPUT;
                } else {
                    requireStack(row, FLUID_ROW_FIELDS, key);
                    if (row.getLong("amount") > Integer.MAX_VALUE || key.startsWith("fluid_per_tick") && row.getBoolean("parallel_unaffected")) {
                        throw new IllegalArgumentException("Invalid frozen fluid row");
                    }
                    output |= key.endsWith("outputs");
                }
            }
        }
        if (data.contains("chemicals")) {
            if (!(data.get("chemicals") instanceof CompoundTag chemicals)) {
                throw new IllegalArgumentException("Invalid frozen chemicals");
            }
            for (var key : chemicals.getAllKeys()) {
                if (!Set.of("inputs", "outputs", "per_tick", "per_tick_outputs").contains(key)) {
                    throw new IllegalArgumentException("Invalid frozen chemical phase");
                }
                for (var value : rows(chemicals, key)) {
                    var row = (CompoundTag) value;
                    requireFields(row, CHEMICAL_FIELDS, key);
                    validateRow(row, key.equals("outputs"));
                    output |= key.endsWith("outputs");
                }
            }
        }
        if (!output && !RecipeResourceDefinitions.Fields.hasExtensions(data.getAllKeys())) {
            throw new IllegalArgumentException("Missing frozen recipe output");
        }
    }

    private static final Set<String> PAID_FIELDS = Set.of(
            "type",
            "machine",
            "duration",
            "priority",
            "random_seed",
            "parallelized",
            "failure_action",
            "thread_name",
            "max_threads",
            "load_jei",
            "selectors",
            "triggered_resources",
            "inputs",
            "outputs",
            "energy_per_tick",
            "energy_output_per_tick",
            "fluid_per_tick",
            "fluid_inputs",
            "fluid_outputs",
            "fluid_per_tick_inputs",
            "fluid_per_tick_outputs",
            "chemicals");

    private static final Set<String> SELECTOR_FIELDS = Set
            .of("fluid_input", "fluid_output", "energy_input", "fluid_per_tick", "energy_output");
    private static final Set<String> ITEM_STACK_FIELDS = Set.of("id", "components");
    private static final Set<String> FLUID_STACK_FIELDS = Set.of("id", "amount", "components");
    private static final Set<String> ITEM_OUTPUT_FIELDS = Set.of(
            "stack",
            "amount",
            "chance",
            "selector",
            "match",
            "preview_stack",
            "parallel_unaffected",
            "min_amount",
            "max_amount",
            "ignore_output_check");
    private static final Set<String> FLUID_ROW_FIELDS = Set
            .of("id", "amount", "components", "chance", "selector", "parallel_unaffected", "ignore_output_check");
    private static final Set<String> CHEMICAL_FIELDS = Set
            .of("chemical", "amount", "selector", "chance", "ignore_output_check");
    private static final Set<String> TRIGGER_FIELDS = Set.of(
            "resource",
            "io",
            "tick",
            "repeatable",
            "amount",
            "chance",
            "selector",
            "item",
            "fluid",
            "chemical",
            "parallel_unaffected",
            "match");

    private static RecipeModifier.Io validateTrigger(CompoundTag row, int duration) {
        requireFields(row, TRIGGER_FIELDS, "triggered_resources");
        flag(row, "repeatable");
        long tick = integer(row, "tick");
        String resource = row.getString("resource");
        var io = RecipeModifier.Io.parse(row.getString("io"));
        if (tick < 1 || tick > duration || row.contains("item") != resource.equals("item") || row.contains("fluid") != resource.equals("fluid") || row.contains("chemical") != resource.equals("chemical")) {
            throw new IllegalArgumentException("Invalid frozen trigger");
        }
        switch (resource) {
            case "item" -> requireStack(row.getCompound("item"), ITEM_STACK_FIELDS, "item");
            case "fluid" -> {
                var fluid = row.getCompound("fluid");
                requireStack(fluid, FLUID_STACK_FIELDS, "fluid");
                if (integer(fluid, "amount") != 1 || row.getLong("amount") > Integer.MAX_VALUE) {
                    throw new IllegalArgumentException("Invalid frozen trigger fluid amount");
                }
            }
            case "chemical" -> {
                if (ResourceLocation.tryParse(row.getString("chemical")) == null || row.getBoolean("parallel_unaffected")) {
                    throw new IllegalArgumentException("Invalid frozen trigger chemical");
                }
            }
            default -> throw new IllegalArgumentException("Unknown frozen trigger resource: " + resource);
        }
        return io;
    }

    private static void requireFields(CompoundTag row, Set<String> allowed, String path) {
        for (String key : row.getAllKeys()) {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException("Unknown frozen recipe field: " + path + "." + key);
            }
        }
    }

    private static ListTag rows(CompoundTag data, String key) {
        if (!(data.get(key) instanceof ListTag rows) || !rows.isEmpty() && rows.getElementType() != Tag.TAG_COMPOUND) {
            throw new IllegalArgumentException("Invalid frozen rows: " + key);
        }
        return rows;
    }

    private static void requireStack(CompoundTag row, Set<String> allowed, String path) {
        requireFields(row, allowed, path);
        if (ResourceLocation.tryParse(row.getString("id")) == null || row.contains("components") && !row.contains("components", Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Invalid frozen resource stack");
        }
    }

    private static void validateRow(CompoundTag row, boolean completion) {
        flag(row, "ignore_output_check");
        if (integer(row, "amount") <= 0 || !completion && row.getBoolean("ignore_output_check") || row.contains("selector") && !row.contains("selector", Tag.TAG_STRING)) {
            throw new IllegalArgumentException("Invalid frozen resource row");
        }
        ResourceSelector.require(row.getString("selector"));
        chance(row);
    }

    static double chance(CompoundTag row) {
        if (!row.contains("chance")) {
            return 1.0D;
        }
        if (!row.contains("chance", Tag.TAG_DOUBLE)) {
            throw new IllegalArgumentException("Expected double in frozen recipe: chance");
        }
        double chance = row.getDouble("chance");
        if (!Double.isFinite(chance) || chance < 0 || chance > 1) {
            throw new IllegalArgumentException("Frozen recipe chance must be within 0..1");
        }
        return chance;
    }

    private static void flag(CompoundTag row, String key) {
        if (row.contains(key) && (!row.contains(key, Tag.TAG_BYTE) || row.getByte(key) < 0 || row.getByte(key) > 1)) {
            throw new IllegalArgumentException("Invalid frozen flag: " + key);
        }
    }

    private static long integer(CompoundTag data, String field) {
        return switch (data.getTagType(field)) {
            case Tag.TAG_BYTE, Tag.TAG_SHORT, Tag.TAG_INT, Tag.TAG_LONG -> data.getLong(field);
            default -> throw new IllegalArgumentException("Expected integer in frozen recipe: " + field);
        };
    }

    static void validateOutputs(CompoundTag source, Header header) {
        var definition = source.getCompound("definition");
        var state = header.state();
        int progress = header.progress();
        int duration = header.duration();
        long randomSeed = header.randomSeed();
        int parallelInstances = header.parallelInstances();
        if (state == RecipeRunState.OUTPUT_PENDING) {
            if (progress != duration || !source.contains("outputs", Tag.TAG_LIST) || !FrozenRecipeSampling
                    .sampledOutputs(definition.getList("outputs", Tag.TAG_COMPOUND), randomSeed, parallelInstances)
                    .equals(source.getList("outputs", Tag.TAG_COMPOUND)) || definition.contains("fluid_outputs") &&
                            (!source.contains("fluid_outputs", Tag.TAG_LIST) || !FrozenRecipeSampling.sampledFluids(
                                    definition.getList("fluid_outputs", Tag.TAG_COMPOUND),
                                    randomSeed,
                                    parallelInstances,
                                    false).equals(source.getList("fluid_outputs", Tag.TAG_COMPOUND))) ||
                    !definition.contains("fluid_outputs") && source.contains("fluid_outputs")) {
                throw new IllegalArgumentException("Pending output is not the frozen recipe result");
            }
        } else {
            if (source.contains("outputs") || source.contains("fluid_outputs")) {
                throw new IllegalArgumentException("Running recipe cannot own generated output");
            }
        }
    }

    static FluidStack decodeFluidPerTick(CompoundTag data, HolderLookup.Provider registries) {
        return FluidStack.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), data).getOrThrow();
    }

    private static boolean scalarTickOutputs(CompoundTag definition, String field) {
        return definition.contains(field) && !BufferedAmountRecipeData.ROWS.parse(NbtOps.INSTANCE, definition.get(field)).getOrThrow().isEmpty();
    }

    static CompoundTag save(FrozenRecipeRun run, CompoundTag data, int energyOutputProgress, int resourceOutputProgress) {
        var saved = data.copy();
        saved.putInt("schema", SCHEMA);
        saved.putInt("progress", run.progress());
        if (run.energyOutputPerTick() > 0) {
            saved.putInt("energy_output_progress", energyOutputProgress);
        }
        if (!data.getCompound("definition").getCompound("chemicals").getList("per_tick_outputs", Tag.TAG_COMPOUND).isEmpty() || !data.getCompound("definition").getList("fluid_per_tick_outputs", Tag.TAG_COMPOUND).isEmpty() || scalarTickOutputs(data.getCompound("definition"), "mana_output_per_tick") || scalarTickOutputs(data.getCompound("definition"), "life_essence_output_per_tick")) {
            saved.putInt("resource_output_progress", resourceOutputProgress);
        }
        saved.putString("state", run.state().name());
        saved.putLong("last_progress_tick", run.lastProgressTick());
        if (run.pendingOutput()) {
            saved.put(
                    "outputs",
                    data.contains("outputs") ? data.getList("outputs", Tag.TAG_COMPOUND).copy() : data.getCompound("definition")
                            .getList("outputs", Tag.TAG_COMPOUND).copy());
            if (data.getCompound("definition").contains("fluid_outputs")) {
                saved.put("fluid_outputs", data.getList("fluid_outputs", Tag.TAG_COMPOUND).copy());
            }
        } else {
            saved.remove("outputs");
            saved.remove("fluid_outputs");
        }
        return saved;
    }
}
