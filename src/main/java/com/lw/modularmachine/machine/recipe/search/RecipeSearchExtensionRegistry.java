package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ItemResourceKey;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.ApiStatus;

/**
 * Frozen, catalog-scoped recipe-search extension registry.
 *
 * <p>
 * Registration is a startup/reload operation. Compiled extension instances are
 * immutable and contain no world, block entity, inventory or ticket state;
 * those values are captured later by the ordinary search owner.
 * </p>
 */
@ApiStatus.Internal
public final class RecipeSearchExtensionRegistry {
  private static final ResourceLocation INGREDIENT_INPUTS = ResourceLocation
      .fromNamespaceAndPath("mmcece", "ingredient_inputs");
  private static final Map<ResourceLocation, Factory> FACTORIES = new LinkedHashMap<>();
  private static List<Registration> frozen;

  static {
    register(INGREDIENT_INPUTS, (recipes, definitions) -> new IngredientInputsExtension());
  }

  private RecipeSearchExtensionRegistry() {
  }

  @FunctionalInterface
  public interface Factory {
    /**
     * Compile catalog-only state. The recipe set is already in stable priority and
     * ID order; definitions are immutable. Implementations must not capture live
     * world, block entity, inventory or ticket state.
     */
    RecipeSearchExtension compile(CompiledRecipeSet<ItemResourceKey> recipes, Map<String, MachineRecipe> definitions);
  }

  private record Registration(ResourceLocation id, Factory factory) {
  }

  /**
   * Register before the first recipe catalog is compiled. Duplicate IDs and
   * registration after the registry freezes are rejected.
   */
  public static synchronized void register(ResourceLocation id, Factory factory) {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(factory, "factory");
    if (frozen != null) {
      throw new IllegalStateException("Recipe search extension registration is closed");
    }
    if (FACTORIES.size() >= 256) {
      throw new IllegalArgumentException("Too many recipe search extensions");
    }
    if (FACTORIES.putIfAbsent(id, factory) != null) {
      throw new IllegalArgumentException("Duplicate recipe search extension: " + id);
    }
  }

  static synchronized Suite compile(CompiledRecipeSet<ItemResourceKey> recipes, Map<String, MachineRecipe> definitions) {
    if (frozen == null) {
      frozen = FACTORIES.entrySet().stream().map(entry -> new Registration(entry.getKey(), entry.getValue())).toList();
    }
    var compiled = new ArrayList<RecipeSearchExtension>(frozen.size());
    var transformed = new BitSet(recipes.size());
    var fallback = new BitSet(recipes.size());
    boolean external = false;
    for (var registration : frozen) {
      var extension = Objects.requireNonNull(
          registration.factory().compile(recipes, definitions),
          () -> "Compiled search extension is null: " + registration.id());
      if (!registration.id().equals(extension.id())) {
        throw new IllegalArgumentException(
            "Search extension factory changed id: " + registration.id() + " -> " + extension.id());
      }
      compiled.add(extension);
      external |= extension.external();
      for (int rank = 0; rank < recipes.candidates().size(); rank++) {
        var candidate = recipes.candidates().get(rank);
        var definition = definitions.get(candidate.id());
        if (extension.applies(candidate.id(), definition)) {
          if (extension.transformsInputs(candidate.id(), definition)) {
            transformed.set(rank);
          }
          // Do not infer a necessary index from extension metadata alone.
          fallback.set(rank);
        }
      }
    }
    return new Suite(List.copyOf(compiled), transformed, fallback, external);
  }

  record Suite(
      List<RecipeSearchExtension> extensions,
      BitSet transformedRanks,
      BitSet fallbackRanks,
      boolean external) {
    Suite {
      extensions = List.copyOf(extensions);
      transformedRanks = (BitSet) transformedRanks.clone();
      fallbackRanks = (BitSet) fallbackRanks.clone();
    }

    @Override
    public BitSet transformedRanks() {
      return (BitSet) transformedRanks.clone();
    }

    @Override
    public BitSet fallbackRanks() {
      return (BitSet) fallbackRanks.clone();
    }

    boolean hasTransformedInputs() {
      return !transformedRanks.isEmpty();
    }
  }

  private static final class IngredientInputsExtension implements RecipeSearchExtension {
    @Override
    public ResourceLocation id() {
      return INGREDIENT_INPUTS;
    }

    @Override
    public boolean applies(String recipeId, MachineRecipe definition) {
      return definition != null
          && (!definition.ingredientArrays().inputs().isEmpty()
              || definition.scriptOptions().itemCallbacks().stream().anyMatch(
                  binding -> binding.io() == com.lw.modularmachine.api.recipe.RecipeModifier.Io.INPUT
                      && !binding.modifiers().isEmpty()));
    }
  }
}
