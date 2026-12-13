package com.lw.modularmachine.machine.recipe.allocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** Bounded whole-item packing for independent per-run fuel requirements. */
public final class FuelHeatAllocation implements AutoCloseable {
  private static final int MAX_RUNS = 1024;
  private static final long MAX_STATES = 100_000;

  public record Demand(long perRun, int runs, String selector) {
    public Demand {
      Objects.requireNonNull(selector, "selector");
      if (perRun < 1 || runs < 0) {
        throw new IllegalArgumentException("Invalid fuel demand");
      }
    }
  }

  public record Supply(int burnTime, long amount, boolean returnsContainer, String selector) {
    public Supply {
      Objects.requireNonNull(selector, "selector");
      if (burnTime < 1 || amount < 0 || returnsContainer && amount > 1) {
        throw new IllegalArgumentException("Invalid fuel supply");
      }
    }

    public Supply(int burnTime, long amount, boolean returnsContainer) {
      this(burnTime, amount, returnsContainer, "fuel");
    }
  }

  public enum Status {
    PENDING, FEASIBLE, INFEASIBLE, INCONCLUSIVE
  }

  public record Operation(int demand, int supply, long amount) {
    public Operation {
      if (demand < 0 || supply < 0 || amount < 1) {
        throw new IllegalArgumentException("Invalid physical fuel operation");
      }
    }
  }

  private record GroupKey(String selector, int burnTime, boolean returnsContainer) {
  }

  private static final class Group {
    private final String selector;
    private final int burnTime;
    private final boolean returnsContainer;
    private final List<Integer> supplyIndices = new ArrayList<>();
    private long[] usedByDemand;
    private long capacity;
    private long available;

    private Group(GroupKey key) {
      selector = key.selector();
      burnTime = key.burnTime();
      returnsContainer = key.returnsContainer();
    }
  }

  private static final class Frame {
    private enum Phase {
      SETUP, NEXT, CARRY, HEAT, MINIMAL, APPLY, RESTORE, WAITING
    }

    private final int demandIndex;
    private final long[] choices;
    private final long[] limits;
    private Phase phase = Phase.SETUP;
    private int index;
    private long possibleHeat;
    private long heat;
    private int smallestBurnIndex;
    private boolean first = true;
    private boolean exhausted;
    private long[] applied;

    private Frame(int demandIndex, int groupCount) {
      this.demandIndex = demandIndex;
      choices = new long[groupCount];
      limits = new long[groupCount];
    }
  }

  private enum Setup {
    DEMANDS, SUPPLIES, GROUP_COPY, GROUP_SORT, GROUP_INDEX, BINS, COMPLETE
  }

  private static final class PhysicalFrame {
    private final int order;
    private final long remaining;
    private final long minimum;
    private long next;

    private PhysicalFrame(int order, long remaining, long capacity, long suffix) {
      this.order = order;
      this.remaining = remaining;
      minimum = Math.max(0, remaining - suffix);
      next = Math.min(capacity, remaining);
    }
  }

  /** Enumerates bounded physical compositions without changing a heat witness. */
  private final class PhysicalChoices implements AutoCloseable {
    private int[] order = new int[supplies.size()];
    private long[] suffix = new long[supplies.size()];
    private long[] chosen = new long[supplies.size()];
    private final ArrayList<PhysicalFrame> frames = new ArrayList<>();
    private Status state = Status.PENDING;
    private int setupGroup;
    private int setupPosition = -1;
    private int setupOffset;
    private long setupSuffix;
    private boolean initialized;

