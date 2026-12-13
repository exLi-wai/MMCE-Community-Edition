package com.lw.modularmachine.machine.recipe.resource.fluid;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipePortSnapshot;
import com.lw.modularmachine.machine.recipe.execution.TickInputAllocation;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.data.FluidRecipeData;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.Run;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.search.FluidOutputLayout;
import com.lw.modularmachine.machine.recipe.search.FluidResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.HolderLookup;

/** Detached Fluid tick capture, independent row draws and allocation in one owner allowance. */
final class FluidTickPlanning implements TickOutputWork.Plan {
  private enum Phase {
    OUTPUT_PORTS,
    RUN,
    INPUT_PORTS,
    INPUT_ROW,
    INPUT_SAMPLE,
    INPUT_EMIT,
    OUTPUT_ROW,
    OUTPUT_SAMPLE,
    OUTPUT_EMIT,
    OUTPUT_CLAIMS,
    INPUT_ALLOCATION,
    OUTPUT_LAYOUT
  }

  private record Tank(
      Object address,
      String part,
      long revision,
      String selector,
      FluidResourceKey fluid,
      long amount,
      long capacity) implements FluidOutputLayout.Tank {
  }

  private static final class Source {
    private final List<TickInputAllocation.Supply<FluidResourceKey>> supplies = new ArrayList<>();
    private final Set<String> selectors = new HashSet<>();
  }

  private final long structureRevision;
  private final long definitionEpoch;
  private final HolderLookup.Provider registries;
  private List<Run<FluidRecipeData>> runs;
  private List<Source> sources = new ArrayList<>();
  private List<Tank> tanks = new ArrayList<>();
  private Set<String> outputSelectors = new HashSet<>();
  private List<TickInputAllocation.Demand<FluidResourceKey>> demands = new ArrayList<>();
  private Map<FluidResourceKey, Long> outputTotals = new LinkedHashMap<>();
  private List<RecipeCandidate.Output<FluidResourceKey>> outputClaims = new ArrayList<>();
  private Iterator<Map.Entry<FluidResourceKey, Long>> outputEntries;
  private TickInputAllocation<FluidResourceKey> inputs;
  private FluidOutputLayout.Planning outputs;
  private FluidTickSampling sampling;
  private FluidResourceKey rowKey;
  private String rowSelector;
  private int rowAmount;
  private Phase phase = Phase.OUTPUT_PORTS;
  private TickStatus status = TickStatus.PENDING;
  private int runIndex;
  private int portIndex;
  private int rowIndex;
  private boolean closed;

  // Only the current visit owns these views. Shared queue work never holds live
  // tickets, ports or block entities after the resource caller returns.
  private RecipeExecutionTicket fresh;
  private RecipeExecutionTicket currentSource;

  FluidTickPlanning(RecipeExecutionTicket ticket, List<Run<FluidRecipeData>> runs) {
    structureRevision = ticket.structureRevision();
    definitionEpoch = ticket.definitionEpoch();
    registries = ticket.level().registryAccess();
    this.runs = List.copyOf(runs);
    attach(ticket);
  }

  boolean matches(RecipeExecutionTicket ticket, List<Run<FluidRecipeData>> currentRuns) {
    if (closed || status == TickStatus.STALE || ticket.structureRevision() != structureRevision
        || ticket.definitionEpoch() != definitionEpoch || !runs.equals(currentRuns)) {
      return false;
    }
    attach(ticket);
    return true;
  }

  private void attach(RecipeExecutionTicket ticket) {
    fresh = ticket;
    currentSource = null;
  }

  void detach() {
    fresh = null;
    currentSource = null;
  }

  @Override
  public boolean pending() {
    return !closed && status == TickStatus.PENDING;
  }

  @Override
  public int advance(int budget) {
    if (closed || budget < 0) {
      throw new IllegalArgumentException("Closed Fluid tick planning or negative budget");
    }
    if (fresh == null) {
      return 0;
    }
    int used = 0;
    try {
      while (pending() && used < budget) {
        if (phase == Phase.INPUT_SAMPLE || phase == Phase.OUTPUT_SAMPLE) {
          used += sampling.advance(budget - used);
          if (sampling.complete()) {
            phase = phase == Phase.INPUT_SAMPLE ? Phase.INPUT_EMIT : Phase.OUTPUT_EMIT;
          }
        } else if (phase == Phase.INPUT_ALLOCATION && inputs != null) {
          used += inputs.advance(budget - used);
          switch (inputs.status()) {
            case PENDING -> {
            }
            case INSUFFICIENT -> status = TickStatus.INSUFFICIENT;
            case STALE -> status = TickStatus.STALE;
            case READY -> phase = Phase.OUTPUT_LAYOUT;
          }
        } else if (phase == Phase.OUTPUT_LAYOUT && outputs != null) {
          used += outputs.advance(budget - used).workUsed();
          if (outputs.status() != RecipePlanner.Status.BUDGET_EXHAUSTED) {
            status = outputs.status() == RecipePlanner.Status.SELECTED ? TickStatus.READY : TickStatus.OUTPUT_BLOCKED;
          }
        } else {
          used++;
          step();
        }
      }
      return used;
    } catch (RuntimeException | Error failure) {
      close();
      throw failure;
    }
  }

