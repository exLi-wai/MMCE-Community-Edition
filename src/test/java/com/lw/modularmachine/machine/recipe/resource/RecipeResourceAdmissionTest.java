package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData.Amount;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RecipeResourceAdmissionTest {

    @Test
    void scalarAdmissionReadsAtMostOneRowPerUnitOfWork() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var ticket = mock(RecipeExecutionTicket.class);
        when(ticket.refreshForResourcePreparation()).thenReturn(Optional.of(ticket));
        var reads = new AtomicInteger();
        var row = mock(Amount.class);
        when(row.selector()).thenReturn("feed");
        when(row.amount()).thenAnswer(call -> {
            reads.incrementAndGet();
            return 3L;
        });
        when(row.withAmount(6L)).thenReturn(new Amount(6, "feed"));
        var data = new BufferedAmountRecipeData(List.of(), List.of(), Collections.nCopies(1024, row), List.of());
        var resources = new RecipeResources(List.of(new RecipeResources.Entry<>(RecipeResourceDefinitions.MANA, data)));
        try (var probe = RecipeResourceExecutionRegistry.prepareAdmission(ticket, resources, 2)) {
            for (int unit = 0; unit < 1040 && reads.get() < 1024; unit++) {
                int before = reads.get();
                probe.advance(1);
                assertTrue(reads.get() - before <= 1, "Rows read for one unit: " + (reads.get() - before));
            }
            assertEquals(1024, reads.get());
        }
    }

    private static PreparedRecipeResource unacquired(AtomicInteger rollbacks) {
        return new PreparedRecipeResource() {

            @Override
            public void acquire() {
                fail("Admission cannot acquire a resource");
            }

            @Override
            public void resolve(boolean commit) {
                assertFalse(commit, "Admission cannot commit a resource");
                assertEquals(1, rollbacks.incrementAndGet(), "Discarded input must be released exactly once");
            }
        };
    }

    private static RecipeResourcePlanning output(int work) {
        return new RecipeResourcePlanning() {

            private int remaining = work;

            @Override
            public Status status() {
                return remaining == 0 ? Status.READY : Status.PENDING;
            }

            @Override
            public Progress advance(int budget) {
                int used = Math.min(remaining, budget);
                remaining -= used;
                return new Progress(status(), used);
            }
        };
    }

    @Test
    void inputAndOutputPreparationAreDeferredAndRetainedAcrossSlices() {
        var inputs = new AtomicInteger();
        var outputs = new AtomicInteger();
        var rollbacks = new AtomicInteger();
        var planning = new RecipeResourceExecutionRegistry.AdmissionPlanning(() -> {
            inputs.incrementAndGet();
            return unacquired(rollbacks);
        }, () -> {
            outputs.incrementAndGet();
            return output(3);
        });
        assertEquals(new RecipeResourcePlanning.Progress(RecipeResourcePlanning.Status.PENDING, 0), planning.advance(0));
        assertEquals(0, inputs.get());
        assertEquals(0, outputs.get());
        assertEquals(new RecipeResourcePlanning.Progress(RecipeResourcePlanning.Status.PENDING, 1), planning.advance(1));
        assertEquals(1, inputs.get());
        assertEquals(0, outputs.get());
        assertEquals(1, rollbacks.get());
        assertEquals(new RecipeResourcePlanning.Progress(RecipeResourcePlanning.Status.PENDING, 2), planning.advance(2));
        assertEquals(1, outputs.get());
        assertEquals(new RecipeResourcePlanning.Progress(RecipeResourcePlanning.Status.READY, 2), planning.advance(2));
        assertEquals(1, inputs.get());
        assertEquals(1, outputs.get());
        assertEquals(0, planning.advance(10).workUsed());
        planning.close();
        assertEquals(1, rollbacks.get());
    }

    @Test
    void unavailableInputRejectsWithoutPreparingAnOutputOrAcquiringAnything() {
        var planning = new RecipeResourceExecutionRegistry.AdmissionPlanning(() -> null, () -> {
            fail("Rejected input cannot prepare output");
            return output(0);
        });
        assertEquals(new RecipeResourcePlanning.Progress(RecipeResourcePlanning.Status.REJECTED, 1), planning.advance(10));
        assertEquals(0, planning.advance(10).workUsed());
    }

    @Test
    void quantityOverflowRejectsTheProbeButOtherStrategyFailuresPropagate() {
        var inputOverflow = new RecipeResourceExecutionRegistry.AdmissionPlanning(() -> {
            Math.multiplyExact(Long.MAX_VALUE, 2);
            return null;
        }, () -> output(0));
        assertEquals(RecipeResourcePlanning.Status.REJECTED, inputOverflow.advance(10).status());
        var rollbacks = new AtomicInteger();
        var outputOverflow = new RecipeResourceExecutionRegistry.AdmissionPlanning(() -> unacquired(rollbacks), () -> {
            Math.multiplyExact(Long.MAX_VALUE, 2);
            return output(0);
        });
        assertEquals(RecipeResourcePlanning.Status.REJECTED, outputOverflow.advance(10).status());
        outputOverflow.close();
        assertEquals(1, rollbacks.get());
        var invalid = new RecipeResourceExecutionRegistry.AdmissionPlanning(() -> {
            throw new IllegalStateException("Broken resource implementation");
        }, () -> output(0));
        assertThrows(IllegalStateException.class, () -> invalid.advance(10));
    }
}