    private void step() {
      if (!initialized) {
        initializeNextSource();
        return;
      }
      var frame = frames.getLast();
      if (frame.next < frame.minimum) {
        frames.removeLast();
        if (frames.isEmpty()) {
          state = Status.INFEASIBLE;
        }
        return;
      }
      int source = order[frame.order];
      long amount = frame.next--;
      chosen[source] = amount;
      int nextOrder = frame.order + 1;
      if (nextOrder == order.length) {
        state = Status.FEASIBLE;
        return;
      }
      int group = supplyGroups[source];
      int nextGroup = supplyGroups[order[nextOrder]];
      long remaining = group == nextGroup ? frame.remaining - amount : required(nextGroup);
      push(nextOrder, remaining);
    }

    private void initializeNextSource() {
      if (setupGroup == groups.length) {
        initialized = true;
        if (order.length == 0) {
          state = Status.FEASIBLE;
        } else {
          push(0, required(supplyGroups[order[0]]));
        }
        return;
      }
      var group = groups[setupGroup];
      if (setupPosition < 0) {
        setupPosition = group.supplyIndices.size() - 1;
        setupSuffix = 0;
      }
      int source = group.supplyIndices.get(setupPosition);
      int index = setupOffset + setupPosition;
      order[index] = source;
      suffix[index] = setupSuffix;
      setupSuffix = Math.addExact(setupSuffix, supplies.get(source).amount());
      if (--setupPosition < 0) {
        setupOffset += group.supplyIndices.size();
        setupGroup++;
      }
    }

    private long required(int group) {
      return groups[group].capacity - groups[group].available;
    }

    private void push(int index, long remaining) {
      frames.add(new PhysicalFrame(index, remaining, supplies.get(order[index]).amount(), suffix[index]));
    }

    private void reject() {
      if (state != Status.FEASIBLE) {
        throw new IllegalStateException("No physical fuel composition to reject");
      }
      state = frames.isEmpty() ? Status.INFEASIBLE : Status.PENDING;
    }

    @Override
    public void close() {
      frames.clear();
      order = null;
      suffix = null;
      chosen = null;
    }
  }

  private final List<Demand> demands;
  private final List<Supply> supplies;
  private Group[] groups = new Group[0];
  private Group[] sortBuffer;
  private Map<GroupKey, Group> preparingGroups = new HashMap<>();
  private List<Group> groupOrder = new ArrayList<>();
  private final int[] supplyGroups;
  private int[] binDemandIndexes = new int[0];
  private final ArrayList<Frame> stack = new ArrayList<>();
  private Setup setup = Setup.DEMANDS;
  private int setupIndex;
  private int setupSource;
  private long totalRuns;
  private int sortWidth = 1;
  private int sortStart;
  private int sortWrite = -1;
  private int sortLeft;
  private int sortRight;
  private int sortLeftEnd;
  private int sortRightEnd;
  private int binDemand;
  private int binRun;
  private int binIndex;
  private Status status = Status.PENDING;
  private long states;
  private long witnessRevision;
  private PhysicalChoices physicalChoices;
  private boolean closed;

  /**
   * Expands one detached witness in original demand/supply order. Each supply
   * initialization, group balance and physical slice shares the caller's work;
   * rejecting the underlying witness permanently invalidates this cursor.
   */
  public final class WitnessCursor implements AutoCloseable {
    private final long revision = witnessRevision;
    private long[] remaining = new long[supplies.size()];
    private long[] groupRemaining = new long[groups.length];
    private int initializedSupplies;
    private int demand;
    private int initializedGroups;
    private int supply;
    private boolean closed;

    private WitnessCursor() {
      if (totalRuns == 0) {
        demand = demands.size();
      }
    }

    public boolean complete() {
      requireCurrent();
      return demand == demands.size();
    }

