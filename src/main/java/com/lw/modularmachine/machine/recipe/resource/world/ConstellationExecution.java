package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.recipe.resource.environment.ConstellationRecipeData;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightComponent;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.ConditionRecipeExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.util.Mods;

import java.util.List;

public final class ConstellationExecution {

    private ConstellationExecution() {}

    public static void register() {
        ConditionRecipeExecution.register(
                RecipeResourceDefinitions.CONSTELLATION,
                ConstellationConditionPlanning::new,
                "Constellation conditions have no outputs",
                (data, registries) -> {
                    if (!Mods.ASTRAL_SORCERY.isLoaded()) {
                        throw new IllegalArgumentException("Constellation conditions require Astral Sorcery");
                    }
                    data.active().forEach(id -> {
                        if (StarlightComponent.constellation(id) == null) {
                            throw new IllegalArgumentException("Unknown constellation: " + id);
                        }
                    });
                });
    }

    public static ConstellationConditionPlanning plan(RecipeExecutionTicket ticket, ConstellationRecipeData data) {
        return new ConstellationConditionPlanning(ticket, List.of(data).iterator());
    }
}
