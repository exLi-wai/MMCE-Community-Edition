package com.lw.modularmachine.machine.recipe.resource.chemical;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.machine.recipe.search.ChemicalOutputLayout;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChemicalAdmissionPlanningTest {

    private static final ResourceLocation OXYGEN = ResourceLocation.parse("mekanism:oxygen");

    private record Tank(String part, ChemicalResourceKey chemical, long amount, long capacity, String selector) implements ChemicalOutputLayout.Tank {}

    @Test
    void declarationScalingAndExactLayoutUseOneRemainingWorkSlice() {
        var rows = new ArrayList<ChemicalRequirement>();
        var tanks = new ArrayList<Tank>();
        for (int index = 0; index < 65; index++) {
            rows.add(new ChemicalRequirement(OXYGEN, 1, "product"));
            tanks.add(new Tank("part_" + index, null, 0, 2, "product"));
        }
        var data = new ChemicalRecipeData(
                List.of(), rows,
                List.of(new ChemicalRequirement(OXYGEN, 1)),
                List.of(new ChemicalRequirement(OXYGEN, 2)));
        try (var planning = new ChemicalAdmissionPlanning(data, 2, new ChemicalOutputLayout(9, tanks))) {
            assertEquals(RecipeResourcePlanning.Status.PENDING, planning.status());
            for (int work = 0; work < 67; work++) {
                assertEquals(0, planning.advance(0).workUsed());
                assertEquals(1, planning.advance(1).workUsed());
                assertEquals(RecipeResourcePlanning.Status.PENDING, planning.status(),
                        "Row scaling cannot publish output authority before the exact tank plan");
            }
            int visits = 0;
            while (planning.status() == RecipeResourcePlanning.Status.PENDING && visits++ < 3000) {
                var result = planning.advance(1);
                assertTrue(result.workUsed() <= 1);
                assertEquals(planning.status(), result.status());
            }
            assertEquals(RecipeResourcePlanning.Status.READY, planning.status());
            assertEquals(0, planning.advance(1).workUsed());
            assertTrue(tanks.stream().allMatch(tank -> tank.amount() == 0), "Admission changes no tank contents");
        }
    }

    @Test
    void completionFilteringRetainsLongAmountsAndExactSelectors() {
        long amount = 5_000_000_000L;
        var required = new ChemicalRequirement(OXYGEN, amount, "product");
        var probabilistic = new ChemicalRequirement(OXYGEN, Long.MAX_VALUE, "chance", 0.5, false);
        var ignored = new ChemicalRequirement(OXYGEN, Long.MAX_VALUE, "overflow", 1, true);
        var data = new ChemicalRecipeData(List.of(), List.of(required, probabilistic, ignored), List.of());
        for (boolean matchingSelector : List.of(true, false)) {
            var tanks = List.of(new Tank("out", null, 0, amount * 2, matchingSelector ? "product" : ""));
            try (var planning = new ChemicalAdmissionPlanning(data, 2, new ChemicalOutputLayout(11, tanks))) {
                var progress = planning.advance(10000);
                assertTrue(progress.workUsed() <= 10000);
                assertEquals(matchingSelector ? RecipeResourcePlanning.Status.READY : RecipeResourcePlanning.Status.REJECTED,
                        progress.status());
            }
        }
    }

    @Test
    void zeroChanceTickOverflowIsCheckedOnlyWhenItsRowReceivesWork() {
        var first = new ChemicalRequirement(OXYGEN, 1, "first");
        var overflow = new ChemicalRequirement(OXYGEN, Long.MAX_VALUE, "overflow", 0);
        for (boolean input : List.of(true, false)) {
            var data = new ChemicalRecipeData(List.of(), List.of(), input ? List.of(first, overflow) : List.of(first),
                    input ? List.of() : List.of(overflow));
            try (var planning = new ChemicalAdmissionPlanning(data, 2, new ChemicalOutputLayout(3, List.of()))) {
                assertEquals(0, planning.advance(0).workUsed());
                assertEquals(1, planning.advance(1).workUsed());
                assertEquals(RecipeResourcePlanning.Status.PENDING, planning.status());
                assertThrows(ArithmeticException.class, () -> planning.advance(1));
            }
        }
    }

    @Test
    void emptyPlanningIsReadyAndCloseEndsPendingContinuation() {
        var empty = new ChemicalAdmissionPlanning(ChemicalRecipeData.NONE, 1, new ChemicalOutputLayout(1, List.of()));
        assertEquals(RecipeResourcePlanning.Status.READY, empty.status());
        assertEquals(0, empty.advance(0).workUsed());
        assertThrows(IllegalArgumentException.class, () -> empty.advance(-1));
        empty.close();
        empty.close();
        assertThrows(IllegalStateException.class, () -> empty.advance(1));

        var data = new ChemicalRecipeData(List.of(), List.of(new ChemicalRequirement(OXYGEN, 1)), List.of());
        var pending = new ChemicalAdmissionPlanning(data, 1, new ChemicalOutputLayout(2, List.of()));
        assertEquals(1, pending.advance(1).workUsed());
        pending.close();
        assertThrows(IllegalStateException.class, () -> pending.advance(0));
    }
}
