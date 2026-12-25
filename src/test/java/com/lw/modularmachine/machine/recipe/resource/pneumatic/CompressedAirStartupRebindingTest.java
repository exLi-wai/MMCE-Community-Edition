package com.lw.modularmachine.machine.recipe.resource.pneumatic;

import com.lw.modularmachine.api.recipe.CompressedAirRecipeData.Amount;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Status;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CompressedAirStartupRebindingTest {

    @Test
    void inputRebindingKeepsItsDeltaAndUsesTheCurrentAirAsTransactionBefore() {
        var hatch = new Hatch(20, 10, 0);
        try (var plan = ready(CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(2, 8))))) {
            hatch.setAir(30);
            assertNull(plan.selection());
            var fresh = plan.rebindSelection();
            assertNotNull(fresh);
            fresh.acquire();
            assertEquals(22, hatch.air);
            fresh.resolve(false);
            assertEquals(30, hatch.air);
        }
    }

    @Test
    void freshVolumeMustReproveEveryOriginalPressureThreshold() {
        var hatch = new Hatch(20, 10, 0);
        try (var plan = ready(CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(2, 8))))) {
            hatch.volume = 20;
            assertNull(plan.rebindSelection());
            hatch.volume = 5;
            hatch.setAir(15);
            var fresh = plan.rebindSelection();
            assertNotNull(fresh);
            fresh.acquire();
            fresh.resolve(true);
            assertEquals(7, hatch.air);
        }
    }

    @Test
    void laterPressureGroupsRecheckAirRemainingAfterTheirOriginalEarlierSlices() {
        var hatch = new Hatch(40, 10, 0);
        try (var plan = ready(
                CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(2, 15), new Amount(1.8F, 3))))) {
            hatch.setAir(20);
            assertTrue(hatch.air >= 18);
            assertNull(plan.rebindSelection());
            hatch.setAir(33);
            var fresh = plan.rebindSelection();
            assertNotNull(fresh);
            fresh.acquire();
            fresh.resolve(true);
            assertEquals(15, hatch.air);
        }
    }

    @Test
    void anotherFundedHatchCannotReplaceTheOriginalSelectedEndpoint() {
        var selected = new Hatch(20, 10, 0);
        var alternate = new Hatch(20, 10, 0);
        try (var plan = ready(
                CompressedAirRecipeExecution.inputs(List.of(selected, alternate), List.of(new Amount(2, 8))))) {
            selected.setAir(0);
            alternate.setAir(100);
            assertNull(plan.rebindSelection());
            selected.setAir(20);
            selected.current = false;
            assertNull(plan.rebindSelection());
        }
    }

    @Test
    void outputRebindingPreservesNewStockAndStillRequiresCurrentSpace() {
        var hatch = new Hatch(-4, 10, 10);
        try (var plan = ready(CompressedAirRecipeExecution.outputs(List.of(hatch), List.of(new Amount(0, 6))))) {
            hatch.setAir(30);
            hatch.space = 5;
            assertNull(plan.rebindSelection());
            hatch.space = 6;
            var fresh = plan.rebindSelection();
            assertNotNull(fresh);
            fresh.acquire();
            assertEquals(36, hatch.air);
            fresh.resolve(false);
            assertEquals(30, hatch.air);
            hatch.setAir(Integer.MAX_VALUE - 2);
            hatch.space = Integer.MAX_VALUE;
            assertNull(plan.rebindSelection());
        }
    }

    @Test
    void reboundBatchRetainsStrictBeforeAndVolumeChecksUntilAcquisition() {
        var hatch = new Hatch(20, 10, 0);
        try (var plan = ready(CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(2, 8))))) {
            hatch.setAir(30);
            var fresh = plan.rebindSelection();
            assertNotNull(fresh);
            hatch.setAir(31);
            assertFalse(fresh.current());
            assertThrows(IllegalStateException.class, fresh::acquire);
            fresh.resolve(false);
            assertEquals(31, hatch.air);
            var newer = plan.rebindSelection();
            assertNotNull(newer);
            hatch.volume = 5;
            assertFalse(newer.current());
            assertThrows(IllegalStateException.class, newer::acquire);
            newer.resolve(false);
            assertEquals(31, hatch.air);
        }
    }

    @Test
    void duplicateEndpointsRemainOnePhysicalInputAndClosedPlanningCannotRebind() {
        var hatch = new Hatch(20, 10, 0);
        var plan = ready(CompressedAirRecipeExecution.inputs(List.of(hatch, hatch), List.of(new Amount(2, 8))));
        hatch.setAir(30);
        var fresh = plan.rebindSelection();
        assertNotNull(fresh);
        plan.close();
        assertNull(plan.rebindSelection());
        fresh.acquire();
        fresh.resolve(true);
        assertEquals(22, hatch.air);
    }

    private static CompressedAirRecipeExecution.AirPlan ready(CompressedAirRecipeExecution.AirPlan plan) {
        int visits = 0;
        while (plan.status() == Status.PENDING) {
            assertEquals(1, plan.advance(1).workUsed());
            assertTrue(++visits < 1000);
        }
        assertEquals(Status.READY, plan.status());
        return plan;
    }

    private static final class Hatch implements CompressedAirHatch {

        private final List<Runnable> observers = new ArrayList<>();
        private int air;
        private int volume;
        private int space;
        private boolean current = true;

        private Hatch(int air, int volume, int space) {
            this.air = air;
            this.volume = volume;
            this.space = space;
        }

        private void setAir(int amount) {
            air = amount;
            List.copyOf(observers).forEach(Runnable::run);
        }

        @Override
        public boolean current() {
            return current;
        }

        @Override
        public int air() {
            return air;
        }

        @Override
        public int volume() {
            return volume;
        }

        @Override
        public int outputSpace() {
            return space;
        }

        @Override
        public Observation observeAirChanges(Runnable changed) {
            observers.add(changed);
            return () -> observers.remove(changed);
        }

        @Override
        public RecipeResourceParticipant acquireAirChange(int expectedAir, int expectedVolume, int delta) {
            assertEquals(expectedAir, air);
            assertEquals(expectedVolume, volume);
            air = Math.addExact(air, delta);
            return commit -> {
                if (!commit) {
                    air -= delta;
                }
            };
        }

        @Override
        public void publishAirChange() {}
    }
}
