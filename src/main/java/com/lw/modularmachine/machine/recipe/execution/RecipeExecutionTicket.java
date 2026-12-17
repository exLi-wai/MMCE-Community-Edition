package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceCapture.CaptureMode;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.MachinePortBlockEntity;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.controller.script.MachineControllerScriptDataService;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredPort;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.api.smart.SmartNumberRequirement;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.util.thread.ServerThreadGuard;
import java.util.ArrayList;
import java.util.AbstractList;
import java.util.HashMap;
import java.util.Objects;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.Collections;
import java.util.NoSuchElementException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.item.ItemStack;
import java.util.function.Predicate;

/**
 * Ephemeral server-thread resource ticket, not a serializable run or an
 * authority to write.
 */
public final class RecipeExecutionTicket {
  /** First failed fence; diagnostic data contains no inventory contents. */
  public record Invalidation(Fence fence, String partId, long expectedRevision, long actualRevision) {
  }

  public enum Fence {
    PATTERN_SOURCE,
    SCRIPT,
    UPGRADES,
    PARALLEL,
    STRUCTURE,
    INTERFACE,
    PORT_CONTENTS,
    PORT_STAMP,
    INPUT_GROUP
  }

  /**
   * Factory-owned, server-thread cache. Each hit still checks live contents
   * before reuse.
   */
  public static final class TickCache {
    private final EnumMap<CaptureMode, RecipeExecutionTicket> tickets = new EnumMap<>(CaptureMode.class);
    private final Map<Set<RequiredPort>, RecipeExecutionTicket> outputTickets = new HashMap<>();
    private record SlotImages(MachinePortBlockEntity port, ItemStack[] images) {
    }
    private final Map<BlockPos, SlotImages> itemPorts = new HashMap<>();
    private StructureService.Registration itemRegistration;
    private long tick = Long.MIN_VALUE;

    public void beginTick(long now) {
      if (tick != now) {
        tickets.clear();
        outputTickets.clear();
        tick = now;
      }
    }

    RecipeExecutionTicket current(CaptureMode mode, Set<RequiredPort> required) {
      return current(mode, required, null);
    }

    RecipeExecutionTicket current(CaptureMode mode, Set<RequiredPort> required, RecipeTicketProof.PortImageFence portImageFence) {
      var ticket = required == null ? tickets.get(mode) : outputTickets.get(required);
      return ticket != null && ticket.matchesLive(portImageFence) ? ticket : null;
    }

    void remember(CaptureMode mode, Set<RequiredPort> required, RecipeExecutionTicket ticket) {
      if (required == null) {
        // A factory may be idle for many ticks. Its physical cache must never
        // keep a finished discovery, CPU qualifications or delivery tickets alive.
        if (ticket.proof.patternSources != null) {
          var base = ticket.proof;
          var physical = new RecipeTicketProof(base, base.ports, base.capturedTick, null, null);
          ticket = new RecipeExecutionTicket(physical, ticket.selectedPorts, null);
        }
        tickets.put(mode, ticket);
      } else {
        outputTickets.put(required, ticket);
      }
    }

    RecipeExecutionTicket searchCapture(StructureService.Registration registration) {
      var ticket = tickets.get(CaptureMode.ALL);
      return ticket != null
          && ticket.proof.registration == registration
          && ticket.proof.structureRevision == registration.verifier.revision() ? ticket : null;
    }

    ItemStack[] itemImages(StructureService.Registration registration, MachinePortBlockEntity port) {
      if (itemRegistration != registration) {
        itemPorts.clear();
        itemRegistration = registration;
      }
      int size = port.inventory().getSlots();
      var pos = port.getBlockPos();
      var previous = itemPorts.get(pos);
      if (previous == null || previous.port() != port || previous.images().length != size) {
        previous = new SlotImages(port, new ItemStack[size]);
        itemPorts.put(pos, previous);
      }
      return previous.images();
    }

    public void clear() {
      tickets.clear();
      outputTickets.clear();
      itemPorts.clear();
      itemRegistration = null;
    }
  }

  private final RecipeTicketProof proof;
  private final int inputGroup;
  private final List<RecipePortSnapshot> selectedPorts;
  private final List<RecipePortSnapshot> virtualPorts;
  private final PatternInputSource patternSource;
  private final Set<RequiredPort> recipePorts;
  private final Set<ItemResourceKey> preparationOutputKeys;

  RecipeExecutionTicket(RecipeTicketProof proof, Set<RequiredPort> capturedRoles) {
    this(proof, selectPorts(proof.ports, InputGroup.SHARED), capturedRoles);
  }

  private RecipeExecutionTicket(RecipeTicketProof proof, List<RecipePortSnapshot> selectedPorts, Set<RequiredPort> capturedRoles) {
    this.proof = proof;
    inputGroup = InputGroup.SHARED;
    patternSource = null;
    virtualPorts = List.of();
    recipePorts = capturedRoles == null ? null : Set.copyOf(capturedRoles);
    preparationOutputKeys = null;
    this.selectedPorts = selectedPorts;
  }

