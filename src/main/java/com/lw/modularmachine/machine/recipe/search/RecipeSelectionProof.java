package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;

import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Internal final choice fence. A fresh debit witness alone says nothing about a
 * previously skipped group, a better rank, or a larger parallel batch. A lost
 * proof sends the owner back through budgeted catalog search.
 */
public final class RecipeSelectionProof {

    private record Exclusion(RecipeSearchFailureLedger quantities, int rankLimit) {}

    /**
     * Ordinary hatches are shared by all delivery and independent views of this
     * capture and input group.
     */
    private static final class PhysicalGroup {

        private final RecipeExecutionTicket ticket;
        private final List<Exclusion> exclusions = new ArrayList<>();
        private final BitSet allocations = new BitSet();
        private Exclusion exactParallel;
        private final BitSet tankCandidates = new BitSet();
        private boolean checkOutputs;
        private boolean strict;

        private PhysicalGroup(RecipeExecutionTicket ticket) {
            this.ticket = ticket;
        }
    }

    private final RecipeCatalog catalog;
    private final RecipeExecutionTicket root;
    private final StartupItemIndex index;
    private final int parallelLimit;
    private final Object patternChoice;
    private final Map<Integer, PhysicalGroup> shared = new LinkedHashMap<>();
    private final List<PhysicalGroup> retries = new ArrayList<>();
    private final Set<RecipeSearchResource.FailureProof> resourceExclusions = new LinkedHashSet<>();
    private int failureCursor;
    private int checkCursor;
    private PhysicalGroup pendingParallel;
    private int parallelRank;
    private boolean strictRoot;
    private boolean superseded;

    RecipeSelectionProof(RecipeCatalog catalog, StartupItemIndex index, RecipeExecutionTicket root, int parallelLimit) {
        this.root = root;
        this.catalog = catalog;
        this.index = index;
        this.parallelLimit = parallelLimit;
        patternChoice = root.verifiedPatternChoice();
    }

    boolean parallel() {
        return parallelLimit > 1;
    }

    void include(RecipeExecutionTicket ticket, RecipeSearchFailureLedger quantities, BitSet itemCandidates, BitSet admitted, boolean parallel, int rankLimit) {
        if (rankLimit <= 0 && !parallel) {
            return;
        }
        PhysicalGroup group;
        if (root.sharesCapture(ticket)) {
            if (strictRoot || quantities == null) {
                // One exact check of the full root covers all its numeric groups, including
                // views for which the retention limit did not leave a quantity proof.
                strictRoot = true;
                shared.clear();
                return;
            }
            group = shared.computeIfAbsent(ticket.inputGroup(), ignored -> new PhysicalGroup(ticket));
        } else {
            group = new PhysicalGroup(ticket);
            retries.add(group);
        }
        if (quantities == null || index == null || itemCandidates == null || admitted == null) {
            // External global search strategies own the item enumeration. Keep a
            // strict dependency fence for that view and attach typed resource
            // failures separately, without attempting to read an absent index.
            group.strict = true;
            return;
        }
        var exclusion = new Exclusion(quantities, rankLimit);
        if (rankLimit > 0) {
            group.exclusions.add(exclusion);
        }
        // A missing fluid or chemical can reject a rank before admission. Keep
        // the ranks that passed the item query, including those early misses.
        group.tankCandidates.or(itemCandidates.get(0, rankLimit));
        var earlierRanks = admitted.get(0, rankLimit);
        group.allocations.or(earlierRanks);
        if (parallel) {
            group.tankCandidates.set(rankLimit);
            // Only the winning view can enlarge the selected batch. Other views
            // sharing this group's physical hatches have independent quantity proofs.
            if (ticket.patternSource() == null && index != null && index.exactParallelDemand(rankLimit)) {
                group.exactParallel = exclusion;
            } else {
                pendingParallel = group;
                parallelRank = rankLimit;
            }
        }
        group.checkOutputs |= parallel || !earlierRanks.isEmpty();
    }

    /** Consume one check or skip one rank. A false result completes this group. */
    boolean includeNextFailure(List<RecipeSearch.ResourceFailure> failures, int rankLimit) {
        if (failureCursor == failures.size()) {
            failureCursor = 0;
            return false;
        }
        var failure = failures.get(failureCursor);
        if (failure.rank() < rankLimit) {
            var checks = failure.proof().checks();
            if (checkCursor < checks.size()) {
                resourceExclusions.add(checks.get(checkCursor++));
                if (checkCursor < checks.size()) {
                    return true;
                }
            }
        }
        checkCursor = 0;
        failureCursor++;
        return true;
    }

