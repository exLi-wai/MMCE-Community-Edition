package com.lw.modularmachine.machine.factory.thread;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.upgrade.UpgradeModifierRule;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FactoryThreadUpgradeSnapshotTest {
  @Test
  void threadStateExposesItsCurrentUpgradeRevisionAndParallelLimit() {
    var state = new FactoryThreadState(
        "thread",
        ResourceLocation.fromNamespaceAndPath("mmcece", "machine"),
        null,
        true,
        0,
        12,
        9,
        FactoryThreadState.State.IDLE,
        FactoryThreadState.Reason.NONE,
        2,
        new UpgradeSnapshot(9, 12, 1, 1, 1, 1, 1, 1));
    assertEquals(12, state.upgradeSnapshot().parallelLimit());
    assertEquals(9, state.upgradeSnapshot().revision());
  }

  @Test
  void threadCanPublishANewSnapshotOnlyWithAnAdvancedRevision() {
    var state = new FactoryThreadState(
        "thread",
        ResourceLocation.fromNamespaceAndPath("mmcece", "machine"),
        null,
        true,
        0,
        1,
        0,
        FactoryThreadState.State.IDLE,
        FactoryThreadState.Reason.NONE,
        0,
        UpgradeSnapshot.identity(0));
    var upgraded = state.withUpgradeSnapshot(new UpgradeSnapshot(1, 8, 3, 2, 2, 1, 1, 1));
    assertEquals(8, upgraded.parallelLimit());
    assertEquals(3, upgraded.upgradeSnapshot().speedNumerator());
    var restored = FactoryThreadStateCodec.read(FactoryThreadStateCodec.write(List.of(upgraded))).get(0);
    assertEquals(upgraded.upgradeSnapshot(), restored.upgradeSnapshot());
    assertThrows(
        IllegalArgumentException.class,
        () -> upgraded.withUpgradeSnapshot(new UpgradeSnapshot(1, 9, 4, 1, 1, 1, 1, 1)));
  }

  @Test
  void copiesSourcesAndKeepsKeyedRulesSeparateAcrossThreadSaves() {
    var add = new RecipeModifier(
        RecipeModifier.Target.ENERGY,
        RecipeModifier.Io.INPUT,
        RecipeModifier.Operation.ADD,
        2,
        false);
    var triple = new UpgradeSnapshot(2, 1, 3, 1, 3, 1, 3, 1);
    for (boolean third : List.of(true, false)) {
      int n = third ? 1 : 33;
      int d = third ? 3 : 100;
      var source = new UpgradeSnapshot(
          1,
          1,
          n,
          d,
          n,
          d,
          n,
          d,
          List.of(add),
          List.of(new UpgradeModifierRule(true, "key", add)));
      var thread = new FactoryThreadState(
          "thread",
          ResourceLocation.parse("test:machine"),
          null,
          true,
          0,
          1,
          1,
          FactoryThreadState.State.IDLE,
          FactoryThreadState.Reason.NONE,
          1,
          source);
      var changed = thread.withParallelLimit(7, 2);
      var restored = FactoryThreadStateCodec.read(FactoryThreadStateCodec.write(List.of(changed))).getFirst()
          .upgradeSnapshot();
      assertEquals(7, restored.parallelLimit());
      assertEquals("0.33", restored.energy().toString());
      var product = UpgradeSnapshot.compose(List.of(restored.withRevision(3), triple));
      assertEquals(List.of(add, add), product.recipeModifiers());
      assertEquals(third ? "1.00" : "0.99", product.speed().toString());
      assertEquals(third ? 100 : 99, product.energyPerTick(100));
      assertEquals(third ? 100 : 99, product.fluidPerTick(100));
    }
  }
}
