package com.lw.modularmachine.machine.factory.thread;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.Change;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.ConfigurationResult;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionDefaults;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FactoryThreadConfigurationTest {

    private static final ResourceLocation MACHINE = ResourceLocation.fromNamespaceAndPath("mmcece", "configuration_test");

    @Test
    void visitsPersistOnlyTheFinalRoundPosition() {
        var host = new Host();
        var configuration = host.configuration;
        configuration.replaceThreads(List.of(thread("a").withEnabled(false), thread("b").withEnabled(false)));
        host.effects.clear();
        var visited = new ArrayList<String>();
        configuration.visitWindow(2, thread -> visited.add(thread.threadId()));
        assertEquals(List.of("a", "b"), visited);
        assertTrue(host.effects.isEmpty());
        configuration.visitWindow(2, thread -> false);
        assertEquals(1, configuration.scheduler().cursor());
        assertEquals(List.of("dirty"), host.effects);
        host.effects.clear();
        visited.clear();
        configuration.visitWindow(2, thread -> visited.add(thread.threadId()));
        assertEquals(List.of("b", "a"), visited);
        assertTrue(host.effects.isEmpty());
    }

    @Test
    void priorityEditPreservesRoundAndWaitingWithoutInvalidatingSearches() {
        var host = new Host();
        var configuration = host.configuration;
        configuration.replaceThreads(List.of(thread("a"), thread("b")));
        configuration.visitWindow(1);
        configuration.recordAttempt("b", false);
        var order = configuration.scheduler().roundOrder();
        var waiting = configuration.scheduler().waitingAges();
        long revision = configuration.revision();
        host.effects.clear();

        assertEquals(ConfigurationResult.SUCCESS, configuration.setThreadPriority("b", 50));
        assertEquals(revision + 1, configuration.revision());
        assertEquals(1, configuration.scheduler().cursor());
        assertEquals(order, configuration.scheduler().roundOrder());
        assertEquals(waiting, configuration.scheduler().waitingAges());
        assertEquals(List.of("dirty"), host.effects);
        host.effects.clear();
        assertEquals(ConfigurationResult.NO_CHANGE, configuration.setThreadPriority("b", 50));
        assertTrue(host.effects.isEmpty());
    }

    @Test
    void admissionRevisionIsScopedToTheChangedThread() {
        var host = new Host();
        var configuration = host.configuration;
        configuration.replaceThreads(List.of(thread("a"), thread("b")));
        long aRevision = configuration.searchRevision("a");
        long bRevision = configuration.searchRevision("b");
        long bRowRevision = configuration.scheduler().channel("b").revision();

        assertTrue(configuration.update("b", bRowRevision, Change.enabled(false)));

        assertEquals(aRevision, configuration.searchRevision("a"));
        assertTrue(configuration.searchRevision("b") > bRevision);
        assertTrue(configuration.searchRevision(null) > aRevision);
    }

    @Test
    void completeChangeCommitsOnceAndRejectsStaleOrPartialIntent() {
        var host = new Host();
        var configuration = host.configuration;
        configuration.replaceThreads(List.of(thread("a")));
        long revision = configuration.revision();
        long threadRevision = configuration.scheduler().channel("a").revision();
        host.effects.clear();
        assertFalse(configuration.update("a", threadRevision, new Change(true, MACHINE, false, 4, 1L)));
        assertTrue(host.effects.isEmpty());
        assertTrue(configuration.update("a", threadRevision, new Change(true, MACHINE, false, 4, 0L)));
        var updated = configuration.scheduler().channel("a");
        assertEquals(MACHINE, updated.lockedRecipe());
        assertFalse(updated.enabled());
        assertEquals(4, updated.parallelIntent());
        assertEquals(1, updated.parallelLimit());
        assertEquals(revision + 1, configuration.revision());
        assertEquals(List.of("search:a", "dirty"), host.effects);
        host.effects.clear();
        assertFalse(configuration.update("a", threadRevision, Change.enabled(true)));
        assertFalse(configuration.update("a", updated.revision(), new Change(false, null, true, 2, null)));
        assertSame(updated, configuration.scheduler().channel("a"));
        assertTrue(host.effects.isEmpty());
        assertTrue(configuration.update("a", updated.revision(), Change.enabled(false)));
        assertTrue(host.effects.isEmpty());
    }

    @Test
    void paidAndStartingThreadsRetainTheirDifferentConfigurationRules() {
        var host = new Host();
        var configuration = host.configuration;
        configuration.replaceThreads(List.of(thread("a"), thread("b")));
        host.paid.add("a");
        long revision = configuration.scheduler().channel("a").revision();
        assertEquals(ConfigurationResult.BUSY, configuration.removeThread("a"));
        assertFalse(configuration.update("a", revision, Change.lockedRecipe(MACHINE)));
        assertFalse(configuration.update("a", revision, Change.parallelLimit(7, 0)));
        assertTrue(configuration.update("a", revision, Change.enabled(false)));
        var retained = configuration.scheduler().channel("a");
        assertEquals(ConfigurationResult.SUCCESS, configuration.removeThread("b"));
        assertEquals(ConfigurationResult.SUCCESS, configuration.addThread("c", 0));
        assertSame(retained, configuration.scheduler().channel("a"));
        assertThrows(IllegalStateException.class, () -> configuration.replaceThreads(List.of()));
        host.starting.add("a");
        assertEquals(ConfigurationResult.BUSY, configuration.addThread("d", 0));
        assertEquals(ConfigurationResult.BUSY, configuration.removeThread("c"));
    }

    @Test
    void replacingWithDefaultThreadsRejectsRequestsFromBothPreviousStates() {
        var configuration = new Host().configuration;
        configuration.replaceThreads(List.of(thread("a")));
        long initialRevision = configuration.scheduler().channel("a").revision();
        assertTrue(configuration.update("a", initialRevision, Change.enabled(false)));
        long editedRevision = configuration.scheduler().channel("a").revision();
        configuration.replaceThreads(List.of(thread("a")));
        var replacement = configuration.scheduler().channel("a");

        assertTrue(replacement.revision() > editedRevision);
        assertFalse(configuration.update("a", initialRevision, Change.enabled(false)));
        assertFalse(configuration.update("a", editedRevision, Change.lockedRecipe(MACHINE)));
        assertSame(replacement, configuration.scheduler().channel("a"));
        assertTrue(configuration.update("a", replacement.revision(), Change.enabled(false)));
    }

    @Test
    void sameIdRecreatedAfterSavedRemovalExceedsRetiredRuntimeRevision() {
        var configuration = new Host().configuration;
        configuration.replaceThreads(List.of(thread("a")));
        var retired = configuration.scheduler().channel("a");
        for (int priority = 1; priority <= 7; priority++) {
            retired = retired.withPriority(priority);
        }
        configuration.replaceRuntime(configuration.scheduler().replace(retired));
        assertEquals(ConfigurationResult.SUCCESS, configuration.removeThread("a"));
        var saved = new CompoundTag();
        configuration.save(saved);
        var restored = new Host().configuration;
        restored.load(saved);
        assertEquals(ConfigurationResult.SUCCESS, restored.addThread("a", 0));
        var replacement = restored.scheduler().channel("a");

        assertTrue(replacement.revision() > retired.revision());
        assertFalse(restored.update("a", retired.revision(), Change.enabled(false)));
        assertTrue(restored.update("a", replacement.revision(), Change.enabled(false)));
    }

    @Test
    void loweringLimitAllowsOnlyShrinkingAndRetainsRetiredRevisionWatermark() {
        var host = new Host();
        var configuration = host.configuration;
        configuration.replaceThreads(List.of(thread("a"), thread("b"), thread("c")));
        var retired = thread("c");
        for (int i = 1; i <= 7; i++) {
            retired = retired.withPriority(i);
        }
        configuration.replaceRuntime(configuration.scheduler().replace(retired));
        host.maximum = 1;
        host.effects.clear();
        long before = configuration.revision();
        assertEquals(ConfigurationResult.SUCCESS, configuration.removeThread("c"));
        assertEquals(8, configuration.revision());
        assertEquals(List.of("before:" + before, "installed:8"), host.effects);
        assertEquals(ConfigurationResult.LIMIT_REACHED, configuration.addThread("d", 0));
        assertThrows(IllegalArgumentException.class, () -> configuration.replaceThreads(List.of(thread("a"), thread("d"))));
        assertEquals(ConfigurationResult.SUCCESS, configuration.removeThread("b"));
        assertTrue(configuration.revision() > 8);
    }

    @Test
    void persistenceRetainsFairnessAndWatermarkWithoutConfigurationEffects() {
        var host = new Host();
        host.configuration.replaceThreads(List.of(thread("a"), thread("b")));
        host.configuration.visitWindow(1);
        host.configuration.recordAttempt("b", false);
        var saved = new CompoundTag();
        host.configuration.save(saved);
        var restored = new Host();
        restored.configuration.load(saved);
        assertTrue(restored.configuration.initialized());
        assertEquals(host.configuration.revision(), restored.configuration.revision());
        assertEquals(host.configuration.scheduler().channels(), restored.configuration.scheduler().channels());
        assertEquals(1, restored.configuration.scheduler().cursor());
        assertEquals(host.configuration.scheduler().roundOrder(), restored.configuration.scheduler().roundOrder());
        assertEquals(host.configuration.scheduler().waitingAges(), restored.configuration.scheduler().waitingAges());
        assertTrue(restored.effects.isEmpty());
        var original = restored.configuration.scheduler();
        saved.getCompound("scheduler_waiting").put("b", StringTag.valueOf("bad"));
        assertThrows(IllegalArgumentException.class, () -> restored.configuration.load(saved));
        assertSame(original, restored.configuration.scheduler());
        restored.configuration.resetState();
        assertFalse(restored.configuration.initialized());
        assertEquals(0, restored.configuration.revision());
        assertTrue(restored.configuration.scheduler().channels().isEmpty());
    }

    private static void reload(Host host, String factory) {
        var root = JsonParser.parseString("""
                {"parts":[{"offset":[1,0,0],"block":"energy_input"},{"offset":[-1,0,0],"block":"energy_output"}]}
                """).getAsJsonObject();
        root.add("factory", JsonParser.parseString(factory));
        var definition = MachineDefinitionParser.parse(
                MACHINE,
                root,
                new StateOrientationAdapters.RegistrySnapshot(Map.of()),
                new MachineDefinitionDefaults(0xFFFFFF, true, 2048, 10));
        StructureService.replaceDefinitions(Map.of(MACHINE, definition));
        host.maximum = definition.maximumFactoryThreads();
        host.configuration.initializeIfNeeded();
    }

    @Test
    void removingAnIdleExtraInstallsTheMissingCoreInOneChangeAndKeepsPaidRows() {
        var previous = StructureService.definitionsSnapshot();
        try {
            var host = new Host();
            var configuration = host.configuration;
            reload(host, """
                    {"maximum_threads":2,"threads":[{"id":"old"},{"id":"extra"}]}
                    """);
            var old = configuration.scheduler().channel("old");
            configuration.recordAttempt("old", false);
            reload(host, """
                    {"maximum_extra_threads":1,"threads":[{"id":"core","allowed_recipes":["mmcece:a"]}]}
                    """);
            host.paid.add("old");
            host.effects.clear();
            long before = configuration.revision();
            assertEquals(ConfigurationResult.BUSY, configuration.removeThread("old"));
            host.starting.add("extra");
            assertEquals(ConfigurationResult.BUSY, configuration.removeThread("extra"));
            host.starting.clear();
            assertTrue(host.effects.isEmpty());
            assertEquals(ConfigurationResult.SUCCESS, configuration.removeThread("extra"));
            assertEquals(List.of("before:" + before, "installed:" + (before + 1)), host.effects);
            assertEquals(
                    List.of("core", "old"),
                    configuration.scheduler().channels().stream().map(FactoryThreadState::threadId).toList());
            assertSame(old, configuration.scheduler().channel("old"));
            assertEquals(1, configuration.scheduler().waitingAges().get("old"));
            assertEquals(ConfigurationResult.CORE_THREAD, configuration.removeThread("core"));
            assertEquals(before + 1, configuration.revision());
        } finally {
            StructureService.replaceDefinitions(previous);
        }
    }

    @Test
    void shrinkingOverSeveralDeletesKeepsTheUnfinishedRoundThenFillsCoresInDefinitionOrder() {
        var previous = StructureService.definitionsSnapshot();
        try {
            var host = new Host();
            var config = host.configuration;
            config.replaceThreads(List.of(thread("a"), thread("b"), thread("c"), thread("d"), thread("e")));
            assertEquals("a", config.visitWindow(1).getFirst().threadId());
            config.recordAttempt("b", false);
            config.recordAttempt("e", false);
            reload(host, """
                    {"maximum_extra_threads":1,"threads":[{"id":"z","core":true},{"id":"x","core":true}]}
                    """);
            assertEquals(ConfigurationResult.SUCCESS, config.removeThread("e"));
            assertEquals(4, config.scheduler().channels().size());
            assertEquals(Map.of("b", 1), config.scheduler().waitingAges());
            assertEquals(ConfigurationResult.LIMIT_REACHED, config.addThread("other", 0));
            assertEquals(ConfigurationResult.SUCCESS, config.removeThread("d"));
            assertEquals(1, config.scheduler().cursor());
            assertEquals(ConfigurationResult.SUCCESS, config.removeThread("c"));
            assertEquals(List.of("a", "b", "z"), config.scheduler().roundOrder());
            assertEquals("b", config.visitWindow(1).getFirst().threadId());
            assertEquals(ConfigurationResult.SUCCESS, config.removeThread("b"));
            assertEquals(List.of("a", "z", "x"), config.scheduler().roundOrder());
            assertEquals("z", config.visitWindow(1).getFirst().threadId());
            assertEquals(ConfigurationResult.CORE_THREAD, config.removeThread("x"));
            assertEquals(ConfigurationResult.LIMIT_REACHED, config.addThread("b", 0));
            var retired = config.scheduler().channel("a");
            assertEquals(ConfigurationResult.SUCCESS, config.removeThread("a"));
            assertEquals(ConfigurationResult.SUCCESS, config.addThread("a", 0));
            assertEquals(ConfigurationResult.STALE, config.updateResult("a", retired.revision(), Change.enabled(false)));
        } finally {
            StructureService.replaceDefinitions(previous);
        }
    }

    @Test
    void pasteUsesTheTargetsSourceAndRejectsTheEntireCardOnAnIncompatibleLock() {
        var previous = StructureService.definitionsSnapshot();
        try {
            var host = new Host();
            var config = host.configuration;
            reload(host, """
                    {"maximum_extra_threads":1,"threads":[{"id":"a"},{"id":"b","allowed_recipes":["mmcece:a"]}]}
                    """);
            var source = new UpgradeSnapshot(4, 3, 1, 1, 1, 1, 1, 1);
            var target = config.scheduler().channel("a").withUpgradeSnapshot(source);
            config.replaceRuntime(config.scheduler().replace(target));
            var before = config.scheduler();
            var first = new FactoryThreadPreset.Thread("a", null, false, 6, 8);
            long revision = config.revision();
            var invalid = new FactoryThreadPreset(List.of(first, new FactoryThreadPreset.Thread("b", MACHINE, true, 0, 1)));
            host.effects.clear();
            assertEquals(ConfigurationResult.LOCKED_RECIPE_CORE_DISALLOWED, config.pastePreset(MACHINE, revision, invalid));
            assertSame(before, config.scheduler());
            assertTrue(host.effects.isEmpty());
            var valid = new FactoryThreadPreset(
                    List.of(first, new FactoryThreadPreset.Thread("b", ResourceLocation.parse("mmcece:a"), true, 0, 1)));
            assertEquals(ConfigurationResult.SUCCESS, config.pastePreset(MACHINE, revision, valid));
            var installed = config.scheduler().channel("a");
            assertSame(source, installed.upgradeSnapshot());
            assertEquals(8, installed.parallelIntent());
            assertEquals(3, installed.parallelLimit());
            assertEquals(4, installed.upgradeRevision());
            assertEquals(ConfigurationResult.NO_CHANGE, config.pastePreset(MACHINE, config.revision(), valid));
            assertEquals(ConfigurationResult.SUCCESS, config.resetPreset());
            assertSame(source, config.scheduler().channel("a").upgradeSnapshot());
        } finally {
            StructureService.replaceDefinitions(previous);
        }
    }

    private static FactoryThreadState thread(String id) {
        return new FactoryThreadState(
                id,
                MACHINE,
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

    @Test
    void runtimeTransitionsKeepTheConfigurationWatermarkAndRestoreSilently() {
        var host = new Host();
        var configuration = host.configuration;
        configuration.replaceThreads(List.of(thread("a")));
        long watermark = configuration.revision();
        long before = configuration.scheduler().channel("a").revision();
        host.effects.clear();
        configuration.updateThreadState("missing", FactoryThreadState.State.WAITING, FactoryThreadState.Reason.NO_RECIPE);
        configuration.updateThreadState("a", FactoryThreadState.State.WAITING, FactoryThreadState.Reason.NO_RECIPE);
        configuration.updateThreadState("a", FactoryThreadState.State.WAITING, FactoryThreadState.Reason.NO_RECIPE);
        assertEquals(before + 1, configuration.scheduler().channel("a").revision());
        assertEquals(List.of("dirty"), host.effects);
        host.effects.clear();
        configuration.restoreRunningThread("a");
        configuration.restoreRunningThread("a");
        assertThrows(IllegalArgumentException.class, () -> configuration.restoreRunningThread("missing"));
        assertEquals(FactoryThreadState.State.RUNNING, configuration.scheduler().channel("a").state());
        assertEquals(before + 2, configuration.scheduler().channel("a").revision());
        assertEquals(watermark, configuration.revision());
        assertTrue(host.effects.isEmpty());
    }

    private static final class Host implements FactoryThreadConfiguration.Host {

        private final FactoryThreadConfiguration configuration = new FactoryThreadConfiguration(this);
        private final List<String> effects = new ArrayList<>();
        private final Set<String> paid = new HashSet<>();
        private final Set<String> starting = new HashSet<>();
        private int maximum = 10;

        @Override
        public void requireThread() {}

        @Override
        public void requireUpdateThread() {}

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
            return MACHINE;
        }

        @Override
        public boolean acceptsMachine(ResourceLocation machine) {
            return MACHINE.equals(machine);
        }

        @Override
        public void bindMachine(ResourceLocation machine) {
            throw new AssertionError("Unexpected bind");
        }

        @Override
        public boolean hasPaidRuns() {
            return !paid.isEmpty();
        }

        @Override
        public boolean hasPaidRuns(String threadId) {
            return paid.contains(threadId);
        }

        @Override
        public boolean hasStartingThreads() {
            return !starting.isEmpty();
        }

        @Override
        public boolean threadBusy(String threadId) {
            return paid.contains(threadId) || starting.contains(threadId);
        }

        @Override
        public int maximumThreads() {
            return maximum;
        }

        @Override
        public FactoryThreadPreset.LockStatus recipeLockStatus(ResourceLocation machine, String threadId, ResourceLocation recipe) {
            return FactoryThreadPreset
                    .lockStatus(machine, threadId, recipe, RecipeExecutionOptions.NONE);
        }

        @Override
        public void beforeInstall() {
            effects.add("before:" + configuration.revision());
        }

        @Override
        public void installed() {
            effects.add("installed:" + configuration.revision());
        }

        @Override
        public void threadChanged(String threadId) {
            effects.add("search:" + threadId);
        }

        @Override
        public void markChanged() {
            effects.add("dirty");
        }
    }
}
