package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.controller.script.MachineControllerScriptDataService;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.ModifierSequence;
import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.ingredient.ItemSlotRef;
import com.lw.modularmachine.machine.recipe.ingredient.RecipeItemAmounts;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSelectionProof;
import com.lw.modularmachine.machine.recipe.search.ResourceSnapshot;
import com.lw.modularmachine.machine.upgrade.UpgradeBusOwner;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntToLongFunction;

/**
 * Read-only start admission: deductions are not applied and placements do not
 * reserve future output.
 */
public final class RecipeStartPlan {

    private final RecipeExecutionTicket source;
    private final RecipeCatalog catalog;
    private final RecipeCandidate<ItemResourceKey> recipe;
    private final List<Deduction> deductions;
    private final List<Placement> placements;
    private final long inputChanceSeed;
    private UpgradeRecipeCheckHandlers.Scope factoryScope;
    private UpgradeRecipeCheckHandlers.Session factoryChecks;
    private UpgradeStartCosts.Preparation factoryStartup;
    private int startupInstances;
    private ParallelRecipeAdmission parallelAdmission;
    private UpgradeSnapshot parallelUpgrades;
    private int parallelRequest;
    private RecipeStartOutputAdmission startOutputAdmission;
    private RecipeResourceExecutionRegistry.PaidStartPlanning paidStartPlanning;
    private FrozenStarts frozenStarts;
    private StartupFluidAllocation.Planning startupFluidPlanning;
    private MachineRecipe inputPreparedDefinition;
    private RecipeItemInputAllocation inputAllocation;
    private RecipeInputAdmission inputAdmission;
    private int inputRequest;
    // A completed clipped request proves a lower bound, not a global maximum.
    private int inputCapacity = -1;
    private int provenInputLimit;
    private int outputCapacity = -1;
    private RecipeItemOutputLimit outputCapacityPlanning;
    private RecipeCandidate<ItemResourceKey> originalCandidate;
    private long inputPreparedEpoch = -1;
    private BatchInputPreparation batchInputs;
    private String outputPreparationThread;
    private PreparedRecipeOutputs outputPreparation;
    private int parallelBudgetRemaining;
    private int preparationLimit = Integer.MAX_VALUE;
    private RecipePreparationHandlers.Session postChecks;
    private final long preparationEpoch = RecipePreparationHandlers.epoch();
    private RecipeSelectionProof selection;

    RecipeStartPlan(RecipeExecutionTicket source, RecipeCatalog catalog, RecipeCandidate<ItemResourceKey> recipe, List<Deduction> deductions, List<Placement> placements, long inputChanceSeed, UpgradeRecipeCheckHandlers.Scope factoryScope) {
        this.source = source;
        this.catalog = catalog;
        this.recipe = recipe;
        this.deductions = RecipeItemInputAllocation.freezeDeductions(deductions);
        this.placements = List.copyOf(placements);
        if (inputChanceSeed < 0) {
            throw new IllegalArgumentException("Negative input chance seed");
        }
        this.inputChanceSeed = inputChanceSeed;
        this.factoryScope = factoryScope;
    }

    public long inputChanceSeed() {
        return inputChanceSeed;
    }

    private void clearInputAdmission() {
        if (inputAdmission != null) {
            inputAdmission.close();
            inputAdmission = null;
        }
    }

    private void clearBatchInputs() {
        if (batchInputs != null) {
            if (batchInputs.reservation != null) {
                batchInputs.reservation.close();
            }
            batchInputs = null;
        }
    }

    /**
     * Release resumable solver scratch; detached results and paid runs are
     * unchanged.
     */
    public void close() {
        clearInputAdmission();
        outputCapacityPlanning = null;
        clearBatchInputs();
        clearPaidStartPlanning();
        clearFrozenStarts();
        clearOutputPreparation();
        if (parallelAdmission != null) {
            parallelAdmission.close();
            parallelAdmission = null;
        }
        if (startOutputAdmission != null) {
            startOutputAdmission.close();
            startOutputAdmission = null;
        }
    }

    private void clearPaidStartPlanning() {
        if (paidStartPlanning != null) {
            paidStartPlanning.close();
            paidStartPlanning = null;
        }
    }

    private void clearFrozenStarts() {
        clearStartupFluidPlanning();
        if (frozenStarts != null) {
            frozenStarts.close();
            frozenStarts = null;
        }
    }

    private void clearStartupFluidPlanning() {
        if (startupFluidPlanning != null) {
            startupFluidPlanning.close();
            startupFluidPlanning = null;
        }
    }

    private void clearOutputPreparation() {
        if (outputPreparation != null) {
            outputPreparation.close();
            outputPreparation = null;
        }
    }

