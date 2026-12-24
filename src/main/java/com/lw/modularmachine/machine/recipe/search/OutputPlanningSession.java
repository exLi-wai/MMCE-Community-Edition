package com.lw.modularmachine.machine.recipe.search;

import java.util.Optional;
import java.util.Set;

/**
 * A selected witness stays private until all typed additions have been frozen.
 */
abstract class OutputPlanningSession<K> {

    private final boolean empty;
    private RecipePlanner.Status status;
    private RecipePlanner.Session<K> session;
    private RecipePlan<K> selected;
    private int insertionIndex;

    OutputPlanningSession(boolean empty) {
        this.empty = empty;
        status = empty ? RecipePlanner.Status.SELECTED : RecipePlanner.Status.BUDGET_EXHAUSTED;
    }

    public final RecipePlanner.Status status() {
        return status;
    }

    public final Set<K> discardedOverflow() {
        return session == null ? Set.of() : session.discardedOverflow();
    }

    final RecipePlan<K> selected() {
        return selected;
    }

    public final RecipePlanner.SearchResult<K> advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative output planning budget");
        }
        if (empty) {
            throw new IllegalStateException("Empty output needs no planning");
        }
        if (status != RecipePlanner.Status.BUDGET_EXHAUSTED) {
            return result(0);
        }
        int used = 0;
        if (session == null) {
            used = captureInputs(budget);
            if (used == budget || !captureComplete()) {
                return result(used);
            }
            session = openSession();
            used++;
        }
        if (selected == null) {
            var planned = session.advance(budget - used);
            used += planned.workUsed();
            if (planned.status() != RecipePlanner.Status.SELECTED) {
                status = planned.status();
                return result(used);
            }
            selected = planned.plan().orElseThrow();
        }
        while (used < budget && insertionIndex < selected.insertions().size()) {
            used++;
            add(selected.insertions().get(insertionIndex++));
        }
        while (used < budget) {
            used++;
            if (freezeStep()) {
                status = RecipePlanner.Status.SELECTED;
                break;
            }
        }

        return result(used);
    }

    private RecipePlanner.SearchResult<K> result(int used) {
        return new RecipePlanner.SearchResult<>(
                status,
                status == RecipePlanner.Status.SELECTED ? Optional.of(selected) : Optional.empty(),
                used);
    }

    abstract int captureInputs(int budget);

    abstract boolean captureComplete();

    abstract RecipePlanner.Session<K> openSession();

    abstract void add(RecipePlan.Insertion<K> insertion);

    /** Spend one unit on a group or final publication. */
    abstract boolean freezeStep();
}
