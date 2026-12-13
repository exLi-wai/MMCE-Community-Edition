package com.lw.modularmachine.machine.recipe.allocation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import java.util.Arrays;

class FuelHeatAllocationTest {
  @Test
  void rejectingTheEmptyWitnessExhaustsTheZeroDemandProblem() {
    var allocation = new FuelHeatAllocation(List.of(), List.of());

    assertEquals(FuelHeatAllocation.Status.FEASIBLE, allocation.status());
    assertEquals(0, allocation.advance(0));
    allocation.rejectSolution();
    assertEquals(FuelHeatAllocation.Status.INFEASIBLE, allocation.status());
    assertEquals(0, allocation.advance(0));
    assertEquals(0, allocation.advance(16));
    assertEquals(FuelHeatAllocation.Status.INFEASIBLE, allocation.status());
  }

  @Test
  void rearrangesWholeFuelItemsAcrossIndependentRuns() {
    var supplies = List.of(
        new FuelHeatAllocation.Supply(9, 1, false),
        new FuelHeatAllocation.Supply(9, 1, false),
        new FuelHeatAllocation.Supply(2, 1, false),
        new FuelHeatAllocation.Supply(2, 1, false),
        new FuelHeatAllocation.Supply(2, 1, false));
    var oneWorkAtATime = solve(supplies, 1);
    var oneLargeStep = solve(supplies, 100_000);

    assertEquals(FuelHeatAllocation.Status.FEASIBLE, oneWorkAtATime.status());
    assertEquals(oneLargeStep.status(), oneWorkAtATime.status());
    assertEquals(2, consumed(oneWorkAtATime, 0, 2));
    assertEquals(2, consumed(oneWorkAtATime, 2, 5));
    assertEquals(2, consumed(oneLargeStep, 0, 2));
    assertEquals(2, consumed(oneLargeStep, 2, 5));
  }

  @Test
  void doesNotCombineHeatAcrossIndependentRunBoundaries() {
    var allocation = new FuelHeatAllocation(
        10,
        2,
        List.of(new FuelHeatAllocation.Supply(9, 1, false), new FuelHeatAllocation.Supply(2, 1, false)));
    while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
      allocation.advance(3);
    }

