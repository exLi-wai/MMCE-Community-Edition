package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.List;
import java.util.Map;

/**
 * Declaration bounds yield before any world capture, payment or output
 * planning.
 */
@GameTestHolder("mmcece_resource_regression")
@PrefixGameTestTemplate(false)
public final class ParallelArithmeticBudgetGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:parallel_arithmetic");

    private ParallelArithmeticBudgetGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void arithmetic_rows_share_work_and_preserve_the_original_scalar_bounds(GameTestHelper helper) {
        var json = declaration();
        json.addProperty("duration", 100);
        json.addProperty("energy_per_tick", Long.MAX_VALUE / 8);
        json.addProperty("energy_output_per_tick", Long.MAX_VALUE / 3);
        var inputs = new JsonArray();
        var tickOutputs = new JsonArray();
        var completion = new JsonArray();
        var triggers = new JsonArray();
        for (int row = 0; row < 65; row++) {
            inputs.add(fluidRow(row, 100_000_000 + row, false));
            tickOutputs.add(fluidRow(row, 100_000_000 + row, false));
            completion.add(fluidRow(row, 100_000_000 + row, row % 7 == 0));
            var trigger = JsonParser.parseString("""
                    {"resource":"item","io":"output","tick":1,"amount":1,"item":{"id":"minecraft:iron_ingot"}}
                    """).getAsJsonObject();
            trigger.addProperty("tick", row + 1);
            triggers.add(trigger);
        }
        json.add("fluid_per_tick_inputs", inputs);
        json.add("fluid_per_tick_outputs", tickOutputs);
        json.add("fluid_outputs", completion);
        json.add("triggered_resources", triggers);
        var random = new JsonArray();
        for (int group = 0; group < 16; group++) {
            random.add(JsonParser.parseString("""
                    {"chance":0.5,"alternatives":[
                      {"resource":"item","item":{"id":"minecraft:coal"},"amount":2,"chance":0.5},
                      {"resource":"item","item":{"id":"minecraft:coal"},"amount":3,"chance":0.5},
                      {"resource":"item","item":{"id":"minecraft:diamond"},"amount":5,"chance":0}]}
                    """));
        }
        json.add("random_item_outputs", random);
        var definition = MachineRecipeCompiler
                .compile(RecipeTestDefinitions.decode(json, helper.getLevel().registryAccess()));
        var ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var before = MachineRecipe.CODEC.codec().encodeStart(ops, definition)
                .getOrThrow();
        var upgrades = new UpgradeSnapshot(0, 64, 1, 1, 2, 1, 2, 1);
        for (int slice : new int[] { 1, 7, 64 }) {
            try (var planning = new ParallelArithmeticPlanning(definition, 64, true, upgrades)) {
                helper.assertTrue(
                        !planning.complete() && planning.advance(0) == 0,
                        "Constructor or zero work completed arithmetic declaration scans");
                boolean unavailable = false;
                try {
                    planning.maximum();
                } catch (IllegalStateException expected) {
                    unavailable = true;
                }
                helper.assertTrue(unavailable, "Partial arithmetic exposed an unproved maximum");
                int work = 0;
                int visits = 0;
                while (!planning.complete() && visits++ < 20_000) {
                    helper.assertTrue(planning.advance(0) == 0, "Zero work resumed a declaration cursor");
                    int used = planning.advance(slice);
                    helper.assertTrue(used >= 0 && used <= slice, "A nested arithmetic stage reopened the owner allowance");
                    work += used;
                }
                // Input FE is upgraded to floor(MAX/4); output FE independently caps
                // three instances. All native Fluid row bounds admit at least ten.
                helper.assertTrue(
                        planning.complete() && planning.maximum() == 3 && work > 65 * 4,
                        "Arithmetic changed the separate FE directions, row bounds or continuation");
                helper.assertTrue(planning.advance(1) == 0, "Completed bounds repeated their declaration work");
            }
        }
        helper.assertTrue(
                before.equals(
                        MachineRecipe.CODEC.codec().encodeStart(ops, definition).getOrThrow()),
                "Read-only arithmetic modified the source definition or sampled weighted outputs");
        var discarded = new ParallelArithmeticPlanning(definition, 64, true, upgrades);
        discarded.advance(1);
        discarded.close();
        boolean refused = false;
        try {
            discarded.advance(1);
        } catch (IllegalStateException expected) {
            refused = true;
        }
        helper.assertTrue(refused, "An abandoned arithmetic cursor resumed after its owner closed");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void ordinary_and_factory_admission_spend_the_same_budget_before_resource_probes(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var definition = MachineRecipeCompiler
                .compile(RecipeTestDefinitions.decode(declaration(), helper.getLevel().registryAccess()));
        var candidate = definition.compile(RECIPE, helper.getLevel().registryAccess());
        var catalog = RecipeCatalog.fromDefinitions(
                MACHINE,
                List.of(candidate),
                Map.of(RECIPE.toString(), definition),
                () -> true,
                null,
                List.of());
        var input = (MachineHatchBlockEntity) helper.getLevel()
                .getBlockEntity(ticket.owner().structurePosition().offset(-1, 0, 1));
        var output = (MachineHatchBlockEntity) helper.getLevel()
                .getBlockEntity(ticket.owner().structurePosition().offset(1, 0, 1));
        for (boolean aggregate : List.of(true, false)) {
            var plan = RecipeStartPlan.prepared(ticket, catalog, candidate, List.of(), List.of(), 42, null);
            var admission = new ParallelRecipeAdmission(plan, definition, 2, aggregate, UpgradeSnapshot.identity(0));
            try {
                helper.assertTrue(
                        admission.advance(0) == -1 && admission.remainingBudget() == 0,
                        "Zero owner work started a nested admission stage");
                int result = -1;
                int visits = 0;
                while (result < 0 && visits++ < 20_000) {
                    result = admission.advance(1);
                    helper.assertTrue(
                            admission.remainingBudget() >= 0 && admission.remainingBudget() <= 1,
                            "Parallel arithmetic and resource probes used separate allowances");
                    helper.assertTrue(
                            input.resources().inventory().getStackInSlot(0).getCount() == 2 && output.resources().inventory().getStackInSlot(0).isEmpty(),
                            "Read-only arithmetic/admission wrote live inventory");
                }
                helper.assertTrue(
                        result == 2 && visits > 3,
                        "The real parallel admission failed to resume its declaration bounds and exact resource probes");
            } finally {
                admission.close();
                plan.close();
            }
        }
        helper.succeed();
    }

    private static JsonObject declaration() {
        return JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":20,"parallelized":true,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
    }

    private static JsonObject fluidRow(int row, int amount, boolean fixed) {
        var result = JsonParser.parseString("{\"id\":\"minecraft:water\",\"amount\":1}").getAsJsonObject();
        result.addProperty("amount", amount);
        result.addProperty("selector", "row_" + row);
        result.addProperty("parallel_unaffected", fixed);
        return result;
    }
}
