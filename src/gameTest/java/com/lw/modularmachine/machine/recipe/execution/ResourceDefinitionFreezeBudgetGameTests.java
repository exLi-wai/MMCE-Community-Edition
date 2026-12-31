package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.controller.ControllerOwnership;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.chemical.ChemicalResourceExecution;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Native resource freezing yields before publishing a complete owned-field
 * replacement.
 */
@GameTestHolder("mmcece_startup_fluid_budgeted")
@PrefixGameTestTemplate(false)
public final class ResourceDefinitionFreezeBudgetGameTests {

    private static final int ROWS = 65;
    private static final String[] CHEMICAL_TABLES = { "inputs", "outputs", "per_tick", "per_tick_outputs" };
    private static final String[] KEYED_TABLES = { "essentia_input", "essentia_output", "starlight_input",
            "starlight_output" };
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_startup_fluid_budgeted");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:resource_definition_freeze");
    private static final ResourceLocation MODIFIER = ResourceLocation.parse("mmcece_test:resource_freeze_callback");
    private static final long SEED = 918273;

    private ResourceDefinitionFreezeBudgetGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void chemical_freeze_yields_per_row_and_publishes_only_complete_native_fields(GameTestHelper helper) {
        var original = chemicalDefinition(true);
        original.putString("unowned_marker", "preserve");
        var originalImage = original.copy();
        var synchronous = original.copy();
        RecipeResourceExecutionRegistry.freezeDefinition(synchronous, 3, helper.getLevel().registryAccess());
        helper.assertTrue(
                synchronous.equals(
                        legacyFreeze(
                                helper,
                                RecipeResourceDefinitions.CHEMICAL,
                                original,
                                data -> ChemicalResourceExecution.freeze().freeze(data, 3))),
                "Budgeted Chemical freezing differs from the old typed decode/freeze/encode pipeline");
        for (int slice : new int[] { 1, 7, 64 }) {
            var definition = original.copy();
            try (var freezing = RecipeResourceExecutionRegistry
                    .beginFreezeDefinition(definition, 3, helper.getLevel().registryAccess())) {
                helper.assertTrue(
                        !freezing.complete() && freezing.advance(0) == 0 && definition.equals(original),
                        "Constructing a resource freezer or zero work traversed the declaration or published fields");
                for (int visit = 0; visit < 64; visit++) {
                    helper.assertTrue(
                            freezing.advance(1) == 1 && !freezing.complete() && definition.getCompound("chemicals").equals(original.getCompound("chemicals")),
                            "A partially decoded Chemical table replaced the owned fields");
                }
                int total = 64 + finish(helper, freezing, slice);
                helper.assertTrue(
                        total > ROWS * 4 && definition.equals(synchronous) && freezing.advance(slice) == 0 && definition.getString("unowned_marker").equals("preserve"),
                        "Resource freezing changed synchronous values, repeated work or wrote another descriptor's field");
                assertChemicalAmounts(helper, definition, 3);
                helper.assertTrue(
                        !definition.getCompound("chemicals").contains("unknown_nested") && !definition.getCompound("chemicals").getList("inputs", Tag.TAG_COMPOUND).getCompound(0)
                                .contains("unknown_row"),
                        "A nonempty Chemical replacement retained fields omitted by its native codec");
            }
        }
        helper.assertTrue(original.equals(originalImage), "Freezing changed the caller's original prototype");
        var empty = new CompoundTag();
        var unknown = new CompoundTag();
        unknown.putString("unknown_nested", "preserve-empty");
        empty.put("chemicals", unknown);
        var emptyBefore = empty.copy();
        RecipeResourceExecutionRegistry.freezeDefinition(empty, 3, helper.getLevel().registryAccess());
        helper.assertTrue(
                empty.equals(emptyBefore),
                "An empty Chemical declaration stopped preserving its original native fields");
        var abandoned = RecipeResourceExecutionRegistry
                .beginFreezeDefinition(original.copy(), 3, helper.getLevel().registryAccess());
        abandoned.advance(1);
        abandoned.close();
        boolean refused = false;
        try {
            abandoned.advance(1);
        } catch (IllegalStateException expected) {
            refused = true;
        }
        helper.assertTrue(refused, "An abandoned resource-freeze continuation resumed");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void native_freeze_matches_legacy_codec_acceptance_and_canonical_fields(GameTestHelper helper) {
        var chemicalArrays = List.<Tag>of(
                new ByteArrayTag(new byte[0]),
                new IntArrayTag(new int[0]),
                new LongArrayTag(new long[0]),
                new ByteArrayTag(new byte[] { 1 }),
                new IntArrayTag(new int[] { 1 }),
                new LongArrayTag(new long[] { 1 }),
                StringTag.valueOf("wrong-list"));
        for (var value : chemicalArrays) {
            var definition = new CompoundTag();
            var chemicals = new CompoundTag();
            chemicals.put("inputs", value);
            definition.put("chemicals", chemicals);
            assertParity(
                    helper,
                    RecipeResourceDefinitions.CHEMICAL,
                    definition,
                    data -> ChemicalResourceExecution.freeze().freeze(data, 3));
        }
        var wrongRow = new ListTag();
        wrongRow.add(StringTag.valueOf("wrong-row"));
        var rowDefinition = new CompoundTag();
        var rowChemicals = new CompoundTag();
        rowChemicals.put("inputs", wrongRow);
        rowDefinition.put("chemicals", rowChemicals);
        assertParity(
                helper,
                RecipeResourceDefinitions.CHEMICAL,
                rowDefinition,
                data -> ChemicalResourceExecution.freeze().freeze(data, 3));
        for (boolean extraField : List.of(false, true)) {
            var wrapped = new CompoundTag();
            wrapped.put("", chemicalRow(7, "feed", false));
            if (extraField) {
                wrapped.putString("extra", "prevents-single-key-unwrapping");
            }
            var wrappedRows = new ListTag();
            wrappedRows.add(wrapped);
            var wrappedChemicals = new CompoundTag();
            wrappedChemicals.put("inputs", wrappedRows);
            var wrappedDefinition = new CompoundTag();
            wrappedDefinition.put("chemicals", wrappedChemicals);
            assertParity(
                    helper,
                    RecipeResourceDefinitions.CHEMICAL,
                    wrappedDefinition,
                    data -> ChemicalResourceExecution.freeze().freeze(data, 3));
        }
        var wrongRoot = new CompoundTag();
        wrongRoot.putString("chemicals", "wrong-compound");
        assertParity(
                helper,
                RecipeResourceDefinitions.CHEMICAL,
                wrongRoot,
                data -> ChemicalResourceExecution.freeze().freeze(data, 3));
        for (var type : List.of(RecipeResourceDefinitions.ESSENTIA, RecipeResourceDefinitions.STARLIGHT)) {
            String field = type.id().getPath() + "_input";
            for (int shape = 0; shape < 7; shape++) {
                var definition = new CompoundTag();
                var amounts = new CompoundTag();
                switch (shape) {
                    case 0 -> {
                        amounts.putLong("stone", 1);
                        amounts.putLong("minecraft:stone", 2);
                    }
                    case 1 -> amounts.putLong("minecraft:stone", 0);
                    case 2 -> amounts.putDouble("minecraft:stone", 1.5);
                    case 3 -> amounts.putDouble("minecraft:stone", 9.223372036854776E18);
                    case 4 -> amounts.putDouble("minecraft:stone", 1.0);
                    case 5 -> amounts.putLong("stone", 7);
                    default -> {}
                }
                definition.put(field, amounts);
                assertParity(helper, type, definition, data -> data.scaled(3));
            }
            var nonMap = new CompoundTag();
            nonMap.putString(field, "wrong-map");
            assertParity(helper, type, nonMap, data -> data.scaled(3));
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void chemical_freeze_preserves_each_table_overflow_and_completion_ignore_rules(GameTestHelper helper) {
        for (int category = 0; category < 4; category++) {
            var single = new CompoundTag();
            var tables = new CompoundTag();
            var rows = new ListTag();
            rows.add(chemicalRow(Long.MAX_VALUE, "feed", category == 1));
            tables.put(CHEMICAL_TABLES[category], rows);
            single.put("chemicals", tables);
            expectOverflow(helper, single, 2);
            var aggregate = new CompoundTag();
            var merged = new CompoundTag();
            var repeated = new ListTag();
            repeated.add(chemicalRow(Long.MAX_VALUE / 2, "feed", false));
            repeated.add(chemicalRow(Long.MAX_VALUE / 2, "feed", false));
            merged.put(CHEMICAL_TABLES[category], repeated);
            aggregate.put("chemicals", merged);
            expectOverflow(helper, aggregate, 2);
        }
        var ignored = new CompoundTag();
        var tables = new CompoundTag();
        var rows = new ListTag();
        rows.add(chemicalRow(Long.MAX_VALUE / 2, "feed", true));
        rows.add(chemicalRow(Long.MAX_VALUE / 2, "feed", true));
        tables.put("outputs", rows);
        ignored.put("chemicals", tables);
        try (var freezing = RecipeResourceExecutionRegistry
                .beginFreezeDefinition(ignored, 2, helper.getLevel().registryAccess())) {
            finish(helper, freezing, 1);
        }
        var frozen = ignored.getCompound("chemicals").getList("outputs", Tag.TAG_COMPOUND);
        helper.assertTrue(
                frozen.size() == 2 && frozen.getCompound(0).getLong("amount") == Long.MAX_VALUE - 1 && frozen.getCompound(1).getLong("amount") == Long.MAX_VALUE - 1,
                "Completion-ignore rows were aggregated or escaped their own instance scaling");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void keyed_freeze_yields_for_both_resource_maps_and_scales_each_key_once(GameTestHelper helper) {
        var original = new CompoundTag();
        for (String field : KEYED_TABLES) {
            var amounts = new CompoundTag();
            for (int key = 0; key < 64; key++) {
                amounts.putLong("mmcece_test:key_" + key, key + 1);
            }
            original.put(field, amounts);
        }
        original.putString("unowned_marker", "preserve");
        var before = original.copy();
        var synchronous = original.copy();
        RecipeResourceExecutionRegistry.freezeDefinition(synchronous, 3, helper.getLevel().registryAccess());
        var legacy = legacyFreeze(helper, RecipeResourceDefinitions.ESSENTIA, original, data -> data.scaled(3));
        legacy = legacyFreeze(helper, RecipeResourceDefinitions.STARLIGHT, legacy, data -> data.scaled(3));
        helper.assertTrue(
                synchronous.equals(legacy),
                "Budgeted Keyed freezing differs from the old typed decode/scale/encode pipeline");
        for (int slice : new int[] { 1, 7, 64 }) {
            var definition = original.copy();
            try (var freezing = RecipeResourceExecutionRegistry
                    .beginFreezeDefinition(definition, 3, helper.getLevel().registryAccess())) {
                helper.assertTrue(
                        freezing.advance(0) == 0 && definition.equals(original),
                        "Keyed freezing traversed resource maps without owner work");
                int work = finish(helper, freezing, slice);
                helper.assertTrue(
                        work > 64 * 4 && definition.equals(synchronous),
                        "Keyed maps ran as one unit or changed the synchronous native replacement");
            }
            for (String field : KEYED_TABLES) {
                // The native codec accepts a map but always writes routed rows.
                var rows = definition.getList(field, Tag.TAG_COMPOUND);
                var amounts = new HashMap<String, Long>();
                for (var tag : rows) {
                    var row = (CompoundTag) tag;
                    helper.assertTrue(row.getString("selector").isEmpty(), "Freezing assigned a selector to an unrouted key");
                    amounts.put(row.getString("key"), row.getLong("amount"));
                }
                helper.assertTrue(rows.size() == 64 && amounts.size() == 64, "Keyed freezing lost a distinct source key");
                for (int key = 0; key < 64; key++) {
                    helper.assertTrue(
                            amounts.getOrDefault("mmcece_test:key_" + key, 0L) == 3L * (key + 1),
                            "Keyed freezing skipped or repeated instance scaling");
                }
            }
        }
        helper.assertTrue(original.equals(before), "Keyed freezing changed its source prototype");
        for (String field : KEYED_TABLES) {
            var definition = new CompoundTag();
            var amounts = new CompoundTag();
            amounts.putLong("mmcece_test:overflow", Long.MAX_VALUE);
            definition.put(field, amounts);
            expectOverflow(helper, definition, 2);
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "resource_definition_freeze", timeoutTicks = 100)
    public static void frozen_start_keeps_one_identity_and_defers_callbacks_until_all_chemical_rows_freeze(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var json = JsonParser
                .parseString(
                        """
                                {"machine":"mmcece:test_startup_fluid_budgeted","duration":100,"parallelized":true,"random_seed":918273,"inputs":[],
                                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                                 "item_callbacks":[{"io":"output","row":0,"modifiers":["mmcece_test:resource_freeze_callback"]}]}
                                """)
                .getAsJsonObject();
        var chemicalJson = new JsonObject();
        for (int category = 0; category < CHEMICAL_TABLES.length; category++) {
            var rows = new JsonArray();
            for (int row = 0; row < ROWS; row++) {
                var value = new JsonObject();
                value.addProperty("chemical", "mekanism:hydrogen");
                value.addProperty("amount", row + 1);
                value.addProperty("selector", category % 2 == 0 ? "feed" : "product");
                value.addProperty("chance", row % 3 == 0 ? 0 : 0.5);
                if (category == 1 && row % 2 == 0) {
                    value.addProperty("ignore_output_check", true);
                }
                rows.add(value);
            }
            chemicalJson.add(CHEMICAL_TABLES[category], rows);
        }
        json.add("chemicals", chemicalJson);
        var definition = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(json, registries));
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        var before = MachineRecipe.CODEC.codec().encodeStart(ops, definition)
                .getOrThrow();
        var hatches = List.of(
                snapshot(helper, 1, "chemical_input_hatch_normal", "feed"),
                snapshot(helper, 3, "chemical_output_hatch_normal", "product"),
                snapshot(helper, 5, "item_output_bus_normal", ""));
        var context = new RecipeItemCallbacks.Context(
                helper.getLevel().dimension().location(),
                BlockPos.ZERO,
                MACHINE,
                RECIPE,
                false,
                Optional.empty(),
                helper.getLevel().getGameTime(),
                3,
                RecipeModifier.Io.OUTPUT,
                0,
                1,
                new ControllerOwnership(true, Optional.empty(), Optional.empty(), false));
        var callbacks = new AtomicInteger();
        RecipeItemCallbackService.registerModifier(MODIFIER, (callback, stack) -> {
            callbacks.incrementAndGet();
            return stack.copy();
        });
        try {
            try (var draft = FrozenRecipeFactory.beginPrepare(
                    RECIPE,
                    definition,
                    0,
                    registries,
                    hatches,
                    helper.getLevel().getGameTime(),
                    UpgradeSnapshot.identity(0),
                    InputGroup.SHARED,
                    3,
                    Map.of(),
                    context)) {
                var id = draft.runId();
                helper.assertTrue(
                        draft.advance(0) == 0 && callbacks.get() == 0 && draft.randomSeed() == SEED,
                        "Constructing a frozen start executed callbacks or changed its seed");
                int work = 0;
                while (!draft.complete() && work < 20_000) {
                    int used = draft.advance(1);
                    helper.assertTrue(
                            used == 1 && draft.runId().equals(id) && draft.randomSeed() == SEED,
                            "Frozen resource continuation reopened its allowance or regenerated identity");
                    work += used;
                    if (work < 200) {
                        helper.assertTrue(
                                callbacks.get() == 0 && !draft.complete(),
                                "A partial four-table Chemical freeze invoked the output callback");
                        expectNoRun(helper, draft);
                    }
                }
                helper.assertTrue(
                        draft.complete() && work > ROWS * 4 && callbacks.get() == 1,
                        "Frozen resource rows failed to resume or ran the output callback more than once");
                var start = draft.result();
                helper.assertTrue(
                        start.run().runId().equals(id) && start.run().randomSeed() == SEED && draft.advance(64) == 0 && callbacks.get() == 1,
                        "Reading a completed start regenerated its resource freeze or callback");
                var data = start.startupResources().get(RecipeResourceDefinitions.CHEMICAL);
                for (var table : List.of(data.inputs(), data.outputs(), data.perTick(), data.perTickOutputs())) {
                    helper.assertTrue(table.size() == ROWS, "Frozen startup resources lost Chemical rows");
                    for (int row = 0; row < ROWS; row++) {
                        helper.assertTrue(
                                table.get(row).amount() == 3L * (row + 1),
                                "Frozen Chemical startup data applied instances more than once");
                    }
                }
            }
        } finally {
            RecipeItemCallbackService.removeModifier(MODIFIER);
        }
        helper.assertTrue(
                before.equals(
                        MachineRecipe.CODEC.codec().encodeStart(ops, definition).getOrThrow()),
                "Frozen preparation modified the original compiled recipe");
        helper.succeed();
    }

    private static CompoundTag chemicalDefinition(boolean distinctSelectors) {
        var result = new CompoundTag();
        var tables = new CompoundTag();
        tables.putString("unknown_nested", "drop-nonempty");
        for (int category = 0; category < CHEMICAL_TABLES.length; category++) {
            var rows = new ListTag();
            for (int row = 0; row < ROWS; row++) {
                String selector = category % 2 == 0 ? "feed" : "product";
                if (distinctSelectors) {
                    selector = "row_" + row;
                }
                var value = chemicalRow(row + 1, selector, category == 1 && row % 2 == 0);
                value.putDouble("chance", row % 3 == 0 ? 0 : 0.5);
                value.putString("unknown_row", "drop-nonempty");
                rows.add(value);
            }
            tables.put(CHEMICAL_TABLES[category], rows);
        }
        result.put("chemicals", tables);
        return result;
    }

    private static CompoundTag chemicalRow(long amount, String selector, boolean ignore) {
        var row = new CompoundTag();
        row.putString("chemical", "mekanism:hydrogen");
        row.putLong("amount", amount);
        row.putString("selector", selector);
        if (ignore) {
            row.putBoolean("ignore_output_check", true);
        }
        return row;
    }

    private static void assertChemicalAmounts(GameTestHelper helper, CompoundTag definition, int instances) {
        var data = ChemicalRecipeData.CODEC.parse(NbtOps.INSTANCE, definition.getCompound("chemicals")).getOrThrow();
        for (var table : List.of(data.inputs(), data.outputs(), data.perTick(), data.perTickOutputs())) {
            helper.assertTrue(table.size() == ROWS, "Chemical freezing lost declaration rows");
            for (int row = 0; row < ROWS; row++) {
                helper.assertTrue(
                        table.get(row).amount() == (long) instances * (row + 1) && table.get(row).selector().equals("row_" + row) && table.get(row).chance() == (row % 3 == 0 ? 0 : 0.5),
                        "Chemical freezing changed row identity, chance or instance scaling");
            }
        }
    }

    private static int finish(GameTestHelper helper, RecipeResourceExecutionRegistry.DefinitionFreezing freezing, int slice) {
        int work = 0;
        int visits = 0;
        while (!freezing.complete() && visits++ < 20_000) {
            helper.assertTrue(freezing.advance(0) == 0, "Zero owner work resumed native resource freezing");
            int used = freezing.advance(slice);
            helper
                    .assertTrue(used > 0 && used <= slice, "Resource freezing reopened or failed to consume the owner allowance");
            work += used;
        }
        helper.assertTrue(freezing.complete(), "Resource definition freezing did not complete");
        return work;
    }

    private static void expectOverflow(GameTestHelper helper, CompoundTag definition, int instances) {
        var original = definition.copy();
        boolean overflow = false;
        try (var freezing = RecipeResourceExecutionRegistry
                .beginFreezeDefinition(definition, instances, helper.getLevel().registryAccess())) {
            helper.assertTrue(
                    freezing.advance(0) == 0 && definition.equals(original),
                    "Resource overflow was inspected before receiving owner work");
            finish(helper, freezing, 1);
        } catch (ArithmeticException expected) {
            overflow = true;
        }
        helper.assertTrue(
                overflow && definition.equals(original),
                "A failing resource freeze published partial fields or accepted an overflowing amount");
    }

    private static RecipeHatchSnapshot snapshot(GameTestHelper helper, int x, String path, String selector) {
        var relative = new BlockPos(x, 2, 2);
        helper.setBlock(relative, MachineRegistries.HATCHES.get(path).get());
        var hatch = (MachineHatchBlockEntity) helper.getBlockEntity(relative);
        return new RecipeHatchSnapshot("freeze_" + x, hatch.getBlockPos(), hatch, helper.getLevel(), selector, 0, 1, null);
    }

    private static void expectNoRun(GameTestHelper helper, FrozenRecipeFactory.Preparation draft) {
        boolean unavailable = false;
        try {
            draft.run();
        } catch (IllegalStateException expected) {
            unavailable = true;
        }
        helper.assertTrue(unavailable, "A partial resource freeze exposed a paid execution");
    }

    private record Attempt(boolean accepted, CompoundTag definition) {}

    private static Attempt attempt(Supplier<CompoundTag> freeze) {
        try {
            return new Attempt(true, freeze.get());
        } catch (GameTestAssertException failure) {
            throw failure;
        } catch (RuntimeException rejected) {
            return new Attempt(false, null);
        }
    }

    private static <D> void assertParity(GameTestHelper helper, RecipeResourceType<D> type, CompoundTag original, Function<D, D> transform) {
        var expected = attempt(() -> legacyFreeze(helper, type, original, transform));
        var actual = attempt(() -> {
            var definition = original.copy();
            try (var freezing = RecipeResourceExecutionRegistry
                    .beginFreezeDefinition(definition, 3, helper.getLevel().registryAccess())) {
                finish(helper, freezing, 1);
            }
            return definition;
        });
        helper.assertTrue(
                expected.accepted() == actual.accepted() && (!expected.accepted() || expected.definition().equals(actual.definition())),
                "Native resource freeze differs from the old typed codec for " + type.id() + ": " + original);
    }

    private static <D> CompoundTag legacyFreeze(GameTestHelper helper, RecipeResourceType<D> type, CompoundTag original, Function<D, D> transform) {
        var definition = original.copy();
        var ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var data = RecipeResourceDefinitions.decodeOwned(type, ops, definition).getOrThrow();
        if (!type.isEmpty(data)) {
            var frozen = transform.apply(data);
            var encoded = (CompoundTag) type.nativeCodec().codec().encodeStart(ops, frozen).getOrThrow();
            RecipeResourceDefinitions.fields(type).forEach(definition::remove);
            for (String field : encoded.getAllKeys()) {
                definition.put(field, encoded.get(field).copy());
            }
        }
        return definition;
    }
}
