package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.component.StorageComponent;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceCapture.CaptureMode;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.structure.StructureRoles;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;

/**
 * Ephemeral server-thread resource ticket, not a serializable run or an
 * authority to write.
 */
public final class RecipeExecutionTicket {

    /** First failed fence; diagnostic data contains no inventory contents. */
    public record Invalidation(Fence fence, String partId, long expectedRevision, long actualRevision) {}

    public enum Fence {
        PATTERN_SOURCE,
        SCRIPT,
        UPGRADES,
        THREAD_CONFIGURATION,
        PARALLEL,
        STRUCTURE,
        HATCH_CONTENTS,
        HATCH_STAMP,
        INPUT_GROUP
    }

    /**
     * Factory-owned, server-thread cache. Each hit still checks live contents
     * before reuse.
     */
    public static final class TickCache {

        private final EnumMap<CaptureMode, RecipeExecutionTicket> tickets = new EnumMap<>(CaptureMode.class);
        private final Map<Set<RequiredHatch>, RecipeExecutionTicket> outputTickets = new HashMap<>();

        // A storage instance belongs to exactly one host and channel. Retired hosts must be collectible.
        private final Map<StorageComponent, ItemStack[]> itemHatches = new WeakHashMap<>();
        private StructureService.Registration itemRegistration;
        private long itemRevision;
        private long tick = Long.MIN_VALUE;

        public void beginTick(long now) {
            if (itemRegistration != null && itemRevision != itemRegistration.verifier.revision()) {
                clear();
            }
            if (tick != now) {
                tickets.clear();
                outputTickets.clear();
                tick = now;
            }
        }

        RecipeExecutionTicket current(CaptureMode mode, Set<RequiredHatch> required) {
            return current(mode, required, null);
        }

        RecipeExecutionTicket current(CaptureMode mode, Set<RequiredHatch> required, RecipeTicketProof.HatchImageFence hatchImageFence) {
            var ticket = required == null ? tickets.get(mode) : outputTickets.get(required);
            return ticket != null && ticket.matchesLive(hatchImageFence) ? ticket : null;
        }

        void remember(CaptureMode mode, Set<RequiredHatch> required, RecipeExecutionTicket ticket) {
            if (required == null) {
                // A factory may be idle for many ticks. Its physical cache must never
                // keep a finished discovery, CPU qualifications or delivery tickets alive.
                if (ticket.proof.patternSources != null) {
                    var base = ticket.proof;
                    var physical = new RecipeTicketProof(base, base.hatches, base.capturedTick, null, null);
                    ticket = new RecipeExecutionTicket(physical, ticket.selectedHatches, null);
                }
                tickets.put(mode, ticket);
            } else {
                outputTickets.put(required, ticket);
            }
        }

        RecipeExecutionTicket searchCapture(StructureService.Registration registration) {
            var ticket = tickets.get(CaptureMode.ALL);
            return ticket != null && ticket.proof.registration == registration && ticket.proof.structureRevision == registration.verifier.revision() ? ticket : null;
        }

        ItemStack[] itemImages(StructureService.Registration registration, ResourceHatchComponent hatch) {
            if (itemRegistration != registration || itemRevision != registration.verifier.revision()) {
                itemHatches.clear();
                itemRegistration = registration;
                itemRevision = registration.verifier.revision();
            }
            int size = hatch.inventory().getSlots();
            var previous = itemHatches.get(hatch.storage());
            if (previous == null || previous.length != size) {
                previous = new ItemStack[size];
                itemHatches.put(hatch.storage(), previous);
            }
            return previous;
        }

        public void clear() {
            tickets.clear();
            outputTickets.clear();
            itemHatches.clear();
            itemRegistration = null;
        }
    }

    private final RecipeTicketProof proof;
    private final int inputGroup;
    private final List<RecipeHatchSnapshot> selectedHatches;
    private final List<RecipeHatchSnapshot> virtualHatches;
    private final PatternInputSource patternSource;
    private final Set<RequiredHatch> recipeHatches;
    private final Set<ItemResourceKey> preparationOutputKeys;

    RecipeExecutionTicket(RecipeTicketProof proof, Set<RequiredHatch> capturedRoles) {
        this(proof, selectHatches(proof.hatches, InputGroup.SHARED), capturedRoles);
    }

