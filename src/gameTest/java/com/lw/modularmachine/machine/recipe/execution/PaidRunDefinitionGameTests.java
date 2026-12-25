package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.Map;

@GameTestHolder("mmcece_adapter")
@PrefixGameTestTemplate(false)
public final class PaidRunDefinitionGameTests {

    private static final ResourceLocation RECIPE = ResourceLocation.parse("typed_test:paid_execution_definition");

    private PaidRunDefinitionGameTests() {}

    @GameTest(template = "empty16")
    public static void preparedStartupKeepsToolsAndFluidBeforePaidItemCleanup(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var registries = helper.getLevel().registryAccess();
        var declaration = RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"random_seed":42,
                 "inputs":[{"ingredient":{"kind":"item","id":"minecraft:iron_ingot"},"amount":300},
                           {"stack":{"id":"minecraft:diamond_pickaxe"},"amount":1}],
                 "item_payments":{"tools":[{"row":1,"durability":1}]},
                 "fluid_inputs":[{"id":"minecraft:water","amount":10}],
                 "fluid_per_tick_inputs":[{"id":"minecraft:water","amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "triggered_resources":[{"resource":"item","io":"input","tick":2,"amount":1,"item":{"id":"minecraft:emerald"}}]}
                """).getAsJsonObject(), registries);
        var recipe = MachineRecipeCompiler.compile(declaration);
        var prepared = FrozenRecipeFactory.prepare(
                RECIPE,
                recipe,
                0,
                registries,
                ticket.hatches(),
                -1,
                UpgradeSnapshot.identity(0),
                InputGroup.SHARED,
                1,
                Map.of(),
                null);
        var startup = prepared.startupResources().get(RecipeResourceDefinitions.ITEM);
        helper.assertTrue(
                startup.inputs().size() == 2 && startup.inputs().getFirst().amount() == 300 && startup.payments().tools().size() == 1,
                "The unpaid startup draft retains logical inputs and tool rows");
        helper.assertTrue(
                prepared.fluidInputClaims().size() == 1 && prepared.fluidInputClaims().getFirst().stack().getAmount() == 10,
                "Startup fluid claims are captured before building paid execution data");
        var run = prepared.run();
        var restored = FrozenRecipeRun.read(run.save(), registries);
        var paidItems = restored.resourceData(registries).get(RecipeResourceDefinitions.ITEM);
        helper.assertTrue(
                paidItems.inputs().isEmpty() && paidItems.payments().isEmpty(),
                "The paid run cannot repeat ordinary item or tool startup payment");
        helper.assertTrue(
                paidItems.outputs().size() == 1 && paidItems.outputs().getFirst().ingredientStack().is(Items.DIRT),
                "Paid execution keeps the complete frozen item output");
        var fluid = restored.resourceData(registries).get(RecipeResourceDefinitions.FLUID);
        helper.assertTrue(
                fluid.inputs().size() == 1 && fluid.perTickInputs().size() == 1 && fluid.perTickInputs().getFirst().stack().getAmount() == 1,
                "Other resource stages retain their own existing frozen contracts");
        var triggers = restored.definition().getList("triggered_resources", Tag.TAG_COMPOUND);
        helper.assertTrue(
                triggers.size() == 1 && triggers.getCompound(0).getInt("tick") == 2 && triggers.getCompound(0).getCompound("item").getString("id").equals("minecraft:emerald"),
                "Future item triggers retain their original timing and exact item identity");
        var rebound = prepared.atStartTick(100);
        helper.assertTrue(
                rebound.run().runId().equals(run.runId()) && rebound.run().randomSeed() == 42 && rebound.startupResources().equals(prepared.startupResources()) && rebound.fluidInputClaims().equals(prepared.fluidInputClaims()),
                "Final commit stamping reuses the same startup draft and random identity");
        helper.assertTrue(
                recipe.inputs().size() == 2 && !recipe.itemPayments().isEmpty(),
                "Building paid execution data does not mutate the complete original recipe");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void paidFreezeRejectsAnUnresolvedMaterialGroup(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var registries = helper.getLevel().registryAccess();
        var declaration = RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"inputs":[],
                 "ingredient_arrays":[{"alternatives":[{"resource":"item","item":{"id":"minecraft:diamond"},"amount":1}]}],
                 "outputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}]}
                """).getAsJsonObject(), registries);
        boolean rejected = false;
        try {
            FrozenRecipeFactory.freeze(RECIPE, MachineRecipeCompiler.compile(declaration), 0, registries, ticket.hatches(), -1);
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        helper.assertTrue(rejected, "A paid run cannot silently discard an unselected material-group startup proof");
        helper.succeed();
    }
}
