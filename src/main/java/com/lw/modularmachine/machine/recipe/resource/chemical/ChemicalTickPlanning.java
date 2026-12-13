package com.lw.modularmachine.machine.recipe.resource.chemical;

import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.recipe.execution.ChemicalRecipeSampling;
import com.lw.modularmachine.machine.recipe.execution.ChemicalTransactions;
import com.lw.modularmachine.machine.recipe.execution.PatternInputTransaction;
import com.lw.modularmachine.machine.recipe.execution.RecipeCommitGuard;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeOutputClaims;
import com.lw.modularmachine.machine.recipe.execution.RecipePortSnapshot;
import com.lw.modularmachine.machine.recipe.execution.TickInputAllocation;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.Run;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.ChemicalOutputLayout;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;

/** Detached Chemical tick capture, sampling and allocation under one owner allowance. */
final class ChemicalTickPlanning implements TickOutputWork.Plan {
  private enum Phase {
    RUNS,
    OUTPUT_PORTS,
    INPUT_RUN,
    INPUT_PORTS,
    INPUT_ROWS,
    INPUT_SAMPLE,
    INPUT_SAMPLED,
    INPUT_DEMANDS,
    OUTPUT_RUN,
    OUTPUT_ROWS,
    OUTPUT_SAMPLE,
    OUTPUT_SAMPLED,
    INPUT_ALLOCATION,
    OUTPUT_LAYOUT
  }

  private record Tank(
      Object address,
      String part,
      long revision,
      String selector,
      ChemicalResourceKey chemical,
      long amount,
      long capacity) implements ChemicalOutputLayout.Tank {
  }

  private static final class Source {
    private final int run;
    private final List<TickInputAllocation.Supply<ResourceLocation>> supplies = new ArrayList<>();
    private final Set<String> selectors = new HashSet<>();

    private Source(int run) {
      this.run = run;
    }
  }

  private final long structureRevision;
  private final long definitionEpoch;
  private List<Run<ChemicalRecipeData>> runs;
  private List<Source> sources = new ArrayList<>();
  private List<Tank> tanks = new ArrayList<>();
  private Set<String> outputSelectors = new HashSet<>();
  private List<TickInputAllocation.Demand<ResourceLocation>> demands = new ArrayList<>();
  private RecipeOutputClaims<ChemicalResourceKey> outputClaims = new RecipeOutputClaims<>();
  private Map<ChemicalResourceKey, Long> full = new LinkedHashMap<>();
  private Map<ChemicalResourceKey, Long> sampled = new LinkedHashMap<>();
  private Iterator<Map.Entry<ChemicalResourceKey, Long>> demandEntries;
  private ChemicalRecipeSampling.Cursor sampling;
  private TickInputAllocation<ResourceLocation> inputs;
  private ChemicalOutputLayout.Planning outputs;
  private Phase phase = Phase.RUNS;
  private TickStatus status = TickStatus.PENDING;
  private boolean inputsRequired;
  private boolean outputsRequired;
  private boolean closed;
  private int runIndex;
  private int portIndex;
  private int rowIndex;
  private int sampledIndex;

  // Present only during this caller's visit. A queued plan never retains a
  // ticket, a source view or a block entity between calls or world ticks.
  private RecipeExecutionTicket freshInputs;
  private RecipeExecutionTicket freshOutputs;
  private RecipeExecutionTicket currentSource;

  ChemicalTickPlanning(RecipeExecutionTicket capture, List<Run<ChemicalRecipeData>> runs) {
    structureRevision = capture.structureRevision();
    definitionEpoch = capture.definitionEpoch();
    this.runs = List.copyOf(runs);
    attach(capture);
  }

  boolean matches(RecipeExecutionTicket capture, List<Run<ChemicalRecipeData>> currentRuns) {
    if (closed || status == TickStatus.STALE
        || capture.structureRevision() != structureRevision || capture.definitionEpoch() != definitionEpoch
        || !runs.equals(currentRuns)) {
      return false;
    }
    attach(capture);
    return true;
  }

