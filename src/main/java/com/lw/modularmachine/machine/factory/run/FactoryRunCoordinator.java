package com.lw.modularmachine.machine.factory.run;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents.Type;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponent;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponentManager;
import com.lw.modularmachine.machine.controller.lifecycle.TickSubscription;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.execution.FactoryOutputEngine;
import com.lw.modularmachine.machine.recipe.execution.FactoryRunResourceResult;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.recipe.execution.RecipeRunEngine;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Advances the factory's paid batches before new searches, sharing existing
 * resource committers.
 */
public final class FactoryRunCoordinator implements MachineComponent {

    private final FactoryThreadConfiguration threadConfiguration;
    private final FactoryRunState runState;
    private final Host host;
    private final FactoryOutputEngine outputEngine = new FactoryOutputEngine();

    private record OutputRetry(FactoryRunSet batch, long after) {}

    private final Map<String, OutputRetry> outputRetries = new HashMap<>();
    private List<String> activeThreads = List.of();
    private boolean refreshThreads = true;
    private long nextOutputCheck = Long.MAX_VALUE;
    private TickSubscription runTick;
    private long outputChanges;
    private boolean formed;

    private record FailureKey(String thread, ResourceLocation recipe, String stage, Class<?> type) {}

    private record Report(long tick, long suppressed) {}

    private final LinkedHashMap<FailureKey, Report> failures = new LinkedHashMap<>();

    public void warnFailure(String threadId, String stage, BlockPos position, RuntimeException failure) {
        var runs = runState.runSet(threadId).runs();
        var key = new FailureKey(threadId, runs.isEmpty() ? null : runs.getFirst().recipeId(), stage, failure.getClass());
        long tick = host.gameTime();
        var prior = failures.get(key);
        if (prior != null && tick >= prior.tick() && tick - prior.tick() < 200) {
            failures.put(key, new Report(prior.tick(), prior.suppressed() + 1));
            return;
        }
        if (prior == null && failures.size() >= 128) {
            failures.pollFirstEntry();
        }
        failures.put(key, new Report(tick, 0));
        ModularMachine.LOGGER.warn(
                "Factory {} failed at {} thread {} recipe {} ({} repeats suppressed)",
                stage,
                position,
                threadId,
                key.recipe(),
                prior == null ? 0 : prior.suppressed(),
                failure);
    }

    public interface Host {

        boolean confirmed();

        HolderLookup.Provider registries();

        long gameTime();

        boolean bindingsCurrent(FrozenRecipeRun run);

        boolean mayHaveUpgradeTickWork();

        boolean completionOutputsReady(List<FrozenRecipeRun> runs);

        default boolean beforeTick(String threadId, List<FrozenRecipeRun> runs) {
            return true;
        }

        FactoryRunResourceResult tickParallel(String threadId, FactoryRunSet set);

        FactoryRunResourceResult tickSingle(String threadId, FrozenRecipeRun run);

        FactoryOutputEngine.Result advanceOutput(FactoryOutputEngine engine, String threadId, FactoryRunSet set);

        void advanced(String threadId, List<FrozenRecipeRun> before, List<FrozenRecipeRun> after);

        void markChanged();
    }

    public FactoryRunCoordinator(FactoryThreadConfiguration threads, FactoryRunState runs, Host host) {
        threadConfiguration = Objects.requireNonNull(threads, "threads");
        runState = Objects.requireNonNull(runs, "runs");
        this.host = Objects.requireNonNull(host, "host");
    }

    /**
     * Keep per-tick attempt fences across same-instance reload and topology
     * changes.
     */
    public void invalidateOutput() {
        resetWaits();
        outputEngine.invalidate();
    }

    @Override
    public void onMachineLoad(MachineComponentManager manager) {
        runTick = manager.subscription(this, MachineComponentManager.Stage.RUN);
    }

    @Override
    public void onContextInvalidated() {
        formed = false;
        invalidateOutput();
    }

    @Override
    public void onStructureFormed() {
        formed = true;
        resetWaits();
        admissionChanged();
    }

    @Override
    public void onStructurePending() {
        runTick.unsubscribe();
        onContextInvalidated();
    }

    @Override
    public void onStructureInvalidated() {
        onStructurePending();
    }

    @Override
    public void onMachineReload() {
        invalidateOutput();
        admissionChanged();
    }

    public long occupancyRevision() {
        return runState.occupancyRevision();
    }

    private void resetWaits() {
        outputChanges++;
        outputRetries.clear();
        activeThreads = List.of();
        refreshThreads = true;
        nextOutputCheck = Long.MAX_VALUE;
    }

    public void wakeOutputs() {
        if (outputRetries.isEmpty()) {
            outputChanges++;
            return;
        }
        resetWaits();
        admissionChanged();
    }

    /**
     * A different thread may have finished. Keep waits tied to the original paid
     * set.
     */
    public void admissionChanged() {
        refreshThreads = true;
        if (runTick != null && !runState.view().isEmpty()) {
            runTick.wakeUp();
        }
    }

