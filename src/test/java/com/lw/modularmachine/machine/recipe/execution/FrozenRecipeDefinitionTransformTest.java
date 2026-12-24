package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FrozenRecipeDefinitionTransformTest {

    private static final List<String> FIELDS = List.of(
            "inputs", "fluid_inputs", "fluid_outputs", "fluid_per_tick_inputs", "fluid_per_tick_outputs");

    @Test
    void upgradesChargeEachTriggerAndFluidInputBeforePublishingTheirLaterFields() {
        var source = definition();
        var definition = source.copy();
        var upgrades = new UpgradeSnapshot(4, 128, 3, 2, 3, 2, 3, 2);
        int work = 0;
        try (var cursor = new FrozenRecipeFactory.UpgradeCursor(definition, upgrades)) {
            assertEquals(0, cursor.advance(0));
            assertEquals(source, definition);
            assertEquals(1, cursor.advance(1));
            work++;
            assertEquals(100, definition.getInt("duration"), "Header fields follow the original trigger remapping order");
            for (int index = 0; index < 65; index++) {
                assertEquals(0, cursor.advance(0));
                assertEquals(1, cursor.advance(1));
                work++;
                assertEquals((int) (((long) (index + 1) * 67 + 99) / 100),
                        definition.getList("triggered_resources", Tag.TAG_COMPOUND).getCompound(index).getInt("tick"));
                assertEquals(100, definition.getInt("duration"));
            }
            while (!cursor.complete() && work < 1000) {
                assertEquals(0, cursor.advance(0));
                assertEquals(1, cursor.advance(1));
                work++;
            }
            assertTrue(cursor.complete());
            assertEquals(132, work, "Each trigger and fluid input receives its own owner work");
            assertEquals(0, cursor.advance(1));
        }
        assertEquals(67, definition.getInt("duration"));
        assertEquals(26, definition.getLong("energy_per_tick"));
        assertEquals(19, definition.getLong("energy_output_per_tick"), "Input cost upgrades do not modify FE production");
        assertEquals(8, definition.getCompound("fluid_per_tick").getInt("amount"));
        for (int index = 0; index < 65; index++) {
            var row = definition.getList("fluid_per_tick_inputs", Tag.TAG_COMPOUND).getCompound(index);
            assertEquals(((index + 1) * 3 + 1) / 2, row.getInt("amount"));
            assertEquals(index % 7 == 0, row.getBoolean("parallel_unaffected"));
        }
        assertEquals(source.get("fluid_per_tick_outputs"), definition.get("fluid_per_tick_outputs"));
        assertEquals(100, source.getInt("duration"));
        assertEquals(source, definition(), "Detached upgrades never mutate the original declaration");
    }

    @Test
    void nativeScalingPreservesRowOrderFixedRowsRangesAndLongValuesUnderOneWork() {
        var source = definition();
        var definition = source.copy();
        int work = 0;
        try (var cursor = new FrozenRecipeFactory.ScaleCursor(definition, 3)) {
            assertEquals(0, cursor.advance(0));
            assertEquals(source, definition);
            while (!cursor.complete() && work < 1000) {
                assertEquals(0, cursor.advance(0));
                assertEquals(1, cursor.advance(1));
                work++;
            }
            assertTrue(cursor.complete());
            assertEquals(392, work, "Five native row tables and the trigger table share the original allowance");
            assertEquals(0, cursor.advance(1));
        }
        assertEquals(51, definition.getLong("energy_per_tick"));
        assertEquals(57, definition.getLong("energy_output_per_tick"));
        assertEquals(15, definition.getCompound("fluid_per_tick").getInt("amount"));
        for (String field : FIELDS) {
            for (int index = 0; index < 65; index++) {
                var before = source.getList(field, Tag.TAG_COMPOUND).getCompound(index);
                var after = definition.getList(field, Tag.TAG_COMPOUND).getCompound(index);
                if (index % 7 == 0) {
                    assertEquals(before, after, "A fixed row was scaled: " + field + "/" + index);
                } else {
                    assertEquals(before.getLong("amount") * 3, after.getLong("amount"));
                    if (field.equals("inputs")) {
                        assertEquals(6, after.getLong("min_amount"));
                        assertEquals(after.getLong("amount"), after.getLong("max_amount"));
                    } else {
                        assertTrue(after.contains("amount", Tag.TAG_INT), "Fluid rows retain the int representation");
                    }
                }
                assertEquals(before.getString("selector"), after.getString("selector"));
            }
        }
        for (int index = 0; index < 65; index++) {
            var before = source.getList("triggered_resources", Tag.TAG_COMPOUND).getCompound(index);
            var after = definition.getList("triggered_resources", Tag.TAG_COMPOUND).getCompound(index);
            assertEquals(before.getLong("amount") * (index % 7 == 0 ? 1 : 3), after.getLong("amount"));
            assertEquals(before.getInt("tick"), after.getInt("tick"));
        }
        assertEquals(source, definition());
    }

    @Test
    void laterFluidOverflowCannotBeSkippedOrChargedBeforeItsRow() {
        var definition = new CompoundTag();
        var rows = new ListTag();
        rows.add(amount(1));
        rows.add(amount(Integer.MAX_VALUE));
        definition.put("fluid_inputs", rows);
        try (var cursor = new FrozenRecipeFactory.ScaleCursor(definition, 2)) {
            assertEquals(0, cursor.advance(0));
            assertEquals(1, cursor.advance(1));
            assertEquals(1, rows.getCompound(0).getInt("amount"));
            assertEquals(1, cursor.advance(1));
            assertEquals(2, rows.getCompound(0).getInt("amount"));
            assertEquals(Integer.MAX_VALUE, rows.getCompound(1).getInt("amount"));
            assertEquals(0, cursor.advance(0));
            assertThrows(ArithmeticException.class, () -> cursor.advance(1));
            assertEquals(Integer.MAX_VALUE, rows.getCompound(1).getInt("amount"));
        }
        var triggerDefinition = new CompoundTag();
        var trigger = amount(Integer.MAX_VALUE);
        trigger.putString("resource", "fluid");
        var triggers = new ListTag();
        triggers.add(trigger);
        triggerDefinition.put("triggered_resources", triggers);
        try (var cursor = new FrozenRecipeFactory.ScaleCursor(triggerDefinition, 2)) {
            assertEquals(1, cursor.advance(1));
            assertThrows(ArithmeticException.class, () -> cursor.advance(1));
            assertEquals(Integer.MAX_VALUE, trigger.getLong("amount"));
        }
    }

    @Test
    void identityScalingAndClosedCursorsDoNotResumeOrRetainMutableWork() {
        var definition = definition();
        var before = definition.copy();
        var scale = new FrozenRecipeFactory.ScaleCursor(definition, 1);
        assertTrue(scale.complete());
        assertEquals(0, scale.advance(0));
        assertEquals(0, scale.advance(1));
        assertEquals(before, definition);
        scale.close();
        scale.close();
        assertFalse(scale.complete());
        assertThrows(IllegalArgumentException.class, () -> scale.advance(1));
        assertThrows(IllegalArgumentException.class, () -> new FrozenRecipeFactory.ScaleCursor(definition, 0));
        var upgrade = new FrozenRecipeFactory.UpgradeCursor(definition, UpgradeSnapshot.identity(0));
        assertThrows(IllegalArgumentException.class, () -> upgrade.advance(-1));
        assertEquals(1, upgrade.advance(1));
        upgrade.close();
        assertThrows(IllegalArgumentException.class, () -> upgrade.advance(0));
        assertEquals(before, definition, "Closing early cannot finish the remaining trigger/header transformations");
    }

    private static CompoundTag definition() {
        var definition = new CompoundTag();
        definition.putInt("duration", 100);
        definition.putLong("energy_per_tick", 17);
        definition.putLong("energy_output_per_tick", 19);
        definition.put("fluid_per_tick", amount(5));
        for (String field : FIELDS) {
            var rows = new ListTag();
            for (int index = 0; index < 65; index++) {
                var row = amount(field.equals("inputs") ? 3_000_000_000L + index : index + 1);
                row.putString("selector", "group_" + index);
                row.putBoolean("parallel_unaffected", index % 7 == 0);
                if (field.equals("inputs")) {
                    row.putLong("min_amount", 2);
                    row.putLong("max_amount", row.getLong("amount") + 7);
                }
                rows.add(row);
            }
            definition.put(field, rows);
        }
        var triggers = new ListTag();
        for (int index = 0; index < 65; index++) {
            var row = amount(index + 1);
            row.putString("resource", switch (index % 3) {
                case 0 -> "fluid";
                case 1 -> "item";
                default -> "chemical";
            });
            row.putInt("tick", index + 1);
            row.putBoolean("parallel_unaffected", index % 7 == 0);
            triggers.add(row);
        }
        definition.put("triggered_resources", triggers);
        return definition;
    }

    private static CompoundTag amount(long amount) {
        var row = new CompoundTag();
        row.putLong("amount", amount);
        return row;
    }
}
