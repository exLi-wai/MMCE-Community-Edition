package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Resource-specific server strategies; each stage has its own narrow contract.
 */
public final class RecipeResourceExecution {

    private RecipeResourceExecution() {}

    @FunctionalInterface
    public interface Validation<D> {

        /**
         * Validates detached declarations during reload preparation; no world access or
         * writes.
         */
        void validate(D data, HolderLookup.Provider registries);
    }

    public record Input<D>(RecipeExecutionTicket ticket, D data, int instances, Optional<FrozenRecipeRun> run) {

        public Input(RecipeExecutionTicket ticket, D data, int instances) {
            this(ticket, data, instances, Optional.empty());
        }

        public Input {
            Objects.requireNonNull(ticket, "ticket");
            Objects.requireNonNull(data, "data");
            Objects.requireNonNull(run, "run");
            if (instances < 1) {
                throw new IllegalArgumentException("Invalid resource instances");
            }
        }
    }

    /**
     * Data is from the frozen definition; the run also retains its frozen instance
     * count.
     */
    public record Run<D>(FrozenRecipeRun run, D data) {

        public Run {
            Objects.requireNonNull(run, "run");
            Objects.requireNonNull(data, "data");
        }
    }

    @FunctionalInterface
    public interface Start<D> {

        /**
         * Null means the full shared physical input allocation is unavailable. This
         * only prepares private state; it must not acquire resources, register
         * strategies or perform callback/world writes. Parallel probes discard an
         * unacquired value with {@code resolve(false)} to release its observations.
         * Feasibility on the same ticket must be monotone in instances: rejecting a
         * count also rejects every larger count.
         */
        PreparedRecipeResource prepare(List<Input<D>> inputs);
    }

    @FunctionalInterface
    public interface PlannedStart<D> {

        /** Budgeted preparation for deterministic debits specified by frozen data. */
        Preparation prepare(RecipeExecutionTicket ticket, List<D> frozenData);

        default boolean required(RecipeResourceType<D> type, D data) {
            return type.hasInputs(data);
        }

        default RecipeResourcePlanning admission(Supplier<RecipeExecutionTicket> fresh, D data, int instances, Freeze<D> freeze) {
            return prepare(fresh.get(), List.of(freeze.freeze(data, instances)));
        }

        /**
         * Paid preparation retains the same frozen run's sampling identity across
         * visits. Probabilistic resources override this; deterministic resources use
         * their already-scaled startup data.
         */
        default Preparation preparePaid(RecipeExecutionTicket ticket, List<Input<D>> inputs) {
            return prepare(ticket, inputs.stream().map(Input::data).toList());
        }
    }

    @FunctionalInterface
    public interface Admission<D> {

        /**
         * Checks the requested batch's output capacity and resource-specific numeric
         * limits without freezing a run or acquiring resources. Input allocation is
         * checked first. The plan must retain progress and report work; feasibility on
         * the same ticket must be monotone in instances for binary admission.
         * Arithmetic overflow denotes an infeasible count. The ticket is refreshed when
         * this plan is created; continuation uses detached quantities and dependency
         * identity, not the original ticket's same-tick commit proof.
         */
        RecipeResourcePlanning prepare(Input<D> input);
    }

    public interface Tick<D> {

        boolean required(D data);

        TickResult prepare(StructureService.StructureSubject owner, List<Run<D>> runs);
    }

    /**
     * Startup and completion are the only supported payment phases for these
     * resources.
     */
    public static <D> Tick<D> noTick(String error) {
        return new Tick<>() {

            @Override
            public boolean required(D data) {
                return false;
            }

            @Override
            public TickResult prepare(StructureService.StructureSubject owner, List<Run<D>> runs) {
                throw new IllegalStateException(error);
            }
        };
    }

    public enum TickStatus {
        READY,
        STALE,
        MISSING_INPUT,
        MISSING_OUTPUT,
        OUTPUT_BLOCKED,
        INSUFFICIENT,
        /** Detached planning exhausted the owner budget; no participant is usable. */
        PENDING
    }

    public record TickResult(TickStatus status, PreparedRecipeResource prepared) {

        public TickResult {
            Objects.requireNonNull(status, "status");
            if ((status == TickStatus.READY) != (prepared != null)) {
                throw new IllegalArgumentException("Invalid resource tick preparation");
            }
        }

        public static TickResult ready(PreparedRecipeResource prepared) {
            return new TickResult(TickStatus.READY, prepared);
        }

        public static TickResult pending() {
            return new TickResult(TickStatus.PENDING, null);
        }

        public static TickResult failed(TickStatus status) {
            if (status == TickStatus.READY || status == TickStatus.PENDING) {
                throw new IllegalArgumentException("A ready or pending resource tick is not a failure");
            }
            return new TickResult(status, null);
        }
    }

    @FunctionalInterface
    public interface Finish<D> {

        /**
         * Captures a read-only output snapshot. A rejected plan may be discarded and
         * recreated on a later owner tick within the shared output budget, including
         * when only private storage changed and native ticket dependencies did not.
         */
        Output prepare(RecipeExecutionTicket ticket, List<Run<D>> runs);
    }

    /** Freezes one run's amounts exactly once, before that run can be paid. */
    @FunctionalInterface
    public interface Freeze<D> {

        D freeze(D data, int instances);
    }

    /**
     * Detached native fields; no ticket, participant or world authority is
     * retained.
     */
    public interface DefinitionFreeze extends RecipeResourcePlanning {

        /**
         * Read-only fragment available after READY and until close. Empty means the
         * descriptor's original data was empty and its native fields stay unchanged.
         */
        Optional<CompoundTag> frozenFields();
    }

    public interface Preparation extends RecipeResourcePlanning {

        /**
         * After READY, bind the selected witness to this same view's fresh commit proof
         * and resource-specific identities/versions. Create a current participant
         * without reselecting physical resources or writing. Null means the witness
         * cannot be bound; a different owner/view never substitutes for the original
         * preparation context.
         */
        PreparedRecipeResource prepared(RecipeExecutionTicket ticket);
    }

    public interface Output extends Preparation {

        default void addDiscardedOutputHatches(Set<RequiredHatch> hatches) {}

        default boolean searchCurrent(RecipeExecutionTicket ticket) {
            try (var temporary = new RecipeResourceExecutionRegistry.PreparedParticipants()) {
                var result = prepared(ticket);
                if (result == null) {
                    return false;
                }
                temporary.add(result);
                return result.current();
            }
        }
    }
}
