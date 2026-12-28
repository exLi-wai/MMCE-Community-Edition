package com.lw.modularmachine.machine.factory.thread;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.configuration.ConfigurationSource;
import com.lw.modularmachine.machine.configuration.ConfigurationTarget;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset.LockStatus;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import com.mojang.datafixers.util.Either;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Owns one factory's thread configuration and scheduler; platform effects stay
 * on its host.
 */
public final class FactoryThreadConfiguration implements BlockEntityComponent, ConfigurationSource, ConfigurationTarget {

    private final Host host;
    private FactoryScheduler scheduler = new FactoryScheduler(List.of());
    private boolean threadsInitialized;
    private long configurationRevision;
    private long directoryGeneration;
    private long searchRevision;
    private final Object2LongOpenHashMap<String> threadSearchRevisions = new Object2LongOpenHashMap<>();

    /**
     * Only admission edits change a search proof. Priority affects scheduling,
     * and the menu row revision also advances on ordinary status updates.
     * An unbound search must observe admission edits on any thread.
     */
    public long searchRevision(String threadId) {
        return threadId == null ? searchRevision : threadSearchRevisions.getLong(threadId);
    }

    private void directoryChanged() {
        directoryGeneration++;
        // All rows share one new baseline, including after loading the same saved revisions.
        threadSearchRevisions.clear();
        threadSearchRevisions.defaultReturnValue(++searchRevision);
    }

    /**
     * Menu row identities change on wholesale installation or reload, never on
     * progress updates.
     */
    public long directoryGeneration() {
        return directoryGeneration;
    }

    public FactoryThreadConfiguration(Host host) {
        this.host = Objects.requireNonNull(host, "host");
    }

    /**
     * Narrow platform operations; never exposes inventory, leases or arbitrary
     * controller writes.
     */
    public interface Host {

        void requireThread();

        void requireUpdateThread();

        boolean persistentStateValid();

        boolean current();

        boolean dispatching();

        ResourceLocation machineId();

        boolean acceptsMachine(ResourceLocation machine);

        void bindMachine(ResourceLocation machine);

        boolean hasPaidRuns();

        boolean hasPaidRuns(String threadId);

        boolean hasStartingThreads();

        boolean threadBusy(String threadId);

        int maximumThreads();

        LockStatus recipeLockStatus(ResourceLocation machine, String threadId, ResourceLocation recipe);

        void beforeInstall();

        void installed();

        void threadChanged(String threadId);

        void markChanged();
    }

    /**
     * Complete intent for one atomic update; null optionals leave that property
     * unchanged.
     */
    public record Change(
                         boolean changeLock,
                         ResourceLocation lockedRecipe,
                         Boolean enabled,
                         Integer parallelLimit,
                         Long upgradeRevision) {

        public static Change lockedRecipe(ResourceLocation recipe) {
            return new Change(true, recipe, null, null, null);
        }

        public static Change enabled(boolean enabled) {
            return new Change(false, null, enabled, null, null);
        }

        public static Change parallelLimit(int limit, long upgradeRevision) {
            return new Change(false, null, null, limit, upgradeRevision);
        }
    }

    public FactoryScheduler scheduler() {
        return scheduler;
    }

    public List<FactoryThreadState> visitWindow(int budget) {
        var window = new ArrayList<FactoryThreadState>();
        visitWindow(budget, window::add);
        return List.copyOf(window);
    }

