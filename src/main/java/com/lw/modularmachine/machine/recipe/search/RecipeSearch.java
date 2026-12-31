package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeCatalogRequest;
import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers;
import com.lw.modularmachine.machine.recipe.execution.PatternCompatibilityProof;
import com.lw.modularmachine.machine.recipe.execution.PatternInputSource;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeIngredientArrayResolution;
import com.lw.modularmachine.machine.recipe.execution.RecipeInputMiss;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemCallbackService;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemInputAllocation;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemPayments;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemPreparation;
import com.lw.modularmachine.machine.recipe.execution.RecipePlanningHost;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Server-owned multi-resource search with resumable candidate and output
 * planning. It does not consume resources or commit production.
 */
public final class RecipeSearch implements AutoCloseable {

    private final RecipeExecutionTicket ticket;
    private final RecipeCatalog catalog;
    private final RecipeSearchResources resources;
    private final long itemCallbackEpoch = RecipeItemCallbackService.epoch();
    private final long preparationHandlerEpoch = RecipePreparationHandlers.epoch();
    private final RecipeSearchResources.GroupItems groupItems;
    private RecipePlanner.Session<ItemResourceKey> session;
    private ResourceSnapshot<ItemResourceKey> preparationSnapshot;
    private List<RecipeCandidate<ItemResourceKey>> screeningCandidates;
    private RecipeResourceRequirements screeningRequirements;
    private int screeningCursor;
    private List<RecipeSearchResource.Captured> screeningResources;
    private int screeningResourceCursor;
    private boolean screeningNeedsPreparation;
    private List<RecipeCandidate<ItemResourceKey>> inputPreparationCandidates = new ArrayList<>();
    private final List<RecipeCandidate<ItemResourceKey>> acceptedCandidates = new ArrayList<>();
    private final BitSet admittedRanks = new BitSet();
    private final Map<String, CompiledRecipeSet.Entry<ItemResourceKey>> preparedCandidates = new Object2ObjectOpenHashMap<>();
    private final List<CompiledRecipeSet.Entry<ItemResourceKey>> orderedEntries = new ArrayList<>();
    private List<RecipeCandidate<ItemResourceKey>> screeningOrder;
    private int entryCursor;
    private final Map<String, PreparedInputs> preparedDefinitions = new Object2ObjectOpenHashMap<>();
    private int inputPreparationCursor;
    private RecipeItemCallbackService.InputPreparation inputPreparation;
    private RecipeIngredientArrayPreparation ingredientPreparation;
    private long inputPreparationEpoch = -1;
    private long inputPreparationWork;
    private RecipePreparationHandlers.Session preChecks;
    private boolean preChecked;
    private final Object2IntMap<String> preparationLimits = new Object2IntOpenHashMap<>();

    private record PreparedInputs(
                                  MachineRecipe definition,
                                  RecipeCandidate<ItemResourceKey> original,
                                  RecipeCandidate<ItemResourceKey> effective,
                                  long epoch) {}

    private RecipeStartPlan selected;
    private final RecipeCatalog.CapturedResources resourceSearches;
    private RecipeCatalog.CandidateQuery candidateQuery;
    private boolean bootstrapComplete;
    private ResourcePlanningSequence resourcePlans;
    private RecipeInputPlanning resourceInputs;
    private long resourceWork;
    private final UpgradeRecipeCheckHandlers.Scope factoryScope;
    private final ThreadSelection selection;
    private final UpgradeSnapshot upgrades;

    private RecipeStartPlan pendingFactoryPlan;
    private SelectedInputs selectedInputs;
    private final PendingInputsQueue pendingInputs;
    private final boolean ownsPendingInputs;
    private PendingCheck pendingCheck;
    private PatternCompatibilityProof screeningPatternProof;
    private boolean screeningPatternAccepted;
    private PatternCompatibilityProof preparedPatternProof;
    private ResourcePlanningSequence pendingVerification;
    private RecipeSearchResource.ReplenishmentProof pendingProof;
    private boolean closed;
    private long checkWork;
    private List<RecipeExecutionTicket> groups;
    private final RecipeCatalog.CandidateFilter filter;
    private final IndexGroupState continuationGroup;
    private final int groupSlotIndex;
    private BitSet indexedItemCandidates;
    private int rankLimit = Integer.MAX_VALUE;
    private BitSet rejectedRanks;
    private int groupCursor;
    private RecipeSearch groupSearch;
    private final List<RecipeSearch> groupSearches = new ArrayList<>();
    private final List<RecipeStartPlan> groupPlans = new ArrayList<>();
    private final List<CompletedGroup> completedGroups = new ArrayList<>();
    private final List<ResourceFailure> resourceFailures = new ArrayList<>();
    private boolean hasGroupResourceEvidence;
    private final BitSet finishedGroups = new BitSet();
    private RecipeStartPlan groupBest;
    private int groupBestIndex = -1;
    private final RetainedGroups retained = new RetainedGroups();
    private PatternOutputIndex.Query outputQuery;
    private boolean excludedByItems;
    private int choiceCursor;
    private RecipeSelectionProof pendingChoice;
    private int bestCursor;
    private int bestRank = Integer.MAX_VALUE;
    private int fluidCursor;
    private Set<UUID> independentFluids;
    private GroupIndexContinuation pendingGroupIndexContinuation;
    private IndexGroupState retryContinuationGroup;
    private IndexContinuation continuation;
    private long completedGroupWork;
    private final LinkedHashSet<RecipeResourceRequirements> roles = new LinkedHashSet<>();
    private List<RecipeCandidate<ItemResourceKey>> diagnosticCandidates;
    private int diagnosticCursor;
    private Iterator<RecipeResourceRequirements> diagnosticRoles;
    private HatchKind missingResource;
    private boolean resourcesDiagnosed;
    private boolean physicalInputsMissing;
    private boolean allGroupsMissingInputs = true;
    private boolean allDiagnosticRolesPresent;
    private RecipeInputMiss inputMiss;
    private RecipeInputMiss.Capture inputMissCapture;
    private RecipeItemPayments.InputRecheck allocationFailure;
    private long allocationFailurePreparationEpoch;
    private RecipeSearch resourceRetry;
    private RecipeStartPlan retryOriginal;
    private String retryRecipeId;
    private boolean retryParentCandidatePending;
    private boolean retryParentCursorAdvanced;
    private String activeCandidateRecipeId;
    private long completedRetryWork;
    private long retainedInputChanceSeed = -1;
    private boolean resourcesChangedAtCompletion;
    private RecipeSearchFailureLedger.Update quantityUpdate;
    private RecipeSearchFailureLedger quantities;
    private List<RecipeCandidate<ItemResourceKey>> deferredCandidates;
    private int deferredCursor;
    private long finishedPlannerWork;
    private boolean eagerPreparation;
    private RecipeStartPlan choiceBound;
    private String wakeScope = "DISCOVERY";
    private String retention = "PENDING";
    private int candidateCount;
    private int preparedCount;

    private record GroupKey(int inputGroup, PatternInputSource.Identity source) {

        static GroupKey of(RecipeExecutionTicket ticket) {
            var source = ticket.patternSource();
            return new GroupKey(ticket.inputGroup(), source == null ? null : source.identity());
        }
    }

    private record IndexGroupState(
                                   GroupKey key,
                                   long sequence,
                                   BitSet itemCandidates,
                                   Map<ItemResourceKey, Long> inputs,
                                   RecipeSearchResources.InputImage inputImage,
                                   RecipeSearchFailureLedger quantities) {

        private IndexGroupState {
            itemCandidates = quantities == null ? (BitSet) itemCandidates.clone() : null;
        }

        private int entries() {
            return inputs.size() + (inputImage == null ? 0 : inputImage.size());
        }

        private long bytes() {
            return RecipeSearchResources.ENTRY_BYTES * entries() + (quantities == null ? itemCandidates
                    .size() / 8L : quantities.maximumBytes());
        }

        private Set<ItemResourceKey> itemKeys() {
            return inputs.keySet();
        }

        @Override
        public BitSet itemCandidates() {
            return (BitSet) itemCandidates.clone();
        }
    }

    /**
     * A completed miss has no remaining planner cursor. Keep only its choice
     * evidence.
     */
    private record CompletedGroup(
                                  RecipeExecutionTicket ticket,
                                  RecipeSearchFailureLedger quantities,
                                  BitSet itemCandidates,
                                  int firstIndependentFluid,
                                  BitSet admitted,
                                  List<ResourceFailure> resourceFailures,
                                  GroupDiagnostic diagnostic) {

        private void include(RecipeSelectionProof proof, int limit, boolean parallel, int firstRank) {
            if (parallel || limit > firstRank) {
                proof.include(ticket, quantities, itemCandidates, admitted, parallel, limit);
            }
        }
    }

    private record GroupIndexContinuation(RecipeExecutionTicket ticket, IndexGroupState state) {}

    record ResourceFailure(RecipeSearchResource.FailureProof proof, int rank) {}

    /**
     * Completed groups only. Exceeding a retention limit never truncates this
     * visit.
     */
    private static final class RetainedGroups {

        private static final int MAX_GROUPS = 128;
        private static final long MAX_BYTES = RecipeSearchResources.RETENTION_BYTES;
        private final Map<GroupKey, IndexGroupState> states = new LinkedHashMap<>();
        private int entries;
        private long bytes;

        private void release(PatternInputSource source) {
            if (source == null || source.container() == null) {
                return;
            }
            var iterator = states.values().iterator();
            while (iterator.hasNext()) {
                var state = iterator.next();
                var identity = state.key().source();
                if (identity != null && source.instance().equals(identity.instance()) && source.container().equals(identity.container()) && Objects.equals(source.job(), identity.job())) {
                    iterator.remove();
                    entries -= state.entries();
                    bytes -= state.bytes();
                }
            }
        }

        private String add(IndexGroupState state) {
            if (state == null) {
                return "NO_INDEX";
            }
            var previous = states.remove(state.key());
            if (previous != null) {
                entries -= previous.entries();
                bytes -= previous.bytes();
            }
            if (states.size() >= MAX_GROUPS) {
                return "GROUP_LIMIT";
            }
            if (bytes + state.bytes() > MAX_BYTES) {
                return "LEDGER_LIMIT";
            }
            entries += state.entries();
            bytes += state.bytes();
            states.put(state.key(), state);
            return "RETAINED";
        }
    }

    /**
     * Detached completed observations. Identity is independent of this visit's
     * rotation.
     */
    public static final class IndexContinuation {

        private final WeakReference<RecipeCatalog> catalog;
        private final Set<String> allowedIds;
        private final long generation;
        private final long definitionEpoch;
        private final long structureRevision;
        private final WeakReference<StructureService.Registration> registration;
        private final Map<GroupKey, IndexGroupState> groups;
        private final WeakReference<StructureService.StructureSubject> owner;
        private final String thread;
        private final long preparationEpoch;
        private final long itemEpoch;
        private final long configurationRevision;
        private final UpgradeSnapshot upgrades;
        private final int entries;
        private final long bytes;

        private IndexContinuation(RecipeSearch search) {
            catalog = new WeakReference<>(search.catalog);
            allowedIds = search.filter.allowedIds;
            generation = search.ticket.generation();
            definitionEpoch = search.ticket.definitionEpoch();
            structureRevision = search.ticket.structureRevision();
            registration = new WeakReference<>(search.ticket.owner().structureRegistration());
            groups = Map.copyOf(search.retained.states);
            owner = new WeakReference<>(search.ticket.owner());
            thread = search.selection.threadId();
            preparationEpoch = search.preparationHandlerEpoch;
            itemEpoch = search.itemCallbackEpoch;
            configurationRevision = search.ticket.threadConfigurationRevision();
            upgrades = search.upgrades;
            entries = search.retained.entries;
            bytes = search.retained.bytes;
        }

        private boolean matches(RecipeCatalog currentCatalog, RecipeExecutionTicket currentTicket, RecipeCatalog.CandidateFilter currentFilter, String currentThread) {
            return catalog.get() == currentCatalog && owner.get() == currentTicket.owner() && registration.get() == currentTicket.owner().structureRegistration() && Objects.equals(thread, currentThread) && preparationEpoch == RecipePreparationHandlers.epoch() && RecipeItemCallbackService.isCurrent(itemEpoch) && configurationRevision == currentTicket.threadConfigurationRevision() && Objects.equals(upgrades, currentTicket.planningUpgrades(thread)) && Objects.equals(allowedIds, currentFilter.allowedIds) && generation == currentTicket.generation() && definitionEpoch == currentTicket.definitionEpoch() && structureRevision == currentTicket.structureRevision();
        }

