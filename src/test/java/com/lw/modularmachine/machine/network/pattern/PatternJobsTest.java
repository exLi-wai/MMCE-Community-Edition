package com.lw.modularmachine.machine.network.pattern;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PatternJobsTest {

    private static final PatternJobs.Location CPU = new PatternJobs.Location(
            ResourceLocation.parse("minecraft:overworld"),
            BlockPos.ZERO);

    @Test
    void unchangedOrdersAreNotLimitedByTheAvailabilityHistoryCapacity() throws ReflectiveOperationException {
        var state = createState();
        var relevant = new HashSet<UUID>();
        for (int i = 0; i < 300; i++) {
            var id = UUID.randomUUID();
            relevant.add(id);
            state.accepted(id, CPU);
        }
        long checkpoint = state.availabilityRevision();

        assertEquals(300, state.known().size());
        assertTrue(state.availabilityUnchanged(checkpoint, relevant));
        assertEquals(checkpoint, state.availabilityRevision());
    }

    @Test
    void unrelatedAcceptanceAndCompletionDoNotInvalidateTheCompetingOrders() throws ReflectiveOperationException {
        var state = createState();
        var relevant = UUID.randomUUID();
        state.accepted(relevant, CPU);
        long checkpoint = state.availabilityRevision();
        var unrelated = UUID.randomUUID();
        state.accepted(unrelated, CPU);
        state.finish(unrelated, true);

        assertTrue(state.availabilityUnchanged(checkpoint, Set.of(relevant)));
        state.finish(relevant, false);
        assertFalse(state.availabilityUnchanged(checkpoint, Set.of(relevant)));
    }

    @Test
    void recoveryAndLossBeforePaymentStillInvalidateTheOldSelection() throws ReflectiveOperationException {
        var state = createState();
        var relevant = UUID.randomUUID();
        state.accepted(relevant, CPU);
        var observe = PatternJobs.class.getDeclaredMethod("observeAvailability", UUID.class, boolean.class);
        observe.setAccessible(true);
        observe.invoke(state, relevant, false);
        long checkpoint = state.availabilityRevision();
        observe.invoke(state, relevant, false);
        assertEquals(checkpoint, state.availabilityRevision());
        observe.invoke(state, relevant, true);
        observe.invoke(state, relevant, false);

        assertEquals(checkpoint + 2, state.availabilityRevision());
        assertFalse(state.availabilityUnchanged(checkpoint, Set.of(relevant)));
    }

    @Test
    void completeHistoryAtTheCapacityBoundaryIsUsableButMissingHistoryIsRejected() throws ReflectiveOperationException {
        var state = createState();
        var relevant = Set.of(UUID.randomUUID());
        long checkpoint = state.availabilityRevision();
        for (int i = 0; i < 256; i++) {
            state.accepted(UUID.randomUUID(), CPU);
        }

        assertTrue(state.availabilityUnchanged(checkpoint, relevant));
        state.accepted(UUID.randomUUID(), CPU);
        assertFalse(state.availabilityUnchanged(checkpoint, relevant));
        assertTrue(state.availabilityUnchanged(checkpoint, Set.of()));
        assertFalse(state.availabilityUnchanged(-1, relevant));
        assertFalse(state.availabilityUnchanged(state.availabilityRevision() + 1, relevant));
        assertTrue(state.availabilityUnchanged(state.availabilityRevision(), relevant));
    }

    @Test
    void advancingCheckpointsPermitMoreUnrelatedChangesThanTheRetainedHistory() throws ReflectiveOperationException {
        var state = createState();
        var relevant = Set.of(UUID.randomUUID());
        long original = state.availabilityRevision();
        long checkpoint = original;
        for (int round = 0; round < 10; round++) {
            for (int i = 0; i < 64; i++) {
                var unrelated = UUID.randomUUID();
                state.accepted(unrelated, CPU);
                state.finish(unrelated, true);
            }
            assertTrue(state.availabilityUnchanged(checkpoint, relevant));
            checkpoint = state.availabilityRevision();
        }

        assertTrue(state.availabilityUnchanged(checkpoint, relevant));
        assertFalse(state.availabilityUnchanged(original, relevant));
    }

    private static PatternJobs createState() throws ReflectiveOperationException {
        var constructor = PatternJobs.class.getDeclaredConstructor();
        constructor.setAccessible(true);

        return constructor.newInstance();
    }
}