  RecipeExecutionTicket renewSearch(PatternSearchSources sources) {
    var next = new RecipeTicketProof(
        proof.owner,
        proof.level,
        proof.registration,
        proof.ports,
        proof.mode,
        proof.interfaces,
        proof.groups,
        sources);
    return new RecipeExecutionTicket(next, selectedPorts, null);
  }

  private RecipeExecutionTicket(RecipeExecutionTicket source, int inputGroup, PatternInputSource patternSource) {
    this(source, inputGroup, patternSource, selectPorts(source.proof.ports, inputGroup), patternSource == null ? List
        .of() : RecipeResourceCapture.patternPorts(source.proof.level, source.proof.mode, patternSource));
  }

  private RecipeExecutionTicket(RecipeExecutionTicket source, int inputGroup, PatternInputSource patternSource, List<RecipePortSnapshot> physical, List<RecipePortSnapshot> virtual) {
    this.inputGroup = InputGroup.require(inputGroup);
    proof = source.proof;
    this.patternSource = patternSource;
    virtualPorts = virtual;
    recipePorts = source.recipePorts;
    preparationOutputKeys = source.preparationOutputKeys;
    List<RecipePortSnapshot> selected;
    if (virtual.isEmpty()) {
      selected = physical;
    } else {
      selected = new ArrayList<RecipePortSnapshot>(virtual.size() + physical.size());
      selected.addAll(virtual);
      selected.addAll(physical);
      selected = List.copyOf(selected);
    }
    selectedPorts = filterPorts(selected, recipePorts);
  }

  private RecipeExecutionTicket(RecipeExecutionTicket source, Set<RequiredPort> recipePorts) {
    this(source, recipePorts, Objects.equals(source.recipePorts, recipePorts) ? source.preparationOutputKeys : null);
  }

  private RecipeExecutionTicket(RecipeExecutionTicket source, Set<RequiredPort> recipePorts, Set<ItemResourceKey> preparationOutputKeys) {
    proof = source.proof;
    inputGroup = source.inputGroup;
    patternSource = source.patternSource;
    virtualPorts = source.virtualPorts;
    this.recipePorts = Set.copyOf(recipePorts);
    this.preparationOutputKeys = preparationOutputKeys == null ? null : Set.copyOf(preparationOutputKeys);
    selectedPorts = filterPorts(source.selectedPorts, this.recipePorts);
  }

  private static List<RecipePortSnapshot> filterPorts(List<RecipePortSnapshot> ports, Set<RequiredPort> required) {
    return required == null ? ports : ports.stream()
        .filter(port -> required.contains(new RequiredPort(port.kind(), port.selector()))).toList();
  }

  /**
   * Restrict both the start planner's view and its content proof to the selected
   * recipe's roles.
   */
  public RecipeExecutionTicket forRecipePorts(Set<RequiredPort> required) {
    requireServerThread();
    return new RecipeExecutionTicket(this, required);
  }

  /**
   * Preparation may retain exact input keys and occupied incompatible output
   * stacks across quantity-only changes. Startup still proves current demands.
   */
  public RecipeExecutionTicket forRecipePorts(Set<RequiredPort> required, Set<ItemResourceKey> outputKeys) {
    requireServerThread();
    return new RecipeExecutionTicket(this, required, outputKeys);
  }

  RecipeExecutionTicket forOutputParts(Predicate<RecipePortSnapshot> include) {
    requireServerThread();
    var ports = selectedPorts.stream().filter(include).toList();
    var narrowed = new RecipeTicketProof(proof, ports, proof.capturedTick);
    return new RecipeExecutionTicket(narrowed, ports, recipePorts);
  }

  public RecipeExecutionTicket forPortKind(PortKind kind) {
    requireServerThread();
    var ports = selectedPorts.stream().filter(port -> port.kind() == kind).toList();
    var narrowed = new RecipeTicketProof(proof, ports, proof.capturedTick, kind);
    return new RecipeExecutionTicket(narrowed, ports, null);
  }

  private static List<RecipePortSnapshot> selectPorts(List<RecipePortSnapshot> ports, int group) {
    var selected = new ArrayList<RecipePortSnapshot>();
    if (group > 0) {
      for (var port : ports) {
        if (port.inputGroup() == group) {
          selected.add(port);
        }
      }
    }
    for (var port : ports) {
      if (port.inputGroup() == InputGroup.SHARED) {
        selected.add(port);
      }
    }

    return List.copyOf(selected);
  }

  public RecipeExecutionTicket withInputGroup(int group) {
    requireServerThread();

    return inputGroup == group ? this : new RecipeExecutionTicket(this, group, patternSource);
  }

  public PatternInputSource patternSource() {
    return patternSource;
  }

  public RecipeExecutionTicket withPatternSource(PatternInputSource source) {
    return source == patternSource ? this : new RecipeExecutionTicket(this, inputGroup, source);
  }

  public Optional<RecipeExecutionTicket> forRun(FrozenRecipeRun run) {
    return PatternRunSources.forRun(this, run);
  }

  /**
   * Internal diagnostics. Reading this record never advances discovery or queries
   * a CPU.
   */
  public record PatternDiagnostic(
      long sequence,
      long turn,
      int gateways,
      int providers,
      int stockedSlots,
      int checkedJobs,
      int unavailableJobs,
      int undecodableSlots,
      int delivered,
      int independent,
      boolean discovered,
      boolean verified,
      boolean stale,
      boolean jobLimit,
      boolean watchLimit) {
  }

