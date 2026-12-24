package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeModifier.Io;
import com.lw.modularmachine.api.recipe.RecipeModifier.Operation;
import com.lw.modularmachine.api.recipe.RecipeModifier.Target;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.WorldPoolRecipeData;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.mojang.serialization.JsonOps;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@GameTestHolder("mmcece_magic_modifiers")
@PrefixGameTestTemplate(false)
public final class MagicRecipeModifierGameTests {

    private static CompoundTag frozenOutputFixture() {
        var definition = new CompoundTag();
        definition.putString("type", MachineRecipe.TYPE_ID);
        definition.putString("machine", "mmcece:test");
        definition.putInt("duration", 20);
        definition.putString("failure_action", "still");
        definition.putBoolean("parallelized", true);
        definition.put("inputs", new ListTag());
        definition.put("outputs", new ListTag());
        var run = new CompoundTag();
        run.putInt("schema", 5);
        run.putUUID("run_id", new UUID(1, 2));
        run.putString("machine", "mmcece:test");
        run.putString("recipe", "mmcece:magic_output_fence");
        run.putInt("duration", 20);
        run.putInt("progress", 0);
        run.putString("state", "RUNNING");
        run.putBoolean("inputs_committed", true);
        run.putLong("definition_epoch", 5);
        run.putLong("last_progress_tick", -1);
        run.putLong("random_seed", 0);
        run.put("definition", definition);
        run.put("ports", new ListTag());
        return run;
    }