    private RecipeExecutionTicket(RecipeTicketProof proof, List<RecipeHatchSnapshot> selectedHatches, Set<RequiredHatch> capturedRoles) {
        this.proof = proof;
        inputGroup = InputGroup.SHARED;
        patternSource = null;
        virtualHatches = List.of();
        recipeHatches = capturedRoles == null ? null : Set.copyOf(capturedRoles);
        preparationOutputKeys = null;
        this.selectedHatches = selectedHatches;
    }

    RecipeExecutionTicket renewSearch(PatternSearchSources sources, boolean includeScriptData, RecipeTicketProof.FactoryConfiguration configuration) {
        var next = new RecipeTicketProof(
                proof.owner,
                proof.level,
                proof.registration,
                proof.hatches,
                proof.mode,
                proof.groups,
                sources,
                includeScriptData,
                configuration);
        return new RecipeExecutionTicket(next, selectedHatches, null);
    }

    private RecipeExecutionTicket(RecipeExecutionTicket source, int inputGroup, PatternInputSource patternSource) {
        this(source, inputGroup, patternSource, selectHatches(source.proof.hatches, inputGroup), patternSource == null ? List
                .of() : RecipeResourceCapture.patternHatches(source.proof.level, source.proof.mode, patternSource));
    }

    private RecipeExecutionTicket(RecipeExecutionTicket source, int inputGroup, PatternInputSource patternSource, List<RecipeHatchSnapshot> physical, List<RecipeHatchSnapshot> virtual) {
        this.inputGroup = InputGroup.require(inputGroup);
        proof = source.proof;
        this.patternSource = patternSource;
        virtualHatches = virtual;
        recipeHatches = source.recipeHatches;
        preparationOutputKeys = source.preparationOutputKeys;
        List<RecipeHatchSnapshot> selected;
        if (virtual.isEmpty()) {
            selected = physical;
        } else {
            selected = new ArrayList<RecipeHatchSnapshot>(virtual.size() + physical.size());
            selected.addAll(virtual);
            selected.addAll(physical);
            selected = List.copyOf(selected);
        }
        selectedHatches = filterHatches(selected, recipeHatches);
    }

    private RecipeExecutionTicket(RecipeExecutionTicket source, Set<RequiredHatch> recipeHatches) {
        this(source, recipeHatches, Objects.equals(source.recipeHatches, recipeHatches) ? source.preparationOutputKeys : null);
    }

    private RecipeExecutionTicket(RecipeExecutionTicket source, Set<RequiredHatch> recipeHatches, Set<ItemResourceKey> preparationOutputKeys) {
        proof = source.proof;
        inputGroup = source.inputGroup;
        patternSource = source.patternSource;
        virtualHatches = source.virtualHatches;
        this.recipeHatches = Set.copyOf(recipeHatches);
        this.preparationOutputKeys = preparationOutputKeys == null ? null : Set.copyOf(preparationOutputKeys);
        selectedHatches = filterHatches(source.selectedHatches, this.recipeHatches);
    }

    private static List<RecipeHatchSnapshot> filterHatches(List<RecipeHatchSnapshot> hatches, Set<RequiredHatch> required) {
        return required == null ? hatches : hatches.stream()
                .filter(hatch -> required.contains(new RequiredHatch(hatch.kind(), hatch.selector()))).toList();
    }

    /**
     * Restrict both the start planner's view and its content proof to the selected
     * recipe's roles.
     */
    public RecipeExecutionTicket forRecipeHatches(Set<RequiredHatch> required) {
        requireServerThread();
        return new RecipeExecutionTicket(this, required);
    }

    /**
     * Preparation may retain exact input keys and occupied incompatible output
     * stacks across quantity-only changes. Startup still proves current demands.
     */
    public RecipeExecutionTicket forRecipeHatches(Set<RequiredHatch> required, Set<ItemResourceKey> outputKeys) {
        requireServerThread();
        return new RecipeExecutionTicket(this, required, outputKeys);
    }

    RecipeExecutionTicket forOutputParts(Predicate<RecipeHatchSnapshot> include) {
        requireServerThread();
        var hatches = selectedHatches.stream().filter(include).toList();
        var narrowed = new RecipeTicketProof(proof, hatches, proof.capturedTick);
        return new RecipeExecutionTicket(narrowed, hatches, recipeHatches);
    }

