package com.lw.modularmachine.machine.recipe.resource.fluid;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipePortSnapshot;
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
        OUTPUT_PORTS,
        RUN,
        INPUT_PORTS,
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
    private Phase phase = Phase.OUTPUT_PORTS;
    private int runIndex;
    private int portIndex;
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
            case OUTPUT_PORTS -> captureOutputPort();
            case RUN -> beginRun();
            case INPUT_PORTS -> captureInputPort();
            case INPUT_ROW -> beginInputRow();
            case INPUT_EMIT -> emitInput();
            case OUTPUT_ROW -> beginOutputRow();
            case OUTPUT_EMIT -> emitOutput();
            case OUTPUT_CLAIMS -> captureOutputClaim();
            default -> throw new IllegalStateException("Invalid Fluid tick planning phase");
        }
    }

    private Tank tank(RecipePortSnapshot port) {
        var fluid = port.fluid();
        return new Tank(
                port.detachedPhysicalIdentity(),
                port.partId(),
                port.revision(),
                port.selector(),
                fluid.isEmpty() ? null : new FluidResourceKey(fluid, registries),
                port.fluidAmount(),
                port.capacity());
    }

    private TickInputAllocation.Supply<FluidResourceKey> supply(RecipePortSnapshot port) {
        var fluid = port.fluid();
        return new TickInputAllocation.Supply<>(
                port.detachedPhysicalIdentity(),
                port.partId(),
                port.revision(),
                port.inputGroup(),
                port.selector(),
                fluid.isEmpty() ? null : new FluidResourceKey(fluid, registries),
                port.fluidAmount());
    }

    private void captureOutputPort() {
        if (portIndex == freshOutputs.ports().size()) {
            portIndex = 0;
            phase = Phase.RUN;
            return;
        }
        var port = freshOutputs.ports().get(portIndex++);
        if (port.kind() == PortKind.FLUID_OUTPUT) {
            outputSelectors.add(port.selector());
            tanks.add(tank(port));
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
        portIndex = rowIndex = 0;
        phase = Phase.INPUT_PORTS;
    }

    private void captureInputPort() {
        var source = sourceFor(runs.get(runIndex).run());
        if (source == null) {
            status = TickStatus.STALE;
            return;
        }
        if (portIndex == source.ports().size()) {
            phase = Phase.INPUT_ROW;
            return;
        }
        var port = source.ports().get(portIndex++);
        if (port.kind() == PortKind.FLUID_INPUT) {
            sources.getLast().selectors.add(port.selector());
            sources.getLast().supplies.add(supply(port));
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
        var sourcePorts = new ArrayList<List<RecipePortSnapshot>>();
        // The final same-tick authorization deliberately remains synchronous. No
        // captured failure or completed random draw is trusted against changed stock.
        for (int sourceIndex = 0; sourceIndex < sources.size(); sourceIndex++) {
            var run = runs.get(sourceIndex).run();
            var proof = ticket.forRun(run).orElse(null);
            if (!run.matchesInputGroups(ticket) || proof == null) {
                return stale();
            }
            var ports = proof.ports().stream().filter(port -> port.kind() == PortKind.FLUID_INPUT).toList();
            var captured = sources.get(sourceIndex).supplies;
            if (ports.size() != captured.size()) {
                return stale();
            }
            for (int port = 0; port < ports.size(); port++) {
                if (!supply(ports.get(port)).equals(captured.get(port))) {
                    return stale();
                }
            }
            proofs.add(proof);
            sourcePorts.add(ports);
        }
        var outputPorts = new LinkedHashMap<String, RecipePortSnapshot>();
        int index = 0;
        for (var port : ticket.ports()) {
            if (port.kind() == PortKind.FLUID_OUTPUT) {
                if (index == tanks.size() || !tank(port).equals(tanks.get(index++)) || outputPorts.putIfAbsent(port.partId(), port) != null) {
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
                var port = sourcePorts.get(debit.source()).get(debit.port());
                changes.add(
                        new FluidTickResourceExecution.Change(
                                port,
                                port.fluid().copyWithAmount(Math.toIntExact(debit.amount())),
                                RecipeModifier.Io.INPUT));
            }
        }
        if (outputs != null) {
            for (var entry : outputs.additions().entrySet()) {
                var port = outputPorts.get(entry.getKey());
                if (port == null) {
                    return stale();
                }
                changes.add(new FluidTickResourceExecution.Change(port, entry.getValue().stack(), RecipeModifier.Io.OUTPUT));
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