    @GameTest(template = "empty16", timeoutTicks = 20)
    public static void manaAndLifeEssenceTickOutputFencesSurviveRollbackAndNbtRecovery(GameTestHelper helper) {
        for (var field : new String[] { "mana_output_per_tick", "life_essence_output_per_tick" }) {
            for (boolean canonicalRows : new boolean[] { false, true }) {
                var source = frozenOutputFixture();
                if (canonicalRows) {
                    var row = new CompoundTag();
                    row.putLong("amount", 7);
                    row.putString("selector", "result");
                    var rows = new ListTag();
                    rows.add(row);
                    source.getCompound("definition").put(field, rows);
                    var selectors = new CompoundTag();
                    selectors.putString("magic_out", "result");
                    source.put("component_selectors", selectors);
                } else {
                    source.getCompound("definition").putLong(field, 7);
                }
                source.putInt("resource_output_progress", 0);
                var started = FrozenRecipeRun.read(source);
                assertTrue(started.canEmitTickOutputs());
                var advanced = started.advanced(1).advanced(2);
                assertEquals(2, advanced.tickOutputProgress());
                for (var action : new RecipeFailureAction[] { RecipeFailureAction.DECREASE, RecipeFailureAction.RESET }) {
                    var rolledBack = advanced.afterResourceFailure(3, action);
                    var saved = rolledBack.save();
                    assertEquals(2, saved.getInt("resource_output_progress"));
                    var restored = FrozenRecipeRun.read(saved);
                    assertEquals(saved, restored.save());
                    assertTrue(!restored.canEmitTickOutputs());
                    long tick = 4;
                    while (restored.progress() < 2) {
                        assertTrue(!restored.canEmitTickOutputs());
                        restored = restored.advanced(tick++);
                    }
                    assertTrue(restored.canEmitTickOutputs());
                    assertEquals(3, FrozenRecipeRun.read(restored.advanced(tick).save()).tickOutputProgress());
                }
                var missingFence = advanced.save();
                missingFence.remove("resource_output_progress");
                assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(missingFence));
            }
        }
        helper.succeed();
    }

    private static RecipeModifier rule(Target target, Io io, Operation operation, double value) {
        return new RecipeModifier(target, io, operation, value, false);
    }

    private static MachineRecipeDeclaration source(RecipeResources resources, List<RecipeModifier> rules) {
        return new MachineRecipeDeclaration(
                ResourceLocation.parse("test:magic"),
                0,
                20,
                resources,
                Optional.empty(),
                Optional.empty(),
                0,
                RecipeSelectors.NONE,
                RecipeExecutionOptions.NONE,
                RecipeScriptOptions.NONE,
                IngredientArrayData.NONE,
                TriggeredResourceData.NONE,
                rules,
                false);
    }

    private static MachineRecipe compile(MachineRecipeDeclaration source, List<RecipeModifier> inherited) {
        return MachineRecipeCompiler
                .compile(source, inherited, false, new MachineRecipeCompiler.Defaults(true, RecipeFailureAction.STILL));
    }

    private static void verify_eachScalarPhaseUsesTheOriginalAmountAndKeepsItsSelector() {
        var data = new BufferedAmountRecipeData(
                List.of(new BufferedAmountRecipeData.Amount(10, "start")),
                List.of(new BufferedAmountRecipeData.Amount(20, "finish")),
                List.of(new BufferedAmountRecipeData.Amount(3, "tick_in")),
                List.of(new BufferedAmountRecipeData.Amount(4, "tick_out")));
        for (var type : List.of(RecipeResourceDefinitions.MANA, RecipeResourceDefinitions.LIFE_ESSENCE)) {
            var target = type == RecipeResourceDefinitions.MANA ? Target.MANA : Target.LIFE_ESSENCE;
            var declaration = source(
                    new RecipeResources(List.of(new RecipeResources.Entry<>(type, data))),
                    List.of(rule(target, Io.INPUT, Operation.MULTIPLY, 2)));
            var inherited = List.of(rule(target, Io.INPUT, Operation.ADD, 5), rule(target, Io.OUTPUT, Operation.MULTIPLY, 3));
            var template = new RecipeModifierTemplate(declaration, inherited, null);
            var effective = template
                    .resolve(List.of(), false, new MachineRecipeCompiler.Defaults(true, RecipeFailureAction.STILL));
            var result = effective.resourceData().get(type);
            assertEquals(30, result.input());
            assertEquals(16, result.inputPerTick());
            assertEquals(60, result.output());
            assertEquals(12, result.outputPerTick());
            assertEquals("tick_in", result.perTickInputs().getFirst().selector());
            assertEquals("finish", result.outputs().getFirst().selector());
            assertEquals(
                    result,
                    template.resolve(List.of(), false, new MachineRecipeCompiler.Defaults(true, RecipeFailureAction.STILL))
                            .resourceData().get(type));
            assertEquals(10, data.input());
            assertEquals(90, result.scaled(3).input());
        }
    }

    private static void verify_keyedRowsAreModifiedBeforeAggregationWithoutLosingRouting() {
        var key = ResourceLocation.parse("test:aspect");
        var data = new KeyedAmountRecipeData(
                List.of(new KeyedAmountRecipeData.Amount(key, 5, "a"), new KeyedAmountRecipeData.Amount(key, 7, "b")),
                List.of(new KeyedAmountRecipeData.Amount(key, 11, "out")));
        for (var type : List.of(RecipeResourceDefinitions.ESSENTIA, RecipeResourceDefinitions.STARLIGHT)) {
            var target = type == RecipeResourceDefinitions.ESSENTIA ? Target.ESSENTIA : Target.STARLIGHT;
            var declaration = source(
                    new RecipeResources(List.of(new RecipeResources.Entry<>(type, data))),
                    List.of(rule(target, Io.INPUT, Operation.ADD, 2)));
            var result = compile(declaration, List.of()).resourceData().get(type);
            assertEquals(16, result.input().get(key));
            assertEquals(List.of("a", "b"), result.inputRows().stream().map(KeyedAmountRecipeData.Amount::selector).toList());
            assertEquals(11, result.output().get(key));
        }
    }

    private static void verify_auraChangesOnlyExistingQuantitiesAndKeepsWorldCoverageAndLimits() {
        var world = new WorldPoolRecipeData(
                Optional.empty(),
                Optional.of(new WorldPoolRecipeData.Claim("test", 7, true, 3, 123)));
        var resources = new RecipeResources(
                List.of(
                        new RecipeResources.Entry<>(RecipeResourceDefinitions.AURA, new BufferedAmountRecipeData(5, 0)),
                        new RecipeResources.Entry<>(RecipeResourceDefinitions.AURA_WORLD, world)));
        var result = compile(
                source(
                        resources,
                        List.of(
                                rule(Target.AURA, Io.INPUT, Operation.MULTIPLY, 2),
                                rule(Target.AURA, Io.OUTPUT, Operation.ADD, 3))),
                List.of()).resourceData();
        assertEquals(10, result.get(RecipeResourceDefinitions.AURA).input());
        assertEquals(0, result.get(RecipeResourceDefinitions.AURA).output());
        assertEquals(
                new WorldPoolRecipeData.Claim("test", 10, true, 3, 123),
                result.get(RecipeResourceDefinitions.AURA_WORLD).output().orElseThrow());
        assertTrue(result.get(RecipeResourceDefinitions.MANA).inputs().isEmpty());
    }

    private static void verify_exactLongAmountsRoundOnceAndInvalidResultsFailBeforePayment() {
        var data = new BufferedAmountRecipeData(9_007_199_254_740_993L, 1);
        var resources = new RecipeResources(List.of(new RecipeResources.Entry<>(RecipeResourceDefinitions.MANA, data)));
        var declaration = source(resources, List.of(rule(Target.MANA, Io.INPUT, Operation.ADD, 1)));
        assertEquals(
                9_007_199_254_740_994L,
                compile(declaration, List.of()).resourceData().get(RecipeResourceDefinitions.MANA).input());
        assertThrows(
                ArithmeticException.class,
                () -> compile(declaration, List.of(rule(Target.MANA, Io.INPUT, Operation.MULTIPLY, Long.MAX_VALUE))));
        assertThrows(
                IllegalArgumentException.class,
                () -> compile(declaration, List.of(rule(Target.MANA, Io.INPUT, Operation.MULTIPLY, 0))));
    }

    private static void verify_newTargetsRoundTripAsNamesAndRejectChanceModifiers() {
        for (var target : List.of(Target.MANA, Target.LIFE_ESSENCE, Target.ESSENTIA, Target.AURA, Target.STARLIGHT)) {
            var rule = rule(target, Io.INPUT, Operation.MULTIPLY, 0.5);
            assertEquals(
                    rule,
                    RecipeModifier.CODEC
                            .parse(JsonOps.INSTANCE, RecipeModifier.CODEC.encodeStart(JsonOps.INSTANCE, rule).getOrThrow())
                            .getOrThrow());
            assertThrows(IllegalArgumentException.class, () -> new RecipeModifier(target, Io.OUTPUT, Operation.ADD, 1, true));
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 20)
    public static void eachScalarPhaseUsesTheOriginalAmountAndKeepsItsSelector(GameTestHelper helper) {
        verify_eachScalarPhaseUsesTheOriginalAmountAndKeepsItsSelector();
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 20)
    public static void keyedRowsAreModifiedBeforeAggregationWithoutLosingRouting(GameTestHelper helper) {
        verify_keyedRowsAreModifiedBeforeAggregationWithoutLosingRouting();
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 20)
    public static void auraChangesOnlyExistingQuantitiesAndKeepsWorldCoverageAndLimits(GameTestHelper helper) {
        verify_auraChangesOnlyExistingQuantitiesAndKeepsWorldCoverageAndLimits();
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 20)
    public static void exactLongAmountsRoundOnceAndInvalidResultsFailBeforePayment(GameTestHelper helper) {
        verify_exactLongAmountsRoundOnceAndInvalidResultsFailBeforePayment();
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 20)
    public static void newTargetsRoundTripAsNamesAndRejectChanceModifiers(GameTestHelper helper) {
        verify_newTargetsRoundTripAsNamesAndRejectChanceModifiers();
        helper.succeed();
    }

    private static void assertEquals(Object expected, Object actual) {
        boolean equal = expected instanceof Number first && actual instanceof Number second ? first.longValue() == second.longValue() : Objects.equals(expected, actual);
        if (!equal) {
            throw new AssertionError("Expected " + expected + " but got " + actual);
        }
    }

    private static void assertTrue(boolean condition) {
        if (!condition) {
            throw new AssertionError("Expected true");
        }
    }

    private static void assertThrows(Class<? extends Throwable> type, Runnable action) {
        try {
            action.run();
        } catch (Throwable failure) {
            if (type.isInstance(failure)) {
                return;
            }
            throw new AssertionError("Expected " + type.getName(), failure);
        }
        throw new AssertionError("Expected " + type.getName());
    }
}
