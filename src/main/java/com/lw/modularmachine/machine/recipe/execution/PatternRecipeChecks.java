package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Internal budgeted pattern declaration checks. Results grant no publication or
 * inventory authority; production separately revalidates its execution ticket.
 */
public final class PatternRecipeChecks {

    /**
     * Internal catalog projection. Unknown or dynamic declarations remain
     * candidates.
     */
    public static Map<PatternResourceKey, Long> fixedOutputs(MachineRecipe recipe, HolderLookup.Provider registries) {
        return PatternNativeDeclarationProof.fixedOutputs(recipe, registries);
    }

    public static PatternCompatibilityProof prepareMatch(PatternRecipeDefinition pattern, String selector, MachineRecipe recipe, UpgradeSnapshot upgrades, HolderLookup.Provider registries) {
        return new MatchAttempt(pattern, selector, recipe, upgrades, registries);
    }

    /**
     * Retained pre-publication catalog check, currently unused by AE publication
     * and delivery. Call only on the server thread with the captured catalog, lock
     * and upgrades. A null factory thread denotes an ordinary controller; factory
     * allowlists are read from the current structure definition. Reconnecting this
     * check requires owner, mirror, catalog and revision proofs.
     */
    static PatternCompatibilityProof prepareCatalogMatch(PatternRecipeDefinition pattern, String selector, RecipeCatalog catalog, ResourceLocation lockedRecipe, String factoryThread, UpgradeSnapshot upgrades, HolderLookup.Provider registries) {
        return new CatalogAttempt(pattern, selector, catalog, lockedRecipe, factoryThread, upgrades, registries);
    }

    private static final class CatalogAttempt implements PatternCompatibilityProof {

        private final PatternRecipeDefinition pattern;
        private final String selector;
        private final RecipeCatalog catalog;
        private final String factoryThread;
        private final UpgradeSnapshot upgrades;
        private final HolderLookup.Provider registries;
        private final List<RecipeCandidate<ItemResourceKey>> candidates;
        private PatternCompatibilityProof proof;
        private Status status = Status.PENDING;
        private int candidateIndex;
        private boolean unsupported;
        private boolean closed;

        private CatalogAttempt(PatternRecipeDefinition pattern, String selector, RecipeCatalog catalog, ResourceLocation lockedRecipe, String factoryThread, UpgradeSnapshot upgrades, HolderLookup.Provider registries) {
            this.pattern = pattern;
            this.selector = selector;
            this.catalog = catalog;
            this.factoryThread = factoryThread;
            this.upgrades = upgrades;
            this.registries = registries;
            candidates = lockedRecipe == null ? catalog.recipes().candidates() : catalog.recipes()
                    .candidate(lockedRecipe.toString()).stream().toList();
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative pattern catalog budget");
            }
            int used = 0;
            while (!closed && status == Status.PENDING && used < budget) {
                if (proof != null) {
                    int work = proof.advance(budget - used);
                    used += work;
                    if (proof.status() == Status.MATCH) {
                        status = Status.MATCH;
                        proof.close();
                        proof = null;
                    } else if (proof.status() != Status.PENDING) {
                        unsupported |= proof.status() == Status.UNSUPPORTED;
                        proof.close();
                        proof = null;
                        candidateIndex++;
                    } else if (work == 0) {
                        break;
                    }
                    continue;
                }
                used++;
                if (candidateIndex == candidates.size()) {
                    status = unsupported ? Status.UNSUPPORTED : Status.NO_MATCH;
                    continue;
                }
                var candidate = candidates.get(candidateIndex);
                var recipe = catalog.definition(candidate.id());
                String thread = factoryThread == null ? "" : factoryThread;
                if (recipe == null || !recipe.executionOptions().accepts(thread) || factoryThread != null && !FactoryThreadPreset
                        .accepts(catalog.machineId(), factoryThread, ResourceLocation.parse(candidate.id()))) {
                    candidateIndex++;
                    continue;
                }
                proof = prepareMatch(pattern, selector, recipe, upgrades, registries);
            }

            return used;
        }

        @Override
        public void close() {
            closed = true;
            if (proof != null) {
                proof.close();
                proof = null;
            }
        }
    }

    private static final class MatchAttempt implements PatternCompatibilityProof {

        private final PatternRecipeDefinition pattern;
        private final String selector;
        private final MachineRecipe recipe;
        private final HolderLookup.Provider registries;
        private final PatternNativeDeclarationProof nativeDeclaration;
        private Iterator<Map.Entry<PatternResourceKey, Long>> outputs;
        private PatternCompatibilityProof ingredients;
        private Status status = Status.PENDING;

        private MatchAttempt(PatternRecipeDefinition pattern, String selector, MachineRecipe recipe, UpgradeSnapshot upgrades, HolderLookup.Provider registries) {
            this.pattern = pattern;
            this.selector = selector;
            this.recipe = recipe;
            this.registries = registries;
            nativeDeclaration = new PatternNativeDeclarationProof(recipe, upgrades, registries);
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative pattern match budget");
            }
            int used = 0;
            while (status == Status.PENDING && used < budget) {
                if (!nativeDeclaration.complete()) {
                    used += nativeDeclaration.advance(budget - used);
                    if (nativeDeclaration.complete() && !nativeDeclaration.supported()) {
                        status = Status.UNSUPPORTED;
                    }
                } else if (ingredients != null) {
                    int work = ingredients.advance(budget - used);
                    used += work;
                    status = ingredients.status();
                    if (work == 0 && status == Status.PENDING) {
                        break;
                    }
                } else {
                    used++;
                    if (outputs == null) {
                        outputs = pattern.outputs().entrySet().iterator();
                    } else if (!outputs.hasNext()) {
                        status = Status.NO_MATCH;
                    } else {
                        var output = outputs.next();
                        if (Objects.equals(nativeDeclaration.outputs().get(output.getKey()), output.getValue())) {
                            ingredients = new PatternIngredientInputs(
                                    recipe.inputs(),
                                    recipe.ingredientArrays().inputs(),
                                    recipe.scriptOptions().itemCallbacks())
                                    .begin(pattern.inputs(), nativeDeclaration.inputs(selector), selector, registries);
                        }
                    }
                }
            }

            return used;
        }

        @Override
        public void close() {
            if (ingredients != null) {
                ingredients.close();
            }
        }
    }

    private PatternRecipeChecks() {}
}