  public Optional<PatternDiagnostic> patternDiagnostic() {
    requireServerThread();
    return proof.patternSources == null ? Optional.empty() : Optional.of(proof.patternSources.diagnostic());
  }

  public boolean hasPatternGateways() {
    return proof.patternSources != null && proof.patternSources.hasGateways();
  }

  public int advancePatternDiscovery(int budget) {
    requireServerThread();
    return proof.patternSources == null ? 0 : proof.patternSources.advance(budget);
  }

  public boolean discoveryComplete() {
    return proof.patternSources == null || proof.patternSources.complete();
  }

  public boolean patternDiscoveryValid() {
    return !hasPatternGateways() || proof.patternSources.valid();
  }

  public int advancePatternVerification(int budget, RecipeStartPlan winner, Set<UUID> fluidProviders, String thread, boolean allowGrowth) {
    requireServerThread();
    if (!hasPatternGateways()) {
      return 0;
    }
    // A local retry may already have recaptured more stock than the original
    // group. Its newer limit cannot prove saturation of the old snapshot.
    boolean original = winner != null && sharesCapture(winner.source());
    return proof.patternSources.advanceVerification(budget, winner, fluidProviders, thread, allowGrowth && original);
  }

  public boolean patternVerificationComplete() {
    return !hasPatternGateways() || proof.patternSources.verified();
  }

  /** A new winner from the same discovery must never authorize an older plan. */
  public Object verifiedPatternChoice() {
    requireServerThread();
    return hasPatternGateways() ? proof.patternSources.verifiedChoice() : null;
  }

  public boolean patternSelectionCurrent() {
    requireServerThread();
    return !hasPatternGateways() || proof.patternSources.current();
  }

  public long patternSequence() {
    return proof.patternSources == null ? -1 : proof.patternSources.sequence;
  }

  public String patternChangeScope(long after) {
    return patternSource == null ? "ORDINARY" : PatternProductionService.scope(owner(), patternSource, after);
  }

  /**
   * Refresh a local retry without advancing the global rotation or expanding
   * other sources.
   */
  public Optional<RecipeExecutionTicket> retryContext() {
    requireServerThread();
    var fresh = patternSource == null ? null : patternSource.refreshContext().orElse(null);
    if (patternSource != null && (fresh == null || fresh.startLimit() <= 0)) {
      return Optional.empty();
    }
    return capture(owner()).map(base -> base.withInputGroup(inputGroup).withPatternSource(fresh))
        .filter(this::sameSearchContext).filter(RecipeExecutionTicket::matchesLive);
  }

  public List<RecipeExecutionTicket> searchContexts() {
    requireServerThread();
    var groups = inputGroups();
    if (proof.patternSources != null && !discoveryComplete()) {
      // Explicit diagnostic enumeration. Production calls this only after
      // advancing the discovery cursor with its own remaining budget.
      while (!discoveryComplete()) {
        advancePatternDiscovery(Integer.MAX_VALUE);
      }
    }
    var sources = proof.patternSources == null ? List.<PatternInputSource>of() : proof.patternSources.sources();
    if (groups.size() == 1 && sources.isEmpty()) {
      return List.of(this);
    }
    return new SearchContexts(groups, sources);
  }

  /**
   * Internal ordered views. Materialization is lazy and shared across a source's
   * numeric groups.
   */
  public final class SearchContexts extends AbstractList<RecipeExecutionTicket> {
    private final List<Integer> groups;
    private final List<PatternInputSource> sources;
    private final int size;
    private final Map<Integer, RecipeExecutionTicket> visits = new HashMap<>();
    private final Map<Integer, List<RecipePortSnapshot>> physical = new HashMap<>();
    private final Map<PatternInputSource, List<RecipePortSnapshot>> virtual = new HashMap<>();
    private RecipeResourceCapture.PatternPorts capture;
    private int capturing = -1;

    private SearchContexts(List<Integer> groups, List<PatternInputSource> sources) {
      this.groups = groups;
      this.sources = sources;
      size = Math.multiplyExact(groups.size(), sources.size() + 1);
    }

    public int advancePorts(int index, int budget) {
      requireServerThread();
      int sourceIndex = Objects.checkIndex(index, size) / groups.size();
      if (sourceIndex == sources.size()) {
        return 0;
      }
      var source = sources.get(sourceIndex);
      if (virtual.containsKey(source)) {
        return 0;
      }
      if (capture == null) {
        capturing = sourceIndex;
        capture = new RecipeResourceCapture.PatternPorts(proof.level, proof.mode, source);
      } else if (capturing != sourceIndex) {
        throw new IllegalStateException("Unfinished pattern port capture");
      }
      int used = capture.advance(budget);
      if (capture.complete()) {
        virtual.put(source, capture.result());
        capture = null;
      }
      return used;
    }

    @Override
    public RecipeExecutionTicket get(int index) {
      requireServerThread();
      Objects.checkIndex(index, size);
      return visits.computeIfAbsent(index, this::create);
    }

