package com.lw.modularmachine.machine.factory.thread;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FactoryThreadStateCodecTest {

    @Test
    void referencesOnlyEarlierCompleteSnapshotsAndChecksEachRevision() {
        var machine = ResourceLocation.parse("test:factory");
        var rows = IntStream.range(0, 3)
                .mapToObj(i -> new FactoryThreadPreset.Thread("share_" + i, null, true, 0, 1).instantiate(machine)).toList();
        var saved = FactoryThreadStateCodec.write(rows);
        var restored = FactoryThreadStateCodec.read(saved);
        assertEquals(rows, restored);
        Assertions.assertSame(restored.getFirst().upgradeSnapshot(), restored.getLast().upgradeSnapshot());
        var last = saved.getCompound(2);
        for (int bad : new int[] { -1, 1, 2, 3 }) {
            last.putInt(FactoryThreadStateCodec.REFERENCE, bad);
            assertThrows(IllegalArgumentException.class, () -> FactoryThreadStateCodec.read(saved));
        }
        last.putInt(FactoryThreadStateCodec.REFERENCE, 0);
        last.putLong("upgrade_revision", 1);
        assertThrows(IllegalArgumentException.class, () -> FactoryThreadStateCodec.read(saved));
    }

    @Test
    void sharesInstalledEffectsWithoutSharingTheEditableIntent() {
        var machine = ResourceLocation.parse("test:factory");
        var snapshot = new UpgradeSnapshot(3, 4, 1, 1, 1, 1, 1, 1);
        var rows = IntStream.of(1, 7)
                .mapToObj(
                        value -> new FactoryThreadPreset.Thread("edit_" + value, null, true, 0, value).instantiate(machine)
                                .withUpgradeSnapshot(snapshot))
                .toList();
        var encoded = FactoryThreadStateCodec.write(rows);
        var restored = FactoryThreadStateCodec.read(encoded);
        assertEquals(rows, restored);
        assertEquals(7, restored.getLast().parallelIntent());
        assertEquals(4, restored.getLast().parallelLimit());
        Assertions.assertSame(restored.getFirst().upgradeSnapshot(), restored.getLast().upgradeSnapshot());
        encoded.getCompound(1).putInt("parallel_intent", 0);
        assertThrows(IllegalArgumentException.class, () -> FactoryThreadStateCodec.read(encoded));
        encoded.getCompound(1).putInt("parallel_intent", 7);
        encoded.getCompound(1).putInt("parallel_limit", 5);
        assertThrows(IllegalArgumentException.class, () -> FactoryThreadStateCodec.read(encoded));
        encoded.getCompound(1).putInt("parallel_limit", 4);
        encoded.getCompound(1).putBoolean("upgrade_active", false);
        assertThrows(IllegalArgumentException.class, () -> FactoryThreadStateCodec.read(encoded));
    }

    @Test
    void roundTripsThreadIntentAndRuntimeReason() {
        var thread = new FactoryThreadState(
                "smelt_1",
                ResourceLocation.fromNamespaceAndPath("mmcece", "smelter"),
                ResourceLocation.fromNamespaceAndPath("mmcece", "mmcece/iron"),
                false,
                7,
                2,
                4,
                FactoryThreadState.State.BLOCKED,
                FactoryThreadState.Reason.OUTPUT_BLOCKED,
                19,
                new UpgradeSnapshot(4, 2, 1, 1, 1, 1, 1, 1));

        assertEquals(List.of(thread), FactoryThreadStateCodec.read(FactoryThreadStateCodec.write(List.of(thread))));
    }

    @Test
    void rejectsNonStringLocksAndPreservesOversizedLocksUntilExplicitUnlock() {
        var machine = ResourceLocation.parse("test:factory");
        var thread = new FactoryThreadPreset.Thread("main", null, true, 0, 1).instantiate(machine);
        var saved = FactoryThreadStateCodec.write(List.of(thread));
        assertEquals(thread, FactoryThreadStateCodec.read(saved).getFirst());
        var row = saved.getCompound(0);
        row.putInt("locked_recipe", 7);
        assertThrows(IllegalArgumentException.class, () -> FactoryThreadStateCodec.read(saved));

        var oversized = ResourceLocation.parse("r:" + "x".repeat(32766));
        row.putString("locked_recipe", oversized.toString());
        var restored = FactoryThreadStateCodec.read(saved).getFirst();
        assertEquals(oversized, restored.lockedRecipe());
        var unlocked = restored.withLockedRecipe(null);
        Assertions.assertNull(unlocked.lockedRecipe());
        assertEquals(List.of(unlocked), FactoryThreadStateCodec.read(FactoryThreadStateCodec.write(List.of(unlocked))));
    }

    @Test
    void rejectsMalformedThreadLists() {
        var malformed = new ListTag();
        malformed.add(new CompoundTag());
        assertThrows(IllegalArgumentException.class, () -> FactoryThreadStateCodec.read(malformed));
    }

    @Test
    void restoresLargeRoundsAndWaitingAgesWithoutChangingVisitBudget() {
        var machine = ResourceLocation.parse("test:factory");
        var threads = IntStream.range(0, 513)
                .mapToObj(
                        i -> new FactoryThreadState(
                                "thread_" + i,
                                machine,
                                null,
                                true,
                                0,
                                1,
                                0,
                                FactoryThreadState.State.IDLE,
                                FactoryThreadState.Reason.NONE,
                                0,
                                UpgradeSnapshot.identity(0)))
                .toList();
        var scheduler = new FactoryScheduler(threads);
        for (int i = 0; i < 300; i++) {
            scheduler.recordAttempt("thread_512", false);
        }
        assertEquals("thread_512", scheduler.visitWindow(4).getFirst().threadId());
        assertEquals(4, scheduler.cursor());
        var saved = new CompoundTag();
        FactoryThreadConfigurationCodec.write(saved, scheduler, true, 3);
        var restored = FactoryThreadConfigurationCodec.read(saved).scheduler();
        assertEquals(513, restored.channels().size());
        assertEquals(300, restored.waitingAges().get("thread_512"));
        assertEquals(scheduler.visitWindow(509), restored.visitWindow(509));
        saved.getList("scheduler_round", Tag.TAG_STRING).remove(512);
        assertThrows(IllegalArgumentException.class, () -> FactoryThreadConfigurationCodec.read(saved));
    }

    @Test
    void preservesAndValidatesUpgradeSnapshot() {
        var thread = new FactoryThreadState(
                "upgraded",
                ResourceLocation.fromNamespaceAndPath("mmcece", "machine"),
                null,
                true,
                0,
                4,
                8,
                FactoryThreadState.State.IDLE,
                FactoryThreadState.Reason.NONE,
                2,
                new UpgradeSnapshot(8, 4, 1, 1, 1, 1, 1, 1));
        var encoded = FactoryThreadStateCodec.write(List.of(thread));
        assertEquals(thread, FactoryThreadStateCodec.read(encoded).get(0));
        encoded.getCompound(0).getCompound("upgrade_snapshot").putInt("parallel_limit", 7);
        assertThrows(IllegalArgumentException.class, () -> FactoryThreadStateCodec.read(encoded));
    }
}
