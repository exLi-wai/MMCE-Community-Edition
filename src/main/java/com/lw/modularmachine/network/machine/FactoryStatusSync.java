package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.network.SnapshotPages;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusPayload;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusThread;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.BlockPos;

/** Internal ordered stream owned by one open factory menu. */
public final class FactoryStatusSync {
  static final int PAGE_BYTES = 64 * 1024;
  private static final int SCAN_LIMIT = 1024;
  private static final int ROW_LIMIT = 512;

  private FactoryStatusSync() {
  }

  public static final class Sender {
    private final ArrayDeque<SnapshotPages.Part> pending = new ArrayDeque<>();
    private final List<FactoryStatusThread> sent = new ArrayList<>();
    private FactoryStatusPayload header;
    private long generation = Long.MIN_VALUE;
    private long lastTick = Long.MIN_VALUE;
    private long sequence;
    private int cursor;

    public SnapshotPages.Part poll(FactoryControllerBlockEntity factory, long tick, RegistryAccess registries) {
      if (lastTick == tick) {
        return null;
      }
      lastTick = tick;
      var current = MachineStatusSnapshots.factoryStatus(factory, -1, List.of());
      long directory = factory.threadConfiguration().directoryGeneration();
      boolean reset = generation != directory || header == null || !header.machineId().equals(current.machineId());
      if (reset) {
        generation = directory;
        sent.clear();
        pending.clear();
        cursor = 0;
      } else if (!pending.isEmpty()) {
        return pending.removeFirst();
      }
      var channels = factory.scheduler().channels();
      var changes = new ArrayList<FactoryStatusThread>();
      int scans = Math.min(SCAN_LIMIT, channels.size());
      for (int i = 0; i < scans && changes.size() < ROW_LIMIT; i++) {
        var state = channels.get(cursor);
        String id = state.threadId();
        var runs = factory.runState().view().get(id);
        var run = runs == null || runs.runs().isEmpty() ? null : runs.runs().getFirst();
        var failure = run == null ? factory.recipeInterfaceFailure(id) : "";
        var previous = cursor < sent.size() ? sent.get(cursor) : null;
        if (changed(previous, state, run, failure)) {
          var row = MachineStatusSnapshots.threadStatus(state, run, failure);
          if (previous == null) {
            sent.add(row);
          } else {
            sent.set(cursor, row);
          }
          changes.add(row);
        }
        if (++cursor == channels.size()) {
          cursor = 0;
          break;
        }
      }
      if (!reset && changes.isEmpty() && current.equals(header)) {
        return null;
      }
      header = current;
      var payload = MachineStatusSnapshots.factoryStatus(factory, reset ? channels.size() : -1, changes);
      SnapshotPages
          .send(payload, MachinePayloads.FACTORY_STATUS_CODEC, ++sequence, registries, PAGE_BYTES, pending::add);
      return pending.removeFirst();
    }

    private static boolean changed(FactoryStatusThread previous, FactoryThreadState state, FrozenRecipeRun run, String failure) {
      if (previous == null
          || previous.revision() != state.revision()
          || !previous.recipeFailureMessage().equals(failure)) {
        return true;
      }
      if (run == null) {
        return !previous.runState().isEmpty();
      }
      return !previous.runId().equals(run.runId())
          || !previous.runState().equals(run.state().name())
          || previous.progress() != run.progress()
          || previous.duration() != run.duration();
    }

    public void clear() {
      pending.clear();
      sent.clear();
      header = null;
    }
  }

  public static final class Receiver {
    private final SnapshotPages.Receiver<FactoryStatusPayload> pages = new SnapshotPages.Receiver<>(
        MachinePayloads.FACTORY_STATUS_CODEC);
    private final List<FactoryStatusThread> rows = new ArrayList<>();
    private final List<FactoryStatusThread> view = Collections.unmodifiableList(rows);
    private final Map<String, Integer> positions = new HashMap<>();
    private int expected = -1;
    private FactoryStatusPayload status;
    private long sequence;

    public void accept(SnapshotPages.Part part, BlockPos position, RegistryAccess registries) {
      if (part.sequence() <= sequence) {
        return;
      }
      var update = pages.accept(part, registries);
      if (update == null || !update.position().equals(position)) {
        return;
      }
      if (update.initialSize() >= 0) {
        clear();
        expected = update.initialSize();
      } else if (part.sequence() != sequence + 1 || expected < 0) {
        clear();
        return;
      }
      sequence = part.sequence();
      boolean loading = rows.size() < expected;
      for (var row : update.threads()) {
        if (loading) {
          if (rows.size() >= expected || positions.putIfAbsent(row.threadId(), rows.size()) != null) {
            clear();
            return;
          }
          rows.add(row);
        } else {
          var index = positions.get(row.threadId());
          if (index == null) {
            clear();
            return;
          }
          rows.set(index, row);
        }
      }
      if (rows.size() == expected) {
        status = update;
      }
    }

    /**
     * Most recent update for the status header. The complete live list is exposed
     * by threads().
     */
    public FactoryStatusPayload status() {
      return status;
    }

    public List<FactoryStatusThread> threads() {
      return status == null ? List.of() : view;
    }

    public FactoryStatusThread thread(String id) {
      var index = positions.get(id);
      return status == null || index == null ? null : rows.get(index);
    }

    public void clear() {
      pages.clear();
      rows.clear();
      positions.clear();
      expected = -1;
      status = null;
    }
  }
}
