package com.lw.modularmachine.machine.recipe.resource.fluid;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeHatchSnapshot;
import com.lw.modularmachine.machine.recipe.execution.SampledTickPlan;
import com.lw.modularmachine.machine.recipe.execution.TickInputAllocation;
import com.lw.modularmachine.machine.recipe.execution.TickRowSampling;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.Run;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.resource.data.FluidRecipeData;
import com.lw.modularmachine.machine.recipe.search.FluidOutputLayout;
import com.lw.modularmachine.machine.recipe.search.FluidResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;

import net.minecraft.core.HolderLookup;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Detached Fluid tick capture, independent row draws and allocation in one
 * owner allowance.
 */
final class FluidTickPlanning extends SampledTickPlan<Run<FluidRecipeData>> {

    private enum Phase {
        OUTPUT_HATCHES,
        RUN,
        INPUT_HATCHES,
        INPUT_ROW,
        INPUT_EMIT,
        OUTPUT_ROW,
        OUTPUT_EMIT,
        OUTPUT_CLAIMS
    }

    private record Tank(
                        Object address,
                        String part,
                        long revision,
                        String selector,
                        FluidResourceKey fluid,
                        long amount,
                        long capacity)
            implements FluidOutputLayout.Tank {}

    private static final class Source {

        private final List<TickInputAllocation.Supply<FluidResourceKey>> supplies = new ArrayList<>();
        private final Set<String> selectors = new HashSet<>();
    }

    private final HolderLookup.Provider registries;
    private List<Source> sources = new ArrayList<>();
    private List<Tank> tanks = new ArrayList<>();
    private Set<String> outputSelectors = new HashSet<>();
    private List<TickInputAllocation.Demand<FluidResourceKey>> demands = new ArrayList<>();
    private Map<FluidResourceKey, Long> outputTotals = new LinkedHashMap<>();
    private List<RecipeCandidate.Output<FluidResourceKey>> outputClaims = new ArrayList<>();
    private Iterator<Map.Entry<FluidResourceKey, Long>> outputEntries;
    private TickInputAllocation<FluidResourceKey> inputs;
    private FluidOutputLayout.Planning outputs;
    private TickRowSampling sampling;
    private FluidResourceKey rowKey;
    private String rowSelector;
    private int rowAmount;
    private Phase phase = Phase.OUTPUT_HATCHES;
    private int runIndex;
    private int hatchIndex;
    private int rowIndex;

    FluidTickPlanning(RecipeExecutionTicket ticket, List<Run<FluidRecipeData>> runs) {
        super(ticket, runs);
        registries = ticket.level().registryAccess();
        attach(ticket);
    }

    @Override
    protected void openInputs() {
        if (!demands.isEmpty()) {
            inputs = new TickInputAllocation<>(
                    structureRevision,
                    definitionEpoch,
                    runs.stream().map(Run::run).toList(),
                    sources.stream().map(source -> source.supplies).toList(),
                    demands);
            allocate(inputs::advance, inputs::status);
        }
    }

    @Override
    protected void openOutputs() {
        if (!outputClaims.isEmpty()) {
            outputs = new FluidOutputLayout(structureRevision, tanks, registries).planClaims(outputClaims);
            planOutputs(outputs::advance);
        }
    }

    @Override
    protected void captureStep() {
        switch (phase) {
            case OUTPUT_HATCHES -> captureOutputHatch();
            case RUN -> beginRun();
            case INPUT_HATCHES -> captureInputHatch();
            case INPUT_ROW -> beginInputRow();
            case INPUT_EMIT -> emitInput();
            case OUTPUT_ROW -> beginOutputRow();
            case OUTPUT_EMIT -> emitOutput();
            case OUTPUT_CLAIMS -> captureOutputClaim();
            default -> throw new IllegalStateException("Invalid Fluid tick planning phase");
        }
    }

    private Tank tank(RecipeHatchSnapshot hatch) {
        var fluid = hatch.fluid();
        return new Tank(
                hatch.detachedPhysicalIdentity(),
                hatch.partId(),
                hatch.revision(),
                hatch.selector(),
                fluid.isEmpty() ? null : new FluidResourceKey(fluid, registries),
                hatch.fluidAmount(),
                hatch.capacity());
    }