    /** Internal budgeted traversal for the factory search coordinator. */
    public void visitWindow(int budget, Predicate<FactoryThreadState> visitAndContinue) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative scheduler budget");
        }
        int count = Math.min(budget, scheduler.channels().size());
        int previousCursor = scheduler.cursor();
        var previousOrder = scheduler.roundOrder();
        try {
            for (int i = 0; i < count; i++) {
                if (!visitAndContinue.test(scheduler.visitWindow(1).getFirst())) {
                    break;
                }
            }
        } finally {
            if (previousCursor != scheduler.cursor() || !previousOrder.equals(scheduler.roundOrder())) {
                host.markChanged();
            }
        }
    }

    public void recordAttempt(String threadId, boolean started) {
        if (scheduler.recordAttempt(threadId, started)) {
            host.markChanged();
        }
    }

    /**
     * Runtime state transitions retain the configuration watermark and installed
     * flag.
     */
    public void replaceRuntime(FactoryScheduler replacement) {
        scheduler = Objects.requireNonNull(replacement, "replacement");
    }

    /** Internal runtime status update from factory execution and source checks. */
    public void updateThreadState(String threadId, FactoryThreadState.State state, FactoryThreadState.Reason reason) {
        var current = scheduler.channel(threadId);
        if (current != null && replaceThreadState(current, state, reason)) {
            host.markChanged();
        }
    }

    /** Internal publication of a scheduler derived by the execution coordinator. */
    public void publishRuntimeStates(FactoryScheduler next) {
        if (next != scheduler) {
            replaceRuntime(next);
            host.markChanged();
        }
    }

    /** Internal restoration after the owning paid-run set has been recovered. */
    public void restoreRunningThread(String threadId) {
        var current = scheduler.channel(threadId);
        if (current == null) {
            throw new IllegalArgumentException("Run refers to missing factory thread");
        }
        replaceThreadState(current, FactoryThreadState.State.RUNNING, FactoryThreadState.Reason.NONE);
    }

    private boolean replaceThreadState(FactoryThreadState current, FactoryThreadState.State state, FactoryThreadState.Reason reason) {
        var next = current.withState(state, reason);
        if (next == current) {
            return false;
        }
        scheduler = scheduler.replace(next);
        return true;
    }

    public void resetState() {
        directoryChanged();
        scheduler = new FactoryScheduler(List.of());
        threadsInitialized = false;
        configurationRevision = 0;
    }

    public void save(CompoundTag tag) {
        FactoryThreadConfigurationCodec.write(tag, scheduler, threadsInitialized, configurationRevision);
    }

    public void load(CompoundTag tag) {
        var loaded = FactoryThreadConfigurationCodec.read(tag);
        directoryChanged();
        scheduler = loaded.scheduler();
        threadsInitialized = loaded.initialized();
        configurationRevision = loaded.revision();
    }

    public static boolean hasSavedFields(CompoundTag tag) {
        return FactoryThreadConfigurationCodec.hasFields(tag);
    }

    public void replaceThreads(List<FactoryThreadState> threads) {
        if (!configurationAllowed() || host.hasPaidRuns() || host.hasStartingThreads()) {
            throw new IllegalStateException("Factory configuration is unavailable or owns paid runs");
        }
        var result = installConfiguration(threads, false);
        if (result != ConfigurationResult.SUCCESS) {
            throw new IllegalArgumentException("Invalid factory thread configuration: " + result);
        }
    }

    public enum ConfigurationResult {

        SUCCESS,
        NO_CHANGE,
        UNAVAILABLE,
        BUSY,
        UNKNOWN_DEFINITION,
        THREAD_NOT_FOUND,
        INVALID,
        LIMIT_REACHED,
        STALE,
        CORE_THREAD,
        LOCKED_RECIPE_INVALID_ID,
        LOCKED_RECIPE_MISSING,
        LOCKED_RECIPE_WRONG_MACHINE,
        LOCKED_RECIPE_CORE_DISALLOWED,
        LOCKED_RECIPE_WRONG_THREAD;

        public boolean accepted() {
            return this == SUCCESS || this == NO_CHANGE;
        }

        private static ConfigurationResult lockResult(LockStatus status) {
            return switch (status) {
                case ALLOWED -> SUCCESS;
                case UNAVAILABLE -> UNAVAILABLE;
                case MISSING -> LOCKED_RECIPE_MISSING;
                case INVALID_ID -> LOCKED_RECIPE_INVALID_ID;
                case WRONG_MACHINE -> LOCKED_RECIPE_WRONG_MACHINE;
                case CORE_DISALLOWED -> LOCKED_RECIPE_CORE_DISALLOWED;
                case WRONG_THREAD -> LOCKED_RECIPE_WRONG_THREAD;
            };
        }
    }

    public boolean initialized() {
        return threadsInitialized;
    }

    public long revision() {
        return configurationRevision;
    }

    /**
     * Internal whitelist snapshot; paid runs and installed upgrades are not copied.
     */
    public Optional<FactoryThreadPreset> copyPreset() {
        host.requireThread();
        if (!host.persistentStateValid() || !threadsInitialized || !host.current() || StructureService.definition(host.machineId()) == null || scheduler.channels().stream()
                .anyMatch(row -> row.lockedRecipe() != null && !RecipeExecutionOptions.validRecipeId(row.lockedRecipe()))) {
            return Optional.empty();
        }
        return Optional.of(
                new FactoryThreadPreset(
                        scheduler.channels().stream()
                                .map(
                                        thread -> new FactoryThreadPreset.Thread(
                                                thread.threadId(),
                                                thread.lockedRecipe(),
                                                thread.enabled(),
                                                thread.priority(),
                                                thread.parallelIntent()))
                                .toList()));
    }

    /**
     * Internal atomic configuration paste. Compatibility metadata is checked, never
     * installed as identity.
     */
    public ConfigurationResult pastePreset(ResourceLocation expectedMachine, long expectedRevision, FactoryThreadPreset preset) {
        if (!configurationAllowed() || UpgradeLifecyclePublisher.isDispatchingAny() || RecipeLifecyclePublisher.isDispatching()) {
            return ConfigurationResult.UNAVAILABLE;
        }
        if (!host.machineId().equals(expectedMachine) || configurationRevision != expectedRevision || preset == null) {
            return ConfigurationResult.INVALID;
        }
        if (host.hasPaidRuns() || host.hasStartingThreads()) {
            return ConfigurationResult.BUSY;
        }
        var definition = StructureService.definition(host.machineId());
        if (definition == null) {
            return ConfigurationResult.UNKNOWN_DEFINITION;
        }
        if (preset.threads().size() > definition.maximumFactoryThreads()) {
            return ConfigurationResult.LIMIT_REACHED;
        }
        long epoch = StructureService.definitionEpoch();
        var copied = new ArrayList<FactoryThreadState>(preset.threads().size());
        boolean unchanged = threadsInitialized && scheduler.channels().size() == preset.threads().size();
        for (var thread : preset.threads()) {
            var lock = validateLock(expectedMachine, thread.id(), thread.lockedRecipe());
            if (!lock.accepted()) {
                return lock;
            }
            var target = scheduler.channel(thread.id());
            unchanged &= target != null && Objects.equals(thread.lockedRecipe(), target.lockedRecipe()) && thread.enabled() == target.enabled() && thread.parallelLimit() == target.parallelIntent() && thread.priority() == target.priority();
            copied.add(thread.instantiate(expectedMachine, target));
        }
        if (configurationRevision != expectedRevision || !configurationAllowed() || host.hasPaidRuns() || host.hasStartingThreads() || StructureService.definitionEpoch() != epoch || StructureService.definition(host.machineId()) != definition || !host.machineId().equals(expectedMachine)) {
            return ConfigurationResult.UNAVAILABLE;
        }
        if (unchanged && hasAllCores(scheduler, definition.factoryPreset()) && withinExtraLimit(scheduler, definition.factoryPreset())) {
            return ConfigurationResult.NO_CHANGE;
        }
        return installConfiguration(copied, false);
    }

    private ConfigurationResult validateLock(ResourceLocation machine, String threadId, ResourceLocation recipe) {
        if (recipe == null) {
            return ConfigurationResult.SUCCESS;
        }
        if (!RecipeExecutionOptions.validRecipeId(recipe)) {
            return ConfigurationResult.LOCKED_RECIPE_INVALID_ID;
        }
        return ConfigurationResult.lockResult(host.recipeLockStatus(machine, threadId, recipe));
    }

    private boolean configurationAllowed() {
        host.requireThread();

        return host.persistentStateValid() && configurationRevision < Long.MAX_VALUE && scheduler.maximumRevision() < Long.MAX_VALUE && !host.dispatching() && host.current();
    }

    private static boolean hasAllCores(FactoryScheduler value, FactoryThreadPreset preset) {
        return preset.cores().isEmpty() || value.channels().size() - value.extraThreads(preset) == preset.cores().size();
    }

    private static boolean withinExtraLimit(FactoryScheduler value, FactoryThreadPreset preset) {
        return preset.maximumExtraThreads() < 0 || value.extraThreads(preset) <= preset.maximumExtraThreads();
    }

    /**
     * Only an incremental reconciliation may keep old excess rows while freeing
     * slots for cores.
     */
    private ConfigurationResult installConfiguration(List<FactoryThreadState> rows, boolean incremental) {
        var definition = StructureService.definition(host.machineId());
        var preset = definition == null ? null : definition.factoryPreset();
        int maximum = host.maximumThreads();
        long highestRevision = Math.max(configurationRevision, scheduler.maximumRevision());
        for (var row : rows) {
            if (!row.machineId().equals(host.machineId())) {
                return ConfigurationResult.INVALID;
            }
            highestRevision = Math.max(highestRevision, row.revision());
        }
        if (highestRevision >= Long.MAX_VALUE - 1) {
            return ConfigurationResult.UNAVAILABLE;
        }
        // New identities exceed every retired revision. Surviving rows keep their paid
        // state.
        long nextRevision = highestRevision + 1;
        var installed = new ArrayList<FactoryThreadState>(rows.size());
        for (var thread : rows) {
            installed.add(scheduler.channel(thread.threadId()) == thread ? thread : installedThread(thread, nextRevision));
        }
        var next = incremental ? scheduler.reconfigure(installed) : new FactoryScheduler(installed);
        boolean missing = preset != null && !hasAllCores(next, preset);
        boolean extra = preset != null && !withinExtraLimit(next, preset);
        if (missing || extra || rows.size() > maximum) {
            // A newly added ordinary row cannot borrow a vacant or missing core slot.
            if (!incremental || missing && rows.size() < maximum || rows.size() > maximum && rows.size() >= scheduler.channels().size() || extra && next.extraThreads(preset) > scheduler.extraThreads(preset)) {
                return missing && !incremental ? ConfigurationResult.CORE_THREAD : ConfigurationResult.LIMIT_REACHED;
            }
            for (var row : rows) {
                if (scheduler.channel(row.threadId()) != row && (preset == null || !preset.isCore(row.threadId()))) {
                    return ConfigurationResult.LIMIT_REACHED;
                }
            }
        }
        host.beforeInstall();
        directoryChanged();
        scheduler = next;
        threadsInitialized = true;
        configurationRevision = nextRevision;
        host.installed();
        return ConfigurationResult.SUCCESS;
    }

    private static FactoryThreadState installedThread(FactoryThreadState thread, long revision) {
        return new FactoryThreadState(
                thread.threadId(),
                thread.machineId(),
                thread.lockedRecipe(),
                thread.enabled(),
                thread.priority(),
                thread.parallelIntent(),
                thread.upgradeRevision(),
                thread.state(),
                thread.reason(),
                revision,
                thread.upgradeSnapshot(),
                thread.upgradeActive());
    }

    public void initializeIfNeeded() {
        if (!host.persistentStateValid() || host.hasPaidRuns() || host.hasStartingThreads() || configurationRevision == Long.MAX_VALUE) {
            return;
        }
        var definition = StructureService.definition(host.machineId());
        if (definition != null && configurationAllowed()) {
            if (!threadsInitialized) {
                installConfiguration(definition.factoryPreset().instantiate(host.machineId()), false);
                return;
            }
            var preset = definition.factoryPreset();
            if (scheduler.channels().size() < host.maximumThreads() && !hasAllCores(scheduler, preset)) {
                var rows = new ArrayList<>(scheduler.channels());
                addMissingCores(rows, preset);
                installConfiguration(rows, true);
            }
        }
    }

    private void addMissingCores(List<FactoryThreadState> rows, FactoryThreadPreset preset) {
        int maximum = host.maximumThreads();
        for (var core : preset.cores()) {
            if (rows.size() >= maximum) {
                break;
            }
            if (scheduler.channel(core.id()) == null) {
                rows.add(core.instantiate(host.machineId()));
            }
        }
    }

    public ConfigurationResult resetPreset() {
        if (!configurationAllowed()) {
            return ConfigurationResult.UNAVAILABLE;
        }
        if (host.hasPaidRuns() || host.hasStartingThreads()) {
            return ConfigurationResult.BUSY;
        }
        var definition = StructureService.definition(host.machineId());
        if (definition == null) {
            return ConfigurationResult.UNKNOWN_DEFINITION;
        }
        long epoch = StructureService.definitionEpoch();
        var previous = scheduler;
        var rows = new ArrayList<FactoryThreadState>();
        for (var thread : definition.factoryPreset().threads()) {
            var result = validateLock(host.machineId(), thread.id(), thread.lockedRecipe());
            if (!result.accepted()) {
                return result;
            }
            rows.add(thread.instantiate(host.machineId(), scheduler.channel(thread.id())));
        }
        if (!configurationAllowed() || scheduler != previous || StructureService.definitionEpoch() != epoch || StructureService.definition(host.machineId()) != definition || host.hasPaidRuns() || host.hasStartingThreads()) {
            return ConfigurationResult.UNAVAILABLE;
        }
        return installConfiguration(rows, false);
    }

    public ConfigurationResult configureMachine(ResourceLocation machine) {
        if (!host.acceptsMachine(machine)) {
            return ConfigurationResult.INVALID;
        }
        if (!configurationAllowed()) {
            return ConfigurationResult.UNAVAILABLE;
        }
        if (host.hasPaidRuns() || host.hasStartingThreads()) {
            return ConfigurationResult.BUSY;
        }
        var definition = machine == null ? null : StructureService.definition(machine);
        if (definition == null) {
            return ConfigurationResult.UNKNOWN_DEFINITION;
        }
        if (Math.max(configurationRevision, scheduler.maximumRevision()) >= Long.MAX_VALUE - 1) {
            return ConfigurationResult.UNAVAILABLE;
        }
        var replacement = definition.factoryPreset().instantiate(machine);
        host.bindMachine(machine);
        return installConfiguration(replacement, false);
    }

    public ConfigurationResult addThread(String id, int priority) {
        if (!configurationAllowed()) {
            return ConfigurationResult.UNAVAILABLE;
        }
        if (host.hasStartingThreads()) {
            return ConfigurationResult.BUSY;
        }
        if (scheduler.channels().size() >= host.maximumThreads()) {
            return ConfigurationResult.LIMIT_REACHED;
        }
        var definition = StructureService.definition(host.machineId());
        if (definition != null) {
            var preset = definition.factoryPreset();
            if (preset.isCore(id)) {
                return ConfigurationResult.CORE_THREAD;
            }
            if (!hasAllCores(scheduler, preset) || preset.maximumExtraThreads() >= 0 && scheduler.extraThreads(preset) >= preset.maximumExtraThreads()) {
                return ConfigurationResult.LIMIT_REACHED;
            }
        }
        if (scheduler.channel(id) != null) {
            return ConfigurationResult.INVALID;
        }
        FactoryThreadState added;
        try {
            added = new FactoryThreadPreset.Thread(id, null, true, priority, FactoryThreadPreset.UNLIMITED_PARALLELISM)
                    .instantiate(host.machineId());
        } catch (IllegalArgumentException invalid) {
            return ConfigurationResult.INVALID;
        }
        var threads = new ArrayList<>(scheduler.channels());
        threads.add(added);
        return installConfiguration(threads, true);
    }

    public ConfigurationResult removeThread(String id) {
        if (!configurationAllowed()) {
            return ConfigurationResult.UNAVAILABLE;
        }
        if (scheduler.channel(id) == null) {
            return ConfigurationResult.THREAD_NOT_FOUND;
        }
        var definition = StructureService.definition(host.machineId());
        if (definition != null && definition.factoryPreset().isCore(id)) {
            return ConfigurationResult.CORE_THREAD;
        }
        if (host.threadBusy(id) || host.hasPaidRuns(id) || host.hasStartingThreads()) {
            return ConfigurationResult.BUSY;
        }
        var rows = new ArrayList<>(scheduler.channels());
        rows.remove(scheduler.channel(id));
        if (definition != null) {
            addMissingCores(rows, definition.factoryPreset());
        }
        return installConfiguration(rows, true);
    }

    public ConfigurationResult setThreadPriority(String id, int priority) {
        if (!configurationAllowed()) {
            return ConfigurationResult.UNAVAILABLE;
        }
        var current = scheduler.channel(id);
        if (current == null) {
            return ConfigurationResult.THREAD_NOT_FOUND;
        }
        try {
            var next = current.withPriority(priority);
            if (next == current) {
                return ConfigurationResult.NO_CHANGE;
            }
            scheduler = scheduler.replace(next);
            configurationRevision++;
            host.markChanged();

            return ConfigurationResult.SUCCESS;
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            return ConfigurationResult.INVALID;
        }
    }

    public boolean update(String threadId, long expectedRevision, Change change) {
        return updateResult(threadId, expectedRevision, change).accepted();
    }

    public ConfigurationResult updateResult(String threadId, long expectedRevision, Change change) {
        Objects.requireNonNull(change, "change");
        boolean changeLock = change.changeLock();
        ResourceLocation lockedRecipe = change.lockedRecipe();
        Boolean enabled = change.enabled();
        Integer parallelLimit = change.parallelLimit();
        Long upgradeRevision = change.upgradeRevision();
        host.requireUpdateThread();
        if (!configurationAllowed()) {
            return ConfigurationResult.UNAVAILABLE;
        }
        if (threadId == null || expectedRevision < 0) {
            return ConfigurationResult.INVALID;
        }
        var current = scheduler.channel(threadId);
        if (current == null) {
            return ConfigurationResult.THREAD_NOT_FOUND;
        }
        if (current.revision() != expectedRevision || upgradeRevision != null && upgradeRevision != current.upgradeRevision()) {
            return ConfigurationResult.STALE;
        }
        if ((changeLock || parallelLimit != null) && host.threadBusy(threadId)) {
            return ConfigurationResult.BUSY;
        }
        if (changeLock && lockedRecipe != null) {
            long epoch = StructureService.definitionEpoch();
            var result = validateLock(current.machineId(), threadId, lockedRecipe);
            if (StructureService.definitionEpoch() != epoch || scheduler.channel(threadId) != current) {
                return ConfigurationResult.STALE;
            }
            if (!result.accepted()) {
                return result;
            }
            if (!configurationAllowed() || host.threadBusy(threadId)) {
                return ConfigurationResult.UNAVAILABLE;
            }
        }
        if ((parallelLimit == null) != (upgradeRevision == null) || parallelLimit != null && parallelLimit < 1) {
            return ConfigurationResult.INVALID;
        }
        int changes = (changeLock && !Objects.equals(lockedRecipe, current.lockedRecipe()) ? 1 : 0) + (enabled != null && enabled != current.enabled() ? 1 : 0) + (parallelLimit != null && parallelLimit != current.parallelIntent() ? 1 : 0);
        if (changes == 0) {
            return ConfigurationResult.NO_CHANGE;
        }
        if (expectedRevision >= Long.MAX_VALUE - changes) {
            return ConfigurationResult.UNAVAILABLE;
        }
        var next = current;
        if (changeLock) {
            next = next.withLockedRecipe(lockedRecipe);
        }
        if (enabled != null) {
            next = next.withEnabled(enabled);
        }
        if (parallelLimit != null) {
            next = next.withParallelLimit(parallelLimit, upgradeRevision);
        }
        scheduler = scheduler.replace(next);
        configurationRevision++;
        threadSearchRevisions.put(threadId, ++searchRevision);
        host.threadChanged(threadId);
        host.markChanged();
        return ConfigurationResult.SUCCESS;
    }

    @Override
    public Either<List<ConfigurationData>, Component> captureConfiguration(ServerPlayer player) {
        var preset = copyPreset();
        if (preset.isEmpty() || !FactoryThreadConfigurationData.validMachine(host.machineId())) {
            return Either.right(ConfigurationData.feedback("unavailable"));
        }
        return Either.left(List.of(new FactoryThreadConfigurationData(host.machineId(), preset.get())));
    }

    @Override
    public Preparation prepareConfiguration(ServerPlayer player, ConfigurationSnapshot saved) {
        var factory = saved.find(FactoryThreadConfigurationData.TYPE).orElse(null);
        if (factory == null) {
            return Skip.INSTANCE;
        }
        long expected = revision();
        return new Exclusive(() -> {
            var result = pastePreset(factory.machine(), expected, factory.preset());
            if (result == ConfigurationResult.BUSY) {
                return ConfigurationData.feedback("busy");
            }
            if (!result.accepted()) {
                return Component.translatable("commands.mmcece.factory.result." + result.name().toLowerCase(Locale.ROOT));
            }
            return ConfigurationData.applied(factory);
        });
    }
}
