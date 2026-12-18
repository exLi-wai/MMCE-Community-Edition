package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.HolderLookup;

/**
 * Detached trigger capture, due-row draws and exact allocation in one owner
 * allowance.
 */
final class TriggeredItemTickPlanning implements TickOutputWork.Plan {
  private enum Phase {
    DECLARATIONS,
    OUTPUT_PORTS,
    OUTPUT_SLOTS,
    RUN,
    INPUT_PORTS,
    INPUT_SLOTS,
    ROW,
    SAMPLE,
    EMIT,
    OUTPUT_CLAIMS,
    INPUT_ALLOCATION,
    OUTPUT_LAYOUT
  }

  private static final class DueRun {
    private final int run;
    private final List<TriggeredResourceData.Row> rows = new ArrayList<>();
    private boolean inputs;

    private DueRun(int run) {
      this.run = run;
    }
  }

  private static final class Source {
    private final DueRun due;
    private final List<InputImage> ports = new ArrayList<>();
    private final List<TriggeredItemInputPlanning.Supply> supplies = new ArrayList<>();
    private final Set<String> selectors = new HashSet<>();

    private Source(DueRun due) {
      this.due = due;
    }
  }

  private record InputImage(Object address, String part, long revision, int group, String selector, int slots) {
    private static InputImage capture(RecipePortSnapshot port) {
      return new InputImage(
          port.detachedPhysicalIdentity(),
          port.partId(),
          port.revision(),
          port.inputGroup(),
          port.selector(),
          port.itemSlotCount());
    }
  }

  private static final class BusImage implements ItemOutputLayout.Bus {
    private final Object address;
    private final String part;
    private final long revision;
    private final String selector;
    private final boolean bulk;
    private final List<Integer> limits;
    private final ItemResourceKey[] keys;
    private final long[] amounts;

    private BusImage(RecipePortSnapshot port) {
      address = port.detachedPhysicalIdentity();
      part = port.partId();
      revision = port.revision();
      selector = port.selector();
      bulk = port.bulkItems();
      limits = port.slotLimits();
      keys = new ItemResourceKey[port.itemSlotCount()];
      amounts = new long[keys.length];
    }

    private boolean matchesHeader(RecipePortSnapshot port) {
      return port.kind() == PortKind.ITEM_OUTPUT
          && address.equals(port.detachedPhysicalIdentity())
          && part.equals(port.partId())
          && revision == port.revision()
          && selector.equals(port.selector())
          && bulk == port.bulkItems()
          && keys.length == port.itemSlotCount()
          && limits.equals(port.slotLimits());
    }

    private boolean matches(RecipePortSnapshot port) {
      if (!matchesHeader(port)) {
        return false;
      }
      for (int slot = 0; slot < keys.length; slot++) {
        if (!Objects.equals(keys[slot], port.itemKey(slot)) || amounts[slot] != port.itemAmount(slot)) {
          return false;
        }
      }
      return true;
    }

    @Override
    public String part() {
      return part;
    }

    @Override
    public String selector() {
      return selector;
    }

    @Override
    public boolean bulkItems() {
      return bulk;
    }

    @Override
    public int itemSlotCount() {
      return keys.length;
    }

    @Override
    public ItemResourceKey itemKey(int slot) {
      return keys[slot];
    }

    @Override
    public long itemAmount(int slot) {
      return amounts[slot];
    }

    @Override
    public List<Integer> slotLimits() {
      return limits;
    }
  }

