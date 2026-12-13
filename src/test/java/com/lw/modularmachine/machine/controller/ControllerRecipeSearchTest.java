package com.lw.modularmachine.machine.controller;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.recipe.execution.ControllerMetrics;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class ControllerRecipeSearchTest {
  @Test
  void catalogFailureStaysInsideTheRetryOwnerAndHonorsBackoff() {
    int[] reads = {0};
    var search = new ControllerRecipeSearch(new ControllerRecipeSearch.Host() {
      @Override
      public RecipeCatalog catalog() {
        reads[0]++;
        throw new UpgradeRecipeCheckHandlers.FailedException();
      }

      @Override
      public RecipeSearch beginSearch(RecipeCatalog catalog) {
        return fail("Failed catalog must not begin a search");
      }

      @Override
      public void started() {
        fail("Failed catalog must not start a run");
      }

      @Override
      public BlockPos position() {
        return BlockPos.ZERO;
      }
    }, new ControllerMetrics());

    assertDoesNotThrow(() -> search.advance(0, 0));
    assertEquals(ControllerAppearanceState.ERROR, search.idleAppearance());
    assertEquals(1, reads[0]);
    search.advance(4, 4);
    assertEquals(1, reads[0]);
    assertDoesNotThrow(() -> search.advance(5, 5));
    assertEquals(2, reads[0]);
    search.advance(14, 14);
    assertEquals(2, reads[0]);
    assertDoesNotThrow(() -> search.advance(15, 15));
    assertEquals(3, reads[0]);
  }
}
