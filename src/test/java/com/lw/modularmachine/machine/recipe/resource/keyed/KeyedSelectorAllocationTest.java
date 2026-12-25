package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData.Amount;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Status;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyedSelectorAllocationTest {

    private static final ResourceLocation KEY = ResourceLocation.parse("test:aer");

    @Test
    void wrongSelectorCannotFundTheClaim() {
        var small = new Hatch(new Object(), 3);
        var large = new Hatch(new Object(), 100);
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 4, "hot")),
                List.of(view(small, "hot"), view(large, "cold")),
                false)) {
            complete(plan);
            assertEquals(Status.REJECTED, plan.status());
        }
    }

    @Test
    void emptySelectorOnlyUsesUnmarkedHatches() {
        var marked = new Hatch(new Object(), 100);
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 1, "")),
                List.of(view(marked, "hot")),
                false)) {
            complete(plan);
            assertEquals(Status.REJECTED, plan.status());
        }
    }

    @Test
    void twoSelectorViewsCannotSpendTheSamePhysicalStockTwice() {
        var address = new Object();
        var first = new Hatch(address, 10);
        var second = new Hatch(address, 10);
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 6, "a"), new Amount(KEY, 6, "b")),
                List.of(view(first, "a"), view(second, "b")),
                false)) {
            complete(plan);
            assertEquals(Status.REJECTED, plan.status());
        }
    }

    @Test
    void sharedAddressStillExposesBothSelectorsWithoutDuplicatingCapacity() {
        var address = new Object();
        var first = new Hatch(address, 10);
        var second = new Hatch(address, 10);
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 4, "a"), new Amount(KEY, 6, "b")),
                List.of(view(first, "a"), view(second, "b")),
                false)) {
            complete(plan);
            assertEquals(Status.READY, plan.status());
        }
    }

    @Test
    void sharedNetworkLeavesItsOnlyEligibleSelectorFunded() {
        for (boolean networkFirst : List.of(true, false)) {
            var network = new Hatch(new Object(), 10);
            var local = new Hatch(new Object(), 10);
            var hatches = networkFirst ? List.of(view(network, "a"), view(network, "b"), view(local, "a")) : List
                    .of(view(local, "a"), view(network, "a"), view(network, "b"));
            try (var plan = new KeyedRecipeExecution.Allocation(
                    List.of(new Amount(KEY, 10, "a"), new Amount(KEY, 10, "b")),
                    hatches,
                    false)) {
                complete(plan);
                assertEquals(Status.READY, plan.status());
                assertTrue(plan.selectionRebindCurrent());
            }
        }
    }

    @Test
    void reassignsMultipleEarlierSelectorsAlongAnAlternatingPath() {
        var firstNetwork = new Hatch(new Object(), 10);
        var secondNetwork = new Hatch(new Object(), 10);
        var local = new Hatch(new Object(), 10);
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 10, "a"), new Amount(KEY, 10, "b"), new Amount(KEY, 10, "c")),
                List.of(
                        view(firstNetwork, "a"),
                        view(firstNetwork, "c"),
                        view(secondNetwork, "a"),
                        view(secondNetwork, "b"),
                        view(local, "b")),
                false)) {
            complete(plan);
            assertEquals(Status.READY, plan.status());
            assertTrue(plan.selectionRebindCurrent());
        }
    }

    @Test
    void reroutingStillRejectsInsufficientPhysicalStock() {
        var network = new Hatch(new Object(), 10);
        var local = new Hatch(new Object(), 9);
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 10, "a"), new Amount(KEY, 10, "b")),
                List.of(view(network, "a"), view(network, "b"), view(local, "a")),
                false)) {
            complete(plan);
            assertEquals(Status.REJECTED, plan.status());
        }
    }

    @Test
    void sharedKeyCapacityIsNotDuplicatedByALargerTotalAllowance() {
        var network = new Hatch(new Object(), 10, 100);
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 6, "a"), new Amount(KEY, 6, "b")),
                List.of(view(network, "a"), view(network, "b")),
                false)) {
            complete(plan);
            assertEquals(Status.REJECTED, plan.status());
        }
    }

    @Test
    void existingNetworkStockMovesToTheSelectorWithoutAReplenishmentHatch() {
        for (boolean networkFirst : List.of(true, false)) {
            for (long supplied : List.of(0L, 10L)) {
                var network = new RefillHatch(10, 0, 0);
                var local = new RefillHatch(0, 10, supplied);
                var hatches = networkFirst ? List.of(view(network, "a"), view(network, "b"), view(local, "a")) : List
                        .of(view(local, "a"), view(network, "a"), view(network, "b"));
                try (var plan = new KeyedRecipeExecution.Allocation(
                        List.of(new Amount(KEY, 10, "a"), new Amount(KEY, 10, "b")),
                        hatches,
                        false,
                        true)) {
                    complete(plan);
                    assertEquals(Status.READY, plan.status());
                    assertTrue(plan.waiting());
                    var proof = new ReplenishmentProof();
                    complete(plan.recheck(proof));
                    assertEquals(Status.READY, plan.advanceRequests(1, proof::current).status());
                    assertEquals(10, local.requested);
                    assertEquals(0, network.requested);
                    assertEquals(10, network.stored);
                    assertEquals(0, local.stored);
                    assertFalse(plan.selectionRebindCurrent());
                }
            }
        }
    }

    @Test
    void replenishmentCanRerouteSeveralEarlierStockAssignments() {
        var firstNetwork = new RefillHatch(10, 0, 0);
        var secondNetwork = new RefillHatch(10, 0, 0);
        var local = new RefillHatch(0, 10, 10);
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 10, "a"), new Amount(KEY, 10, "b"), new Amount(KEY, 10, "c")),
                List.of(
                        view(firstNetwork, "a"),
                        view(firstNetwork, "c"),
                        view(secondNetwork, "a"),
                        view(secondNetwork, "b"),
                        view(local, "b")),
                false,
                true)) {
            complete(plan);
            assertEquals(Status.READY, plan.status());
            var proof = new ReplenishmentProof();
            complete(plan.recheck(proof));
            assertEquals(Status.READY, plan.advanceRequests(1, proof::current).status());
            assertEquals(10, local.requested);
            assertEquals(0, firstNetwork.requested + secondNetwork.requested);
        }
    }

    @Test
    void incompleteCombinedStockAndReplenishmentCannotPublishPartialHints() {
        var network = new RefillHatch(10, 0, 0);
        var local = new RefillHatch(0, 9, 10);
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 10, "a"), new Amount(KEY, 10, "b")),
                List.of(view(network, "a"), view(network, "b"), view(local, "a")),
                false,
                true)) {
            complete(plan);
            assertEquals(Status.REJECTED, plan.status());
            assertFalse(plan.waiting());
            assertEquals(0, local.requested + network.requested);
        }
    }

    @Test
    void sharedConfirmedSupplyIsCountedOnceAcrossSelectorViews() {
        var shared = new RefillHatch(0, 20, 10);
        var local = new RefillHatch(0, 10, 10);
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 10, "a"), new Amount(KEY, 10, "b")),
                List.of(view(shared, "a"), view(shared, "b"), view(local, "a")),
                false,
                true)) {
            complete(plan);
            assertEquals(Status.READY, plan.status());
            var proof = new ReplenishmentProof();
            complete(plan.recheck(proof));
            assertEquals(Status.READY, plan.advanceRequests(2, proof::current).status());
            assertEquals(10, local.requested);
            assertEquals(10, shared.requested);
        }
    }

    @Test
    void outstandingSharedDeliveryStaysAssignedToTheSelectorWithoutAnotherSource() {
        var shared = new RefillHatch(0, 10, 0);
        shared.requested = 10;
        var local = new RefillHatch(0, 10, 10);
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 10, "a"), new Amount(KEY, 10, "b")),
                List.of(view(shared, "a"), view(shared, "b"), view(local, "a")),
                false,
                true)) {
            complete(plan);
            assertEquals(Status.READY, plan.status());
            var proof = new ReplenishmentProof();
            complete(plan.recheck(proof));
            assertEquals(Status.READY, plan.advanceRequests(1, proof::current).status());
            assertEquals(10, local.requested);
            assertEquals(10, shared.requested);
        }
    }

    @Test
    void oneOutstandingSharedDeliveryCannotCoverTwoSelectors() {
        var shared = new RefillHatch(0, 10, 0);
        shared.requested = 10;
        try (var plan = new KeyedRecipeExecution.Allocation(
                List.of(new Amount(KEY, 10, "a"), new Amount(KEY, 10, "b")),
                List.of(view(shared, "a"), view(shared, "b")),
                false,
                true)) {
            complete(plan);
            assertEquals(Status.REJECTED, plan.status());
            assertFalse(plan.waiting());
            assertEquals(10, shared.requested);
        }
    }

    private static KeyedRecipeExecution.Hatch view(KeyedResourceHatch hatch, String selector) {
        return new KeyedRecipeExecution.Hatch(hatch, hatch.resourceAddress(), new HashSet<>(Set.of(selector)));
    }

    private static void complete(RecipeResourcePlanning plan) {
        for (int work = 0; plan.status() == Status.PENDING && work < 1000; work++) {
            assertEquals(1, plan.advance(1).workUsed());
        }
    }

    private static final class RefillHatch implements KeyedResourceHatch {

        private final long stored;
        private final long room;
        private final long supplied;
        private long requested;

        private RefillHatch(long stored, long room, long supplied) {
            this.stored = stored;
            this.room = room;
            this.supplied = supplied;
        }

        @Override
        public Object resourceAddress() {
            return this;
        }

        @Override
        public long available(ResourceLocation key) {
            return stored;
        }

        @Override
        public long totalAvailable() {
            return stored;
        }

        @Override
        public long space(ResourceLocation key) {
            return room;
        }

        @Override
        public long totalSpace() {
            return room;
        }

        @Override
        public boolean watchInput(ReplenishmentProof proof) {
            return true;
        }

        @Override
        public void watchOutput(ReplenishmentProof proof) {}

        @Override
        public long requestSpace() {
            return room - requested;
        }

        @Override
        public long requestSupply(ResourceLocation key, long maximum) {
            return Math.min(supplied, maximum);
        }

        @Override
        public long outstandingRequest(ResourceLocation key, ReplenishmentProof proof) {
            return requested;
        }

        @Override
        public long request(ResourceLocation key, long additional, ReplenishmentProof proof) {
            long accepted = Math.min(requestSpace(), additional);
            requested += accepted;
            return accepted;
        }

        @Override
        public RecipeResourceParticipant acquire(ResourceLocation key, long delta) {
            throw new AssertionError("Replenishment cannot acquire stock");
        }

        @Override
        public void publish() {
            throw new AssertionError("Replenishment cannot publish stock mutations");
        }
    }

    private record Hatch(Object address, long amount, long total) implements KeyedResourceHatch {

        private Hatch(Object address, long amount) {
            this(address, amount, amount);
        }

        @Override
        public Object resourceAddress() {
            return address;
        }

        @Override
        public long available(ResourceLocation key) {
            return amount;
        }

        @Override
        public long totalAvailable() {
            return total;
        }

        @Override
        public long space(ResourceLocation key) {
            return amount;
        }

        @Override
        public long totalSpace() {
            return amount;
        }

        @Override
        public boolean watchInput(ReplenishmentProof proof) {
            return true;
        }

        @Override
        public void watchOutput(ReplenishmentProof proof) {}

        @Override
        public RecipeResourceParticipant acquire(ResourceLocation key, long delta) {
            throw new AssertionError("Read-only allocation cannot acquire");
        }

        @Override
        public void publish() {
            throw new AssertionError("Read-only allocation cannot publish");
        }
    }
}