    public int advance(int budget, Consumer<Operation> consume) {
      requireCurrent();
      Objects.requireNonNull(consume, "consume");
      if (budget < 0) {
        throw new IllegalArgumentException("Negative physical fuel witness budget");
      }
      int used = 0;
      while (demand < demands.size() && used < budget) {
        used++;
        if (initializedSupplies < supplies.size()) {
          remaining[initializedSupplies] = physicalChoices == null
              ? supplies.get(initializedSupplies).amount() : physicalChoices.chosen[initializedSupplies];
          initializedSupplies++;
        } else if (initializedGroups < groups.length) {
          groupRemaining[initializedGroups] = groups[initializedGroups].usedByDemand[demand];
          initializedGroups++;
        } else if (supply < supplies.size()) {
          int index = supply++;
          int group = supplyGroups[index];
          long amount = Math.min(remaining[index], groupRemaining[group]);
          remaining[index] -= amount;
          groupRemaining[group] -= amount;
          if (amount > 0) {
            consume.accept(new Operation(demand, index, amount));
            requireCurrent();
          }
        } else {
          demand++;
          initializedGroups = 0;
          supply = 0;
        }
      }

      return used;
    }

    private void requireCurrent() {
      if (closed || FuelHeatAllocation.this.closed || status != Status.FEASIBLE || revision != witnessRevision) {
        throw new IllegalStateException("Physical fuel witness is no longer current");
      }
    }

    @Override
    public void close() {
      closed = true;
      remaining = null;
      groupRemaining = null;
    }
  }

  public WitnessCursor beginWitness() {
    requireOpen();
    if (status != Status.FEASIBLE) {
      throw new IllegalStateException("No complete fuel allocation");
    }

    return new WitnessCursor();
  }

  public FuelHeatAllocation(List<Demand> demands, List<Supply> supplies) {
    this.demands = List.copyOf(demands);
    this.supplies = List.copyOf(supplies);
    supplyGroups = new int[this.supplies.size()];
    if (this.demands.isEmpty()) {
      status = Status.FEASIBLE;
      finishSetup();
    } else if (this.demands.size() == 1 && this.demands.getFirst().runs() > MAX_RUNS) {
      status = Status.INCONCLUSIVE;
      finishSetup();
    }
  }

  public FuelHeatAllocation(long demandPerRun, int runs, List<Supply> supplies) {
    this(List.of(new Demand(demandPerRun, runs, "fuel")), supplies);
  }

  private void advanceSetup() {
    switch (setup) {
      case DEMANDS -> {
        if (setupIndex < demands.size()) {
          totalRuns = Math.addExact(totalRuns, demands.get(setupIndex++).runs());
          if (totalRuns > MAX_RUNS) {
            status = Status.INCONCLUSIVE;
            finishSetup();
          }
        } else if (totalRuns == 0) {
          status = Status.FEASIBLE;
          finishSetup();
        } else {
          setupIndex = 0;
          setup = Setup.SUPPLIES;
        }
      }
      case SUPPLIES -> {
        if (setupIndex < supplies.size()) {
          var supply = supplies.get(setupIndex);
          var key = new GroupKey(supply.selector(), supply.burnTime(), supply.returnsContainer());
          var group = preparingGroups.get(key);
          if (group == null) {
            group = new Group(key);
            preparingGroups.put(key, group);
            groupOrder.add(group);
          }
          group.available = Math.addExact(group.available, supply.amount());
          group.capacity = group.available;
          group.supplyIndices.add(setupIndex++);
        } else {
          groups = new Group[groupOrder.size()];
          sortBuffer = new Group[groups.length];
          setupIndex = 0;
          setup = Setup.GROUP_COPY;
        }
      }
      case GROUP_COPY -> {
        if (setupIndex < groups.length) {
          groups[setupIndex] = groupOrder.get(setupIndex);
          setupIndex++;
        } else {
          preparingGroups = null;
          groupOrder = null;
          setupIndex = 0;
          setup = groups.length < 2 ? Setup.GROUP_INDEX : Setup.GROUP_SORT;
        }
      }
      case GROUP_SORT -> sortNextGroup();
      case GROUP_INDEX -> {
        if (setupIndex == groups.length) {
          sortBuffer = null;
          binDemandIndexes = new int[(int) totalRuns];
          setup = Setup.BINS;
        } else {
          var group = groups[setupIndex];
          if (group.usedByDemand == null) {
            group.usedByDemand = new long[demands.size()];
            setupSource = 0;
          } else if (setupSource < group.supplyIndices.size()) {
            supplyGroups[group.supplyIndices.get(setupSource++)] = setupIndex;
          } else {
            setupIndex++;
          }
        }
      }
      case BINS -> {
        if (binDemand == demands.size()) {
          stack.add(new Frame(binDemandIndexes[0], groups.length));
          finishSetup();
        } else if (binRun < demands.get(binDemand).runs()) {
          binDemandIndexes[binIndex++] = binDemand;
          binRun++;
        } else {
          binDemand++;
          binRun = 0;
        }
      }
      case COMPLETE -> throw new IllegalStateException("Fuel setup is complete");
    }
  }

