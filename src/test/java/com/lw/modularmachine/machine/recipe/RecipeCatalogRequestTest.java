package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.machine.controller.ControllerRecipeSearch;
import com.lw.modularmachine.machine.recipe.execution.ControllerMetrics;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;

import net.minecraft.core.BlockPos;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class RecipeCatalogRequestTest {

    @Test
    void pendingStructureReleasesOnlyItsOwnDemandAndCanRequestAgain() {
        var compiler = new ModifiedRecipeCatalogCompiler(
                null,
                Map.of(),
                List.of(),
                false,
                () -> true,
                new MachineRecipeCompiler.Defaults(true, RecipeFailureAction.STILL));
        var search = new ControllerRecipeSearch(new ControllerRecipeSearch.Host() {

            @Override
            public RecipeCatalog catalog(RecipeCatalogRequest request) {
                request.await(compiler);
                return null;
            }

            @Override
            public RecipeSearch beginSearch(RecipeCatalog catalog) {
                return fail("The catalog is still compiling");
            }

            @Override
            public void started() {
                fail("The catalog is still compiling");
            }

            @Override
            public BlockPos position() {
                return BlockPos.ZERO;
            }
        }, new ControllerMetrics());
        search.advance(0, 0);
        assertTrue(compiler.requested());
        try (var peer = new RecipeCatalogRequest()) {
            peer.await(compiler);
            search.onStructurePending();
            search.onStructurePending();
            assertTrue(compiler.requested());
        }
        assertFalse(compiler.requested());
        search.onStructureFormed();
        search.advance(1, 1);
        assertTrue(compiler.requested());
        search.onMachineUnload();
        assertFalse(compiler.requested());
    }
}
