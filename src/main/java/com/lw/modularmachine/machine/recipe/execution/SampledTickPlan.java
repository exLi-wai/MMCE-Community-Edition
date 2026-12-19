package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import java.util.List;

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
    if (closed
        || status == TickStatus.STALE
        || ticket.structureRevision() != structureRevision
        || ticket.definitionEpoch() != definitionEpoch
        || !runs.equals(currentRuns)) {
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
        used += advanceStep(budget - used);
      }
      return used;
    } catch (RuntimeException | Error failure) {
      close();
      throw failure;
    }
  }

  /** A deterministic draw may advance the phase without spending work. */
  protected abstract int advanceStep(int budget);

  protected final boolean inputsReady(TickInputAllocation.Status result) {
    switch (result) {
      case READY -> {
        return true;
      }
      case INSUFFICIENT -> status = TickStatus.INSUFFICIENT;
      case STALE -> status = TickStatus.STALE;
      case PENDING -> {
      }
    }
    return false;
  }

  protected final int outputProgress(RecipePlanner.SearchResult<?> result) {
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
    detach();
    runs = List.of();
  }
}