        private IndexGroupState find(RecipeExecutionTicket ticket) {
            return groups.get(GroupKey.of(ticket));
        }

        public int retainedEntries() {
            return entries;
        }

        public int retainedGroups() {
            return groups.size();
        }

        public long retainedLedgerBytes() {
            return bytes;
        }
    }

    /** Static recipe metadata retained after a successful locked factory start. */
    public static final class LockedRestart {

        private final RecipeCatalog catalog;
        private final RecipeCatalog.CandidateFilter filter;
        private final String threadId;
        final String recipeId;
        private final long generation;
        private final long definitionEpoch;
        private final long structureRevision;
        private final long configurationRevision;
        private final RecipeCatalog.SearchEntry entry;
        private final List<RecipeCandidate<ItemResourceKey>> candidates;
        private final List<CompiledRecipeSet.Entry<ItemResourceKey>> plannerEntries;
        private final ItemResourceKey itemAnchor;
        final ItemResourceKey singleInput;
        private final Set<ItemResourceKey> itemKeys;
        private final boolean providerConditions;

        private LockedRestart(RecipeSearch search, String recipeId) {
            this.catalog = search.catalog;
            filter = search.filter;
            threadId = search.selection.threadId();
            this.recipeId = recipeId;
            configurationRevision = search.ticket.threadConfigurationRevision();
            generation = search.ticket.generation();
            definitionEpoch = search.ticket.definitionEpoch();
            structureRevision = search.ticket.structureRevision();
            entry = catalog.searchEntry(recipeId);
            candidates = List.of(catalog.recipes().candidates().get(filter.firstRank));
            plannerEntries = List.of(entry.inputs());
            itemAnchor = catalog.recipes().inputIndex().anchorKey(filter.firstRank);
            providerConditions = catalog.hasProviderConditions(recipeId);
            itemKeys = entry.transformsInputs() || providerConditions ? null : entry.inputs().input.keySet();
            singleInput = itemKeys != null && itemKeys.size() == 1 ? itemKeys.iterator().next() : null;
        }

        Set<ItemResourceKey> itemKeys() {
            return itemKeys;
        }

        boolean requiresConditionProof() {
            return providerConditions;
        }

        private List<RecipeCandidate<ItemResourceKey>> candidates(ResourceSnapshot<ItemResourceKey> snapshot, List<RecipeSearchResource.Captured> currentResources) {
            if (!entry.transformsInputs()) {
                if (itemAnchor != null && !snapshot.inputs().containsKey(itemAnchor)) {
                    return List.of();
                }
                for (var resource : currentResources) {
                    if (!resource.inputs().matchesRank(filter.firstRank)) {
                        return List.of();
                    }
                }
            }
            return candidates;
        }

        private boolean matches(RecipeCatalog currentCatalog, RecipeExecutionTicket ticket, Set<String> allowedIds) {
            return catalog == currentCatalog && allowedIds != null && allowedIds.size() == 1 && allowedIds.contains(recipeId) && generation == ticket.generation() && definitionEpoch == ticket.definitionEpoch() && structureRevision == ticket.structureRevision() && configurationRevision == ticket.threadConfigurationRevision();
        }
    }

    /** Bind the logical thread once for all groups and retries. Only beginFactory requests early upgrade checks. */
    private record ThreadSelection(String threadId, RecipePlanningHost.Factory factory) {

        UpgradeRecipeCheckHandlers.Scope captureChecks() {
            return factory == null ? null : UpgradeRecipeCheckHandlers.capture(factory, threadId);
        }
    }

    private record PendingInputs(
                                 RecipeCandidate<ItemResourceKey> candidate,
                                 MachineRecipe definition,
                                 RecipeExecutionTicket ticket,
                                 RecipeItemInputAllocation allocation) {}

    private record PendingKey(String recipeId, RecipeExecutionTicket ticket) {}

    private static final class PendingInputsQueue {

        private final PriorityQueue<PendingInputs> queue = new PriorityQueue<>((left, right) -> {
            int priority = Integer.compare(right.candidate().priority(), left.candidate().priority());
            return priority != 0 ? priority : left.candidate().id().compareTo(right.candidate().id());
        });
        private final Set<PendingKey> seen = new HashSet<>();

        private void add(PendingInputs pending) {
            if (seen.add(new PendingKey(pending.candidate().id(), pending.ticket()))) {
                queue.add(pending);
            }
        }
    }

    private record PendingCheck(
                                PendingInputs pending,
                                RecipeExecutionTicket ticket,
                                PatternCompatibilityProof pattern,
                                RecipeInputPlanning inputs,
                                ResourcePlanningSequence outputs,
                                List<RecipeResourceExecution.Output> liveOutputs) {}

    private RecipeSearch(RecipeExecutionTicket ticket, RecipeCatalog catalog, RecipeCatalog.CandidateFilter filter, ThreadSelection selection, List<RecipeExecutionTicket> groups, IndexContinuation continuation) {
        this.ticket = ticket;
        this.catalog = catalog;
        resources = new RecipeSearchResources(catalog, filter, null);
        this.filter = filter;
        continuationGroup = null;
        groupSlotIndex = -1;
        this.selection = selection;
        upgrades = ticket.planningUpgrades(selection.threadId());
        this.groups = groups;
        this.continuation = continuation;

        pendingInputs = new PendingInputsQueue();
        ownsPendingInputs = true;
        factoryScope = selection.captureChecks();
        groupItems = null;
        session = null;
        resourceSearches = null;
    }

    private RecipeSearch(RecipeExecutionTicket ticket, RecipeCatalog catalog, RecipeCatalog.CandidateFilter filter, ThreadSelection selection, RecipeSearchResources resources, PendingInputsQueue pendingInputs, IndexGroupState continuationGroup, int groupSlotIndex) {
        this.ticket = ticket;
        this.catalog = catalog;
        this.resources = resources;
        ownsPendingInputs = pendingInputs == null;
        this.pendingInputs = ownsPendingInputs ? new PendingInputsQueue() : pendingInputs;
        this.filter = filter;
        this.continuationGroup = continuationGroup;
        this.groupSlotIndex = groupSlotIndex;
        this.selection = selection;
        upgrades = ticket.planningUpgrades(selection.threadId());
        factoryScope = selection.captureChecks();
        if (continuationGroup != null) {
            wakeScope = ticket.patternChangeScope(continuationGroup.sequence());
        }
        boolean compareForReuse = continuationGroup != null && ("UNCHANGED".equals(wakeScope) || "ORDINARY".equals(wakeScope));
        groupItems = resources.new GroupItems(ticket, continuationGroup == null ? null : continuationGroup.inputImage(),
                compareForReuse ? continuationGroup.inputs() : null);
        resourceSearches = catalog.new CapturedResources(resources.restart == null ? null : resources.restart.recipeId);
    }

    private int advanceBootstrap(int budget) {
        int used = groupItems.advance(budget);
        if (groupItems.complete() && preparationSnapshot == null && used < budget) {
            preparationSnapshot = groupItems.snapshot();
            screeningRequirements = RecipeResourceRequirements.capture(ticket);
            used++;
        }
        if (preparationSnapshot != null && resources.startupItems != null && quantities == null && used < budget) {
            if (quantityUpdate == null) {
                quantityUpdate = resources.startupItems.update(
                        continuationGroup == null ? null : continuationGroup.quantities(),
                        preparationSnapshot.inputs(),
                        groupItems.changedKeys());
            }
            used += quantityUpdate.advance(budget - used);
            quantities = quantityUpdate.result();
            if (quantities == null) {
                resourceWork += used;
                return used;
            }
            quantityUpdate = null;
            if (quantities.excludesAll(filter.allowedRanks)) {
                // No resource query, output posting or preparation can restore a
                // missing mandatory row in this exact group and capture.
                physicalInputsMissing = factoryScope != null && rankLimit == Integer.MAX_VALUE && rejectedRanks == null;
                indexedItemCandidates = new BitSet();
                excludedByItems = true;
                bootstrapComplete = true;
                resourceWork += used;
                return used;
            }
        }
        while (preparationSnapshot != null && !resourceSearches.complete() && used < budget) {
            resourceSearches.captureNext(ticket, resources);
            used++;
        }
        if (preparationSnapshot != null && resourceSearches.complete() && used < budget) {
            if (resources.restart != null && !resources.restart.requiresConditionProof()) {
                screeningCandidates = resources.restart.candidates(preparationSnapshot, resourceSearches.all());
                candidateCount = screeningCandidates.size();
                indexedItemCandidates = new BitSet(catalog.recipes().size());
                int rank = catalog.recipes().rankOf(resources.restart.recipeId);
                if (rank >= 0) {
                    indexedItemCandidates.set(rank);
                }
                bootstrapComplete = true;
                used++;
            } else {
                var pattern = ticket.patternSource();
                if (candidateQuery == null && outputQuery == null && pattern != null && pattern.definition() != null && catalog.patternOutputs() != null) {
                    outputQuery = catalog.patternOutputs().new Query(pattern.definition(), continuationSeedRanks(),
                            filter.allowedRanks);
                }
                if (candidateQuery == null && outputQuery != null) {
                    used += outputQuery.advance(budget - used);
                    if (!outputQuery.complete() || used == budget) {
                        resourceWork += used;
                        return used;
                    }
                }
                if (candidateQuery == null) {
                    candidateQuery = catalog.candidateQuery(
                            preparationSnapshot.inputs(),
                            resourceSearches.all(),
                            filter,
                            rankLimit,
                            rejectedRanks,
                            outputQuery == null ? continuationSeedRanks() : outputQuery.candidates());
                }
                used += candidateQuery.advance(budget - used);
                if (candidateQuery.complete()) {
                    indexedItemCandidates = candidateQuery.itemCandidateRanks();
                    screeningCandidates = candidateQuery.candidates();
                    candidateCount = screeningCandidates.size();
                    physicalInputsMissing = factoryScope != null && screeningCandidates.isEmpty() && rankLimit == Integer.MAX_VALUE && rejectedRanks == null && resourceSearches.missingPhysicalInputs(preparationSnapshot.inputs(), filter);
                    bootstrapComplete = true;
                }
            }
        }
        resourceWork += used;
        return used;
    }

    private BitSet continuationSeedRanks() {
        if (quantities != null) {
            // The complete eligible set includes unchanged successes and every rank
            // for which this index has no exclusion. Other queries are always fresh.
            return quantities.candidates();
        }
        if (continuationGroup == null || continuationGroup.quantities() != null) {
            return null;
        }
        var seed = continuationGroup.itemCandidates();
        var addedKeys = new HashSet<>(preparationSnapshot.inputs().keySet());
        addedKeys.removeAll(continuationGroup.itemKeys());
        if (!addedKeys.isEmpty()) {
            seed.or(catalog.itemCandidatesAffectedBy(addedKeys));
            seed.or(catalog.booleanItemConditionRanks());
        }
        return seed;
    }

