package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded preparation per rule signature; never falls back to unmodified
 * recipes on failure.
 */
final class ModifiedRecipeCatalogCompiler {
  static final int RECIPES_PER_TICK = 8;
  private final RecipeCatalog base;
  private final MachineDefinition machine;
  private final Map<ResourceLocation, RecipeModifierTemplate> templates;
  private final List<RecipeModifier> rules;
  private final boolean durationMultiplier;
  private final MachineRecipeCompiler.Defaults defaults;
  private final BooleanSupplier authority;
  private final List<String> ids;
  private final List<RecipeCandidate<ItemResourceKey>> candidates = new ArrayList<>();
  private final Map<String, MachineRecipe> definitions = new HashMap<>();
  private int cursor;
  private long lastTick = Long.MIN_VALUE;
  private boolean failed;
  private RecipeCatalog result;

  ModifiedRecipeCatalogCompiler(RecipeCatalog base, MachineDefinition machine, Map<ResourceLocation, RecipeModifierTemplate> templates, List<RecipeModifier> rules) {
    this(base, machine, templates, rules, false);
  }

  ModifiedRecipeCatalogCompiler(RecipeCatalog base, MachineDefinition machine, Map<ResourceLocation, RecipeModifierTemplate> templates, List<RecipeModifier> rules, boolean durationMultiplier) {
    this(base, machine, templates, rules, durationMultiplier, base::isCurrent);
  }

  ModifiedRecipeCatalogCompiler(RecipeCatalog base, MachineDefinition machine, Map<ResourceLocation, RecipeModifierTemplate> templates, List<RecipeModifier> rules, boolean durationMultiplier, BooleanSupplier authority) {
    this(base, machine, templates, rules, durationMultiplier, authority, MachineRecipeCompiler.currentDefaults());
  }

  ModifiedRecipeCatalogCompiler(RecipeCatalog base, MachineDefinition machine, Map<ResourceLocation, RecipeModifierTemplate> templates, List<RecipeModifier> rules, boolean durationMultiplier, BooleanSupplier authority, MachineRecipeCompiler.Defaults defaults) {
    this.base = base;
    this.machine = machine;
    this.templates = templates;
    this.rules = List.copyOf(rules);
    this.durationMultiplier = durationMultiplier;
    this.defaults = defaults;
    this.authority = authority;
    ids = base.recipes().candidates().stream().map(RecipeCandidate::id).toList();
  }

  void advance(long tick, HolderLookup.Provider registries) {
    if (failed || result != null || lastTick == tick || !authority.getAsBoolean()) {
      return;
    }
    lastTick = tick;
    try {
      int used = 0;
      while (cursor < ids.size() && used < RECIPES_PER_TICK) {
        var id = ResourceLocation.parse(ids.get(cursor));
        var template = templates.get(id);
        if (template == null) {
          throw new IllegalArgumentException("Missing original modifier template: " + id);
        }
        var recipe = template.resolve(rules, durationMultiplier, defaults);
        MachineRecipeService.validatePorts(id, recipe, machine);
        RecipeResourceExecutionRegistry.validateDefinition(id, recipe.resourceData(), registries);
        candidates.add(recipe.compile(id, registries));
        definitions.put(id.toString(), recipe);
        cursor++;
        used++;
      }
      if (cursor == ids.size()) {
        result = RecipeCatalog
            .fromDefinitions(base.machineId(), candidates, definitions, authority, base, rules, registries);
        candidates.clear();
        definitions.clear();
      }
    } catch (RuntimeException invalid) {
      failed = true;
      candidates.clear();
      definitions.clear();
      ModularMachine.LOGGER
          .warn("Context recipe modifiers failed for machine {} at candidate {}", base.machineId(), cursor, invalid);
    }
  }

  RecipeCatalog result() {
    return result;
  }

  boolean failed() {
    return failed;
  }
}
