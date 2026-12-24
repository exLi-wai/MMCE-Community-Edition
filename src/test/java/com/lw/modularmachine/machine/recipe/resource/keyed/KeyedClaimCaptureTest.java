package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Status;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KeyedClaimCaptureTest {

    private static final ResourceLocation FIRST = ResourceLocation.parse("test:a");
    private static final ResourceLocation SECOND = ResourceLocation.parse("test:z");
    private static final ResourceLocation ANY = ResourceLocation.parse("test:any");

    @Test
    void sixtyFiveDeclarationsChargeTheirActualMapAndKeyVisitsBeforeStableExpansion() {
        var declarations = new AtomicInteger();
        var keys = new AtomicInteger();
        var values = new LinkedHashMap<ResourceLocation, Long>();
        values.put(SECOND, 1L);
        values.put(ANY, 2L);
        values.put(FIRST, 3L);
        var observed = new ObservedMap(values, keys);
        var source = Collections.nCopies(65, observed).stream().map(value -> {
            declarations.incrementAndGet();
            return (Map<ResourceLocation, Long>) value;
        }).iterator();
        var planning = new KeyedRecipeExecution.ClaimCapture(source, 2, ANY);
        assertEquals(0, declarations.get());
        assertEquals(0, planning.advance(0).workUsed());
        assertEquals(0, keys.get());
        assertThrows(IllegalStateException.class, planning::claims);
        assertEquals(1, planning.advance(1).workUsed());
        assertEquals(1, declarations.get());
        assertEquals(0, keys.get());
        assertEquals(1, planning.advance(1).workUsed());
        assertEquals(1, keys.get());
        int work = 2;
        while (planning.status() == Status.PENDING) {
            var progress = planning.advance(1);
            assertEquals(1, progress.workUsed());
            work += progress.workUsed();
        }
        assertEquals(Status.READY, planning.status());
        assertEquals(65, declarations.get());
        assertEquals(195, keys.get());
        assertEquals(265, work);
        assertEquals(List.of(Map.entry(FIRST, 390L), Map.entry(SECOND, 130L), Map.entry(ANY, 260L)), planning.claims());
    }

    @Test
    void checkedOverflowIsRejectedOnlyWhenItsActualEntryIsVisited() {
        var planning = new KeyedRecipeExecution.ClaimCapture(
                List.of(Map.of(FIRST, Long.MAX_VALUE), Map.of(FIRST, 1L)).iterator(), 1, null);
        assertEquals(Status.PENDING, planning.advance(3).status());
        assertEquals(Status.REJECTED, planning.advance(1).status());
        assertThrows(IllegalStateException.class, planning::claims);
    }

    @Test
    void closingAnUnfinishedDeclarationCursorStopsFurtherReads() {
        var keys = new AtomicInteger();
        var planning = new KeyedRecipeExecution.ClaimCapture(
                List.<Map<ResourceLocation, Long>>of(new ObservedMap(Map.of(FIRST, 1L), keys)).iterator(), 1, null);
        planning.advance(1);
        planning.close();
        planning.close();
        assertEquals(0, planning.advance(1).workUsed());
        assertEquals(0, keys.get());
        assertThrows(IllegalStateException.class, planning::claims);
    }

    private static final class ObservedMap extends AbstractMap<ResourceLocation, Long> {

        private final Map<ResourceLocation, Long> values;
        private final AtomicInteger visits;

        private ObservedMap(Map<ResourceLocation, Long> values, AtomicInteger visits) {
            this.values = values;
            this.visits = visits;
        }

        @Override
        public Set<Entry<ResourceLocation, Long>> entrySet() {
            return new AbstractSet<>() {

                @Override
                public int size() {
                    return values.size();
                }

                @Override
                public Iterator<Entry<ResourceLocation, Long>> iterator() {
                    var entries = values.entrySet().iterator();
                    return new Iterator<>() {

                        @Override
                        public boolean hasNext() {
                            return entries.hasNext();
                        }

                        @Override
                        public Entry<ResourceLocation, Long> next() {
                            visits.incrementAndGet();
                            return entries.next();
                        }
                    };
                }
            };
        }
    }
}
