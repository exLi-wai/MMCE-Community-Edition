package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.structure.CompiledStructure;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class FrozenRecipeRunTest {

    @Test
    void frozenAddonSelectorsParticipateInLayoutAndRejectInvalidMaps() {
        var original = valid();
        var labels = new CompoundTag();
        labels.putString("mana_in", "feed");
        original.put("component_selectors", labels);
        var first = new FrozenRecipeBindings(original);
        assertTrue(first.sameLayout(new FrozenRecipeBindings(original.copy())));
        var changed = original.copy();
        changed.getCompound("component_selectors").putString("mana_in", "other");
        assertFalse(first.sameLayout(new FrozenRecipeBindings(changed)));
        var invalid = original.copy();
        invalid.getCompound("component_selectors").putString("mana_in", "*");
        assertThrows(IllegalArgumentException.class, () -> new FrozenRecipeBindings(invalid));
    }

    @Test
    void previousRunSchemaIsRejectedInsteadOfReinterpretingAddonRouting() {
        var previous = valid();
        previous.putInt("schema", 4);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(previous));
    }

    private static CompoundTag requirement(String item) {
        var stack = new CompoundTag();
        stack.putString("id", item);
        var requirement = new CompoundTag();
        requirement.put("stack", stack);
        requirement.putLong("amount", 2);
        return requirement;
    }

    static void addHatch(CompoundTag source, HatchKind kind) {
        var hatch = new CompoundTag();
        hatch.putString("id", kind.name().toLowerCase(Locale.ROOT));
        hatch.putString("kind", kind.name());
        source.getList("ports", Tag.TAG_COMPOUND).add(hatch);
    }

    /** Shared persisted-run fixture for recipe and factory codec tests. */
    public static CompoundTag valid() {
        var definition = new CompoundTag();
        definition.putString("type", MachineRecipe.TYPE_ID);
        definition.putString("machine", "mmcece:test");
        definition.putInt("duration", 20);
        definition.putString("failure_action", "still");
        definition.putBoolean("parallelized", true);
        definition.put("inputs", new ListTag());
        var outputs = new ListTag();
        outputs.add(requirement("minecraft:diamond"));
        definition.put("outputs", outputs);
        var run = new CompoundTag();
        run.putInt("schema", 5);
        run.putUUID("run_id", new UUID(1, 2));
        run.putString("machine", "mmcece:test");
        run.putString("recipe", "mmcece:mmcece/test");
        run.putInt("duration", 20);
        run.putInt("progress", 0);
        run.putString("state", "RUNNING");
        run.putBoolean("inputs_committed", true);
        run.putLong("definition_epoch", 5);
        run.putLong("last_progress_tick", -1);
        run.putLong("random_seed", 0);
        run.put("definition", definition);
        var hatches = new ListTag();
        var in = new CompoundTag();
        in.putString("id", "in");
        in.putString("kind", "ITEM_INPUT");
        hatches.add(in);
        var out = new CompoundTag();
        out.putString("id", "out");
        out.putString("kind", "ITEM_OUTPUT");
        hatches.add(out);
        run.put("ports", hatches);
        return run;
    }

    @Test
    void readsFrozenMetadataWithoutResolvingLiveRecipes() {
        var run = FrozenRecipeRun.read(valid());
        assertEquals(new UUID(1, 2), run.runId());
        assertEquals("mmcece:test", run.machineId().toString());
        assertEquals(20, run.duration());
        assertEquals(0, run.progress());
    }

    @Test
    void explicitEmptyNativeMapRemainsDistinctFromNativeHatchLayouts() {
        var source = valid();
        source.put("ports", new ListTag());
        source.getCompound("definition").put("outputs", new ListTag());
        // Real external-only declarations and save/restore use the installed
        // descriptor registry in GameTest; this JVM checks detached routing only.
        var bindings = new FrozenRecipeBindings(source);
        assertTrue(bindings.logicalHatches().isEmpty());
        assertTrue(bindings.sameLayout(new FrozenRecipeBindings(source.copy())));
        assertFalse(bindings.sameLayout(new FrozenRecipeBindings(valid())));
        var adapters = new StateOrientationAdapters.RegistrySnapshot(Map.of());
        var nativePart = MachineDefinitionParser.parse(ResourceLocation.parse("mmcece:test"), JsonParser.parseString("""
                {"parts":[{"part_id":"out","offset":[1,0,0],"block":"item_output"}]}
                """).getAsJsonObject(), adapters);
        assertFalse(bindings.matchesPattern(new CompiledStructure(nativePart, BlockPos.ZERO, MachineOrientation.IDENTITY)));
    }

    @Test
    void emptyNativeMapDoesNotAuthorizeDeclaredNativeResourceRequirements() {
        var item = valid();
        item.put("ports", new ListTag());
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(item));
        var energy = valid();
        energy.put("ports", new ListTag());
        energy.getCompound("definition").put("outputs", new ListTag());
        energy.getCompound("definition").putLong("energy_per_tick", 1);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(energy));
        var fluid = valid();
        fluid.put("ports", new ListTag());
        fluid.getCompound("definition").put("outputs", new ListTag());
        var fee = new CompoundTag();
        fee.putString("id", "minecraft:water");
        fee.putInt("amount", 1);
        fluid.getCompound("definition").put("fluid_per_tick", fee);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(fluid));
    }

    @Test
    void missingWronglyTypedOrNonCompoundHatchMapsRemainInvalid() {
        var source = valid();
        source.getCompound("definition").put("outputs", new ListTag());
        source.remove("ports");
        assertThrows(IllegalArgumentException.class, () -> new FrozenRecipeBindings(source));
        source.put("ports", new CompoundTag());
        assertThrows(IllegalArgumentException.class, () -> new FrozenRecipeBindings(source));
        var wrongElements = new ListTag();
        wrongElements.add(StringTag.valueOf("ITEM_OUTPUT"));
        source.put("ports", wrongElements);
        assertThrows(IllegalArgumentException.class, () -> new FrozenRecipeBindings(source));
    }

    @Test
    void compiledBindingsMatchByIdAndRejectReboundOrMissingHatches() {
        var definition = MachineDefinitionParser.parse(ResourceLocation.parse("mmcece:test"), JsonParser.parseString("""
                {"parts":[
                  {"part_id":"out","offset":[1,0,0],"block":"item_output"},
                  {"part_id":"in","offset":[2,0,0],"block":"item_input"}]}
                """).getAsJsonObject(), new StateOrientationAdapters.RegistrySnapshot(Map.of()));
        var pattern = new CompiledStructure(definition, BlockPos.ZERO, MachineOrientation.IDENTITY);
        assertTrue(FrozenRecipeRun.read(valid()).matchesBindings(pattern));

        var rebound = valid();
        rebound.getList("ports", Tag.TAG_COMPOUND).getCompound(0).putString("selector", "other");
        assertFalse(FrozenRecipeRun.read(rebound).matchesBindings(pattern));

        var extra = valid();
        addHatch(extra, HatchKind.FLUID_OUTPUT);
        assertFalse(FrozenRecipeRun.read(extra).matchesBindings(pattern));
    }

    @Test
    void preservesFrozenEnergyFeesAcrossRunSaveAndRestore() {
        var source = valid();
        source.putInt("schema", 5);
        source.putLong("last_progress_tick", 40);
        source.getCompound("definition").putLong("energy_per_tick", 128);
        addHatch(source, HatchKind.ENERGY_INPUT);
        var run = FrozenRecipeRun.read(source);
        var restored = FrozenRecipeRun.read(run.save());
        assertEquals(128, restored.energyPerTick());
        assertEquals(run.runId(), restored.runId());
    }

    @Test
    void preservesResolvedParallelAndFailureDefaultsAcrossNbtRecovery() {
        var source = valid();
        source.putInt("progress", 5);
        source.putLong("last_progress_tick", 10);
        var definition = source.getCompound("definition");
        definition.putBoolean("parallelized", false);
        definition.putString("failure_action", "reset");

        var saved = FrozenRecipeRun.read(source).save();
        var restored = FrozenRecipeRun.read(saved);

        assertFalse(restored.definition().getBoolean("parallelized"));
        assertEquals(0, restored.afterResourceFailure(11).progress());
        assertEquals(saved, restored.save());
        saved.getCompound("definition").putByte("parallelized", (byte) 2);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(saved));
    }

    @Test
    void preservesTheFluidFeeDefinitionAcrossRunSaveAndRestore() {
        var source = valid();
        source.putInt("schema", 5);
        source.putLong("last_progress_tick", 40);
        var definition = source.getCompound("definition");
        definition.put("fluid_per_tick", new CompoundTag());
        definition.getCompound("fluid_per_tick").putString("id", "minecraft:water");
        definition.getCompound("fluid_per_tick").putInt("amount", 125);
        addHatch(source, HatchKind.FLUID_INPUT);
        var restored = FrozenRecipeRun.read(FrozenRecipeRun.read(source).save());
        var fee = restored.definition().getCompound("fluid_per_tick");
        assertEquals("minecraft:water", fee.getString("id"));
        assertEquals(125, fee.getInt("amount"));
    }

    @Test
    void copiesInputAndExportedTags() {
        var source = valid();
        var run = FrozenRecipeRun.read(source);
        source.putInt("progress", 7);
        run.save().putInt("duration", 999);
        run.definition().getList("outputs", Tag.TAG_COMPOUND).getCompound(0).putLong("amount", 999);
        assertEquals(0, run.progress());
        assertEquals(20, run.duration());
        assertEquals(2, run.definition().getList("outputs", Tag.TAG_COMPOUND).getCompound(0).getLong("amount"));
    }

    @Test
    void preservesPendingFluidOutputsAndRejectsAlteredClaims() {
        var source = valid();
        var fluid = new CompoundTag();
        fluid.putString("id", "minecraft:water");
        fluid.putInt("amount", 40);
        var fluids = new ListTag();
        fluids.add(fluid);
        source.getCompound("definition").put("fluid_outputs", fluids);
        addHatch(source, HatchKind.FLUID_OUTPUT);
        source.putInt("progress", 19);
        var pending = FrozenRecipeRun.read(source).advanced(41).finished();
        var saved = pending.save();
        assertEquals(40, saved.getList("fluid_outputs", Tag.TAG_COMPOUND).getCompound(0).getInt("amount"));
        assertEquals(saved, FrozenRecipeRun.read(saved).save());
        saved.getList("fluid_outputs", Tag.TAG_COMPOUND).getCompound(0).putInt("amount", 80);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(saved));
        var missing = pending.save();
        missing.remove("fluid_outputs");
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(missing));
    }

    @Test
    void appliesResetStillAndDecreaseOnlyToRunningProgress() {
        for (var entry : Map.of("reset", 0, "still", 5, "decrease", 4).entrySet()) {
            var source = valid();
            source.putInt("schema", 5);
            source.putLong("last_progress_tick", 10);
            source.putInt("progress", 5);
            var definition = source.getCompound("definition");
            definition.putString("failure_action", entry.getKey());
            var run = FrozenRecipeRun.read(source);
            assertEquals(entry.getValue(), run.afterResourceFailure(11).progress(), entry.getKey());
            assertEquals(
                    run.afterResourceFailure(11).progress(),
                    FrozenRecipeRun.read(run.save()).afterResourceFailure(11).progress());
        }
        var pending = FrozenRecipeRun.read(valid());
        assertSame(pending, pending.afterResourceFailure(3));
    }

    @Test
    void explicitFailureStillStampsTheAttemptWithoutChangingProgress() {
        var source = valid();
        source.putLong("last_progress_tick", 10);
        source.putInt("progress", 5);
        var definition = source.getCompound("definition");
        definition.putString("failure_action", "reset");
        var run = FrozenRecipeRun.read(source);

        var explicitStill = run.afterResourceFailure(11, RecipeFailureAction.STILL);
        assertNotSame(run, explicitStill);
        assertEquals(5, explicitStill.progress());
        assertEquals(11, explicitStill.lastProgressTick());
        assertEquals(0, run.afterResourceFailure(11).progress());
    }

    @Test
    void explicitFailureDecisionOverridesFrozenActionWithoutChangingPaidRecipe() {
        var source = valid();
        source.putLong("last_progress_tick", 10);
        source.putInt("progress", 5);
        var definition = source.getCompound("definition");
        definition.putString("failure_action", "reset");
        var run = FrozenRecipeRun.read(source);

        var decreased = run.afterResourceFailure(11, RecipeFailureAction.DECREASE);

        assertEquals(4, decreased.progress());
        assertEquals(11, decreased.lastProgressTick());
        assertEquals(run.recipeId(), decreased.recipeId());
        assertEquals(run.randomSeed(), decreased.randomSeed());
        assertEquals(0, run.afterResourceFailure(11).progress());
    }

    @Test
    void preservesRandomSeedAcrossFrozenRunRecovery() {
        var source = valid();
        source.putInt("schema", 5);
        source.putLong("last_progress_tick", 1);
        var definition = source.getCompound("definition");
        definition.putLong("random_seed", Long.MAX_VALUE);
        source.putLong("random_seed", Long.MAX_VALUE);
        var run = FrozenRecipeRun.read(source);
        assertEquals(Long.MAX_VALUE, run.randomSeed());
        assertEquals(Long.MAX_VALUE, FrozenRecipeRun.read(run.save()).randomSeed());
    }

    @Test
    void freezesChanceResultsOnceAndPreservesThemAcrossPendingRecovery() {
        var source = valid();
        source.putInt("schema", 5);
        source.putLong("last_progress_tick", 1);
        source.putLong("random_seed", 7);
        var definition = source.getCompound("definition");
        definition.putLong("random_seed", 7);
        var output = definition.getList("outputs", Tag.TAG_COMPOUND).getCompound(0);
        output.putDouble("chance", 0.0D);
        var guaranteed = requirement("minecraft:emerald");
        guaranteed.putDouble("chance", 1.0D);
        definition.getList("outputs", Tag.TAG_COMPOUND).add(guaranteed);
        var run = FrozenRecipeRun.read(source);
        for (int tick = 2; tick <= run.duration() + 1; tick++) {
            run = run.advanced(tick);
        }
        run = run.finished();
        var saved = run.save();
        assertEquals(saved, FrozenRecipeRun.read(saved).save());
        var result = saved.getList("outputs", Tag.TAG_COMPOUND);
        assertEquals(1, result.size());
        assertEquals("minecraft:emerald", result.getCompound(0).getCompound("stack").getString("id"));
        assertFalse(result.getCompound(0).contains("chance"));
        saved.getList("outputs", Tag.TAG_COMPOUND).add(requirement("minecraft:emerald"));
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(saved));
    }

    @Test
    void rejectsFutureSchemaAndFields() {
        var root = valid();
        root.putInt("schema", 6);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(root));
        var other = valid();
        other.putBoolean("finish_generated", true);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(other));
    }

    @Test
    void rejectsPreviousSchemaThreeWithoutMigratingItsPaidStartupInputs() {
        var previous = valid();
        previous.putInt("schema", 3);
        previous.getCompound("definition").getList("inputs", Tag.TAG_COMPOUND).add(requirement("minecraft:dirt"));
        var original = previous.copy();
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(previous));
        assertEquals(original, previous);
    }

    @Test
    void paidDefinitionKeepsOutputsWithoutRequiringStartupItems() {
        var source = valid();
        var saved = FrozenRecipeRun.read(source).advanced(10).save();
        var restored = FrozenRecipeRun.read(saved);
        assertEquals(5, restored.save().getInt("schema"));
        assertTrue(restored.definition().getList("inputs", Tag.TAG_COMPOUND).isEmpty());
        assertEquals(source.getCompound("definition").get("outputs"), restored.definition().get("outputs"));
        assertEquals(saved, restored.save());
    }

    @Test
    void paidDefinitionRejectsResidualStartupItemDeclarations() {
        var inputs = valid();
        inputs.getCompound("definition").getList("inputs", Tag.TAG_COMPOUND).add(requirement("minecraft:dirt"));
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(inputs));
        for (var field : List
                .of("ingredient_arrays", "item_payments", "item_callbacks", "modifiers", "random_item_outputs")) {
            var source = valid();
            source.getCompound("definition").put(field, new ListTag());
            assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(source), field);
        }
    }

    @Test
    void paidParallelOutputsRejectTyposAndNonDoubleChanceBeforeSampling() {
        var source = valid();
        source.putInt("parallel_instances", 4);
        source.putInt("progress", 19);
        var row = source.getCompound("definition").getList("outputs", Tag.TAG_COMPOUND).getCompound(0);
        row.putBoolean("parallel_unaffecte", true);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(source));
        row.remove("parallel_unaffecte");
        row.putBoolean("parallel_unaffected", true);
        var fixed = FrozenRecipeRun.read(source).advanced(20).finished().save();
        assertEquals(2, fixed.getList("outputs", Tag.TAG_COMPOUND).getCompound(0).getLong("amount"));
        assertEquals(fixed, FrozenRecipeRun.read(fixed).save());
        row.remove("parallel_unaffected");
        row.putFloat("chance", 0);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(source));
        row.putDouble("chance", 0);
        var zero = FrozenRecipeRun.read(source).advanced(20).finished().save();
        assertTrue(zero.getList("outputs", Tag.TAG_COMPOUND).isEmpty());
        assertEquals(zero, FrozenRecipeRun.read(zero).save());
    }

    @Test
    void rejectsUnknownFieldsWithinPaidRowsAndStacks() {
        var source = valid();
        var definition = source.getCompound("definition");
        var stack = definition.getList("outputs", Tag.TAG_COMPOUND).getCompound(0).getCompound("stack");
        var fluid = new CompoundTag();
        fluid.putString("id", "minecraft:water");
        fluid.putInt("amount", 40);
        var fluids = new ListTag();
        fluids.add(fluid);
        definition.put("fluid_outputs", fluids);
        addHatch(source, HatchKind.FLUID_OUTPUT);
        var chemical = new CompoundTag();
        chemical.putString("chemical", "mekanism:oxygen");
        chemical.putLong("amount", 1);
        var outputs = new ListTag();
        outputs.add(chemical);
        var chemicals = new CompoundTag();
        chemicals.put("outputs", outputs);
        definition.put("chemicals", chemicals);
        addHatch(source, HatchKind.CHEMICAL_OUTPUT);
        var trigger = new CompoundTag();
        trigger.putString("resource", "item");
        trigger.putString("io", "output");
        trigger.putInt("tick", 2);
        trigger.putLong("amount", 1);
        trigger.put("item", stack.copy());
        var triggers = new ListTag();
        triggers.add(trigger);
        definition.put("triggered_resources", triggers);
        source.putInt("trigger_progress", 0);
        assertEquals(source, FrozenRecipeRun.read(source).save());
        for (var row : List.of(stack, fluid, chemical, trigger, trigger.getCompound("item"))) {
            row.putDouble("chanc", 0);
            assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(source));
            row.remove("chanc");
        }
    }

    @Test
    void rejectsLossyPaidQuantitiesAndAmbiguousFlags() {
        var source = valid();
        var row = source.getCompound("definition").getList("outputs", Tag.TAG_COMPOUND).getCompound(0);
        row.putDouble("amount", 1.5);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(source));
        row.putLong("amount", 9007199254740993L);
        row.putByte("ignore_output_check", (byte) 2);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(source));
        row.putBoolean("ignore_output_check", false);
        assertEquals(source, FrozenRecipeRun.read(source).save());
    }

    @Test
    void rejectsUnpaidOrFutureRunStages() {
        var root = valid();
        root.putBoolean("inputs_committed", false);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(root));
        var future = valid();
        future.putString("state", "OUTPUT_PENDING");
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(future));
    }

    @Test
    void checksProgressRangeAndTagTypes() {
        for (int value : new int[] { -1, 21 }) {
            var root = valid();
            root.putInt("progress", value);
            assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(root));
        }
        var fractional = valid();
        fractional.putDouble("progress", 0.5);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(fractional));
        var ok = valid();
        ok.putInt("progress", 4);
        assertEquals(4, FrozenRecipeRun.read(ok).progress());
    }

    @Test
    void checksDefinitionMachineAndDurationConsistency() {
        var machine = valid();
        machine.putString("machine", "mmcece:other");
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(machine));
        var duration = valid();
        duration.putInt("duration", 21);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(duration));
    }

    @Test
    void rejectsBadEpochOrUuidAndAcceptsFrozenEnergyCost() {
        var epoch = valid();
        epoch.putLong("definition_epoch", -1);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(epoch));
        var uuid = valid();
        uuid.putString("run_id", "not a uuid");
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(uuid));
        var requirement = valid();
        requirement.getCompound("definition").putLong("energy_per_tick", 1);
        addHatch(requirement, HatchKind.ENERGY_INPUT);
        assertEquals(1L, FrozenRecipeRun.read(requirement).save().getCompound("definition").getLong("energy_per_tick"));
    }

    @Test
    void preservesUnresolvedItemsWithoutDefaultingToAnotherRecipe() {
        var root = valid();
        root.getCompound("definition").getList("outputs", Tag.TAG_COMPOUND).getCompound(0).getCompound("stack")
                .putString("id", "temporarily_absent:resource");
        assertEquals(root, FrozenRecipeRun.read(root).save());
    }

    @Test
    void rejectsDuplicateOrMissingLogicalHatches() {
        var duplicate = valid();
        duplicate.getList("ports", Tag.TAG_COMPOUND).add(duplicate.getList("ports", Tag.TAG_COMPOUND).get(0).copy());
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(duplicate));
        var missing = valid();
        missing.remove("ports");
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(missing));
        assertEquals(HatchKind.ITEM_INPUT, FrozenRecipeRun.read(valid()).logicalHatches().get("in"));
    }
}