    private RecipeExecutionTicket create(int index) {
      int group = groups.get(index % groups.size());
      int sourceIndex = index / groups.size();
      var source = sourceIndex == sources.size() ? null : sources.get(sourceIndex);
      var ports = physical.computeIfAbsent(group, key -> selectPorts(proof.ports, key));
      // Direct diagnostic callers may enumerate without a search budget.
      var patternPorts = source == null ? List.<RecipePortSnapshot>of() : virtual
          .computeIfAbsent(source, key -> RecipeResourceCapture.patternPorts(proof.level, proof.mode, key));
      return new RecipeExecutionTicket(RecipeExecutionTicket.this, group, source, ports, patternPorts);
    }

    @Override
    public int size() {
      return size;
    }
  }

  public int inputGroup() {
    return inputGroup;
  }

  public boolean sameSearchContext(RecipeExecutionTicket other) {
    requireServerThread();
    if (other == null) {
      return false;
    }
    other.requireServerThread();
    return proof.owner == other.proof.owner
        && proof.level == other.proof.level
        && inputGroup == other.inputGroup
        && (patternSource == null ? other.patternSource == null : patternSource.samePaymentScope(other.patternSource));
  }

  Map<String, Integer> dynamicLengths() {
    return proof.registration.dynamicLengths();
  }

  public int parallelLimit() {
    int hardware = proof.parallel == null ? 1 : proof.parallel.limit();
    if (proof.ordinaryUpgrades == null) {
      return hardware;
    }

    return (int) Math.min(
        proof.registration.pattern.definition.maxParallelism(),
        Math.min(Integer.MAX_VALUE, (long) hardware + proof.ordinaryUpgrades.parallelLimit() - 1L));
  }

  UpgradeSnapshot ordinaryUpgrades() {
    return proof.ordinaryUpgrades;
  }

  public RecipeInputMiss.Capture beginMissingFactoryInputs(String threadId, RecipeCatalog catalog) {
    requireServerThread();
    return RecipeInputMiss.begin(proof, threadId, catalog);
  }

  List<RecipePortSnapshot> allPorts() {
    var result = new ArrayList<>(proof.ports);
    result.addAll(virtualPorts);
    return List.copyOf(result);
  }

  public List<Integer> inputGroups() {
    var groups = new TreeSet<Integer>();
    groups.add(InputGroup.SHARED);
    proof.ports.stream()
        .filter(
            port -> port.kind() == PortKind.ITEM_INPUT
                || port.kind() == PortKind.FLUID_INPUT
                || port.kind() == PortKind.CHEMICAL_INPUT)
        .forEach(port -> groups.add(port.inputGroup()));

    return List.copyOf(groups);
  }

  boolean inputGroupsMatch(Map<String, Integer> expected) {
    requireServerThread();

    return proof.groups.stream().allMatch(group -> expected.getOrDefault(group.part(), 0) == group.group())
        && proof.ports.stream().allMatch(port -> expected.getOrDefault(port.logicalPartId(), 0) == port.inputGroup());
  }

  /**
   * No capability callbacks, writes, chunk loads, or reduction of
   * component-bearing stacks to IDs.
   */
  public static Optional<RecipeExecutionTicket> capture(MachineControllerBlockEntity controller) {
    return RecipeResourceCapture.capture((StructureService.StructureSubject) controller, CaptureMode.ALL);
  }