  private void finishSetup() {
    preparingGroups = null;
    groupOrder = null;
    sortBuffer = null;
    setup = Setup.COMPLETE;
  }

  private void sortNextGroup() {
    if (sortWrite < 0) {
      if (sortStart == groups.length) {
        var previous = groups;
        groups = sortBuffer;
        sortBuffer = previous;
        if (sortWidth >= groups.length - sortWidth) {
          setup = Setup.GROUP_INDEX;
          setupIndex = 0;
        } else {
          sortWidth *= 2;
          sortStart = 0;
        }
        return;
      }
      sortLeft = sortStart;
      sortLeftEnd = (int) Math.min(groups.length, (long) sortStart + sortWidth);
      sortRight = sortLeftEnd;
      sortRightEnd = (int) Math.min(groups.length, (long) sortRight + sortWidth);
      sortWrite = sortStart;
    }
    if (sortLeft < sortLeftEnd
        && (sortRight == sortRightEnd || compareGroups(groups[sortLeft], groups[sortRight]) <= 0)) {
      sortBuffer[sortWrite++] = groups[sortLeft++];
    } else {
      sortBuffer[sortWrite++] = groups[sortRight++];
    }
    if (sortWrite == sortRightEnd) {
      sortStart = sortRightEnd;
      sortWrite = -1;
    }
  }

  private static int compareGroups(Group first, Group second) {
    int selector = first.selector.compareTo(second.selector);
    if (selector != 0) {
      return selector;
    }
    int burn = Integer.compare(second.burnTime, first.burnTime);
    return burn == 0 ? Boolean.compare(first.returnsContainer, second.returnsContainer) : burn;
  }

  public Status status() {
    requireOpen();
    return status;
  }

  private void requireOpen() {
    if (closed) {
      throw new IllegalStateException("Fuel allocation is closed");
    }
  }

  @Override
  public void close() {
    if (closed) {
      return;
    }
    closed = true;
    witnessRevision++;
    if (physicalChoices != null) {
      physicalChoices.close();
      physicalChoices = null;
    }
    stack.clear();
    groups = new Group[0];
    binDemandIndexes = new int[0];
    finishSetup();
  }

  /**
   * Rejects the current witness and resumes the bounded search for another one.
   * The caller must discard any detached payment operations built from the
   * rejected witness before advancing again.
   */
  public void rejectSolution() {
    requireOpen();
    if (status != Status.FEASIBLE) {
      throw new IllegalStateException("There is no feasible fuel allocation to reject");
    }
    witnessRevision++;
    if (physicalChoices != null) {
      physicalChoices.reject();
      status = Status.PENDING;
      return;
    }
    resumeHeatSearch();
  }

  private void resumeHeatSearch() {
    if (stack.isEmpty()) {
      // A zero-demand problem has exactly one empty witness.
      status = Status.INFEASIBLE;
      return;
    }
    beginRestore(stack.getLast());
    status = Status.PENDING;
  }

