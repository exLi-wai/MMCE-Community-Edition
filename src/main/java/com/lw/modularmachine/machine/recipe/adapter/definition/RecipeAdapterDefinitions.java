package com.lw.modularmachine.machine.recipe.adapter.definition;

import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import java.util.HashSet;
import java.util.List;

/** Internal, immutable import settings captured with a machine definition. */
public final class RecipeAdapterDefinitions {
  private RecipeAdapterDefinitions() {
  }

  public static void validate(List<RecipeAdapterImport> imports) {
    var ids = new HashSet<String>();
    for (var entry : imports) {
      if (!ids.add(entry.id())) {
        throw new IllegalArgumentException("Duplicate machine recipe adapter import ID " + entry.id());
      }
    }
  }
}
