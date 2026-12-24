package com.lw.modularmachine.machine.recipe.adapter.compilation;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterContext;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers;
import com.lw.modularmachine.machine.recipe.RecipeRejections;
import com.lw.modularmachine.machine.recipe.adapter.RecipeAdapterRegistry;
import com.lw.modularmachine.machine.recipe.adapter.builtin.SmeltingRecipeAdapter;
import com.lw.modularmachine.machine.recipe.adapter.definition.RecipeAdapterScriptSources;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Internal, detached additions validated before one prospective publication.
 */
public final class RecipeAdapterImports {

    /**
     * Internal callback into the same catalog validation used by ordinary
     * declarations.
     */
    @FunctionalInterface
    public interface Admission {

        boolean accept(MachineRecipeDeclaration source, RecipeAdapterImport settings, RecipePreparationHandlers.DerivedRecipe derived);
    }

    private RecipeAdapterImports() {}

    public static long generate(Collection<RecipeHolder<?>> candidates, Map<ResourceLocation, MachineDefinition> machines, HolderLookup.Provider registries, RecipeAdapterTags tags, Map<ResourceLocation, MachineRecipeDeclaration> originalSources, Admission admission) {
        RecipeAdapterRegistry.freeze();
        var scripts = RecipeAdapterScriptSources.snapshot();
        var imports = new LinkedHashMap<ResourceLocation, List<RecipeAdapterImport>>();
        machines.keySet().forEach(id -> imports.put(id, scripts.imports().getOrDefault(id, List.of())));
        scripts.imports().forEach((target, entries) -> {
            if (!machines.containsKey(target)) {
                entries.forEach(entry -> skip(target, entry, "select", "Unknown target machine"));
            }
        });
        var generation = new Generation(candidates, registries, tags, machines.keySet(), admission);
        generation.captureMachineSources(imports, originalSources);
        RecipeAdapterDependencies
                .expand(imports, (target, settings) -> generation.generate(machines.get(target), settings));
        if (!RecipeAdapterScriptSources.isCurrent(scripts.revision())) {
            throw new IllegalStateException("Recipe adapter scripts changed during import preparation");
        }
        return scripts.revision();
    }

