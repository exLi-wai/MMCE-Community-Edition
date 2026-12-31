package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.FailureProof;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecipeSelectionFailureTest {

    private record Stock(AtomicInteger available, int expected, AtomicInteger reads) implements FailureProof {

        @Override
        public boolean current() {
            reads.incrementAndGet();
            return available.get() == expected;
        }
    }

    @Test
    void bindOneCheckPerStepAndRecheckEachDistinctSnapshotAtPayment() {
        var root = mock(RecipeExecutionTicket.class);
        when(root.patternSelectionCurrent()).thenReturn(true);
        var choice = new RecipeSelectionProof(null, null, root, 1);
        var reads = new AtomicInteger();
        var first = new AtomicInteger();
        var second = new AtomicInteger();
        var proof = mock(FailureProof.class);
        when(proof.checks()).thenReturn(List.of(new Stock(first, 0, reads), new Stock(second, 0, reads)));
        var group = List.of(
                new RecipeSearch.ResourceFailure(proof, 0),
                new RecipeSearch.ResourceFailure(new Stock(first, 0, reads), 1),
                new RecipeSearch.ResourceFailure(new Stock(second, 1, reads), 2));
        for (int step = 0; step < 4; step++) {
            assertTrue(choice.includeNextFailure(group, 2));
        }
        assertFalse(choice.includeNextFailure(group, 2));
        assertEquals(0, reads.get());
        assertTrue(choice.current());
        assertEquals(2, reads.get(), "Only two distinct higher-ranked observations need a read");
        second.incrementAndGet();
        assertFalse(choice.current());
        assertTrue(choice.superseded());
    }

    @Test
    void aDifferentSnapshotInAnotherGroupCannotEraseAnEarlierMiss() {
        var root = mock(RecipeExecutionTicket.class);
        when(root.patternSelectionCurrent()).thenReturn(true);
        var choice = new RecipeSelectionProof(null, null, root, 1);
        var reads = new AtomicInteger();
        var stock = new AtomicInteger();
        for (int value = 0; value < 2; value++) {
            var group = List.of(new RecipeSearch.ResourceFailure(new Stock(stock, value, reads), 0));
            assertTrue(choice.includeNextFailure(group, 1));
            assertFalse(choice.includeNextFailure(group, 1));
        }
        assertEquals(0, reads.get());
        assertFalse(choice.current());
        assertEquals(2, reads.get());
    }
}
