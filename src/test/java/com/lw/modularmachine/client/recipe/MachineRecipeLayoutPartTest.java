package com.lw.modularmachine.client.recipe;

import com.lw.modularmachine.client.recipe.MachineRecipeLayout.Kind;
import com.lw.modularmachine.client.recipe.MachineRecipeLayout.Part;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MachineRecipeLayoutPartTest {

    @Test
    void bothSidesUseNativeSlotsForItemsFluidsAndChemicals() {
        for (boolean input : new boolean[] { true, false }) {
            var nativeSlots = EnumSet.noneOf(Kind.class);
            for (var kind : Kind.values()) {
                if (new Part(kind, input, 1, 4, 18).ingredientSlot()) {
                    nativeSlots.add(kind);
                }
            }
            assertEquals(EnumSet.of(Kind.ITEM, Kind.FLUID, Kind.CHEMICAL), nativeSlots);
        }
    }
}
