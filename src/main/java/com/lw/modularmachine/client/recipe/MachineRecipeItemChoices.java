package com.lw.modularmachine.client.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;

import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** Client presentation of the server's captured matchers; never an execution allocation. */
public final class MachineRecipeItemChoices {

    /** Quantity stays long and separate from the viewer's mutable, int-count stack. */
    public record Entry(ItemStack stack, long amount, boolean exact) {

        public Entry {
            if (stack.isEmpty() || amount < 1) {
                throw new IllegalArgumentException("Display choices require a nonempty item and positive quantity");
            }
            stack = stack.copyWithCount(1);
        }

        @Override
        public ItemStack stack() {
            return stack.copy();
        }
    }

    public static List<Entry> ordinary(ItemAmount amount) {
        var result = new ArrayList<Entry>();
        amount.matcher().ifPresent(matcher -> append(result, matcher, amount.amount()));

        return List.copyOf(result);
    }

    public static List<Entry> group(IngredientArrayData.Group group) {
        var result = new ArrayList<Entry>();
        for (var choice : group.alternatives()) {
            append(result, choice.itemMatcher(), choice.amount());
        }

        return List.copyOf(result);
    }

    private static void append(List<Entry> result, ItemInputMatcher matcher, long amount) {
        if (matcher instanceof ItemInputMatcher.AnyOf union) {
            for (var member : union.values()) {
                append(result, member, amount);
            }
            return;
        }
        // Tag.candidates uses the encoded member snapshot, not client registry tags.
        for (var stack : matcher.candidates()) {
            if (!stack.isEmpty()) {
                result.add(new Entry(stack, amount, matcher instanceof ItemInputMatcher.Exact));
            }
        }
    }

    private MachineRecipeItemChoices() {}
}