  /**
   * Advances at most {@code budget} setup entries, group transitions or physical
   * composition steps. The terminal proof bound counts heat candidates and
   * physical composition steps; setup and per-candidate scans consume caller
   * work without reducing the number of candidates the proof may examine.
   */
  public int advance(int budget) {
    requireOpen();
    if (budget < 0) {
      throw new IllegalArgumentException("Negative fuel allocation budget");
    }
    int used = 0;
    while (status == Status.PENDING && used < budget) {
      if (setup != Setup.COMPLETE) {
        used++;
        advanceSetup();
        continue;
      }
      if (physicalChoices != null) {
        if (states == MAX_STATES) {
          status = Status.INCONCLUSIVE;
          break;
        }
        used++;
        states++;
        if (physicalChoices.state == Status.PENDING) {
          physicalChoices.step();
        }
        if (physicalChoices.state == Status.FEASIBLE) {
          status = Status.FEASIBLE;
        } else if (physicalChoices.state == Status.INFEASIBLE) {
          physicalChoices.close();
          physicalChoices = null;
          resumeHeatSearch();
        }
        continue;
      }
      used++;
      advanceFrame();
    }
    return used;
  }

  public long allocated(int demandIndex, int supplyIndex) {
    requireOpen();
    if (status != Status.FEASIBLE) {
      throw new IllegalStateException("No complete fuel allocation");
    }
    if (demandIndex < 0 || demandIndex >= demands.size()) {
      throw new IndexOutOfBoundsException(demandIndex);
    }
    if (supplyIndex < 0 || supplyIndex >= supplies.size()) {
      throw new IndexOutOfBoundsException(supplyIndex);
    }
    if (totalRuns == 0) {
      return 0;
    }
    var group = groups[supplyGroups[supplyIndex]];
    var remaining = new long[group.supplyIndices.size()];
    for (int index = 0; index < group.supplyIndices.size(); index++) {
      int source = group.supplyIndices.get(index);
      remaining[index] = physicalChoices == null ? supplies.get(source).amount() : physicalChoices.chosen[source];
    }
    for (int row = 0; row <= demandIndex; row++) {
      long rowRemaining = group.usedByDemand[row];
      for (int position = 0; position < group.supplyIndices.size(); position++) {
        int sourceIndex = group.supplyIndices.get(position);
        long amount = Math.min(remaining[position], rowRemaining);
        if (row == demandIndex && sourceIndex == supplyIndex) {
          return amount;
        }
        remaining[position] -= amount;
        rowRemaining -= amount;
      }
    }
    throw new IllegalStateException("Fuel supply is not indexed");
  }

  private void advanceFrame() {
    var frame = stack.getLast();
    var demand = demands.get(frame.demandIndex);
    switch (frame.phase) {
      case SETUP -> initializeFrameGroup(frame, demand);
      case NEXT -> {
        if (states == MAX_STATES) {
          status = Status.INCONCLUSIVE;
        } else {
          states++;
          if (frame.exhausted) {
            exhaustFrame();
          } else if (frame.first) {
            frame.first = false;
            beginHeatCheck(frame);
          } else {
            frame.index = 0;
            frame.phase = Frame.Phase.CARRY;
          }
        }
      }
      case CARRY -> {
        if (frame.index == groups.length) {
          frame.exhausted = true;
          exhaustFrame();
        } else if (frame.choices[frame.index] == frame.limits[frame.index]) {
          frame.choices[frame.index++] = 0;
        } else {
          frame.choices[frame.index]++;
          beginHeatCheck(frame);
        }
      }
      case HEAT -> checkHeatGroup(frame, demand);
      case MINIMAL -> checkMinimalGroup(frame, demand);
      case APPLY -> {
        if (frame.index < groups.length) {
          int index = frame.index++;
          groups[index].available -= frame.choices[index];
          groups[index].usedByDemand[frame.demandIndex] += frame.choices[index];
        } else {
          // choices remain untouched until this frame's applied proof has
          // been fully restored, including while any child is in progress.
          frame.applied = frame.choices;
          frame.phase = Frame.Phase.WAITING;
          if (stack.size() == binDemandIndexes.length) {
            physicalChoices = new PhysicalChoices();
          } else {
            stack.add(new Frame(binDemandIndexes[stack.size()], groups.length));
          }
        }
      }
      case RESTORE -> {
        if (frame.index < groups.length) {
          int index = frame.index++;
          groups[index].available += frame.applied[index];
          groups[index].usedByDemand[frame.demandIndex] -= frame.applied[index];
        } else {
          frame.applied = null;
          frame.phase = Frame.Phase.NEXT;
        }
      }
      case WAITING -> throw new IllegalStateException("Applied fuel frame is waiting for its dependent proof");
    }
  }

