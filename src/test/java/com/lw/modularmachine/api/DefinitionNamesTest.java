package com.lw.modularmachine.api;

import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DefinitionNamesTest {

    @Test
    void recipeSearchPreservesLocalSelectorsAcrossAllHatchTypes() {
        var item = ResourceLocation.parse("test:iron");
        for (String name : List.of("", "熔炼 1", "输入:铁锭 2", "A-b.C_1")) {
            String selector = ResourceSelector.require(name);
            assertEquals(name, new RecipeSearchBinding.ItemGroup(selector, new ItemInputMatcher.ItemId(item)).selector());
            assertEquals(name, new RecipeSearchBinding.ChemicalGroup(selector, List.of(item)).selector());
            assertEquals(name, new RecipeSearchBinding.FluidGroup(selector, List.of(item)).selector());
            assertEquals(name, new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, selector).selector());
        }
        for (String invalid : List.of("*", " ", " a", "a ", "a\tb", "a/b", "中".repeat(65))) {
            assertThrows(IllegalArgumentException.class, () -> new RecipeSearchBinding.FluidGroup(invalid, List.of(item)));
        }
    }

    @Test
    void displaySegmentsKeepLocalNamesAndRejectReservedSeparators() {
        assertEquals("熔炉 1", segment("熔炉 1").id());
        assertThrows(IllegalArgumentException.class, () -> segment("熔炉:1"));
        assertThrows(IllegalArgumentException.class, () -> segment(""));
    }

    private MachineJeiPayloads.Segment segment(String id) {
        return new MachineJeiPayloads.Segment(id, 1, 2, BlockPos.ZERO, new BlockPos(1, 0, 0), 0, 1, 0);
    }
}
