package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.Run;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * Internal execution of read-only hatch conditions checked at startup and on
 * each paid tick.
 */
public final class ConditionRecipeExecution<D> implements RecipeResourceExecution.Tick<D> {

    public interface Planning extends RecipeResourceExecution.Output {

        boolean missingHatch();

        boolean witnessCurrent();

        @Override
        default boolean searchCurrent(RecipeExecutionTicket ticket) {
            return status() == Status.READY && witnessCurrent();
        }
    }

    private final RecipeResourceType<D> type;
    private final BiFunction<RecipeExecutionTicket, Iterator<D>, Planning> planner;

    private ConditionRecipeExecution(RecipeResourceType<D> type, BiFunction<RecipeExecutionTicket, Iterator<D>, Planning> planner) {
        this.type = type;
        this.planner = planner;
    }

    public static <D> void register(RecipeResourceType<D> type, BiFunction<RecipeExecutionTicket, Iterator<D>, Planning> planner, String outputError, RecipeResourceExecution.Validation<D> validation) {
        RecipeResourceExecutionRegistry.registerPlannedStart(
                type,
                input -> new ResourcePlanningSequence(List.of()),
                (ticket, data) -> planner.apply(ticket, data.iterator()),
                new ConditionRecipeExecution<>(type, planner),
                (ticket, runs) -> {
                    throw new IllegalStateException(outputError);
                },
                (data, instances) -> data,
                validation);
    }

    @Override
    public boolean required(D data) {
        return type.hasInputs(data);
    }

    @Override
    public TickResult prepare(StructureService.StructureSubject owner, List<Run<D>> runs) {
        var ticket = RecipeExecutionTicket.captureComponents(owner).orElse(null);
        if (ticket == null) {
            return TickResult.failed(TickStatus.STALE);
        }
        long now = ticket.level().getGameTime();
        var stamps = runs.stream().map(run -> new RunStamp<>(run.run().runId(), run.run().progress(), run.data())).toList();
        var pending = TickOutputWork.forOwner(owner).visit(
                now,
                Pending.class,
                type,
                stamps.getFirst().id(),
                previous -> previous.matches(ticket, stamps, now),
                () -> new Pending(ticket, stamps, planner.apply(ticket, stamps.stream().map(RunStamp::data).iterator()), now));

        return pending.result(ticket);
    }

    record RunStamp<D>(UUID id, int progress, D data) {}

    static final class Pending implements TickOutputWork.Plan {

        private final RecipeExecutionTicket source;
        private final List<? extends RunStamp<?>> runs;
        private Planning planning;
        private long checkedTick;

        Pending(RecipeExecutionTicket source, List<? extends RunStamp<?>> runs, Planning planning, long now) {
            this.source = source;
            this.runs = runs;
            this.planning = planning;
            checkedTick = now;
        }

        boolean matches(RecipeExecutionTicket fresh, List<? extends RunStamp<?>> current, long now) {
            // A negative result only applies to the tick in which it was checked.
            return planning != null && runs.equals(current) && source.canRebindPreparation(fresh) && (pending() || planning.searchCurrent(fresh) || checkedTick == now);
        }

        @Override
        public int advance(int budget) {
            RecipeResourcePlanning.Progress progress;
            try {
                progress = planning.advance(budget);
            } catch (UpgradeRecipeCheckHandlers.StaleException stale) {
                // Another resource may be servicing the queue. Invalidate only this
                // condition and charge the full slice because no work count returned.
                close();
                return budget;
            }
            checkedTick = source.level().getGameTime();
            return progress.workUsed();
        }

        @Override
        public boolean pending() {
            return planning != null && planning.status() == RecipeResourcePlanning.Status.PENDING;
        }

        TickResult result(RecipeExecutionTicket ticket) {
            if (planning == null) {
                return TickResult.failed(TickStatus.STALE);
            }
            if (pending()) {
                return TickResult.pending();
            }
            if (planning.missingHatch()) {
                return TickResult.failed(TickStatus.MISSING_INPUT);
            }
            if (planning.status() == RecipeResourcePlanning.Status.REJECTED) {
                return TickResult.failed(TickStatus.INSUFFICIENT);
            }
            var proof = planning.prepared(ticket);

            return proof == null ? TickResult.failed(TickStatus.STALE) : TickResult.ready(proof);
        }

        @Override
        public void close() {
            if (planning != null) {
                var previous = planning;
                planning = null;
                previous.close();
            }
        }
    }
}
