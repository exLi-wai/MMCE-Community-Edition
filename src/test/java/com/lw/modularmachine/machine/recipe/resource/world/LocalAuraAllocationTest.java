package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.recipe.WorldPoolRecipeData.Claim;
import com.lw.modularmachine.machine.recipe.resource.world.LocalAuraAllocation.Node;
import com.lw.modularmachine.machine.recipe.resource.world.LocalAuraAllocation.Reservation;

import net.minecraft.core.BlockPos;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalAuraAllocationTest {

    @Test
    void mergesIdenticalFactoryRunClaimsBeforeAllocating() {
        var corner = new Node(new BlockPos(16, 64, 16), 10, 10, Long.MAX_VALUE);
        var west = new Node(new BlockPos(15, 64, 16), 10, 10, Long.MAX_VALUE);
        var north = new Node(new BlockPos(16, 64, 15), 10, 10, Long.MAX_VALUE);
        var nodes = List.of(corner, west, north);
        var run = new Claim("aura", 10, false, 0, 10);
        assertArrayEquals(new long[] { 10, 0, 0 }, LocalAuraAllocation.allocate(nodes, run.amount()));

        var batch = new WorldPoolExecution.ClaimBatch(true);
        assertTrue(batch.add(run));
        assertTrue(batch.add(run));
        var claims = batch.iterator();
        assertArrayEquals(new long[] { 0, 10, 10 }, LocalAuraAllocation.allocate(nodes, claims.next().amount()));
        assertFalse(claims.hasNext());
    }

    @Test
    void differentLimitsRemainSeparateAndClaimTotalsCannotWrap() {
        var batch = new WorldPoolExecution.ClaimBatch(true);
        var relaxed = new Claim("aura", Long.MAX_VALUE, false, 0, 20);
        var strict = new Claim("aura", 10, false, 0, 10);
        assertTrue(batch.add(relaxed));
        assertTrue(batch.add(strict));
        assertFalse(batch.add(relaxed));
        var claims = batch.iterator();
        assertEquals(strict, claims.next());
        assertEquals(relaxed, claims.next());
        assertFalse(claims.hasNext());
    }

    @Test
    void cornerCannotConsumeBothEndSpotsHeadroom() {
        var corner = new Node(new BlockPos(16, 64, 16), 10, 10, Long.MAX_VALUE);
        var west = new Node(new BlockPos(15, 64, 16), 10, 10, Long.MAX_VALUE);
        var north = new Node(new BlockPos(16, 64, 15), 10, 10, Long.MAX_VALUE);

        assertArrayEquals(new long[] { 0, 10, 10 }, LocalAuraAllocation.allocate(List.of(corner, west, north), 20));
        assertArrayEquals(new long[] { 10, 0, 10 }, LocalAuraAllocation.allocate(List.of(north, corner, west), 20));
        assertArrayEquals(new long[] { 10, 10, 0 }, LocalAuraAllocation.allocate(List.of(west, north, corner), 21));
    }

    @Test
    void fourChunkCornerPreservesEarlierClaimsAndUsesRemainingHeadroom() {
        var positions = List
                .of(new BlockPos(15, 64, 15), new BlockPos(16, 64, 15), new BlockPos(15, 64, 16), new BlockPos(16, 64, 16));
        for (int seed = 0; seed < 32; seed++) {
            var nodes = List.of(
                    new Node(positions.get(0), 3, seed % 5, seed % 4),
                    new Node(positions.get(1), 2, (seed + 1) % 7, Long.MAX_VALUE),
                    new Node(positions.get(2), 1, (seed + 2) % 4, Long.MAX_VALUE),
                    new Node(positions.get(3), 3, (seed + 3) % 6, Long.MAX_VALUE));
            for (int requested = 1; requested <= 8; requested++) {
                long expected = maximum(nodes, requested);
                assertEquals(expected, total(LocalAuraAllocation.allocate(nodes, requested)));
                assertEquals(expected, total(LocalAuraAllocation.allocate(nodes.reversed(), requested)));
            }
        }
    }

    @Test
    void adjacentSelectorOutputCountsEarlierReservationsAgainstItsOwnLimit() {
        var first = new BlockPos(14, 64, 15);
        var second = first.east();
        var reservations = Map.of(first, new Reservation(10, 90));
        var node = new Node(second, 100, 10, Long.MAX_VALUE);

        assertArrayEquals(new long[] { 0 }, LocalAuraAllocation.allocateReserved(List.of(node), reservations::get, 10));
    }

    @Test
    void relaxedSelectorCannotExceedAnEarlierAdjacentSelectorsLimit() {
        var first = new BlockPos(15, 64, 15);
        var second = first.east();
        var reservations = Map.of(first, new Reservation(10, 0));
        var node = new Node(second, 100, 100, Long.MAX_VALUE);

        assertArrayEquals(new long[] { 0 }, LocalAuraAllocation.allocateReserved(List.of(node), reservations::get, 10));
    }

    @Test
    void externalReservationIncludesItsOtherPreviouslyReservedNeighbors() {
        var first = new BlockPos(15, 64, 15);
        var reservations = Map.of(first, new Reservation(10, 10), first.west(), new Reservation(10, 100));
        var node = new Node(first.east(), 100, 100, Long.MAX_VALUE);

        assertArrayEquals(new long[] { 0 }, LocalAuraAllocation.allocateReserved(List.of(node), reservations::get, 10));
    }

    @Test
    void missingCornerReservationConstrainsBothSelectorCandidatesTogether() {
        var corner = new BlockPos(16, 64, 16);
        var west = corner.west();
        var north = corner.north();
        var reservations = Map.of(corner.north().west(), new Reservation(10, 5));
        var nodes = List.of(
                new Node(corner, 0, 100, Long.MAX_VALUE),
                new Node(west, 10, 100, Long.MAX_VALUE),
                new Node(north, 10, 100, Long.MAX_VALUE));

        assertEquals(5, total(LocalAuraAllocation.allocateReserved(nodes, reservations::get, 10)));
        assertEquals(5, total(LocalAuraAllocation.allocateReserved(nodes.reversed(), reservations::get, 10)));
    }

    @Test
    void separatedSelectorsKeepIndependentOutputHeadroom() {
        var first = new BlockPos(15, 64, 15);
        var reservations = Map.of(first, new Reservation(10, 0));
        var node = new Node(first.east(2), 100, 10, Long.MAX_VALUE);

        assertArrayEquals(new long[] { 10 }, LocalAuraAllocation.allocateReserved(List.of(node), reservations::get, 10));
    }

    @Test
    void multipleEarlierAnchorsPerChunkDoNotExpandTheCandidateComponent() {
        var positions = List
                .of(new BlockPos(15, 64, 15), new BlockPos(16, 64, 15), new BlockPos(15, 64, 16), new BlockPos(16, 64, 16));
        var reservations = new HashMap<BlockPos, Reservation>();
        for (int index = 0; index < positions.size(); index++) {
            reservations.put(positions.get(index).above(), new Reservation(1, index == 0 ? 7 : 12));
            reservations.put(positions.get(index).below(), new Reservation(1, 12));
        }
        var nodes = positions.stream().map(position -> new Node(position, 10, 100, Long.MAX_VALUE)).toList();

        assertEquals(35, total(LocalAuraAllocation.allocateReserved(nodes, reservations::get, 40)));
        assertEquals(35, total(LocalAuraAllocation.allocateReserved(nodes.reversed(), reservations::get, 40)));
    }

    @Test
    void sharedEarlierLimitsRequireReallocatingAcrossDisconnectedCandidates() {
        var first = new BlockPos(15, 64, 15);
        var nodes = List.of(
                new Node(first, 1, 10, Long.MAX_VALUE),
                new Node(first.east(2), 1, 10, Long.MAX_VALUE),
                new Node(first.south(2), 1, 10, Long.MAX_VALUE));
        var reservations = Map.of(first.east(), new Reservation(1, 1), first.south(), new Reservation(1, 1));
        var remaining = new TreeSet<>(nodes.stream().map(Node::position).toList());
        var positions = LocalAuraAllocation.takeComponent(remaining, reservations::containsKey);
        assertTrue(remaining.isEmpty());
        assertEquals(3, positions.size());
        var component = positions.stream()
                .map(position -> nodes.stream().filter(node -> node.position().equals(position)).findFirst().orElseThrow())
                .toList();
        assertArrayEquals(new long[] { 0, 1, 1 }, LocalAuraAllocation.allocateReserved(component, reservations::get, 2));
        assertArrayEquals(
                new long[] { 1, 1, 0 },
                LocalAuraAllocation.allocateReserved(nodes.reversed(), reservations::get, 2));
        assertEquals(2, total(LocalAuraAllocation.allocateReserved(nodes, reservations::get, 3)));
    }

    @Test
    void coupledFourCandidatesMatchIntegerEnumerationWithActiveLimits() {
        var positions = List
                .of(new BlockPos(15, 64, 15), new BlockPos(17, 64, 15), new BlockPos(15, 64, 17), new BlockPos(17, 64, 17));
        for (int seed = 0; seed < 32; seed++) {
            var reservations = Map.of(
                    new BlockPos(16, 64, 15),
                    new Reservation(1, seed % 5),
                    new BlockPos(15, 64, 16),
                    new Reservation(2, (seed + 1) % 6),
                    new BlockPos(17, 64, 16),
                    new Reservation(1, (seed + 2) % 7),
                    new BlockPos(16, 64, 17),
                    new Reservation(1, (seed + 3) % 5));
            var nodes = List.of(
                    new Node(positions.get(0), 3, 3 + seed % 3, Long.MAX_VALUE),
                    new Node(positions.get(1), 2, 2 + seed % 4, Long.MAX_VALUE),
                    new Node(positions.get(2), 1, 3 + seed % 5, Long.MAX_VALUE),
                    new Node(positions.get(3), 3, 2 + seed % 6, Long.MAX_VALUE));
            for (int requested = 1; requested <= 8; requested++) {
                long expected = maximumReserved(nodes, reservations, requested);
                var actual = LocalAuraAllocation.allocateReserved(nodes, reservations::get, requested);
                assertEquals(expected, total(actual));
                assertTrue(fitsReserved(nodes, reservations, actual));
                assertEquals(
                        expected,
                        total(LocalAuraAllocation.allocateReserved(nodes.reversed(), reservations::get, requested)));
            }
        }
    }

    @Test
    void coupledLongAmountsAdvanceByBoundsRatherThanIndividualAuraUnits() {
        var first = new BlockPos(15, 64, 15);
        long amount = Integer.MAX_VALUE;
        var nodes = List.of(
                new Node(first, amount, amount, Long.MAX_VALUE),
                new Node(first.east(2), amount, amount, Long.MAX_VALUE),
                new Node(first.south(2), amount, amount, Long.MAX_VALUE));
        var reservations = Map
                .of(first.east(), new Reservation(1, amount - 1), first.south(), new Reservation(1, amount - 1));
        var plan = new LocalAuraAllocation.Planning(nodes, reservations::get, 2 * (amount - 1));
        int work = 0;
        while (!plan.step()) {
            assertTrue(++work < 512);
        }
        assertArrayEquals(new long[] { 0, amount - 1, amount - 1 }, plan.result());
    }

    private static long maximumReserved(List<Node> nodes, Map<BlockPos, Reservation> reservations, int requested) {
        long best = 0;
        for (int first = 0; first <= nodes.get(0).capacity(); first++) {
            for (int second = 0; second <= nodes.get(1).capacity(); second++) {
                for (int third = 0; third <= nodes.get(2).capacity(); third++) {
                    for (int fourth = 0; fourth <= nodes.get(3).capacity(); fourth++) {
                        var amounts = new long[] { first, second, third, fourth };
                        long sum = total(amounts);
                        if (sum <= requested && fitsReserved(nodes, reservations, amounts)) {
                            best = Math.max(best, sum);
                        }
                    }
                }
            }
        }
        return best;
    }

    private static boolean fitsReserved(List<Node> nodes, Map<BlockPos, Reservation> reservations, long[] amounts) {
        for (int index = 0; index < nodes.size(); index++) {
            var node = nodes.get(index);
            long nearby = 0;
            for (int other = 0; other < nodes.size(); other++) {
                if (node.position().distManhattan(nodes.get(other).position()) <= 1) {
                    nearby += amounts[other];
                }
            }
            for (var prior : reservations.entrySet()) {
                if (node.position().distManhattan(prior.getKey()) == 1) {
                    nearby += prior.getValue().increase();
                }
            }
            if (amounts[index] > node.capacity() || nearby > node.reservedSpace() || amounts[index] > 0 && nearby > node.claimSpace()) {
                return false;
            }
        }
        for (var prior : reservations.entrySet()) {
            long added = 0;
            for (int index = 0; index < nodes.size(); index++) {
                if (prior.getKey().distManhattan(nodes.get(index).position()) <= 1) {
                    added += amounts[index];
                }
            }
            for (var other : reservations.entrySet()) {
                if (prior.getKey().distManhattan(other.getKey()) == 1) {
                    added += other.getValue().increase();
                }
            }
            if (added > prior.getValue().headroom()) {
                return false;
            }
        }
        return true;
    }

    private static long maximum(List<Node> nodes, int requested) {
        long best = 0;
        for (int first = 0; first <= 3; first++) {
            for (int second = 0; second <= 2; second++) {
                for (int third = 0; third <= 1; third++) {
                    for (int fourth = 0; fourth <= 3; fourth++) {
                        var amounts = new long[] { first, second, third, fourth };
                        long sum = total(amounts);
                        if (sum <= requested && fits(nodes, amounts)) {
                            best = Math.max(best, sum);
                        }
                    }
                }
            }
        }
        return best;
    }

    private static boolean fits(List<Node> nodes, long[] amounts) {
        for (int index = 0; index < nodes.size(); index++) {
            var node = nodes.get(index);
            long nearby = 0;
            for (int other = 0; other < nodes.size(); other++) {
                if (node.position().distManhattan(nodes.get(other).position()) <= 1) {
                    nearby += amounts[other];
                }
            }
            if (nearby > node.reservedSpace() || amounts[index] > 0 && nearby > node.claimSpace()) {
                return false;
            }
        }
        return true;
    }

    private static long total(long[] amounts) {
        long result = 0;
        for (long amount : amounts) {
            result += amount;
        }
        return result;
    }
}
