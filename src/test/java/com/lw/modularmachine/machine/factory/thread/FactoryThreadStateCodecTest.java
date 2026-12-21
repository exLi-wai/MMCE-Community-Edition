package com.lw.modularmachine.machine.factory.thread;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.stream.IntStream;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Assertions;

class FactoryThreadStateCodecTest {
  @Test
  void referencesOnlyEarlierCompleteSnapshotsAndChecksEachRevision() {
    var machine = ResourceLocation.parse("test:factory");
    var rows = IntStream.range(0, 3)
        .mapToObj(i -> new FactoryThreadPreset.Thread("share_" + i, null, true, 0, 1).instantiate(machine)).toList();
    var saved = FactoryThreadStateCodec.write(rows);
    var restored = FactoryThreadStateCodec.read(saved);
    assertEquals(rows, restored);
    Assertions
        .assertSame(restored.getFirst().upgradeSnapshot(), restored.getLast().upgradeSnapshot());
    var last = saved.getCompound(2);
    for (int bad : new int[]{-1, 1, 2, 3}) {
      last.putInt(FactoryThreadStateCodec.REFERENCE, bad);
      assertThrows(IllegalArgumentException.class, () -> FactoryThreadStateCodec.read(saved));
    }
    last.putInt(FactoryThreadStateCodec.REFERENCE, 0);
    last.putLong("upgrade_revision", 1);
    assertThrows(IllegalArgumentException.class, () -> FactoryThreadStateCodec.read(saved));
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
