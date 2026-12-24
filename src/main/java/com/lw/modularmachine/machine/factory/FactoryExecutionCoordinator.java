package com.lw.modularmachine.machine.factory;

import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponent;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponentManager;
import com.lw.modularmachine.machine.controller.lifecycle.TickSubscription;
import com.lw.modularmachine.machine.factory.run.FactoryRunCoordinator;
import com.lw.modularmachine.machine.factory.thread.FactoryScheduler;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.ControllerMetrics;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;

import net.minecraft.server.level.ServerLevel;

/** Factory thread gates and the ordered upgrade, paid-run and search visit. */
public final class FactoryExecutionCoordinator implements MachineComponent {

    public interface Host {

        VerificationState verificationState();

        boolean persistentStateValid();

        RecipeCatalog catalog();

        void appearanceChanged();
    }

    private final FactoryThreadConfiguration threadConfiguration;
    private final FactoryUpgradeSources upgrades;
    private final FactoryRunCoordinator runCoordinator;
    private final FactorySearchCoordinator searchCoordinator;
    private final ControllerMetrics metrics;
    private final Host host;
    private FactoryScheduler checkedScheduler;
    private RecipeCatalog checkedCatalog;
    private VerificationState checkedVerification;
    private boolean checkedPersistentState;
    private int gateCursor;
    private int gatesRemaining;
    private TickSubscription searchTick;
    private TickSubscription threadTick;
    private long occupancy;
    private long configuration;
    private boolean formed;
    private boolean sourcesReady;
    private boolean signalPaused;

    public FactoryExecutionCoordinator(FactoryThreadConfiguration threadConfiguration, FactoryUpgradeSources upgrades, FactoryRunCoordinator runCoordinator, FactorySearchCoordinator searchCoordinator, ControllerMetrics metrics, Host host) {
        this.threadConfiguration = threadConfiguration;
        this.upgrades = upgrades;
        this.runCoordinator = runCoordinator;
        this.searchCoordinator = searchCoordinator;
        this.metrics = metrics;
        this.host = host;
    }

    @Override
    public void onMachineLoad(MachineComponentManager manager) {
        searchTick = manager.subscription(this, MachineComponentManager.Stage.SEARCH);
        threadTick = manager.subscription(this, MachineComponentManager.Stage.THREADS);
        searchCoordinator.onScheduleChanged(searchTick::wakeUp);
        onMachineRestored();
    }

    @Override
    public void onMachineRestored() {
        formed = false;
        sourcesReady = false;
        configuration = threadConfiguration.revision();
        occupancy = runCoordinator.occupancyRevision();
        threadTick.wakeUp();
        resetGates();
    }

    private void resetGates() {
        checkedScheduler = null;
        checkedCatalog = null;
        gatesRemaining = 0;
        searchCoordinator.invalidate();
    }

    @Override
    public void onMachineReload() {
        threadTick.wakeUp();
        resetGates();
    }

    @Override
    public void onStructureFormed() {
        if (formed) {
            // Revalidation can complete between two BE ticks. Discard old misses too.
            resetGates();
        }
        formed = true;
        threadTick.wakeUp();
        searchCoordinator.eligibilityChanged();
        searchTick.wakeUp();
    }

    @Override
    public void onContextInvalidated() {
        formed = false;
        sourcesReady = false;
        resetGates();
    }

    @Override
    public void onStructurePending() {
        onContextInvalidated();
    }

    @Override
    public void onStructureInvalidated() {
        onContextInvalidated();
    }

    @Override
    public void onMachineUnload() {
        formed = false;
        searchCoordinator.onScheduleChanged(null);
        searchTick = null;
        threadTick = null;
        resetGates();
    }

    private void observeAdmission() {
        long occupied = runCoordinator.occupancyRevision();
        long configured = threadConfiguration.revision();
        if (occupied != occupancy || configured != configuration) {
            occupancy = occupied;
            configuration = configured;
            threadTick.wakeUp();
            runCoordinator.admissionChanged();
            searchCoordinator.eligibilityChanged();
            host.appearanceChanged();
        }
    }

    public void advance(ServerLevel server, boolean powered) {
        long now = server.getGameTime();
        observeAdmission();
        if (threadTick.claim(now)) {
            threadConfiguration.initializeIfNeeded();
        }
        upgrades.refreshBindings(server);
        if (signalPaused != powered) {
            signalPaused = powered;
            host.appearanceChanged();
            if (powered) {
                // Retire unpaid work. Paid runs and pending outputs stay with their owners.
                searchCoordinator.invalidate();
            } else {
                runCoordinator.wakeOutputs();
                runCoordinator.admissionChanged();
                searchCoordinator.eligibilityChanged();
                searchTick.wakeUp();
            }
        }
        if (powered) {
            if (formed) {
                upgrades.refreshSnapshot();
            }
            return;
        }
        long tickStarted = System.nanoTime();
        if (runCoordinator.advance()) {
            metrics.recordTick(System.nanoTime() - tickStarted, server.getServer().getTickCount());
            observeAdmission();
            host.appearanceChanged();
        }
        if (searchTick == null) {
            return;
        }
        if (formed) {
            upgrades.refreshSnapshot();
        }
        var state = host.verificationState();
        if (!formed) {
            refreshGates(server, state == VerificationState.CONFIRMED ? VerificationState.PENDING : state, null, false);
            return;
        }
        if (sourcesReady != upgrades.valid()) {
            sourcesReady = upgrades.valid();
            resetGates();
            searchTick.wakeUp();
            host.appearanceChanged();
        }
        if (!sourcesReady || state != VerificationState.CONFIRMED) {
            return;
        }
        boolean due = searchTick.claim(now);
        if (!due && gatesRemaining == 0 && checkedScheduler == threadConfiguration.scheduler() && checkedPersistentState == host.persistentStateValid()) {
            return;
        }
        var catalog = due || checkedCatalog == null ? host.catalog() : checkedCatalog;
        boolean empty = catalog == null || catalog.recipes().size() == 0;
        refreshGates(server, state, catalog, empty);
        if (due) {
            searchCoordinator.advance(catalog, metrics, server.getServer().getTickCount());
            if (searchTick != null) {
                long next = searchCoordinator.nextSearchTick(now);
                // An unavailable catalog can be waiting for a live publication.
                searchTick.scheduleServerTick(catalog == null ? now + 5 : next);
                host.appearanceChanged();
            }
        }
    }

