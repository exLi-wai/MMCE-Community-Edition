package com.lw.modularmachine.machine.recipe.resource;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RecipeResourceExecutionTickStatusTest {

    @Test
    void pendingIsAReadOnlyWaitWithoutAParticipant() {
        var result = RecipeResourceExecution.TickResult.pending();

        assertEquals(RecipeResourceExecution.TickStatus.PENDING, result.status());
        assertNull(result.prepared());
    }

    @Test
    void failureFactoryRejectsReadyAndPendingStatuses() {
        assertThrows(
                IllegalArgumentException.class,
                () -> RecipeResourceExecution.TickResult.failed(RecipeResourceExecution.TickStatus.READY));
        assertThrows(
                IllegalArgumentException.class,
                () -> RecipeResourceExecution.TickResult.failed(RecipeResourceExecution.TickStatus.PENDING));
    }
}
