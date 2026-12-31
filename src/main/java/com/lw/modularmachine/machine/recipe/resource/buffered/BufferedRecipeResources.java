package com.lw.modularmachine.machine.recipe.resource.buffered;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.EmberRecipeData;
import com.lw.modularmachine.api.recipe.LaserRecipeData;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.world.level.block.Block;

import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class BufferedRecipeResources {

    private BufferedRecipeResources() {}

    public static final BufferedRecipeExecution<LaserRecipeData> LASER = BufferedRecipeExecution.inputOnly(
            RecipeResourceDefinitions.LASER, () -> block(MachineRegistries.LASER_INPUT_HATCH), LaserRecipeData::inputs, amount -> amount >= 0);
    public static final BufferedRecipeExecution<EmberRecipeData> EMBER = BufferedRecipeExecution.inputOnly(
            RecipeResourceDefinitions.EMBER, () -> MachineRegistries.EMBER_INPUT_HATCHES.values().stream().map(definition -> definition.get()).collect(Collectors.toUnmodifiableSet()),
            EmberRecipeData::inputs, EmberRecipeData::supportsMicros);
    public static final BufferedRecipeExecution<BufferedAmountRecipeData> MANA = BufferedRecipeExecution.scalar(
            RecipeResourceDefinitions.MANA, () -> block(MachineRegistries.SPARK_MANA_INPUT), () -> block(MachineRegistries.SPARK_MANA_OUTPUT));
    public static final BufferedRecipeExecution<BufferedAmountRecipeData> AURA = BufferedRecipeExecution.inputOnly(
            RecipeResourceDefinitions.AURA, () -> block(MachineRegistries.AURA_INPUT), BufferedAmountRecipeData::inputs, amount -> amount >= 0);
    public static final BufferedRecipeExecution<BufferedAmountRecipeData> HEAT = new BufferedRecipeExecution<>(
            RecipeResourceDefinitions.HEAT, () -> block(MachineRegistries.HEAT_INPUT), () -> block(MachineRegistries.HEAT_OUTPUT),
            BufferedAmountRecipeData::inputs, BufferedAmountRecipeData::outputs, amount -> amount >= 0);
    public static final BufferedRecipeExecution<BufferedAmountRecipeData> LIFE_ESSENCE = BufferedRecipeExecution.scalar(
            RecipeResourceDefinitions.LIFE_ESSENCE, () -> block(MachineRegistries.LIFE_ESSENCE_INPUT), () -> block(MachineRegistries.LIFE_ESSENCE_OUTPUT));

    private static Set<? extends Block> block(Supplier<? extends Block> holder) {
        return holder == null ? Set.of() : Set.of(holder.get());
    }
}