  private final long structureRevision;
  private final long definitionEpoch;
  private final HolderLookup.Provider registries;
  private List<FrozenRecipeRun> runs;
  private List<DueRun> dueRuns = new ArrayList<>();
  private List<Source> sources = new ArrayList<>();
  private List<BusImage> buses = new ArrayList<>();
  private Set<String> outputSelectors = new HashSet<>();
  private List<TriggeredItemInputPlanning.Demand> demands = new ArrayList<>();
  private Map<ItemResourceKey, Long> totals = new LinkedHashMap<>();
  private List<RecipeCandidate.Output<ItemResourceKey>> claims = new ArrayList<>();
  private Set<ItemResourceKey> outputKeys = new HashSet<>();
  private Iterator<Map.Entry<ItemResourceKey, Long>> outputEntries;
  private TriggeredItemInputPlanning inputs;
  private ItemOutputLayout.Planning outputs;
  private TriggeredItemSampling sampling;
  private Phase phase = Phase.DECLARATIONS;
  private TickStatus status = TickStatus.PENDING;
  private int runIndex;
  private int rowIndex;
  private int portIndex;
  private int slotIndex;
  private boolean outputRequired;
  private boolean closed;

  // These views belong to this caller's visit and are detached in its finally.
  private RecipeExecutionTicket fresh;
  private RecipeExecutionTicket currentSource;

  TriggeredItemTickPlanning(RecipeExecutionTicket ticket, List<FrozenRecipeRun> runs) {
    structureRevision = ticket.structureRevision();
    definitionEpoch = ticket.definitionEpoch();
    registries = ticket.level().registryAccess();
    this.runs = List.copyOf(runs);
    attach(ticket);
  }

