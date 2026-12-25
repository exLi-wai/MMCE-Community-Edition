package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Status;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class KeyedStartupRebindingTest {

    private static final ResourceLocation FIRST = ResourceLocation.parse("test:first");
    private static final ResourceLocation SECOND = ResourceLocation.parse("test:second");

    @Test
    void selectedInputCanBeReprovedAfterItsOriginalObserversInvalidate() {
        var hatch = new Hatch(20, 20, Map.of(FIRST, 12L));
        try (var plan = ready(List.of(Map.entry(FIRST, 8L)), List.of(hatch), false)) {
            var oldProofs = List.copyOf(hatch.observers);
            hatch.changeStock(FIRST, 10);
            assertTrue(oldProofs.stream().noneMatch(ReplenishmentProof::current));
            assertTrue(plan.selectionRebindCurrent());
            hatch.changeStock(FIRST, 8);
            assertTrue(plan.selectionRebindCurrent());
            hatch.changeStock(FIRST, 7);
            assertFalse(plan.selectionRebindCurrent());
        }
    }

    @Test
    void allSelectedKeysStillShareTheSameCurrentPhysicalAllowance() {
        var hatch = new Hatch(10, 10, Map.of(FIRST, 10L, SECOND, 10L));
        try (var plan = ready(List.of(Map.entry(FIRST, 4L), Map.entry(SECOND, 4L)), List.of(hatch, hatch), false)) {
            hatch.totalAvailable = 8;
            assertTrue(plan.selectionRebindCurrent());
            hatch.totalAvailable = 7;
            assertFalse(plan.selectionRebindCurrent());
            assertEquals(10, hatch.available(FIRST));
            assertEquals(10, hatch.available(SECOND));
        }
    }

    @Test
    void reproofCannotReplaceThePhysicalSourceWithAnotherFundedHatch() {
        var selected = new Hatch(20, 20, Map.of(FIRST, 10L));
        var alternate = new Hatch(20, 20, Map.of(FIRST, 10L));
        try (var plan = ready(List.of(Map.entry(FIRST, 8L)), List.of(selected, alternate), false)) {
            selected.changeStock(FIRST, 7);
            alternate.changeStock(FIRST, 100);
            assertFalse(plan.selectionRebindCurrent());
            selected.changeStock(FIRST, 10);
            selected.address = new Object();
            assertFalse(plan.selectionRebindCurrent());
        }
    }

    @Test
    void outputDeltasAreReprovedAgainstCurrentPerKeyAndSharedRoom() {
        var hatch = new Hatch(20, 20, Map.of());
        try (var plan = ready(List.of(Map.entry(FIRST, 4L), Map.entry(SECOND, 4L)), List.of(hatch), true)) {
            hatch.changeRoom(8);
            assertTrue(plan.selectionRebindCurrent());
            hatch.changeRoom(7);
            assertFalse(plan.selectionRebindCurrent());
        }
    }

    @Test
    void overflowKeepsTheOriginalPhysicalFirstRoutingProof() {
        var overflow = new Hatch(2, 2, Map.of());
        overflow.overflow = 20;
        var physical = new Hatch(5, 5, Map.of());
        try (var plan = ready(List.of(Map.entry(FIRST, 10L)), List.of(overflow, physical), true)) {
            assertTrue(plan.selectionRebindCurrent());
            physical.changeRoom(6);
            assertFalse(plan.selectionRebindCurrent());
            physical.changeRoom(5);
            overflow.overflow = 2;
            assertFalse(plan.selectionRebindCurrent());
        }
    }

    @Test
    void closedOrIncompleteSelectionsNeverBecomeBindable() {
        var hatch = new Hatch(20, 20, Map.of(FIRST, 10L));
        var plan = new KeyedRecipeExecution.Allocation(
                List.of(Map.entry(FIRST, 8L)),
                List.of(hatch).iterator(),
                false,
                false,
                false);
        assertFalse(plan.selectionRebindCurrent());
        finish(plan);
        assertTrue(plan.selectionRebindCurrent());
        plan.close();
        assertFalse(plan.selectionRebindCurrent());
    }

    private static KeyedRecipeExecution.Allocation ready(List<Map.Entry<ResourceLocation, Long>> claims, List<Hatch> hatches, boolean output) {
        var plan = new KeyedRecipeExecution.Allocation(claims, hatches.iterator(), output, false, false);
        finish(plan);
        assertEquals(Status.READY, plan.status());
        return plan;
    }

    private static void finish(KeyedRecipeExecution.Allocation plan) {
        int visits = 0;
        while (plan.status() == Status.PENDING) {
            assertEquals(1, plan.advance(1).workUsed());
            assertTrue(++visits < 1000);
        }
    }

    private static final class Hatch implements KeyedResourceHatch {

        private Object address = this;
        private final Map<ResourceLocation, Long> stock = new HashMap<>();
        private final Set<ReplenishmentProof> observers = new HashSet<>();
        private long totalAvailable;
        private long room;
        private long overflow;

        private Hatch(long totalAvailable, long room, Map<ResourceLocation, Long> stock) {
            this.totalAvailable = totalAvailable;
            this.room = room;
            this.stock.putAll(stock);
        }

        private void changeStock(ResourceLocation key, long amount) {
            stock.put(key, amount);
            invalidate();
        }

        private void changeRoom(long amount) {
            room = amount;
            invalidate();
        }

        private void invalidate() {
            List.copyOf(observers).forEach(ReplenishmentProof::invalidate);
        }

        @Override
        public Object resourceAddress() {
            return address;
        }

        @Override
        public long available(ResourceLocation key) {
            return stock.getOrDefault(key, 0L);
        }

        @Override
        public long totalAvailable() {
            return totalAvailable;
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
        public long overflowSpace() {
            return overflow;
        }

        @Override
        public boolean watchInput(ReplenishmentProof proof) {
            observers.add(proof);
            proof.onInvalidation(observers, () -> observers.remove(proof));
            return true;
        }

        @Override
        public void watchOutput(ReplenishmentProof proof) {
            watchInput(proof);
        }

        @Override
        public RecipeResourceParticipant acquire(ResourceLocation key, long delta) {
            throw new AssertionError("A rebinding proof must not acquire resource stock");
        }

        @Override
        public void publish() {
            throw new AssertionError("A rebinding proof must not publish resource changes");
        }
    }
}