  private void step() {
    switch (phase) {
      case OUTPUT_PORTS -> captureOutputPort();
      case RUN -> beginRun();
      case INPUT_PORTS -> captureInputPort();
      case INPUT_ROW -> beginInputRow();
      case INPUT_EMIT -> emitInput();
      case OUTPUT_ROW -> beginOutputRow();
      case OUTPUT_EMIT -> emitOutput();
      case OUTPUT_CLAIMS -> captureOutputClaim();
      case INPUT_ALLOCATION -> {
        if (demands.isEmpty()) {
          phase = Phase.OUTPUT_LAYOUT;
        } else {
          inputs = new TickInputAllocation<>(structureRevision, definitionEpoch,
              runs.stream().map(Run::run).toList(), sources.stream().map(source -> source.supplies).toList(), demands);
        }
      }
      case OUTPUT_LAYOUT -> {
        if (outputClaims.isEmpty()) {
          status = TickStatus.READY;
        } else {
          outputs = new FluidOutputLayout(structureRevision, tanks, registries).planClaims(outputClaims);
        }
      }
      default -> throw new IllegalStateException("Invalid Fluid tick planning phase");
    }
  }

  private Tank tank(RecipePortSnapshot port) {
    var fluid = port.fluid();
    return new Tank(port.detachedPhysicalIdentity(), port.partId(), port.revision(), port.selector(),
        fluid.isEmpty() ? null : new FluidResourceKey(fluid, registries), port.fluidAmount(), port.capacity());
  }

  private TickInputAllocation.Supply<FluidResourceKey> supply(RecipePortSnapshot port) {
    var fluid = port.fluid();
    return new TickInputAllocation.Supply<>(port.detachedPhysicalIdentity(), port.partId(), port.revision(),
        port.inputGroup(), port.selector(), fluid.isEmpty() ? null : new FluidResourceKey(fluid, registries), port.fluidAmount());
  }

  private void captureOutputPort() {
    if (portIndex == fresh.ports().size()) {
      portIndex = 0;
      phase = Phase.RUN;
      return;
    }
    var port = fresh.ports().get(portIndex++);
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
    if (!run.matchesInputGroups(fresh) || source() == null) {
      status = TickStatus.STALE;
      return;
    }
    sources.add(new Source());
    portIndex = rowIndex = 0;
    phase = Phase.INPUT_PORTS;
  }

  private RecipeExecutionTicket source() {
    if (currentSource == null) {
      currentSource = fresh.forRun(runs.get(runIndex).run()).orElse(null);
    }
    return currentSource;
  }

  private void captureInputPort() {
    var source = source();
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
    sampling = new FluidTickSampling(rowAmount, row.parallelUnaffected() ? 1 : value.run().parallelInstances(),
        row.chance(), value.run().randomSeed(), RecipeModifier.Io.INPUT, value.run().progress(), rowIndex);
    phase = Phase.INPUT_SAMPLE;
  }

  private void emitInput() {
    demands.add(new TickInputAllocation.Demand<>(sources.size() - 1, rowSelector, rowKey, rowAmount, sampling.amount()));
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
      currentSource = null;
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
    sampling = new FluidTickSampling(fluid.getAmount(), row.parallelUnaffected() ? 1 : value.run().parallelInstances(),
        row.chance(), value.run().randomSeed(), RecipeModifier.Io.OUTPUT, value.run().progress(), rowIndex);
    phase = Phase.OUTPUT_SAMPLE;
  }

  private void emitOutput() {
    int amount = sampling.amount();
    if (amount > 0) {
      outputTotals.merge(rowKey, (long) amount, Math::addExact);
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
      phase = Phase.INPUT_ALLOCATION;
      return;
    }
    var entry = outputEntries.next();
    outputClaims.add(new RecipeCandidate.Output<>(entry.getKey(), entry.getValue()));
  }

  TickResult prepared() {
    if (closed || fresh == null) {
      throw new IllegalStateException("Fluid tick planning has no current caller view");
    }
    if (status == TickStatus.PENDING) {
      return TickResult.pending();
    }
    if (status == TickStatus.STALE) {
      return TickResult.failed(status);
    }
    var ticket = fresh;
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
        if (index == tanks.size() || !tank(port).equals(tanks.get(index++))
            || outputPorts.putIfAbsent(port.partId(), port) != null) {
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
        changes.add(new FluidTickResourceExecution.Change(port,
            port.fluid().copyWithAmount(Math.toIntExact(debit.amount())), RecipeModifier.Io.INPUT));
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

  private TickResult stale() {
    status = TickStatus.STALE;
    return TickResult.failed(status);
  }

  @Override
  public void close() {
    closed = true;
    detach();
    if (sampling != null) {
      sampling.close();
      sampling = null;
    }
    if (inputs != null) {
      inputs.close();
      inputs = null;
    }
    runs = List.of();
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