    private int advanceCandidateScreening(int budget) {
        int used = 0;
        while (screeningCursor < screeningCandidates.size() && used < budget) {
            var candidate = screeningCandidates.get(screeningCursor);
            if (screeningPatternProof != null) {
                int work = screeningPatternProof.advance(budget - used);
                used += work;
                resourceWork += work;
                if (screeningPatternProof.status() == PatternCompatibilityProof.Status.PENDING) {
                    break;
                }
                screeningPatternAccepted = screeningPatternProof.status() == PatternCompatibilityProof.Status.MATCH;
                screeningPatternProof.close();
                screeningPatternProof = null;
                if (!screeningPatternAccepted) {
                    screeningCursor++;
                    continue;
                }
                if (used == budget) {
                    break;
                }
            }
            used++;
            resourceWork++;
            var definition = catalog.definition(candidate.id());
            if (screeningResources != null) {
                var resource = screeningResources.get(screeningResourceCursor++);
                if (!resource.available(candidate.id(), definition)) {
                    screeningResources = null;
                    screeningCursor++;
                } else if (screeningResourceCursor == screeningResources.size()) {
                    acceptScreened(candidate);
                }
                continue;
            }
            var entry = catalog.searchEntry(candidate.id());
            boolean transformsInput = entry.transformsInputs();
            screeningNeedsPreparation = needsInputPreparation(entry);
            if (!transformsInput && definition != null && screeningRequirements.missing(definition).isPresent() || !threadAllows(entry, definition, screeningNeedsPreparation)) {
                screeningPatternAccepted = false;
                screeningCursor++;
                continue;
            }
            if (!transformsInput && !screeningPatternAccepted) {
                screeningPatternProof = PatternProductionService.prepareMatch(ticket, definition, selection.threadId());
                if (screeningPatternProof.status() == PatternCompatibilityProof.Status.PENDING) {
                    continue;
                }
                screeningPatternAccepted = screeningPatternProof.status() == PatternCompatibilityProof.Status.MATCH;
                screeningPatternProof.close();
                screeningPatternProof = null;
                if (!screeningPatternAccepted) {
                    screeningCursor++;
                    continue;
                }
            }
            screeningPatternAccepted = false;
            // Keep potentially payable ranks even if their resource-specific
            // checks fail. An increase can also restore e.g. a tool row.
            if (quantities != null) {
                admittedRanks.set(catalog.recipes().rankOf(candidate.id()));
            }
            screeningResources = transformsInput ? List.of() : resourceSearches.forRecipe(candidate.id());
            screeningResourceCursor = 0;
            if (screeningResources.isEmpty()) {
                acceptScreened(candidate);
            }
        }
        if (screeningCursor == screeningCandidates.size()) {
            screeningOrder = acceptedCandidates;
            screeningCandidates = null;
            if (quantities != null && !eagerPreparation && !inputPreparationCandidates.isEmpty() && acceptedCandidates.size() > 1) {
                deferredCandidates = acceptedCandidates;
                prepareNextRank();
            }
            if (resources.restart != null && session == null && inputPreparationCandidates.isEmpty()) {
                session = RecipePlanner.prepareEntries(preparationSnapshot, List.of());
            }
        }
        return used;
    }

    private void acceptScreened(RecipeCandidate<ItemResourceKey> candidate) {
        screeningPatternAccepted = false;
        acceptedCandidates.add(candidate);
        eagerPreparation |= quantities != null && !catalog.canDeferPreparation(candidate.id());
        if (screeningNeedsPreparation) {
            inputPreparationCandidates.add(candidate);
            inputPreparationEpoch = itemCallbackEpoch;
        } else if (resources.restart != null) {
            session = RecipePlanner.prepareEntries(preparationSnapshot, resources.restart.plannerEntries);
        } else {
            preparedCandidates.put(candidate.id(), catalog.searchEntry(candidate.id()).inputs());
        }
        screeningCursor++;
        screeningResources = null;
    }

    /** One planner at a time for callback-free ranks, in catalog order. */
    private void prepareNextRank() {
        if (session != null) {
            finishedPlannerWork += session.totalWork();
            session = null;
        }
        inputPreparationCursor = 0;
        orderedEntries.clear();
        entryCursor = 0;
        var candidate = deferredCandidates.get(deferredCursor++);
        screeningOrder = List.of(candidate);
        inputPreparationCandidates = preparedCandidates.containsKey(candidate.id()) ? List.of() : screeningOrder;
    }

    private boolean needsInputPreparation(RecipeCatalog.SearchEntry entry) {
        return entry.transformsInputs() || entry.id() != null && RecipePreparationHandlers
                .has(ticket.owner().structureMachineId(), entry.id(), RecipePreparationEvents.Type.PRE_CHECK);
    }

    private boolean threadAllows(RecipeCatalog.SearchEntry entry, MachineRecipe definition, boolean needsPreparation) {
        return definition == null || ticket.threadAllows(selection.threadId(), entry.id(), definition.executionOptions(), needsPreparation);
    }

    static boolean resourcesFeasible(String recipeId, MachineRecipe definition, List<RecipeSearchResource.Captured> resources) {
        for (var resource : resources) {
            if (!resource.available(recipeId, definition)) {
                return false;
            }
        }

        return true;
    }

    private int advanceInputPreparations(int budget) {
        int used = 0;
        while (inputPreparationCursor < inputPreparationCandidates.size() && used < budget) {
            var original = inputPreparationCandidates.get(inputPreparationCursor);
            var definition = catalog.definition(original.id());
            if (!preChecked) {
                if (preChecks == null) {
                    preparedCount++;
                    preChecks = RecipePreparationHandlers.begin(
                            ticket.owner(),
                            catalog.searchEntry(original.id()).id(),
                            selection.threadId(),
                            RecipePreparationEvents.Type.PRE_CHECK,
                            RecipePreparationHandlers.parallelLimit(ticket, selection.threadId(), definition),
                            null);
                }
                int work = preChecks.advance(budget - used);
                used += work;
                inputPreparationWork += work;
                if (!preChecks.current()) {
                    throw new RecipeSearchInvalidation(
                            RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                            RecipeSearchInvalidation.Cause.PRE_CHECK,
                            ticket);
                }
                if (!ticket.searchContextCurrent()) {
                    throw new RecipeSearchInvalidation(
                            RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                            RecipeSearchInvalidation.Cause.TICKET_SEARCH_CONTEXT,
                            ticket);
                }
                if (!catalog.isCurrent()) {
                    throw new RecipeSearchInvalidation(
                            RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                            RecipeSearchInvalidation.Cause.CATALOG_PUBLICATION,
                            ticket);
                }
                if (!preChecks.complete()) {
                    return used;
                }
                if (preChecks.rejected()) {
                    preChecks = null;
                    inputPreparationCursor++;
                    continue;
                }
                preparationLimits.put(original.id(), preChecks.parallelism());
                preChecks = null;
                preChecked = true;
            }
            if (!definition.ingredientArrays().isEmpty() || !RecipeItemPreparation.symbolicInputModifierRows(definition).isEmpty()) {
                if (ingredientPreparation == null) {
                    ingredientPreparation = new RecipeIngredientArrayPreparation(
                            ticket,
                            definition,
                            original,
                            preparationSnapshot,
                            groupItems.completeMatchingSlots(),
                            resourceSearches.forRecipe(original.id()),
                            selection.threadId(),
                            catalog,
                            preparationLimits.getOrDefault(original.id(), Integer.MAX_VALUE));
                }
                ingredientPreparation.advance(budget - used);
                used += ingredientPreparation.workUsed();
                inputPreparationWork += ingredientPreparation.workUsed();
                if (!ingredientPreparation.finished()) {
                    return used;
                }
                if (ingredientPreparation.prepared().isPresent()) {
                    var nativeRecipe = ingredientPreparation.prepared().orElseThrow();
                    var candidate = RecipeItemCallbackService
                            .compilePrepared(nativeRecipe, catalog.searchEntry(original.id()).id(), ticket.level().registryAccess());
                    recordPreparedCandidate(original, candidate, nativeRecipe);
                    preparationLimits.mergeInt(original.id(), ingredientPreparation.preparedParallelLimit(), Math::min);
                    preparedDefinitions
                            .put(original.id(), new PreparedInputs(nativeRecipe, original, candidate, ingredientPreparation.epoch()));
                }
                ingredientPreparation.close();
                ingredientPreparation = null;
                preChecked = false;
                inputPreparationCursor++;
                continue;
            }
            if (inputPreparation == null) {
                var registries = ticket.level().registryAccess();
                var thread = ticket.callbackThread(selection.threadId());
                inputPreparation = RecipeItemCallbackService.beginInputs(
                        definition,
                        RecipeItemPreparation.context(ticket, catalog.searchEntry(original.id()).id(), thread, 1),
                        registries);
            }
            inputPreparation.advance(budget - used);
            used += inputPreparation.workUsed();
            inputPreparationWork += inputPreparation.workUsed();
            if (!inputPreparation.rejected() && inputPreparation.prepared().isEmpty()) {
                return used;
            }
            var prepared = inputPreparation.prepared();
            if (prepared.isPresent()) {
                var value = prepared.orElseThrow();
                var nativeRecipe = value.definition();
                if (RecipeResourceRequirements.missing(ticket, nativeRecipe).isEmpty() && resourcesFeasible(original.id(), nativeRecipe, resourceSearches.forRecipe(original.id()))) {
                    if (preparedPatternProof == null) {
                        preparedPatternProof = PatternProductionService.prepareMatch(ticket, nativeRecipe, selection.threadId());
                    }
                    int work = preparedPatternProof.advance(budget - used);
                    used += work;
                    inputPreparationWork += work;
                    if (preparedPatternProof.status() == PatternCompatibilityProof.Status.PENDING) {
                        return used;
                    }
                    if (preparedPatternProof.status() == PatternCompatibilityProof.Status.MATCH) {
                        var candidate = RecipeItemCallbackService.compilePrepared(
                                nativeRecipe,
                                catalog.searchEntry(original.id()).id(),
                                ticket.level().registryAccess());
                        recordPreparedCandidate(original, candidate, nativeRecipe);
                        preparedDefinitions
                                .put(original.id(), new PreparedInputs(nativeRecipe, original, candidate, value.epoch()));
                    }
                }
            }
            if (preparedPatternProof != null) {
                preparedPatternProof.close();
                preparedPatternProof = null;
            }
            inputPreparation = null;
            preChecked = false;
            inputPreparationCursor++;
        }
        if (inputPreparationCursor == inputPreparationCandidates.size()) {
            while (entryCursor < screeningOrder.size() && used < budget) {
                var entry = preparedCandidates.get(screeningOrder.get(entryCursor++).id());
                if (entry != null) {
                    orderedEntries.add(entry);
                }
                used++;
                inputPreparationWork++;
            }
            if (entryCursor == screeningOrder.size()) {
                session = RecipePlanner.prepareEntries(preparationSnapshot, orderedEntries);
            }
        }
        return used;
    }

    private void recordPreparedCandidate(RecipeCandidate<ItemResourceKey> original, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition) {
        preparedCandidates.put(
                original.id(),
                // Prepared declarations can introduce matcher aliases absent from the
                // catalog snapshot. SelectedInputs proves their complete physical demand.
                CompiledRecipeSet.compileOutputCandidate(RecipeItemPreparation.inputCandidate(candidate, definition)));
    }

    /**
     * Built-in search checks FE hatch roles and selectors. Payment checks stored FE,
     * so transfers can leave the scheduled retry in place. External strategies may
     * inspect any hatch's current amount.
     */
    public static boolean wakesOnHatchChange(RecipeCatalog catalog, HatchKind kind) {
        return kind.resource() != ResourceType.ENERGY || catalog != null && catalog.hasExternalSearchStrategies();
    }

    public static Optional<RecipeSearch> begin(RecipePlanningHost.Ordinary controller, RecipeCatalog catalog) {
        return begin(controller, catalog, (IndexContinuation) null);
    }

    public static Optional<RecipeSearch> begin(RecipePlanningHost.Ordinary controller, RecipeCatalog catalog, IndexContinuation continuation) {
        if (controller.runningRecipe().isPresent() || controller.recipeStartInProgress()) {
            return Optional.empty();
        }
        return begin(controller, catalog, null, null, null, continuation);
    }

    public static Optional<RecipeSearch> begin(StructureService.StructureSubject owner, RecipeCatalog catalog, Set<String> allowedIds) {
        return begin(owner, catalog, allowedIds, null, null, null);
    }

    public static Optional<RecipeSearch> begin(StructureService.StructureSubject owner, RecipeCatalog catalog, Set<String> allowedIds, IndexContinuation continuation) {
        return begin(owner, catalog, allowedIds, null, null, continuation);
    }

