package com.lw.modularmachine.machine.recipe;

import com.google.gson.JsonElement;
import net.minecraft.resources.ResourceLocation;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import com.lw.modularmachine.api.smart.SmartNumberRequirement;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.google.gson.JsonObject;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;

/** Compact in-memory inputs for isolated codec and execution tests. */
public final class RecipeTestDefinitions {
  private RecipeTestDefinitions() {
  }

  public static MachineRecipeDeclaration decode(JsonObject data, HolderLookup.Provider registries) {
    var ops = registries.createSerializationContext(JsonOps.INSTANCE);
    var fields = ops.getMap(data).getOrThrow();
    return new MachineRecipeDeclaration(
        ResourceLocation.parse(data.get("machine").getAsString()),
        data.has("priority") ? data.get("priority").getAsInt() : 0,
        data.get("duration").getAsInt(),
        RecipeResourceDefinitions.CODEC.decode(ops, fields).getOrThrow(),
        Optional.ofNullable(data.get("failure_action")).map(value -> RecipeFailureAction.parse(value.getAsString())),
        Optional.ofNullable(data.get("parallelized")).map(JsonElement::getAsBoolean),
        data.has("random_seed") ? data.get("random_seed").getAsLong() : 0,
        SmartNumberRequirement.CODEC.listOf().optionalFieldOf("interface_inputs", List.of()).decode(ops, fields).getOrThrow(),
        RecipeSelectors.CODEC.optionalFieldOf("selectors", RecipeSelectors.NONE).decode(ops, fields).getOrThrow(),
        RecipeExecutionOptions.MAP_CODEC.decode(ops, fields).getOrThrow(),
        RecipeScriptOptions.CODEC.decode(ops, fields).getOrThrow(),
        IngredientArrayData.MAP_CODEC.decode(ops, fields).getOrThrow(),
        TriggeredResourceData.MAP_CODEC.decode(ops, fields).getOrThrow(),
        RecipeModifier.CODEC.listOf().optionalFieldOf("modifiers", List.of()).decode(ops, fields).getOrThrow(),
        data.has("fluid_per_tick"),
        data.has("selectors") ? data.getAsJsonObject("selectors").keySet() : Set.of());
  }

  public static MachineRecipe compile(JsonElement data, HolderLookup.Provider registries) {
    return MachineRecipeCompiler.compile(decode(data.getAsJsonObject(), registries));
  }
}
