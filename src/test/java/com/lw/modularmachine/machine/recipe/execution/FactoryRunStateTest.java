package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.run.FactoryRunState;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FactoryRunStateTest {

    private static FrozenRecipeRun run(int id) {
        var source = FrozenRecipeRunTest.valid();
        source.putUUID("run_id", new UUID(1, id));
        return FrozenRecipeRun.read(source);
    }

    @Test
    void failedAdmissionReleasesStartAndSuccessfulAdmissionFreezesItsLimit() {
        var host = new Host();
        host.failLimit = true;
        assertFalse(host.runs.beginRunStart("a"));
        assertTrue(host.runs.startingThreads().isEmpty());
        host.failLimit = false;
        assertTrue(host.runs.beginRunStart("a"));
        assertFalse(host.runs.beginRunStart("a"));
        host.limit = 1;
        var batch = List.of(run(1), run(2));
        host.runs.installRuns("a", batch);
        host.runs.finishRunStart("a", true);
        assertEquals(batch, host.runs.runSet("a").runs());
        assertFalse(host.runs.beginRunStart("a"));
        assertTrue(host.runs.startingThreads().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> host.runs.view().clear());
    }

    @Test
    void installedBatchMustRespectTheThreadCeilingEvenWhenMoreCapacityIsAvailable() {
        var host = new Host();
        host.limit = 128;
        assertTrue(host.runs.beginRunStart("a"));
        assertThrows(IllegalArgumentException.class, () -> host.runs.installRuns("a", List.of(run(1), run(2), run(3))));
        assertTrue(host.runs.runSet("a").isEmpty());
        host.runs.finishRunStart("a", false);
    }

    @Test
    void rejectedInstallRetainsAnEmptyPaidSetAndReleasesOnResolve() {
        var host = new Host();
        assertTrue(host.runs.beginRunStart("a"));
        assertThrows(IllegalArgumentException.class, () -> host.runs.installRuns("a", List.of(run(1), run(2), run(3))));
        host.recipeAllowed = false;
        assertThrows(IllegalStateException.class, () -> host.runs.installRun("a", run(1)));
        assertTrue(host.runs.runSet("a").runs().isEmpty());
        host.runs.finishRunStart("a", false);
        assertTrue(host.runs.startingThreads().isEmpty());
    }

    @Test
    void replacementAndRemovalRequireTheExactPaidIdentity() {
        var host = new Host();
        var first = run(1);
        assertTrue(host.runs.beginRunStart("a"));
        host.runs.installRun("a", first);
        host.runs.finishRunStart("a", true);
        var original = host.runs.runSet("a");
        var advanced = first.advanced(1);
        assertTrue(host.runs.replaceRunIfSame("a", first, advanced));
        assertFalse(host.runs.removeRunIfSame("a", first));
        assertFalse(host.runs.removeRunSetIfSame("a", original));
        assertTrue(host.runs.removeRunIfSame("a", advanced));
        assertTrue(host.runs.view().isEmpty());
    }

    @Test
    void failureDecisionsReplaceOneWholeBatchAndRejectItsOldReference() {
        var host = new Host();
        var first = run(1);
        var second = run(2);
        assertTrue(host.runs.beginRunStart("a"));
        host.runs.installRuns("a", List.of(first, second));
        host.runs.finishRunStart("a", true);
        var original = host.runs.runSet("a");
        assertTrue(host.runs.applyRunFailureDecisionsIfSame("a", original, Map.of(), Set.of(first.runId())));
        assertEquals(List.of(second), host.runs.runSet("a").runs());
        assertFalse(host.runs.applyRunFailureDecisionsIfSame("a", original, Map.of(), Set.of(second.runId())));
        assertTrue(host.runs.applyRunFailureDecisionsIfSame("a", host.runs.runSet("a"), Map.of(), Set.of(second.runId())));
        assertTrue(host.runs.view().isEmpty());
    }

    @Test
    void everyValidRunRemovalPathPreservesRejectedEntriesAndBlocksNewStarts() {
        for (int removal = 0; removal < 3; removal++) {
            var host = new Host();
            var invalid = run(2).save();
            invalid.putInt("schema", 99);
            var rejected = entry(invalid);
            rejected.putString("paid_marker", "keep original");
            var entries = new ListTag();
            entries.add(entry(run(1).save()));
            entries.add(rejected);
            host.runs.load(saved(Map.of("a", entries)), null);
            var set = host.runs.runSet("a");
            assertEquals(1, set.runs().size());
            assertEquals(1, host.runs.rejectedRunCount());
            switch (removal) {
                case 0 -> assertTrue(host.runs.removeRunIfSame("a", set.runs().getFirst()));
                case 1 -> assertTrue(host.runs.removeRunSetIfSame("a", set));
                case 2 -> assertTrue(
                        host.runs.applyRunFailureDecisionsIfSame("a", set, Map.of(), Set.of(set.runs().getFirst().runId())));
                default -> throw new AssertionError("Unknown removal path");
            }
            assertTrue(host.runs.runSet("a").runs().isEmpty());
            assertTrue(host.runs.runSet("a").hasRejectedEntries());
            assertFalse(host.runs.view().isEmpty());
            assertFalse(host.runs.beginRunStart("a"));
            assertThrows(IllegalStateException.class, () -> host.threads.replaceThreads(List.of()));
            var persisted = new CompoundTag();
            host.runs.save(persisted);
            assertEquals(
                    rejected,
                    persisted.getList("runs", Tag.TAG_COMPOUND).getCompound(0).getList("set", Tag.TAG_COMPOUND).getCompound(0));
            host.runs.load(persisted, null);
            assertEquals(rejected, host.runs.runSet("a").rejectedEntries().getFirst().payload());
            assertEquals(FactoryThreadState.State.INVALID, host.threads.scheduler().channel("a").state());
            assertEquals(FactoryThreadState.Reason.CHECK_ERROR, host.threads.scheduler().channel("a").reason());
        }
    }

    @Test
    void replacementBatchCannotDropTheOwnersRejectedEntries() {
        var host = new Host();
        var invalid = run(2).save();
        invalid.putInt("schema", 99);
        var entries = new ListTag();
        entries.add(entry(run(1).save()));
        entries.add(entry(invalid));
        host.runs.load(saved(Map.of("a", entries)), null);
        var expected = host.runs.runSet("a");
        var advanced = expected.runs().getFirst().advanced(1);

        assertTrue(host.runs.replaceRunSetIfSame("a", expected, FactoryRunSet.ofRuns(List.of(advanced))));
        assertEquals(List.of(advanced), host.runs.runSet("a").runs());
        assertEquals(entry(invalid), host.runs.runSet("a").rejectedEntries().getFirst().payload());
        assertFalse(host.runs.replaceRunSetIfSame("a", expected, FactoryRunSet.empty()));
    }

    @Test
    void duplicateRunUuidsAcrossThreadsQuarantineAllAliasesAndRestoreUnrelatedRuns() {
        var host = new Host();
        host.threads.replaceThreads(List.of(thread("a"), thread("b"), thread("c")));
        var duplicate = new ListTag();
        duplicate.add(entry(run(1).save()));
        var independent = new ListTag();
        independent.add(entry(run(3).save()));

        host.runs.load(saved(Map.of("a", duplicate, "b", duplicate.copy(), "c", independent)), null);

        assertTrue(host.runs.runSet("a").runs().isEmpty());
        assertTrue(host.runs.runSet("b").runs().isEmpty());
        assertEquals(2, host.runs.rejectedRunCount());
        assertEquals(new UUID(1, 3), host.runs.runSet("c").runs().getFirst().runId());
        assertFalse(host.runs.beginRunStart("a"));
        assertFalse(host.runs.beginRunStart("b"));
        assertEquals(FactoryThreadState.State.RUNNING, host.threads.scheduler().channel("c").state());
    }

    @Test
    void invalidThreadDirectoryDoesNotPartiallyReplaceCurrentPaidState() {
        var host = new Host();
        assertTrue(host.runs.beginRunStart("a"));
        host.runs.installRun("a", run(1));
        host.runs.finishRunStart("a", true);
        var original = host.runs.runSet("a");
        var entries = new ListTag();
        entries.add(entry(run(2).save()));

        assertThrows(IllegalArgumentException.class, () -> host.runs.load(saved(Map.of("missing", entries)), null));
        assertSame(original, host.runs.runSet("a"));
        assertEquals(0, host.runs.rejectedRunCount());
    }

    @Test
    void aNestedRunForAnotherMachineIsPreservedWithoutExecutingIt() {
        var host = new Host();
        var foreign = run(2).save();
        foreign.putString("machine", "mmcece:other");
        foreign.getCompound("definition").putString("machine", "mmcece:other");
        var entries = new ListTag();
        entries.add(entry(run(1).save()));
        entries.add(entry(foreign));

        host.runs.load(saved(Map.of("a", entries)), null);

        assertEquals(List.of(new UUID(1, 1)), host.runs.runSet("a").runs().stream().map(FrozenRecipeRun::runId).toList());
        assertEquals(entry(foreign), host.runs.runSet("a").rejectedEntries().getFirst().payload());
    }

    private static FactoryThreadState thread(String id) {
        return new FactoryThreadState(
                id,
                ResourceLocation.parse("mmcece:test"),
                null,
                true,
                0,
                1,
                0,
                FactoryThreadState.State.IDLE,
                FactoryThreadState.Reason.NONE,
                0,
                UpgradeSnapshot.identity(0));
    }

    private static CompoundTag entry(CompoundTag run) {
        var entry = new CompoundTag();
        entry.put("run", run);
        return entry;
    }

    private static CompoundTag saved(Map<String, ListTag> sets) {
        var root = new CompoundTag();
        var entries = new ListTag();
        sets.forEach((thread, set) -> {
            var entry = new CompoundTag();
            entry.putString("thread", thread);
            entry.put("set", set);
            entries.add(entry);
        });
        root.put("runs", entries);
        return root;
    }

    private static final class Host implements FactoryThreadConfiguration.Host, FactoryRunState.Host {

        final FactoryThreadConfiguration threads = new FactoryThreadConfiguration(this);
        final FactoryRunState runs = new FactoryRunState(threads, this);
        int limit = 2;
        boolean failLimit;
        boolean recipeAllowed = true;

        Host() {
            threads.replaceThreads(
                    List.of(
                            new FactoryThreadState(
                                    "a",
                                    machineId(),
                                    null,
                                    true,
                                    0,
                                    2,
                                    0,
                                    FactoryThreadState.State.IDLE,
                                    FactoryThreadState.Reason.NONE,
                                    0,
                                    UpgradeSnapshot.identity(0))));
        }

        @Override
        public void requireThread() {}

        @Override
        public void requireUpdateThread() {}

        @Override
        public void requireLoadAllowed() {}

        @Override
        public void refreshUpgrades() {}

        @Override
        public boolean validSources() {
            return true;
        }

        @Override
        public boolean startAllowed(String threadId) {
            return true;
        }

        @Override
        public boolean upgradesMatch(FactoryThreadState thread) {
            return true;
        }

        @Override
        public int parallelLimit(String threadId) {
            if (failLimit) {
                throw new IllegalStateException("Unavailable hardware");
            }
            return limit;
        }

        @Override
        public boolean recipeAllowed(String threadId, ResourceLocation recipeId, RecipeExecutionOptions options) {
            return recipeAllowed;
        }

        @Override
        public boolean persistentStateValid() {
            return true;
        }

        @Override
        public boolean current() {
            return true;
        }

        @Override
        public boolean dispatching() {
            return false;
        }

        @Override
        public ResourceLocation machineId() {
            return ResourceLocation.parse("mmcece:test");
        }

        @Override
        public boolean acceptsMachine(ResourceLocation machine) {
            return machineId().equals(machine);
        }

        @Override
        public void bindMachine(ResourceLocation machine) {
            throw new AssertionError("Unexpected bind");
        }

        @Override
        public boolean hasPaidRuns() {
            return !runs.view().isEmpty();
        }

        @Override
        public boolean hasPaidRuns(String threadId) {
            return !runs.runSet(threadId).isEmpty();
        }

        @Override
        public boolean hasStartingThreads() {
            return !runs.startingThreads().isEmpty();
        }

        @Override
        public boolean threadBusy(String threadId) {
            return hasPaidRuns(threadId) || runs.startingThreads().contains(threadId);
        }

        @Override
        public int maximumThreads() {
            return 10;
        }

        @Override
        public FactoryThreadPreset.LockStatus recipeLockStatus(ResourceLocation machine, String threadId, ResourceLocation recipe) {
            return FactoryThreadPreset.LockStatus.ALLOWED;
        }

        @Override
        public void beforeInstall() {}

        @Override
        public void installed() {}

        @Override
        public void threadChanged(String threadId) {}

        @Override
        public void markChanged() {}
    }
}