    public RecipeExecutionTicket forHatchKind(HatchKind kind) {
        requireServerThread();
        var hatches = selectedHatches.stream().filter(hatch -> hatch.kind() == kind).toList();
        var narrowed = new RecipeTicketProof(proof, hatches, proof.capturedTick, kind);
        return new RecipeExecutionTicket(narrowed, hatches, null);
    }

    private static List<RecipeHatchSnapshot> selectHatches(List<RecipeHatchSnapshot> hatches, int group) {
        var selected = new ArrayList<RecipeHatchSnapshot>();
        if (group > 0) {
            for (var hatch : hatches) {
                if (hatch.inputGroup() == group) {
                    selected.add(hatch);
                }
            }
        }
        for (var hatch : hatches) {
            if (hatch.inputGroup() == InputGroup.SHARED) {
                selected.add(hatch);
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
                                    boolean watchLimit) {}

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
        return RecipeResourceCapture.recapture(proof).map(base -> base.withInputGroup(inputGroup).withPatternSource(fresh))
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
        private final Map<Integer, List<RecipeHatchSnapshot>> physical = new HashMap<>();
        private final Map<PatternInputSource, List<RecipeHatchSnapshot>> virtual = new HashMap<>();
        private RecipeResourceCapture.PatternHatches capture;
        private int capturing = -1;

        private SearchContexts(List<Integer> groups, List<PatternInputSource> sources) {
            this.groups = groups;
            this.sources = sources;
            size = Math.multiplyExact(groups.size(), sources.size() + 1);
        }

        public int advanceHatches(int index, int budget) {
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
                capture = new RecipeResourceCapture.PatternHatches(proof.level, proof.mode, source);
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
            var hatches = physical.computeIfAbsent(group, key -> selectHatches(proof.hatches, key));
            // Direct diagnostic callers may enumerate without a search budget.
            var patternHatches = source == null ? List.<RecipeHatchSnapshot>of() : virtual
                    .computeIfAbsent(source, key -> RecipeResourceCapture.patternHatches(proof.level, proof.mode, key));
            return new RecipeExecutionTicket(RecipeExecutionTicket.this, group, source, hatches, patternHatches);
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
        return proof.owner == other.proof.owner && proof.level == other.proof.level && Objects.equals(proof.configuration, other.proof.configuration) && inputGroup == other.inputGroup && (patternSource == null ? other.patternSource == null : patternSource.samePaymentScope(other.patternSource));
    }

    Map<String, Integer> dynamicLengths() {
        return proof.registration.dynamicLengths();
    }

    public int parallelLimit() {
        int hardware = proof.parallel == null ? 1 : proof.parallel.limit();
        int base = proof.ordinaryUpgrades == null ? 1 : proof.ordinaryUpgrades.parallelLimit();

        return ParallelCapacity.remaining(proof.registration.pattern.definition, hardware, 0, 0).limit(base);
    }

    public long threadConfigurationRevision() {
        return proof.configuration == null ? -1 : proof.configuration.revision();
    }

    public String defaultRecipeThread() {
        return proof.planning == null ? null : proof.planning.defaultRecipeThread();
    }

    public boolean threadAllows(String thread, ResourceLocation recipe, RecipeExecutionOptions options, boolean needsPreparation) {
        if (proof.planning == null) {
            return true;
        }
        // Deferred searches can screen raw candidates. Preparation needs a bound thread.
        return thread == null ? !needsPreparation : proof.planning.recipeThreadAllowed(thread, recipe, options);
    }

    public int planningParallelLimit(String thread) {
        return proof.planning == null ? parallelLimit() : proof.planning.planningParallelLimit(thread, parallelLimit());
    }

    public int ingredientParallelLimit(int limit) {
        return proof.planning == null ? limit : proof.planning.ingredientParallelLimit(limit);
    }

    /** The starter's run layout is fixed by the host contract, independently of thread selection. */
    public boolean aggregateRuns() {
        return proof.ordinary != null;
    }

    public Optional<String> callbackThread(String thread) {
        return proof.planning == null ? Optional.empty() : proof.planning.controllerRole().callbackThread(thread);
    }

    /** A raw factory search may defer thread selection until admission. */
    public UpgradeSnapshot planningUpgrades(String thread) {
        if (proof.factory == null || thread == null) {
            return proof.ordinaryUpgrades;
        }
        var state = proof.factory.upgradeStartState(thread);
        return state == null ? null : state.upgradeSnapshot();
    }

    UpgradeSnapshot patternUpgrades(String thread) {
        return proof.factory == null ? proof.ordinaryUpgrades : thread == null ? null : proof.factory.patternUpgrades(thread);
    }

    boolean upgradesCurrent(String thread, UpgradeSnapshot expected) {
        return proof.ordinary != null ? proof.ordinary.upgradeSnapshotCurrent(expected) : proof.factory != null && expected.equals(planningUpgrades(thread));
    }

    int parallelBase(String thread, UpgradeSnapshot expected) {
        if (proof.factory != null && !upgradesCurrent(thread, expected)) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        return expected.parallelLimit();
    }

    UpgradeSnapshot ordinaryUpgrades() {
        return proof.ordinaryUpgrades;
    }

    public RecipeInputMiss.Capture beginMissingFactoryInputs(String threadId, RecipeCatalog catalog) {
        requireServerThread();
        return RecipeInputMiss.begin(proof, threadId, catalog);
    }

    List<RecipeHatchSnapshot> allHatches() {
        var result = new ArrayList<>(proof.hatches);
        result.addAll(virtualHatches);
        return List.copyOf(result);
    }

    public List<Integer> inputGroups() {
        var groups = new TreeSet<Integer>();
        groups.add(InputGroup.SHARED);
        proof.hatches.stream()
                .filter(
                        hatch -> hatch.kind() == HatchKind.ITEM_INPUT || hatch.kind() == HatchKind.FLUID_INPUT || hatch.kind() == HatchKind.CHEMICAL_INPUT)
                .forEach(hatch -> groups.add(hatch.inputGroup()));

        return List.copyOf(groups);
    }

    boolean inputGroupsMatch(Map<String, Integer> expected) {
        requireServerThread();

        return proof.groups.stream().allMatch(group -> expected.getOrDefault(group.part(), 0) == group.group()) && proof.hatches.stream().allMatch(hatch -> expected.getOrDefault(hatch.logicalPartId(), 0) == hatch.inputGroup());
    }

    /**
     * No capability callbacks, writes, chunk loads, or reduction of
     * component-bearing stacks to IDs.
     */
    public static Optional<RecipeExecutionTicket> capture(StructureService.StructureSubject owner) {
        return RecipeResourceCapture.capture(owner, CaptureMode.ALL);
    }

    /** Each factory search observes fresh orders and its own pattern rotation. */
    public static Optional<RecipeExecutionTicket> captureForSearch(StructureService.StructureSubject owner) {
        return RecipeResourceCapture.captureForSearch(owner, true, null);
    }

    /**
     * Internal search entry. Unclassified captures keep their full script proof.
     */
    public static Optional<RecipeExecutionTicket> captureForSearch(StructureService.StructureSubject owner, RecipeCatalog catalog, Set<String> allowedIds, String threadId) {
        if (!(owner.structureLevel() instanceof ServerLevel level)) {
            return Optional.empty();
        }
        ServerThreadGuard.require(level, "Recipe search dependency capture");
        return RecipeResourceCapture.captureForSearch(owner, catalog.requiresScriptData(allowedIds), threadId);
    }

    public static Optional<RecipeExecutionTicket> captureForSearch(StructureService.StructureSubject owner, RecipeCatalog catalog, Set<String> allowedIds) {
        return captureForSearch(owner, catalog, allowedIds, null);
    }

    public static Optional<RecipeExecutionTicket> captureComponents(StructureService.StructureSubject owner) {
        return RecipeResourceCapture.capture(owner, CaptureMode.COMPONENTS);
    }

    public static Optional<RecipeExecutionTicket> captureOutputs(StructureService.StructureSubject owner) {
        return RecipeResourceCapture.capture(owner, CaptureMode.OUTPUTS);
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
    public List<RecipeHatchSnapshot> hatches() {
        return selectedHatches;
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
        return proof.roles.selector(position);
    }

    public Map<String, String> componentSelectorBindings() {
        requireServerThread();
        return proof.roles.bindings();
    }

    /** A position scan needs the structure proof, but no captured hatch contents. */
    private record ComponentView(
                                 StructureService.StructureSubject owner,
                                 StructureService.Registration registration,
                                 long revision,
                                 StructureRoles roles,
                                 ServerLevel level) {

        private ComponentView(RecipeTicketProof proof) {
            this(proof.owner, proof.registration, proof.structureRevision, proof.roles, proof.level);
        }

        private boolean current() {
            ServerThreadGuard.require(level, "Recipe resource access");
            return owner.structureRegistration() == registration && registration.verifier.revision() == revision && registration.roles() == roles && registration.verifier.canCommit();
        }

        private void addMatchingPosition(Set<BlockPos> positions, int index, Set<? extends Block> blocks) {
            var position = registration.pattern.position(index);
            var chunk = level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
            if (chunk != null) {
                var block = chunk.getBlockState(position).getBlock();
                if (blocks.contains(block) && roles.permits(index, block)) {
                    positions.add(position);
                }
            }
        }
    }

    /**
     * Visit one exact-block candidate per work unit, including inactive
     * replacements. Use planComponentPositions for ordered sets and typed hatch
     * fallback.
     */
    public Iterator<Optional<BlockPos>> indexedComponentCandidates(Block block) {
        return new ComponentView(proof).current() ? proof.roles.indexedCandidates(block) : Collections.emptyIterator();
    }

    public Iterator<BlockPos> componentPositionCandidates(Set<? extends Block> blocks) {
        return componentPositions(blocks).iterator();
    }

    /**
     * Budgeted equivalent of the ordered component candidate view; this never loads
     * chunks.
     */
    public ComponentPositionPlanning planComponentPositions(Set<? extends Block> blocks) {
        requireServerThread();
        return new ComponentPositionPlanning(new ComponentView(proof), blocks);
    }

    public static final class ComponentPositionPlanning implements RecipeResourcePlanning, Iterator<BlockPos> {

        private ComponentView view;
        private Set<? extends Block> blocks;
        private Iterator<? extends Block> blockTypes;
        private Iterator<Optional<BlockPos>> candidates = Collections.emptyIterator();
        private Iterator<Integer> fallback = Collections.emptyIterator();
        private final TreeSet<BlockPos> positions = new TreeSet<>();
        private Status status = Status.PENDING;
        private boolean indexed = true;
        private boolean needsFallback;
        private boolean closed;

        private ComponentPositionPlanning(ComponentView view, Set<? extends Block> blocks) {
            this.view = view;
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
            if (!view.current()) {
                status = Status.REJECTED;
                return new Progress(status, 0);
            }
            int used = 0;
            while (status == Status.PENDING && used < budget) {
                step();
                used++;
            }
            return new Progress(status, used);
        }

        private void step() {
            if (indexed) {
                if (candidates.hasNext()) {
                    candidates.next().ifPresent(positions::add);
                } else if (blockTypes.hasNext()) {
                    var block = blockTypes.next();
                    needsFallback |= block instanceof HatchBlock;
                    candidates = view.roles.indexedCandidates(block);
                } else if (!needsFallback) {
                    status = Status.READY;
                } else {
                    indexed = false;
                    fallback = view.registration.pattern.recipePartIndices().iterator();
                }
                return;
            }
            if (!fallback.hasNext()) {
                status = Status.READY;
                return;
            }
            int index = fallback.next();
            if (view.roles.channels(index).isEmpty()) {
                return;
            }
            view.addMatchingPosition(positions, index, blocks);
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
                view = null;
                blocks = Set.of();
                blockTypes = Collections.emptyIterator();
                candidates = Collections.emptyIterator();
                fallback = Collections.emptyIterator();
                positions.clear();
            }
        }
    }

    public List<BlockPos> componentPositions(Set<? extends Block> blocks) {
        var view = new ComponentView(proof);
        if (!view.current() || blocks.isEmpty()) {
            return List.of();
        }
        var positions = new TreeSet<BlockPos>();
        for (int index : proof.registration.pattern.componentIndices(blocks)) {
            view.addMatchingPosition(positions, index, blocks);
        }
        if (blocks.stream().anyMatch(HatchBlock.class::isInstance)) {
            for (int index : proof.registration.pattern.recipePartIndices()) {
                if (!proof.roles.channels(index).isEmpty()) {
                    view.addMatchingPosition(positions, index, blocks);
                }
            }
        }
        return List.copyOf(positions);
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

    boolean matchesLive(RecipeTicketProof.HatchImageFence hatchImageFence) {
        ServerThreadGuard.require(proof.level, "Recipe resource access");
        if (hatchImageFence != null) {
            hatchImageFence.beginValidation();
        }
        // FE tick limits are not resource revisions. This initial ticket is same-tick
        // only.
        return proof.capturedTick == proof.level.getGameTime() && dependenciesCurrent(true, hatchImageFence);
    }

    boolean commitCurrent() {
        requireServerThread();
        if (proof.capturedTick != proof.level.getGameTime() || proof.owner.structureRegistration() != proof.registration || proof.registration.verifier.revision() != proof.structureRevision) {
            return false;
        }
        // Conservative predicates can reenter the owner. Check the captured resources
        // after the predicates, for both ordinary and factory controllers.
        return revalidateStructure() && matchesLive();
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
        if (proof.mode == CaptureMode.OUTPUTS && recipeHatches != null) {
            // Output-only snapshots have no per-tick FE limit. Retain the exact physical
            // contents and original structure proof just verified above.
            var refreshed = new RecipeTicketProof(proof, proof.hatches, proof.level.getGameTime());
            return Optional.of(new RecipeExecutionTicket(refreshed, selectedHatches, recipeHatches));
        }
        return RecipeResourceCapture.recapture(proof)
                .map(ticket -> ticket.withInputGroup(inputGroup).withPatternSource(patternSource))
                .map(ticket -> recipeHatches == null ? ticket : ticket.forRecipeHatches(recipeHatches, preparationOutputKeys));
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
        if (recipeHatches == null || proof.mode != CaptureMode.ALL) {
            return currentForCommit();
        }
        if (!preparationDependenciesCurrent()) {
            return Optional.empty();
        }
        if (matchesLive()) {
            return currentForCommit();
        }
        var fresh = RecipeResourceCapture.recapture(proof)
                .map(
                        ticket -> ticket.withInputGroup(inputGroup).withPatternSource(patternSource)
                                .forRecipeHatches(recipeHatches, preparationOutputKeys))
                .filter(RecipeCommitGuard::validate);

        // Capture and component comparisons can reenter the owner. A fresh ticket
        // cannot authorize deductions prepared under an obsolete original context.
        return preparationDependenciesCurrent() ? fresh.filter(RecipeExecutionTicket::matchesLive) : Optional.empty();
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
        if (recipeHatches == null || proof.mode != CaptureMode.ALL) {
            return refreshForPreparation();
        }
        if (!preparationContextCurrent()) {
            return Optional.empty();
        }
        // Only changes that predate the commit check may be rebound. A mutation
        // inside a structure predicate invalidates this attempt outright.
        if (matchesLive()) {
            return currentForCommit();
        }
        PatternInputSource freshPattern = null;
        if (patternSource != null) {
            freshPattern = patternSource.refreshContext().orElse(null);
            if (freshPattern == null) {
                return Optional.empty();
            }
        }
        var selectedPattern = freshPattern;
        var fresh = RecipeResourceCapture.recapture(proof)
                .map(
                        ticket -> ticket.withInputGroup(inputGroup).withPatternSource(selectedPattern)
                                .forRecipeHatches(recipeHatches, preparationOutputKeys))
                .filter(this::sameResourcePreparationView).filter(RecipeCommitGuard::validate);
        // Captures and component comparisons may reenter the original owner. Keep
        // both the original context and fresh complete image fenced afterwards.
        return preparationContextCurrent() ? fresh.filter(RecipeExecutionTicket::matchesLive) : Optional.empty();
    }

    /**
     * Context-only rebinding opportunity for internal resource strategies. Each
     * strategy must still prove its own selected keys, quantities and addresses;
     * this method never authorizes a resource write or replacement selection.
     */
    public boolean canRebindPreparation(RecipeExecutionTicket fresh) {
        requireServerThread();
        if (recipeHatches == null || proof.mode != CaptureMode.ALL) {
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
        return proof.capturedTick == proof.level.getGameTime() && proof.owner.structureLevel() == proof.level && proof.owner.structureRegistration() == proof.registration && proof.registration.verifier.revision() == proof.structureRevision && proof.level.hasChunkAt(position) && proof.level.getBlockEntity(position) == proof.owner && proof.configurationCurrent() && proof.scriptInvalidation() == null;
    }

    private boolean samePreparationContext(RecipeExecutionTicket other) {
        if (other == null || proof.owner != other.proof.owner || proof.level != other.proof.level) {
            return false;
        }
        if (proof.registration != other.proof.registration || proof.mode != other.proof.mode) {
            return false;
        }
        if (proof.structureRevision != other.proof.structureRevision || proof.scriptStamp != other.proof.scriptStamp) {
            return false;
        }
        return Objects.equals(proof.configuration, other.proof.configuration) && inputGroup == other.inputGroup;
    }

    private boolean samePreparationSelection(RecipeExecutionTicket other) {
        return Objects.equals(recipeHatches, other.recipeHatches) && Objects.equals(preparationOutputKeys, other.preparationOutputKeys);
    }

    private boolean samePreparationView(RecipeExecutionTicket other) {
        if (!samePreparationContext(other) || patternSource != other.patternSource || !samePreparationSelection(other) || selectedHatches.size() != other.selectedHatches.size()) {
            return false;
        }
        for (int index = 0; index < selectedHatches.size(); index++) {
            if (!selectedHatches.get(index).samePreparationView(other.selectedHatches.get(index))) {
                return false;
            }
        }
        return true;
    }

    private boolean sameResourcePreparationView(RecipeExecutionTicket other) {
        if (!samePreparationContext(other)) {
            return false;
        }
        boolean samePayment = patternSource == null ? other.patternSource == null : patternSource.samePaymentScope(other.patternSource);
        if (!samePayment || !samePreparationSelection(other)) {
            return false;
        }
        // Pattern virtual hatches are a projection of current resources, not stable
        // physical addresses. Their selected witnesses are rebound by the strategy.
        var physical = selectedHatches.stream().filter(hatch -> !hatch.patternInput()).toList();
        var otherPhysical = other.selectedHatches.stream().filter(hatch -> !hatch.patternInput()).toList();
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
                proof.preparationContextInvalidation(patternSource, recipeHatches == null ? proof.hatches : selectedHatches));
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
        boolean preparation = recipeHatches != null && proof.mode == CaptureMode.ALL;
        return Optional.ofNullable(
                proof.firstInvalidation(
                        patternSource,
                        recipeHatches == null ? proof.hatches : selectedHatches,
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
        if (recipeHatches == null || proof.mode != CaptureMode.ALL) {
            return dependenciesCurrent(compareContents);
        }
        return proof
                .firstInvalidation(patternSource, selectedHatches, compareContents, true, null, preparationOutputKeys) == null;
    }

    public boolean dependenciesCurrent() {
        return dependenciesCurrent(true);
    }

    /**
     * Only for scheduling a retry after a built-in search found no match. Keep
     * every input group and pattern source in scope. FE transfers leave the hatch
     * identity, capacity and transfer limit checks intact. Grants no payment
     * authority.
     */
    public boolean builtinSearchMissCurrent() {
        requireServerThread();
        return patternSourcesCurrent() && proof.builtinSearchMissCurrent(patternSource, recipeHatches == null ? proof.hatches : selectedHatches);
    }

    private boolean patternSourcesCurrent() {
        return recipeHatches != null || patternSource != null || !discoveryComplete() || patternSelectionCurrent();
    }

    private boolean dependenciesCurrent(boolean compareContents) {
        return dependenciesCurrent(compareContents, null);
    }

    private boolean dependenciesCurrent(boolean compareContents, RecipeTicketProof.HatchImageFence hatchImageFence) {
        ServerThreadGuard.require(proof.level, "Recipe resource access");
        return patternSourcesCurrent() && proof.matchesDependencies(
                patternSource,
                recipeHatches == null ? proof.hatches : selectedHatches,
                compareContents,
                false,
                hatchImageFence);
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