    public RecipeStartPlan withPreparationLimit(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("Positive recipe preparation limit required");
        }
        preparationLimit = Math.min(preparationLimit, limit);
        return this;
    }

    /**
     * Internal batch ceiling before any captured stock or output capacity limits.
     */
    public int selectionParallelLimit(String factoryThread) {
        source.requireServerThread();
        var definition = inputPreparedDefinition == null ? catalog.definition(recipe.id()) : inputPreparedDefinition;
        if (definition == null) {
            return 1;
        }
        // Raw factory searches can defer the choice of thread to the starter.
        int limit = factoryThread == null && source.owner() instanceof FactoryControllerBlockEntity ? (definition
                .parallelized() ? Integer.MAX_VALUE : 1) : RecipePreparationHandlers
                        .parallelLimit(source, factoryThread, definition);

        return PatternProductionService.parallelLimit(source, definition, Math.min(limit, preparationLimit));
    }

    public RecipeStartPlan withOutputPreparationContext(String thread) {
        // Ordinary callbacks have no factory thread, including searches checked as
        // "main".
        String outputThread = source.owner() instanceof MachineControllerBlockEntity ? null : thread;
        if (!Objects.equals(outputPreparationThread, outputThread)) {
            if (parallelAdmission != null) {
                parallelAdmission.close();
                parallelAdmission = null;
            }
            parallelUpgrades = null;
            clearOutputPreparation();
            clearPaidStartPlanning();
            clearFrozenStarts();
            clearBatchInputs();
        }
        outputPreparationThread = outputThread;
        return this;
    }

    /** Internal read-only admission assembled by the resource search. */
    public static RecipeStartPlan prepared(RecipeExecutionTicket source, RecipeCatalog catalog, RecipeCandidate<ItemResourceKey> recipe, List<Deduction> deductions, List<Placement> placements, long inputChanceSeed, UpgradeRecipeCheckHandlers.Scope factoryScope) {
        return new RecipeStartPlan(source, catalog, recipe, deductions, placements, inputChanceSeed, factoryScope);
    }

    /**
     * Internal search result: transformed inputs are planned once against one
     * callback generation.
     */
    public RecipeStartPlan withPreparedInputs(MachineRecipe definition, RecipeCandidate<ItemResourceKey> original, long epoch) {
        source.requireServerThread();
        if (inputPreparedDefinition != null || definition == null || original == null || !original.id().equals(recipe.id()) || !definition.machineId().equals(catalog.machineId()) || catalog.recipes().candidate(original.id()).orElse(null) != original || !definition.compile(ResourceLocation.parse(recipe.id()), source.level().registryAccess()).equals(recipe) || !RecipeItemCallbackService.isCurrent(epoch)) {
            throw new IllegalArgumentException("Invalid prepared input recipe override");
        }
        inputPreparedDefinition = definition;
        originalCandidate = original;
        inputPreparedEpoch = epoch;
        clearInputAdmission();
        provenInputLimit = 0;
        inputCapacity = -1;
        outputCapacity = -1;
        outputCapacityPlanning = null;
        clearFrozenStarts();
        clearPaidStartPlanning();
        return this;
    }

    /** Internal cross-package access for recipe orchestration. */
    public RecipeCandidate<ItemResourceKey> catalogCandidate() {
        return originalCandidate == null ? recipe : originalCandidate;
    }

    public boolean inputPreparationCurrent() {
        return inputPreparedEpoch < 0 || RecipeItemCallbackService.isCurrent(inputPreparedEpoch);
    }

    public RecipeStartPlan withInputAllocation(RecipeItemInputAllocation allocation) {
        inputAllocation = allocation;
        return this;
    }

    public RecipeItemInputAllocation inputAllocation() {
        return inputAllocation;
    }

    /** Internal cross-package access for recipe orchestration. */
    public Optional<MachineRecipe> preparedInputDefinition() {
        return inputPreparationCurrent() ? Optional.ofNullable(inputPreparedDefinition) : Optional.empty();
    }

    public static long newInputChanceSeed() {
        long seed = RandomSource.create().nextLong() & Long.MAX_VALUE;
        return seed == 0 ? 1 : seed;
    }

    public static <K> Map<K, Long> sampledInputs(RecipeCandidate<K> recipe, long seed, int instances) {
        var sampled = sampledInputRows(recipe, seed, instances);
        return sampledByKey(recipe, sampled);
    }

    private static <K> Map<K, Long> sampledByKey(RecipeCandidate<K> recipe, long[] sampled) {
        var result = new HashMap<K, Long>();
        for (int row = 0; row < sampled.length; row++) {
            if (sampled[row] > 0) {
                result.merge(recipe.inputs().get(row).key(), sampled[row], Math::addExact);
            }
        }
        return Map.copyOf(result);
    }

    public static long[] sampledInputRows(RecipeCandidate<?> recipe, long seed, int instances) {
        var sampling = beginInputSampling(recipe, seed, instances);
        while (!sampling.complete()) {
            sampling.advance(Integer.MAX_VALUE);
        }
        return sampling.amounts();
    }

    public static InputSampling beginInputSampling(RecipeCandidate<?> recipe, long seed, int instances) {
        return new InputSampling(recipe, instances, true, index -> inputChanceSeedForInstance(seed, index));
    }

    /**
     * Each step samples at most one row and retains the generator within an
     * instance.
     */
    public static final class InputSampling {

        private final RecipeCandidate<?> recipe;
        private final int instances;
        private final boolean aggregate;
        private final IntToLongFunction instanceSeed;
        private final long[] amounts;
        private int instance;
        private int row;
        private RandomSource random;

        private InputSampling(RecipeCandidate<?> recipe, int instances, boolean aggregate, IntToLongFunction instanceSeed) {
            if (instances < 1) {
                throw new IllegalArgumentException("Invalid input chance instances");
            }
            this.recipe = recipe;
            this.instances = instances;
            this.aggregate = aggregate;
            this.instanceSeed = instanceSeed;
            amounts = new long[recipe.inputs().size()];
        }

        public boolean complete() {
            return instance == instances || amounts.length == 0;
        }

        public long[] amounts() {
            if (!complete()) {
                throw new IllegalStateException("Input sampling is in progress");
            }
            return amounts;
        }

        public int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative input sampling budget");
            }
            int used = 0;
            while (!complete() && used < budget) {
                if (row == 0) {
                    random = RandomSource.create(instanceSeed.applyAsLong(instance));
                }
                var input = recipe.inputs().get(row);
                boolean payable = !aggregate || instance == 0 || !input.parallelUnaffected();
                if (payable && (input.chance() >= 1.0D || input.chance() > 0.0D && random.nextDouble() < input.chance())) {
                    long quantity = RecipeItemAmounts.sample(input.minimumCount(), input.count(), random);
                    amounts[row] = Math.addExact(amounts[row], quantity);
                }
                used++;
                if (++row == amounts.length) {
                    row = 0;
                    instance++;
                }
            }
            return used;
        }
    }

    static long inputChanceSeedForInstance(long seed, int instance) {
        if (instance < 0) {
            throw new IllegalArgumentException("Negative recipe instance");
        }
        if (instance == 0) {
            return seed;
        }
        long mixed = seed + 0x9E3779B97F4A7C15L * instance;
        mixed = (mixed ^ mixed >>> 30) * 0xBF58476D1CE4E5B9L;
        mixed = (mixed ^ mixed >>> 27) * 0x94D049BB133111EBL;
        mixed ^= mixed >>> 31;
        return mixed & Long.MAX_VALUE;
    }

    public UpgradeRecipeCheckHandlers.Result advanceFactoryChecks(UpgradeBusOwner factory, String threadId, int budget) {
        source.requireServerThread();
        if (source.owner() != factory || !source.preparationContextCurrent() || !catalog.isCurrent() || !inputPreparationCurrent() || !modifierContextCurrent(factory, threadId)) {
            return new UpgradeRecipeCheckHandlers.Result(UpgradeRecipeCheckHandlers.Status.STALE, 0);
        }
        if (factoryScope == null) {
            factoryScope = UpgradeRecipeCheckHandlers.capture(factory, threadId);
        }
        if (!factoryScope.matches(factory, threadId) || !factoryScope.current()) {
            return new UpgradeRecipeCheckHandlers.Result(UpgradeRecipeCheckHandlers.Status.STALE, 0);
        }
        if (factoryChecks == null) {
            factoryChecks = factoryScope.begin(this);
        }
        var result = factoryChecks.advance(budget);
        if (result.status() == UpgradeRecipeCheckHandlers.Status.ALLOWED) {
            if (postChecks == null) {
                postChecks = RecipePreparationHandlers.begin(
                        source.owner(),
                        ResourceLocation.parse(recipe.id()),
                        threadId,
                        RecipePreparationEvents.Type.POST_CHECK,
                        Math.min(
                                preparationLimit,
                                RecipePreparationHandlers.parallelLimit(source, threadId, catalog.definition(recipe.id()))),
                        null);
            }
            int used = result.workUsed() + postChecks.advance(budget - result.workUsed());
            preparationLimit = Math.min(preparationLimit, postChecks.parallelism());
            var status = UpgradeRecipeCheckHandlers.Status.PENDING;
            if (!postChecks.current()) {
                status = UpgradeRecipeCheckHandlers.Status.STALE;
            } else if (postChecks.complete()) {
                status = postChecks
                        .rejected() ? UpgradeRecipeCheckHandlers.Status.REJECTED : UpgradeRecipeCheckHandlers.Status.ALLOWED;
            }
            result = new UpgradeRecipeCheckHandlers.Result(status, used);
        }

        return source.preparationContextCurrent() && catalog.isCurrent() && preparationCurrent() ? result : new UpgradeRecipeCheckHandlers.Result(
                UpgradeRecipeCheckHandlers.Status.STALE,
                result.workUsed());
    }

    public boolean factoryAdmissionCurrent(UpgradeBusOwner factory, String threadId) {
        return factoryChecksCurrent(factory, threadId) && source.preparationContextCurrent();
    }

    boolean factoryChecksCurrent(UpgradeBusOwner factory, String threadId) {
        source.requireServerThread();

        return source.owner() == factory && factoryChecks != null && factoryChecks.admitted(factory, threadId) && postChecks != null && postChecks.current() && postChecks.complete() && !postChecks.rejected() && catalog.isCurrent() && inputPreparationCurrent() && modifierContextCurrent(factory, threadId);
    }

    private boolean modifierContextCurrent(UpgradeBusOwner factory, String threadId) {
        var thread = factory.upgradeStartState(threadId);
        var registration = factory.structureRegistration();
        if (thread == null || registration == null || !registration.canCommit(source.level())) {
            return false;
        }
        var structural = registration.activeRecipeModifiers(source.level());
        var upgrades = thread.upgradeSnapshot().recipeModifiers();
        var actual = catalog.contextRules();
        var expected = ModifierSequence.concat(structural, upgrades, MachineControllerScriptDataService.modifiers(factory));

        return actual.equals(expected);
    }

    public UpgradeStartCosts.Preparation prepareFactoryStartup(UpgradeBusOwner factory, String threadId, int instances) {
        source.requireServerThread();
        if (source.owner() != factory) {
            throw new IllegalArgumentException("Startup plan belongs to a different controller");
        }
        var definition = MachineRecipeService.definitionForStart(factory, this).orElse(null);
        if (definition == null || instances < 1 || instances > 1 && !definition.parallelized()) {
            throw new IllegalArgumentException("Recipe does not allow the requested parallel instances");
        }
        if (factoryStartup == null || startupInstances != instances) {
            factoryStartup = UpgradeStartCosts.prepare(factory, threadId, ResourceLocation.parse(recipe.id()), instances);
            startupInstances = instances;
        }

        return factoryStartup;
    }

    public RecipeCandidate<ItemResourceKey> recipe() {
        return recipe;
    }

    public List<Deduction> deductions() {
        return deductions;
    }

    public List<Placement> placements() {
        return placements;
    }

    record BatchInputs(boolean complete, RecipeStartPlan plan, int workUsed) {}

    BatchInputs scaled(int instances, int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative input preparation budget");
        }
        if (instances == 1) {
            return new BatchInputs(true, this, 0);
        }
        return advanceBatch(instances, true, null, budget);
    }

    BatchInputs independentInputs(int instances, int budget) {
        return advanceBatch(instances, false, null, budget);
    }

    static BatchInputs combineInputs(List<RecipeStartPlan> plans, int budget) {
        if (plans == null || plans.isEmpty()) {
            throw new IllegalArgumentException("No parallel recipe plans");
        }
        var snapshot = List.copyOf(plans);
        return snapshot.getFirst().advanceBatch(snapshot.size(), false, snapshot, budget);
    }

    private BatchInputs advanceBatch(int instances, boolean aggregate, List<RecipeStartPlan> plans, int budget) {
        source.requireServerThread();
        if (instances < 1 || budget < 0) {
            throw new IllegalArgumentException("Invalid batch count or budget");
        }
        if (batchInputs == null || !batchInputs.matches(instances, aggregate, plans)) {
            clearBatchInputs();
            batchInputs = new BatchInputPreparation(instances, aggregate, plans);
        }
        return batchInputs.advance(budget);
    }

    private final class BatchInputPreparation {

        private final int count;
        private final boolean aggregate;
        private final List<RecipeStartPlan> members;
        private final InputSampling sampling;
        private RecipeItemPayments.AllocationCursor reservation;
        private RecipeItemInputAllocation.DeductionCursor debits;
        private int validated;
        private boolean complete;
        private RecipeStartPlan result;

        BatchInputPreparation(int count, boolean aggregate, List<RecipeStartPlan> members) {
            this.count = count;
            this.aggregate = aggregate;
            this.members = members;
            validated = members == null ? count : 0;
            sampling = new InputSampling(recipe, count, aggregate, index -> {
                long seed = members == null ? inputChanceSeed : members.get(index).inputChanceSeed;
                return inputChanceSeedForInstance(seed, index);
            });
        }

        boolean matches(int instances, boolean aggregated, List<RecipeStartPlan> plans) {
            return count == instances && aggregate == aggregated && Objects.equals(members, plans);
        }

        BatchInputs advance(int budget) {
            int used = 0;
            while (validated < count && used < budget) {
                var member = members.get(validated++);
                if (member.source.owner() != source.owner() || !samePatternScope(member.source, source) || member.source.inputGroup() != source.inputGroup() || member.catalog != catalog || !member.recipe.equals(recipe) || member.inputPreparedEpoch != inputPreparedEpoch) {
                    throw new IllegalArgumentException("Parallel plans do not share one recipe owner");
                }
                used++;
            }
            if (validated < count || complete) {
                return new BatchInputs(complete, result, used);
            }
            used += sampling.advance(budget - used);
            if (sampling.complete() && used < budget) {
                if (reservation == null) {
                    var definition = preparedInputDefinition().orElseGet(() -> catalog.definition(recipe.id()));
                    reservation = RecipeItemPayments
                            .beginBatchAllocation(source, recipe, definition, count, aggregate, inputAllocation);
                }
                used += reservation.advance(budget - used);
                if (reservation.complete()) {
                    var allocation = reservation.allocation().orElse(null);
                    if (allocation == null) {
                        complete = true;
                    } else {
                        if (debits == null) {
                            debits = allocation.beginDeductions(sampling.amounts());
                        }
                        used += debits.advance(budget - used);
                        if (debits.complete()) {
                            result = copyInputPreparationTo(
                                    new RecipeStartPlan(
                                            source,
                                            catalog,
                                            recipe,
                                            debits.deductions(),
                                            placements,
                                            inputChanceSeed,
                                            factoryScope))
                                    .withInputAllocation(allocation);
                            complete = true;
                        }
                    }
                    if (complete) {
                        reservation.close();
                        reservation = null;
                        debits = null;
                    }
                }
            }
            return new BatchInputs(complete, result, used);
        }
    }

    private RecipeStartPlan copyInputPreparationTo(RecipeStartPlan target) {
        target.selection = selection;
        target.inputPreparedDefinition = inputPreparedDefinition;
        target.originalCandidate = originalCandidate;
        target.inputPreparedEpoch = inputPreparedEpoch;
        target.preparationLimit = preparationLimit;
        target.postChecks = postChecks;
        return target;
    }

    static boolean samePatternScope(RecipeExecutionTicket left, RecipeExecutionTicket right) {
        return left.patternSource() == null ? right.patternSource() == null : left.patternSource()
                .sameScope(right.patternSource());
    }

    public int prepareParallel(MachineRecipe definition, int limit, int budget) {
        return prepareParallel(definition, limit, budget, true);
    }

    /**
     * Pure admission for comparing unresolved alternatives; output callbacks run
     * after selection.
     */
    public int prepareIngredientParallel(MachineRecipe definition, int limit, int budget) {
        return prepareParallel(definition, limit, budget, false);
    }

    private int prepareParallel(MachineRecipe definition, int limit, int budget, boolean prepareOutputCallbacks) {
        source.requireServerThread();
        boolean aggregate = source.owner() instanceof MachineControllerBlockEntity;
        var upgrades = source.ordinaryUpgrades();
        if (!aggregate) {
            if (outputPreparationThread == null) {
                throw new UpgradeRecipeCheckHandlers.StaleException();
            }
            var thread = ((FactoryControllerBlockEntity) source.owner()).scheduler().channel(outputPreparationThread);
            if (thread == null) {
                throw new UpgradeRecipeCheckHandlers.StaleException();
            }
            upgrades = thread.upgradeSnapshot();
        }
        limit = definition.parallelized() ? limit : Math.min(limit, 1);
        limit = Math.min(limit, preparationLimit);
        limit = PatternProductionService.parallelLimit(source, definition, limit);
        boolean upgradesChanged = !upgrades.equals(parallelUpgrades);
        boolean outputsChanged = outputPreparation != null && !outputPreparation.matches(definition, upgrades, outputPreparationThread);
        if (parallelAdmission == null || parallelRequest != limit || upgradesChanged || outputsChanged) {
            if (parallelAdmission != null) {
                parallelAdmission.close();
            }
            if (outputPreparation != null && (outputsChanged || upgradesChanged || !outputPreparation.admittedWithin(limit))) {
                clearOutputPreparation();
            }
            parallelAdmission = new ParallelRecipeAdmission(this, definition, limit, aggregate, upgrades);
            parallelRequest = limit;
            parallelUpgrades = upgrades;
        }

        int admitted = parallelAdmission.advance(budget);
        parallelBudgetRemaining = parallelAdmission.remainingBudget();
        if (admitted <= 0 || !prepareOutputCallbacks || !RecipeItemPreparation.transformsOutputs(definition)) {
            return admitted;
        }
        if (outputPreparation == null) {
            outputPreparation = new PreparedRecipeOutputs(this, definition, outputPreparationThread, admitted, upgrades);
        }
        int result = outputPreparation.advance(parallelBudgetRemaining);
        parallelBudgetRemaining = outputPreparation.remainingBudget();
        return result;
    }

    public int parallelBudgetRemaining() {
        return parallelBudgetRemaining;
    }

    boolean hasPreparedOutputStarts(int instances) {
        return outputPreparation != null && outputPreparation.current(instances);
    }

    boolean preparedOutputsCurrent(int instances) {
        return outputPreparation == null || outputPreparation.current(instances);
    }

    public boolean modifiedOutputsRejected() {
        return outputPreparation != null && outputPreparation.rejected();
    }

    RecipeResourcePlanning.Progress prepareStartOutputs(MachineRecipe definition, RecipeExecutionTicket ticket, int instances, int budget, boolean factoryBatch) {
        source.requireServerThread();
        if (ticket.owner() != source.owner() || instances < 1) {
            throw new IllegalArgumentException("Invalid start output admission");
        }
        if (startOutputAdmission == null || !startOutputAdmission.matches(definition, instances, factoryBatch)) {
            if (startOutputAdmission != null) {
                startOutputAdmission.close();
            }
            startOutputAdmission = new RecipeStartOutputAdmission(this, definition, ticket, instances, factoryBatch);
        }

        return startOutputAdmission.advance(budget);
    }

    boolean startOutputsCurrent(MachineRecipe definition, int instances, boolean factoryBatch) {
        return startOutputAdmission != null && startOutputAdmission.matches(definition, instances, factoryBatch) && startOutputAdmission.current();
    }

    record StartPreparation(boolean complete, List<PreparedRecipeStart> starts, int workUsed) {

        StartPreparation {
            starts = List.copyOf(starts);
            if (workUsed < 0 || !complete && !starts.isEmpty()) {
                throw new IllegalArgumentException("Invalid frozen startup progress");
            }
        }
    }

    /** One plan owns its unpaid frozen batch across resource-planning visits. */
    StartPreparation prepareStarts(MachineRecipe definition, RecipeExecutionTicket ticket, UpgradeSnapshot upgrades, int runCount, int instances, String thread, int budget) {
        source.requireServerThread();
        boolean aggregate = source.owner() instanceof MachineControllerBlockEntity;
        if (definition == null || upgrades == null || ticket.owner() != source.owner() || runCount < 1 || instances < 1 || budget < 0 || aggregate && runCount != 1 || !aggregate && instances != 1) {
            throw new IllegalArgumentException("Invalid frozen startup batch");
        }
        if (outputPreparation != null && !outputPreparation.matches(definition, upgrades, thread)) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        int base = ticket.parallelBase(thread, upgrades);
        if (frozenStarts == null || frozenStarts.parallelBase != base || !frozenStarts.matches(definition, upgrades, runCount, instances, thread)) {
            clearFrozenStarts();
            var starts = List.<PreparedRecipeStart>of();
            if (outputPreparation != null) {
                starts = outputPreparation.starts(aggregate ? instances : runCount, definition, upgrades, thread);
            }
            if (!starts.isEmpty() && starts.size() != runCount) {
                throw new IllegalStateException("Prepared output count differs from the startup batch");
            }
            frozenStarts = new FrozenStarts(definition, upgrades, runCount, instances, thread, starts, base);
            clearPaidStartPlanning();
        }
        if (!frozenStarts.callbacksCurrent()) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        int used = frozenStarts.advance(ticket, ResourceLocation.parse(recipe.id()), budget);
        // These continuations prepare immutable declarations only. Quantity authority
        // is acquired by the starter after completion and again before payment.
        if (!factoryPlanningCurrent() || !frozenStarts.callbacksCurrent()) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        if (!frozenStarts.complete()) {
            return new StartPreparation(false, List.of(), used);
        }
        long tick = ticket.level().getGameTime();
        return new StartPreparation(
                true,
                frozenStarts.values.stream().map(start -> start.atStartTick(tick)).toList(),
                used);
    }

    private static final class FrozenStarts implements AutoCloseable {

        private final MachineRecipe definition;
        private final UpgradeSnapshot upgrades;
        private final int runCount;
        private final int parallelBase;
        private final int instances;
        private final String thread;
        private final List<PreparedRecipeStart> values = new ArrayList<>();
        private FrozenRecipeFactory.Preparation draft;

        private FrozenStarts(MachineRecipe definition, UpgradeSnapshot upgrades, int runCount, int instances, String thread, List<PreparedRecipeStart> prepared, int parallelBase) {
            this.parallelBase = parallelBase;
            this.definition = definition;
            this.upgrades = upgrades;
            this.runCount = runCount;
            this.instances = instances;
            this.thread = thread;
            values.addAll(prepared);
        }

        private boolean matches(MachineRecipe actual, UpgradeSnapshot actualUpgrades, int actualRunCount, int actualInstances, String actualThread) {
            return definition == actual && upgrades.equals(actualUpgrades) && runCount == actualRunCount && instances == actualInstances && Objects.equals(thread, actualThread);
        }

        private boolean callbacksCurrent() {
            return (draft == null || draft.callbacksCurrent()) && values.stream().allMatch(start -> start.run().preparedItemCallbacksCurrent());
        }

        private boolean complete() {
            return values.size() == runCount;
        }

        private int advance(RecipeExecutionTicket ticket, ResourceLocation recipeId, int budget) {
            int used = 0;
            try {
                while (!complete() && used < budget) {
                    if (draft == null) {
                        used++;
                        draft = FrozenRecipeFactory.beginPrepare(
                                recipeId,
                                definition,
                                ticket.definitionEpoch(),
                                ticket.level().registryAccess(),
                                ticket.allHatches(),
                                ticket.level().getGameTime(),
                                upgrades,
                                ticket.inputGroup(),
                                instances,
                                ticket.dynamicLengths(),
                                RecipeItemPreparation.context(ticket, recipeId, Optional.ofNullable(thread), instances),
                                ticket.componentSelectorBindings(),
                                parallelBase);
                        if (!draft.callbacksCurrent()) {
                            throw new UpgradeRecipeCheckHandlers.StaleException();
                        }
                    } else {
                        used += draft.advance(budget - used);
                        if (draft.complete()) {
                            values.add(draft.result());
                            draft.close();
                            draft = null;
                        }
                    }
                }
                return used;
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        @Override
        public void close() {
            if (draft != null) {
                draft.close();
                draft = null;
            }
            values.clear();
        }
    }

    RecipeResourceExecutionRegistry.PaidStartProgress preparePaidResources(RecipeExecutionTicket ticket, List<PreparedRecipeStart> starts, int budget) {
        var result = RecipeResourceExecutionRegistry.preparePaidStart(ticket, starts, paidStartPlanning, budget);
        paidStartPlanning = result.status() == RecipeResourcePlanning.Status.PENDING ? result.continuation() : null;
        if (result.status() != RecipeResourcePlanning.Status.PENDING) {
            result.continuation().close();
        }
        return result;
    }

    StartupFluidAllocation.Progress prepareFluidInputs(MachineRecipe definition, RecipeExecutionTicket ticket, List<PreparedRecipeStart> starts, boolean aggregate, int budget) {
        source.requireServerThread();
        if (ticket.owner() != source.owner() || budget < 0) {
            throw new IllegalArgumentException("Invalid startup fluid planning visit");
        }
        if (!validateForStart() || starts.stream().anyMatch(start -> !start.run().preparedItemCallbacksCurrent())) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        if (startupFluidPlanning != null && !startupFluidPlanning.matches(ticket, definition, starts, aggregate)) {
            clearStartupFluidPlanning();
        }
        if (startupFluidPlanning == null) {
            startupFluidPlanning = new StartupFluidAllocation.Planning(ticket, definition, starts, aggregate);
        }
        var result = startupFluidPlanning.advance(ticket, budget);
        if (!validateForStart() || starts.stream().anyMatch(start -> !start.run().preparedItemCallbacksCurrent())) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        return result;
    }

    public record InputLimit(boolean complete, int maximum, int workUsed) {

        public InputLimit {
            if (maximum < 0 || workUsed < 0 || !complete && maximum != 0) {
                throw new IllegalArgumentException("Invalid input admission progress");
            }
        }
    }

    /**
     * Advances only this plan's captured, monotone item problem. Pending is not
     * missing input; callbacks and random draws are not executed by these probes.
     * The caller passes the owner's remaining work and retains final commit proof.
     */
    public InputLimit prepareInputLimit(int limit, int budget) {
        source.requireServerThread();
        if (limit < 0 || budget < 0) {
            throw new IllegalArgumentException("Negative input admission limit or budget");
        }
        if (limit == 0) {
            return new InputLimit(true, 0, 0);
        }
        requireInputAdmissionCurrent();
        int upper = source.patternSource() == null ? limit : Math.min(limit, source.patternSource().startLimit());
        if (inputCapacity >= 0) {
            upper = Math.min(upper, inputCapacity);
        }
        // A selected joint witness already proved this one-run captured problem,
        // including tools. It grants no fresh payment authority.
        if (upper == 1 && inputAllocation != null && inputAllocation.matchesInstances(1) && inputAllocation.paymentWitness() != null) {
            provenInputLimit = Math.max(provenInputLimit, 1);
        }
        if (upper <= provenInputLimit) {
            return new InputLimit(true, upper, 0);
        }
        // Do not fall back to the original declaration after an input proposal's
        // epoch changed. The original context was checked above and is checked again
        // after the cursor, including any reentrant item hooks.
        var definition = inputPreparedDefinition != null ? inputPreparedDefinition : catalog.definition(recipe.id());
        if (definition == null) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        if (definition.inputs().isEmpty() && definition.itemPayments().isEmpty()) {
            provenInputLimit = Math.max(provenInputLimit, upper);
            return new InputLimit(true, upper, 0);
        }
        if (inputAdmission == null || inputRequest != upper) {
            clearInputAdmission();
            inputAdmission = new RecipeInputAdmission(
                    source,
                    recipe,
                    definition,
                    upper,
                    source.owner() instanceof MachineControllerBlockEntity,
                    inputAllocation);
            inputRequest = upper;
        }
        int maximum = inputAdmission.advance(budget);
        int used = budget - inputAdmission.remainingBudget();
        requireInputAdmissionCurrent();
        if (maximum < 0) {
            return new InputLimit(false, 0, used);
        }
        provenInputLimit = Math.max(provenInputLimit, maximum);
        if (maximum < upper) {
            inputCapacity = maximum;
        }
        clearInputAdmission();

        return new InputLimit(true, maximum, used);
    }

    private void requireInputAdmissionCurrent() {
        if (!factoryPlanningCurrent()) {
            clearInputAdmission();
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
    }

    /** Lookup identity only; deductions must keep the exact physical slot key. */
    public static ItemResourceKey inputKey(RecipeCandidate<ItemResourceKey> candidate, ItemResourceKey physical) {
        if (candidate.inputs().size() == 1 && candidate.inputs().getFirst().key().ignoresComponents()) {
            return physical.ignoringComponents();
        }
        return physical;
    }

    public record OutputLimit(boolean complete, int maximum, int workUsed) {

        public OutputLimit {
            if (maximum < 0 || workUsed < 0 || !complete && maximum != 0) {
                throw new IllegalArgumentException("Invalid output admission progress");
            }
        }
    }

    /**
     * Coarse per-key capacity only. Empty slots may contribute to several keys; the
     * later exact layout still owns admission and payment permission.
     */
    public OutputLimit prepareOutputLimit(int budget) {
        source.requireServerThread();
        if (budget < 0) {
            throw new IllegalArgumentException("Negative output admission budget");
        }
        if (!factoryPlanningCurrent()) {
            outputCapacityPlanning = null;
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        if (outputCapacity >= 0) {
            return new OutputLimit(true, outputCapacity, 0);
        }
        var definition = preparedInputDefinition().orElseGet(() -> catalog.definition(recipe.id()));
        if (RecipeItemPreparation.transformsOutputs(definition)) {
            outputCapacity = Integer.MAX_VALUE;
            return new OutputLimit(true, outputCapacity, 0);
        }
        if (outputCapacityPlanning == null) {
            outputCapacityPlanning = new RecipeItemOutputLimit(
                    source,
                    recipe,
                    source.owner() instanceof MachineControllerBlockEntity);
        }
        int used = outputCapacityPlanning.advance(budget);
        if (!factoryPlanningCurrent()) {
            outputCapacityPlanning = null;
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        if (!outputCapacityPlanning.complete()) {
            return new OutputLimit(false, 0, used);
        }
        outputCapacity = outputCapacityPlanning.maximum();
        outputCapacityPlanning = null;
        return new OutputLimit(true, outputCapacity, used);
    }

    /**
     * The server owner must supply its currently published catalog; this still
     * performs no transaction.
     */
    public boolean validateForStart(RecipeCatalog currentCatalog) {
        source.requireServerThread();
        return currentCatalog == catalog && checkedTicket().isPresent();
    }

    public boolean validateForStart() {
        return validateForStart(catalog);
    }

    public boolean resourcesCurrent() {
        return source.preparationContextCurrent();
    }

    /**
     * First failed source fence for bounded diagnostics when final binding is
     * stale.
     */
    public Optional<RecipeExecutionTicket.Invalidation> sourceInvalidation() {
        source.requireServerThread();
        return source.preparationInvalidation();
    }

    /**
     * Cheap invalidation while preparing a batch. Full live contents are checked
     * before startup.
     */
    public boolean factoryPlanningCurrent() {
        return catalog.isCurrent() && inputPreparationCurrent() && preparationCurrent() && source.preparationContextCurrent();
    }

    /** Internal selection fence shared by the single and scaled plans. */
    public void bindSelection(RecipeSelectionProof proof) {
        source.requireServerThread();
        if (selection == null) {
            selection = Objects.requireNonNull(proof);
        }
    }

    public boolean selectionSuperseded() {
        return selection != null && selection.superseded();
    }

    /**
     * Revalidate global competitors before either a local retry or a final debit.
     */
    public boolean selectionCurrent() {
        return selection == null || selection.current();
    }

    /**
     * Final competitor check after preparation callbacks, before resource
     * acquisition.
     */
    boolean selectionCurrentForPayment() {
        return selectionCurrent();
    }

    Optional<RecipeExecutionTicket> checkedTicket() {
        source.requireServerThread();
        if (!catalog.isCurrent() || !inputPreparationCurrent() || !preparationCurrent() || !selectionCurrent()) {
            return Optional.empty();
        }
        var fresh = source.refreshForResourcePreparation();
        if (fresh.isPresent() && !selectionCurrent()) {
            return Optional.empty();
        }
        return catalog.isCurrent() && inputPreparationCurrent() && preparationCurrent() ? fresh : Optional.empty();
    }

    private boolean preparationCurrent() {
        return preparationEpoch == RecipePreparationHandlers.epoch() && (postChecks == null || postChecks.current());
    }

    RecipeExecutionTicket source() {
        return source;
    }

    /** Internal cross-package access for recipe orchestration. */
    public RecipeCatalog catalog() {
        return catalog;
    }

    public AtomicRecipeStarter.Result start() {
        return AtomicRecipeStarter.start(this);
    }

    public AtomicRecipeStarter.Result start(int workBudget) {
        return AtomicRecipeStarter.start(this, workBudget);
    }

    public record Deduction(ItemSlotRef slot, ItemResourceKey key, long count) {

        public Deduction {
            if (slot == null || key == null || key.ignoresComponents() || count <= 0) {
                throw new IllegalArgumentException("Invalid slot deduction");
            }
        }
    }

    public record Placement(ItemSlotRef slot, ItemResourceKey key, int count, int availableCapacity) {

        public Placement {
            if (slot == null || key == null || key.ignoresComponents() || count <= 0 || count > availableCapacity) {
                throw new IllegalArgumentException("Invalid slot placement");
            }
        }

        /** Use the same captured, key-specific free space as the output planner. */
        public static Placement inSlot(ItemSlotRef slot, ResourceSnapshot.OutputSlot<ItemResourceKey> output, ItemResourceKey key, int count) {
            long available = output.canAccept(key) ? output.capacityFor(key) - output.count() : 0;
            return new Placement(slot, key, count, Math.toIntExact(available));
        }
    }
}