    assertEquals(FuelHeatAllocation.Status.INFEASIBLE, allocation.status());
  }

  @Test
  void containerFuelRemainsAnIndivisibleSingleItemSupply() {
    var allocation = new FuelHeatAllocation(
        10,
        1,
        List.of(new FuelHeatAllocation.Supply(6, 1, true), new FuelHeatAllocation.Supply(4, 1, true)));
    while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
      allocation.advance(2);
    }

    assertEquals(FuelHeatAllocation.Status.FEASIBLE, allocation.status());
    assertEquals(1, allocation.allocated(0, 0));
    assertEquals(1, allocation.allocated(0, 1));
  }

  @Test
  void smallFuelPackingCasesAgreeWithExhaustiveAssignment() {
    for (int firstBurn = 1; firstBurn <= 3; firstBurn++) {
      for (int secondBurn = 1; secondBurn <= 3; secondBurn++) {
        for (int firstAmount = 0; firstAmount <= 2; firstAmount++) {
          for (int secondAmount = 0; secondAmount <= 2; secondAmount++) {
            for (int demand = 1; demand <= 4; demand++) {
              for (int runs = 1; runs <= 3; runs++) {
                var supplies = List.of(
                    new FuelHeatAllocation.Supply(firstBurn, firstAmount, false),
                    new FuelHeatAllocation.Supply(secondBurn, secondAmount, false));
                var allocation = new FuelHeatAllocation(demand, runs, supplies);
                while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
                  allocation.advance(17);
                }

                assertEquals(
                    bruteForce(firstBurn, firstAmount, secondBurn, secondAmount, demand, runs),
                    allocation.status() == FuelHeatAllocation.Status.FEASIBLE,
                    "burn=" + firstBurn + "," + secondBurn + " amount=" + firstAmount + "," + secondAmount
                        + " demand=" + demand + " runs=" + runs);
              }
            }
          }
        }
      }
    }
  }

  @Test
  void boundedRunCountIsReportedAsInconclusive() {
    var allocation = new FuelHeatAllocation(1, 1025, List.of(new FuelHeatAllocation.Supply(1, 1025, false)));

    assertEquals(FuelHeatAllocation.Status.INCONCLUSIVE, allocation.status());
  }

  @Test
  void jointlyBacktracksAcrossFuelRowsSharingTheirSelector() {
    var allocation = new FuelHeatAllocation(
        List.of(new FuelHeatAllocation.Demand(10, 1, "fuel"), new FuelHeatAllocation.Demand(7, 1, "fuel")),
        List.of(
            new FuelHeatAllocation.Supply(9, 1, false, "fuel"),
            new FuelHeatAllocation.Supply(6, 1, false, "fuel"),
            new FuelHeatAllocation.Supply(4, 1, false, "fuel")));
    while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
      allocation.advance(1);
    }

    assertEquals(FuelHeatAllocation.Status.FEASIBLE, allocation.status());
    assertEquals(0, allocation.allocated(0, 0));
    assertEquals(1, allocation.allocated(0, 1));
    assertEquals(1, allocation.allocated(0, 2));
    assertEquals(1, allocation.allocated(1, 0));
    assertEquals(0, allocation.allocated(1, 1));
    assertEquals(0, allocation.allocated(1, 2));
  }

  @Test
  void differentSelectorsCannotShareOneSupplyGroup() {
    var allocation = new FuelHeatAllocation(
        List.of(new FuelHeatAllocation.Demand(5, 1, "first"), new FuelHeatAllocation.Demand(5, 1, "second")),
        List.of(
            new FuelHeatAllocation.Supply(5, 1, false, "first"),
            new FuelHeatAllocation.Supply(5, 1, false, "second")));
    while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
      allocation.advance(2);
    }

    assertEquals(FuelHeatAllocation.Status.FEASIBLE, allocation.status());
    assertEquals(1, allocation.allocated(0, 0));
    assertEquals(0, allocation.allocated(0, 1));
    assertEquals(0, allocation.allocated(1, 0));
    assertEquals(1, allocation.allocated(1, 1));
  }

  @Test
  void groupedFuelSlicesStayDisjointAcrossDemandRows() {
    var allocation = new FuelHeatAllocation(
        List.of(new FuelHeatAllocation.Demand(5, 1, "fuel"), new FuelHeatAllocation.Demand(5, 1, "fuel")),
        List.of(
            new FuelHeatAllocation.Supply(5, 1, false, "fuel"),
            new FuelHeatAllocation.Supply(5, 1, false, "fuel")));
    while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
      allocation.advance(4);
    }

    assertEquals(FuelHeatAllocation.Status.FEASIBLE, allocation.status());
    assertEquals(1, allocation.allocated(0, 0));
    assertEquals(0, allocation.allocated(0, 1));
    assertEquals(0, allocation.allocated(1, 0));
    assertEquals(1, allocation.allocated(1, 1));
  }

  @Test
  void physicalWitnessSlicesKeepOriginalSourceOrderAndTheSameGroupedAmounts() {
    var demands = List.of(
        new FuelHeatAllocation.Demand(10, 1, "fuel"),
        new FuelHeatAllocation.Demand(7, 1, "fuel"),
        new FuelHeatAllocation.Demand(5, 1, "other"));
    var supplies = List.of(
        new FuelHeatAllocation.Supply(4, 1, false, "fuel"),
        new FuelHeatAllocation.Supply(5, 1, true, "other"),
        new FuelHeatAllocation.Supply(9, 1, false, "fuel"),
        new FuelHeatAllocation.Supply(6, 1, false, "fuel"),
        new FuelHeatAllocation.Supply(4, Integer.MAX_VALUE + 17L, false, "unused"));
    var allocation = new FuelHeatAllocation(demands, supplies);
    while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
      assertTrue(allocation.advance(1) <= 1);
    }
    assertEquals(FuelHeatAllocation.Status.FEASIBLE, allocation.status());
    var expected = new ArrayList<FuelHeatAllocation.Operation>();
    for (int row = 0; row < demands.size(); row++) {
      for (int supply = 0; supply < supplies.size(); supply++) {
        long amount = allocation.allocated(row, supply);
        if (amount > 0) {
          expected.add(new FuelHeatAllocation.Operation(row, supply, amount));
        }
      }
    }
    var actual = new ArrayList<FuelHeatAllocation.Operation>();
    try (var witness = allocation.beginWitness()) {
      assertFalse(witness.complete());
      assertEquals(0, witness.advance(0, actual::add));
      assertTrue(actual.isEmpty());
      int visits = 0;
      while (!witness.complete()) {
        assertEquals(1, witness.advance(1, actual::add));
        assertTrue(++visits < 100, "A grouped witness must expand with bounded linear visits");
      }
      assertTrue(visits > supplies.size(), "Physical witness expansion must retain its setup across visits");
      assertEquals(0, witness.advance(64, actual::add));
    }
    assertEquals(expected, actual);
    assertEquals(
        List.of(
            new FuelHeatAllocation.Operation(0, 0, 1),
            new FuelHeatAllocation.Operation(0, 3, 1),
            new FuelHeatAllocation.Operation(1, 2, 1),
            new FuelHeatAllocation.Operation(2, 1, 1)),
        actual);
  }

  @Test
  void physicalWitnessNeverRevivesAfterARejectedSolutionAndReleasesOnClose() {
    var allocation = new FuelHeatAllocation(
        5, 1,
        List.of(
            new FuelHeatAllocation.Supply(5, 1, false),
            new FuelHeatAllocation.Supply(6, 1, false)));
    while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
      allocation.advance(1);
    }
    var oldWitness = allocation.beginWitness();
    var unused = new ArrayList<FuelHeatAllocation.Operation>();
    assertEquals(1, oldWitness.advance(1, unused::add));
    allocation.rejectSolution();
    assertThrows(IllegalStateException.class, () -> oldWitness.advance(0, unused::add));
    while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
      allocation.advance(1);
    }
    assertEquals(FuelHeatAllocation.Status.FEASIBLE, allocation.status());
    assertThrows(IllegalStateException.class, oldWitness::complete);
    oldWitness.close();
    var current = allocation.beginWitness();
    assertThrows(IllegalArgumentException.class, () -> current.advance(-1, unused::add));
    current.close();
    current.close();
    assertThrows(IllegalStateException.class, () -> current.advance(1, unused::add));
    assertTrue(unused.isEmpty(), "Neither rejected nor closed partial witnesses may emit a payment");
  }

  @Test
  void emptyPhysicalWitnessEmitsNoOperationsAndDoesNotChargeWork() {
    var allocation = new FuelHeatAllocation(List.of(), List.of(new FuelHeatAllocation.Supply(5, 1, false)));
    try (var witness = allocation.beginWitness()) {
      assertTrue(witness.complete());
      assertEquals(0, witness.advance(1, operation -> {
        throw new AssertionError("An empty demand cannot emit fuel consumption");
      }));
    }
    var impossible = new FuelHeatAllocation(5, 1, List.of());
    assertThrows(IllegalStateException.class, impossible::beginWitness);
  }

  @Test
  void sameHeatPhysicalCompositionsAgreeWithAnIndependentCapacityOracle() {
    for (int first = 0; first <= 3; first++) {
      for (int second = 0; second <= 3; second++) {
        for (int third = 0; third <= 2; third++) {
          var expected = new HashSet<List<Long>>();
          for (long a = 0; a <= first; a++) {
            for (long b = 0; b <= second; b++) {
              for (long c = 0; c <= third; c++) {
                if (a + b + c == 4) {
                  expected.add(List.of(a, b, c));
                }
              }
            }
          }
          try (var allocation = new FuelHeatAllocation(
              6, 2,
              List.of(
                  new FuelHeatAllocation.Supply(5, first, false),
                  new FuelHeatAllocation.Supply(5, second, false),
                  new FuelHeatAllocation.Supply(5, third, false)))) {
            var actual = new HashSet<List<Long>>();
            int work = 0;
            while (allocation.status() == FuelHeatAllocation.Status.PENDING
                || allocation.status() == FuelHeatAllocation.Status.FEASIBLE) {
              assertEquals(0, allocation.advance(0));
              while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
                work += allocation.advance(1);
                assertTrue(work < 2000, "Small physical compositions must terminate within their bounded work");
              }
              if (allocation.status() == FuelHeatAllocation.Status.FEASIBLE) {
                var amounts = List.of(allocation.allocated(0, 0), allocation.allocated(0, 1), allocation.allocated(0, 2));
                assertTrue(actual.add(amounts), "Each same-heat composition should be emitted once");
                allocation.rejectSolution();
              }
            }
            assertEquals(FuelHeatAllocation.Status.INFEASIBLE, allocation.status());
            assertEquals(expected, actual, "Physical capacities=" + first + "," + second + "," + third);
          }
        }
      }
    }
  }

  @Test
  void rejectingAMultiRunWitnessKeepsTheLeafAlternativesAndNeverDoubleReservesParents() {
    try (var allocation = new FuelHeatAllocation(
        5, 2,
        List.of(new FuelHeatAllocation.Supply(5, 2, false), new FuelHeatAllocation.Supply(6, 2, false)))) {
      var totals = new HashSet<List<Long>>();
      int work = 0;
      while (allocation.status() == FuelHeatAllocation.Status.PENDING
          || allocation.status() == FuelHeatAllocation.Status.FEASIBLE) {
        while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
          work += allocation.advance(1);
          assertTrue(work < 1000, "Multi-run alternatives must terminate");
        }
        if (allocation.status() == FuelHeatAllocation.Status.FEASIBLE) {
          long first = allocation.allocated(0, 0);
          long second = allocation.allocated(0, 1);
          assertTrue(first >= 0 && first <= 2 && second >= 0 && second <= 2);
          assertEquals(2, first + second, "Independent runs must each pay one whole fuel item");
          totals.add(List.of(first, second));
          allocation.rejectSolution();
        }
      }
      assertEquals(FuelHeatAllocation.Status.INFEASIBLE, allocation.status());
      assertEquals(Set.of(List.of(2L, 0L), List.of(1L, 1L), List.of(0L, 2L)), totals);
    }
  }

  @Test
  void hugePhysicalCompositionDomainsStopAsInconclusiveAndCloseInvalidatesTheirWitnesses() {
    long capacity = Long.MAX_VALUE / 4;
    var allocation = new FuelHeatAllocation(
        50_000, 1,
        List.of(new FuelHeatAllocation.Supply(1, capacity, false), new FuelHeatAllocation.Supply(1, capacity, false)));
    int work = 0;
    int witnesses = 0;
    while (allocation.status() == FuelHeatAllocation.Status.PENDING
        || allocation.status() == FuelHeatAllocation.Status.FEASIBLE) {
      if (allocation.status() == FuelHeatAllocation.Status.FEASIBLE) {
        witnesses++;
        allocation.rejectSolution();
      } else {
        int used = allocation.advance(257);
        assertTrue(used >= 0 && used <= 257);
        work += used;
        assertTrue(work <= 1_000_000, "Physical and heat searches must terminate within their bounded proof");
      }
    }
    assertTrue(witnesses > 0, "The physical composition domain must actually be entered before the proof bound");
    assertTrue(work > 100_000, "Per-candidate scans consume work without reducing the allowed proof states");
    assertEquals(FuelHeatAllocation.Status.INCONCLUSIVE, allocation.status());
    allocation.close();
    allocation.close();
    assertThrows(IllegalStateException.class, () -> allocation.advance(0));
    assertThrows(IllegalStateException.class, allocation::beginWitness);

    var solved = solve(List.of(new FuelHeatAllocation.Supply(10, 2, false)), 1);
    var witness = solved.beginWitness();
    solved.close();
    assertThrows(IllegalStateException.class, witness::complete);
    witness.close();
  }

  @Test
  void setupSortingAndFirstFrameBoundsRetainOneWorkSlicesAndTheOriginalHeatOrder() {
    var supplies = new ArrayList<FuelHeatAllocation.Supply>();
    for (int burn = 1; burn <= 64; burn++) {
      supplies.add(new FuelHeatAllocation.Supply(burn, 1, false));
    }
    try (var allocation = new FuelHeatAllocation(5, 1, supplies)) {
      assertEquals(FuelHeatAllocation.Status.PENDING, allocation.status());
      assertEquals(0, allocation.advance(0));
      for (int visit = 0; visit < supplies.size(); visit++) {
        assertEquals(1, allocation.advance(1));
        assertEquals(FuelHeatAllocation.Status.PENDING, allocation.status(), "Supply setup cannot be completed outside its work slice");
      }
      int work = supplies.size();
      while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
        assertEquals(1, allocation.advance(1));
        assertTrue(++work < 20_000, "The retained setup and frame scans must finish");
      }
      assertTrue(work >= 64 * 8, "Sorting, group indexes and heat checks must consume the same owner's work");
      assertEquals(FuelHeatAllocation.Status.FEASIBLE, allocation.status());
      for (int supply = 0; supply < supplies.size(); supply++) {
        assertEquals(supply == 63 ? 1 : 0, allocation.allocated(0, supply), "The original descending heat enumeration must remain unchanged");
      }
    }
  }

  @Test
  void stagedDemandTotalsKeepTheRunBoundAndZeroDemandWitnessSemantics() {
    var supplies = List.of(new FuelHeatAllocation.Supply(1, 1025, false));
    try (var tooMany = new FuelHeatAllocation(
        List.of(new FuelHeatAllocation.Demand(1, 0, "unused"), new FuelHeatAllocation.Demand(1, 1025, "fuel")), supplies)) {
      assertEquals(FuelHeatAllocation.Status.PENDING, tooMany.status());
      assertEquals(0, tooMany.advance(0));
      assertEquals(1, tooMany.advance(1));
      assertEquals(FuelHeatAllocation.Status.PENDING, tooMany.status());
      assertEquals(1, tooMany.advance(1));
      assertEquals(FuelHeatAllocation.Status.INCONCLUSIVE, tooMany.status());
      assertEquals(0, tooMany.advance(1024));
    }
    try (var empty = new FuelHeatAllocation(List.of(new FuelHeatAllocation.Demand(1, 0, "fuel")), supplies)) {
      assertEquals(0, empty.advance(0));
      while (empty.status() == FuelHeatAllocation.Status.PENDING) {
        assertEquals(1, empty.advance(1));
      }
      assertEquals(FuelHeatAllocation.Status.FEASIBLE, empty.status());
      assertEquals(0, empty.allocated(0, 0));
      try (var witness = empty.beginWitness()) {
        assertTrue(witness.complete());
        assertEquals(0, witness.advance(1, operation -> {
          throw new AssertionError("Zero run demand cannot produce a fuel slice");
        }));
      }
      empty.rejectSolution();
      assertEquals(FuelHeatAllocation.Status.INFEASIBLE, empty.status());
    }
  }

  @Test
  void completeHeatWitnessSequenceMatchesIndependentCombinatorialEnumerationAtEverySliceSize() {
    int[] burns = {5, 9, 6};
    int[] capacities = {2, 2, 2};
    var expected = referenceFuelSequence(burns, capacities, 10, 2);
    assertFalse(expected.isEmpty());
    for (int budget : new int[] {1, 7, 4096}) {
      try (var allocation = new FuelHeatAllocation(
          10, 2,
          List.of(
              new FuelHeatAllocation.Supply(burns[0], capacities[0], false),
              new FuelHeatAllocation.Supply(burns[1], capacities[1], false),
              new FuelHeatAllocation.Supply(burns[2], capacities[2], false)))) {
        var actual = new ArrayList<List<Long>>();
        int work = 0;
        while (allocation.status() == FuelHeatAllocation.Status.PENDING
            || allocation.status() == FuelHeatAllocation.Status.FEASIBLE) {
          while (allocation.status() == FuelHeatAllocation.Status.PENDING) {
            int used = allocation.advance(budget);
            assertTrue(used >= 0 && used <= budget);
            work += used;
            assertTrue(work < 200_000, "The small complete witness domain must terminate");
          }
          if (allocation.status() == FuelHeatAllocation.Status.FEASIBLE) {
            actual.add(List.of(allocation.allocated(0, 0), allocation.allocated(0, 1), allocation.allocated(0, 2)));
            allocation.rejectSolution();
          }
        }
        assertEquals(FuelHeatAllocation.Status.INFEASIBLE, allocation.status());
        assertEquals(expected, actual, "Changing work slices must preserve every witness and its original order");
      }
    }
  }

  @Test
  void closingDuringSetupOrPartialHeatTransitionsCannotExposeOrResumeAWitness() {
    for (int prefix : new int[] {0, 1, 8, 32, 64, 96, 128}) {
      var allocation = new FuelHeatAllocation(
          10, 2,
          List.of(
              new FuelHeatAllocation.Supply(5, 2, false),
              new FuelHeatAllocation.Supply(9, 2, false),
              new FuelHeatAllocation.Supply(6, 2, false)));
      for (int step = 0; step < prefix && allocation.status() == FuelHeatAllocation.Status.PENDING; step++) {
        allocation.advance(1);
      }
      if (allocation.status() == FuelHeatAllocation.Status.PENDING) {
        assertThrows(IllegalStateException.class, allocation::beginWitness);
      }
      allocation.close();
      allocation.close();
      assertThrows(IllegalStateException.class, () -> allocation.advance(0));
      assertThrows(IllegalStateException.class, allocation::beginWitness);
    }
  }

  private static List<List<Long>> referenceFuelSequence(int[] burns, int[] capacities, int demand, int runs) {
    var order = new Integer[burns.length];
    for (int index = 0; index < order.length; index++) {
      order[index] = index;
    }
    Arrays.sort(order, (first, second) -> Integer.compare(burns[second], burns[first]));
    var result = new ArrayList<List<Long>>();
    enumerateReferencePatterns(burns, capacities, capacities.clone(), order, demand, runs, new int[burns.length], order.length - 1, result);
    return result;
  }

  private static void enumerateReferencePatterns(int[] burns, int[] initial, int[] available, Integer[] order, int demand, int runs, int[] counts, int position, List<List<Long>> result) {
    if (position >= 0) {
      int source = order[position];
      int limit = Math.min(available[source], (demand + burns[source] - 1) / burns[source]);
      for (int amount = 0; amount <= limit; amount++) {
        counts[source] = amount;
        enumerateReferencePatterns(burns, initial, available, order, demand, runs, counts, position - 1, result);
      }
      return;
    }
    int heat = 0;
    int smallest = Integer.MAX_VALUE;
    for (int source = 0; source < burns.length; source++) {
      heat += burns[source] * counts[source];
      if (counts[source] > 0) {
        smallest = Math.min(smallest, burns[source]);
      }
    }
    if (heat < demand || heat - smallest >= demand) {
      return;
    }
    var remaining = available.clone();
    for (int source = 0; source < counts.length; source++) {
      remaining[source] -= counts[source];
    }
    if (runs > 1) {
      enumerateReferencePatterns(burns, initial, remaining, order, demand, runs - 1, new int[burns.length], order.length - 1, result);
    } else {
      var used = new ArrayList<Long>();
      for (int source = 0; source < initial.length; source++) {
        used.add((long) initial[source] - remaining[source]);
      }
      result.add(List.copyOf(used));
    }
  }

  private static FuelHeatAllocation solve(List<FuelHeatAllocation.Supply> supplies, int budget) {
    var allocation = new FuelHeatAllocation(10, 2, supplies);
    for (int tick = 0; tick < 100_000 && allocation.status() == FuelHeatAllocation.Status.PENDING; tick++) {
      assertTrue(allocation.advance(budget) <= budget);
    }
    assertTrue(allocation.status() != FuelHeatAllocation.Status.PENDING, "Fuel allocation did not finish");
    return allocation;
  }

  private static long consumed(FuelHeatAllocation allocation, int first, int end) {
    long amount = 0;
    for (int index = first; index < end; index++) {
      amount += allocation.allocated(0, index);
    }
    return amount;
  }

  private static boolean bruteForce(int firstBurn, int firstAmount, int secondBurn, int secondAmount, int demand, int runs) {
    int[] heat = new int[runs];
    return assign(firstBurn, 0, firstAmount, secondBurn, secondAmount, demand, heat, true);
  }

  private static boolean assign(
      int burn,
      int index,
      int amount,
      int secondBurn,
      int secondAmount,
      int demand,
      int[] heat,
      boolean firstSupply) {
    if (firstSupply && index == amount) {
      return assign(secondBurn, 0, secondAmount, secondBurn, secondAmount, demand, heat, false);
    }
    if (!firstSupply && index == amount) {
      for (int value : heat) {
        if (value < demand) {
          return false;
        }
      }
      return true;
    }
    for (int run = 0; run < heat.length; run++) {
      heat[run] += burn;
      if (assign(burn, index + 1, amount, secondBurn, secondAmount, demand, heat, firstSupply)) {
        heat[run] -= burn;
        return true;
      }
      heat[run] -= burn;
    }
    return assign(burn, index + 1, amount, secondBurn, secondAmount, demand, heat, firstSupply);
  }
}
