package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeModifierRule;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.recipe.RecipeModifiers;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UpgradeModifierRulesTest {
  private static final RecipeModifier ADD = new RecipeModifier(
      RecipeModifier.Target.DURATION,
      RecipeModifier.Io.INPUT,
      RecipeModifier.Operation.ADD,
      2,
      false);
  private static final RecipeModifier MULTIPLY = new RecipeModifier(
      RecipeModifier.Target.DURATION,
      RecipeModifier.Io.INPUT,
      RecipeModifier.Operation.MULTIPLY,
      0.5,
      false);

  @Test
  void legacyRulesContinueRepeatingForEveryItem() {
    var entry = new UpgradeEntry(id("legacy"), 0, 1, 1, 1, 1, 1, 1, List.of(ADD));
    assertEquals(List.of(ADD, ADD, ADD), entry.multipliedBy(3).snapshot(0).recipeModifiers());
  }

  @Test
  void nonStackingKeyedRuleAppliesOnlyOnceForWholeStack() {
    var entry = keyed("fixed", false, "duration", ADD).multipliedBy(64);
    assertEquals(List.of(ADD), entry.snapshot(0).recipeModifiers());
  }

  @Test
  void stackingKeyedRuleRepeatsItsActualOperation() {
    var entry = keyed("stacked", true, "duration", MULTIPLY).multipliedBy(3);
    assertEquals(List.of(MULTIPLY, MULTIPLY, MULTIPLY), entry.snapshot(0).recipeModifiers());
    var compiled = new RecipeModifiers(entry.snapshot(0).recipeModifiers());
    assertEquals(1, compiled.duration(8));
  }

  @Test
  void firstSourceWinsAcrossBusCompositionAndWinnerRemovalRecomputes() {
    var first = UpgradeCatalog.compile(List.of(keyed("a", true, "shared", ADD).multipliedBy(2)), 3).snapshot();
    var second = UpgradeCatalog.compile(List.of(keyed("b", false, "shared", MULTIPLY)), 7).snapshot();
    var composed = UpgradeSnapshot.compose(List.of(first, second));
    assertEquals(List.of(ADD, ADD), composed.recipeModifiers());
    assertEquals(List.of(MULTIPLY), UpgradeSnapshot.compose(List.of(second, first)).recipeModifiers());
    assertEquals(List.of(MULTIPLY), UpgradeSnapshot.compose(List.of(second)).recipeModifiers());
    assertEquals(List.of(ADD, ADD), composed.withRevision(20).recipeModifiers());
  }

  @Test
  void unkeyedRulesAndDifferentKeysRemainIndependent() {
    var entry = new UpgradeEntry(
        id("mixed"),
        0,
        1,
        1,
        1,
        1,
        1,
        1,
        List.of(ADD),
        List.of(new UpgradeModifierRule(false, "first", ADD), new UpgradeModifierRule(false, "second", MULTIPLY)));
    assertEquals(List.of(ADD, ADD, ADD, MULTIPLY), entry.multipliedBy(2).snapshot(0).recipeModifiers());
  }

  @Test
  void snapshotRecoveryPreservesKeysWithoutDoubleApplyingRules() {
    var snapshot = keyed("saved", true, "duration", ADD).multipliedBy(4).snapshot(7);
    var saved = UpgradeSnapshotCodec.write(snapshot);
    var restored = UpgradeSnapshotCodec.read(saved);
    assertEquals(snapshot, restored);
    assertEquals(snapshot.recipeModifiers(), restored.recipeModifiers());
    assertEquals(snapshot.recipeModifiers(), UpgradeSnapshot.compose(List.of(restored, snapshot)).recipeModifiers());
    saved.remove("schema");
    assertThrows(IllegalArgumentException.class, () -> UpgradeSnapshotCodec.read(saved));
  }

  @Test
  void invalidKeysAndExcessEffectiveRulesRejectBeforePublication() {
    assertThrows(IllegalArgumentException.class, () -> new UpgradeModifierRule(false, " ", ADD));
    var entry = keyed("too_many", true, "one", ADD).withFixedModifiers(
        List.of(new UpgradeModifierRule(true, "one", ADD), new UpgradeModifierRule(true, "two", ADD)));
    assertThrows(IllegalArgumentException.class, () -> entry.multipliedBy(256).snapshot(0));
  }

  private static UpgradeEntry keyed(String name, boolean stackAble, String key, RecipeModifier modifier) {
    return new UpgradeEntry(
        id(name),
        0,
        1,
        1,
        1,
        1,
        1,
        1,
        List.of(),
        List.of(new UpgradeModifierRule(stackAble, key, modifier)));
  }

  private static ResourceLocation id(String path) {
    return ResourceLocation.fromNamespaceAndPath("test", path);
  }
}
