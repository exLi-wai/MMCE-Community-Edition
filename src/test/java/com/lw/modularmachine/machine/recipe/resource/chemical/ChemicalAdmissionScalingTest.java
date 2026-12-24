package com.lw.modularmachine.machine.recipe.resource.chemical;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ChemicalAdmissionScalingTest {

    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");

    @Test
    void allFourTablesRetainTheirRowsAndUseOnlyTheRemainingWork() {
        var rows = new ArrayList<ChemicalRequirement>();
        for (int index = 0; index < 65; index++) {
            rows.add(new ChemicalRequirement(HYDROGEN, index + 1, "row_" + index, index % 2 == 0 ? 0 : 0.5));
        }
        var data = new ChemicalRecipeData(rows, rows, rows, rows);
        try (var scaling = new ChemicalAdmissionScaling(data, 3)) {
            for (int work = 0; work < 264; work++) {
                assertEquals(0, scaling.advance(0).workUsed());
                assertEquals(RecipeResourcePlanning.Status.PENDING, scaling.status());
                assertEquals(1, scaling.advance(1).workUsed());
            }
            assertEquals(RecipeResourcePlanning.Status.READY, scaling.status());
            assertEquals(0, scaling.advance(1).workUsed());
            for (var category : List.of(data.inputs(), data.outputs(), data.perTick(), data.perTickOutputs())) {
                assertEquals(rows, category, "Admission checks cannot overwrite the original frozen-source declaration");
            }
        }
    }

    @Test
    void rowOverflowFollowsOriginalInputOutputAndTickOrderIncludingIgnoredOrZeroChanceRows() {
        var ordinary = List.of(new ChemicalRequirement(HYDROGEN, 1));
        for (int category = 0; category < 4; category++) {
            var overflow = List.of(new ChemicalRequirement(HYDROGEN, Long.MAX_VALUE, "overflow", 0, category == 1));
            var data = data(category, overflow, ordinary);
            var scaling = new ChemicalAdmissionScaling(data, 2);
            assertEquals(category * 2, scaling.advance(category * 2).workUsed());
            assertEquals(RecipeResourcePlanning.Status.PENDING, scaling.status());
            assertThrows(ArithmeticException.class, () -> scaling.advance(1));
            assertThrows(IllegalStateException.class, () -> scaling.advance(0));
            scaling.close();
        }
    }

    @Test
    void scaledSameKeyTotalsStillRejectOverflowButSelectorsAndCompletionOverflowRemainIndependent() {
        long amount = Long.MAX_VALUE / 3;
        var repeated = List.of(new ChemicalRequirement(HYDROGEN, amount), new ChemicalRequirement(HYDROGEN, amount));
        var separate = List.of(new ChemicalRequirement(HYDROGEN, amount, "one"), new ChemicalRequirement(HYDROGEN, amount, "two"));
        for (int category = 0; category < 4; category++) {
            try (var scaling = new ChemicalAdmissionScaling(data(category, repeated, List.of()), 2)) {
                assertThrows(ArithmeticException.class, () -> scaling.advance(100));
            }
            try (var scaling = new ChemicalAdmissionScaling(data(category, separate, List.of()), 2)) {
                assertEquals(RecipeResourcePlanning.Status.READY, scaling.advance(100).status());
            }
        }
        var ignored = List.of(new ChemicalRequirement(HYDROGEN, amount, "", 1, true),
                new ChemicalRequirement(HYDROGEN, amount, "", 1, true));
        try (var scaling = new ChemicalAdmissionScaling(data(1, ignored, List.of()), 2)) {
            assertEquals(RecipeResourcePlanning.Status.READY, scaling.advance(100).status());
        }
    }

    @Test
    void inputPlanningCapturesFreshAuthorityOnlyAfterAllFourTablesComplete() {
        var rows = List.of(new ChemicalRequirement(HYDROGEN, 1, "feed", 0));
        var data = new ChemicalRecipeData(rows, rows, rows, rows);
        var captures = new AtomicInteger();
        try (var planning = new ChemicalAdmissionInputPlanning(() -> {
            captures.incrementAndGet();
            throw new ExpectedCapture();
        }, data, 2)) {
            assertEquals(0, planning.advance(0).workUsed());
            for (int step = 0; step < 8; step++) {
                assertEquals(1, planning.advance(1).workUsed());
                assertEquals(0, captures.get());
                assertEquals(RecipeResourcePlanning.Status.PENDING, planning.status());
            }
            assertThrows(ExpectedCapture.class, () -> planning.advance(1));
            assertEquals(1, captures.get());
            assertThrows(IllegalStateException.class, () -> planning.advance(0));
        }
    }

    @Test
    void closeReleasesPartialScalingAndCannotRestartItsUncheckedRows() {
        var data = new ChemicalRecipeData(List.of(new ChemicalRequirement(HYDROGEN, 1)), List.of(), List.of());
        var scaling = new ChemicalAdmissionScaling(data, 2);
        assertThrows(IllegalArgumentException.class, () -> scaling.advance(-1));
        assertEquals(1, scaling.advance(1).workUsed());
        scaling.close();
        scaling.close();
        assertThrows(IllegalStateException.class, () -> scaling.advance(1));
        assertThrows(IllegalArgumentException.class, () -> new ChemicalAdmissionScaling(data, 0));
        try (var empty = new ChemicalAdmissionScaling(ChemicalRecipeData.NONE, 1)) {
            assertEquals(RecipeResourcePlanning.Status.READY, empty.status());
            assertEquals(0, empty.advance(0).workUsed());
        }
    }

    private static ChemicalRecipeData data(int category, List<ChemicalRequirement> selected, List<ChemicalRequirement> other) {
        return new ChemicalRecipeData(category == 0 ? selected : other, category == 1 ? selected : other,
                category == 2 ? selected : other, category == 3 ? selected : other);
    }

    private static final class ExpectedCapture extends RuntimeException {}
}
