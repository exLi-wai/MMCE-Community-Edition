package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Lazy resource planning steps share one budget and retain private continuation
 * state.
 */
public final class ResourcePlanningSequence implements RecipeResourcePlanning {

    private final List<Supplier<RecipeResourcePlanning>> steps;
    private int cursor;
    private RecipeResourcePlanning current;
    private final List<RecipeResourcePlanning> created = new ArrayList<>();
    private Status status = Status.PENDING;
    private boolean closed;

    public ResourcePlanningSequence(List<Supplier<RecipeResourcePlanning>> steps) {
        this.steps = List.copyOf(steps);
        if (steps.isEmpty()) {
            status = Status.READY;
        }
    }

    /** No work or observations to release. */
    public static RecipeResourcePlanning ready() {
        return new RecipeResourcePlanning() {

            @Override
            public Status status() {
                return Status.READY;
            }

            @Override
            public Progress advance(int budget) {
                return new Progress(Status.READY, 0);
            }
        };
    }

    static RecipeResourcePlanning check(BooleanSupplier available) {
        return new RecipeResourcePlanning() {

            private Status status = Status.PENDING;

            @Override
            public Status status() {
                return status;
            }

            @Override
            public Progress advance(int budget) {
                if (status == Status.PENDING && budget > 0) {
                    status = available.getAsBoolean() ? Status.READY : Status.REJECTED;
                    return new Progress(status, 1);
                }
                return new Progress(status, 0);
            }
        };
    }

    @Override
    public Status status() {
        return status;
    }

    @Override
    public Progress advance(int workBudget) {
        if (closed) {
            throw new IllegalStateException("Resource planning sequence is closed");
        }
        if (workBudget < 0) {
            throw new IllegalArgumentException("Negative resource planning budget");
        }
        int used = 0;
        while (status == Status.PENDING && used < workBudget) {
            if (current == null) {
                current = Objects.requireNonNull(steps.get(cursor).get(), "resource planning step");
                created.add(current);
            }
            if (current.status() == Status.PENDING) {
                var progress = Objects.requireNonNull(current.advance(workBudget - used), "resource planning progress");
                if (progress.workUsed() > workBudget - used || progress.status() != current.status()) {
                    throw new IllegalStateException("Resource planner violated its progress contract");
                }
                used += progress.workUsed();
            }
            if (current.status() == Status.PENDING) {
                return new Progress(Status.PENDING, used);
            }
            if (current.status() == Status.REJECTED) {
                status = Status.REJECTED;
            } else {
                cursor++;
                current = null;
                if (cursor == steps.size()) {
                    status = Status.READY;
                }
            }
        }

        return new Progress(status, used);
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            created.forEach(RecipeResourcePlanning::close);
            created.clear();
            current = null;
        }
    }

    public RecipeSearchResource.FailureProof failureProof() {
        if (current instanceof RecipeSearchResource.FailureWitness witness) {
            return witness.failureProof();
        }
        return null;
    }
}