    private static Optional<RecipeSearch> begin(StructureService.StructureSubject owner, RecipeCatalog catalog, Set<String> allowedIds, ThreadSelection selection, LockedRestart restart, IndexContinuation continuation) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(catalog, "catalog");
        if (catalog.recipes().size() == 0) {
            return Optional.empty();
        }
        // capture enforces server affinity before the search reads any inventory or
        // compiles slot
        // limits.
        var captured = RecipeExecutionTicket.captureForSearch(owner, catalog, allowedIds, selection == null ? null : selection.threadId());
        if (captured.isEmpty() || !owner.structureMachineId().equals(catalog.machineId()) || !catalog.isCurrent()) {
            return Optional.empty();
        }
        var ticket = captured.orElseThrow();
        var groups = ticket.discoveryComplete() ? ticket.searchContexts() : List.<RecipeExecutionTicket>of();
        if (restart != null && (groups.size() != 1 || !restart.matches(catalog, ticket, allowedIds))) {
            restart = null;
        }
        var filter = restart == null ? catalog.candidateFilter(allowedIds) : restart.filter;
        if (selection == null) {
            selection = new ThreadSelection(ticket.defaultRecipeThread(), null);
        }
        if (restart != null || continuation == null || !continuation.matches(catalog, ticket, filter, selection.threadId())) {
            continuation = null;
        }
        var search = groups.size() == 1 ? new RecipeSearch(
                ticket,
                catalog,
                filter,
                selection,
                new RecipeSearchResources(catalog, filter, restart),
                null,
                continuation == null ? null : continuation.find(ticket),
                -1) : new RecipeSearch(ticket, catalog, filter, selection, groups, continuation);
        return catalog.isCurrent() ? Optional.of(search) : Optional.empty();
    }

    /**
     * Published machine catalog entry point. Returns no authority while catalogs
     * are unvalidated or stale.
     */
    public static Optional<RecipeSearch> begin(RecipePlanningHost.Ordinary controller) {
        return MachineRecipeService.catalogFor(controller).flatMap(catalog -> begin(controller, catalog));
    }

    public static Optional<RecipeSearch> begin(StructureService.StructureSubject owner, Set<String> allowedIds) {
        return MachineRecipeService.catalogFor(owner).flatMap(catalog -> begin(owner, catalog, allowedIds));
    }

    public static Optional<RecipeSearch> beginFactory(RecipePlanningHost.Factory factory, String threadId, RecipeCatalog catalog, Set<String> allowedIds) {
        return beginFactory(factory, threadId, catalog, allowedIds, null);
    }

    public static Optional<RecipeSearch> beginFactory(RecipePlanningHost.Factory factory, String threadId, RecipeCatalog catalog, Set<String> allowedIds, LockedRestart restart) {
        return beginFactory(factory, threadId, catalog, allowedIds, restart, null);
    }

    public static Optional<RecipeSearch> beginFactory(RecipePlanningHost.Factory factory, String threadId, RecipeCatalog catalog, Set<String> allowedIds, LockedRestart restart, IndexContinuation continuation) {
        return beginFactory(factory, threadId, catalog, allowedIds, restart, continuation, null);
    }

    public static Optional<RecipeSearch> beginFactory(RecipePlanningHost.Factory factory, String threadId, RecipeCatalog catalog, Set<String> allowedIds, LockedRestart restart, IndexContinuation continuation, RecipeCatalogRequest request) {
        Objects.requireNonNull(threadId, "threadId");
        var thread = factory.upgradeStartState(threadId);
        if (thread == null) {
            return Optional.empty();
        }
        var coreAllowed = FactoryThreadPreset.allowedRecipes(factory.structureMachineId(), threadId, thread.lockedRecipe());
        if (coreAllowed != null) {
            if (allowedIds == null) {
                allowedIds = coreAllowed;
            } else {
                var intersection = new HashSet<>(allowedIds);
                intersection.retainAll(coreAllowed);
                allowedIds = Set.copyOf(intersection);
            }
        }
        var finalAllowed = allowedIds;
        var locked = restart != null && threadId.equals(restart.threadId) && thread.lockedRecipe() != null && thread.lockedRecipe().toString().equals(restart.recipeId) ? restart : null;
        return MachineRecipeService.catalogForFactory(factory, threadId, catalog, request)
                .flatMap(effective -> begin(factory, effective, finalAllowed, new ThreadSelection(threadId, factory), locked, continuation));
    }

    public LockedRestart lockedRestart(String recipeId) {
        if (!catalog.supportsLockedRestart() || groups != null || selected == null || !selected.recipe().id().equals(recipeId) || filter.allowedIds == null || filter.allowedIds.size() != 1 || !filter.allowedIds.contains(recipeId)) {
            return null;
        }
        return resources.restart == null ? new LockedRestart(this, recipeId) : resources.restart;
    }

    public static Optional<RecipeSearch> beginFactory(RecipePlanningHost.Factory factory, String threadId) {
        return MachineRecipeService.catalogFor(factory).flatMap(catalog -> {
            var thread = factory.upgradeStartState(threadId);
            if (thread == null) {
                return Optional.empty();
            }
            var allowed = thread.lockedRecipe() == null ? null : Set.of(thread.lockedRecipe().toString());

            return beginFactory(factory, threadId, catalog, allowed);
        });
    }

    public record Result(RecipePlanner.Status status, Optional<RecipeStartPlan> plan, int workUsed) {}

    public static long tickDeadline(long startedNanos) {
        return startedNanos + 2_000_000L;
    }

    public Result advance(int budget) {
        return advance(budget, Long.MAX_VALUE);
    }

    public Result advance(int budget, long deadline) {
        ticket.requireServerThread();
        if (closed) {
            throw new IllegalStateException("Recipe search session is closed");
        }
        if (budget < 0) {
            throw new IllegalArgumentException("Negative planning budget");
        }
        if (retryRecipeId != null) {
            return bindChoice(advanceResourceRetry(budget, deadline), budget, deadline);
        }
        if (allocationFailure != null) {
            if (!dependenciesCurrent()) {
                throw invalidation();
            }
            var checked = allocationFailure.advance(budget, deadline);
            addResourceWork(checked.workUsed());
            if (checked.invalidation().isPresent()) {
                throw new RecipeSearchInvalidation(
                        RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                        RecipeSearchInvalidation.Cause.RESOURCE_PROOF,
                        ticket,
                        checked.invalidation().orElseThrow());
            }
            if (checked.complete()) {
                throw allocationFailure.failure();
            }
            return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), checked.workUsed());
        }
        try {
            var result = advanceCurrent(budget, deadline);
            // A finite snapshot pass may finish while resources move. Its obsolete
            // negative proof cannot be cached, but enumeration has not lost context.
            if (ownsPendingInputs && result.status() == RecipePlanner.Status.NO_MATCH) {
                boolean current = catalog.hasExternalSearchStrategies() ? ticket.dependenciesCurrent() : ticket
                        .builtinSearchMissCurrent();
                resourcesChangedAtCompletion = !current;
                if (resourcesChangedAtCompletion) {
                    inputMiss = null;
                }
            }
            return bindChoice(result, budget, deadline);
        } catch (RecipeSearchInvalidation | UpgradeRecipeCheckHandlers.StaleException stale) {
            if (activeCandidateRecipeId != null && beginCandidateResourceRetry(activeCandidateRecipeId)) {
                // The failed slice's precise work is unavailable after the exception;
                // conservatively account for this whole visit before the fresh pass.
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), budget);
            }
            throw stale;
        } catch (RecipeItemPayments.InconclusiveAllocationException failure) {
            retainAllocationFailure(failure);
            throw failure;
        }
    }

    /** Only the outer search knows which other groups could beat a local result. */
    private Result bindChoice(Result result, int budget, long deadline) {
        if (!ownsPendingInputs || result.status() != RecipePlanner.Status.SELECTED || choiceBound == selected) {
            return result;
        }
        if (resources.startupItems == null && !ticket.hasPatternGateways() && resourceFailures.isEmpty() && !hasGroupResourceEvidence) {
            return result;
        }
        int rank = catalog.recipes().rankOf(selected.recipe().id());
        if (pendingChoice == null) {
            pendingChoice = new RecipeSelectionProof(
                    catalog,
                    resources.startupItems,
                    ticket,
                    selected.selectionParallelLimit(selection.threadId()));
            choiceCursor = 0;
        }
        boolean parallel = pendingChoice.parallel();
        int used = result.workUsed();
        int count = groups == null ? 1 : groupSearches.size();
        while (choiceCursor < count && used < budget && (used == 0 || !deadlineReached(deadline))) {
            int index = choiceCursor;
            int limit = index < groupBestIndex ? rank + 1 : rank;
            var group = groups == null ? null : completedGroups.get(index);
            // Each failed resource can have many ports. Bind one check per
            // unit, even when a legacy global strategy disabled the item index.
            boolean boundCheck = pendingChoice.includeNextFailure(group == null ? resourceFailures : group.resourceFailures(), limit);
            addResourceWork(1);
            used++;
            if (boundCheck) {
                continue;
            }
            choiceCursor++;
            if (group == null) {
                if (parallel || rank > filter.firstRank) {
                    pendingChoice.include(ticket, quantities, indexedItemCandidates, admittedRanks, parallel, rank);
                }
            } else {
                group.include(pendingChoice, limit, parallel && index == groupBestIndex, filter.firstRank);
            }
        }
        if (choiceCursor < count) {
            return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
        }
        var inputs = pendingChoice.prepareParallelInputs(selected, pendingBudget(budget, used, deadline));
        used += inputs.workUsed();
        addResourceWork(inputs.workUsed());
        if (!inputs.complete()) {
            return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
        }
        selected.bindSelection(pendingChoice);
        pendingChoice = null;
        choiceBound = selected;
        return new Result(result.status(), result.plan(), used);
    }

    /** Retry only this unpaid candidate, retaining the enclosing catalog cursor. */
    public boolean retrySelectedResources() {
        return selected != null && retrySelectedResources(selected);
    }

    /** Retry only this unpaid candidate, retaining the enclosing catalog cursor. */
    public boolean retrySelectedResources(RecipeStartPlan plan) {
        ticket.requireServerThread();
        // A resource witness may be stale precisely because the inventory changed.
        // Local rebinding requires both the original payment scope and a current
        // proof that no earlier group or better rank has become eligible.
        if (closed || selected != plan || !searchContextDependenciesCurrent() || !plan.selectionCurrent()) {
            return false;
        }
        pendingChoice = null;
        if (groups != null) {
            if (groupBestIndex < 0 || groupBest != plan) {
                return false;
            }
            var child = groupSearches.get(groupBestIndex);
            if (child == null || !child.retrySelectedResources(plan)) {
                return false;
            }
            groupPlans.set(groupBestIndex, null);
            finishedGroups.clear(groupBestIndex);
            groupCursor = Math.min(groupCursor, groupBestIndex);
            selected = null;
            groupBest = null;
            groupBestIndex = -1;
            bestCursor = 0;
            fluidCursor = 0;
            independentFluids = null;
            bestRank = Integer.MAX_VALUE;
            return true;
        }
        var original = retryOriginal == null ? plan : retryOriginal;
        closeResourceRetry();
        retryOriginal = original;
        retryRecipeId = original.recipe().id();
        retryParentCandidatePending = false;
        selected = null;
        clearFactoryPlan();
        clearResourceInputs();
        clearResourcePlans();
        clearSelectedInputs();
        return true;
    }

    /**
     * Rebuild the current planner candidate after its resource proof goes stale
     * before a start plan is published. The parent planner keeps the selected
     * candidate until the child proves a fresh plan or a current miss.
     */
    private boolean beginCandidateResourceRetry(String recipeId) {
        if (closed || session == null || !searchContextDependenciesCurrent()) {
            return false;
        }
        long seed = selectedInputs != null ? selectedInputs.seed : pendingFactoryPlan != null ? pendingFactoryPlan
                .inputChanceSeed() : retainedInputChanceSeed;
        closeResourceRetry();
        retryOriginal = null;
        retryRecipeId = recipeId;
        retryParentCandidatePending = true;
        retryParentCursorAdvanced = false;
        retainedInputChanceSeed = seed;
        clearFactoryPlan();
        clearResourceInputs();
        clearResourcePlans();
        clearSelectedInputs();
        return true;
    }

    private Result advanceResourceRetry(int budget, long deadline) {
        // The selected plan is deliberately allowed to carry a stale resource
        // witness while this child rebuilds it. Only the immutable search
        // context may abort the continuation.
        if (!searchContextDependenciesCurrent()) {
            throw invalidation();
        }
        if (budget == 0 || deadlineReached(deadline)) {
            return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), 0);
        }
        int used = 0;
        if (resourceRetry == null) {
            // Retry against the same input group and pattern source. A fresh plan
            // must stay owned by the planner cursor that is resumed below.
            resourceRetry = beginResourceRetry();
            used++;
            completedRetryWork++;
            if (resourceRetry == null) {
                if (!rejectUnavailableRetry()) {
                    throw invalidation();
                }
                retryRecipeId = null;
                retryParentCursorAdvanced = false;
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
            resourceRetry.retainedInputChanceSeed = retryOriginal == null ? retainedInputChanceSeed : retryOriginal
                    .inputChanceSeed();
        }
        Result result;
        try {
            result = resourceRetry.advance(budget - used, deadline);
        } catch (RecipeSearchInvalidation | UpgradeRecipeCheckHandlers.StaleException stale) {
            if (!resourceRetry.ticket.searchContextCurrent() || !catalog.isCurrent() || !RecipeItemCallbackService.isCurrent(itemCallbackEpoch) || resourceRetry.inputPreparationEpoch >= 0 && !RecipeItemCallbackService.isCurrent(resourceRetry.inputPreparationEpoch)) {
                throw stale;
            }
            // A resource participant lost its witness, not the parent catalog cursor.
            // Conservatively charge the remaining visit before capturing a new image.
            closeResourceRetry();
            selected = null;
            return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), budget);
        }
        used += result.workUsed();
        if (result.status() == RecipePlanner.Status.SELECTED) {
            var changedKeys = changedItemKeysDuringRetry(false);
            if (changedKeys != null) {
                continueForChangedItemKeys(changedKeys);
                if (retryOriginal != null) {
                    retryOriginal.close();
                    retryOriginal = null;
                }
                closeResourceRetry();
                retryRecipeId = null;
                retryParentCandidatePending = false;
                retryParentCursorAdvanced = false;
                selected = null;
                return new Result(
                        groupSlotIndex >= 0 ? RecipePlanner.Status.BUDGET_EXHAUSTED : RecipePlanner.Status.NO_MATCH,
                        Optional.empty(),
                        used);
            }
            if (retryParentCandidatePending) {
                // The child now owns the candidate's fresh resource proof. Advance the
                // parent cursor exactly once so a later child rejection cannot revisit
                // this stale snapshot.
                session.rejectSelected();
                retryParentCandidatePending = false;
                retryParentCursorAdvanced = true;
            }
            selected = result.plan().orElseThrow();
            return new Result(result.status(), result.plan(), used);
        }
        if (result.status() == RecipePlanner.Status.NO_MATCH) {
            var changedKeys = changedItemKeysDuringRetry(true);
            if (changedKeys != null) {
                continueForChangedItemKeys(changedKeys);
                retainResourceFailures(resourceRetry);
                if (retryOriginal != null) {
                    retryOriginal.close();
                    retryOriginal = null;
                }
                closeResourceRetry();
                retryRecipeId = null;
                retryParentCandidatePending = false;
                retryParentCursorAdvanced = false;
                selected = null;
                return new Result(
                        groupSlotIndex >= 0 ? RecipePlanner.Status.BUDGET_EXHAUSTED : RecipePlanner.Status.NO_MATCH,
                        Optional.empty(),
                        used);
            }
            if (retryOriginal == null) {
                if (retryParentCandidatePending) {
                    session.rejectSelected();
                    retryParentCandidatePending = false;
                    retryParentCursorAdvanced = true;
                }
                retryRecipeId = null;
                retainResourceFailures(resourceRetry);
                closeResourceRetry();
                retryParentCursorAdvanced = false;
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
            var original = retryOriginal;
            retryOriginal = null;
            retainResourceFailures(resourceRetry);
            closeResourceRetry();
            retryRecipeId = null;
            selected = original;
            // The old selected plan is expected to have a stale resource witness at
            // this point. The child has just proved that the current resources do
            // not satisfy this recipe, so reject it while retaining the outer
            // catalog/group cursor and checking only immutable search context.
            if (!rejectSelectedAfterResourceRetry(original)) {
                throw invalidation();
            }
        }
        return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
    }

    private GroupIndexContinuation changedItemKeysDuringRetry(boolean rejected) {
        if (resourceRetry == null || indexedItemCandidates == null || resourceRetry.preparationSnapshot == null) {
            return null;
        }
        var current = resourceRetry.preparationSnapshot.inputs();
        var previous = preparationSnapshot.inputs();
        // A single-ID retry is never a complete seed. When its candidate failed,
        // new supply may also have restored a lower fallback skipped by the parent.
        // A pure loss cannot restore any of the static exclusions.
        boolean changed = quantities == null ? !current.keySet().equals(previous.keySet()) : rejected && current.entrySet().stream().anyMatch(entry -> entry.getValue() > previous.getOrDefault(entry.getKey(), 0L));
        return changed ? new GroupIndexContinuation(resourceRetry.ticket, indexGroupState()) : null;
    }

    private void continueForChangedItemKeys(GroupIndexContinuation changedKeys) {
        if (groupSlotIndex >= 0) {
            pendingGroupIndexContinuation = changedKeys;
        } else {
            retryContinuationGroup = changedKeys.state();
            resourcesChangedAtCompletion = true;
        }
    }

    private RecipeExecutionTicket captureRetryContext() {
        return ticket.retryContext().orElse(null);
    }

    private RecipeSearch beginResourceRetry() {
        var retryTicket = captureRetryContext();
        if (retryTicket == null) {
            return null;
        }
        var retryFilter = catalog.candidateFilter(Set.of(retryRecipeId));
        return new RecipeSearch(
                retryTicket,
                catalog,
                retryFilter,
                selection,
                new RecipeSearchResources(catalog, retryFilter, null),
                pendingInputs,
                indexGroupState(),
                groupSlotIndex);
    }

    private void retainResourceFailures(RecipeSearch child) {
        if (child != null && !child.resourceFailures.isEmpty()) {
            resourceFailures.addAll(child.resourceFailures);
        }
    }

    private void recordResourceFailure(RecipeSearchResource.FailureProof proof, String recipeId) {
        if (proof != null) {
            resourceFailures.add(new ResourceFailure(proof, catalog.recipes().rankOf(recipeId)));
        }
    }

    private boolean rejectUnavailableRetry() {
        if (retryOriginal != null) {
            var original = retryOriginal;
            retryOriginal = null;
            selected = original;
            return rejectSelectedAfterResourceRetry(original);
        }
        if (retryParentCandidatePending && session != null) {
            session.rejectSelected();
            retryParentCandidatePending = false;
            retryParentCursorAdvanced = true;
            return true;
        }
        return false;
    }

    private GroupIndexContinuation takeGroupIndexContinuation() {
        var pending = pendingGroupIndexContinuation;
        pendingGroupIndexContinuation = null;
        return pending;
    }

    private void closeResourceRetry() {
        if (resourceRetry != null) {
            completedRetryWork += resourceRetry.totalWork();
            resourceRetry.close();
            resourceRetry = null;
        }
    }

    public boolean resourcesChangedAtCompletion() {
        return resourcesChangedAtCompletion;
    }

    /**
     * Called after successful commit. The selected share is now occupied in every
     * selector view.
     */
    public IndexContinuation afterStart() {
        if (groups != null && groupBestIndex >= 0) {
            retained.release(groupSearches.get(groupBestIndex).ticket.patternSource());
        }
        return indexContinuation();
    }

    /**
     * Keep only completed counts when a competing source invalidates an unfinished
     * visit.
     */
    public IndexContinuation interruptedIndex() {
        ticket.requireServerThread();
        if (closed || groups == null || !ticket.hasPatternGateways() || !searchContextDependenciesCurrent()) {
            return null;
        }
        if (continuation != null && groupCursor < groups.size()) {
            for (var previous : continuation.groups.values()) {
                if (!retained.states.containsKey(previous.key())) {
                    retained.add(previous);
                }
            }
        }
        return retained.states.isEmpty() ? continuation : indexContinuation();
    }

    public IndexContinuation indexContinuation() {
        ticket.requireServerThread();
        if (closed || preparationHandlerEpoch != RecipePreparationHandlers.epoch() || !RecipeItemCallbackService.isCurrent(itemCallbackEpoch) || resources.restart != null || !resourcesChangedAtCompletion && resources.startupItems == null) {
            return null;
        }
        if (groups == null) {
            retention = retained.add(indexGroupState());
        }
        return retained.states.isEmpty() ? null : new IndexContinuation(this);
    }

    private IndexGroupState indexGroupState() {
        if (retryContinuationGroup != null) {
            return retryContinuationGroup;
        }
        return indexedItemCandidates == null || preparationSnapshot == null ? null : new IndexGroupState(
                GroupKey.of(ticket),
                ticket.patternSequence(),
                indexedItemCandidates,
                preparationSnapshot.inputs(),
                groupItems.inputImage(),
                quantities);
    }

    /** Retain a terminal proof; a later visit only rechecks its inputs. */
    public boolean retainAllocationFailure(RecipeItemPayments.InconclusiveAllocationException failure) {
        ticket.requireServerThread();
        if (resourceRetry != null) {
            return resourceRetry.retainAllocationFailure(failure);
        }
        if (allocationFailure != null) {
            return allocationFailure.failure() == failure;
        }
        String recipeId = failure.recipeId().orElseGet(this::allocationRecipeId);
        var original = recipeId == null ? null : catalog.definition(recipeId);
        // Input modifiers can read tick-dependent context. Their next proposal is
        // not proved identical merely because the physical supplies are unchanged.
        if (!failure.belongsTo(ticket) || !failure.retainable() || original == null || hasDynamicInputModifiers(original) || !original.ingredientArrays().inputs().isEmpty()) {
            return false;
        }
        allocationFailure = failure.beginRecheck();
        allocationFailurePreparationEpoch = RecipePreparationHandlers.epoch();
        clearSelectedInputs();
        clearFactoryPlan();
        if (ingredientPreparation != null) {
            ingredientPreparation.close();
        }
        return true;
    }

    public boolean allocationInconclusive() {
        return allocationFailure != null || resourceRetry != null && resourceRetry.allocationInconclusive();
    }

    private static boolean hasDynamicInputModifiers(MachineRecipe definition) {
        return definition.scriptOptions().itemCallbacks().stream()
                .anyMatch(binding -> binding.io() == RecipeModifier.Io.INPUT && !binding.modifiers().isEmpty());
    }

    private String allocationRecipeId() {
        if (groupSearch != null) {
            return groupSearch.allocationRecipeId();
        }
        if (selected != null) {
            return selected.recipe().id();
        }
        if (inputPreparationCursor < inputPreparationCandidates.size()) {
            return inputPreparationCandidates.get(inputPreparationCursor).id();
        }
        return null;
    }

    private Result advanceCurrent(int budget, long deadline) {
        int used = 0;
        while (true) {
            int slice = deadline == Long.MAX_VALUE ? budget - used : Math.min(32, budget - used);
            var result = advanceSearch(slice);
            used += result.workUsed();
            if (result.status() == RecipePlanner.Status.NO_MATCH) {
                break;
            }
            if (result.status() == RecipePlanner.Status.SELECTED || used >= budget || result.workUsed() == 0 || deadlineReached(deadline)) {
                return new Result(result.status(), result.plan(), used);
            }
        }
        // Only the parent can exhaust all immediately payable candidates across
        // groups and local retries before using their shared replenishment queue.
        if (!ownsPendingInputs) {
            return new Result(RecipePlanner.Status.NO_MATCH, Optional.empty(), used);
        }
        while (pendingCheck != null || !pendingInputs.queue.isEmpty()) {
            if (used >= budget || used > 0 && deadlineReached(deadline)) {
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
            if (pendingCheck == null) {
                used++;
                addResourceWork(1);
                pendingCheck = preparePendingInputs(pendingInputs.queue.remove());
                if (pendingCheck == null) {
                    continue;
                }
            }
            int patternWork = pendingCheck.pattern().advance(pendingBudget(budget, used, deadline));
            used += patternWork;
            addResourceWork(patternWork);
            if (pendingCheck.pattern().status() == PatternCompatibilityProof.Status.PENDING) {
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
            if (pendingCheck.pattern().status() != PatternCompatibilityProof.Status.MATCH) {
                clearPendingCheck();
                clearPendingVerification();
                continue;
            }
            var inputs = pendingCheck.inputs().advance(pendingBudget(budget, used, deadline));
            used += inputs.workUsed();
            addResourceWork(inputs.workUsed());
            if (inputs.status() == RecipeResourcePlanning.Status.PENDING) {
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
            if (pendingCheck.inputs().waiting()) {
                var outputs = pendingCheck.outputs().advance(pendingBudget(budget, used, deadline));
                used += outputs.workUsed();
                addResourceWork(outputs.workUsed());
                if (outputs.status() == RecipeResourcePlanning.Status.PENDING) {
                    return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
                }
                if (outputs.status() == RecipeResourcePlanning.Status.READY) {
                    if (pendingBudget(budget, used, deadline) == 0) {
                        return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
                    }
                    if (pendingVerification == null || !pendingProof.current()) {
                        clearPendingVerification();
                        var proof = new RecipeSearchResource.ReplenishmentProof();
                        var steps = new ArrayList<Supplier<RecipeResourcePlanning>>();
                        pendingCheck.inputs().addRechecks(steps, proof);
                        for (var output : pendingCheck.liveOutputs()) {
                            if (output instanceof RecipeSearchResource.Recheckable recheckable) {
                                steps.add(() -> recheckable.recheck(proof));
                            }
                        }
                        pendingProof = proof;
                        pendingVerification = new ResourcePlanningSequence(steps);
                    }
                    var verification = pendingVerification.advance(pendingBudget(budget, used, deadline));
                    used += verification.workUsed();
                    addResourceWork(verification.workUsed());
                    if (verification.status() == RecipeResourcePlanning.Status.PENDING || verification.status() == RecipeResourcePlanning.Status.READY && used == budget) {
                        return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
                    }
                    var current = verification.status() == RecipeResourcePlanning.Status.READY ? pendingCheck.ticket()
                            .refreshForResourcePreparation().orElse(null) : null;
                    if (current != null && catalog.isCurrent() && RecipeItemCallbackService.isCurrent(itemCallbackEpoch) && checkPendingItems(current, pendingCheck.pending()) && pendingCheck.inputs().current() && pendingCheck.liveOutputs().stream().allMatch(
                            output -> output instanceof RecipeSearchResource.Recheckable || output.searchCurrent(current))) {
                        var requestKey = pendingCheck.inputs().nextRequestKey();
                        var published = pendingProof.publishOne(
                                requestKey,
                                budget - used,
                                budget,
                                pendingCheck.inputs().nextRequestCost(requestKey),
                                () -> !deadlineReached(deadline),
                                stillCurrent -> pendingCheck.inputs().advanceRequests(1, stillCurrent));
                        used += published.workUsed();
                        addResourceWork(published.workUsed());
                        if (published.status() == RecipeResourcePlanning.Status.PENDING) {
                            if (published.workUsed() > 0 && used < budget && !deadlineReached(deadline)) {
                                continue;
                            }
                            return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
                        }
                    } else if (used < budget) {
                        used++;
                        addResourceWork(1);
                    }
                    if (pendingCheck.inputs().requested()) {
                        pendingInputs.queue.clear();
                    }
                }
            }
            clearPendingCheck();
            clearPendingVerification();
        }
        return advanceDiagnostics(used, budget, deadline);
    }

    private static int pendingBudget(int budget, int used, long deadline) {
        if (deadline == Long.MAX_VALUE) {
            return budget - used;
        }
        return used > 0 && deadlineReached(deadline) ? 0 : Math.min(32, budget - used);
    }

    private void clearResourceInputs() {
        var previous = resourceInputs;
        resourceInputs = null;
        if (previous != null) {
            previous.close();
        }
    }

    private void clearResourcePlans() {
        var previous = resourcePlans;
        resourcePlans = null;
        if (previous != null) {
            previous.close();
        }
    }

    private void clearPendingCheck() {
        var previous = pendingCheck;
        pendingCheck = null;
        if (previous != null) {
            previous.pattern().close();
            previous.inputs().close();
            previous.outputs().close();
        }
    }

    private void clearPendingVerification() {
        if (pendingProof != null) {
            pendingProof.invalidate();
            pendingProof = null;
        }
        if (pendingVerification != null) {
            pendingVerification.close();
            pendingVerification = null;
        }
    }

    private void clearSelectedInputs() {
        if (selectedInputs != null) {
            selectedInputs.reservations.close();
            selectedInputs = null;
        }
    }

    private void clearFactoryPlan() {
        if (pendingFactoryPlan != null) {
            pendingFactoryPlan.close();
            pendingFactoryPlan = null;
        }
    }

    /**
     * Release search-owned observations; this never cancels an issued hatch
     * request.
     */
    @Override
    public void close() {
        closeResourceRetry();
        if (retryOriginal != null) {
            retryOriginal.close();
            retryOriginal = null;
        }
        retryRecipeId = null;
        retryParentCandidatePending = false;
        retryParentCursorAdvanced = false;
        activeCandidateRecipeId = null;
        pendingGroupIndexContinuation = null;
        retryContinuationGroup = null;
        if (closed) {
            return;
        }
        closed = true;
        clearResourceInputs();
        clearResourcePlans();
        clearPendingVerification();
        clearSelectedInputs();
        if (ingredientPreparation != null) {
            ingredientPreparation.close();
        }
        if (selected != null && groups == null) {
            selected.close();
        }
        if (pendingFactoryPlan != null) {
            pendingFactoryPlan.close();
        }
        if (groupBest != null && groups == null) {
            groupBest.close();
        }
        if (screeningPatternProof != null) {
            screeningPatternProof.close();
            screeningPatternProof = null;
        }
        if (preparedPatternProof != null) {
            preparedPatternProof.close();
            preparedPatternProof = null;
        }
        clearPendingCheck();
        for (var child : groupSearches) {
            if (child != null) {
                child.close();
            }
        }
        groupSearch = null;
        continuation = null;
        pendingChoice = null;
        if (ownsPendingInputs) {
            pendingInputs.queue.clear();
            pendingInputs.seen.clear();
        }
        resources.release(ticket);
    }

    private static boolean deadlineReached(long deadline) {
        return deadline != Long.MAX_VALUE && System.nanoTime() - deadline >= 0;
    }

    private void addResourceWork(int work) {
        if (groups == null) {
            resourceWork += work;
        } else {
            completedGroupWork += work;
        }
    }

    private PendingCheck preparePendingInputs(PendingInputs pending) {
        var current = catalog.ticketForRecipe(pending.ticket(), pending.candidate(), pending.definition())
                .refreshForResourcePreparation().orElse(null);
        var definition = pending.definition();
        var candidate = pending.candidate();
        if (current == null || RecipeResourceRequirements.missing(current, definition).isPresent()) {
            return null;
        }
        var captured = catalog.captureForRecipe(candidate.id(), current, new RecipeSearchResources(catalog));
        var liveOutputs = new ArrayList<RecipeResourceExecution.Output>();
        var steps = new ArrayList<Supplier<RecipeResourcePlanning>>(captured.size());
        for (var resource : captured) {
            steps.add(() -> {
                var output = resource.outputs(candidate.id(), definition);
                if (output instanceof RecipeResourceExecution.Output live) {
                    liveOutputs.add(live);
                }
                return output;
            });
        }
        return new PendingCheck(
                pending,
                current,
                PatternProductionService.prepareMatch(current, definition, selection.threadId()),
                new RecipeInputPlanning(candidate.id(), definition, captured),
                new ResourcePlanningSequence(steps),
                liveOutputs);
    }

    private boolean checkPendingItems(RecipeExecutionTicket current, PendingInputs pending) {
        var definition = pending.definition();
        if (definition.scriptOptions().itemCallbacks().stream().noneMatch(callback -> callback.checker().isPresent())) {
            return true;
        }
        var recipeId = catalog.searchEntry(pending.candidate().id()).id();
        if (!current.threadAllows(selection.threadId(), recipeId, definition.executionOptions(), true)) {
            return false;
        }
        var thread = current.callbackThread(selection.threadId());
        var slices = RecipeIngredientArrayResolution.checkerSlices(definition, current, 1, pending.allocation());
        if (slices.isEmpty()) {
            return false;
        }
        var check = RecipeItemCallbackService.checkInputs(
                definition.scriptOptions(),
                RecipeItemPreparation.context(current, recipeId, thread, 1),
                slices.orElseThrow(),
                current.level().registryAccess(),
                itemCallbackEpoch);
        return check == RecipeItemCallbackService.InputCheck.ALLOWED && current.dependenciesCurrent();
    }

    private Result advanceSearch(int budget) {
        ticket.requireServerThread();
        activeCandidateRecipeId = null;
        if (budget < 0) {
            throw new IllegalArgumentException("Negative planning budget");
        }
        if (factoryScope != null && !factoryScope.current()) {
            throw new RecipeSearchInvalidation(
                    RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                    RecipeSearchInvalidation.Cause.FACTORY_SCOPE,
                    ticket);
        }
        if (preparationHandlerEpoch != RecipePreparationHandlers.epoch()) {
            throw new RecipeSearchInvalidation(
                    RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                    RecipeSearchInvalidation.Cause.PREPARATION_EPOCH,
                    ticket);
        }
        if (inputPreparationEpoch >= 0 && !RecipeItemCallbackService.isCurrent(inputPreparationEpoch)) {
            throw new RecipeSearchInvalidation(
                    RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                    RecipeSearchInvalidation.Cause.INPUT_CALLBACK_EPOCH,
                    ticket);
        }
        if (!RecipeItemCallbackService.isCurrent(itemCallbackEpoch)) {
            throw new RecipeSearchInvalidation(
                    RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                    RecipeSearchInvalidation.Cause.CALLBACK_EPOCH,
                    ticket);
        }
        if (groups != null) {
            return advanceGroups(budget, Long.MAX_VALUE);
        }
        if (selected != null) {
            return new Result(RecipePlanner.Status.SELECTED, Optional.of(selected), 0);
        }
        int used = 0;
        if (!bootstrapComplete) {
            used += advanceBootstrap(budget);
            if (!bootstrapComplete) {
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
        }
        if (excludedByItems) {
            return new Result(RecipePlanner.Status.NO_MATCH, Optional.empty(), used);
        }
        if (screeningCandidates != null) {
            used += advanceCandidateScreening(budget - used);
            if (screeningCandidates != null) {
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
        }
        while (true) {
            if (session == null) {
                used += advanceInputPreparations(budget - used);
                if (session == null) {
                    return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
                }
            }
            var result = session.advance(budget - used);
            used += result.workUsed();
            if (result.status() != RecipePlanner.Status.SELECTED) {
                activeCandidateRecipeId = null;
                if (result.status() == RecipePlanner.Status.NO_MATCH && deferredCandidates != null && deferredCursor < deferredCandidates.size()) {
                    prepareNextRank();
                    continue;
                }
                return new Result(result.status(), Optional.empty(), used);
            }
            var generic = result.plan().orElseThrow();
            activeCandidateRecipeId = generic.candidate().id();
            var prepared = preparedDefinitions.get(generic.candidate().id());
            var definition = prepared == null ? catalog.definition(generic.candidate().id()) : prepared.definition();
            if (resourceInputs == null) {
                resourceInputs = new RecipeInputPlanning(
                        generic.candidate().id(),
                        definition,
                        resourceSearches.forRecipe(generic.candidate().id()));
            }
            var checkedInputs = resourceInputs.advance(budget - used);
            used += checkedInputs.workUsed();
            resourceWork += checkedInputs.workUsed();
            if (checkedInputs.status() == RecipeResourcePlanning.Status.PENDING) {
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
            if (checkedInputs.status() == RecipeResourcePlanning.Status.REJECTED) {
                recordResourceFailure(resourceInputs.failureProof(), generic.candidate().id());
                clearResourceInputs();
                clearSelectedInputs();
                session.rejectSelected();
                continue;
            }
            if (resourcePlans == null) {
                var candidateResources = resourceSearches.forRecipe(generic.candidate().id());
                var steps = new ArrayList<Supplier<RecipeResourcePlanning>>(candidateResources.size());
                for (var resource : candidateResources) {
                    steps.add(() -> resource.outputs(generic.candidate().id(), definition));
                }
                resourcePlans = new ResourcePlanningSequence(steps);
            }
            var planned = resourcePlans.advance(budget - used);
            used += planned.workUsed();
            resourceWork += planned.workUsed();
            if (planned.status() == RecipeResourcePlanning.Status.PENDING) {
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
            if (planned.status() == RecipeResourcePlanning.Status.REJECTED) {
                recordResourceFailure(resourcePlans.failureProof(), generic.candidate().id());
                clearResourceInputs();
                clearResourcePlans();
                clearSelectedInputs();
                session.rejectSelected();
                continue;
            }
            if (pendingFactoryPlan == null) {
                var candidate = prepared == null ? catalog.recipes().candidate(generic.candidate().id())
                        .orElseThrow() : prepared.effective();
                if (used >= budget) {
                    return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
                }
                if (selectedInputs == null) {
                    selectedInputs = new SelectedInputs(
                            catalog.ticketForRecipe(ticket, candidate, definition),
                            candidate,
                            definition,
                            groupItems.matchingSlots,
                            retainedInputChanceSeed);
                    used++;
                    inputPreparationWork++;
                }
                int work = selectedInputs.advance(budget - used);
                used += work;
                inputPreparationWork += work;
                if (!selectedInputs.complete() || used == budget) {
                    return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
                }
                used++;
                inputPreparationWork++;
                var payment = selectedInputs;
                clearSelectedInputs();
                if (payment.reservations.allocation().isEmpty()) {
                    clearResourceInputs();
                    clearResourcePlans();
                    session.rejectSelected();
                    continue;
                }
                var placements = generic.insertions().stream()
                        .map(
                                insertion -> RecipeStartPlan.Placement.inSlot(
                                        resources.outputRef(insertion.slot()),
                                        preparationSnapshot.outputs().get(insertion.slot()),
                                        insertion.key(),
                                        Math.toIntExact(insertion.count())))
                        .toList();
                pendingFactoryPlan = RecipeStartPlan
                        .prepared(
                                payment.ticket,
                                catalog,
                                candidate,
                                payment.debits.deductions(),
                                placements,
                                payment.seed,
                                factoryScope)
                        .withInputAllocation(payment.reservations.allocation().orElseThrow())
                        .withOutputPreparationContext(selection.threadId())
                        .withPreparationLimit(preparationLimits.getOrDefault(generic.candidate().id(), Integer.MAX_VALUE));
                if (prepared != null) {
                    pendingFactoryPlan.withPreparedInputs(prepared.definition(), prepared.original(), prepared.epoch());
                }
            }
            if (!pendingFactoryPlan.resourcesCurrent() || hasFallback(activeCandidateRecipeId) && !pendingFactoryPlan.selectedInputsCurrent(definition)) {
                // This snapshot cannot prove that the candidate is absent. In particular,
                // a changed output or replenished input must not become a cached NO_MATCH.
                throw new RecipeSearchInvalidation(
                        RecipeSearchInvalidation.Stage.RESOURCE_BIND,
                        catalog.ticketForRecipe(ticket, pendingFactoryPlan.recipe(), definition));
            }
            if (factoryScope != null) {
                var checked = pendingFactoryPlan.advanceFactoryChecks(selection.factory(), selection.threadId(), budget - used);
                used += checked.workUsed();
                checkWork += checked.workUsed();
                switch (checked.status()) {
                    case PENDING -> {
                        return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
                    }
                    case REJECTED -> {
                        clearResourceInputs();
                        clearFactoryPlan();
                        clearResourcePlans();
                        session.rejectSelected();
                        continue;
                    }
                    case STALE -> throw new RecipeSearchInvalidation(RecipeSearchInvalidation.Stage.START_RESULT, ticket);
                    case ERROR -> throw new UpgradeRecipeCheckHandlers.FailedException();
                    case ALLOWED -> {}
                }
            }
            if (resourceInputs.waiting()) {
                pendingInputs.add(
                        new PendingInputs(
                                generic.candidate(),
                                definition,
                                ticket,
                                RecipeItemPreparation.hasInputChecker(definition) ? pendingFactoryPlan.inputAllocation() : null));
                clearResourceInputs();
                clearFactoryPlan();
                clearResourcePlans();
                session.rejectSelected();
                continue;
            }
            selected = pendingFactoryPlan;
            activeCandidateRecipeId = null;

            return new Result(RecipePlanner.Status.SELECTED, Optional.of(selected), used);
        }
    }

    // A lost input must not hide a lower-ranked candidate. A locked recipe or
    // single-candidate retry retains its finite pass until the start-time bind.
    private boolean hasFallback(String recipeId) {
        int next = catalog.recipes().rankOf(recipeId) + 1;
        return filter.allowedRanks == null ? next < catalog.recipes().size() : filter.allowedRanks.nextSetBit(next) >= 0;
    }

    private static final class SelectedInputs {

        private final RecipeExecutionTicket ticket;
        private final long seed;
        private final RecipeItemPayments.AllocationCursor reservations;
        private final RecipeStartPlan.InputSampling sampling;
        private RecipeItemInputAllocation.DeductionCursor debits;

        private SelectedInputs(RecipeExecutionTicket ticket, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition, RecipeItemInputAllocation.MatchingSlots matchingSlots, long retainedSeed) {
            this.ticket = ticket;
            seed = retainedSeed < 0 ? RecipeStartPlan.newInputChanceSeed() : retainedSeed;
            reservations = RecipeItemPayments.beginSelectedAllocation(ticket, candidate, definition, matchingSlots);
            sampling = RecipeStartPlan.beginInputSampling(candidate, seed, 1);
        }

        private int advance(int budget) {
            int used = reservations.advance(budget);
            if (used == budget || !reservations.complete() || reservations.allocation().isEmpty()) {
                return used;
            }
            used += sampling.advance(budget - used);
            if (used == budget || !sampling.complete()) {
                return used;
            }
            if (debits == null) {
                debits = reservations.allocation().orElseThrow().beginDeductions(sampling.amounts());
                used++;
            }
            return used + debits.advance(budget - used);
        }

        private boolean complete() {
            return reservations.complete() && reservations.allocation().isEmpty() || debits != null && debits.complete();
        }
    }

    /**
     * Internal on-demand diagnostics. No logging, callbacks, world lookup or
     * inventory capture.
     */
    public record GroupDiagnostic(
                                  String thread,
                                  int order,
                                  int inputGroup,
                                  String type,
                                  PatternInputSource.Identity source,
                                  long sequence,
                                  String scope,
                                  boolean quantityIndex,
                                  boolean outputIndex,
                                  String cache,
                                  int candidates,
                                  int prepared,
                                  boolean excludedByItems,
                                  String retention,
                                  String fallback) {}

    public Optional<RecipeExecutionTicket.PatternDiagnostic> patternDiagnostic() {
        return ticket.patternDiagnostic();
    }

    public List<GroupDiagnostic> diagnostics() {
        ticket.requireServerThread();
        if (groups == null) {
            return List.of(diagnostic(0));
        }
        var result = new ArrayList<GroupDiagnostic>();
        for (int order = 0; order < groupSearches.size(); order++) {
            var child = groupSearches.get(order);
            if (child != null) {
                result.add(child.diagnostic(order));
            } else if (completedGroups.get(order) != null) {
                result.add(completedGroups.get(order).diagnostic());
            }
        }
        return List.copyOf(result);
    }

    private GroupDiagnostic diagnostic(int order) {
        var source = ticket.patternSource();
        String type = "ORDINARY";
        if (source != null) {
            type = source.container() == null ? "INDEPENDENT" : source.job() == null ? "UNOWNED" : "CPU";
        }
        String cache = "NEW";
        if (resources.startupItems == null) {
            cache = "DISABLED";
        } else if (continuationGroup != null) {
            cache = groupItems.reusedCounts() ? "COUNTS" : quantities != null && quantities == continuationGroup.quantities() ? "LEDGER" : "DIFF";
        }
        return new GroupDiagnostic(
                selection.threadId(),
                order,
                ticket.inputGroup(),
                type,
                source == null ? null : source.identity(),
                ticket.patternSequence(),
                wakeScope,
                resources.startupItems != null,
                outputQuery != null,
                cache,
                candidateCount,
                preparedCount,
                excludedByItems,
                retention,
                fallbackReason());
    }

    private String fallbackReason() {
        if (resources.restart != null) {
            return "LOCKED_RESTART";
        }
        if (catalog.hasExternalSearchStrategies()) {
            return "EXTERNAL_STRATEGY";
        }
        if (RecipePreparationHandlers.hasPreChecks(catalog.machineId())) {
            return "PRE_CHECK";
        }
        if (filter.allowedIds != null && filter.allowedIds.size() == 1) {
            return "SINGLE_TARGET";
        }
        if (resources.startupItems == null) {
            return catalog.startupFallback();
        }
        return "NONE";
    }

    public long totalWork() {
        long retried = completedRetryWork + (resourceRetry == null ? 0 : resourceRetry.totalWork());
        if (groups != null) {
            long groupWork = 0;
            for (var child : groupSearches) {
                if (child != null) {
                    groupWork += child.totalWork();
                }
            }
            return retried + completedGroupWork + groupWork;
        }
        return retried + finishedPlannerWork + (session == null ? 0 : session
                .totalWork()) + inputPreparationWork + resourceWork + checkWork;
    }

    /**
     * A current checker's rejection advances this snapshot, never a fresh search.
     */
    public boolean rejectSelected(RecipeStartPlan plan) {
        ticket.requireServerThread();
        if (selected != plan || !dependenciesCurrent()) {
            return false;
        }
        return rejectSelectedCurrent(plan);
    }

    private boolean rejectSelectedAfterResourceRetry(RecipeStartPlan plan) {
        ticket.requireServerThread();
        if (selected != plan || !searchContextDependenciesCurrent()) {
            return false;
        }
        if (retryParentCursorAdvanced) {
            selected.close();
            selected = null;
            retryParentCursorAdvanced = false;
            return true;
        }
        return rejectSelectedCurrent(plan);
    }

    private boolean rejectSelectedCurrent(RecipeStartPlan plan) {
        if (resourceRetry != null) {
            if (!resourceRetry.rejectSelected(plan)) {
                return false;
            }
            selected = null;
            return true;
        }
        if (groups == null) {
            session.rejectSelected();
            clearResourceInputs();
            if (pendingFactoryPlan != null) {
                pendingFactoryPlan.close();
            }
            clearFactoryPlan();
            clearResourcePlans();
        } else {
            rejectGroupBest();
            selected = null;
            return true;
        }
        selected.close();
        selected = null;
        return true;
    }

    private void rejectGroupBest() {
        // Each group owns an unpruned ordered planner session. Reject this group's
        // plan in place so lower priority ranks remain available in that session.
        if (groupBestIndex < 0 || groupBestIndex >= groupSearches.size()) {
            throw new IllegalStateException("Selected group has no retained search");
        }
        var child = groupSearches.get(groupBestIndex);
        if (child == null || !child.rejectSelected(groupBest)) {
            throw invalidation();
        }
        groupPlans.set(groupBestIndex, null);
        finishedGroups.clear(groupBestIndex);
        groupCursor = Math.min(groupCursor, groupBestIndex);
        if (groupSearch == child) {
            groupSearch = null;
        }
        groupBestIndex = -1;
        bestCursor = 0;
        fluidCursor = 0;
        independentFluids = null;
        bestRank = Integer.MAX_VALUE;
        pendingChoice = null;
        groupBest = null;
    }

    private int selectGroupBest(int budget) {
        int used = 0;
        while (bestCursor < groupPlans.size() && used < budget) {
            int index = bestCursor++;
            used++;
            var plan = groupPlans.get(index);
            if (plan != null) {
                int rank = catalog.recipes().rankOf(plan.recipe().id());
                if (rank >= 0 && rank < bestRank) {
                    groupBest = plan;
                    groupBestIndex = index;
                    bestRank = rank;
                }
            }
        }
        completedGroupWork += used;
        return used;
    }

    private int firstIndependentFluid() {
        var source = ticket.patternSource();
        if (source == null) {
            return Integer.MAX_VALUE;
        }
        // Record before the group's quantity proof can be evicted. Without
        // a complete item seed another resource may have pruned the query first.
        return catalog.firstFluidInput(quantities == null ? filter.allowedRanks : indexedItemCandidates, source.selector());
    }

    private int collectIndependentFluids(int budget) {
        if (independentFluids == null) {
            independentFluids = new HashSet<>();
        }
        int used = 0;
        while (fluidCursor < completedGroups.size() && used < budget) {
            int index = fluidCursor++;
            used++;
            var group = completedGroups.get(index);
            var source = group.ticket().patternSource();
            if (source == null || independentFluids.contains(source.instance())) {
                continue;
            }
            // A tie matters only for an earlier group or the winner itself. A
            // missing fluid may have rejected the rank before final admission.
            int limit = index <= groupBestIndex ? bestRank + 1 : bestRank;
            if (group.firstIndependentFluid() < limit) {
                independentFluids.add(source.instance());
            }
        }
        completedGroupWork += used;
        return used;
    }

    private Result advanceGroups(int budget, long deadline) {
        // A mirror can unbind or its target can unload between two hatch rows.
        // Check the owner token before touching any old provider cursor.
        requirePatternDiscovery();
        if (selected != null) {
            return new Result(RecipePlanner.Status.SELECTED, Optional.of(selected), 0);
        }
        int used = 0;
        if (groups.isEmpty()) {
            used = ticket.advancePatternDiscovery(budget);
            completedGroupWork += used;
            if (!ticket.discoveryComplete() || used == budget) {
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
            requirePatternDiscovery();
            groups = ticket.searchContexts();
        }
        while (groupCursor < groups.size()) {
            if (finishedGroups.get(groupCursor)) {
                groupCursor = finishedGroups.nextClearBit(groupCursor);
                continue;
            }
            if (used >= budget) {
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
            if (groupSearch == null) {
                if (groupCursor == groupSearches.size()) {
                    groupSearches.add(null);
                    groupPlans.add(null);
                    completedGroups.add(null);
                }
                groupSearch = groupSearches.get(groupCursor);
                if (groupSearch == null) {
                    if (groups instanceof RecipeExecutionTicket.SearchContexts contexts) {
                        int captured = contexts.advanceHatches(groupCursor, budget - used);
                        used += captured;
                        completedGroupWork += captured;
                        if (used == budget) {
                            return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
                        }
                    }
                    // Charge even an empty group, so a long list cannot bypass the tick budget.
                    used++;
                    completedGroupWork++;
                    var context = groups.get(groupCursor);
                    groupSearch = new RecipeSearch(
                            context,
                            catalog,
                            filter,
                            selection,
                            resources,
                            pendingInputs,
                            continuation == null ? null : continuation.find(context),
                            groupCursor);
                    groupSearches.set(groupCursor, groupSearch);
                }
                groupSearch.retainedInputChanceSeed = retainedInputChanceSeed;
            }
            var result = groupSearch.advance(budget - used, deadline);
            used += result.workUsed();
            if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                var continuation = groupSearch.takeGroupIndexContinuation();
                if (continuation != null) {
                    completedGroupWork += groupSearch.totalWork();
                    groupSearch.close();
                    groupSearch = new RecipeSearch(
                            continuation.ticket(),
                            catalog,
                            filter,
                            selection,
                            resources,
                            pendingInputs,
                            continuation.state(),
                            groupCursor);
                    groupSearch.retainedInputChanceSeed = retainedInputChanceSeed;
                    groupSearches.set(groupCursor, groupSearch);
                    completedGroupWork++;
                }
                return new Result(result.status(), Optional.empty(), used);
            }
            if (result.plan().isPresent()) {
                groupPlans.set(groupCursor, result.plan().orElseThrow());
            }
            groupSearch.retention = retained.add(groupSearch.indexGroupState());
            // Preserve the last group's missing-role reason when several groups have
            // identical roles.
            roles.remove(groupSearch.screeningRequirements);
            roles.add(groupSearch.screeningRequirements);
            allGroupsMissingInputs &= groupSearch.physicalInputsMissing;
            if (!allDiagnosticRolesPresent) {
                allDiagnosticRolesPresent = catalog.allDiagnosticRolesPresent(groupSearch.screeningRequirements, filter);
            }
            boolean retainedIndex = "RETAINED".equals(groupSearch.retention);
            if (!groupSearch.resourceFailures.isEmpty()) {
                hasGroupResourceEvidence = true;
            }
            completedGroups.set(
                    groupCursor,
                    new CompletedGroup(
                            groupSearch.ticket,
                            retainedIndex ? groupSearch.quantities : null,
                            retainedIndex && groupSearch.quantities != null ? groupSearch.indexedItemCandidates : null,
                            groupSearch.firstIndependentFluid(),
                            retainedIndex ? groupSearch.admittedRanks : new BitSet(),
                            List.copyOf(groupSearch.resourceFailures),
                            groupSearch.diagnostic(groupCursor)));
            if (result.plan().isEmpty()) {
                completedGroupWork += groupSearch.totalWork();
                groupSearch.close();
                groupSearches.set(groupCursor, null);
            }
            finishedGroups.set(groupCursor);
            groupSearch = null;
            groupCursor++;
        }
        used += selectGroupBest(budget - used);
        if (bestCursor < groupPlans.size()) {
            return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
        }
        if (ticket.hasPatternGateways()) {
            boolean strict = groupBest == null || catalog.hasExternalSearchStrategies();
            if (!strict) {
                used += collectIndependentFluids(budget - used);
                if (fluidCursor < completedGroups.size()) {
                    return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
                }
            }
            int checked = ticket.advancePatternVerification(
                    budget - used,
                    groupBest,
                    strict ? null : independentFluids,
                    selection.threadId(),
                    !strict);
            used += checked;
            completedGroupWork += checked;
            requirePatternDiscovery();
            if (!ticket.patternVerificationComplete()) {
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
        }
        selected = groupBest;
        return new Result(
                selected == null ? RecipePlanner.Status.NO_MATCH : RecipePlanner.Status.SELECTED,
                Optional.ofNullable(selected),
                used);
    }

    private void requirePatternDiscovery() {
        if (!ticket.patternDiscoveryValid()) {
            throw new RecipeSearchInvalidation(
                    RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                    RecipeSearchInvalidation.Cause.RESOURCE_PROOF,
                    ticket,
                    new RecipeExecutionTicket.Invalidation(
                            RecipeExecutionTicket.Fence.PATTERN_SOURCE,
                            "",
                            ticket.patternSequence(),
                            -1));
        }
    }

    public boolean dependenciesCurrent() {
        if (closed) {
            return false;
        }
        boolean current;
        if (allocationFailure != null || selected == null) {
            current = ticket.searchContextCurrent();
        } else if (selection.threadId() != null) {
            current = selected.factoryPlanningCurrent();
        } else {
            current = selected.resourcesCurrent();
        }
        return current && catalog.isCurrent() && preparationHandlerEpoch == RecipePreparationHandlers.epoch() && RecipeItemCallbackService.isCurrent(itemCallbackEpoch) && (factoryScope == null || factoryScope.current()) && (inputPreparationEpoch < 0 || RecipeItemCallbackService.isCurrent(inputPreparationEpoch)) && (allocationFailure == null || allocationFailurePreparationEpoch == RecipePreparationHandlers.epoch() && (selected == null || selected.inputPreparationCurrent()));
    }

    /**
     * Search identity fences without comparing live resource contents. This is the
     * fence used when a selected unpaid candidate lost only its allocation witness
     * and must be rebound in place.
     */
    private boolean searchContextDependenciesCurrent() {
        return !closed && ticket.searchContextCurrent() && catalog.isCurrent() && preparationHandlerEpoch == RecipePreparationHandlers.epoch() && RecipeItemCallbackService.isCurrent(itemCallbackEpoch) && (factoryScope == null || factoryScope.current()) && (inputPreparationEpoch < 0 || RecipeItemCallbackService.isCurrent(inputPreparationEpoch));
    }

    /**
     * First lost dependency, for the owning controller's bounded retry diagnostic.
     */
    public RecipeSearchInvalidation invalidation() {
        ticket.requireServerThread();
        if (preparationHandlerEpoch != RecipePreparationHandlers.epoch()) {
            return new RecipeSearchInvalidation(
                    RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                    RecipeSearchInvalidation.Cause.PREPARATION_EPOCH,
                    ticket,
                    null);
        }
        var cause = RecipeSearchInvalidation.Cause.TICKET_SEARCH_CONTEXT;
        if (selected != null && allocationFailure == null) {
            var source = selected.sourceInvalidation();
            if (source.isPresent()) {
                return new RecipeSearchInvalidation(
                        RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                        RecipeSearchInvalidation.Cause.RESOURCE_PROOF,
                        ticket,
                        source.orElseThrow());
            }
            if (!catalog.isCurrent()) {
                cause = RecipeSearchInvalidation.Cause.CATALOG_PUBLICATION;
            } else if (!selected.inputPreparationCurrent()) {
                cause = RecipeSearchInvalidation.Cause.INPUT_CALLBACK_EPOCH;
            } else if (factoryScope != null && !factoryScope.current()) {
                cause = RecipeSearchInvalidation.Cause.FACTORY_SCOPE;
            }
        } else {
            var source = ticket.searchContextInvalidation();
            if (source.isPresent()) {
                return new RecipeSearchInvalidation(
                        RecipeSearchInvalidation.Stage.SEARCH_CONTEXT,
                        RecipeSearchInvalidation.Cause.TICKET_SEARCH_CONTEXT,
                        ticket,
                        source.orElseThrow());
            }
            if (!catalog.isCurrent()) {
                cause = RecipeSearchInvalidation.Cause.CATALOG_PUBLICATION;
            } else if (!RecipeItemCallbackService.isCurrent(itemCallbackEpoch) || inputPreparationEpoch >= 0 && !RecipeItemCallbackService.isCurrent(inputPreparationEpoch) || allocationFailure != null && selected != null && !selected.inputPreparationCurrent()) {
                cause = RecipeSearchInvalidation.Cause.INPUT_CALLBACK_EPOCH;
            } else if (allocationFailure != null && allocationFailurePreparationEpoch != RecipePreparationHandlers.epoch()) {
                cause = RecipeSearchInvalidation.Cause.PRE_CHECK;
            } else if (factoryScope != null && !factoryScope.current()) {
                cause = RecipeSearchInvalidation.Cause.FACTORY_SCOPE;
            }
        }
        return new RecipeSearchInvalidation(RecipeSearchInvalidation.Stage.SEARCH_CONTEXT, cause, ticket, null);
    }

    /** Known absent roles after a complete search, never inventory shortages. */
    public Optional<HatchKind> missingResource() {
        ticket.requireServerThread();
        return Optional.ofNullable(missingResource);
    }

    public RecipeInputMiss missingInputs() {
        return inputMiss;
    }

    public boolean buildingInputMiss() {
        return inputMissCapture != null;
    }

    private Result advanceDiagnostics(int used, int budget, long deadline) {
        if (diagnosticCandidates == null) {
            if (groups == null) {
                roles.add(screeningRequirements);
                allDiagnosticRolesPresent = catalog.allDiagnosticRolesPresent(screeningRequirements, filter);
            }
            diagnosticCandidates = allDiagnosticRolesPresent ? List.of() : catalog.recipes().candidatesFor(filter.allowedIds);
            if (allDiagnosticRolesPresent && (groups == null ? physicalInputsMissing : allGroupsMissingInputs)) {
                inputMissCapture = ticket.beginMissingFactoryInputs(selection.threadId(), catalog);
            }
        }
        if (inputMissCapture != null) {
            int captured = inputMissCapture.advance(budget - used, deadline);
            addResourceWork(captured);
            used += captured;
            inputMiss = inputMissCapture.result();
            if (inputMiss == null) {
                return new Result(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
            }
            inputMissCapture = null;
        }
        int before = used;
        while (!resourcesDiagnosed && diagnosticCursor < diagnosticCandidates.size() && used < budget && (used == 0 || !deadlineReached(deadline))) {
            var candidate = diagnosticCandidates.get(diagnosticCursor);
            var definition = catalog.definition(candidate.id());
            used++;
            if (diagnosticRoles == null) {
                var entry = catalog.searchEntry(candidate.id());
                if (definition == null || !threadAllows(entry, definition, needsInputPreparation(entry))) {
                    diagnosticCursor++;
                    continue;
                }
                diagnosticRoles = roles.iterator();
            }
            var missing = diagnosticRoles.next().missing(definition);
            if (missing.isEmpty()) {
                diagnosticCursor++;
                diagnosticRoles = null;
            } else if (!diagnosticRoles.hasNext()) {
                // Candidate order is priority then ID. One fully equipped group suppresses its
                // diagnosis.
                missingResource = missing.orElseThrow();
                resourcesDiagnosed = true;
            }
        }
        addResourceWork(used - before);
        resourcesDiagnosed |= diagnosticCursor == diagnosticCandidates.size();
        return new Result(
                resourcesDiagnosed ? RecipePlanner.Status.NO_MATCH : RecipePlanner.Status.BUDGET_EXHAUSTED,
                Optional.empty(),
                used);
    }
}
