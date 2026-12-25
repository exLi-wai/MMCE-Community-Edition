package com.lw.modularmachine.client.recipe;

import com.lw.modularmachine.client.recipe.MachineRecipeLayout.Kind;

/** Legacy cell bounds and packing rules, independent of the recipe viewer. */
public record RecipeDisplayDescriptor(
                                      Kind kind,
                                      int width,
                                      int height,
                                      int gap,
                                      ColumnPolicy columnPolicy,
                                      SlotPresentation presentation) {

    public enum SlotPresentation {
        ITEM,
        FLUID,
        CHEMICAL,
        ARTWORK
    }

    public enum ColumnPolicy {
        SINGLE,
        ITEM_GRID,
        FOUR_ROWS,
        THREE_COLUMNS,
        TWO_ROWS
    }

    public int columns(int count) {
        return switch (columnPolicy) {
            case SINGLE -> 1;
            case ITEM_GRID -> itemColumns(count);
            case FOUR_ROWS -> Math.max((count + 3) / 4, 1);
            case THREE_COLUMNS -> 3;
            case TWO_ROWS -> Math.max((count + 1) / 2, 1);
        };
    }

    boolean reservesDetailsLine() {
        return presentation == SlotPresentation.CHEMICAL || presentation == SlotPresentation.ARTWORK && kind != Kind.ENERGY;
    }

    private static int itemColumns(int count) {
        if (count <= 3) {
            return 1;
        }
        if (count == 4) {
            return 2;
        }
        if (count <= 9) {
            return 3;
        }
        if (count == 12) {
            return 4;
        }
        int sqrt = (int) Math.round(Math.sqrt(count));
        if (count % sqrt == 0) {
            return sqrt;
        }
        int range = sqrt <= 3 ? sqrt : sqrt / 2;
        for (int i = 1; i < range; i++) {
            if (count % (sqrt + i) == 0) {
                return sqrt + i;
            }
            if (count % (sqrt - i) == 0) {
                return sqrt - i;
            }
        }
        return sqrt;
    }
}