    @Override
    public void onMachineUnload() {
        formed = false;
        runTick = null;
        resetWaits();
        outputEngine.clear();
        failures.clear();
    }

    public FactoryOutputEngine.Result advanceOutput(String threadId, FactoryRunSet set) {
        return host.advanceOutput(outputEngine, threadId, set);
    }

    public boolean hasRuns(String threadId) {
        return !runState.runSet(threadId).isEmpty();
    }

    private void refreshActiveThreads(long now) {
        nextOutputCheck = Long.MAX_VALUE;
        outputRetries.entrySet().removeIf(
                entry -> entry.getValue().after() <= now || entry.getValue().batch() != runState.runSet(entry.getKey()));
        var active = new ArrayList<String>();
        // Retain the authoritative map's order, including after inserts and rehashes.
        for (var id : runState.view().keySet()) {
            var thread = threadConfiguration.scheduler().channel(id);
            if (thread == null || !thread.enabled()) {
                continue;
            }
            var retry = outputRetries.get(id);
            if (retry == null) {
                active.add(id);
            } else {
                nextOutputCheck = Math.min(nextOutputCheck, retry.after());
            }
        }
        activeThreads = active;
        refreshThreads = false;
    }

    /** Only active channels enter this tick's immutable visit snapshot. */
    public boolean advance() {
        long now = host.gameTime();
        if (!formed || !runTick.claim(now)) {
            return false;
        }
        if (!host.confirmed()) {
            runTick.wakeUp();
            return false;
        }
        if (refreshThreads || now >= nextOutputCheck) {
            refreshActiveThreads(now);
        }
        boolean continuing = false;
        // Capture values too. A commit can replace the live map entry.
        var visits = activeThreads.stream().map(id -> Map.entry(id, runState.runSet(id))).toList();
        for (var entry : visits) {
            advanceThread(entry);
            if (!formed || runTick == null) {
                return true;
            }
            String id = entry.getKey();
            if (!runState.runSet(id).runs().isEmpty() && !outputRetries.containsKey(id)) {
                continuing = true;
            } else {
                refreshThreads = true;
            }
        }
        runTick.scheduleServerTick(continuing ? now + 1 : nextOutputCheck);
        return true;
    }

    private void advanceThread(Map.Entry<String, FactoryRunSet> entry) {
        String threadId = entry.getKey();
        var thread = threadConfiguration.scheduler().channel(threadId);
        if (thread == null || !thread.enabled()) {
            return;
        }
        if (entry.getValue().runs().isEmpty()) {
            if (entry.getValue().hasRejectedEntries()) {
                threadConfiguration
                        .updateThreadState(threadId, FactoryThreadState.State.INVALID, FactoryThreadState.Reason.CHECK_ERROR);
            }
            return;
        }
        if (entry.getValue().allPendingOutput()) {
            advancePendingOutput(threadId, entry.getValue());
            return;
        }
        var expected = entry.getValue();
        var active = expected.runs().stream()
                .filter(run -> !run.pendingOutput() && run.lastProgressTick() < host.gameTime()).toList();
        if (!active.isEmpty() && (!host.beforeTick(threadId, active) || runState.runSet(threadId) != expected)) {
            threadConfiguration
                    .updateThreadState(thread.threadId(), FactoryThreadState.State.WAITING, FactoryThreadState.Reason.NONE);
            return;
        }
        if (!active.isEmpty() && !host.completionOutputsReady(active)) {
            threadConfiguration.updateThreadState(
                    thread.threadId(),
                    FactoryThreadState.State.WAITING,
                    FactoryThreadState.Reason.RESOURCE_PLANNING);
            return;
        }
        if (entry.getValue().runs().size() > 1 && entry.getValue().runs().stream().anyMatch(
                run -> run.energyPerTick() > 0 || run.energyOutputPerTick() > 0 || !run.fluidPerTick(host.registries()).isEmpty() || RecipeResourceExecutionRegistry.hasTickResources(run, host.registries())) || host.mayHaveUpgradeTickWork()) {
            var result = host.tickParallel(threadId, entry.getValue());
            var status = FactoryRunStatus.from(result);
            threadConfiguration.updateThreadState(thread.threadId(), status.state(), status.reason());
            if (result == FactoryRunResourceResult.ADVANCED) {
                advancePendingOutput(threadId, runState.runSet(threadId));
            }
            return;
        }
        advanceRuns(threadId, thread, entry);
    }

