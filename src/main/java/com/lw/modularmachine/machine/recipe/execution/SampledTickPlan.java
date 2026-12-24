package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

/**
 * Internal lifecycle of a sampled batch. Capture and allocation can span ticks,
 * but each visit must bind its own live views before advancing or proving a
 * result.
 */
public abstract class SampledTickPlan<R> implements TickOutputWork.TicketPlan {

    protected final long structureRevision;
    protected final long definitionEpoch;
    protected List<R> runs;
    protected TickStatus status = TickStatus.PENDING;
    private boolean closed;
    private IntUnaryOperator activeStep;

    protected RecipeExecutionTicket freshInputs;
    protected RecipeExecutionTicket freshOutputs;
    private FrozenRecipeRun sourceRun;
    private RecipeExecutionTicket currentSource;

    protected SampledTickPlan(RecipeExecutionTicket ticket, List<R> runs) {
        structureRevision = ticket.structureRevision();
        definitionEpoch = ticket.definitionEpoch();
        this.runs = List.copyOf(runs);
    }

    public final boolean rebind(RecipeExecutionTicket ticket, List<R> currentRuns) {
        if (closed || status == TickStatus.STALE || ticket.structureRevision() != structureRevision || ticket.definitionEpoch() != definitionEpoch || !runs.equals(currentRuns)) {
            return false;
        }
        detach();
        attach(ticket);
        return true;
    }

    protected void attach(RecipeExecutionTicket ticket) {
        freshInputs = ticket;
        freshOutputs = ticket;
    }

    @Override
    public final void detach() {
        freshInputs = null;
        freshOutputs = null;
        sourceRun = null;
        currentSource = null;
    }

    protected final RecipeExecutionTicket sourceFor(FrozenRecipeRun run) {
        if (sourceRun != run || currentSource == null) {
            currentSource = freshInputs.forRun(run).orElse(null);
            sourceRun = run;
        }
        return currentSource;
    }

    @Override
    public final boolean pending() {
        return !closed && status == TickStatus.PENDING;
    }

    @Override
    public final int advance(int budget) {
        if (closed || budget < 0) {
            throw new IllegalArgumentException("Closed sampled tick plan or negative budget");
        }
        // Another resource may service the queue while this plan is detached.
        if (freshInputs == null) {
            return 0;
        }
        int used = 0;
        try {
            while (pending() && used < budget) {
                if (activeStep != null) {
                    used += activeStep.applyAsInt(budget - used);
                } else {
                    captureStep();
                    used++;
                }
            }
            return used;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    /** One typed capture or emission, including construction of a new sampler. */
    protected abstract void captureStep();

    /**
     * A deterministic draw may complete without spending work. Resume at the
     * emitter.
     */
    protected final void sample(IntUnaryOperator draw, BooleanSupplier complete) {
        activeStep = budget -> {
            int used = draw.applyAsInt(budget);
            if (complete.getAsBoolean()) {
                activeStep = null;
            }
            return used;
        };
    }

    protected abstract void openInputs();

    protected abstract void openOutputs();

    /** Opening each stage spends one unit, even when no rows require allocation. */
    protected final void beginAllocation() {
        activeStep = budget -> {
            activeStep = this::startOutputs;
            openInputs();
            return 1;
        };
    }

    protected final void allocate(IntUnaryOperator advance, Supplier<TickInputAllocation.Status> result) {
        activeStep = budget -> {
            int used = advance.applyAsInt(budget);
            if (inputsReady(result.get())) {
                activeStep = this::startOutputs;
            }
            return used;
        };
    }

    private int startOutputs(int budget) {
        activeStep = null;
        openOutputs();
        if (activeStep == null) {
            status = TickStatus.READY;
        }
        return 1;
    }

    protected final void planOutputs(IntFunction<RecipePlanner.SearchResult<?>> advance) {
        activeStep = budget -> outputProgress(advance.apply(budget));
    }

    private boolean inputsReady(TickInputAllocation.Status result) {
        switch (result) {
            case READY -> {
                return true;
            }
            case INSUFFICIENT -> status = TickStatus.INSUFFICIENT;
            case STALE -> status = TickStatus.STALE;
            case PENDING -> {}
        }
        return false;
    }

    private int outputProgress(RecipePlanner.SearchResult<?> result) {
        status = switch (result.status()) {
            case SELECTED -> TickStatus.READY;
            case NO_MATCH -> TickStatus.OUTPUT_BLOCKED;
            case BUDGET_EXHAUSTED -> TickStatus.PENDING;
        };

        return result.workUsed();
    }

    @Override
    public final TickResult prepared() {
        if (closed || freshInputs == null || freshOutputs == null) {
            throw new IllegalStateException("Sampled tick plan has no current caller view");
        }
        return switch (status) {
            case PENDING -> TickResult.pending();
            case STALE -> TickResult.failed(status);
            default -> bindResult();
        };
    }

    /** Recheck the captured physical image for both successes and shortages. */
    protected abstract TickResult bindResult();

    protected final TickResult stale() {
        status = TickStatus.STALE;
        return TickResult.failed(status);
    }

    @Override
    public void close() {
        closed = true;
        activeStep = null;
        detach();
        runs = List.of();
    }
}
