package com.lw.modularmachine.menu;

import net.minecraft.world.item.ItemStack;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PlayerInventorySlotsTest {

    private record Range(int start, int end, boolean reverse) {}

    private final List<Range> moves = new ArrayList<>();

    // Routing does not dereference the stack. A null marker keeps these tests
    // independent of Minecraft registries.
    private PlayerInventorySlots.Mover capture(boolean result) {
        return (ItemStack stack, int start, int end, boolean reverse) -> {
            assertNull(stack);
            moves.add(new Range(start, end, reverse));
            return result;
        };
    }

    @ParameterizedTest
    @CsvSource({ "3, 2, 3, 39, true, true", "3, 3, 0, 3, false, false", "0, 0, 0, 0, false, false" })
    void machineSlotsSendToPlayerInReverseAndPlayerSlotsSendToMachine(int machineSlots, int index, int start, int end, boolean reverse, boolean accepted) {
        boolean result = PlayerInventorySlots
                .moveBetweenMachineAndPlayer(null, index, machineSlots, machineSlots + 36, capture(accepted));
        assertEquals(accepted, result);
        assertEquals(List.of(new Range(start, end, reverse)), moves);
    }

    @ParameterizedTest
    @CsvSource({ "0, 26, 27, 36, true", "0, 27, 0, 27, false", "3, 29, 30, 39, false", "3, 30, 3, 30, true" })
    void inventoryAndHotbarOffsetsFollowTheMachineSlots(int machineSlots, int index, int start, int end, boolean accepted) {
        boolean result = PlayerInventorySlots
                .moveBetweenInventoryAndHotbar(null, index, machineSlots, machineSlots + 36, capture(accepted));
        assertEquals(accepted, result);
        assertEquals(List.of(new Range(start, end, false)), moves);
    }
}