    private static void skip(ResourceLocation machine, RecipeAdapterImport settings, String phase, String reason) {
        RecipeRejections.warn("recipe import from " + settings.adapter(), machine, settings.id(), phase, reason);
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
        private final Admission admission;
        private final Set<ResourceLocation> generated = new LinkedHashSet<>();
        // A furnace's alternatives occupy input row zero across downstream machine
        // copies.
        private final Set<ResourceLocation> groupedFurnaceInputs = new LinkedHashSet<>();
        private final Map<ResourceLocation, Map<ResourceLocation, MachineRecipeDeclaration>> machineSources = new LinkedHashMap<>();

        private Generation(Collection<RecipeHolder<?>> candidates, HolderLookup.Provider registries, RecipeAdapterTags tags, Set<ResourceLocation> machines, Admission admission) {
            this.admission = admission;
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
                    throw new IllegalStateException(source.id() + ": Validated original declaration was lost");
                }
                if (original != null) {
                    machineSources.get(recipe.machineId()).put(source.id(), original);
                }
            }
        }

        private boolean generate(MachineDefinition machine, RecipeAdapterImport settings) {
            if (!settings.allRecipes() && settings.recipes().isEmpty()) {
                return true;
            }
            if (RecipeAdapterRegistry.known(settings.adapter())) {
                return adaptRecipes(machine, settings);
            }
            return copyMachineRecipes(machine, settings);
        }

        private boolean copyMachineRecipes(MachineDefinition machine, RecipeAdapterImport settings) {
            var sourceDeclarations = machineSources.get(settings.adapter());
            reserve(machine.id(), settings.allRecipes() ? sourceDeclarations.size() : settings.recipes().size());
            var selectedIds = settings.allRecipes() ? sourceDeclarations.keySet().stream().sorted().toList() : settings
                    .recipes();
            var context = new RecipeAdapterContext(machine.id(), settings, registries, List.of(), tags);
            var additions = new RecipeAdapterCustomizations(settings.customization());
            boolean accepted = false;
            for (var sourceId : selectedIds) {
                var source = sourceDeclarations.get(sourceId);
                if (source == null) {
                    skip(machine.id(), settings, "select", "Missing machine recipe " + sourceId);
                    continue;
                }
                var id = context.importedId(sourceId, "");
                boolean grouped = groupedFurnaceInputs.contains(sourceId);
                MachineRecipeDeclaration copy;
                try {
                    copy = MachineRecipeCopies.copy(source, machine.id(), settings, additions, grouped);
                } catch (IllegalArgumentException | ArithmeticException invalid) {
                    skip(machine.id(), settings, "copy " + sourceId, invalid.getMessage());
                    continue;
                }
                accepted |= addGenerated(
                        id,
                        copy,
                        machine.id(),
                        settings,
                        grouped,
                        Optional.of(new RecipePreparationHandlers.Source(settings.adapter(), sourceId)));
            }
            return accepted || selectedIds.isEmpty();
        }

        // Reserve before sorting, hashing derived IDs or compiling any row in this
        // batch.
        private void reserve(ResourceLocation machine, int generated) {
            long cost = (long) generated * RECIPE_COST;
            if (cost < 0 || cost > remainingExpansion) {
                throw new IllegalStateException(
                        machine + ": Recipe import expansion budget exceeded (" + generated + " recipes, " + remainingExpansion + " of " + EXPANSION_BUDGET + " units remaining)");
            }
            remainingExpansion -= (int) cost;
        }

        private boolean adaptRecipes(MachineDefinition machine, RecipeAdapterImport settings) {
            var adapter = RecipeAdapterRegistry.resolve(settings.adapter());
            if (adapter.isEmpty()) {
                ModularMachine.LOGGER
                        .info("Skipping recipe adapter {} for {}: required mod is not loaded", settings.adapter(), machine.id());
                return false;
            }
            var selected = selectedRecipes(machine.id(), settings);
            if (!settings.allRecipes() && selected.isEmpty()) {
                return false;
            }
            var context = new RecipeAdapterContext(machine.id(), settings, registries, selected, tags);
            // Unknown extension failures must reach the resource reload recovery path.
            // The built-in adapter validates each identifiable source independently.
            boolean rejected = !settings.allRecipes() && selected.size() != settings.recipes().size();
            List<MachineRecipeBuilder> builders;
            if (adapter.get() instanceof SmeltingRecipeAdapter furnace) {
                var result = furnace.adaptSources(context);
                rejected |= result.rejectedSource();
                builders = result.builders();
            } else {
                builders = adapter.get().adapt(context);
            }
            if (builders == null) {
                skip(machine.id(), settings, "adapt", "Adapter returned a null declaration list");
                return false;
            }
            reserve(machine.id(), builders.size());
            var additions = new RecipeAdapterCustomizations(settings.customization());
            boolean accepted = false;
            int row = 0;
            for (var builder : builders) {
                row++;
                if (builder == null) {
                    skip(machine.id(), settings, "build row " + row, "Missing generated recipe builder");
                    rejected = true;
                    continue;
                }
                var id = builder.id();
                MachineRecipeDeclaration declaration;
                boolean grouped;
                try {
                    var original = builder.build(registries);
                    grouped = settings.adapter().equals(SmeltingRecipeAdapter.ID) && !original.ingredientArrays().inputs().isEmpty();
                    declaration = additions
                            .apply(original, original.machineId(), original.priority(), original.duration(), 0, grouped);
                } catch (IllegalArgumentException | ArithmeticException invalid) {
                    skip(machine.id(), settings, "build " + id, invalid.getMessage());
                    rejected = true;
                    continue;
                }
                if (addGenerated(id, declaration, machine.id(), settings, grouped, Optional.empty())) {
                    accepted = true;
                } else {
                    rejected = true;
                }
            }
            return accepted || !rejected;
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
                    skip(machine, settings, "select", "Missing source recipe " + sourceId);
                }
            }
            return selected;
        }

        private boolean addGenerated(ResourceLocation id, MachineRecipeDeclaration declaration, ResourceLocation machine, RecipeAdapterImport settings, boolean grouped, Optional<RecipePreparationHandlers.Source> parent) {
            if (!id.getPath().startsWith("mmcece/adapted/") || originalsById.containsKey(id) || generated.contains(id)) {
                skip(machine, settings, "select", "Generated ID is outside its directory or already in use: " + id);
                return false;
            }
            if (!declaration.machineId().equals(machine)) {
                skip(machine, settings, "select", "Generated recipe changed the target machine: " + id);
                return false;
            }
            MachineRecipeDeclaration source;
            try {
                source = MachineRecipeCompiler.capture(declaration, registries);
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                skip(machine, settings, "capture " + id, invalid.getMessage());
                return false;
            }
            var derived = new RecipePreparationHandlers.DerivedRecipe(
                    new RecipePreparationHandlers.Source(machine, id),
                    parent,
                    settings.customization().preparationHandlers());
            if (admission.accept(source, settings, derived)) {
                generated.add(id);
                machineSources.get(machine).put(id, source);
                if (grouped) {
                    groupedFurnaceInputs.add(id);
                }
                return true;
            }
            return false;
        }
    }
}
