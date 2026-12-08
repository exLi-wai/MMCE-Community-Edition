package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.RecipeSearchBindingProvider;
import com.lw.modularmachine.api.recipe.RecipeSearchExtensionId;

/** Internal bridge from the public recipe API to the catalog-owned registry. */
public final class RecipeSearchExtensionRegistrar {
  private RecipeSearchExtensionRegistrar() {
  }

  public static <D> void register(RecipeSearchExtensionId<D> type, D declaration, RecipeSearchBindingProvider<D> provider) {
    RecipeSearchExtensionRegistry.registerPublic(type, declaration, provider);
  }
}
