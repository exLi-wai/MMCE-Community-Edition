package com.lw.modularmachine.machine.recipe.adapter.compilation;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.CompressedAirRecipeData;
import com.lw.modularmachine.api.recipe.EmberRecipeData;
import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;
import com.lw.modularmachine.api.recipe.LaserRecipeData;
import com.lw.modularmachine.api.recipe.MeteorRecipeData;
import com.lw.modularmachine.api.recipe.WorldPoolRecipeData;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterCustomization.NativeResource;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.recipe.resource.environment.ConstellationRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRecipeData;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceBuilderDeclarations;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class RecipeAdapterNativeResources {

    private static final Set<ResourceLocation> LEGACY_ROW_RESOURCES = Set.of(
            RecipeResourceDefinitions.ITEM.id(),
            RecipeResourceDefinitions.FLUID.id(),
            RecipeResourceDefinitions.ENERGY.id(),
            RecipeResourceDefinitions.CHEMICAL.id());

    private RecipeAdapterNativeResources() {}

    public static void requireCustomizable(ResourceLocation id) {
        if (LEGACY_ROW_RESOURCES.contains(id)) {
            throw new IllegalArgumentException("Use the adapter's row and energy methods for " + id);
        }
    }

    static RecipeResources.Entry<?> apply(RecipeResources original, NativeResource resource) {
        requireCustomizable(resource.entry().type().id());
        return resource.replace() ? resource.entry() : merge(original, resource.entry());
    }

    private static <D> RecipeResources.Entry<D> merge(RecipeResources original, RecipeResources.Entry<D> addition) {
        var type = addition.type();
        D source = original.get(type);
        if (type.isEmpty(source)) {
            return addition;
        }
        D combined = type.dataClass().cast(mergeData(type.id(), source, addition.data()));
        return RecipeResourceBuilderDeclarations.capture(type, combined);
    }

    private static Object mergeData(ResourceLocation id, Object source, Object addition) {
        return switch (addition) {
            case BufferedAmountRecipeData next -> {
                var previous = (BufferedAmountRecipeData) source;
                yield new BufferedAmountRecipeData(
                        append(previous.inputs(), next.inputs()),
                        append(previous.outputs(), next.outputs()),
                        append(previous.perTickInputs(), next.perTickInputs()),
                        append(previous.perTickOutputs(), next.perTickOutputs()));
            }
            case LaserRecipeData next -> new LaserRecipeData(append(((LaserRecipeData) source).inputs(), next.inputs()));
            case EmberRecipeData next -> new EmberRecipeData(append(((EmberRecipeData) source).inputs(), next.inputs()));
            case CompressedAirRecipeData next -> {
                var previous = (CompressedAirRecipeData) source;
                yield new CompressedAirRecipeData(
                        append(previous.inputs(), next.inputs()),
                        append(previous.outputs(), next.outputs()));
            }
            case WorldPoolRecipeData next -> {
                var previous = (WorldPoolRecipeData) source;
                yield new WorldPoolRecipeData(
                        single(id, "input", previous.input(), next.input()),
                        single(id, "output", previous.output(), next.output()));
            }
            case KeyedAmountRecipeData next -> {
                var previous = (KeyedAmountRecipeData) source;
                yield new KeyedAmountRecipeData(
                        append(previous.inputRows(), next.inputRows()),
                        append(previous.outputRows(), next.outputRows()));
            }
            case EnvironmentRecipeData next -> new EnvironmentRecipeData(append(((EnvironmentRecipeData) source).requirements(), next.requirements()));
            case ConstellationRecipeData next -> new ConstellationRecipeData(append(((ConstellationRecipeData) source).conditions(), next.conditions()));
            case MeteorRecipeData next -> new MeteorRecipeData(single(id, "output", ((MeteorRecipeData) source).output(), next.output()));
            default -> throw new IllegalArgumentException("No additive adapter rule for recipe resource " + id);
        };
    }

    private static <T> Optional<T> single(ResourceLocation id, String direction, Optional<T> source, Optional<T> addition) {
        if (source.isPresent() && addition.isPresent()) {
            throw new IllegalArgumentException("Adapter conflicts with existing " + id + " " + direction);
        }
        return source.or(() -> addition);
    }

    private static <T> List<T> append(List<T> source, List<T> addition) {
        var result = new ArrayList<>(source);
        result.addAll(addition);
        return result;
    }
}
