package com.lw.modularmachine.machine.factory.run;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionHost;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Authoritative paid batches and in-flight start admission for one factory. */
public final class FactoryRunState implements RecipeExecutionHost.FactoryRuns {

    private final FactoryThreadConfiguration threadConfiguration;
    private final Host host;
    private long occupancyRevision;

    private final Map<String, FactoryRunSet> runSets = new HashMap<>();
    private final Map<String, FactoryRunSet> view = Collections.unmodifiableMap(runSets);
    private final Set<String> startingThreads = new HashSet<>();
    private final Set<String> startingView = Collections.unmodifiableSet(startingThreads);
    private final Map<String, Integer> parallelAdmissionLimits = new HashMap<>();

    public interface Host {

        void requireThread();

        void requireLoadAllowed();

        void refreshUpgrades();

        boolean validSources();

        boolean startAllowed(String threadId);

        boolean upgradesMatch(FactoryThreadState thread);

        int parallelLimit(String threadId);

        boolean recipeAllowed(String threadId, ResourceLocation recipeId, RecipeExecutionOptions options);
    }

    public FactoryRunState(FactoryThreadConfiguration threadConfiguration, Host host) {
        this.threadConfiguration = Objects.requireNonNull(threadConfiguration, "threadConfiguration");
        this.host = Objects.requireNonNull(host, "host");
    }

    /**
     * Main-thread live view retaining the original iteration order. Batch values
     * are immutable, but entries reflect replacements in the backing map.
     */
    public Map<String, FactoryRunSet> view() {
        return view;
    }

    /**
     * A scheduling hint only. No callbacks from inside a lease or before resolve.
     */
    public long occupancyRevision() {
        return occupancyRevision;
    }

    public Set<String> startingThreads() {
        return startingView;
    }

    public FactoryRunSet runSet(String threadId) {
        return runSets.getOrDefault(threadId, FactoryRunSet.empty());
    }

    public long rejectedRunCount() {
        return runSets.values().stream().mapToLong(set -> set.rejectedEntries().size()).sum();
    }

    public void clearRuns() {
        runSets.clear();
        occupancyRevision++;
    }

    public void clearStarts() {
        startingThreads.clear();
        parallelAdmissionLimits.clear();
    }

    public boolean beginRunStart(String threadId) {
        if (UpgradeLifecyclePublisher.isDispatchingAny()) {
            return false;
        }
        host.refreshUpgrades();
        var thread = threadConfiguration.scheduler().channel(threadId);
        if (!host.validSources() || thread == null || !host.startAllowed(threadId) || !host.upgradesMatch(thread) || !runSet(threadId).isEmpty() || !startingThreads.add(threadId)) {
            return false;
        }
        try {
            parallelAdmissionLimits.put(threadId, host.parallelLimit(threadId));
        } catch (RuntimeException unavailable) {
            startingThreads.remove(threadId);
            parallelAdmissionLimits.remove(threadId);
            return false;
        }
        return true;
    }

    public void installRun(String threadId, FrozenRecipeRun run) {
        installRuns(threadId, List.of(run));
    }

    public void installRuns(String threadId, List<FrozenRecipeRun> runs) {
        if (!startingThreads.contains(threadId) || !host.startAllowed(threadId) || runs == null || runs.isEmpty()) {
            throw new IllegalStateException("Invalid factory run installation");
        }
        if (runs.stream().anyMatch(run -> !host.recipeAllowed(threadId, run.recipeId(), run.executionOptions()))) {
            throw new IllegalStateException("Recipe factory thread admission changed before installation");
        }
        var thread = threadConfiguration.scheduler().requireChannel(threadId);
        if (runs.size() > Math.min(thread.parallelIntent(), parallelAdmissionLimits.getOrDefault(threadId, 0))) {
            throw new IllegalArgumentException("Batch exceeds current factory thread parallel limit");
        }
        runSets.put(threadId, runSets.getOrDefault(threadId, FactoryRunSet.empty()).addAll(runs));
        occupancyRevision++;
    }

    public void finishRunStart(String threadId, boolean committed) {
        startingThreads.remove(threadId);
        parallelAdmissionLimits.remove(threadId);
    }

    public boolean removeRunIfSame(String threadId, FrozenRecipeRun expected) {
        host.requireThread();
        if (UpgradeLifecyclePublisher.isDispatchingAny()) {
            return false;
        }
        var set = runSets.get(threadId);
        if (set == null || set.find(expected.runId()).orElse(null) != expected) {
            return false;
        }
        runSets.put(threadId, set.remove(expected.runId()));
        if (runSets.get(threadId).isEmpty()) {
            runSets.remove(threadId);
            occupancyRevision++;
        }
        return true;
    }

