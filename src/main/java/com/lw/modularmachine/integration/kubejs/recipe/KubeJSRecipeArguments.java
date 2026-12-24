package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.util.math.ExactIntegers;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.fluids.FluidStack;

import dev.latvian.mods.kubejs.plugin.builtin.wrapper.ItemWrapper;
import dev.latvian.mods.rhino.Context;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;

/**
 * Exact server recipe argument conversion; declaration errors retain their
 * original meaning.
 */
final class KubeJSRecipeArguments {

    private KubeJSRecipeArguments() {}

    @Nullable
    static Ingredient itemIngredient(Object value) {
        if (value instanceof CharSequence text && text.toString().startsWith("#")) {
            return KubeJSIngredientArrayBuilder.tagIngredient(text.toString());
        }
        return value instanceof Ingredient ingredient ? ingredient : null;
    }

    static ItemStack itemStack(Context context, Object value) {
        return value instanceof ItemStack stack ? stack : ItemWrapper.wrap(context, value);
    }

    static long itemAmount(Object amount) {
        if (amount instanceof Number number) {
            return integer(number, "item amount", 1, Long.MAX_VALUE);
        }
        if (amount instanceof CharSequence text) {
            return integer(text.toString(), "item amount", 1, Long.MAX_VALUE);
        }
        throw new IllegalArgumentException("Expected a numeric item amount or an exact decimal string");
    }

    static KubeJSIngredientArrayBuilder.IngredientArrayPrimer catalyst(Context context, Object value) {
        if (value instanceof KubeJSIngredientArrayBuilder.IngredientArrayPrimer primer) {
            return primer;
        }
        var group = KubeJSIngredientArrayBuilder.newBuilder();
        if (value instanceof FluidStack fluid) {
            return group.addIngredient(fluid);
        }
        if (value instanceof ChemicalRequirement chemical) {
            return group.addIngredient(chemical);
        }
        var ingredient = itemIngredient(value);
        return ingredient != null ? group.addIngredient(ingredient) : group.addIngredient(itemStack(context, value));
    }

    static ResourceLocation identifier(String text, String field) {
        var id = text == null ? null : ResourceLocation.tryParse(text);
        if (id == null || id.getPath().isEmpty()) {
            throw new IllegalArgumentException("Invalid machine recipe " + field + " ID: " + text);
        }
        return id;
    }

    static long integer(Number value, String field, long minimum, long maximum) {
        if (value == null) {
            throw new IllegalArgumentException("Missing " + field);
        }
        if (ExactIntegers.unsafeFloatingInteger(value)) {
            throw new IllegalArgumentException("Large " + field + " values require an exact decimal string");
        }
        final long amount;
        try {
            amount = ExactIntegers.longValueExact(value);
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new IllegalArgumentException(field + " requires an exact integer", invalid);
        }
        if (amount < minimum || amount > maximum) {
            throw new IllegalArgumentException(field + " is outside its integer range");
        }
        return amount;
    }

    static long integer(String value, String field, long minimum, long maximum) {
        if (value == null) {
            throw new IllegalArgumentException("Missing " + field);
        }
        if (!value.matches("[0-9]+")) {
            throw new IllegalArgumentException(field + " requires an exact decimal integer string");
        }
        return integer(new BigDecimal(value), field, minimum, maximum);
    }
}
