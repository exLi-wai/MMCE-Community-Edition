package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.MachineRecipe;
import java.util.List;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

/**
 * Test-only access to execution proofs used by declaration integration tests.
 */
public final class RecipeDeclarationExecutionFixture {
  private RecipeDeclarationExecutionFixture() {
  }

  public static List<RecipeStartPlan.Deduction> deductions(RecipeItemInputAllocation allocation, long[] sampled) {
    return allocation.deductions(sampled);
  }

  public static FrozenRecipeRun freeze(ResourceLocation id, MachineRecipe recipe, long epoch, HolderLookup.Provider registries, List<RecipePortSnapshot> ports, long tick) {
    return FrozenRecipeFactory.freeze(id, recipe, epoch, registries, ports, tick);
  }

  public static int randomOutputLimit(MachineRecipe definition, int limit, boolean aggregate) {
    return RecipeRandomItemOutputs.arithmeticLimit(definition, limit, aggregate);
  }
}
