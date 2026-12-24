package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ChemicalOutputLayoutTest {

    private static final ResourceLocation OXYGEN = ResourceLocation.parse("mekanism:oxygen");

    private record Tank(String part, ChemicalResourceKey chemical, long amount, long capacity, String selector) implements ChemicalOutputLayout.Tank {}

    @Test
    void requirementConversionResumesBeforeCapturingOrPublishingOutputs() {
        var key = new ChemicalResourceKey(OXYGEN, "product");
        var rows = new ArrayList<ChemicalRequirement>();
        var tanks = new ArrayList<Tank>();
        for (int index = 0; index < 65; index++) {
            rows.add(new ChemicalRequirement(OXYGEN, 1, "product"));
            tanks.add(new Tank("part_" + index, key, 1, 2, "product"));
        }
        var planning = new ChemicalOutputLayout(7, tanks).plan(rows);
        rows.clear();
        for (int row = 0; row < 65; row++) {
            assertEquals(0, planning.advance(0).workUsed());
            var progress = planning.advance(1);
            assertEquals(1, progress.workUsed());
            assertEquals(RecipePlanner.Status.BUDGET_EXHAUSTED, progress.status());
            assertTrue(progress.plan().isEmpty());
            assertThrows(IllegalStateException.class, planning::additions);
        }
        int visits = 0;
        while (planning.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visits++ < 3000) {
            assertEquals(1, planning.advance(1).workUsed());
        }
        assertEquals(RecipePlanner.Status.SELECTED, planning.status());
        assertEquals(65, planning.additions().size());
        assertTrue(planning.additions().values().stream().allMatch(value -> value.amount() == 1));
        assertTrue(tanks.stream().allMatch(tank -> tank.amount() == 1));
    }

    @Test
    void additionsConsumeTheSameWorkAndPublishOneImmutableResult() {
        var key = new ChemicalResourceKey(OXYGEN, "product");
        var tanks = new ArrayList<Tank>();
        var slots = new ArrayList<ResourceSnapshot.OutputSlot<ChemicalResourceKey>>();
        for (int index = 0; index < 65; index++) {
            tanks.add(new Tank("part_" + index, key, 1, 2, "product"));
            slots.add(ChemicalOutputLayout.outputSlot(key.amount(1), "product", 2));
        }
        var claims = List.of(new RecipeCandidate.Output<>(key, 65));
        var reference = RecipePlanner.prepareOutputs(new ResourceSnapshot<>(7, Map.of(), slots),
                RecipeCandidate.outputOnly("chemical_reference", claims));
        assertEquals(RecipePlanner.Status.SELECTED, reference.advance(10000).status());
        var planning = new ChemicalOutputLayout(7, tanks).planClaims(claims);
        int work = 0;
        while (planning.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && work < 2000) {
            assertEquals(0, planning.advance(0).workUsed());
            assertThrows(IllegalStateException.class, planning::additions);
            var result = planning.advance(1);
            assertEquals(1, result.workUsed());
            work++;
            if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                assertTrue(result.plan().isEmpty(), "Underlying selection exposed an unfinished additions map");
            }
        }
        assertEquals(RecipePlanner.Status.SELECTED, planning.status());
        assertTrue(work >= reference.totalWork() + tanks.size() + 65,
                "The final 65 output additions escaped their shared work accounting");
        var additions = planning.additions();
        assertEquals(65, additions.size());
        for (int index = 0; index < tanks.size(); index++) {
            assertEquals(new ChemicalStackData(OXYGEN, 1), additions.get("part_" + index));
            assertEquals(1, tanks.get(index).amount());
        }
        assertSame(additions, planning.additions());
        assertEquals(0, planning.advance(0).workUsed());
        assertEquals(0, planning.advance(1).workUsed());
        assertThrows(UnsupportedOperationException.class, () -> additions.clear());
        assertThrows(UnsupportedOperationException.class, () -> additions.entrySet().iterator().next().setValue(ChemicalStackData.EMPTY));
    }

    @Test
    void requiredOutputFillsOnlyMatchingTanksAndPreservesLongQuantities() {
        long amount = 5_000_000_000L;
        var tagged = new ChemicalResourceKey(OXYGEN, "product");
        var untagged = new ChemicalResourceKey(OXYGEN, "");
        var slots = List.of(
                ChemicalOutputLayout.outputSlot(ChemicalStackData.EMPTY, "", amount),
                ChemicalOutputLayout.outputSlot(tagged.amount(7), "product", 10),
                ChemicalOutputLayout.outputSlot(ChemicalStackData.EMPTY, "product", amount));
        var snapshot = new ResourceSnapshot<>(11, Map.<ChemicalResourceKey, Long>of(), slots);
        var claims = List.of(new RecipeCandidate.Output<>(tagged, amount), new RecipeCandidate.Output<>(untagged, 5));
        var session = RecipePlanner.prepareOutputs(snapshot, RecipeCandidate.outputOnly("required", claims));
        var result = session.advance(0);
        assertEquals(RecipePlanner.Status.BUDGET_EXHAUSTED, result.status());
        result = session.advance(128);
        assertEquals(RecipePlanner.Status.SELECTED, result.status());
        var plan = result.plan().orElseThrow();
        assertEquals(11, plan.sourceRevision());
        assertEquals(
                Set.of(
                        new RecipePlan.Insertion<>(0, untagged, 5),
                        new RecipePlan.Insertion<>(1, tagged, 3),
                        new RecipePlan.Insertion<>(2, tagged, amount - 3)),
                Set.copyOf(plan.insertions()));
        assertTrue(session.discardedOverflow().isEmpty());
    }

    @Test
    void aTankOverItsConfiguredCapacityKeepsItsContentsAndRejectsMore() {
        var key = new ChemicalResourceKey(OXYGEN, "product");
        var full = ChemicalOutputLayout.outputSlot(key.amount(15), "product", 10);
        var empty = ChemicalOutputLayout.outputSlot(ChemicalStackData.EMPTY, "", 100);
        var snapshot = new ResourceSnapshot<>(0, Map.<ChemicalResourceKey, Long>of(), List.of(full, empty));
        assertEquals(15, full.count());
        assertEquals(15, full.capacityFor(key));
        assertEquals(0, empty.capacityFor(key));
        var required = RecipeCandidate.outputOnly("required", List.of(new RecipeCandidate.Output<>(key, 1)));
        assertEquals(RecipePlanner.Status.NO_MATCH, RecipePlanner.prepareOutputs(snapshot, required).advance(128).status());
        var optional = RecipeCandidate.outputOnly("overflow", List.of(new RecipeCandidate.Output<>(key, 1, false, true)));
        var session = RecipePlanner.prepareOutputs(snapshot, optional);
        assertTrue(session.advance(128).plan().orElseThrow().insertions().isEmpty());
        assertEquals(Set.of(key), session.discardedOverflow());
    }
}