    private TickInputAllocation.Supply<FluidResourceKey> supply(RecipeHatchSnapshot hatch) {
        var fluid = hatch.fluid();
        return new TickInputAllocation.Supply<>(
                hatch.detachedPhysicalIdentity(),
                hatch.partId(),
                hatch.revision(),
                hatch.inputGroup(),
                hatch.selector(),
                fluid.isEmpty() ? null : new FluidResourceKey(fluid, registries),
                hatch.fluidAmount());
    }

    private void captureOutputHatch() {
        if (hatchIndex == freshOutputs.hatches().size()) {
            hatchIndex = 0;
            phase = Phase.RUN;
            return;
        }
        var hatch = freshOutputs.hatches().get(hatchIndex++);
        if (hatch.kind() == HatchKind.FLUID_OUTPUT) {
            outputSelectors.add(hatch.selector());
            tanks.add(tank(hatch));
        }
    }

    private void beginRun() {
        if (runIndex == runs.size()) {
            outputEntries = outputTotals.entrySet().iterator();
            phase = Phase.OUTPUT_CLAIMS;
            return;
        }
        var run = runs.get(runIndex).run();
        if (!run.matchesInputGroups(freshInputs) || sourceFor(run) == null) {
            status = TickStatus.STALE;
            return;
        }
        sources.add(new Source());
        hatchIndex = rowIndex = 0;
        phase = Phase.INPUT_HATCHES;
    }

    private void captureInputHatch() {
        var source = sourceFor(runs.get(runIndex).run());
        if (source == null) {
            status = TickStatus.STALE;
            return;
        }
        if (hatchIndex == source.hatches().size()) {
            phase = Phase.INPUT_ROW;
            return;
        }
        var hatch = source.hatches().get(hatchIndex++);
        if (hatch.kind() == HatchKind.FLUID_INPUT) {
            sources.getLast().selectors.add(hatch.selector());
            sources.getLast().supplies.add(supply(hatch));
        }
    }

    private void beginInputRow() {
        var value = runs.get(runIndex);
        if (rowIndex == value.data().perTickInputs().size()) {
            rowIndex = 0;
            phase = Phase.OUTPUT_ROW;
            return;
        }
        var row = value.data().perTickInputs().get(rowIndex);
        if (!sources.getLast().selectors.contains(row.selector())) {
            status = TickStatus.MISSING_INPUT;
            return;
        }
        var fluid = row.stack();
        rowKey = new FluidResourceKey(fluid, registries);
        rowSelector = row.selector();
        rowAmount = fluid.getAmount();
        sampling = TickRowSampling.fluid(
                rowAmount,
                row.parallelUnaffected() ? 1 : value.run().parallelInstances(),
                row.chance(),
                value.run().randomSeed(),
                RecipeModifier.Io.INPUT,
                value.run().progress(),
                rowIndex);
        sample(sampling::advance, sampling::complete);
        phase = Phase.INPUT_EMIT;
    }

    private void emitInput() {
        demands
                .add(new TickInputAllocation.Demand<>(sources.size() - 1, rowSelector, rowKey, rowAmount, sampling.amount()));
        sampling.close();
        sampling = null;
        rowKey = null;
        rowSelector = null;
        rowIndex++;
        phase = Phase.INPUT_ROW;
    }

    private void beginOutputRow() {
        var value = runs.get(runIndex);
        if (rowIndex == value.data().perTickOutputs().size()) {
            runIndex++;
            phase = Phase.RUN;
            return;
        }
        var row = value.data().perTickOutputs().get(rowIndex);
        if (!outputSelectors.contains(row.selector())) {
            status = TickStatus.MISSING_OUTPUT;
            return;
        }
        if (!value.run().canEmitTickOutputs() && value.run().triggeredResources().isEmpty()) {
            rowIndex++;
            return;
        }
        var fluid = row.stack();
        rowKey = new FluidResourceKey(fluid, registries).withSelector(row.selector());
        sampling = TickRowSampling.fluid(
                fluid.getAmount(),
                row.parallelUnaffected() ? 1 : value.run().parallelInstances(),
                row.chance(),
                value.run().randomSeed(),
                RecipeModifier.Io.OUTPUT,
                value.run().progress(),
                rowIndex);
        sample(sampling::advance, sampling::complete);
        phase = Phase.OUTPUT_EMIT;
    }

