package com.lw.modularmachine.machine.recipe.adapter.compilation;

import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.crafting.RecipeManager;
import com.lw.modularmachine.machine.recipe.adapter.definition.RecipeAdapterScriptSources;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import java.util.stream.Collectors;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.Map;
import com.lw.modularmachine.machine.recipe.adapter.builtin.SmeltingRecipeAdapter;
import com.lw.modularmachine.machine.recipe.adapter.RecipeAdapterRegistry;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterContext;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;

/**
 * Internal, detached additions validated before one prospective publication.
 */
public final class RecipeAdapterImports {
  public record Generated(
      Map<ResourceLocation, MachineRecipe> recipes,
      Map<ResourceLocation, MachineRecipeDeclaration> sources,
      long scriptRevision,
      List<RecipePreparationHandlers.DerivedRecipe> preparation) {
    public Generated {
      recipes = Map.copyOf(recipes);
      sources = Map.copyOf(sources);
      preparation = List.copyOf(preparation);
    }
  }

  private RecipeAdapterImports() {
  }

  public static Generated generate(RecipeManager manager, Map<ResourceLocation, MachineDefinition> machines, HolderLookup.Provider registries, RecipeAdapterTags tags) {
    return generate(manager, machines, registries, tags, Map.of());
  }

  public static Generated generate(RecipeManager manager, Map<ResourceLocation, MachineDefinition> machines, HolderLookup.Provider registries, RecipeAdapterTags tags, Map<ResourceLocation, MachineRecipeDeclaration> originalSources) {
    return generate(manager.getRecipes(), machines, registries, tags, originalSources);
  }

  public static Generated generate(Collection<RecipeHolder<?>> candidates, Map<ResourceLocation, MachineDefinition> machines, HolderLookup.Provider registries, RecipeAdapterTags tags, Map<ResourceLocation, MachineRecipeDeclaration> originalSources) {
    RecipeAdapterRegistry.freeze();
    var scripts = RecipeAdapterScriptSources.snapshot();
    for (var machine : scripts.imports().keySet()) {
      if (!machines.containsKey(machine)) {
        throw new IllegalArgumentException("Unknown script recipe adapter machine: " + machine);
      }
    }
    var imports = new LinkedHashMap<ResourceLocation, List<RecipeAdapterImport>>();
    machines.keySet().forEach(id -> imports.put(id, scripts.imports().getOrDefault(id, List.of())));
    var generation = new Generation(candidates, registries, tags, machines.keySet());
    generation.captureMachineSources(imports, originalSources);
    var order = RecipeAdapterDependencies.order(imports);
    for (var machineId : order) {
      for (var settings : imports.get(machineId)) {
        generation.generate(machines.get(machineId), settings);
      }
    }
    if (!RecipeAdapterScriptSources.isCurrent(scripts.revision())) {
      throw new IllegalStateException("Recipe adapter scripts changed during import preparation");
    }
    return new Generated(generation.recipes, generation.declarations, scripts.revision(), generation.preparation);
  }

  /** One unpublished generation owns its validated outputs and source indexes. */
  private static final class Generation {
    // One generation shares the budget, including adapters and every downstream
    // copy.
    // A live copy also retains its declaration, compiled definition and
    // preparation.
    private static final int EXPANSION_BUDGET = 131_072;
    private static final int RECIPE_COST = 4;
    private int remainingExpansion = EXPANSION_BUDGET;
    private final HolderLookup.Provider registries;
    private final RecipeAdapterTags tags;
    private final List<RecipeHolder<?>> originalRecipes;
    private final Map<ResourceLocation, RecipeHolder<?>> originalsById = new LinkedHashMap<>();
    private final Map<ResourceLocation, MachineRecipe> recipes = new LinkedHashMap<>();
    private final Map<ResourceLocation, MachineRecipeDeclaration> declarations = new LinkedHashMap<>();
    private final List<RecipePreparationHandlers.DerivedRecipe> preparation = new ArrayList<>();
    // A furnace's alternatives occupy input row zero across downstream machine
    // copies.
    private final Set<ResourceLocation> groupedFurnaceInputs = new LinkedHashSet<>();
    private final Map<ResourceLocation, Map<ResourceLocation, MachineRecipeDeclaration>> machineSources = new LinkedHashMap<>();

    private Generation(Collection<RecipeHolder<?>> candidates, HolderLookup.Provider registries, RecipeAdapterTags tags, Set<ResourceLocation> machines) {
      this.registries = registries;
      this.tags = tags;
      originalRecipes = candidates.stream().sorted((left, right) -> left.id().compareTo(right.id())).toList();
      originalRecipes.forEach(source -> originalsById.put(source.id(), source));
      machines.forEach(machine -> machineSources.put(machine, new LinkedHashMap<>()));
    }

    private void captureMachineSources(Map<ResourceLocation, List<RecipeAdapterImport>> imports, Map<ResourceLocation, MachineRecipeDeclaration> originalSources) {
      var copiedMachines = imports.values().stream().flatMap(List::stream).map(RecipeAdapterImport::adapter)
          .filter(adapter -> !RecipeAdapterRegistry.known(adapter)).collect(Collectors.toSet());
      for (var source : originalRecipes) {
        if (!(source.value() instanceof MachineRecipe recipe) || !machineSources.containsKey(recipe.machineId())) {
          continue;
        }
        var original = originalSources.get(source.id());
        if (copiedMachines.contains(recipe.machineId()) && original == null) {
          throw new IllegalArgumentException(
              source.id() + ": Machine recipe copies require an original validated declaration");
        }
        if (original != null) {
          machineSources.get(recipe.machineId()).put(source.id(), original);
        }
      }
    }

