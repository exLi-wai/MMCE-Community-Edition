package com.lw.modularmachine.machine.factory.thread;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.UnaryOperator;
import java.util.function.IntUnaryOperator;

/**
 * Bounded fair rounds. Waiting age precedes priority; GUI order stays stable by
 * ID.
 */
public final class FactoryScheduler {
  private final List<FactoryThreadState> channels;
  private final Map<String, Integer> byId;
  private final long maximumUpgradeRevision;
  private final Map<String, Integer> waiting;
  private List<String> roundOrder;
  private List<String> nextOrder;
  private int cursor;

  public FactoryScheduler(List<FactoryThreadState> channels) {
    this(channels, 0);
  }

  public FactoryScheduler(List<FactoryThreadState> channels, int cursor) {
    this(channels, cursor, null, Map.of());
  }

  public FactoryScheduler(List<FactoryThreadState> channels, int cursor, List<String> roundOrder, Map<String, Integer> waiting) {
    Objects.requireNonNull(channels, "channels");
    var copy = new ArrayList<>(channels);
    copy.sort(Comparator.comparing(FactoryThreadState::threadId));
    var index = new HashMap<String, Integer>();
    long maximum = 0;
    for (var thread : copy) {
      maximum = Math.max(maximum, thread.upgradeRevision());
      if (index.put(thread.threadId(), index.size()) != null) {
        throw new IllegalArgumentException("Duplicate factory thread: " + thread.threadId());
      }
    }
    this.channels = List.copyOf(copy);
    byId = Map.copyOf(index);
    maximumUpgradeRevision = maximum;
    if (cursor < 0 || (copy.isEmpty() ? cursor != 0 : cursor >= copy.size())) {
      throw new IllegalArgumentException("Invalid factory scheduler cursor");
    }
    this.cursor = cursor;
    this.waiting = new HashMap<>();
    for (var entry : Objects.requireNonNull(waiting, "waiting").entrySet()) {
      if (!byId.containsKey(entry.getKey()) || entry.getValue() == null || entry.getValue() < 0) {
        throw new IllegalArgumentException("Invalid factory waiting age");
      }
      if (entry.getValue() > 0) {
        this.waiting.put(entry.getKey(), entry.getValue());
      }
    }
    if (roundOrder != null && (roundOrder.size() != copy.size() || !new HashSet<>(roundOrder).equals(byId.keySet()))) {
      throw new IllegalArgumentException("Factory round order must contain every channel exactly once");
    }
    this.roundOrder = roundOrder == null ? ordered() : List.copyOf(roundOrder);
    if (roundOrder == null) {
      nextOrder = this.roundOrder;
    }
  }

  /**
   * A state-only update owns the new rows but shares immutable identity and round
   * indexes.
   */
  private FactoryScheduler(FactoryScheduler previous, List<FactoryThreadState> updated, long maximum) {
    channels = Collections.unmodifiableList(updated);
    byId = previous.byId;
    maximumUpgradeRevision = maximum;
    roundOrder = previous.roundOrder;
    nextOrder = previous.nextOrder;
    cursor = previous.cursor;
    waiting = new HashMap<>(previous.waiting);
  }

  public long maximumUpgradeRevision() {
    return maximumUpgradeRevision;
  }

  public List<FactoryThreadState> channels() {
    return channels;
  }

  /**
   * Current immutable state by stable ID, or null if the channel no longer
   * exists.
   */
  public FactoryThreadState channel(String threadId) {
    Integer index = byId.get(threadId);
    return index == null ? null : channels.get(index);
  }

  public FactoryThreadState requireChannel(String threadId) {
    var thread = channel(threadId);
    if (thread == null) {
      throw new NoSuchElementException("Missing factory thread: " + threadId);
    }
    return thread;
  }

  public int cursor() {
    return cursor;
  }

  public List<String> roundOrder() {
    return roundOrder;
  }

  public Map<String, Integer> waitingAges() {
    return Map.copyOf(waiting);
  }

  public void setCursor(int cursor) {
    if (cursor < 0 || (channels.isEmpty() ? cursor != 0 : cursor >= channels.size())) {
      throw new IllegalArgumentException("Invalid factory scheduler cursor");
    }
    this.cursor = cursor;
  }

  private List<String> ordered() {
    return channels.stream()
        .sorted(
            Comparator.comparingInt((FactoryThreadState thread) -> waiting.getOrDefault(thread.threadId(), 0))
                .reversed().thenComparing(Comparator.comparingInt(FactoryThreadState::priority).reversed())
                .thenComparing(FactoryThreadState::threadId))
        .map(FactoryThreadState::threadId).toList();
  }

  private List<String> nextOrder() {
    if (nextOrder == null) {
      nextOrder = ordered();
    }
    return nextOrder;
  }

