package com.lw.modularmachine.machine.recipe.adapter.builtin;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.adapter.MachineRecipeAdapter;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterContext;
import com.lw.modularmachine.machine.recipe.RecipeRejections;
import com.lw.modularmachine.machine.recipe.ingredient.RecipeItemIngredients;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.neoforged.neoforge.common.crafting.CompoundIngredient;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Internal conversion of ordinary item-only furnace ingredients. */
public final class SmeltingRecipeAdapter implements MachineRecipeAdapter {

    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("minecraft", "furnace");
    private static final int MAX_INGREDIENT_DEPTH = 64;

    @Override
    public List<MachineRecipeBuilder> adapt(RecipeAdapterContext context) {
        return adaptSources(context).builders();
    }

    /**
     * Internal result used to distinguish clean empty selection from rejected
     * sources.
     */
    public record AdaptedSources(List<MachineRecipeBuilder> builders, boolean rejectedSource) {}

    public AdaptedSources adaptSources(RecipeAdapterContext context) {
        var result = new ArrayList<MachineRecipeBuilder>();
        boolean rejected = false;
        var settings = context.settings();
        for (var source : context.sources()) {
            try {
                adaptSource(context, source, settings.allRecipes(), result);
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                rejected = true;
                RecipeRejections
                        .warn("smelting import " + settings.id(), context.machine(), source.id(), "adapt", invalid.getMessage());
            }
        }
        return new AdaptedSources(List.copyOf(result), rejected);
    }

    private static void adaptSource(RecipeAdapterContext context, RecipeHolder<?> source, boolean allRecipes, List<MachineRecipeBuilder> result) {
        if (source.value().getType() != RecipeType.SMELTING) {
            if (!allRecipes) {
                throw new IllegalArgumentException(source.id() + ": Source is not a furnace smelting recipe");
            }
            return;
        }
        if (source.value().getClass() != SmeltingRecipe.class) {
            throw new IllegalArgumentException(source.id() + ": Custom smelting implementations require their own adapter");
        }
        var recipe = (SmeltingRecipe) source.value();
        var ingredients = recipe.getIngredients();
        if (ingredients.size() != 1) {
            throw new IllegalArgumentException(source.id() + ": Smelting adapter requires one ordinary item/tag ingredient");
        }
        var ingredient = ingredients.getFirst();
        var candidates = new TreeMap<ResourceLocation, ItemStack>();
        collect(ingredient, context, source.id(), candidates, Collections.newSetFromMap(new IdentityHashMap<>()), 0);
        var output = recipe.getResultItem(context.registries());
        if (output.isEmpty()) {
            throw new IllegalArgumentException(source.id() + ": Smelting output must not be empty");
        }
        if (candidates.isEmpty()) {
            return;
        }
        MachineRecipeBuilder builder;
        if (isSingleItem(ingredient)) {
            // Preserve the IDs of imports that have always had one explicit item.
            var only = candidates.firstEntry();
            builder = context.builder(source.id(), only.getKey().toString(), recipe.getCookingTime())
                    .itemInputIgnoringComponents(only.getValue(), 1);
        } else {
            var matcher = RecipeItemIngredients.capture(ingredient).resolveTags(context.tags());
            var alternatives = List.of(itemChoice(candidates.firstEntry().getValue()).withMatcher(matcher));
            builder = context.builder(source.id(), "", recipe.getCookingTime())
                    .ingredientArrayInput(new IngredientArrayData.Group(alternatives, 1, false, ""));
        }
        result.add(builder.itemOutput(output.copyWithCount(1), output.getCount()));
    }

    private static boolean isSingleItem(Ingredient ingredient) {
        if (ingredient.isCustom()) {
            return false;
        }
        var values = ingredient.getValues();

        return values.length == 1 && values[0] instanceof Ingredient.ItemValue;
    }

    private static IngredientArrayData.Choice itemChoice(ItemStack stack) {
        return new IngredientArrayData.Choice(
                "item",
                Optional.of(new ItemStack(stack.getItem())),
                Optional.empty(),
                Optional.empty(),
                1,
                1,
                Optional.empty(),
                List.of(),
                1,
                1,
                "item");
    }

    private static void collect(Ingredient ingredient, RecipeAdapterContext context, ResourceLocation source, TreeMap<ResourceLocation, ItemStack> candidates, Set<Ingredient> active, int depth) {
        if (depth > MAX_INGREDIENT_DEPTH || !active.add(ingredient)) {
            throw new IllegalArgumentException(source + ": Smelting ingredient is cyclic or too deeply nested");
        }
        try {
            if (ingredient.getCustomIngredient() instanceof CompoundIngredient compound) {
                for (var child : compound.children()) {
                    collect(child, context, source, candidates, active, depth + 1);
                }
                return;
            }
            if (ingredient.isCustom()) {
                throw new IllegalArgumentException(source + ": Custom smelting ingredient requires its own adapter");
            }
            for (var value : ingredient.getValues()) {
                if (value instanceof Ingredient.ItemValue item) {
                    var stack = item.item();
                    if (stack.isEmpty()) {
                        throw new IllegalArgumentException(source + ": Ingredient exposes an empty item");
                    }
                    addCandidate(candidates, stack);
                } else if (value instanceof Ingredient.TagValue tag) {
                    for (var item : context.tags().items(tag.tag().location())) {
                        addCandidate(candidates, new ItemStack(item));
                    }
                } else {
                    throw new IllegalArgumentException(source + ": Ingredient value requires its own adapter");
                }
            }
        } finally {
            active.remove(ingredient);
        }
    }

    private static void addCandidate(TreeMap<ResourceLocation, ItemStack> candidates, ItemStack stack) {
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        candidates.putIfAbsent(id, stack.copyWithCount(1));
    }
}
