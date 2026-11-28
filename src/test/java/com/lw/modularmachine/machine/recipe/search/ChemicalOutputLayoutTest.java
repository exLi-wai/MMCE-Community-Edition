package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ChemicalStackData;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChemicalOutputLayoutTest {
  private static final ResourceLocation OXYGEN = ResourceLocation.parse("mekanism:oxygen");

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