    private void emitOutput() {
        long amount = sampling.amount();
        if (amount > 0) {
            outputTotals.merge(rowKey, amount, Math::addExact);
        }
        sampling.close();
        sampling = null;
        rowKey = null;
        rowIndex++;
        phase = Phase.OUTPUT_ROW;
    }

    private void captureOutputClaim() {
        if (!outputEntries.hasNext()) {
            outputEntries = null;
            outputTotals = Map.of();
            beginAllocation();
            return;
        }
        var entry = outputEntries.next();
        outputClaims.add(new RecipeCandidate.Output<>(entry.getKey(), entry.getValue()));
    }

    @Override
    protected TickResult bindResult() {
        var ticket = freshInputs;
        var proofs = new ArrayList<RecipeExecutionTicket>();
        var sourceHatches = new ArrayList<List<RecipeHatchSnapshot>>();
        // The final same-tick authorization deliberately remains synchronous. No
        // captured failure or completed random draw is trusted against changed stock.
        for (int sourceIndex = 0; sourceIndex < sources.size(); sourceIndex++) {
            var run = runs.get(sourceIndex).run();
            var proof = ticket.forRun(run).orElse(null);
            if (!run.matchesInputGroups(ticket) || proof == null) {
                return stale();
            }
            var hatches = proof.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.FLUID_INPUT).toList();
            var captured = sources.get(sourceIndex).supplies;
            if (hatches.size() != captured.size()) {
                return stale();
            }
            for (int hatch = 0; hatch < hatches.size(); hatch++) {
                if (!supply(hatches.get(hatch)).equals(captured.get(hatch))) {
                    return stale();
                }
            }
            proofs.add(proof);
            sourceHatches.add(hatches);
        }
        var outputHatches = new LinkedHashMap<String, RecipeHatchSnapshot>();
        int index = 0;
        for (var hatch : ticket.hatches()) {
            if (hatch.kind() == HatchKind.FLUID_OUTPUT) {
                if (index == tanks.size() || !tank(hatch).equals(tanks.get(index++)) || outputHatches.putIfAbsent(hatch.partId(), hatch) != null) {
                    return stale();
                }
            }
        }
        if (index != tanks.size()) {
            return stale();
        }
        if (status != TickStatus.READY) {
            return TickResult.failed(status);
        }
        var changes = new ArrayList<FluidTickResourceExecution.Change>();
        if (inputs != null) {
            for (var debit : inputs.debits()) {
                var hatch = sourceHatches.get(debit.source()).get(debit.hatch());
                changes.add(
                        new FluidTickResourceExecution.Change(
                                hatch,
                                hatch.fluid().copyWithAmount(Math.toIntExact(debit.amount())),
                                RecipeModifier.Io.INPUT));
            }
        }
        if (outputs != null) {
            for (var entry : outputs.additions().entrySet()) {
                var hatch = outputHatches.get(entry.getKey());
                if (hatch == null) {
                    return stale();
                }
                changes.add(new FluidTickResourceExecution.Change(hatch, entry.getValue().stack(), RecipeModifier.Io.OUTPUT));
            }
        }
        return TickResult.ready(new FluidTickResourceExecution.Batch(proofs, ticket, changes));
    }

    @Override
    public void close() {
        super.close();
        if (sampling != null) {
            sampling.close();
            sampling = null;
        }
        if (inputs != null) {
            inputs.close();
            inputs = null;
        }
        sources = List.of();
        tanks = List.of();
        outputSelectors = Set.of();
        demands = List.of();
        outputTotals = Map.of();
        outputClaims = List.of();
        outputEntries = null;
        outputs = null;
        rowKey = null;
        rowSelector = null;
    }
}