  /** Preview the same fair window without consuming visits or waiting age. */
  public List<Integer> upcomingIndices(int budget) {
    int count = Math.min(budget, channels.size());
    var indices = new ArrayList<Integer>(count);
    int position = cursor;
    var order = roundOrder;
    for (int i = 0; i < count; i++) {
      if (position == 0) {
        order = nextOrder();
      }
      indices.add(byId.get(order.get(position)));
      position = (position + 1) % channels.size();
    }
    return indices;
  }

  public List<FactoryThreadState> visitWindow(int budget) {
    if (budget < 0) {
      throw new IllegalArgumentException("Negative scheduler budget");
    }
    var result = new ArrayList<FactoryThreadState>(Math.min(budget, channels.size()));
    for (int used = 0; used < budget && used < channels.size(); used++) {
      if (cursor == 0) {
        roundOrder = nextOrder();
      }
      result.add(requireChannel(roundOrder.get(cursor)));
      cursor = (cursor + 1) % channels.size();
    }

    return List.copyOf(result);
  }

  public boolean recordAttempt(String threadId, boolean started) {
    if (!byId.containsKey(threadId)) {
      return false;
    }
    int before = waiting.getOrDefault(threadId, 0);
    if (!started && before == Integer.MAX_VALUE) {
      return false;
    }
    int after = started ? 0 : before + 1;
    if (after == before) {
      return false;
    }
    nextOrder = null;
    if (after == 0) {
      waiting.remove(threadId);
    } else {
      waiting.put(threadId, after);
    }

    return true;
  }

  public FactoryScheduler replace(FactoryThreadState replacement) {
    Objects.requireNonNull(replacement, "replacement");
    var current = channel(replacement.threadId());
    if (current == null || current.equals(replacement)) {
      return this;
    }
    int index = byId.get(replacement.threadId());
    if (current.priority() != replacement.priority() || replacement.upgradeRevision() < current.upgradeRevision()) {
      var updated = new ArrayList<>(channels);
      updated.set(index, replacement);
      return new FactoryScheduler(updated, cursor, cursor == 0 ? null : roundOrder, waiting);
    }
    return updateStates(index, 1, ignored -> replacement);
  }

  /**
   * Applies a circular slice of status changes without consuming production
   * visits.
   */
  public FactoryScheduler updateStates(int first, int count, UnaryOperator<FactoryThreadState> update) {
    return updateStates(count, offset -> (int) (((long) first + offset) % channels.size()), update);
  }

  public FactoryScheduler updateStates(List<Integer> indices, UnaryOperator<FactoryThreadState> update) {
    return updateStates(indices.size(), indices::get, update);
  }

  private FactoryScheduler updateStates(int count, IntUnaryOperator indexAt, UnaryOperator<FactoryThreadState> update) {
    List<FactoryThreadState> updated = null;
    long maximum = maximumUpgradeRevision;
    for (int offset = 0; offset < count; offset++) {
      int index = indexAt.applyAsInt(offset);
      var current = channels.get(index);
      var next = update.apply(current);
      if (next != current) {
        if (!next.threadId().equals(current.threadId())
            || next.priority() != current.priority()
            || next.upgradeRevision() < current.upgradeRevision()) {
          throw new IllegalArgumentException("Invalid factory state-only update");
        }
        maximum = Math.max(maximum, next.upgradeRevision());
        if (updated == null) {
          updated = new ArrayList<>(channels);
        }
        updated.set(index, next);
      }
    }

    return updated == null ? this : new FactoryScheduler(this, updated, maximum);
  }

  public DispatchReport advance(int budget, Attempt attempt) {
    if (budget < 0) {
      throw new IllegalArgumentException("Negative scheduler budget");
    }
    Objects.requireNonNull(attempt, "attempt");
    var visited = new ArrayList<String>();
    FactoryThreadState started = null;
    int used = 0;
    while (used < budget && used < channels.size()) {
      var channel = visitWindow(1).getFirst();
      used++;
      if (!channel.enabled()) {
        continue;
      }
      visited.add(channel.threadId());
      var result = attempt.tryStart(channel);
      if (result != AttemptResult.INVALID) {
        recordAttempt(channel.threadId(), result == AttemptResult.STARTED);
      }
      if (result == AttemptResult.STARTED) {
        started = channel;
        break;
      }
    }

    return new DispatchReport(List.copyOf(visited), used, cursor, started);
  }

  @FunctionalInterface
  public interface Attempt {
    AttemptResult tryStart(FactoryThreadState channel);
  }

  public enum AttemptResult {
    STARTED,
    WAITING,
    BLOCKED,
    INVALID
  }

  public record DispatchReport(List<String> visited, int workUsed, int nextCursor, FactoryThreadState started) {
    public DispatchReport(List<String> visited, int workUsed, int nextCursor) {
      this(visited, workUsed, nextCursor, null);
    }

    public DispatchReport {
      visited = List.copyOf(visited);
      if (workUsed < 0 || nextCursor < 0) {
        throw new IllegalArgumentException("Invalid dispatch report");
      }
    }
  }
}