  public static Optional<RecipeExecutionTicket> capture(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.ALL);
  }

  /** Each factory search observes fresh orders and its own pattern rotation. */
  public static Optional<RecipeExecutionTicket> captureForSearch(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.ALL, true);
  }

  public static Optional<RecipeExecutionTicket> captureComponents(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.COMPONENTS);
  }

  static Optional<RecipeExecutionTicket> captureOutputs(MachineControllerBlockEntity controller) {
    return RecipeResourceCapture.capture(controller, CaptureMode.OUTPUTS);
  }

  public static Optional<RecipeExecutionTicket> captureOutputs(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.OUTPUTS);
  }

  static Optional<RecipeExecutionTicket> captureEnergyInputs(MachineControllerBlockEntity controller) {
    return RecipeResourceCapture.capture(controller, CaptureMode.ENERGY_INPUTS);
  }

  public static Optional<RecipeExecutionTicket> captureEnergyInputs(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.ENERGY_INPUTS);
  }

  public static Optional<RecipeExecutionTicket> captureEnergyOutputs(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.ENERGY_OUTPUTS);
  }

  public static Optional<RecipeExecutionTicket> captureTickItems(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.TICK_ITEMS);
  }

  public static Optional<RecipeExecutionTicket> captureTickFluids(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.TICK_FLUIDS);
  }

  static Optional<RecipeExecutionTicket> captureFluidInputs(MachineControllerBlockEntity controller) {
    return RecipeResourceCapture.capture(controller, CaptureMode.FLUID_INPUTS);
  }

  public static Optional<RecipeExecutionTicket> captureFluidInputs(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.FLUID_INPUTS);
  }

  public static Optional<RecipeExecutionTicket> captureChemicalInputs(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.CHEMICAL_INPUTS);
  }

  public static Optional<RecipeExecutionTicket> captureChemicalOutputs(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.CHEMICAL_OUTPUTS);
  }

  public static Optional<RecipeExecutionTicket> captureChemicalIo(StructureService.StructureSubject owner) {
    return RecipeResourceCapture.capture(owner, CaptureMode.CHEMICAL_IO);
  }

  /**
   * Views contain defensive copies; actual BlockEntity identities stay private to
   * this ticket.
   */
  public List<RecipePortSnapshot> ports() {
    return selectedPorts;
  }

  public List<BlockPos> componentPositions(Block block) {
    return componentPositions(Set.of(block));
  }

  /**
   * Reads the captured layout; this neither binds a component nor grants write
   * authority.
   */
  public String componentSelector(BlockPos position) {
    requireServerThread();
    return proof.registration.pattern.componentSelector(position);
  }

  public Map<String, String> componentSelectorBindings() {
    requireServerThread();
    return proof.registration.pattern.componentSelectorBindings();
  }

  public Iterator<BlockPos> componentPositionCandidates(Block block) {
    requireServerThread();
    var pattern = proof.registration.pattern;
    var indices = pattern.componentIndices(Set.of(block));
    if (!indices.isEmpty()) {
      return indices.stream().map(pattern::position).iterator();
    }
    return recipePortPositions(Set.of(block)).iterator();
  }

  public Iterator<BlockPos> componentPositionCandidates(Set<? extends Block> blocks) {
    requireServerThread();
    var pattern = proof.registration.pattern;
    var sources = blocks.stream().map(block -> pattern.componentIndices(Set.of(block)).iterator()).toList();
    var positions = new ArrayList<BlockPos>();
    sources.forEach(source -> source.forEachRemaining(index -> positions.add(pattern.position(index))));
    if (positions.isEmpty()) {
      return recipePortPositions(blocks).iterator();
    }
    positions.sort(Comparator.naturalOrder());
    return positions.iterator();
  }

  /**
   * Budgeted equivalent of the ordered component candidate view; this never loads
   * chunks.
   */
  public ComponentPositionPlanning planComponentPositions(Set<? extends Block> blocks) {
    requireServerThread();
    return new ComponentPositionPlanning(this, blocks);
  }

  public static final class ComponentPositionPlanning implements RecipeResourcePlanning, Iterator<BlockPos> {
    private RecipeExecutionTicket ticket;
    private Set<? extends Block> blocks;
    private Iterator<? extends Block> blockTypes;
    private Iterator<Integer> indices = Collections.emptyIterator();
    private Iterator<Integer> fallback = Collections.emptyIterator();
    private final TreeSet<BlockPos> positions = new TreeSet<>();
    private Status status = Status.PENDING;
    private boolean indexed = true;
    private boolean foundIndexed;
    private boolean closed;

    private ComponentPositionPlanning(RecipeExecutionTicket ticket, Set<? extends Block> blocks) {
      this.ticket = ticket;
      this.blocks = Set.copyOf(blocks);
      blockTypes = this.blocks.iterator();
    }

    @Override
    public Status status() {
      return status;
    }

    @Override
    public Progress advance(int budget) {
      if (budget < 0) {
        throw new IllegalArgumentException("Negative component position planning budget");
      }
      if (closed) {
        return new Progress(status, 0);
      }
      ticket.requireServerThread();
      int used = 0;
      while (status == Status.PENDING && used < budget) {
        step();
        used++;
      }
      return new Progress(status, used);
    }

    private void step() {
      var pattern = ticket.proof.registration.pattern;
      if (indexed) {
        if (indices.hasNext()) {
          positions.add(pattern.position(indices.next()));
          foundIndexed = true;
        } else if (blockTypes.hasNext()) {
          indices = pattern.componentIndices(Set.of(blockTypes.next())).iterator();
        } else if (foundIndexed) {
          status = Status.READY;
        } else {
          // Preserve the original fallback rule: native logical ports are only
          // considered when no indexed block alternative exists for the set.
          indexed = false;
          fallback = pattern.recipePartIndices().iterator();
        }
        return;
      }
      if (!fallback.hasNext()) {
        status = Status.READY;
        return;
      }
      int index = fallback.next();
      if (pattern.definition.parts().get(index).rule().port() == null) {
        return;
      }
      var position = pattern.position(index);
      var chunk = ticket.proof.level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
      if (chunk != null && blocks.contains(chunk.getBlockState(position).getBlock())) {
        positions.add(position);
      }
    }

    @Override
    public boolean hasNext() {
      requireReady();
      return !positions.isEmpty();
    }

    @Override
    public BlockPos next() {
      requireReady();
      var position = positions.pollFirst();
      if (position == null) {
        throw new NoSuchElementException();
      }
      return position;
    }

    private void requireReady() {
      if (closed || status != Status.READY) {
        throw new IllegalStateException("Component positions are incomplete or closed");
      }
    }

    @Override
    public void close() {
      if (!closed) {
        closed = true;
        ticket = null;
        blocks = Set.of();
        blockTypes = Collections.emptyIterator();
        indices = Collections.emptyIterator();
        fallback = Collections.emptyIterator();
        positions.clear();
      }
    }
  }

  public List<BlockPos> componentPositions(Set<? extends Block> blocks) {
    requireServerThread();
    if (blocks.isEmpty()) {
      return List.of();
    }
    var pattern = proof.registration.pattern;
    var positions = new ArrayList<BlockPos>();
    for (int index : pattern.componentIndices(blocks)) {
      var position = pattern.position(index);
      var chunk = proof.level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
      if (chunk != null && blocks.contains(chunk.getBlockState(position).getBlock())) {
        positions.add(position);
      }
    }
    if (positions.isEmpty()) {
      positions.addAll(recipePortPositions(blocks));
    }
    return List.copyOf(positions);
  }

  /**
   * Core port parts intentionally have no block alternatives in the compiled
   * structure.
   */
  private List<BlockPos> recipePortPositions(Set<? extends Block> blocks) {
    var pattern = proof.registration.pattern;
    var positions = new ArrayList<BlockPos>();
    for (int index : pattern.recipePartIndices()) {
      var part = pattern.definition.parts().get(index);
      if (part.rule().port() == null) {
        continue;
      }
      var position = pattern.position(index);
      var chunk = proof.level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
      if (chunk != null && blocks.contains(chunk.getBlockState(position).getBlock())) {
        positions.add(position);
      }
    }
    positions.sort(Comparator.naturalOrder());
    return List.copyOf(positions);
  }

  public boolean interfacesMatch(List<SmartNumberRequirement> requirements) {
    requireServerThread();
    for (var requirement : requirements) {
      boolean found = proof.interfaces.stream().anyMatch(
          snapshot -> snapshot.binding().type().equals(requirement.type())
              && requirement.matches(snapshot.binding().value()));
      if (!found) {
        return false;
      }
    }

    return true;
  }

  public String interfaceFailureMessage(List<SmartNumberRequirement> requirements) {
    requireServerThread();
    var definition = proof.registration.pattern.definition;
    for (var requirement : requirements) {
      var values = proof.interfaces.stream().filter(snapshot -> snapshot.binding().type().equals(requirement.type()))
          .toList();
      if (!values.isEmpty() && values.stream().noneMatch(snapshot -> requirement.matches(snapshot.binding().value()))) {
        var type = definition.interfaceTypes().get(requirement.type());
        if (type != null && !type.notEqualMessage().isEmpty()) {
          return type.notEqualMessage();
        }
      }
    }

    return "";
  }

  public long structureRevision() {
    return proof.structureRevision;
  }

  public long definitionEpoch() {
    return proof.registration.epoch();
  }

  public long generation() {
    return proof.registration.generation();
  }

  MachineControllerBlockEntity controller() {
    return proof.controller;
  }

  public StructureService.StructureSubject owner() {
    return proof.owner;
  }

  public ServerLevel level() {
    return proof.level;
  }

  boolean revalidateStructure() {
    return proof.owner.revalidateStructure(proof.registration);
  }

  public void requireServerThread() {
    ServerThreadGuard.require(proof.level, "Recipe resource access");
  }

  boolean matchesLive() {
    return matchesLive(null);
  }

  boolean matchesLive(RecipeTicketProof.PortImageFence portImageFence) {
    ServerThreadGuard.require(proof.level, "Recipe resource access");
    if (portImageFence != null) {
      portImageFence.beginValidation();
    }
    // FE tick limits are not resource revisions. This initial ticket is same-tick
    // only.
    return proof.capturedTick == proof.level.getGameTime() && dependenciesCurrent(true, portImageFence);
  }

  boolean commitCurrent() {
    requireServerThread();
    if (proof.capturedTick != proof.level.getGameTime()
        || proof.owner.structureRegistration() != proof.registration
        || proof.registration.verifier.revision() != proof.structureRevision) {
      return false;
    }
    // Factory dependency validation already revalidates modifiers. Run the ordinary
    // controller's conservative predicates before comparing live resource contents.
    return (proof.controller == null || revalidateStructure()) && matchesLive();
  }

  /**
   * Internal identity of the shared physical image. Local retries can have a
   * different capture.
   */
  public boolean sharesCapture(RecipeExecutionTicket other) {
    return proof == other.proof;
  }

  /**
   * Recapture current-tick authority only when all original identities, revisions
   * and contents still match.
   */
  public Optional<RecipeExecutionTicket> refreshIfUnchanged() {
    ServerThreadGuard.require(proof.level, "Recipe resource access");
    if (!dependenciesCurrent()) {
      return Optional.empty();
    }
    if (proof.capturedTick == proof.level.getGameTime()) {
      return Optional.of(this);
    }
    if (proof.mode == CaptureMode.OUTPUTS && recipePorts != null) {
      // Output-only snapshots have no per-tick FE limit. Retain the exact physical
      // contents and original structure proof just verified above.
      var refreshed = new RecipeTicketProof(proof, proof.ports, proof.level.getGameTime());
      return Optional.of(new RecipeExecutionTicket(refreshed, selectedPorts, recipePorts));
    }
    return RecipeResourceCapture.capture(proof.owner, proof.mode)
        .map(ticket -> ticket.withInputGroup(inputGroup).withPatternSource(patternSource))
        .map(ticket -> recipePorts == null ? ticket : ticket.forRecipePorts(recipePorts, preparationOutputKeys));
  }

  public Optional<RecipeExecutionTicket> currentForCommit() {
    requireServerThread();
    if (proof.capturedTick == proof.level.getGameTime()) {
      return RecipeCommitGuard.validate(this) ? Optional.of(this) : Optional.empty();
    }
    return refreshIfUnchanged().filter(RecipeCommitGuard::validate);
  }

  /**
   * Retain detached preparation across native FE transfers, input quantity
   * changes and explicitly projected, incompatible occupied output quantities,
   * then recapture full current-tick authority. Unscoped extension tickets retain
   * the strict proof.
   */
  public Optional<RecipeExecutionTicket> refreshForPreparation() {
    requireServerThread();
    if (recipePorts == null || proof.mode != CaptureMode.ALL) {
      return currentForCommit();
    }
    if (!preparationDependenciesCurrent()) {
      return Optional.empty();
    }
    if (RecipeCommitGuard.validate(this)) {
      return Optional.of(this);
    }
    var fresh = RecipeResourceCapture.capture(proof.owner, proof.mode)
        .map(
            ticket -> ticket.withInputGroup(inputGroup).withPatternSource(patternSource)
                .forRecipePorts(recipePorts, preparationOutputKeys))
        .filter(RecipeCommitGuard::validate);

    // Capture and component comparisons can reenter the owner. A fresh ticket
    // cannot authorize deductions prepared under an obsolete original context.
    return preparationDependenciesCurrent() ? fresh.filter(RecipeCommitGuard::validate) : Optional.empty();
  }

  /**
   * Binds a detached witness to the same resource view with current-tick proof.
   * Scoped ALL preparation applies its FE and item quantity projections. Resource
   * strategies must additionally validate their own selected physical witnesses;
   * this check grants no write authority and never chooses replacement material.
   */
  public boolean canBindPreparation(RecipeExecutionTicket fresh) {
    requireServerThread();
    if (!samePreparationView(fresh) || !preparationDependenciesCurrent() || !RecipeCommitGuard.validate(fresh)) {
      return false;
    }
    // Component comparisons and structure predicates may reenter. Keep the
    // original context fenced after validating the new capture as well.
    return preparationRevisionsCurrent() && fresh.matchesLive();
  }

  /**
   * Recapture current resource authority for an internal scoped planner whose
   * selected witnesses will be checked separately. Old inventory images are not
   * binding authority; unscoped extension tickets retain their strict contract.
   */
  public Optional<RecipeExecutionTicket> refreshForResourcePreparation() {
    requireServerThread();
    if (recipePorts == null || proof.mode != CaptureMode.ALL) {
      return refreshForPreparation();
    }
    if (!preparationContextCurrent()) {
      return Optional.empty();
    }
    if (RecipeCommitGuard.validate(this)) {
      return Optional.of(this);
    }
    PatternInputSource freshPattern = null;
    if (patternSource != null) {
      freshPattern = patternSource.refreshContext().orElse(null);
      if (freshPattern == null) {
        return Optional.empty();
      }
    }
    var selectedPattern = freshPattern;
    var fresh = RecipeResourceCapture.capture(proof.owner, proof.mode)
        .map(
            ticket -> ticket.withInputGroup(inputGroup).withPatternSource(selectedPattern)
                .forRecipePorts(recipePorts, preparationOutputKeys))
        .filter(this::sameResourcePreparationView).filter(RecipeCommitGuard::validate);
    // Captures and component comparisons may reenter the original owner. Keep
    // both the original context and fresh complete image fenced afterwards.
    return preparationContextCurrent() ? fresh.filter(RecipeCommitGuard::validate) : Optional.empty();
  }

  /**
   * Context-only rebinding opportunity for internal resource strategies. Each
   * strategy must still prove its own selected keys, quantities and addresses;
   * this method never authorizes a resource write or replacement selection.
   */
  public boolean canRebindPreparation(RecipeExecutionTicket fresh) {
    requireServerThread();
    if (recipePorts == null || proof.mode != CaptureMode.ALL) {
      return canBindPreparation(fresh);
    }
    if (!sameResourcePreparationView(fresh) || !preparationContextCurrent() || !RecipeCommitGuard.validate(fresh)) {
      return false;
    }
    return preparationContextCurrent() && fresh.matchesLive();
  }

  /**
   * Callback-free owner/tick stamp for an already preflighted participant's
   * acquisition. Resource witnesses retain their own stamps; this narrow check
   * does not replace full preflight or final transaction authorization.
   */
  public boolean sameTickStampCurrent() {
    requireServerThread();
    var position = proof.owner.structurePosition();
    return proof.capturedTick == proof.level.getGameTime()
        && proof.owner.structureLevel() == proof.level
        && proof.owner.structureRegistration() == proof.registration
        && proof.registration.verifier.revision() == proof.structureRevision
        && proof.level.hasChunkAt(position)
        && proof.level.getBlockEntity(position) == proof.owner
        && (proof.scriptRevision < 0
            || MachineControllerScriptDataService.revision(proof.owner) == proof.scriptRevision);
  }

  private boolean samePreparationView(RecipeExecutionTicket other) {
    if (other == null
        || proof.owner != other.proof.owner
        || proof.level != other.proof.level
        || proof.registration != other.proof.registration
        || proof.mode != other.proof.mode
        || proof.structureRevision != other.proof.structureRevision
        || proof.scriptRevision != other.proof.scriptRevision
        || inputGroup != other.inputGroup
        || patternSource != other.patternSource
        || !Objects.equals(recipePorts, other.recipePorts)
        || !Objects.equals(preparationOutputKeys, other.preparationOutputKeys)
        || selectedPorts.size() != other.selectedPorts.size()) {
      return false;
    }
    for (int index = 0; index < selectedPorts.size(); index++) {
      if (!selectedPorts.get(index).samePreparationView(other.selectedPorts.get(index))) {
        return false;
      }
    }
    return true;
  }

  private boolean sameResourcePreparationView(RecipeExecutionTicket other) {
    if (other == null
        || proof.owner != other.proof.owner
        || proof.level != other.proof.level
        || proof.registration != other.proof.registration
        || proof.mode != other.proof.mode
        || proof.structureRevision != other.proof.structureRevision
        || proof.scriptRevision != other.proof.scriptRevision
        || inputGroup != other.inputGroup
        || (patternSource == null ? other.patternSource != null : !patternSource.samePaymentScope(other.patternSource))
        || !Objects.equals(recipePorts, other.recipePorts)
        || !Objects.equals(preparationOutputKeys, other.preparationOutputKeys)) {
      return false;
    }
    // Pattern virtual ports are a projection of current resources, not stable
    // physical addresses. Their selected witnesses are rebound by the strategy.
    var physical = selectedPorts.stream().filter(port -> !port.patternInput()).toList();
    var otherPhysical = other.selectedPorts.stream().filter(port -> !port.patternInput()).toList();
    if (physical.size() != otherPhysical.size()) {
      return false;
    }
    for (int index = 0; index < physical.size(); index++) {
      if (!physical.get(index).sameResourcePreparationView(otherPhysical.get(index))) {
        return false;
      }
    }
    return true;
  }

  /**
   * Only context/address fences for detached planning. Live inventory contents,
   * component keys, amounts and capacities require separate fresh proof.
   */
  public boolean preparationContextCurrent() {
    return preparationContextInvalidation().isEmpty();
  }

  /** Diagnostic counterpart of the context-only detached planning check. */
  public Optional<Invalidation> preparationContextInvalidation() {
    requireServerThread();
    return Optional.ofNullable(
        proof.preparationContextInvalidation(patternSource, recipePorts == null ? proof.ports : selectedPorts));
  }

  public boolean preparationDependenciesCurrent() {
    return preparationDependenciesCurrent(true);
  }

  /**
   * Inspect the same ordered fences as preparation validation, without logging.
   */
  public Optional<Invalidation> preparationInvalidation() {
    requireServerThread();
    if (!patternSourcesCurrent()) {
      return Optional.of(new Invalidation(Fence.PATTERN_SOURCE, "", -1, -1));
    }
    boolean preparation = recipePorts != null && proof.mode == CaptureMode.ALL;
    return Optional.ofNullable(
        proof.firstInvalidation(
            patternSource,
            recipePorts == null ? proof.ports : selectedPorts,
            true,
            preparation,
            null,
            preparationOutputKeys));
  }

  boolean preparationRevisionsCurrent() {
    return preparationDependenciesCurrent(false);
  }

  private boolean preparationDependenciesCurrent(boolean compareContents) {
    requireServerThread();
    if (recipePorts == null || proof.mode != CaptureMode.ALL) {
      return dependenciesCurrent(compareContents);
    }
    return proof
        .firstInvalidation(patternSource, selectedPorts, compareContents, true, null, preparationOutputKeys) == null;
  }

  public boolean dependenciesCurrent() {
    return dependenciesCurrent(true);
  }

  /**
   * Only for scheduling a retry after a built-in search found no match. Keep
   * every input group and pattern source in scope. FE transfers leave the port
   * identity, capacity and transfer limit checks intact. Grants no payment
   * authority.
   */
  public boolean builtinSearchMissCurrent() {
    requireServerThread();
    return patternSourcesCurrent()
        && proof.builtinSearchMissCurrent(patternSource, recipePorts == null ? proof.ports : selectedPorts);
  }

  private boolean patternSourcesCurrent() {
    return recipePorts != null || patternSource != null || !discoveryComplete() || patternSelectionCurrent();
  }

  private boolean dependenciesCurrent(boolean compareContents) {
    return dependenciesCurrent(compareContents, null);
  }

  private boolean dependenciesCurrent(boolean compareContents, RecipeTicketProof.PortImageFence portImageFence) {
    ServerThreadGuard.require(proof.level, "Recipe resource access");
    return patternSourcesCurrent()
        && proof.matchesDependencies(
            patternSource,
            recipePorts == null ? proof.ports : selectedPorts,
            compareContents,
            false,
            portImageFence);
  }

  /** The detached search may continue while unrelated inventories change. */
  public boolean searchContextCurrent() {
    return preparationContextCurrent();
  }

  /**
   * Returns the first identity/revision fence that invalidated a detached search
   * context. Inventory contents are intentionally not compared here.
   */
  public Optional<Invalidation> searchContextInvalidation() {
    return preparationContextInvalidation();
  }

}
