package com.lw.modularmachine.client.recipe;

import com.lw.modularmachine.client.recipe.MachineRecipeLayout.Kind;
import com.lw.modularmachine.client.recipe.MachineRecipeLayout.Part;
import com.lw.modularmachine.client.recipe.RecipeDisplayDescriptor.ColumnPolicy;
import com.lw.modularmachine.client.recipe.RecipeDisplayDescriptor.SlotPresentation;
import com.lw.modularmachine.client.recipe.RecipeDisplayRow.ArtworkRow;

import net.minecraft.network.chat.Component;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeDisplayDescriptorTest {

    @ParameterizedTest
    @CsvSource({
            "ENERGY,18,63,0,SINGLE,ARTWORK,false",
            "MANA,5,63,4,SINGLE,ARTWORK,true",
            "EMBER,5,102,0,SINGLE,ARTWORK,true",
            "FLUID,18,18,0,FOUR_ROWS,FLUID,false",
            "CHEMICAL,18,18,0,FOUR_ROWS,CHEMICAL,true",
            "AIR,50,50,8,SINGLE,ARTWORK,true",
            "ENVIRONMENT,16,16,4,THREE_COLUMNS,ARTWORK,true",
            "ITEM,18,18,0,ITEM_GRID,ITEM,false",
            "LASER,16,16,0,SINGLE,ARTWORK,true",
            "HEAT,16,16,0,SINGLE,ARTWORK,true",
            "AURA,16,16,0,SINGLE,ARTWORK,true",
            "WILL,16,16,0,SINGLE,ARTWORK,true",
            "VIS,16,16,0,SINGLE,ARTWORK,true",
            "FLUX,16,16,0,SINGLE,ARTWORK,true",
            "LIFE_ESSENCE,18,18,0,SINGLE,ARTWORK,true",
            "METEOR,16,16,0,SINGLE,ARTWORK,true",
            "ESSENTIA,16,16,0,FOUR_ROWS,ARTWORK,true",
            "STARLIGHT,16,16,0,FOUR_ROWS,ARTWORK,true",
            "CONSTELLATION,58,58,0,TWO_ROWS,ARTWORK,true"
    })
    void legacyCellBoundsAndDetailsLine(Kind kind, int width, int height, int gap, ColumnPolicy policy, SlotPresentation presentation, boolean details) {
        assertEquals(new RecipeDisplayDescriptor(kind, width, height, gap, policy, presentation), kind.descriptor());
        for (boolean input : new boolean[] { true, false }) {
            var counts = emptyCounts();
            counts.set((input ? 0 : Kind.values().length) + kind.ordinal(), 1);
            var geometry = MachineRecipeLayout.geometry(counts);
            assertEquals(List.of(new Part(kind, input, 0, input ? 4 : 34, 0)), geometry.parts());
            assertEquals(34 + width + gap, geometry.width());
            assertEquals(Math.max(height, height / 4 + 15), geometry.height());
            assertEquals(details, geometry.hasAdditional());
        }
    }

    @Test
    void packingPreservesItemExceptionsAndRowLimits() {
        int[] columns = { 1, 1, 1, 2, 3, 3, 3, 3, 3, 2, 1, 4, 4, 4, 5, 4, 4, 3 };
        for (int count = 1; count <= columns.length; count++) {
            assertEquals(columns[count - 1], Kind.ITEM.descriptor().columns(count), "items: " + count);
        }
        for (var kind : List.of(Kind.FLUID, Kind.CHEMICAL, Kind.ESSENTIA, Kind.STARLIGHT)) {
            assertEquals(1, kind.descriptor().columns(4));
            assertEquals(2, kind.descriptor().columns(5));
            assertEquals(3, kind.descriptor().columns(9));
        }
        assertEquals(1, Kind.CONSTELLATION.descriptor().columns(2));
        assertEquals(2, Kind.CONSTELLATION.descriptor().columns(3));
        assertEquals(3, Kind.ENVIRONMENT.descriptor().columns(1));
        assertEquals(3, Kind.ENVIRONMENT.descriptor().columns(7));
        assertEquals(1, Kind.MANA.descriptor().columns(7));
    }

    @Test
    void mixedLayoutKeepsGapsArrowAndReversedOutputOrder() {
        var counts = emptyCounts();
        counts.set(Kind.MANA.ordinal(), 2);
        counts.set(Kind.ENVIRONMENT.ordinal(), 4);
        counts.set(Kind.ITEM.ordinal(), 4);
        int output = Kind.values().length;
        counts.set(output + Kind.FLUID.ordinal(), 5);
        counts.set(output + Kind.HEAT.ordinal(), 1);
        counts.set(output + Kind.CONSTELLATION.ordinal(), 3);
        var geometry = MachineRecipeLayout.geometry(counts);
        var parts = geometry.parts();
        assertEquals(19, parts.size());
        assertEquals(new Part(Kind.MANA, true, 1, 4, 67), parts.get(1));
        assertEquals(new Part(Kind.ENVIRONMENT, true, 3, 13, 20), parts.get(5));
        assertEquals(new Part(Kind.ITEM, true, 3, 91, 18), parts.get(9));
        assertEquals(113, geometry.arrowX());
        assertEquals(32, geometry.arrowY());
        assertEquals(new Part(Kind.CONSTELLATION, false, 2, 139, 58), parts.get(12));
        assertEquals(new Part(Kind.HEAT, false, 0, 255, 0), parts.get(13));
        assertEquals(new Part(Kind.FLUID, false, 4, 271, 36), parts.getLast());
        assertEquals(307, geometry.width());
        assertEquals(130, geometry.height());
        assertTrue(geometry.hasAdditional());
    }

    @Test
    void artworkUsesPlacedCoordinatesAndRefreshesTooltipOnHover() {
        var draws = new ArrayList<String>();
        var hovers = new AtomicInteger();
        var entry = new LegacyRecipeResources.Entry(
                (graphics, x, y, tick) -> draws.add(x + "," + y + "," + tick),
                () -> List.of(Component.literal("hover " + hovers.incrementAndGet())));
        var row = new ArtworkRow(new Part(Kind.AURA, false, 0, 79, 16), entry);
        assertEquals(Kind.AURA.descriptor(), row.descriptor());
        assertFalse(row.part().ingredientSlot());
        row.draw(null, 42.5);
        assertEquals(List.of("79,16,42.5"), draws);
        assertEquals(0, hovers.get());
        assertEquals(List.of(Component.literal("hover 1")), MachineRecipeDisplay.tooltip(null, row));
        assertEquals(List.of(Component.literal("hover 2")), MachineRecipeDisplay.tooltip(null, row));
        assertThrows(IllegalArgumentException.class, () -> new ArtworkRow(new Part(Kind.FLUID, true, 0, 4, 0), entry));
    }

    private static IntArrayList emptyCounts() {
        return new IntArrayList(new int[Kind.values().length * 2]);
    }
}
