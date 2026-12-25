package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;

import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonParser;

import java.util.Map;

/**
 * Test-only access to the same frozen declaration builder used by paid starts.
 */
public final class MeteorRunFixtures {

    private MeteorRunFixtures() {}

    public static FrozenRecipeRun prepare(RecipeExecutionTicket ticket, int index) {
        if (!ticket.hatches().isEmpty()) {
            throw new IllegalArgumentException("The external-only meteor fixture must have no native logical ports");
        }
        var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_meteor_budgeted_output","duration":1,
                 "inputs":[],"outputs":[],"meteor_output":{"catalyst":"minecraft:iron_block","count":1}}
                """).getAsJsonObject(), ticket.level().registryAccess()));

        return FrozenRecipeFactory.prepare(
                ResourceLocation.parse("mmcece:meteor_budget_run_" + index),
                recipe,
                0,
                ticket.level().registryAccess(),
                ticket.hatches(),
                ticket.level().getGameTime(),
                UpgradeSnapshot.identity(0),
                InputGroup.SHARED,
                1,
                Map.of(),
                null).run();
    }
}
