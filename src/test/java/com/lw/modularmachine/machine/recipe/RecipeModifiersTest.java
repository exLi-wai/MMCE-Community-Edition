package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeModifier.Io;
import com.lw.modularmachine.api.recipe.RecipeModifier.Operation;
import com.lw.modularmachine.api.recipe.RecipeModifier.Target;
import com.lw.modularmachine.machine.recipe.execution.RecipeIngredientArrayResolution;

import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.JavaOps;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeModifiersTest {

    private static RecipeModifier energy(Operation operation, double value) {
        return new RecipeModifier(Target.ENERGY, Io.INPUT, operation, value, false);
    }

    @Test
    void compressedEqualityHandlesSplitPeriodsAndNestedBlocksWithoutExpansion() {
        var a = energy(Operation.ADD, 1);
        var b = energy(Operation.ADD, 2);
        var pair = List.of(a, b);
        var billionPairs = ModifierSequence.repeat(pair, 1_000_000_000);
        var rotated = ModifierSequence.concat(List.of(a), ModifierSequence.repeat(List.of(b, a), 999_999_999), List.of(b));
        var nested = ModifierSequence.repeat(ModifierSequence.concat(pair, pair, pair, pair), 250_000_000);
        assertEquals(billionPairs, rotated);
        assertEquals(rotated, nested);
        assertEquals(nested, billionPairs);
        assertEquals(billionPairs.hashCode(), nested.hashCode());
        var single = ModifierSequence.repeat(List.of(a), Integer.MAX_VALUE);
        assertEquals(
                single,
                ModifierSequence.concat(ModifierSequence.repeat(List.of(a, a), Integer.MAX_VALUE / 2), List.of(a)));
    }

    @Test
    void compressedEqualityChecksRuleValuesDespiteHashCollisions() {
        var a = energy(Operation.ADD, 1);
        var b = energy(Operation.ADD, Double.longBitsToDouble(Double.doubleToLongBits(1) ^ 0x100000001L));
        assertEquals(a.hashCode(), b.hashCode());
        var prefix = ModifierSequence.repeat(List.of(a), 1_000_000_000);
        var first = ModifierSequence.concat(prefix, List.of(a, b));
        var second = ModifierSequence.concat(prefix, List.of(b, a));
        assertEquals(first.hashCode(), second.hashCode());
        assertNotEquals(first, second);
        assertNotEquals(second, first);
    }

    @Test
    void probabilityRoundsOnlyAtTheFinalDoubleBoundary() {
        var factor = new RecipeModifier(Target.ITEM, Io.INPUT, Operation.MULTIPLY, 0.001, true);
        assertEquals(
                1e-321,
                new RecipeModifiers(ModifierSequence.repeat(List.of(factor), 107)).chance(Target.ITEM, Io.INPUT, 1));
        assertEquals(
                0,
                new RecipeModifiers(ModifierSequence.repeat(List.of(factor), 108)).chance(Target.ITEM, Io.INPUT, 1));
        assertEquals(0, RecipeModifiers.selectedChance(1e-200, 1e-200));
        var subtract = new RecipeModifier(Target.ITEM, Io.INPUT, Operation.ADD, -1e-17, true);
        assertEquals(1, new RecipeModifiers(List.of(subtract)).chance(Target.ITEM, Io.INPUT, 1));
    }

    @Test
    void roundsOnceAfterTheDurationRatioEvenJustBelowAHalf() {
        // These finite decimal factors multiply to 1 - 10^-60.
        var factors = new ArrayList<RecipeModifier>();
        for (double value : new double[] { 0.434794151, 0.464968011, 0.357457803, 0.182892901, 2.41000241, 4.50849963,
                6.96341191 }) {
            factors.add(energy(Operation.MULTIPLY, value));
        }
        assertEquals(1, new RecipeModifiers(List.of()).amount(Target.ENERGY, Io.INPUT, 3, 0, Long.MAX_VALUE, 1, 6));
        for (var rules : List.of(factors, factors.reversed())) {
            assertEquals(0, new RecipeModifiers(rules).amount(Target.ENERGY, Io.INPUT, 3, 0, Long.MAX_VALUE, 1, 6));
        }
    }

    @Test
    void preservesLongBasesAndChecksOnlyTheFinalRange() {
        var half = energy(Operation.MULTIPLY, 0.5);
        var twice = energy(Operation.MULTIPLY, 2);
        var large = ModifierSequence.repeat(List.of(twice), 1_000_000_000);
        var small = ModifierSequence.repeat(List.of(half), 1_000_000_000);
        var cancelled = new RecipeModifiers(ModifierSequence.concat(large, small));
        assertEquals(Long.MAX_VALUE, cancelled.amount(Target.ENERGY, Io.INPUT, Long.MAX_VALUE, 1, Long.MAX_VALUE));
        assertEquals(0, new RecipeModifiers(small).amount(Target.ENERGY, Io.INPUT, Long.MAX_VALUE, 0, Long.MAX_VALUE));
        assertThrows(
                IllegalArgumentException.class,
                () -> new RecipeModifiers(small).amount(Target.ENERGY, Io.INPUT, 1, 1, 10));
        assertThrows(
                ArithmeticException.class,
                () -> new RecipeModifiers(large).amount(Target.ENERGY, Io.INPUT, 1, 0, Long.MAX_VALUE));
        assertEquals(0, new RecipeModifiers(large).amount(Target.ENERGY, Io.INPUT, 0, 0, Long.MAX_VALUE));
        var overflow = new RecipeModifiers(List.of(energy(Operation.ADD, 0.5)));
        assertThrows(
                ArithmeticException.class,
                () -> overflow.amount(Target.ENERGY, Io.INPUT, Long.MAX_VALUE, 0, Long.MAX_VALUE));
    }

    @Test
    void nestedRepetitionsSumBeforeMultiplicationAndZeroCancelsNegativeSums() {
        var pair = ModifierSequence.concat(
                ModifierSequence.repeat(List.of(energy(Operation.ADD, -0.25), energy(Operation.MULTIPLY, 0.5)), 2),
                List.of(energy(Operation.MULTIPLY, 4)));
        var nested = new RecipeModifiers(ModifierSequence.repeat(pair, 601));
        assertEquals(700, nested.amount(Target.ENERGY, Io.INPUT, 1000, 0, Long.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> nested.amount(Target.ENERGY, Io.INPUT, 300, 0, Long.MAX_VALUE));
        var zero = energy(Operation.MULTIPLY, 0);
        var negative = energy(Operation.ADD, -1);
        var large = energy(Operation.MULTIPLY, Double.MAX_VALUE);
        for (var rules : List.of(List.of(negative, large, zero), List.of(zero, large, negative))) {
            assertEquals(0, new RecipeModifiers(rules).amount(Target.ENERGY, Io.INPUT, 0, 0, Long.MAX_VALUE));
        }
    }

    @Test
    void preservesProbabilityPrecisionAndSeparatesAmountAndIo() {
        var factor = new RecipeModifier(Target.ITEM, Io.OUTPUT, Operation.MULTIPLY, 0.99999, true);
        var rules = new RecipeModifiers(ModifierSequence.repeat(List.of(factor), 129));
        var expected = new BigDecimal("0.99999").pow(129).multiply(new BigDecimal("0.75"));
        assertEquals(expected.doubleValue(), rules.chance(Target.ITEM, Io.OUTPUT, 0.75));
        assertEquals(0.75, rules.chance(Target.ITEM, Io.INPUT, 0.75));
        assertEquals(1000, rules.amount(Target.ITEM, Io.OUTPUT, 1000, 1, Long.MAX_VALUE));
        var tiny = new RecipeModifier(Target.ITEM, Io.OUTPUT, Operation.MULTIPLY, Double.MIN_VALUE, true);
        assertEquals(Double.MIN_VALUE, new RecipeModifiers(List.of(tiny)).chance(Target.ITEM, Io.OUTPUT, 1));
        var huge = new RecipeModifier(Target.ITEM, Io.OUTPUT, Operation.MULTIPLY, Double.MAX_VALUE, true);
        var maximum = new RecipeModifiers(ModifierSequence.repeat(List.of(huge), Integer.MAX_VALUE));
        assertEquals(1, maximum.chance(Target.ITEM, Io.OUTPUT, 0.5));
        assertEquals(0, maximum.chance(Target.ITEM, Io.OUTPUT, 0));
    }

    @Test
    void composesGroupAndChoiceBeforeAmplifyingAnyRemainder() {
        for (Target target : List.of(Target.ITEM, Target.FLUID, Target.CHEMICAL)) {
            var modifiers = new RecipeModifiers(
                    List.of(
                            new RecipeModifier(target, Io.INPUT, Operation.ADD, -0.02, true),
                            new RecipeModifier(target, Io.INPUT, Operation.MULTIPLY, 1e18, true)));
            assertEquals(0, modifiers.groupChance(target, 0.1, 0.2));
            assertEquals(0.02, new RecipeModifiers(List.of()).groupChance(target, 0.1, 0.2));
            assertEquals(0.02, RecipeModifiers.selectedChance(0.1, 0.2));
            assertEquals(0.02, RecipeModifiers.selectedChance(1, 0.02));
        }
    }

    @Test
    void strictDecimalCodecRejectsLossAndPreservesOrdinaryDecimalValues() {
        var row = new HashMap<String, Object>(
                Map.of("target", "energy", "io", "input", "operation", "add", "value", new BigDecimal("0.100")));
        assertEquals(0.1, RecipeModifier.CODEC.parse(JavaOps.INSTANCE, row).getOrThrow().value());
        for (String invalid : List.of("0.49999999999999999", "9007199254740993", "-1e-400", "1e-400", "1e999999999")) {
            row.put("value", new BigDecimal(invalid));
            assertTrue(RecipeModifier.CODEC.parse(JavaOps.INSTANCE, row).error().isPresent());
        }
    }

    @Test
    void onlySelectedCatalystsContributeChanceRules() {
        var choice = new IngredientArrayData.Choice(
                "chemical",
                Optional.empty(),
                Optional.empty(),
                Optional.of(ResourceLocation.parse("test:gas")),
                100,
                0.2,
                Optional.empty(),
                List.of());
        var rules = List.of(
                new RecipeModifier(Target.CHEMICAL, Io.INPUT, Operation.ADD, -0.02, true),
                new RecipeModifier(Target.CHEMICAL, Io.INPUT, Operation.MULTIPLY, 1e18, true));
        var group = new IngredientArrayData.Group(List.of(choice), 0.1, false, "", true, List.of(), rules);
        var groups = new IngredientArrayData(List.of(group));
        var selected = new RecipeModifiers(RecipeIngredientArrayResolution.selectedRules(groups, new int[] { 0 }));
        var skipped = new RecipeModifiers(RecipeIngredientArrayResolution.selectedRules(groups, new int[] { -1 }));
        assertEquals(0, selected.groupChance(Target.CHEMICAL, group.chance(), choice.chance()));
        assertEquals(0.02, skipped.groupChance(Target.CHEMICAL, group.chance(), choice.chance()));
    }

    @Test
    void modifierCodecPreservesDoubleNbtAndExactLongQuantityBases() {
        var ops = NbtOps.INSTANCE;
        var value = energy(Operation.ADD, -0.1);
        var saved = RecipeModifier.CODEC.encodeStart(ops, value).getOrThrow();
        assertEquals(value, RecipeModifier.CODEC.parse(ops, saved).getOrThrow());
        assertEquals(
                9007199254740993L,
                new RecipeModifiers(List.of(value)).amount(Target.ENERGY, Io.INPUT, 9007199254740993L, 0, Long.MAX_VALUE));
    }
}