    public boolean replaceRunIfSame(String threadId, FrozenRecipeRun expected, FrozenRecipeRun replacement) {
        host.requireThread();
        if (UpgradeLifecyclePublisher.isDispatchingAny()) {
            return false;
        }
        var set = runSets.get(threadId);
        if (set == null || replacement == null || set.find(expected.runId()).orElse(null) != expected) {
            return false;
        }
        runSets.put(threadId, set.replace(replacement));
        return true;
    }

    public boolean removeRunSetIfSame(String threadId, FactoryRunSet expected) {
        host.requireThread();
        if (UpgradeLifecyclePublisher.isDispatchingAny()) {
            return false;
        }
        if (expected == null || runSets.get(threadId) != expected) {
            return false;
        }
        var retained = expected.withoutRuns();
        if (retained.isEmpty()) {
            runSets.remove(threadId);
            occupancyRevision++;
        } else {
            runSets.put(threadId, retained);
        }
        return true;
    }

    public boolean replaceRunSetIfSame(String threadId, FactoryRunSet expected, FactoryRunSet replacement) {
        host.requireThread();
        if (UpgradeLifecyclePublisher.isDispatchingAny()) {
            return false;
        }
        if (expected == null || runSets.get(threadId) != expected || replacement == null) {
            return false;
        }
        runSets.put(threadId, replacement.withRejectedEntries(expected.rejectedEntries()));
        return true;
    }

    public boolean applyRunFailureDecisionsIfSame(String threadId, FactoryRunSet expected, Map<UUID, FrozenRecipeRun> replacements, Set<UUID> discarded) {
        host.requireThread();
        if (UpgradeLifecyclePublisher.isDispatchingAny() || runSets.get(threadId) != expected) {
            return false;
        }
        FactoryRunSet replacement = expected.applyFailureDecisions(replacements, discarded);
        if (replacement == expected) {
            return false;
        }
        if (replacement.isEmpty()) {
            runSets.remove(threadId);
            occupancyRevision++;
        } else {
            runSets.put(threadId, replacement);
        }

        return true;
    }

    public void save(CompoundTag tag) {
        var savedRuns = new ListTag();
        for (var entry : runSets.entrySet()) {
            var saved = new CompoundTag();
            saved.putString("thread", entry.getKey());
            saved.put("set", FactoryRunSetCodec.write(entry.getValue()));
            savedRuns.add(saved);
        }
        tag.put("runs", savedRuns);
    }

    public void load(CompoundTag tag, HolderLookup.Provider registries) {
        host.requireLoadAllowed();
        var loaded = threadConfiguration.scheduler().channels();
        if (!(tag.get("runs") instanceof ListTag runsTag) || !runsTag.isEmpty() && runsTag.getElementType() != Tag.TAG_COMPOUND) {
            throw new IllegalArgumentException("Invalid factory run list type");
        }
        ListTag savedRuns = runsTag;
        if (savedRuns.size() > loaded.size()) {
            throw new IllegalArgumentException("Too many factory thread run entries");
        }
        if (!threadConfiguration.initialized() && (!loaded.isEmpty() || !savedRuns.isEmpty())) {
            throw new IllegalArgumentException("Uninitialized factory contains threads or paid runs");
        }
        var entries = new LinkedHashMap<String, ListTag>();
        var ids = new HashSet<UUID>();
        var duplicates = new HashSet<UUID>();
        for (int i = 0; i < savedRuns.size(); i++) {
            var saved = savedRuns.getCompound(i);
            if (!saved.contains("thread", Tag.TAG_STRING) || !saved.contains("set", Tag.TAG_LIST)) {
                throw new IllegalArgumentException("Invalid factory run entry");
            }
            String threadId = saved.getString("thread");
            var setTag = (ListTag) saved.get("set");
            if (entries.putIfAbsent(threadId, setTag) != null) {
                throw new IllegalArgumentException("Duplicate factory run thread");
            }
            if (threadConfiguration.scheduler().channel(threadId) == null) {
                throw new IllegalArgumentException("Run refers to missing factory thread");
            }
            if (setTag.isEmpty()) {
                throw new IllegalArgumentException("Empty factory run set entry");
            }
            FactoryRunSetCodec.collectRunIds(setTag, ids, duplicates);
        }
        // Validate the complete thread directory before making any accepted run live.
        var recovered = new HashMap<String, FactoryRunSet>();
        for (var entry : entries.entrySet()) {
            var thread = threadConfiguration.scheduler().channel(entry.getKey());
            recovered
                    .put(entry.getKey(), FactoryRunSetCodec.read(entry.getValue(), registries, thread.machineId(), duplicates));
        }
        runSets.clear();
        runSets.putAll(recovered);
        occupancyRevision++;
        for (var entry : recovered.entrySet()) {
            if (entry.getValue().runs().isEmpty()) {
                threadConfiguration
                        .updateThreadState(entry.getKey(), FactoryThreadState.State.INVALID, FactoryThreadState.Reason.CHECK_ERROR);
            } else {
                threadConfiguration.restoreRunningThread(entry.getKey());
            }
        }
    }
}
