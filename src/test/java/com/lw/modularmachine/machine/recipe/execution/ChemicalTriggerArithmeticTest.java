package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ChemicalTriggerArithmeticTest {

    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");

    @Test
    void chemicalCategoriesAndIgnoredRowsShareOneWorkWithoutCombiningIndependentStages() {
        var rows = new ArrayList<ChemicalRequirement>();
        for (int index = 0; index < 65; index++) {
            rows.add(new ChemicalRequirement(HYDROGEN, index == 64 ? Long.MAX_VALUE / 7 + 1 : 1, "s" + index));
        }
        var outputs = new ArrayList<>(rows);
        outputs.add(new ChemicalRequirement(HYDROGEN, Long.MAX_VALUE / 3 + 1, "ignored", 1, true));
        var data = new ChemicalRecipeData(rows, outputs, rows, rows);
        for (boolean aggregate : List.of(true, false)) {
            int work = 0;
            try (var cursor = new ChemicalTransactions.ArithmeticCursor(data, 128, aggregate)) {
                assertEquals(0, cursor.advance(0));
                assertFalse(cursor.complete());
                assertThrows(IllegalStateException.class, cursor::maximum);
                while (!cursor.complete() && work < 2000) {
                    assertEquals(0, cursor.advance(0));
                    assertEquals(1, cursor.advance(1));
                    work++;
                }
                assertTrue(cursor.complete());
                assertTrue(work > 65 * 4 * 2, "Every row and exact-key total must use the owner's work");
                assertEquals(aggregate ? 2 : 6, cursor.maximum());
                assertEquals(0, cursor.advance(1));
            }
            assertEquals(Long.MAX_VALUE / 7 + 1, data.inputs().getLast().amount());
            assertEquals(Long.MAX_VALUE / 3 + 1, data.outputs().getLast().amount());
        }
    }

    @Test
    void chemicalExactSelectorTotalsAndClosedPartialStateCannotBeBypassed() {
        long amount = Long.MAX_VALUE / 4;
        var data = new ChemicalRecipeData(
                List.of(
                        new ChemicalRequirement(HYDROGEN, amount, "same"),
                        new ChemicalRequirement(HYDROGEN, amount, "same"),
                        new ChemicalRequirement(HYDROGEN, Long.MAX_VALUE / 2, "other")),
                List.of(new ChemicalRequirement(HYDROGEN, Long.MAX_VALUE / 2, "same")),
                List.of(),
                List.of());
        var cursor = new ChemicalTransactions.ArithmeticCursor(data, 128, true);
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(-1));
        assertEquals(1, cursor.advance(1));
        assertThrows(IllegalStateException.class, cursor::maximum);
        cursor.close();
        cursor.close();
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(1));
        assertThrows(IllegalStateException.class, cursor::maximum);
        try (var complete = new ChemicalTransactions.ArithmeticCursor(data, 128, true)) {
            complete.advance(1000);
            assertEquals(2, complete.maximum(), "Selectors and Start/Finish categories have separate totals");
        }
        try (var zero = new ChemicalTransactions.ArithmeticCursor(data, 0, true)) {
            assertFalse(zero.complete(), "A zero limit cannot skip declaration validation");
            assertEquals(0, zero.advance(0));
            assertTrue(zero.advance(1000) > 0);
            assertEquals(0, zero.maximum());
        }
    }

    @Test
    void admissionAndFreezingMapSourceTicksDirectlyToTheFinalDuration() {
        for (int preview : List.of(99, 1)) {
            var source = new TriggeredResourceData(
                    List.of(trigger(1, Long.MAX_VALUE, ""), trigger(50, Long.MAX_VALUE, ""), trigger(99, Long.MAX_VALUE, "")));
            var timing = RecipeTriggeredResources.Timing.capture(source, 100, preview);
            var rows = new ListTag();
            var projected = new ArrayList<TriggeredResourceData.Row>();
            for (int tick : preview == 1 ? List.of(1, 1, 1) : List.of(1, 50, 99)) {
                var row = new CompoundTag();
                row.putInt("tick", tick);
                rows.add(row);
                projected.add(trigger(tick, Long.MAX_VALUE, ""));
            }
            var definition = new CompoundTag();
            definition.putInt("duration", preview);
            definition.put("triggered_resources", rows);
            var upgrades = new UpgradeSnapshot(0, 1, preview == 1 ? 1 : 2, preview == 1 ? 100 : 1, 1, 1, 1, 1);
            try (
                    var arithmetic = new RecipeTriggeredResources.ArithmeticCursor(
                            new TriggeredResourceData(projected),
                            ChemicalRecipeData.NONE,
                            List.of(),
                            List.of(),
                            "",
                            preview,
                            1,
                            true,
                            upgrades,
                            timing);
                    var freeze = new FrozenRecipeFactory.UpgradeCursor(definition, upgrades, timing)) {
                while (!arithmetic.complete()) {
                    arithmetic.advance(1);
                }
                assertEquals(1, arithmetic.maximum(), "Distinct final ticks must not share a long bound");
                while (!freeze.complete()) {
                    freeze.advance(1);
                }
            }
            assertEquals(preview == 1 ? 100 : 50, definition.getInt("duration"));
            assertEquals(1, rows.getCompound(0).getInt("tick"));
            assertEquals(preview == 1 ? 50 : 25, rows.getCompound(1).getInt("tick"));
            assertEquals(preview == 1 ? 99 : 50, rows.getCompound(2).getInt("tick"));
        }
    }

    @Test
    void triggerBoundsMergeUpgradedPositionsAndNativeTickAmountsBeforeCapping() {
        long amount = Long.MAX_VALUE / 3;
        var triggers = new TriggeredResourceData(List.of(trigger(1, amount, "feed"), trigger(2, amount, "feed")));
        var chemicals = new ChemicalRecipeData(
                List.of(),
                List.of(),
                List.of(new ChemicalRequirement(HYDROGEN, 1, "feed")),
                List.of());
        for (boolean fast : List.of(false, true)) {
            var upgrades = new UpgradeSnapshot(0, 128, fast ? 100 : 1, 1, 1, 1, 1, 1);
            try (var cursor = cursor(triggers, chemicals, 128, upgrades)) {
                assertEquals(0, cursor.advance(0));
                assertThrows(IllegalStateException.class, cursor::maximum);
                while (!cursor.complete()) {
                    assertEquals(1, cursor.advance(1));
                }
                assertEquals(fast ? 1 : 2, cursor.maximum());
            }
        }
        var overflowing = new TriggeredResourceData(
                List.of(trigger(1, Long.MAX_VALUE / 2, "feed"), trigger(1, Long.MAX_VALUE / 2, "feed")));
        var normal = new ChemicalRecipeData(
                List.of(),
                List.of(),
                List.of(new ChemicalRequirement(HYDROGEN, 2, "feed")),
                List.of());
        try (var cursor = cursor(overflowing, normal, 128, UpgradeSnapshot.identity(0))) {
            cursor.advance(1000);
            assertEquals(0, cursor.maximum(), "BigInteger sums above long cannot wrap into an affordable event");
        }
    }

    @Test
    void everyEventNormalMergeAndBoundConsumesTheSameRemainingWork() {
        var triggerRows = new ArrayList<TriggeredResourceData.Row>();
        var normalRows = new ArrayList<ChemicalRequirement>();
        for (int index = 0; index < 65; index++) {
            triggerRows.add(trigger(index + 1, 1, "t" + index));
            normalRows.add(new ChemicalRequirement(HYDROGEN, 1, "n" + index));
        }
        var triggers = new TriggeredResourceData(triggerRows);
        var chemicals = new ChemicalRecipeData(List.of(), List.of(), normalRows, List.of());
        int work = 0;
        try (var cursor = cursor(triggers, chemicals, 128, UpgradeSnapshot.identity(0))) {
            while (!cursor.complete() && work < 20_000) {
                assertEquals(0, cursor.advance(0));
                assertEquals(1, cursor.advance(1));
                work++;
            }
            assertTrue(cursor.complete());
            assertTrue(work > 65 * 65 * 2, "An event cannot merge or bound its full native table as one work");
            assertEquals(128, cursor.maximum());
            assertEquals(0, cursor.advance(1));
        }
    }

    @Test
    void triggerArithmeticFailureReturnsZeroOnlyAfterReceivingWork() {
        var triggers = new TriggeredResourceData(List.of(trigger(1, 1, "feed")));
        var slow = new UpgradeSnapshot(0, 128, 1, Integer.MAX_VALUE, 1, 1, 1, 1);
        assertEquals(10000, slow.durationFor(100));
        try (var cursor = new RecipeTriggeredResources.ArithmeticCursor(
                triggers,
                ChemicalRecipeData.NONE,
                List.of(),
                List.of(),
                "",
                Integer.MAX_VALUE,
                128,
                true,
                slow)) {
            assertFalse(cursor.complete());
            assertEquals(0, cursor.advance(0));
            assertEquals(1, cursor.advance(1));
            assertTrue(cursor.complete());
            assertEquals(0, cursor.maximum());
            assertEquals(0, cursor.advance(1));
        }
    }

    @Test
    void emptyAndClosedTriggerCursorsNeverResumeOrExposePartialBounds() {
        var empty = cursor(TriggeredResourceData.NONE, ChemicalRecipeData.NONE, 128, UpgradeSnapshot.identity(0));
        assertTrue(empty.complete());
        assertEquals(128, empty.maximum());
        assertEquals(0, empty.advance(0));
        assertEquals(0, empty.advance(1));
        empty.close();
        assertThrows(IllegalStateException.class, empty::maximum);
        var partial = cursor(
                new TriggeredResourceData(List.of(trigger(1, 1, "feed"))),
                ChemicalRecipeData.NONE,
                128,
                UpgradeSnapshot.identity(0));
        assertEquals(1, partial.advance(1));
        partial.close();
        partial.close();
        assertFalse(partial.complete());
        assertThrows(IllegalArgumentException.class, () -> partial.advance(0));
        assertThrows(IllegalStateException.class, partial::maximum);
    }

    private static RecipeTriggeredResources.ArithmeticCursor cursor(TriggeredResourceData triggers, ChemicalRecipeData chemicals, int limit, UpgradeSnapshot upgrades) {
        return new RecipeTriggeredResources.ArithmeticCursor(
                triggers,
                chemicals,
                List.of(),
                List.of(),
                "",
                100,
                limit,
                true,
                upgrades);
    }

    private static TriggeredResourceData.Row trigger(int tick, long amount, String selector) {
        return new TriggeredResourceData.Row(
                "chemical",
                RecipeModifier.Io.INPUT,
                tick,
                false,
                amount,
                1,
                selector,
                Optional.empty(),
                Optional.empty(),
                Optional.of(HYDROGEN),
                false,
                "exact");
    }
}