    private void refreshGates(ServerLevel server, VerificationState state, RecipeCatalog catalog, boolean empty) {
        var scheduler = threadConfiguration.scheduler();
        int size = scheduler.channels().size();
        boolean valid = host.persistentStateValid();
        if (checkedScheduler != scheduler || checkedVerification != state || checkedCatalog != catalog || checkedPersistentState != valid) {
            // An external change requires a fresh pass. Keep moving so frequently
            // changing paid threads cannot starve idle channels at the end of the list.
            gatesRemaining = size;
            gateCursor = size == 0 ? 0 : gateCursor % size;
            checkedScheduler = scheduler;
            checkedVerification = state;
            checkedCatalog = catalog;
            checkedPersistentState = valid;
        }
        if (gatesRemaining == 0) {
            return;
        }
        // A batch of published upgrades must not trigger an unbounded lock review on
        // the same tick.
        int count = Math.min(
                gatesRemaining,
                empty ? MachineConfig.FACTORY_THREADS_PER_TICK.get() : FactoryUpgradeSources.threadWorkLimit());
        var next = scheduler
                .updateStates(gateCursor, count, thread -> refreshGate(server, thread, state, valid, catalog, empty));
        threadConfiguration.publishRuntimeStates(next);
        if (next != scheduler) {
            // A search may have parked this row before its deferred gate was reviewed.
            if (!empty && state == VerificationState.CONFIRMED) {
                for (int offset = 0; offset < count; offset++) {
                    int index = (int) (((long) gateCursor + offset) % size);
                    var before = scheduler.channels().get(index);
                    var after = next.channels().get(index);
                    if (before.state() == FactoryThreadState.State.INVALID && after.state() != FactoryThreadState.State.INVALID) {
                        searchCoordinator.invalidateThread(after.threadId(), server.getGameTime());
                    }
                }
            }
            host.appearanceChanged();
        }
        checkedScheduler = next;
        gatesRemaining -= count;
        gateCursor = (gateCursor + count) % size;
    }

    private FactoryThreadState refreshGate(ServerLevel server, FactoryThreadState thread, VerificationState state, boolean valid, RecipeCatalog catalog, boolean waitingForRecipes) {
        if (state != VerificationState.CONFIRMED) {
            if (thread.state() == FactoryThreadState.State.RUNNING) {
                return thread;
            }
            if (state == VerificationState.PENDING) {
                return thread.withState(FactoryThreadState.State.WAITING, FactoryThreadState.Reason.STRUCTURE_PENDING);
            }
            var reason = valid ? FactoryThreadState.Reason.STRUCTURE_INVALID : FactoryThreadState.Reason.CONTROLLER_UNAVAILABLE;
            return thread.withState(FactoryThreadState.State.INVALID, reason);
        }
        if (thread.state() != FactoryThreadState.State.RUNNING && (thread.reason() == FactoryThreadState.Reason.STRUCTURE_PENDING || thread.reason() == FactoryThreadState.Reason.STRUCTURE_INVALID || thread.reason() == FactoryThreadState.Reason.CONTROLLER_UNAVAILABLE && (catalog != null || thread.state() != FactoryThreadState.State.WAITING))) {
            thread = thread.withState(FactoryThreadState.State.IDLE, FactoryThreadState.Reason.NONE);
        }
        boolean checkLock = thread.lockedRecipe() != null && catalog != null && thread.state() != FactoryThreadState.State.RUNNING;
        if ((!checkLock && !waitingForRecipes) || runCoordinator.hasRuns(thread.threadId())) {
            return thread;
        }
        if (checkLock) {
            var lock = MachineRecipeService
                    .recipeLockStatus(server.getServer(), thread.machineId(), thread.threadId(), thread.lockedRecipe());
            if (lock.reason() != null) {
                return thread.withState(FactoryThreadState.State.INVALID, lock.reason());
            }
            if (lock == FactoryThreadPreset.LockStatus.ALLOWED && thread.reason().lockFailure()) {
                thread = thread.withState(FactoryThreadState.State.IDLE, FactoryThreadState.Reason.NONE);
            }
        }
        if (waitingForRecipes && thread.enabled() && thread.state() != FactoryThreadState.State.INVALID) {
            var reason = catalog == null ? FactoryThreadState.Reason.CONTROLLER_UNAVAILABLE : FactoryThreadState.Reason.NO_RECIPE;
            return thread.withState(FactoryThreadState.State.WAITING, reason);
        }

        return thread;
    }
}