    private void advanceRuns(String threadId, FactoryThreadState thread, Map.Entry<String, FactoryRunSet> entry) {
        FactoryThreadState.State threadState = FactoryThreadState.State.RUNNING;
        FactoryThreadState.Reason threadReason = FactoryThreadState.Reason.NONE;
        var replacements = new HashMap<UUID, FrozenRecipeRun>();
        for (var run : entry.getValue().runs()) {
            if (run.pendingOutput()) {
                continue;
            }
            if (run.energyPerTick() > 0 || run.energyOutputPerTick() > 0 || !run.fluidPerTick(host.registries()).isEmpty() || RecipeResourceExecutionRegistry.hasTickResources(run, host.registries())) {
                var result = host.tickSingle(threadId, run);
                if (result != FactoryRunResourceResult.ADVANCED) {
                    var status = FactoryRunStatus.from(result);
                    threadState = status.state();
                    threadReason = status.reason();
                }
                continue;
            }
            if (!host.bindingsCurrent(run)) {
                threadState = FactoryThreadState.State.WAITING;
                threadReason = FactoryThreadState.Reason.STALE_RESOURCES;
                break;
            }
            var advanced = run.advanced(host.gameTime());
            if (advanced == run) {
                continue;
            }
            if (advanced.progress() == advanced.duration()) {
                advanced = advanced.finished();
                threadState = FactoryThreadState.State.WAITING;
                threadReason = FactoryThreadState.Reason.OUTPUT_PLANNING;
            }
            replacements.put(run.runId(), advanced);
        }
        if (threadReason == FactoryThreadState.Reason.STALE_RESOURCES) {
            // All free-run replacements are still private; reject the whole batch.
            threadConfiguration.updateThreadState(thread.threadId(), threadState, threadReason);
            return;
        }
        if (!replacements.isEmpty()) {
            var updated = entry.getValue().replaceAll(replacements);
            if (runState.replaceRunSetIfSame(threadId, entry.getValue(), updated)) {
                host.markChanged();
                if (RecipeLifecyclePublisher.hasListeners(Type.TICK)) {
                    var before = entry.getValue().runs().stream().filter(run -> replacements.containsKey(run.runId())).toList();
                    var after = before.stream().map(run -> replacements.get(run.runId())).toList();
                    host.advanced(threadId, before, after);
                }
            } else {
                threadState = FactoryThreadState.State.WAITING;
                threadReason = FactoryThreadState.Reason.STALE_RESOURCES;
            }
        }
        if (runState.runSet(threadId).runs().isEmpty()) {
            boolean rejected = runState.runSet(threadId).hasRejectedEntries();
            threadState = rejected ? FactoryThreadState.State.INVALID : FactoryThreadState.State.IDLE;
            threadReason = rejected ? FactoryThreadState.Reason.CHECK_ERROR : FactoryThreadState.Reason.NONE;
        }
        var currentSet = runState.runSet(threadId);
        if (currentSet.allPendingOutput()) {
            advancePendingOutput(threadId, currentSet);
            return;
        }
        threadConfiguration.updateThreadState(threadId, threadState, threadReason);
    }

    private void advancePendingOutput(String threadId, FactoryRunSet completed) {
        var thread = threadConfiguration.scheduler().channel(threadId);
        if (thread == null || completed == null || !completed.allPendingOutput()) {
            return;
        }
        long observed = outputChanges;
        var result = advanceOutput(threadId, completed);
        if (result == FactoryOutputEngine.Result.BLOCKED && observed == outputChanges && outputEngine.waitingForSpace(threadId, completed)) {
            long after = host.gameTime() + RecipeRunEngine.OUTPUT_RECHECK_TICKS;
            outputRetries.put(threadId, new OutputRetry(completed, after));
            nextOutputCheck = Math.min(nextOutputCheck, after);
        }
        switch (result) {
            case PLANNING -> threadConfiguration.updateThreadState(
                    thread.threadId(),
                    FactoryThreadState.State.WAITING,
                    FactoryThreadState.Reason.OUTPUT_PLANNING);
            case BLOCKED -> threadConfiguration.updateThreadState(
                    thread.threadId(),
                    FactoryThreadState.State.BLOCKED,
                    FactoryThreadState.Reason.OUTPUT_BLOCKED);
            case STALE -> threadConfiguration.updateThreadState(
                    thread.threadId(),
                    FactoryThreadState.State.WAITING,
                    FactoryThreadState.Reason.STALE_RESOURCES);
            case COMMITTED -> {
                boolean rejected = runState.runSet(threadId).hasRejectedEntries();
                threadConfiguration.updateThreadState(
                        thread.threadId(),
                        rejected ? FactoryThreadState.State.INVALID : FactoryThreadState.State.IDLE,
                        rejected ? FactoryThreadState.Reason.CHECK_ERROR : FactoryThreadState.Reason.NONE);
            }
            case UPGRADE_PENDING -> threadConfiguration.updateThreadState(
                    thread.threadId(),
                    FactoryThreadState.State.WAITING,
                    FactoryThreadState.Reason.UPGRADE_DATA_PENDING);
            case WAITING_UPGRADE -> threadConfiguration.updateThreadState(
                    thread.threadId(),
                    FactoryThreadState.State.WAITING,
                    FactoryThreadState.Reason.WAITING_UPGRADE_COST);
            case UPGRADE_ERROR -> threadConfiguration.updateThreadState(
                    thread.threadId(),
                    FactoryThreadState.State.WAITING,
                    FactoryThreadState.Reason.UPGRADE_ERROR);
        }
    }
}
