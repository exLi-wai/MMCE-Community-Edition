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
        var port = new Port(20, 10, 0);
        try (var plan = ready(CompressedAirRecipeExecution.inputs(List.of(port), List.of(new Amount(2, 8))))) {
            port.setAir(30);
            assertNull(plan.selection());
            var fresh = plan.rebindSelection();
            assertNotNull(fresh);
            fresh.acquire();
            assertEquals(22, port.air);
            fresh.resolve(false);
            assertEquals(30, port.air);
        }
    }

    @Test
    void freshVolumeMustReproveEveryOriginalPressureThreshold() {
        var port = new Port(20, 10, 0);
        try (var plan = ready(CompressedAirRecipeExecution.inputs(List.of(port), List.of(new Amount(2, 8))))) {
            port.volume = 20;
            assertNull(plan.rebindSelection());
            port.volume = 5;
            port.setAir(15);
            var fresh = plan.rebindSelection();
            assertNotNull(fresh);
            fresh.acquire();
            fresh.resolve(true);
            assertEquals(7, port.air);
        }
    }

    @Test
    void laterPressureGroupsRecheckAirRemainingAfterTheirOriginalEarlierSlices() {
        var port = new Port(40, 10, 0);
        try (var plan = ready(
                CompressedAirRecipeExecution.inputs(List.of(port), List.of(new Amount(2, 15), new Amount(1.8F, 3))))) {
            port.setAir(20);
            assertTrue(port.air >= 18);
            assertNull(plan.rebindSelection());
            port.setAir(33);
            var fresh = plan.rebindSelection();
            assertNotNull(fresh);
            fresh.acquire();
            fresh.resolve(true);
            assertEquals(15, port.air);
        }
    }

    @Test
    void anotherFundedPortCannotReplaceTheOriginalSelectedEndpoint() {
        var selected = new Port(20, 10, 0);
        var alternate = new Port(20, 10, 0);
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
        var port = new Port(-4, 10, 10);
        try (var plan = ready(CompressedAirRecipeExecution.outputs(List.of(port), List.of(new Amount(0, 6))))) {
            port.setAir(30);
            port.space = 5;
            assertNull(plan.rebindSelection());
            port.space = 6;
            var fresh = plan.rebindSelection();
            assertNotNull(fresh);
            fresh.acquire();
            assertEquals(36, port.air);
            fresh.resolve(false);
            assertEquals(30, port.air);
            port.setAir(Integer.MAX_VALUE - 2);
            port.space = Integer.MAX_VALUE;
            assertNull(plan.rebindSelection());
        }
    }

    @Test
    void reboundBatchRetainsStrictBeforeAndVolumeChecksUntilAcquisition() {
        var port = new Port(20, 10, 0);
        try (var plan = ready(CompressedAirRecipeExecution.inputs(List.of(port), List.of(new Amount(2, 8))))) {
            port.setAir(30);
            var fresh = plan.rebindSelection();
            assertNotNull(fresh);
            port.setAir(31);
            assertFalse(fresh.current());
            assertThrows(IllegalStateException.class, fresh::acquire);
            fresh.resolve(false);
            assertEquals(31, port.air);
            var newer = plan.rebindSelection();
            assertNotNull(newer);
            port.volume = 5;
            assertFalse(newer.current());
            assertThrows(IllegalStateException.class, newer::acquire);
            newer.resolve(false);
            assertEquals(31, port.air);
        }
    }

    @Test
    void duplicateEndpointsRemainOnePhysicalInputAndClosedPlanningCannotRebind() {
        var port = new Port(20, 10, 0);
        var plan = ready(CompressedAirRecipeExecution.inputs(List.of(port, port), List.of(new Amount(2, 8))));
        port.setAir(30);
        var fresh = plan.rebindSelection();
        assertNotNull(fresh);
        plan.close();
        assertNull(plan.rebindSelection());
        fresh.acquire();
        fresh.resolve(true);
        assertEquals(22, port.air);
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

    private static final class Port implements CompressedAirPort {

        private final List<Runnable> observers = new ArrayList<>();
        private int air;
        private int volume;
        private int space;
        private boolean current = true;

        private Port(int air, int volume, int space) {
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