  boolean matches(RecipeExecutionTicket ticket, List<FrozenRecipeRun> currentRuns) {
    if (closed
        || status == TickStatus.STALE
        || ticket.structureRevision() != structureRevision
        || ticket.definitionEpoch() != definitionEpoch
        || !runs.equals(currentRuns)) {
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
      throw new IllegalArgumentException("Closed trigger preparation or negative work");
    }
    if (fresh == null) {
      return 0;
    }
    int used = 0;
    try {
      while (pending() && used < budget) {
        if (phase == Phase.SAMPLE) {
          used += sampling.advance(budget - used);
          if (sampling.complete()) {
            phase = Phase.EMIT;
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
      case DECLARATIONS -> captureDeclaration();
      case OUTPUT_PORTS -> captureOutputPort();
      case OUTPUT_SLOTS -> captureOutputSlot();
      case RUN -> beginRun();
      case INPUT_PORTS -> captureInputPort();
      case INPUT_SLOTS -> captureInputSlot();
      case ROW -> beginRow();
      case EMIT -> emitRow();
      case OUTPUT_CLAIMS -> captureOutputClaim();
      case INPUT_ALLOCATION -> {
        if (demands.isEmpty()) {
          phase = Phase.OUTPUT_LAYOUT;
        } else {
          inputs = new TriggeredItemInputPlanning(
              structureRevision,
              definitionEpoch,
              runs,
              sources.stream().map(source -> source.supplies).toList(),
              demands);
        }
      }
      case OUTPUT_LAYOUT -> {
        if (claims.isEmpty()) {
          status = TickStatus.READY;
        } else {
          outputs = new ItemOutputLayout(structureRevision, buses, outputKeys)
              .plan(RecipeCandidate.outputOnly("triggered_items", claims));
        }
      }
      default -> throw new IllegalStateException("Unexpected trigger preparation phase");
    }
  }

  private void captureDeclaration() {
    if (runIndex == runs.size()) {
      runIndex = rowIndex = 0;
      if (dueRuns.isEmpty()) {
        status = TickStatus.READY;
      } else {
        phase = outputRequired ? Phase.OUTPUT_PORTS : Phase.RUN;
      }
      return;
    }
    var run = runs.get(runIndex);
    var rows = run.scheduledTriggers();
    if (rowIndex == rows.size()) {
      runIndex++;
      rowIndex = 0;
      return;
    }
    var row = rows.get(rowIndex++);
    if (!row.resource().equals("item") || !RecipeTriggeredResources.due(run, row)) {
      return;
    }
    if (dueRuns.isEmpty() || dueRuns.getLast().run != runIndex) {
      dueRuns.add(new DueRun(runIndex));
    }
    var due = dueRuns.getLast();
    due.rows.add(row);
    due.inputs |= row.io() == RecipeModifier.Io.INPUT;
    outputRequired |= row.io() == RecipeModifier.Io.OUTPUT;
  }

  private void captureOutputPort() {
    if (portIndex == fresh.ports().size()) {
      portIndex = 0;
      phase = Phase.RUN;
      return;
    }
    var port = fresh.ports().get(portIndex);
    if (port.kind() != PortKind.ITEM_OUTPUT) {
      portIndex++;
      return;
    }
    outputSelectors.add(port.selector());
    buses.add(new BusImage(port));
    slotIndex = 0;
    phase = Phase.OUTPUT_SLOTS;
  }

  private void captureOutputSlot() {
    var bus = buses.getLast();
    if (portIndex >= fresh.ports().size() || !bus.matchesHeader(fresh.ports().get(portIndex))) {
      status = TickStatus.STALE;
      return;
    }
    if (slotIndex == bus.itemSlotCount()) {
      portIndex++;
      phase = Phase.OUTPUT_PORTS;
      return;
    }
    var port = fresh.ports().get(portIndex);
    bus.keys[slotIndex] = port.itemKey(slotIndex);
    bus.amounts[slotIndex] = port.itemAmount(slotIndex);
    slotIndex++;
  }

  private RecipeExecutionTicket source() {
    if (currentSource == null) {
      currentSource = fresh.forRun(runs.get(dueRuns.get(runIndex).run)).orElse(null);
    }
    return currentSource;
  }

  private void beginRun() {
    if (runIndex == dueRuns.size()) {
      outputEntries = totals.entrySet().iterator();
      phase = Phase.OUTPUT_CLAIMS;
      return;
    }
    var due = dueRuns.get(runIndex);
    var source = source();
    if (source == null || !runs.get(due.run).matchesInputGroups(source)) {
      status = TickStatus.STALE;
      return;
    }
    sources.add(new Source(due));
    rowIndex = portIndex = slotIndex = 0;
    phase = due.inputs ? Phase.INPUT_PORTS : Phase.ROW;
  }

  private void captureInputPort() {
    var source = source();
    if (source == null) {
      status = TickStatus.STALE;
      return;
    }
    if (portIndex == source.ports().size()) {
      phase = Phase.ROW;
      return;
    }
    if (portIndex >= source.ports().size()) {
      status = TickStatus.STALE;
      return;
    }
    var port = source.ports().get(portIndex);
    if (port.kind() != PortKind.ITEM_INPUT) {
      portIndex++;
      return;
    }
    var captured = sources.getLast();
    captured.ports.add(InputImage.capture(port));
    captured.selectors.add(port.selector());
    slotIndex = 0;
    phase = Phase.INPUT_SLOTS;
  }

  private static TriggeredItemInputPlanning.Supply supply(RecipePortSnapshot port, int inputPort, int slot) {
    return new TriggeredItemInputPlanning.Supply(
        port.detachedPhysicalIdentity(),
        port.partId(),
        port.revision(),
        port.inputGroup(),
        port.selector(),
        inputPort,
        slot,
        port.itemKey(slot),
        port.itemAmount(slot));
  }

  private void captureInputSlot() {
    var source = source();
    if (source == null) {
      status = TickStatus.STALE;
      return;
    }
    if (portIndex >= source.ports().size()) {
      status = TickStatus.STALE;
      return;
    }
    var port = source.ports().get(portIndex);
    if (port.kind() != PortKind.ITEM_INPUT || !InputImage.capture(port).equals(sources.getLast().ports.getLast())) {
      status = TickStatus.STALE;
      return;
    }
    if (slotIndex == port.itemSlotCount()) {
      portIndex++;
      phase = Phase.INPUT_PORTS;
      return;
    }
    var captured = sources.getLast();
    captured.supplies.add(supply(port, captured.ports.size() - 1, slotIndex++));
  }

  private void beginRow() {
    var due = dueRuns.get(runIndex);
    if (rowIndex == due.rows.size()) {
      runIndex++;
      currentSource = null;
      phase = Phase.RUN;
      return;
    }
    var row = due.rows.get(rowIndex);
    var selectors = row.io() == RecipeModifier.Io.INPUT ? sources.getLast().selectors : outputSelectors;
    if (!selectors.contains(row.selector())) {
      status = row.io() == RecipeModifier.Io.INPUT ? TickStatus.MISSING_INPUT : TickStatus.MISSING_OUTPUT;
      return;
    }
    var run = runs.get(due.run);
    sampling = new TriggeredItemSampling(
        row.amount(),
        row.parallelUnaffected() ? 1 : run.parallelInstances(),
        row.chance(),
        run.randomSeed(),
        row.tick(),
        rowIndex);
    phase = Phase.SAMPLE;
  }

  private void emitRow() {
    var row = dueRuns.get(runIndex).rows.get(rowIndex++);
    long actual = sampling.amount();
    sampling.close();
    sampling = null;
    var key = ItemResourceKey.of(row.item().orElseThrow(), registries).withSelector(row.selector());
    if (row.io() == RecipeModifier.Io.INPUT) {
      demands.add(
          new TriggeredItemInputPlanning.Demand(
              sources.size() - 1,
              row.match().equals("item") ? key.ignoringComponents() : key,
              row.amount(),
              actual));
    } else if (actual > 0) {
      totals.merge(key, actual, Math::addExact);
    }
    phase = Phase.ROW;
  }

  private void captureOutputClaim() {
    if (!outputEntries.hasNext()) {
      outputEntries = null;
      totals = Map.of();
      phase = Phase.INPUT_ALLOCATION;
      return;
    }
    var entry = outputEntries.next();
    claims.add(new RecipeCandidate.Output<>(entry.getKey(), entry.getValue()));
    outputKeys.add(entry.getKey());
  }

  TickResult prepared() {
    if (closed || fresh == null) {
      throw new IllegalStateException("Trigger preparation has no current caller view");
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
    for (var captured : sources) {
      var run = runs.get(captured.due.run);
      var proof = ticket.forRun(run).orElse(null);
      if (proof == null || !run.matchesInputGroups(proof)) {
        return stale();
      }
      proofs.add(proof);
      if (!captured.due.inputs) {
        sourcePorts.add(List.of());
        continue;
      }
      var ports = proof.ports().stream().filter(port -> port.kind() == PortKind.ITEM_INPUT).toList();
      if (ports.size() != captured.ports.size()) {
        return stale();
      }
      int supply = 0;
      for (int portIndex = 0; portIndex < ports.size(); portIndex++) {
        var port = ports.get(portIndex);
        if (!InputImage.capture(port).equals(captured.ports.get(portIndex))) {
          return stale();
        }
        for (int slot = 0; slot < port.itemSlotCount(); slot++) {
          if (supply == captured.supplies.size()
              || !supply(port, portIndex, slot).equals(captured.supplies.get(supply++))) {
            return stale();
          }
        }
      }
      if (supply != captured.supplies.size()) {
        return stale();
      }
      sourcePorts.add(ports);
    }
    if (outputRequired) {
      int index = 0;
      for (var port : ticket.ports()) {
        if (port.kind() == PortKind.ITEM_OUTPUT && (index == buses.size() || !buses.get(index++).matches(port))) {
          return stale();
        }
      }
      if (index != buses.size()) {
        return stale();
      }
    }
    // FailurePolicy can re-enter with no remaining work. A completed shortage
    // remains authoritative only while this entire fresh physical image agrees.
    if (status != TickStatus.READY) {
      return TickResult.failed(status);
    }
    var debits = inputs == null ? List.<TriggeredItemExecution.Debit>of() : inputs.debits().stream()
        .map(
            debit -> new TriggeredItemExecution.Debit(
                sourcePorts.get(debit.source()).get(debit.port()),
                debit.slot(),
                debit.amount()))
        .toList();
    return TickResult.ready(TriggeredItemExecution.bind(ticket, proofs, debits, outputs));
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
    dueRuns = List.of();
    sources = List.of();
    buses = List.of();
    outputSelectors = Set.of();
    demands = List.of();
    totals = Map.of();
    claims = List.of();
    outputKeys = Set.of();
    outputEntries = null;
    outputs = null;
  }
}
