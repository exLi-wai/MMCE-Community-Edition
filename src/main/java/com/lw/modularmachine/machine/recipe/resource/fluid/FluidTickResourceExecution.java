package com.lw.modularmachine.machine.recipe.resource.fluid;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.component.ResourceStartLeases;
import com.lw.modularmachine.machine.recipe.execution.PatternInputTransaction;
import com.lw.modularmachine.machine.recipe.execution.RecipeCommitGuard;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeFluidLeases;
import com.lw.modularmachine.machine.recipe.execution.RecipeHatchSnapshot;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.resource.data.FluidRecipeData;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.machine.structure.StructureService;

import net.neoforged.neoforge.fluids.FluidStack;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult.failed;

/**
 * Main-thread tick preparation captures full input proof and sampled writes;
 * the returned participant joins the owner's resource/progress transaction.
 * Output plans stay with their batch while its claims and tank images match.
 */
public final class FluidTickResourceExecution {

    record Change(RecipeHatchSnapshot hatch, FluidStack amount, RecipeModifier.Io io) {}

    private FluidTickResourceExecution() {}

    public static RecipeResourceExecution.Validation<FluidRecipeData> validation() {
        return (data, registries) -> {
            for (var rows : List.of(data.perTickInputs(), data.perTickOutputs())) {
                for (var row : rows) {
                    if (row.parallelUnaffected()) {
                        throw new IllegalArgumentException("Per-tick fluids cannot ignore parallel instances");
                    }
                }
            }
        };
    }

    public static RecipeResourceExecution.Start<FluidRecipeData> start() {
        return inputs -> PreparedRecipeResource.empty();
    }

    public static RecipeResourceExecution.Admission<FluidRecipeData> admission() {
        // The engine checks upgraded/frozen int boundaries before payment.
        // Independent factory runs keep separate fluid stacks; shared totals are long.
        return input -> ResourcePlanningSequence.ready();
    }

    public static RecipeResourceExecution.Freeze<FluidRecipeData> freeze() {
        // The existing engine-owned freeze applies rounded upgrades and instances.
        return (data, instances) -> data;
    }

    public static RecipeResourceExecution.Finish<FluidRecipeData> finish() {
        return (ticket, runs) -> new RecipeResourceExecution.Output() {

            @Override
            public Status status() {
                return Status.READY;
            }

            @Override
            public Progress advance(int budget) {
                return new Progress(Status.READY, 0);
            }

            @Override
            public PreparedRecipeResource prepared(RecipeExecutionTicket checked) {
                return PreparedRecipeResource.empty();
            }
        };
    }

    public static RecipeResourceExecution.Tick<FluidRecipeData> tick() {
        return new RecipeResourceExecution.Tick<>() {

            @Override
            public boolean required(FluidRecipeData data) {
                return !data.perTickInputs().isEmpty() || !data.perTickOutputs().isEmpty();
            }

            @Override
            public RecipeResourceExecution.TickResult prepare(StructureService.StructureSubject owner, List<RecipeResourceExecution.Run<FluidRecipeData>> runs) {
                var ticket = RecipeExecutionTicket.captureTickFluids(owner).orElse(null);
                if (ticket == null) {
                    return failed(RecipeResourceExecution.TickStatus.STALE);
                }

                return TickOutputWork.forOwner(owner).prepare(
                        ticket.level().getGameTime(),
                        FluidTickPlanning.class,
                        RecipeResourceDefinitions.FLUID,
                        runs.getFirst().run().runId(),
                        previous -> previous.rebind(ticket, runs),
                        () -> new FluidTickPlanning(ticket, runs));
            }
        };
    }

    static final class Batch implements PreparedRecipeResource.HatchBatch {

        private final List<RecipeExecutionTicket> proofs;
        private final RecipeExecutionTicket outputProof;
        private final List<Change> changes;
        private final RecipeResourceTransaction transaction = new RecipeResourceTransaction();
        private final Map<Object, ResourceStartLeases.FluidStartLease> leases = new LinkedHashMap<>();

        Batch(List<RecipeExecutionTicket> proofs, RecipeExecutionTicket outputProof, List<Change> changes) {
            this.proofs = List.copyOf(proofs);
            this.outputProof = outputProof;
            this.changes = List.copyOf(changes);
        }

        @Override
        public boolean current() {
            return RecipeCommitGuard.validateViews(outputProof, proofs);
        }

        @Override
        public void addPatterns(PatternInputTransaction patterns) {
            for (var change : changes) {
                if (change.io() == RecipeModifier.Io.INPUT && change.hatch().patternInput()) {
                    patterns.consumeFluid(change.hatch(), change.amount());
                }
            }
        }

        @Override
        public void reserveHatches() {
            var phase = transaction.phase();
            for (var change : changes) {
                if (change.hatch().patternInput()) {
                    continue;
                }
                leases.computeIfAbsent(
                        change.hatch().physicalIdentity(),
                        ignored -> phase
                                .enlist(RecipeFluidLeases.acquire(change.hatch()), ResourceStartLeases.FluidStartLease::resolve));
            }
        }

        @Override
        public void writeHatches() {
            for (var change : changes) {
                if (change.hatch().patternInput()) {
                    continue;
                }
                var lease = leases.get(change.hatch().physicalIdentity());
                boolean accepted = change.io() == RecipeModifier.Io.OUTPUT ? lease.fillExact(change.amount()) : lease
                        .drainExact(change.amount());
                if (!accepted) {
                    throw new IllegalStateException("Tick fluid allocation changed before commit");
                }
            }
        }

        @Override
        public void resolve(boolean commit) {
            transaction.resolve(commit);
        }

        @Override
        public void publish() {
            RecipeResourceTransaction.publishAll(
                    leases.values(),
                    ResourceStartLeases.FluidStartLease::publish,
                    failed -> ModularMachine.LOGGER.warn("Committed tick fluid notification failed", failed));
        }
    }
}
