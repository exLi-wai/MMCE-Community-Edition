package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Bounded preparation per rule signature; never falls back to unmodified
 * recipes on failure.
 */
final class ModifiedRecipeCatalogCompiler {

    static final int RECIPES_PER_TICK = 8;
    private final RecipeCatalog base;
    private final Map<ResourceLocation, RecipeModifierTemplate> templates;
    private final List<RecipeModifier> rules;
    private final boolean durationMultiplier;
    private final MachineRecipeCompiler.Defaults defaults;
    private final BooleanSupplier authority;
    private long lastAccess;
    private int requests;
    private long estimatedRecipeBytes;
    private final List<RecipeCandidate<ItemResourceKey>> candidates = new ArrayList<>();
    private final Map<String, MachineRecipe> definitions = new HashMap<>();
    private int cursor;
    private long lastTick = Long.MIN_VALUE;
    private boolean failed;
    private RecipeCatalog result;

    ModifiedRecipeCatalogCompiler(RecipeCatalog base, Map<ResourceLocation, RecipeModifierTemplate> templates, List<RecipeModifier> rules) {
        this(base, templates, rules, false);
    }

    ModifiedRecipeCatalogCompiler(RecipeCatalog base, Map<ResourceLocation, RecipeModifierTemplate> templates, List<RecipeModifier> rules, boolean durationMultiplier) {
        this(base, templates, rules, durationMultiplier, base::isCurrent);
    }

    ModifiedRecipeCatalogCompiler(RecipeCatalog base, Map<ResourceLocation, RecipeModifierTemplate> templates, List<RecipeModifier> rules, boolean durationMultiplier, BooleanSupplier authority) {
        this(base, templates, rules, durationMultiplier, authority, MachineRecipeCompiler.currentDefaults());
    }

    ModifiedRecipeCatalogCompiler(RecipeCatalog base, Map<ResourceLocation, RecipeModifierTemplate> templates, List<RecipeModifier> rules, boolean durationMultiplier, BooleanSupplier authority, MachineRecipeCompiler.Defaults defaults) {
        this.base = base;
        this.templates = templates;
        this.rules = ModifierSequence.freeze(rules);
        this.durationMultiplier = durationMultiplier;
        this.defaults = defaults;
        this.authority = authority;
    }

    void retain() {
        requests = Math.incrementExact(requests);
    }

    void release() {
        if (requests == 0) {
            throw new IllegalStateException("Catalog request already released");
        }
        requests--;
    }

    boolean requested() {
        return requests > 0;
    }

    long lastAccess() {
        return lastAccess;
    }

    // Estimate retained keys, definitions and search indexes incrementally.
    // Failed entries retain only their key and failure marker.
    int retainedWeight() {
        long bytes = 16_384L + 128L * rules.size() + (failed ? 0 : estimatedRecipeBytes);
        return (int) Math.min(Integer.MAX_VALUE, bytes);
    }

    void advance(long tick, HolderLookup.Provider registries) {
        lastAccess = tick;
        if (failed || result != null || lastTick == tick || !authority.getAsBoolean()) {
            return;
        }
        lastTick = tick;
        try {
            int used = 0;
            while (cursor < base.recipes().size() && used < RECIPES_PER_TICK) {
                var id = ResourceLocation.parse(base.recipes().candidates().get(cursor).id());
                var template = templates.get(id);
                if (template == null) {
                    throw new IllegalArgumentException("Missing original modifier template: " + id);
                }
                var recipe = template.resolve(rules, durationMultiplier, defaults);
                RecipeResourceExecutionRegistry.validateDefinition(id, recipe.resourceData(), registries);
                var candidate = recipe.compile(id, registries);
                candidates.add(candidate);
                long rows = (long) candidate.inputs().size() + candidate.outputs().size() + recipe.fluidInputRequirements()
                        .size() + recipe.fluidOutputRequirements().size() + recipe.fluidPerTickInputs().size() +
                        recipe
                                .fluidPerTickOutputs()
                                .size() +
                        recipe.triggeredResources().rows().size() + recipe.requiredHatches().size();
                estimatedRecipeBytes += 4096L + 512L * rows;
                definitions.put(id.toString(), recipe);
                cursor++;
                used++;
            }
            if (cursor == base.recipes().size()) {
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
