package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyedPlanningLifecycleTest {

    private static final ResourceLocation KEY = ResourceLocation.parse("test:observed");

    @Test
    void closingRetainedReadyAllocationImmediatelyDetachesBothStockObservers() {
        var port = new ObservedPort();
        var allocation = new KeyedRecipeExecution.Allocation(
                List.of(Map.entry(KEY, 5L)), List.of(port).iterator(), false, false, false);
        while (allocation.status() == RecipeResourcePlanning.Status.PENDING) {
            assertTrue(allocation.advance(1).workUsed() <= 1);
        }
        assertEquals(RecipeResourcePlanning.Status.READY, allocation.status());
        assertEquals(1, port.inputs.size());
        assertEquals(1, port.outputs.size());
        var proof = port.inputs.iterator().next();
        assertTrue(proof.current());
        allocation.close();
        allocation.close();
        assertFalse(proof.current());
        assertTrue(port.inputs.isEmpty());
        assertTrue(port.outputs.isEmpty());
        assertEquals(0, allocation.advance(1).workUsed());
        assertEquals(8, port.available(KEY));
    }

    @Test
    void closingBeforeCandidateCaptureDoesNotReadOrSubscribeThePort() {
        var port = new ObservedPort();
        var allocation = new KeyedRecipeExecution.Allocation(
                List.of(Map.entry(KEY, 5L)), List.of(port).iterator(), false, false, false);
        allocation.close();
        assertEquals(0, allocation.advance(1).workUsed());
        assertTrue(port.inputs.isEmpty());
        assertTrue(port.outputs.isEmpty());
        assertEquals(0, port.addressReads);
    }

    private static final class ObservedPort implements KeyedResourcePort {

        private final Set<ReplenishmentProof> inputs = new HashSet<>();
        private final Set<ReplenishmentProof> outputs = new HashSet<>();
        private int addressReads;

        @Override
        public Object resourceAddress() {
            addressReads++;
            return this;
        }

        @Override
        public long available(ResourceLocation key) {
            return 8;
        }

        @Override
        public long totalAvailable() {
            return 8;
        }

        @Override
        public long space(ResourceLocation key) {
            return 8;
        }

        @Override
        public long totalSpace() {
            return 8;
        }

        @Override
        public boolean watchInput(ReplenishmentProof proof) {
            inputs.add(proof);
            proof.onInvalidation(inputs, () -> inputs.remove(proof));
            return true;
        }

        @Override
        public void watchOutput(ReplenishmentProof proof) {
            outputs.add(proof);
            proof.onInvalidation(outputs, () -> outputs.remove(proof));
        }

        @Override
        public RecipeResourceParticipant acquire(ResourceLocation key, long delta) {
            throw new AssertionError("Read-only lifecycle tests cannot acquire stock");
        }

        @Override
        public void publish() {
            throw new AssertionError("Read-only lifecycle tests cannot publish stock");
        }
    }
}
