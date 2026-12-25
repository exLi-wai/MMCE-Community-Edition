package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;

import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonParser;

import java.util.Map;

/** Test-only access to the ordinary paid declaration freezer. */
public final class EnvironmentRunFixtures {

    private EnvironmentRunFixtures() {}

    public static FrozenRecipeRun prepare(RecipeExecutionTicket source) {
        var declaration = JsonParser.parseString("""
                {"machine":"mmcece:test_environment_planning","duration":20,
                 "inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:diamond"},"amount":1}],
                 "environment":[{"type":"time","begin":0,"end":12000}]}
                """).getAsJsonObject();
        var definition = MachineRecipeCompiler
                .compile(RecipeTestDefinitions.decode(declaration, source.level().registryAccess()));
        var nativeHatches = RecipeExecutionTicket.capture(source.owner())
                .orElseThrow(
                        () -> new IllegalStateException("Environment run fixture could not capture its actual native item ports"))
                .hatches();
        if (nativeHatches.stream().noneMatch(hatch -> hatch.kind() == HatchKind.ITEM_OUTPUT)) {
            throw new IllegalStateException(
                    "Environment run fixture definition did not declare a typed logical item output bus");
        }
        return FrozenRecipeFactory.prepare(
                ResourceLocation.parse("mmcece:environment_planning"),
                definition,
                source.definitionEpoch(),
                source.level().registryAccess(),
                nativeHatches,
                source.level().getGameTime(),
                UpgradeSnapshot.identity(0),
                InputGroup.SHARED,
                1,
                Map.of(),
                null).run();
    }
}
