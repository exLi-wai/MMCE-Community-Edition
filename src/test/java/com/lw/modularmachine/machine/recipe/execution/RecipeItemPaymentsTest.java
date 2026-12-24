package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.ItemPaymentData;

import net.minecraft.nbt.NbtOps;

import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecipeItemPaymentsTest {

    @Test
    void toolOperationsKeepDamageAndBreakExactlyAtTheBoundary() {
        assertEquals(36, RecipeItemPayments.toolCapacity(3, 100, 90, 6));
        assertEquals(new RecipeItemPayments.ToolDamage(3, 96), RecipeItemPayments.toolDamage(3, 100, 90, 1, 6));
        assertEquals(new RecipeItemPayments.ToolDamage(2, 0), RecipeItemPayments.toolDamage(3, 100, 90, 2, 6));
        assertEquals(new RecipeItemPayments.ToolDamage(1, 0), RecipeItemPayments.toolDamage(3, 100, 90, 19, 6));
        assertEquals(new RecipeItemPayments.ToolDamage(0, 0), RecipeItemPayments.toolDamage(3, 100, 90, 36, 6));
        assertThrows(IllegalArgumentException.class, () -> RecipeItemPayments.toolDamage(3, 100, 90, 37, 6));
    }

    @Test
    void hugeParallelToolOperationsUseExactLongArithmetic() {
        long operations = Math.multiplyExact((long) Integer.MAX_VALUE, Integer.MAX_VALUE);
        assertEquals(operations, RecipeItemPayments.toolCapacity(Integer.MAX_VALUE, Integer.MAX_VALUE, 0, 1));
        assertEquals(
                new RecipeItemPayments.ToolDamage(0, 0),
                RecipeItemPayments.toolDamage(Integer.MAX_VALUE, Integer.MAX_VALUE, 0, operations, 1));
        assertEquals(
                new RecipeItemPayments.ToolDamage(1, Integer.MAX_VALUE - 1),
                RecipeItemPayments.toolDamage(Integer.MAX_VALUE, Integer.MAX_VALUE, 0, operations - 1, 1));
    }

    @Test
    void jointOrdinaryCapacityLeavesEnoughItemsForOrderedToolDamage() {
        assertEquals(1, RecipeItemPayments.minimumToolItems(3, 10, 0, new long[] { 1 }, new int[] { 1 }));
        assertEquals(2, RecipeItemPayments.minimumToolItems(3, 10, 0, new long[] { 11 }, new int[] { 1 }));
        assertEquals(2, RecipeItemPayments.minimumToolItems(3, 10, 0, new long[] { 2, 1 }, new int[] { 6, 1 }));
        assertEquals(1, RecipeItemPayments.ordinaryCapacity(3, 2));
        assertEquals(0, RecipeItemPayments.ordinaryCapacity(1, 1));
        assertThrows(IllegalArgumentException.class, () -> RecipeItemPayments.ordinaryCapacity(1, 2));
    }

    @Test
    void toolMetadataRoundTrips() {
        var data = new ItemPaymentData(List.of(new ItemPaymentData.Tool(2, 9)));
        var encoded = ItemPaymentData.CODEC.encodeStart(JsonOps.INSTANCE, data).getOrThrow();
        assertEquals(data, ItemPaymentData.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
        var nbt = ItemPaymentData.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        assertEquals(data, ItemPaymentData.CODEC.parse(NbtOps.INSTANCE, nbt).getOrThrow());
        assertTrue(data.isTool(2));
        assertFalse(data.isTool(1));
    }

    @Test
    void malformedPaymentStateCannotCreateFreeTools() {
        assertThrows(IllegalArgumentException.class, () -> new ItemPaymentData.Tool(0, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ItemPaymentData(List.of(new ItemPaymentData.Tool(0, 1), new ItemPaymentData.Tool(0, 2))));
        assertThrows(IllegalArgumentException.class, () -> RecipeItemPayments.toolCapacity(1, 100, 100, 1));
    }
}
