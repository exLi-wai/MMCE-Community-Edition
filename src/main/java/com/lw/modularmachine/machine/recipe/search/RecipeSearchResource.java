package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;

import net.minecraft.resources.ResourceLocation;

import com.google.common.collect.Iterables;
import it.unimi.dsi.fastutil.objects.Reference2BooleanMap;
import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Catalog-owned resource adaptation; capture and exact checks run on the server
 * thread.
 */
public interface RecipeSearchResource {

    Captured capture(RecipeExecutionTicket ticket, RecipeSearchResources resources);

    /** Immutable negative observation used to recheck a better rejected candidate. */
    interface FailureProof {

        boolean current();

        /** Independent checks can be bound incrementally and shared across rejected ranks. */
        default List<FailureProof> checks() {
            return List.of(this);
        }
    }

    interface FailureWitness {

        FailureProof failureProof();
    }

    interface Replenishment extends RecipeResourcePlanning {

        boolean waiting();

        boolean requested();

        ResourceLocation nextRequestKey();

        PublicationCost publicationCost(ResourceLocation key);

        Progress advanceRequests(int budget, BooleanSupplier current);
    }

    /**
     * A bounded search-work reservation for publishing one replenishment request.
     */
    record PublicationCost(int workUnits) {

        public PublicationCost {
            if (workUnits < 1) {
                throw new IllegalArgumentException("Replenishment publication cost must be positive");
            }
        }
    }

    interface Recheckable extends RecipeResourcePlanning {

        RecipeResourcePlanning recheck(ReplenishmentProof proof);
    }

    /**
     * A sliced stock or capacity check is usable only while its observations remain
     * valid.
     */
    final class ReplenishmentProof {

        private final List<BooleanSupplier> liveChecks = new ArrayList<>();
        private final Map<ResourceLocation, List<BooleanSupplier>> deficitChecks = new HashMap<>();
        private final List<BooleanSupplier> allDeficitChecks = new ArrayList<>();
        private boolean sharedDeficitCredit;
        private final Reference2BooleanMap<Object> connections = new Reference2BooleanOpenHashMap<>();
        private LongSupplier gameTime;
        private long expires = Long.MAX_VALUE;
        private boolean current = true;
        private final Map<Object, Runnable> invalidationActions = new Reference2ObjectOpenHashMap<>();

        public boolean current() {
            if (current && gameTime != null && gameTime.getAsLong() > expires) {
                invalidate();
            }
            return current;
        }

        public void invalidate() {
            if (!current) {
                return;
            }
            current = false;
            var actions = List.copyOf(invalidationActions.values());
            invalidationActions.clear();
            actions.forEach(Runnable::run);
            liveChecks.clear();
            deficitChecks.clear();
            allDeficitChecks.clear();
            connections.clear();
            gameTime = null;
        }

        /**
         * Detach one observer immediately when this proof expires or its owner ends.
         */
        public void onInvalidation(Object observer, Runnable detach) {
            Objects.requireNonNull(observer, "observer");
            Objects.requireNonNull(detach, "detach");
            if (current()) {
                invalidationActions.putIfAbsent(observer, detach);
            } else {
                detach.run();
            }
        }

        public void observeExpiry(long expires, LongSupplier gameTime) {
            if (expires < this.expires) {
                this.expires = expires;
                this.gameTime = gameTime;
            }
        }

        public void addLiveCheck(BooleanSupplier check) {
            liveChecks.add(check);
        }

        public void observeDeficit(ResourceLocation key, BooleanSupplier check) {
            deficitChecks.computeIfAbsent(key, ignored -> new ArrayList<>()).add(check);
            allDeficitChecks.add(check);
        }

        public void shareDeficitCredit() {
            sharedDeficitCredit = true;
        }

        public void observeConnection(Object hatch, boolean connected, BooleanSupplier connectedNow) {
            observeConnection(hatch, connected, connectedNow, () -> true);
        }

        public void observeConnection(Object hatch, boolean connected, BooleanSupplier connectedNow, BooleanSupplier sourceCurrent) {
            if (!connections.containsKey(hatch)) {
                connections.put(hatch, connected);
                addLiveCheck(() -> connectedNow.getAsBoolean() == connected && sourceCurrent.getAsBoolean());
            } else if (connections.getBoolean(hatch) != connected) {
                invalidate();
            }
        }

        /**
         * Watched observations survive visits. External reads without invalidation and
         * the publication step must both fit this visit's work budget. Adapters reserve
         * the publication step's complete bounded cost, including external probes.
         */
        public RecipeResourcePlanning.Progress publishOne(ResourceLocation key, int remaining, int visitBudget, PublicationCost publicationCost, BooleanSupplier timeLeft, Function<BooleanSupplier, RecipeResourcePlanning.Progress> publish) {
            Objects.requireNonNull(publicationCost, "publicationCost");
            var requested = sharedDeficitCredit ? allDeficitChecks : deficitChecks.getOrDefault(key, List.of());
            int checks = liveChecks.size() + requested.size();
            long completeCost = (long) checks + publicationCost.workUnits();
            if (completeCost > visitBudget || !current()) {
                return new RecipeResourcePlanning.Progress(RecipeResourcePlanning.Status.REJECTED, 0);
            }
            if (completeCost > remaining || !timeLeft.getAsBoolean()) {
                return new RecipeResourcePlanning.Progress(RecipeResourcePlanning.Status.PENDING, 0);
            }
            int used = 0;
            for (var check : Iterables.concat(liveChecks, requested)) {
                used++;
                if (!check.getAsBoolean() || !current() || !timeLeft.getAsBoolean()) {
                    return new RecipeResourcePlanning.Progress(RecipeResourcePlanning.Status.REJECTED, used);
                }
            }
            var published = publish.apply(() -> current() && timeLeft.getAsBoolean());
            if (published.workUsed() > publicationCost.workUnits()) {
                throw new IllegalStateException("Replenishment publication exceeded its reserved work cost");
            }
            return new RecipeResourcePlanning.Progress(
                    published.status(),
                    Math.addExact(used, Math.max(publicationCost.workUnits(), published.workUsed())));
        }
    }

    /**
     * One input group's query and planning state; it never reserves physical
     * resources.
     */
    interface Captured {

        ResourceInputQuery inputs();

        /**
         * Whether this input query is independently sufficient to contribute to the
         * bounded physical-input-miss diagnostic. Other resource queries remain
         * conservative anchors because they may depend on extension semantics.
         */
        default boolean independentPhysicalInputQuery() {
            return false;
        }

        default boolean available(String recipeId, MachineRecipe definition) {
            return true;
        }

        default RecipeResourcePlanning planInput(String recipeId, MachineRecipe definition) {
            return ResourcePlanningSequence.check(() -> available(recipeId, definition));
        }

        default boolean inputCurrent(String recipeId, MachineRecipe definition, RecipeResourcePlanning plan) {
            return available(recipeId, definition);
        }

        default FailureProof failureProof(RecipeResourcePlanning plan) {
            return plan instanceof FailureWitness witness ? witness.failureProof() : null;
        }

        RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition);
    }
}