    private void generate(MachineDefinition machine, RecipeAdapterImport settings) {
      if (!settings.allRecipes() && settings.recipes().isEmpty()) {
        return;
      }
      if (RecipeAdapterRegistry.known(settings.adapter())) {
        adaptRecipes(machine, settings);
      } else {
        copyMachineRecipes(machine, settings);
      }
    }

    private void copyMachineRecipes(MachineDefinition machine, RecipeAdapterImport settings) {
      var sourceDeclarations = machineSources.get(settings.adapter());
      reserve(machine.id(), settings.allRecipes() ? sourceDeclarations.size() : settings.recipes().size());
      var selectedIds = settings.allRecipes() ? sourceDeclarations.keySet().stream().sorted().toList() : settings
          .recipes();
      var context = new RecipeAdapterContext(machine.id(), settings, registries, List.of(), tags);
      var additions = new RecipeAdapterCustomizations(settings.customization());
      for (var sourceId : selectedIds) {
        var source = sourceDeclarations.get(sourceId);
        if (source == null) {
          throw new IllegalArgumentException(machine.id() + ": Missing machine recipe adapter source " + sourceId);
        }
        var id = context.importedId(sourceId, "");
        boolean groupedSourceInput = groupedFurnaceInputs.contains(sourceId);
        var declaration = MachineRecipeCopies.copy(source, machine.id(), settings, additions, groupedSourceInput);
        addGenerated(id, declaration, machine.id(), groupedSourceInput);
        preparation.add(
            new RecipePreparationHandlers.DerivedRecipe(
                new RecipePreparationHandlers.Source(machine.id(), id),
                Optional.of(new RecipePreparationHandlers.Source(settings.adapter(), sourceId)),
                settings.customization().preparationHandlers()));
      }
    }

    // Reserve before sorting, hashing derived IDs or compiling any row in this
    // batch.
    private void reserve(ResourceLocation machine, int generated) {
      long cost = (long) generated * RECIPE_COST;
      if (cost > remainingExpansion) {
        throw new IllegalArgumentException(
            machine + ": Recipe import expansion budget exceeded (" + generated + " recipes, " + remainingExpansion + " of " + EXPANSION_BUDGET + " units remaining)");
      }
      remainingExpansion -= (int) cost;
    }

    private void adaptRecipes(MachineDefinition machine, RecipeAdapterImport settings) {
      var adapter = RecipeAdapterRegistry.resolve(settings.adapter());
      if (adapter.isEmpty()) {
        ModularMachine.LOGGER
            .info("Skipping recipe adapter {} for {}: required mod is not loaded", settings.adapter(), machine.id());
        return;
      }
      var selected = selectedRecipes(machine.id(), settings);
      if (!settings.allRecipes() && selected.isEmpty()) {
        return;
      }
      var context = new RecipeAdapterContext(machine.id(), settings, registries, selected, tags);
      var builders = adapter.get().adapt(context);
      if (builders == null) {
        throw new IllegalArgumentException(machine.id() + ": Recipe adapter returned a null declaration list");
      }
      reserve(machine.id(), builders.size());
      var additions = new RecipeAdapterCustomizations(settings.customization());
      for (var builder : builders) {
        var id = builder.id();
        var original = builder.build(registries);
        boolean groupedSourceInput = settings.adapter().equals(SmeltingRecipeAdapter.ID)
            && !original.ingredientArrays().inputs().isEmpty();
        var declaration = additions
            .apply(original, original.machineId(), original.priority(), original.duration(), 0, groupedSourceInput);
        addGenerated(id, declaration, machine.id(), groupedSourceInput);
        preparation.add(
            new RecipePreparationHandlers.DerivedRecipe(
                new RecipePreparationHandlers.Source(machine.id(), id),
                Optional.empty(),
                settings.customization().preparationHandlers()));
      }
    }

    private List<RecipeHolder<?>> selectedRecipes(ResourceLocation machine, RecipeAdapterImport settings) {
      if (settings.allRecipes()) {
        return originalRecipes;
      }
      var selected = new ArrayList<RecipeHolder<?>>(settings.recipes().size());
      for (var sourceId : settings.recipes()) {
        var source = originalsById.get(sourceId);
        if (source != null) {
          selected.add(source);
        } else {
          throw new IllegalArgumentException(machine + ": Missing recipe adapter source " + sourceId);
        }
      }
      return selected;
    }

    private void addGenerated(ResourceLocation id, MachineRecipeDeclaration declaration, ResourceLocation machine, boolean groupedSourceInput) {
      if (!id.getPath().startsWith("mmcece/adapted/") || originalsById.containsKey(id) || recipes.containsKey(id)) {
        throw new IllegalArgumentException(
            id + ": Recipe adapter ID is outside its directory or collides with an existing recipe");
      }
      var source = MachineRecipeCompiler.capture(declaration, registries);
      var recipe = MachineRecipeCompiler.compile(source);
      if (!recipe.machineId().equals(machine)) {
        throw new IllegalArgumentException(id + ": Recipe adapter changed the target machine");
      }
      recipes.put(id, recipe);
      declarations.put(id, source);
      machineSources.get(machine).put(id, source);
      if (groupedSourceInput) {
        groupedFurnaceInputs.add(id);
      }
    }
  }
}
