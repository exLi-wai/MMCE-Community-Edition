package com.lw.modularmachine.machine.controller;

import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponentManager;
import com.lw.modularmachine.machine.recipe.RecipeCatalogRequest;
import com.lw.modularmachine.machine.recipe.execution.ControllerMetrics;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import net.minecraft.core.BlockPos;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class ControllerRecipeSearchTest {

    @Test
    void chargingPreservesRetryDeadlinesWhileWaitingForACatalog() {
        var search = unavailableSearch(() -> null);
        var components = new MachineComponentManager(search);
        components.load();
        int now = 0;
        assertTrue(search.claim(now));
        search.advance(now, now);
        for (int delay : new int[] { 5, 10, 20, 40, 80, 80 }) {
            int deadline = now + delay;
            while (++now < deadline) {
                search.wakeIdleRetry(now, HatchKind.ENERGY_INPUT);
                search.wakeIdleRetry(now, HatchKind.ENERGY_OUTPUT);
                assertFalse(search.claim(now));
            }
            assertTrue(search.claim(now));
            search.advance(now, now);
        }
        for (var kind : List.of(
                HatchKind.ITEM_INPUT,
                HatchKind.FLUID_INPUT,
                HatchKind.CHEMICAL_INPUT,
                HatchKind.ITEM_OUTPUT,
                HatchKind.FLUID_OUTPUT,
                HatchKind.CHEMICAL_OUTPUT)) {
            now++;
            search.wakeIdleRetry(now, kind);
            assertTrue(search.claim(now));
            search.advance(now, now);
        }
        components.unload();
    }

    @Test
    void catalogFailureStaysInsideTheRetryOwnerAndHonorsBackoff() {
        int[] reads = { 0 };
        var search = unavailableSearch(() -> {
            reads[0]++;
            throw new UpgradeRecipeCheckHandlers.FailedException();
        });

        assertDoesNotThrow(() -> search.advance(0, 0));
        assertEquals(ControllerAppearanceState.ERROR, search.idleAppearance());
        assertEquals(1, reads[0]);
        search.advance(4, 4);
        assertEquals(1, reads[0]);
        assertDoesNotThrow(() -> search.advance(5, 5));
        assertEquals(2, reads[0]);
        search.advance(14, 14);
        assertEquals(2, reads[0]);
        assertDoesNotThrow(() -> search.advance(15, 15));
        assertEquals(3, reads[0]);
    }

    private static ControllerRecipeSearch unavailableSearch(Supplier<RecipeCatalog> catalogs) {
        return new ControllerRecipeSearch(new ControllerRecipeSearch.Host() {

            @Override
            public RecipeCatalog catalog(RecipeCatalogRequest request) {
                return catalogs.get();
            }

            @Override
            public RecipeSearch beginSearch(RecipeCatalog catalog) {
                return fail("Failed catalog must not begin a search");
            }

            @Override
            public void started() {
                fail("Failed catalog must not start a run");
            }

            @Override
            public BlockPos position() {
                return BlockPos.ZERO;
            }
        }, new ControllerMetrics());
    }
}
