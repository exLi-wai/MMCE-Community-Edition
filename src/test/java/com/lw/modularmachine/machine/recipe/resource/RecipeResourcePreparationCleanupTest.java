package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeResourcePreparationCleanupTest {

    @Test
    void admissionReleasesItsReadOnlyInputBeforeConstructingOutput() {
        var input = new RecordingParticipant();
        var outputs = new AtomicInteger();
        var planning = new RecipeResourceExecutionRegistry.AdmissionPlanning(() -> input, () -> {
            assertEquals(1, input.resolved);
            outputs.incrementAndGet();
            return readyPlanning();
        });

        assertEquals(0, planning.advance(0).workUsed());
        assertEquals(0, input.resolved);
        assertEquals(RecipeResourcePlanning.Status.PENDING, planning.advance(1).status());
        assertEquals(1, input.resolved);
        assertEquals(0, outputs.get());
        assertEquals(RecipeResourcePlanning.Status.READY, planning.advance(1).status());
        assertEquals(1, outputs.get());
        assertEquals(1, input.resolved);
    }

    @Test
    void failedAdmissionCurrentCheckReleasesItsParticipantWithoutCreatingOutput() {
        var input = new RecordingParticipant();
        input.currentFailure = new IllegalStateException("current failed");
        var outputs = new AtomicInteger();
        var planning = new RecipeResourceExecutionRegistry.AdmissionPlanning(() -> input, () -> {
            outputs.incrementAndGet();
            return readyPlanning();
        });

        assertSame(input.currentFailure, assertThrows(IllegalStateException.class, () -> planning.advance(5)));
        assertEquals(1, input.resolved);
        assertEquals(0, outputs.get());
    }

    @Test
    void defaultSearchCurrentReleasesOnlyItsTemporaryParticipant() {
        var participant = new RecordingParticipant();
        var output = output(participant);

        assertTrue(output.searchCurrent(null));
        assertEquals(1, participant.resolved);
        assertEquals(0, participant.acquired);
        assertFalse(output(null).searchCurrent(null));
    }

    @Test
    void defaultSearchCurrentPreservesCurrentFailureWhenCleanupAlsoFails() {
        var participant = new RecordingParticipant();
        participant.currentFailure = new IllegalStateException("current failed");
        participant.cleanupFailure = new IllegalArgumentException("cleanup failed");

        var actual = assertThrows(IllegalStateException.class, () -> output(participant).searchCurrent(null));
        assertSame(participant.currentFailure, actual);
        assertEquals(1, actual.getSuppressed().length);
        assertSame(participant.cleanupFailure, actual.getSuppressed()[0]);
        assertEquals(1, participant.resolved);
    }

    private static RecipeResourceExecution.Output output(PreparedRecipeResource participant) {
        return new RecipeResourceExecution.Output() {

            @Override
            public Status status() {
                return Status.READY;
            }

            @Override
            public Progress advance(int budget) {
                return new Progress(Status.READY, 0);
            }

            @Override
            public PreparedRecipeResource prepared(RecipeExecutionTicket ticket) {
                return participant;
            }
        };
    }

    private static RecipeResourcePlanning readyPlanning() {
        return new RecipeResourcePlanning() {

            @Override
            public Status status() {
                return Status.READY;
            }

            @Override
            public Progress advance(int budget) {
                return new Progress(Status.READY, 0);
            }
        };
    }

    private static final class RecordingParticipant implements PreparedRecipeResource {

        private int acquired;
        private int resolved;
        private RuntimeException currentFailure;
        private RuntimeException cleanupFailure;

        @Override
        public boolean current() {
            if (currentFailure != null) {
                throw currentFailure;
            }
            return resolved == 0;
        }

        @Override
        public void acquire() {
            acquired++;
        }

        @Override
        public void resolve(boolean commit) {
            assertFalse(commit, "Discarding a participant cannot commit writes");
            assertEquals(0, resolved, "A discarded participant must resolve exactly once");
            resolved++;
            if (cleanupFailure != null) {
                throw cleanupFailure;
            }
        }
    }
}