  private void attach(RecipeExecutionTicket capture) {
    freshInputs = capture.forPortKind(PortKind.CHEMICAL_INPUT);
    freshOutputs = capture.forPortKind(PortKind.CHEMICAL_OUTPUT);
    currentSource = null;
  }

  void detach() {
    freshInputs = null;
    freshOutputs = null;
    currentSource = null;
  }

  @Override
  public boolean pending() {
    return !closed && status == TickStatus.PENDING;
  }

  @Override
  public int advance(int budget) {
    if (closed || budget < 0) {
      throw new IllegalArgumentException("Closed Chemical tick capture or negative work budget");
    }
    if (freshInputs == null) {
      // Another resource can service the shared queue before this resource has
      // attached its current world snapshot. Defer capture until its own visit.
      return 0;
    }
    int used = 0;
    try {
      while (pending() && used < budget) {
        if (phase == Phase.INPUT_SAMPLE || phase == Phase.OUTPUT_SAMPLE) {
          used += sampling.advance(budget - used);
          if (sampling.complete()) {
            phase = phase == Phase.INPUT_SAMPLE ? Phase.INPUT_SAMPLED : Phase.OUTPUT_SAMPLED;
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
      case RUNS -> captureRunRoles();
      case OUTPUT_PORTS -> captureOutputPort();
      case INPUT_RUN -> beginInputRun();
      case INPUT_PORTS -> captureInputPort();
      case INPUT_ROWS -> captureInputRow();
      case INPUT_SAMPLED -> captureSampledInput();
      case INPUT_DEMANDS -> captureDemand();
      case OUTPUT_RUN -> beginOutputRun();
      case OUTPUT_ROWS -> captureOutputRow();
      case OUTPUT_SAMPLED -> captureSampledOutput();
      case INPUT_ALLOCATION -> {
        if (inputsRequired) {
          inputs = new TickInputAllocation<>(structureRevision, definitionEpoch,
              runs.stream().map(Run::run).toList(), sources.stream().map(source -> source.supplies).toList(), demands);
        } else {
          phase = Phase.OUTPUT_LAYOUT;
        }
      }
      case OUTPUT_LAYOUT -> {
        if (outputsRequired) {
          outputs = new ChemicalOutputLayout(structureRevision, tanks).planClaims(outputClaims.freeze());
          if (outputs.status() == RecipePlanner.Status.SELECTED) {
            status = TickStatus.READY;
          }
        } else {
          status = TickStatus.READY;
        }
      }
      default -> throw new IllegalStateException("Invalid Chemical tick capture phase");
    }
  }

  private void captureRunRoles() {
    if (runIndex == runs.size()) {
      runIndex = 0;
      phase = outputsRequired ? Phase.OUTPUT_PORTS : Phase.INPUT_RUN;
      return;
    }
    var value = runs.get(runIndex++);
    inputsRequired |= !value.data().perTick().isEmpty();
    outputsRequired |= emits(value) && !value.data().perTickOutputs().isEmpty();
  }

  private static boolean emits(Run<ChemicalRecipeData> value) {
    return value.run().canEmitTickOutputs() || !value.run().triggeredResources().isEmpty();
  }

  private static Tank tank(RecipePortSnapshot port) {
    return new Tank(port.detachedPhysicalIdentity(), port.partId(), port.revision(), port.selector(),
        port.chemical().isEmpty() ? null : new ChemicalResourceKey(port.chemical().chemical(), port.selector()),
        port.chemical().amount(), port.capacity());
  }

  private static TickInputAllocation.Supply<ResourceLocation> supply(RecipePortSnapshot port) {
    return new TickInputAllocation.Supply<>(port.detachedPhysicalIdentity(), port.partId(), port.revision(),
        port.inputGroup(), port.selector(), port.chemical().isEmpty() ? null : port.chemical().chemical(),
        port.chemical().amount());
  }

  private void captureOutputPort() {
    if (portIndex == freshOutputs.ports().size()) {
      portIndex = 0;
      phase = Phase.INPUT_RUN;
      return;
    }
    var port = freshOutputs.ports().get(portIndex++);
    if (port.kind() == PortKind.CHEMICAL_OUTPUT) {
      outputSelectors.add(port.selector());
      tanks.add(tank(port));
    }
  }

  private void beginInputRun() {
    if (runIndex == runs.size()) {
      runIndex = 0;
      phase = Phase.OUTPUT_RUN;
      return;
    }
    var value = runs.get(runIndex);
    if (value.data().perTick().isEmpty()) {
      runIndex++;
      return;
    }
    if (!value.run().matchesInputGroups(freshInputs) || source() == null) {
      status = TickStatus.STALE;
      return;
    }
    sources.add(new Source(runIndex));
    full = new LinkedHashMap<>();
    sampled = new LinkedHashMap<>();
    portIndex = rowIndex = sampledIndex = 0;
    phase = Phase.INPUT_PORTS;
  }

  private RecipeExecutionTicket source() {
    if (currentSource == null) {
      currentSource = freshInputs.forRun(runs.get(runIndex).run()).orElse(null);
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
      phase = Phase.INPUT_ROWS;
      return;
    }
    var port = source.ports().get(portIndex++);
    if (port.kind() == PortKind.CHEMICAL_INPUT) {
      var selected = sources.getLast();
      selected.selectors.add(port.selector());
      selected.supplies.add(supply(port));
    }
  }

  private void captureInputRow() {
    var value = runs.get(runIndex);
    if (rowIndex == value.data().perTick().size()) {
      sampling = new ChemicalRecipeSampling.Cursor(value.data().perTick(), value.run().randomSeed(),
          value.run().parallelInstances(), RecipeModifier.Io.INPUT, value.run().progress());
      phase = Phase.INPUT_SAMPLE;
      return;
    }
    var row = value.data().perTick().get(rowIndex++);
    if (!sources.getLast().selectors.contains(row.selector())) {
      status = TickStatus.MISSING_INPUT;
      return;
    }
    full.merge(new ChemicalResourceKey(row.chemical(), row.selector()), row.amount(), Math::addExact);
  }

  private void captureSampledInput() {
    var rows = sampling.result();
    if (sampledIndex == rows.size()) {
      sampling.close();
      sampling = null;
      demandEntries = full.entrySet().iterator();
      phase = Phase.INPUT_DEMANDS;
      return;
    }
    var row = rows.get(sampledIndex++);
    sampled.merge(new ChemicalResourceKey(row.chemical(), row.selector()), row.amount(), Math::addExact);
  }

  private void captureDemand() {
    if (!demandEntries.hasNext()) {
      full = Map.of();
      sampled = Map.of();
      demandEntries = null;
      runIndex++;
      currentSource = null;
      phase = Phase.INPUT_RUN;
      return;
    }
    var entry = demandEntries.next();
    var key = entry.getKey();
    demands.add(new TickInputAllocation.Demand<>(sources.size() - 1, key.selector(), key.chemical(), entry.getValue(),
        sampled.getOrDefault(key, 0L)));
  }

  private void beginOutputRun() {
    if (runIndex == runs.size()) {
      phase = Phase.INPUT_ALLOCATION;
      return;
    }
    var value = runs.get(runIndex);
    if (!emits(value) || value.data().perTickOutputs().isEmpty()) {
      runIndex++;
      return;
    }
    rowIndex = sampledIndex = 0;
    phase = Phase.OUTPUT_ROWS;
  }

  private void captureOutputRow() {
    var value = runs.get(runIndex);
    if (rowIndex == value.data().perTickOutputs().size()) {
      sampling = new ChemicalRecipeSampling.Cursor(value.data().perTickOutputs(), value.run().randomSeed(),
          value.run().parallelInstances(), RecipeModifier.Io.OUTPUT, value.run().progress());
      phase = Phase.OUTPUT_SAMPLE;
      return;
    }
    if (!outputSelectors.contains(value.data().perTickOutputs().get(rowIndex++).selector())) {
      status = TickStatus.MISSING_OUTPUT;
    }
  }

  private void captureSampledOutput() {
    var rows = sampling.result();
    if (sampledIndex == rows.size()) {
      sampling.close();
      sampling = null;
      runIndex++;
      phase = Phase.OUTPUT_RUN;
      return;
    }
    var row = rows.get(sampledIndex++);
    outputClaims.add(new ChemicalResourceKey(row.chemical(), row.selector()), row.amount(), row.ignoreOutputCheck());
  }

  TickResult prepared() {
    if (closed || freshInputs == null || freshOutputs == null) {
      throw new IllegalStateException("Chemical tick preparation has no current caller view");
    }
    if (status == TickStatus.PENDING) {
      return TickResult.pending();
    }
    if (status == TickStatus.STALE) {
      return TickResult.failed(status);
    }
    var captured = freshInputs;
    var outputTicket = freshOutputs;
    var proofs = new ArrayList<RecipeExecutionTicket>();
    var ports = new ArrayList<List<RecipePortSnapshot>>();
    // This final same-tick witness binding deliberately retains the existing
    // synchronous authorization boundary. It never recomputes draws or flow.
    for (var source : sources) {
      var value = runs.get(source.run);
      var proof = captured.forRun(value.run()).orElse(null);
      if (!value.run().matchesInputGroups(captured) || proof == null) {
        return stale();
      }
      var selected = proof.ports().stream().filter(port -> port.kind() == PortKind.CHEMICAL_INPUT).toList();
      if (selected.size() != source.supplies.size()) {
        return stale();
      }
      for (int index = 0; index < selected.size(); index++) {
        if (!supply(selected.get(index)).equals(source.supplies.get(index))) {
          return stale();
        }
      }
      proofs.add(proof);
      ports.add(selected);
    }
    if (outputsRequired) {
      int index = 0;
      for (var port : outputTicket.ports()) {
        if (port.kind() == PortKind.CHEMICAL_OUTPUT) {
          if (index == tanks.size() || !tank(port).equals(tanks.get(index++))) {
            return stale();
          }
        }
      }
      if (index != tanks.size()) {
        return stale();
      }
    }
    // FailurePolicy re-enters this same preparation after its callback. Keep a
    // completed shortage proof only while its entire fresh physical view still
    // agrees; budget exhaustion must not turn that recheck into a false shortage.
    if (status != TickStatus.READY) {
      return TickResult.failed(status);
    }
    var batches = new ArrayList<ChemicalTransactions.Batch>();
    if (inputs != null) {
      var debits = inputs.debits().stream().map(debit -> new ChemicalTransactions.InputDebit(
          ports.get(debit.source()).get(debit.port()), debit.amount())).toList();
      var batch = ChemicalTransactions.inputsSelected(debits);
      if (batch == null) {
        return stale();
      }
      batches.add(batch);
    }
    if (outputs != null) {
      batches.add(ChemicalTransactions.outputs(outputTicket, outputs.additions()));
    }
    var transaction = new RecipeResourceTransaction();
    batches.forEach(batch -> transaction.phase().enlist(batch));
    boolean checkInputs = inputsRequired;
    boolean checkOutputs = outputsRequired;

    return TickResult.ready(new PreparedRecipeResource() {
      @Override
      public boolean current() {
        return (!checkInputs || RecipeCommitGuard.validateViews(captured, proofs))
            && (!checkOutputs || RecipeCommitGuard.validate(outputTicket));
      }

      @Override
      public void addPatterns(PatternInputTransaction patterns) {
        batches.forEach(batch -> batch.addPatterns(patterns));
      }

      @Override
      public void acquire() {
        batches.forEach(ChemicalTransactions.Batch::acquire);
      }

      @Override
      public void resolve(boolean commit) {
        transaction.resolve(commit);
      }

      @Override
      public void publish() {
        batches.forEach(ChemicalTransactions.Batch::publish);
      }
    });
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
    outputs = null;
    outputClaims = null;
    runs = List.of();
    sources = List.of();
    tanks = List.of();
    outputSelectors = Set.of();
    demands = List.of();
    full = Map.of();
    sampled = Map.of();
    demandEntries = null;
  }
}
