package com.lw.modularmachine.machine.recipe.ingredient;

import com.lw.modularmachine.api.recipe.ItemInputMatcher;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.common.crafting.CompoundIngredient;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Native ingredient conversion preserves OR semantics without reading live tags. */
public final class RecipeItemIngredients {

    private RecipeItemIngredients() {}

    public static ItemInputMatcher capture(Ingredient ingredient) {
        return capture(ingredient, Collections.newSetFromMap(new IdentityHashMap<>()), 0);
    }

    private static ItemInputMatcher capture(Ingredient ingredient, Set<Ingredient> active, int depth) {
        if (depth > 16 || !active.add(ingredient)) {
            throw new IllegalArgumentException("Item ingredients cannot be cyclic or deeply nested");
        }
        try {
            var values = new ArrayList<ItemInputMatcher>();
            if (ingredient.getCustomIngredient() instanceof CompoundIngredient compound) {
                for (var child : compound.children()) {
                    values.add(capture(child, active, depth + 1));
                }
            } else if (ingredient.isCustom()) {
                throw new IllegalArgumentException("Custom item predicates require their own recipe search extension");
            } else {
                for (var value : ingredient.getValues()) {
                    if (value instanceof Ingredient.ItemValue item && !item.item().isEmpty()) {
                        values.add(new ItemInputMatcher.ItemId(BuiltInRegistries.ITEM.getKey(item.item().getItem())));
                    } else if (value instanceof Ingredient.TagValue tag) {
                        values.add(new ItemInputMatcher.Tag(tag.tag().location()));
                    } else {
                        throw new IllegalArgumentException("Unsupported or empty native ingredient value");
                    }
                }
            }
            if (values.isEmpty()) {
                throw new IllegalArgumentException("An item ingredient needs at least one member");
            }
            return values.size() == 1 ? values.getFirst() : new ItemInputMatcher.AnyOf(values);
        } finally {
            active.remove(ingredient);
        }
    }
}
