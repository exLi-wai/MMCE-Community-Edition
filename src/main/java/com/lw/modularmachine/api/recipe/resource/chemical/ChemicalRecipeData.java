package com.lw.modularmachine.api.recipe.resource.chemical;

import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.HashMap;
import java.util.List;

/**
 * Native chemical requirements; these declarations contain no live registry or
 * storage objects.
 */
public record ChemicalRecipeData(
                                 List<ChemicalRequirement> inputs,
                                 List<ChemicalRequirement> outputs,
                                 List<ChemicalRequirement> perTick,
                                 List<ChemicalRequirement> perTickOutputs) {

    public static final ChemicalRecipeData NONE = new ChemicalRecipeData(List.of(), List.of(), List.of(), List.of());
    public static final Codec<ChemicalRecipeData> CODEC = RecordCodecBuilder.create(
            instance -> instance.group(
                    ChemicalRequirement.CODEC.listOf().optionalFieldOf("inputs", List.of()).forGetter(ChemicalRecipeData::inputs),
                    ChemicalRequirement.CODEC.listOf().optionalFieldOf("outputs", List.of()).forGetter(ChemicalRecipeData::outputs),
                    ChemicalRequirement.CODEC.listOf().optionalFieldOf("per_tick", List.of()).forGetter(ChemicalRecipeData::perTick),
                    ChemicalRequirement.CODEC.listOf().optionalFieldOf("per_tick_outputs", List.of()).forGetter(ChemicalRecipeData::perTickOutputs))
                    .apply(instance, ChemicalRecipeData::new));

    public ChemicalRecipeData(List<ChemicalRequirement> inputs, List<ChemicalRequirement> outputs, List<ChemicalRequirement> perTick) {
        this(inputs, outputs, perTick, List.of());
    }

    public ChemicalRecipeData {
        inputs = checked(inputs, false);
        outputs = checked(outputs, true);
        perTick = checked(perTick, false);
        perTickOutputs = checked(perTickOutputs, false);
    }

    public boolean isEmpty() {
        return inputs.isEmpty() && outputs.isEmpty() && perTick.isEmpty() && perTickOutputs.isEmpty();
    }

    private static List<ChemicalRequirement> checked(List<ChemicalRequirement> values, boolean completionOutput) {
        var result = List.copyOf(values);
        var totals = new HashMap<Key, Long>();
        for (var requirement : result) {
            if (!completionOutput || !requirement.ignoreOutputCheck()) {
                totals.merge(new Key(requirement.chemical(), requirement.selector()), requirement.amount(), Math::addExact);
            }
        }

        return result;
    }

    private record Key(ResourceLocation chemical, String selector) {}
}
