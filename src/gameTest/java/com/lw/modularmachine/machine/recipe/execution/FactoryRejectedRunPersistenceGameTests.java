package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

/**
 * In-process NBT recovery only, not a JVM restart; synthetic paid fixtures
 * never execute.
 */
@GameTestHolder("mmcece_chemical_search_binding")
@PrefixGameTestTemplate(false)
public final class FactoryRejectedRunPersistenceGameTests {

    private FactoryRejectedRunPersistenceGameTests() {}

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "factory_rejected_run_persistence")
    public static void validAndRejectedNestedRunsSurviveFactorySaveAndReload(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, true);
        var factory = (FactoryControllerBlockEntity) ticket.owner();
        factory.threadConfiguration().initializeIfNeeded();
        var registries = helper.getLevel().registryAccess();
        var original = factory.saveWithoutMetadata(registries);
        String thread = factory.scheduler().channels().getFirst().threadId();
        var source = MachineRecipeBuilder
                .create(ResourceLocation.parse("mmcece_test:factory_rejected_persistence"), factory.structureMachineId(), 20)
                .itemInput(new ItemStack(Items.DIRT), 1).itemOutput(new ItemStack(Items.DIAMOND), 1).build(registries);
        var definition = MachineRecipeCompiler.compile(source);
        var valid = FrozenRecipeFactory.freeze(
                ResourceLocation.parse("mmcece_test:factory_rejected_persistence"),
                definition,
                StructureService.definitionEpoch(),
                registries,
                ticket.hatches(),
                helper.getLevel().getGameTime());
        var legacy = legacySchemaThree(valid, definition, registries);
        var rejectedLegacy = entry(legacy);
        rejectedLegacy.putString("original_marker", "preserve input-bearing old schema3 entry");
        var unsupported = valid.save();
        unsupported.putUUID("run_id", UUID.randomUUID());
        unsupported.putInt("schema", 99);
        var rejectedFuture = entry(unsupported);
        rejectedFuture.putString("original_marker", "preserve exact future entry");
        var rejected = List.of(rejectedLegacy, rejectedFuture);
        var set = new ListTag();
        set.add(entry(valid.save()));
        rejected.forEach(set::add);
        var savedThread = new CompoundTag();
        savedThread.putString("thread", thread);
        savedThread.put("set", set);
        var runs = new ListTag();
        runs.add(savedThread);
        var mixed = original.copy();
        mixed.put("runs", runs);
        try {
            factory.loadWithComponents(mixed, registries);
            assertMixed(helper, factory, thread, valid, rejected);
            var saved = factory.saveWithoutMetadata(registries);
            helper.assertTrue(
                    saved.getInt("mmcece_factory_schema") == 8,
                    "Nested run isolation changed the factory envelope schema");
            factory.loadWithComponents(saved, registries);
            assertMixed(helper, factory, thread, valid, rejected);

            var beforeOutputRemoval = factory.runSet(thread);
            helper.assertTrue(
                    factory.runState().removeRunSetIfSame(thread, beforeOutputRemoval),
                    "Valid batch removal rejected its current identity");
            var onlyRejected = factory.saveWithoutMetadata(registries);
            factory.loadWithComponents(onlyRejected, registries);
            helper.assertTrue(
                    factory.runSet(thread).runs().isEmpty() && factory.runSet(thread).hasRejectedEntries() && !factory.runState().beginRunStart(thread) && factory.scheduler().channel(thread).state() == FactoryThreadState.State.INVALID && rejected
                            .equals(factory.runSet(thread).rejectedEntries().stream().map(value -> value.payload()).toList()),
                    "Finishing valid runs lost rejected paid state or allowed it to restart");

            var opaque = mixed.copy();
            opaque.putInt("mmcece_factory_schema", 99);
            factory.loadWithComponents(opaque, registries);
            var preserved = factory.saveWithoutMetadata(registries);
            helper.assertTrue(
                    factory.runState().view().isEmpty() && preserved.getInt("mmcece_factory_schema") == 99 && opaque.get("runs").equals(preserved.get("runs")),
                    "An invalid factory envelope was partially executed or rewritten");
        } finally {
            // These are serialization fixtures, not newly authorized production starts.
            factory.loadWithComponents(original, registries);
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "factory_rejected_run_persistence")
    public static void ordinaryControllerPreservesOldSchemaThreePaidPayloadThroughSaveAndReload(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var controller = (MachineControllerBlockEntity) ticket.owner();
        var registries = helper.getLevel().registryAccess();
        var original = controller.saveWithoutMetadata(registries);
        var recipeId = ResourceLocation.parse("mmcece_test:ordinary_rejected_persistence");
        var source = MachineRecipeBuilder.create(recipeId, controller.structureMachineId(), 20)
                .itemInput(new ItemStack(Items.DIRT), 1).itemOutput(new ItemStack(Items.DIAMOND), 1).build(registries);
        var definition = MachineRecipeCompiler.compile(source);
        var current = FrozenRecipeFactory.freeze(
                recipeId,
                definition,
                StructureService.definitionEpoch(),
                registries,
                ticket.hatches(),
                helper.getLevel().getGameTime());
        var legacy = legacySchemaThree(current, definition, registries);
        var legacyData = original.getCompound("mmcece").copy();
        legacyData.putInt("schema", 2);
        legacyData.putLong("successful_transfers", 41);
        legacyData.put("run", legacy);
        var legacyRoot = original.copy();
        legacyRoot.put("mmcece", legacyData);
        var expected = legacyData.copy();
        try {
            controller.loadWithComponents(legacyRoot, registries);
            helper.assertTrue(
                    !controller.schemaSupported() && !controller.canCommitProduction() && controller.runningRecipe().isEmpty(),
                    "An old schema3 paid run became executable");
            legacy.getCompound("definition").getList("inputs", Tag.TAG_COMPOUND).clear();
            var saved = controller.saveWithoutMetadata(registries);
            helper.assertTrue(
                    saved.getCompound("mmcece").equals(expected) && controller.portableData(registries).getCompound("mmcece").equals(expected),
                    "Ordinary save or portable data dropped or rewrote the rejected input-bearing old run");
            controller.loadWithComponents(saved, registries);
            helper.assertTrue(
                    !controller.schemaSupported() && controller.runningRecipe().isEmpty() && controller.saveWithoutMetadata(registries).getCompound("mmcece").equals(expected),
                    "Ordinary in-process NBT reread lost the original rejected paid payload");

            var repaired = original.copy();
            var currentData = expected.copy();
            currentData.put("run", current.save());
            repaired.put("mmcece", currentData);
            controller.loadWithComponents(repaired, registries);
            helper.assertTrue(
                    controller.schemaSupported() && controller.runningRecipe().orElseThrow().runId().equals(current.runId()),
                    "Repair to a supported current-schema run did not clear the old rejection");
        } finally {
            controller.loadWithComponents(original, registries);
        }
        helper.succeed();
    }

    private static CompoundTag legacySchemaThree(FrozenRecipeRun current, MachineRecipe definition, HolderLookup.Provider registries) {
        var legacy = current.save();
        legacy.putInt("schema", 3);
        legacy.putUUID("run_id", UUID.randomUUID());
        // Schema3 stored the already-paid startup inputs in the executable definition.
        // Restore that old shape, rather than only relabelling an empty run4
        // definition.
        var inputs = new ListTag();
        for (var input : definition.inputs()) {
            var row = (CompoundTag) ItemAmount.CODEC
                    .encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), input).getOrThrow();
            row.remove("allocation");
            inputs.add(row);
        }
        legacy.getCompound("definition").put("inputs", inputs);
        return legacy;
    }

    private static void assertMixed(GameTestHelper helper, FactoryControllerBlockEntity factory, String thread, FrozenRecipeRun valid, List<CompoundTag> rejected) {
        var set = factory.runSet(thread);
        helper.assertTrue(
                set.runs().size() == 1 && set.runs().getFirst().runId().equals(valid.runId()) && set.runs().getFirst().save().equals(valid.save()) && set.rejectedEntries().stream().map(value -> value.payload()).toList().equals(rejected),
                "A rejected nested run discarded a valid sibling or changed the original rejected payload");
        helper.assertTrue(
                factory.scheduler().channel(thread).state() == FactoryThreadState.State.RUNNING,
                "The valid sibling was not restored to its owning thread");
        var saved = factory.saveWithoutMetadata(helper.getLevel().registryAccess());
        var entries = saved.getList("runs", Tag.TAG_COMPOUND).getCompound(0).getList("set", Tag.TAG_COMPOUND);
        helper.assertTrue(
                entries.size() == 1 + rejected.size(),
                "Factory save omitted the rejected sibling beside the valid run");
        for (int index = 0; index < rejected.size(); index++) {
            helper.assertTrue(
                    entries.getCompound(index + 1).equals(rejected.get(index)),
                    "Factory save rewrote a rejected legacy or future entry");
        }
    }

    private static CompoundTag entry(CompoundTag run) {
        var entry = new CompoundTag();
        entry.put("run", run);
        return entry;
    }
}
