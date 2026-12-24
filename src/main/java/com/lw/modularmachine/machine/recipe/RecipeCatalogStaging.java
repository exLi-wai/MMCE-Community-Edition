package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.machine.recipe.adapter.compilation.RecipeAdapterImports;
import com.lw.modularmachine.machine.recipe.execution.RecipeTriggeredResources;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One private reload. Only fully checked entries can be used by another import
 * or reserve an ID.
 */
final class RecipeCatalogStaging {

    private final Map<ResourceLocation, MachineDefinition> machines;
    private final HolderLookup.Provider registries;
    private final RecipeAdapterTags tags;
    private final MachineRecipeCompiler.Defaults defaults;
    private final Map<ResourceLocation, RecipeCatalog> previous;
    private final RecipeScriptCallbacks.Selection callbacks;
    private final Map<ResourceLocation, RecipeHolder<?>> ordinary = new LinkedHashMap<>();
    private final Map<ResourceLocation, MachineRecipeDeclaration> sources = new LinkedHashMap<>();
    private final List<RecipeHolder<?>> originals = new ArrayList<>();
    final Map<ResourceLocation, List<RecipeCandidate<ItemResourceKey>>> candidates = new HashMap<>();
    final Map<ResourceLocation, MachineRecipe> definitions = new LinkedHashMap<>();
    final Map<ResourceLocation, RecipeModifierTemplate> templates = new LinkedHashMap<>();

    RecipeCatalogStaging(Map<ResourceLocation, MachineDefinition> machines, HolderLookup.Provider registries, RecipeAdapterTags tags, MachineRecipeCompiler.Defaults defaults, Map<ResourceLocation, RecipeCatalog> previous, RecipeScriptCallbacks.Selection callbacks) {
        this.machines = machines;
        this.registries = registries;
        this.tags = tags;
        this.defaults = defaults;
        this.previous = previous;
        this.callbacks = callbacks;
    }

    void ordinary(Collection<RecipeHolder<?>> recipes) {
        for (var holder : recipes) {
            if (holder.value().getType() == MachineRecipeRegistries.ITEM_TYPE.get()) {
                throw new IllegalArgumentException(holder.id() + ": Unregistered machine recipe holder");
            }
            if (ordinary.putIfAbsent(holder.id(), holder) != null) {
                throw new IllegalStateException("Recipe manager contains duplicate ID " + holder.id());
            }
        }
    }

    void script(RecipeScriptSources.Candidate candidate) {
        if (accept("KubeJS recipe", candidate, null, null)) {
            ordinary.remove(candidate.id());
        }
    }

    void javaRecipe(ResourceLocation id, MachineRecipeDeclaration source) {
        if (ordinary.containsKey(id)) {
            RecipeRejections.warn("Java recipe", source.machineId(), id, "select", "ID belongs to an ordinary recipe");
            return;
        }
        accept(
                "Java recipe",
                new RecipeScriptSources.Candidate(id, source, RecipeScriptCallbacks.Bindings.EMPTY),
                null,
                null);
    }

    long generateImports() {
        originals.addAll(ordinary.values());
        long revision = RecipeAdapterImports.generate(originals, machines, registries, tags, sources, this::derived);
        machines.keySet().forEach(machine -> candidates.putIfAbsent(machine, List.of()));
        return revision;
    }

    private boolean derived(MachineRecipeDeclaration source, RecipeAdapterImport settings, RecipePreparationHandlers.DerivedRecipe derived) {
        return accept(
                "import " + settings.id() + " from " + settings.adapter(),
                new RecipeScriptSources.Candidate(derived.target().recipe(), source, RecipeScriptCallbacks.Bindings.EMPTY),
                settings,
                derived);
    }

    private boolean accept(String origin, RecipeScriptSources.Candidate candidate, RecipeAdapterImport settings, RecipePreparationHandlers.DerivedRecipe derived) {
        var id = candidate.id();
        var declaration = candidate.source();
        var machine = machines.get(declaration.machineId());
        if (definitions.containsKey(id)) {
            RecipeRejections.warn(origin, declaration.machineId(), id, "select", "An earlier valid declaration owns this ID");
            return false;
        }
        if (machine == null) {
            RecipeRejections.warn(origin, declaration.machineId(), id, "select", "Unknown machine");
            return false;
        }
        String phase = "resolve item tags";
        MachineRecipe original;
        MachineRecipe recipe;
        RecipeModifierTemplate template;
        RecipeCandidate<ItemResourceKey> compiled;
        try {
            var source = RecipeItemMatcherCompilation.resolve(declaration, tags);
            phase = "compile declaration";
            original = MachineRecipeCompiler.compile(source, List.of(), false, defaults);
            template = new RecipeModifierTemplate(source, machine.recipeModifiers(), machine.failureAction());
            phase = "apply machine modifiers";
            recipe = machine.recipeModifiers().isEmpty() && machine.failureAction() == null ? original : template
                    .resolve(List.of(), false, defaults);
            phase = "validate resources";
            RecipeResourceExecutionRegistry.validateDefinition(id, recipe.resourceData(), registries);
            RecipeTriggeredResources.validateRegistry(recipe.triggeredResources());
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            RecipeRejections.warn(origin, machine.id(), id, phase, invalid.getMessage());
            return false;
        }

        // Cache consistency failures are not bad input. Only the candidate's own
        // index construction and callback bindings are recoverable here.
        compiled = reuseCandidate(previous.get(machine.id()), id, recipe);
        try {
            phase = "compile index";
            if (compiled == null) {
                compiled = recipe.compile(id, registries);
            }
            phase = "bind callbacks";
            if (derived == null) {
                callbacks.accept(id, declaration, candidate.bindings());
            } else {
                callbacks.acceptDerived(declaration, settings, derived);
            }
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            RecipeRejections.warn(origin, machine.id(), id, phase, invalid.getMessage());
            return false;
        }
        if (derived == null) {
            originals.add(new RecipeHolder<>(id, original));
            sources.put(id, declaration);
        }
        templates.put(id, template);
        definitions.put(id, recipe);
        candidates.computeIfAbsent(machine.id(), ignored -> new ArrayList<>()).add(compiled);
        return true;
    }

    List<RecipeHolder<?>> recipeView() {
        var view = new ArrayList<RecipeHolder<?>>(ordinary.size() + definitions.size());
        view.addAll(ordinary.values());
        definitions.forEach((id, recipe) -> view.add(new RecipeHolder<>(id, recipe)));
        return view;
    }

    private static RecipeCandidate<ItemResourceKey> reuseCandidate(RecipeCatalog previous, ResourceLocation id, MachineRecipe recipe) {
        if (previous == null || !recipe.hasReusableIndexData()) {
            return null;
        }
        var key = id.toString();
        var definition = previous.definition(key);
        return definition != null && recipe.sameDefinition(definition) && definition.hasReusableIndexData() ? previous
                .recipes().candidate(key).orElseThrow() : null;
    }
}