    // Use the plan's resumable allocation, not summed matcher counts: tags
    // and tools can compete for the same physical slots. A full allocation
    // exempts only this winner, never earlier groups or higher priorities.
    RecipeStartPlan.InputLimit prepareParallelInputs(RecipeStartPlan plan, int budget) {
        if (pendingParallel == null || strictRoot) {
            return new RecipeStartPlan.InputLimit(true, 0, 0);
        }
        var inputs = plan.prepareInputLimit(parallelLimit, budget);
        if (inputs.complete()) {
            if (inputs.maximum() < parallelLimit) {
                pendingParallel.allocations.set(parallelRank);
            }
            pendingParallel = null;
        }
        return inputs;
    }

    public boolean superseded() {
        return superseded;
    }

    public boolean current() {
        if (superseded || pendingParallel != null && !strictRoot) {
            return false;
        }
        for (var exclusion : resourceExclusions) {
            if (!exclusion.current()) {
                superseded = true;
                return false;
            }
        }
        for (var group : retries) {
            if (!current(group)) {
                superseded = true;
                return false;
            }
        }
        for (var group : shared.values()) {
            if (!current(group)) {
                superseded = true;
                return false;
            }
        }
        // Keep the choice attached to this particular verification, including
        // when a rejected candidate is replaced during the same search.
        superseded = strictRoot && !exact(root) || !root.patternSelectionCurrent() || patternChoice != root.verifiedPatternChoice();
        return !superseded;
    }

    private boolean exact(RecipeExecutionTicket ticket) {
        return catalog.hasExternalSearchStrategies() ? ticket.dependenciesCurrent() : ticket.builtinSearchMissCurrent();
    }

    private boolean current(PhysicalGroup group) {
        if (group.strict) {
            return exact(group.ticket);
        }
        var gains = new Object2LongOpenHashMap<ItemResourceKey>();
        for (var hatch : group.ticket.hatches()) {
            // The discovery fence checks the independent stores and all shares once,
            // including shares that did not own an eligible group in this pass.
            if (hatch.patternInput()) {
                continue;
            }
            if (hatch.kind() == HatchKind.ITEM_OUTPUT && !group.checkOutputs) {
                // Output space cannot revive an absent or quantity-blocked input.
                // The selected plan always revalidates its own output reservation.
                continue;
            }
            if (hatch.kind() != HatchKind.ITEM_INPUT && hatch.kind() != HatchKind.ITEM_OUTPUT && !catalog.usesTank(group.tankCandidates, hatch.kind(), hatch.selector())) {
                continue;
            }
            if (!hatch.selectionCurrent(catalog.recipes().outputKeys(), (key, amount) -> gains.addTo(key, amount))) {
                return false;
            }
        }
        if (gains.isEmpty()) {
            return true;
        }
        if (index.hasUntrackedDemand(group.allocations)) {
            return false;
        }
        if (group.exactParallel != null) {
            var selected = catalog.recipes().entries().get(group.exactParallel.rankLimit());
            if (group.exactParallel.quantities().canIncreaseParallel(selected.input, gains, parallelLimit)) {
                return false;
            }
        }
        if (group.allocations.isEmpty() && group.exclusions.isEmpty()) {
            return true;
        }
        var aliases = new Object2LongOpenHashMap<ItemResourceKey>();
        for (var gain : gains.object2LongEntrySet()) {
            var key = gain.getKey();
            var exact = catalog.exactItemInputMatcher(key);
            if (exact != null) {
                aliases.addTo(exact.condition(), gain.getLongValue());
            }
            for (var matcher : catalog.itemInputMatchers(key.item())) {
                if (matcher.matches(key)) {
                    aliases.addTo(matcher.condition(), gain.getLongValue());
                }
            }
        }
        // An additional legal member can solve overlapping rows even within a
        // threshold interval. Only rebuild allocations that can use that member.
        if (catalog.itemCandidatesAffectedBy(aliases.keySet()).intersects(group.allocations)) {
            return false;
        }
        for (var exclusion : group.exclusions) {
            for (var alias : aliases.object2LongEntrySet()) {
                if (exclusion.quantities().restoresWatch(index, alias.getKey(), alias.getLongValue(), exclusion.rankLimit())) {
                    return false;
                }
            }
        }
        return true;
    }
}
