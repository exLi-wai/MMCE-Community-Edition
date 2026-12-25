package com.lw.modularmachine.machine.recipe.resource.pneumatic;

import com.lw.modularmachine.api.recipe.CompressedAirRecipeData.Amount;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompressedAirRecipeExecutionTest {

    @Test
    void equalPressureRunsPayTheSameDebitAsOneScaledAdmissionClaim() {
        var hatch = new Hatch(20);
        var hatches = List.<CompressedAirHatch>of(hatch);
        assertNotNull(prepared(hatches, List.of(new Amount(2, 16))));
        var payment = prepared(hatches, List.of(new Amount(2, 8), new Amount(2, 8)));
        assertNotNull(payment);
        payment.acquire();
        assertEquals(4, hatch.air());
        payment.resolve(false);
        assertEquals(20, hatch.air());
    }

    @Test
    void lowerPressureClaimsCanUseStockLeftByTheHigherPressureGroup() {
        var hatch = new Hatch(20);
        var hatches = List.<CompressedAirHatch>of(hatch);
        var payment = prepared(hatches, List.of(new Amount(1, 12), new Amount(2, 8)));
        assertNotNull(payment);
        assertNull(prepared(hatches, List.of(new Amount(1.5F, 12), new Amount(2, 8))));
        payment.acquire();
        payment.resolve(true);
        assertEquals(0, hatch.air());
    }

    @Test
    void volumeChangeInvalidatesTheSelectedPressureWithoutChangingAir() {
        var hatch = new Hatch(20);
        var hatches = List.<CompressedAirHatch>of(hatch);
        var payment = prepared(hatches, List.of(new Amount(2, 8)));
        assertNotNull(payment);
        assertTrue(payment.current());

        hatch.volume = 20;
        assertEquals(20, hatch.air());
        assertFalse(payment.current());
        assertThrows(IllegalStateException.class, payment::acquire);
        payment.resolve(false);
        assertEquals(20, hatch.air());
        assertNull(prepared(hatches, List.of(new Amount(2, 8))));

        var fresh = prepared(hatches, List.of(new Amount(1, 8)));
        assertNotNull(fresh);
        fresh.acquire();
        fresh.resolve(true);
        assertEquals(12, hatch.air());
    }

    @Test
    void laterVolumeChangeRollsBackEarlierAcquisition() {
        var first = new Hatch(20);
        var second = new Hatch(20);
        var payment = prepared(List.of(first, second), List.of(new Amount(2, 30)));
        assertNotNull(payment);
        first.afterAcquire = () -> second.volume = 20;

        assertThrows(IllegalStateException.class, payment::acquire);
        assertEquals(0, first.air());
        assertEquals(20, second.air());
        payment.resolve(false);
        assertEquals(20, first.air());
        assertEquals(20, second.air());
        assertFalse(payment.current());
    }

    @Test
    void zeroWorkDoesNotObserveStockAndOneWorkKeepsThePressureCursorPending() {
        var hatch = new Hatch(20);
        var plan = CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(2, 8)));
        assertEquals(0, hatch.reads);
        assertEquals(0, plan.advance(0).workUsed());
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.status());
        assertEquals(0, hatch.reads);
        assertNull(plan.selection());
        assertEquals(1, plan.advance(1).workUsed());
        assertEquals(0, hatch.reads);
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.status());
        var payment = finish(plan);
        assertNotNull(payment);
        assertEquals(20, hatch.air);
        payment.acquire();
        payment.resolve(true);
        assertEquals(12, hatch.air);
    }

    @Test
    void repeatedStockNotificationsDoNotStarveOneWorkPlanning() {
        var hatch = new Hatch(20);
        var plan = CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(2, 8)));

        for (int tick = 0; plan.status() == RecipeResourcePlanning.Status.PENDING && tick < 100; tick++) {
            assertEquals(1, plan.advance(1).workUsed());
            // Reproduce a live network that reports an inventory update every tick,
            // even while the endpoint continues to hold enough pressure.
            hatch.setAir(20 + tick);
        }

        assertEquals(RecipeResourcePlanning.Status.READY, plan.status());
        int before = hatch.air;
        var payment = plan.rebindSelection();
        assertNotNull(payment);
        payment.acquire();
        payment.resolve(true);
        assertEquals(before - 8, hatch.air);
    }

    @Test
    void refreshedStockPreservesItsAlreadyPlannedDebit() {
        var hatch = new Hatch(20);
        var plan = CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(2, 8)));
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(6).status());

        hatch.setAir(30);
        var payment = finish(plan);
        assertNotNull(payment);
        payment.acquire();
        payment.resolve(true);
        assertEquals(22, hatch.air);
    }

    @Test
    void refreshedEndpointCanBeRevisitedAfterTheAllocationCursorPassedIt() {
        var first = new Hatch(0);
        var second = new Hatch(0);
        var plan = CompressedAirRecipeExecution.inputs(List.of(first, second), List.of(new Amount(2, 8)));
        for (int step = 0; step < 8; step++) {
            assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(1).status());
        }

        second.setAir(20);
        var payment = finish(plan);
        assertNotNull(payment);
        payment.acquire();
        payment.resolve(true);
        assertEquals(0, first.air);
        assertEquals(12, second.air);
    }

    @Test
    void unchangedQueuedNotificationCannotRejectBeforeLaterReplenishmentIsRefreshed() {
        var first = new Hatch(0);
        var second = new Hatch(0);
        var plan = CompressedAirRecipeExecution.inputs(List.of(first, second), List.of(new Amount(2, 8)));
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(8).status());

        first.setAir(0);
        second.setAir(20);
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(1).status());
        var payment = finish(plan);
        assertNotNull(payment);
        payment.acquire();
        payment.resolve(true);
        assertEquals(0, first.air);
        assertEquals(12, second.air);
    }

    @Test
    void secondReplenishmentCanSatisfyPressureAfterTheFirstRemainsInsufficient() {
        var hatch = new Hatch(0);
        var plan = CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(2, 8)));
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(6).status());

        hatch.setAir(1);
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(1).status());
        hatch.setAir(20);
        assertNotNull(finish(plan));
        var payment = plan.rebindSelection();
        assertNotNull(payment);
        payment.acquire();
        payment.resolve(true);
        assertEquals(12, hatch.air);
    }

    @Test
    void repeatedReplenishmentPreservesEachAlreadyPlannedPartialDebit() {
        var hatch = new Hatch(1);
        var plan = CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(0, 8)));
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(6).status());
        assertEquals(1, hatch.air);

        hatch.setAir(3);
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(1).status());
        assertEquals(3, hatch.air);
        hatch.setAir(20);
        assertNotNull(finish(plan));
        var payment = plan.rebindSelection();
        assertNotNull(payment);
        payment.acquire();
        payment.resolve(true);
        assertEquals(12, hatch.air);
    }

    @Test
    void repeatedLowPressureChangesCannotStarveLaterFundedEndpoints() {
        var first = new Hatch(0);
        var middle = new Hatch(0);
        var last = new Hatch(20);
        var plan = CompressedAirRecipeExecution.inputs(List.of(first, middle, last), List.of(new Amount(2, 8)));
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(8).status());

        for (int step = 0; plan.status() == RecipeResourcePlanning.Status.PENDING && step < 32; step++) {
            first.setAir((step + 1) % 2);
            assertEquals(1, plan.advance(1).workUsed());
        }

        assertEquals(RecipeResourcePlanning.Status.READY, plan.status());
        int firstBefore = first.air;
        var payment = plan.rebindSelection();
        assertNotNull(payment);
        payment.acquire();
        payment.resolve(true);
        assertEquals(firstBefore, first.air);
        assertEquals(0, middle.air);
        assertEquals(12, last.air);
    }

    @Test
    void duplicatePhysicalEndpointsNeverContributeAnotherCopyOfInputOrOutputCapacity() {
        var hatch = new Hatch(20);
        hatch.space = 10;
        assertNull(prepared(List.of(hatch, hatch), List.of(new Amount(2, 30))));
        assertNull(finish(CompressedAirRecipeExecution.outputs(List.of(hatch, hatch), List.of(new Amount(0, 15)))));
        assertEquals(20, hatch.air);
        var payment = prepared(List.of(hatch, hatch), List.of(new Amount(2, 8), new Amount(1, 12)));
        assertNotNull(payment);
        payment.acquire();
        payment.resolve(false);
        assertEquals(20, hatch.air);
    }

    @Test
    void aggregationOverflowRejectsBeforeReadingAnyPhysicalEndpoint() {
        var hatch = new Hatch(20);
        var plan = CompressedAirRecipeExecution
                .inputs(List.of(hatch), List.of(new Amount(2, Long.MAX_VALUE), new Amount(2, 1)));
        for (int visit = 0; plan.status() == RecipeResourcePlanning.Status.PENDING && visit < 8; visit++) {
            assertEquals(1, plan.advance(1).workUsed());
            assertEquals(0, hatch.reads);
        }
        assertEquals(RecipeResourcePlanning.Status.REJECTED, plan.status());
        assertEquals(0, hatch.reads);
        assertNull(plan.selection());
    }

    @Test
    void outputPlanningCanFillNegativeNativeAirWithoutTreatingItAsInputStock() {
        var hatch = new Hatch(-4);
        hatch.space = 10;
        assertNull(prepared(List.of(hatch), List.of(new Amount(-1, 1))));
        var output = finish(CompressedAirRecipeExecution.outputs(List.of(hatch), List.of(new Amount(0, 6))));
        assertNotNull(output);
        output.acquire();
        assertEquals(2, hatch.air);
        output.resolve(false);
        assertEquals(-4, hatch.air);
    }

    @Test
    void manyAliasedEndpointsAndPressureGroupsResumeWithoutHoldingOrDebitingStock() {
        var hatches = new ArrayList<CompressedAirHatch>();
        for (int index = 0; index < 256; index++) {
            var hatch = new Hatch(20);
            hatches.add(hatch);
            hatches.add(hatch);
        }
        var plan = CompressedAirRecipeExecution.inputs(hatches, List.of(new Amount(1, 2_800), new Amount(2, 2_000)));
        for (int visit = 0; plan.status() == RecipeResourcePlanning.Status.PENDING && visit < 4096; visit++) {
            assertEquals(1, plan.advance(1).workUsed());
            assertEquals(20, ((Hatch) hatches.get(visit % hatches.size())).air);
        }
        var payment = plan.selection();
        assertNotNull(payment);
        payment.acquire();
        payment.resolve(true);
        assertEquals(320, hatches.stream().distinct().mapToInt(CompressedAirHatch::air).sum());
        assertFalse(payment.current());
    }

    @Test
    void zeroStockReplenishedAfterItsSliceIsRecapturedBeforeRejecting() {
        var first = new Hatch(0);
        var hatches = new ArrayList<CompressedAirHatch>();
        hatches.add(first);
        for (int index = 1; index < 65; index++) {
            hatches.add(new Hatch(0));
        }
        var plan = CompressedAirRecipeExecution.inputs(hatches, List.of(new Amount(2, 8)));
        while (first.reads == 0) {
            assertEquals(1, plan.advance(1).workUsed());
        }
        first.setAir(20);
        var payment = finish(plan);
        assertNotNull(payment);
        assertTrue(first.reads < 20, "A one-work continuation repeatedly rescanned the first endpoint");
        assertEquals(20, first.air);
        payment.acquire();
        payment.resolve(true);
        assertEquals(12, first.air);
    }

    @Test
    void unselectedLowPressureEndpointIsRecapturedAfterItsVolumeChanges() {
        var hatch = new Hatch(20);
        hatch.volume = 20;
        var plan = CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(2, 8)));
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(6).status());
        hatch.setVolume(10);
        var payment = finish(plan);
        assertNotNull(payment);
        payment.acquire();
        payment.resolve(false);
        assertEquals(20, hatch.air);
    }

    @Test
    void exhaustedOutputCapacityRestoredAfterItsSliceIsRecapturedBeforeRejecting() {
        var hatch = new Hatch(20);
        var plan = CompressedAirRecipeExecution.outputs(List.of(hatch), List.of(new Amount(0, 6)));
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(5).status());
        hatch.setSpace(10);
        var output = finish(plan);
        assertNotNull(output);
        output.acquire();
        assertEquals(26, hatch.air);
        output.resolve(false);
        assertEquals(20, hatch.air);
    }

    @Test
    void outputRewindSkipsEndpointsAlreadySelectedForTheSamePlan() {
        var earlier = new Hatch(0);
        var later = new Hatch(0);
        var finalHatch = new Hatch(0);
        later.space = 4;
        finalHatch.space = 4;
        var plan = CompressedAirRecipeExecution.outputs(List.of(earlier, later, finalHatch), List.of(new Amount(0, 12)));
        for (int step = 0; step < 8; step++) {
            assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(1).status());
        }

        earlier.setSpace(4);
        var output = finish(plan);
        assertNotNull(output);
        output.acquire();
        output.resolve(true);

        assertEquals(4, earlier.air);
        assertEquals(4, later.air);
        assertEquals(4, finalHatch.air);
    }

    @Test
    void selectedOutputEndpointCanAddNewSpaceToItsSinglePreparedChange() {
        var hatch = new Hatch(0);
        hatch.space = 4;
        var plan = CompressedAirRecipeExecution.outputs(List.of(hatch), List.of(new Amount(0, 8)));
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(5).status());

        hatch.setSpace(8);
        assertNotNull(finish(plan));
        var output = plan.rebindSelection();
        assertNotNull(output, "The same physical endpoint must have one combined output change");
        output.acquire();
        assertEquals(8, hatch.air);
        output.resolve(false);
        assertEquals(0, hatch.air);
    }

    @Test
    void selectedOutputEndpointOnlyCountsSpaceBeyondItsPlannedReservation() {
        var hatch = new Hatch(0);
        hatch.space = 4;
        var plan = CompressedAirRecipeExecution.outputs(List.of(hatch), List.of(new Amount(0, 8)));
        assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(5).status());

        hatch.setSpace(6);
        assertNull(finish(plan));
        assertEquals(RecipeResourcePlanning.Status.REJECTED, plan.status());
        assertEquals(0, hatch.air);
    }

    @Test
    void closingReadyPlanningReleasesObservationsWithoutClearingItsPreparedChanges() {
        var hatch = new Hatch(20);
        var plan = CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(2, 8)));
        var payment = finish(plan);
        assertNotNull(payment);
        assertEquals(1, hatch.observers.size());
        plan.close();
        plan.close();
        assertEquals(0, hatch.observers.size());
        payment.acquire();
        payment.resolve(true);
        assertEquals(12, hatch.air);
    }

    private static PreparedRecipeResource prepared(List<CompressedAirHatch> hatches, List<Amount> claims) {
        return finish(CompressedAirRecipeExecution.inputs(hatches, claims));
    }

    private static PreparedRecipeResource finish(CompressedAirRecipeExecution.AirPlan plan) {
        for (int visit = 0; plan.status() == RecipeResourcePlanning.Status.PENDING && visit < 4096; visit++) {
            var progress = plan.advance(1);
            assertEquals(1, progress.workUsed());
        }
        assertTrue(plan.status() != RecipeResourcePlanning.Status.PENDING);

        return plan.selection();
    }

    private static final class Hatch implements CompressedAirHatch {

        private int air;
        private int volume = 10;
        private int space;
        private int reads;
        private final List<Runnable> observers = new ArrayList<>();
        private Runnable afterAcquire = () -> {};

        private Hatch(int air) {
            this.air = air;
        }

        @Override
        public int air() {
            reads++;
            return air;
        }

        @Override
        public int volume() {
            reads++;
            return volume;
        }

        @Override
        public int outputSpace() {
            reads++;
            return space;
        }

        @Override
        public Observation observeAirChanges(Runnable changed) {
            observers.add(changed);
            return () -> observers.remove(changed);
        }

        private void setAir(int amount) {
            air = amount;
            List.copyOf(observers).forEach(Runnable::run);
        }

        private void setVolume(int amount) {
            volume = amount;
            List.copyOf(observers).forEach(Runnable::run);
        }

        private void setSpace(int amount) {
            space = amount;
            List.copyOf(observers).forEach(Runnable::run);
        }

        @Override
        public RecipeResourceParticipant acquireAirChange(int expected, int expectedVolume, int delta) {
            assertEquals(expected, air);
            assertEquals(expectedVolume, volume);
            air += delta;
            afterAcquire.run();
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