  private void initializeFrameGroup(Frame frame, Demand demand) {
    if (frame.index < groups.length) {
      int index = frame.index++;
      var group = groups[index];
      if (group.selector.equals(demand.selector())) {
        long limit = Math.min(group.available, 1 + (demand.perRun() - 1) / group.burnTime);
        frame.limits[index] = limit;
        frame.possibleHeat = addCapped(
            frame.possibleHeat, cappedHeat(limit, group.burnTime, demand.perRun()), demand.perRun());
      }
    } else {
      frame.exhausted = frame.possibleHeat < demand.perRun();
      frame.phase = Frame.Phase.NEXT;
    }
  }

  private void beginHeatCheck(Frame frame) {
    frame.index = 0;
    frame.heat = 0;
    frame.smallestBurnIndex = -1;
    frame.phase = Frame.Phase.HEAT;
  }

  private void checkHeatGroup(Frame frame, Demand demand) {
    if (frame.index < groups.length) {
      int index = frame.index++;
      var group = groups[index];
      if (frame.choices[index] > 0 && !group.selector.equals(demand.selector())) {
        frame.phase = Frame.Phase.NEXT;
        return;
      }
      frame.heat = addCapped(
          frame.heat, cappedHeat(frame.choices[index], group.burnTime, demand.perRun()), demand.perRun());
      if (frame.choices[index] > 0
          && (frame.smallestBurnIndex == -1 || group.burnTime < groups[frame.smallestBurnIndex].burnTime)) {
        frame.smallestBurnIndex = index;
      }
    } else if (frame.heat < demand.perRun()) {
      frame.phase = Frame.Phase.NEXT;
    } else {
      frame.index = 0;
      frame.heat = 0;
      frame.phase = Frame.Phase.MINIMAL;
    }
  }

  private void checkMinimalGroup(Frame frame, Demand demand) {
    if (frame.index < groups.length) {
      int index = frame.index++;
      long amount = frame.choices[index] - (index == frame.smallestBurnIndex ? 1 : 0);
      frame.heat = addCapped(
          frame.heat, cappedHeat(amount, groups[index].burnTime, demand.perRun()), demand.perRun());
    } else if (frame.heat >= demand.perRun()) {
      frame.phase = Frame.Phase.NEXT;
    } else {
      frame.index = 0;
      frame.phase = Frame.Phase.APPLY;
    }
  }

  private void exhaustFrame() {
    stack.removeLast();
    if (stack.isEmpty()) {
      status = Status.INFEASIBLE;
    } else {
      beginRestore(stack.getLast());
    }
  }

  private void beginRestore(Frame frame) {
    if (frame.applied == null) {
      throw new IllegalStateException("Fuel frame has no applied proof to restore");
    }
    frame.index = 0;
    frame.phase = Frame.Phase.RESTORE;
  }

  private static long cappedHeat(long amount, int burnTime, long cap) {
    long enough = 1 + (cap - 1) / burnTime;
    return amount >= enough ? cap : amount * burnTime;
  }

  private static long addCapped(long left, long right, long cap) {
    return left >= cap - right ? cap : left + right;
  }

}
