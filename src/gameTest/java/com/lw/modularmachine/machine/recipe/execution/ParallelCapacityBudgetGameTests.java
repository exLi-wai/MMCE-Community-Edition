package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Real captured capacity bounds yield without paying or bypassing the exact
 * admission gate.
 */
@GameTestHolder("mmcece_parallel_capacity_budget")
@PrefixGameTestTemplate(false)
public final class ParallelCapacityBudgetGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_parallel_capacity_budgeted");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:parallel_capacity_budgeted");
    private static final int[][] FLUID_OFFSETS = { { 0, 1, 1 }, { 0, 2, 1 }, { 1, 1, 1 }, { -1, 1, 1 } };

    private ParallelCapacityBudgetGameTests() {}

    private record Fixture(
                           MachineControllerBlockEntity owner,
                           MachineHatchBlockEntity input,
                           MachineHatchBlockEntity output,
                           List<MachineHatchBlockEntity> fluids) {}

    private record Image(List<Long> revisions, List<List<ItemStack>> items, List<FluidStack> fluids) {}

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void item_output_bound_keeps_fixed_exact_capacity_and_shared_empty_slots_coarse(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            for (int slot = 0; slot < fixture.output().resources().inventory().getSlots(); slot++) {
                fixture.output().resources().inventory().setStackInSlot(slot, new ItemStack(Items.IRON_INGOT, 54));
            }
            fixture.output().resources().inventory().setStackInSlot(0, namedIron(54));
            var definition = definition(
                    helper,
                    List.of(itemRow(helper, namedIron(1), 2, true), itemRow(helper, namedIron(1), 4, false)),
                    List.of());
            var plan = plan(fixture, definition);
            var before = image(fixture);
            helper.assertTrue(
                    outputLimit(helper, fixture, plan, before) == 2,
                    "Item bound mixed plain components into exact output space or multiplied its fixed row");
            for (int repeat = 0; repeat < 16; repeat++) {
                var cached = plan.prepareOutputLimit(0);
                helper.assertTrue(
                        cached.complete() && cached.maximum() == 2 && cached.workUsed() == 0,
                        "Completed Item output bound did not answer from its existing plan cache");
            }
            var candidate = plan.recipe();
            var other = new RecipeCandidate<>(
                    candidate.id() + "/other",
                    0,
                    candidate.inputs(),
                    candidate.outputs().stream()
                            .map(
                                    row -> new RecipeCandidate.Output<>(
                                            row.key().withSelector("other"),
                                            row.count(),
                                            row.parallelUnaffected(),
                                            row.ignoreOutputCheck()))
                            .toList());
            var otherSelector = new RecipeItemOutputLimit(plan.source(), other, true);
            finishItemLimit(helper, fixture, before, otherSelector);
            helper.assertTrue(otherSelector.maximum() == 0, "An unrelated output selector borrowed feed capacity");
            assertUnchanged(helper, fixture, before);

            for (int slot = 0; slot < fixture.output().resources().inventory().getSlots(); slot++) {
                fixture.output().resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
            }
            fixture.output().resources().inventory()
                    .setStackInSlot(fixture.output().resources().inventory().getSlots() - 1, ItemStack.EMPTY);
            var shared = definition(
                    helper,
                    List.of(
                            itemRow(helper, new ItemStack(Items.IRON_INGOT), 40, false),
                            itemRow(helper, new ItemStack(Items.GOLD_INGOT), 40, false)),
                    List.of());
            var sharedPlan = plan(fixture, shared);
            var sharedBefore = image(fixture);
            helper.assertTrue(
                    outputLimit(helper, fixture, sharedPlan, sharedBefore) == 1,
                    "Coarse per-key capacity should retain the candidate that shares one empty slot");
            helper.assertTrue(
                    parallelLimit(helper, fixture, sharedPlan, shared, 1, sharedBefore) == 0,
                    "Coarse output capacity bypassed the exact two-key/one-empty-slot admission gate");
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void fluid_input_bound_aggregates_exact_rows_and_distinguishes_fixed_factory_costs(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            var definition = fluidDefinition(helper);
            var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
            var before = image(fixture);
            var ordinary = new RecipeFluidInputLimit(ticket, definition, 8, true);
            finishFluidLimit(helper, fixture, before, ordinary);
            helper.assertTrue(
                    ordinary.maximum() == 2,
                    "Ordinary Fluid bound lost 3+4 exact feed stock, mixed named/other stock, or multiplied fixed rows");
            var factory = new RecipeFluidInputLimit(ticket, definition, 8, false);
            finishFluidLimit(helper, fixture, before, factory);
            helper.assertTrue(factory.maximum() == 1, "Independent factory runs shared the fixed-per-run Fluid row");
            helper.assertTrue(
                    factory.advance(0) == 0 && factory.advance(1) == 0 && factory.maximum() == 1,
                    "Completed Fluid capacity repeated captured-port work");
            assertUnchanged(helper, fixture, before);
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void item_output_bound_keeps_exact_demands_beyond_long_range(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            var definition = definition(helper, List.of(itemRow(helper, namedIron(1), 1, false)), List.of());
            var plan = plan(fixture, definition);
            var key = plan.recipe().outputs().getFirst().key();
            var before = image(fixture);
            for (boolean fixed : List.of(false, true)) {
                var candidate = RecipeCandidate.outputOnly(
                        "mmcece_test:capacity_beyond_long/" + fixed,
                        List.of(
                                new RecipeCandidate.Output<>(key, Long.MAX_VALUE, fixed),
                                new RecipeCandidate.Output<>(key, 1, fixed)));
                var limit = new RecipeItemOutputLimit(plan.source(), candidate, true);
                finishItemLimit(helper, fixture, before, limit);
                helper.assertTrue(
                        limit.maximum() == 0,
                        "An exact output demand above long range overflowed or admitted finite output space");
                helper.assertTrue(
                        limit.advance(0) == 0 && limit.advance(1) == 0 && limit.maximum() == 0,
                        "Completed overlong output capacity repeated its captured work");
            }
            assertUnchanged(helper, fixture, before);
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void item_output_bound_charges_fixed_rows_for_each_independent_factory_run(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            for (int slot = 0; slot < fixture.output().resources().inventory().getSlots(); slot++) {
                fixture.output().resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
            }
            fixture.output().resources().inventory().setStackInSlot(0, namedIron(54));
            var definition = definition(
                    helper,
                    List.of(itemRow(helper, namedIron(1), 2, true), itemRow(helper, namedIron(1), 4, false)),
                    List.of());
            var plan = plan(fixture, definition);
            var before = image(fixture);
            var ordinary = new RecipeItemOutputLimit(plan.source(), plan.recipe(), true);
            finishItemLimit(helper, fixture, before, ordinary);
            helper.assertTrue(ordinary.maximum() == 2, "Ordinary aggregate output bound multiplied its fixed output row");
            var factory = new RecipeItemOutputLimit(plan.source(), plan.recipe(), false);
            finishItemLimit(helper, fixture, before, factory);
            helper.assertTrue(factory.maximum() == 1, "Independent factory runs shared a fixed-per-run output row");
            assertUnchanged(helper, fixture, before);
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void item_output_capacity_captures_slots_once_for_all_exact_keys(GameTestHelper helper) {
        withFixture(helper, "item_output_bus_ludicrous", fixture -> {
            var registries = helper.getLevel().registryAccess();
            var stacks = List.of(
                    new ItemStack(Items.IRON_INGOT),
                    namedIron(1),
                    new ItemStack(Items.GOLD_INGOT),
                    new ItemStack(Items.COPPER_INGOT),
                    new ItemStack(Items.REDSTONE),
                    new ItemStack(Items.COAL),
                    new ItemStack(Items.DIAMOND),
                    new ItemStack(Items.EMERALD),
                    new ItemStack(Items.LAPIS_LAZULI),
                    new ItemStack(Items.AMETHYST_SHARD),
                    new ItemStack(Items.IRON_PICKAXE),
                    new ItemStack(Items.WOODEN_PICKAXE));
            var keys = stacks.stream().map(stack -> ItemResourceKey.of(stack, registries).withSelector("feed")).toList();
            var random = new Random(12062026L);
            for (int sample = 0; sample < 20; sample++) {
                int slots = fixture.output().resources().inventory().getSlots();
                for (int slot = 0; slot < slots; slot++) {
                    var stack = stacks.get(random.nextInt(stacks.size()));
                    fixture.output().resources().inventory().setStackInSlot(
                            slot,
                            slot >= slots / 2 ? ItemStack.EMPTY : stack.copyWithCount(1 + random.nextInt(stack.getMaxStackSize())));
                }
                var rows = new ArrayList<RecipeCandidate.Output<ItemResourceKey>>();
                for (var key : keys) {
                    rows.add(new RecipeCandidate.Output<>(key, 1 + random.nextInt(4), true));
                    rows.add(new RecipeCandidate.Output<>(key, 1 + random.nextInt(7), false));
                }
                var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                var before = image(fixture);
                for (boolean aggregate : List.of(true, false)) {
                    int expected = Integer.MAX_VALUE;
                    for (var key : keys) {
                        long capacity = 0;
                        for (int slot = 0; slot < slots; slot++) {
                            var stack = fixture.output().resources().inventory().getStackInSlot(slot);
                            if (stack.isEmpty() || key.matches(stack)) {
                                capacity += Math.max(
                                        0,
                                        Math.min(fixture.output().resources().inventory().getSlotLimit(slot), key.maxStackSize()) - stack
                                                .getCount());
                            }
                        }
                        long fixed = 0;
                        long required = 0;
                        for (var row : rows) {
                            if (row.key().equals(key)) {
                                if (aggregate && row.parallelUnaffected()) {
                                    fixed += row.count();
                                } else {
                                    required += row.count();
                                }
                            }
                        }
                        expected = (int) Math.min(expected, capacity < fixed ? 0 : (capacity - fixed) / required);
                    }
                    var candidate = RecipeCandidate.outputOnly("mmcece_test:indexed_output_capacity", rows);
                    var limit = new RecipeItemOutputLimit(ticket, candidate, aggregate);
                    helper.assertTrue(limit.advance(0) == 0 && !limit.complete(), "Output index advanced with zero work");
                    int work = 0;
                    while (!limit.complete() && work < 8192) {
                        helper.assertTrue(limit.advance(1) == 1, "Output index exceeded or reopened its work allowance");
                        work++;
                        assertUnchanged(helper, fixture, before);
                    }
                    helper.assertTrue(
                            limit.complete() && limit.maximum() == expected,
                            "Indexed capacity differs from the independent per-key physical-slot reference");
                    int ceiling = rows.size() + ticket.hatches().size() + slots + keys.size() * 6 + 8;
                    helper.assertTrue(
                            work <= ceiling,
                            "Output capacity repeated a physical-slot scan for each output key: " + work + " > " + ceiling);
                }
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void ordinary_parallel_admission_resumes_the_complete_capacity_chain(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            var definition = fluidDefinition(helper);
            var plan = plan(fixture, definition);
            var before = image(fixture);
            helper.assertTrue(
                    plan.prepareParallel(definition, 8, 0) < 0 && plan.parallelBudgetRemaining() == 0,
                    "Zero work turned incomplete parallel capacity into a shortage or admission");
            helper.assertTrue(
                    plan.prepareParallel(definition, 8, 1) < 0 && plan.parallelBudgetRemaining() == 0,
                    "The first capacity work failed to leave real parallel admission pending");
            long capturedTick = helper.getLevel().getGameTime();
            helper.runAfterDelay(1, () -> {
                helper.assertTrue(
                        helper.getLevel().getGameTime() > capturedTick,
                        "Parallel capacity did not cross an actual game tick before resuming");
                helper.assertTrue(
                        parallelLimit(helper, fixture, plan, definition, 8, before) == 2,
                        "Real ordinary parallel admission changed the exact Fluid maximum after yielding");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void pending_parallel_capacity_rejects_a_changed_physical_stamp(GameTestHelper helper) {
        withFixture(helper, fixture -> {
            var definition = fluidDefinition(helper);
            var plan = plan(fixture, definition);
            helper.assertTrue(
                    plan.prepareParallel(definition, 8, 1) < 0,
                    "The stamp fixture did not leave capacity preparation pending");
            setFluid(fixture.fluids().getFirst().resources(), new FluidStack(Fluids.WATER, 2));
            var changed = image(fixture);
            boolean rejected = false;
            try {
                plan.prepareParallel(definition, 8, 1);
            } catch (UpgradeRecipeCheckHandlers.StaleException expected) {
                rejected = true;
            }
            helper.assertTrue(rejected, "An old parallel-capacity continuation survived a changed physical resource stamp");
            assertUnchanged(helper, fixture, changed);
            helper.succeed();
        });
    }

    private static int outputLimit(GameTestHelper helper, Fixture fixture, RecipeStartPlan plan, Image before) {
        var result = plan.prepareOutputLimit(0);
        helper.assertTrue(
                !result.complete() && result.maximum() == 0 && result.workUsed() == 0,
                "Zero work exposed an unproved Item output maximum");
        for (int visit = 0; !result.complete() && visit < 8192; visit++) {
            helper.assertTrue(result.maximum() == 0, "Pending Item bound exposed a partial maximum");
            result = plan.prepareOutputLimit(1);
            helper.assertTrue(result.workUsed() <= 1, "Item bound exceeded one remaining owner work");
            assertUnchanged(helper, fixture, before);
        }
        helper.assertTrue(result.complete(), "Item output bound failed to finish its one-work continuation");

        return result.maximum();
    }

    private static void finishItemLimit(GameTestHelper helper, Fixture fixture, Image before, RecipeItemOutputLimit limit) {
        helper.assertTrue(limit.advance(0) == 0 && !limit.complete(), "Item helper completed without work");
        for (int visit = 0; !limit.complete() && visit < 8192; visit++) {
            helper.assertTrue(limit.advance(1) == 1, "Item helper reopened its work allowance");
            assertUnchanged(helper, fixture, before);
        }
        helper.assertTrue(limit.complete(), "Item helper did not complete its bounded capture");
    }

    private static void finishFluidLimit(GameTestHelper helper, Fixture fixture, Image before, RecipeFluidInputLimit limit) {
        helper.assertTrue(limit.advance(0) == 0 && !limit.complete(), "Fluid helper completed without work");
        for (int visit = 0; !limit.complete() && visit < 8192; visit++) {
            helper.assertTrue(limit.advance(1) == 1, "Fluid helper reopened its work allowance");
            assertUnchanged(helper, fixture, before);
        }
        helper.assertTrue(limit.complete(), "Fluid helper did not complete its bounded capture");
    }

    private static int parallelLimit(GameTestHelper helper, Fixture fixture, RecipeStartPlan plan, MachineRecipe definition, int request, Image before) {
        int result = -1;
        for (int visit = 0; result < 0 && visit < 8192; visit++) {
            result = plan.prepareParallel(definition, request, 1);
            helper.assertTrue(
                    plan.parallelBudgetRemaining() >= 0 && plan.parallelBudgetRemaining() <= 1,
                    "Parallel admission reopened a nested capacity/planner work allowance");
            assertUnchanged(helper, fixture, before);
        }
        helper.assertTrue(result >= 0, "Parallel admission did not finish its one-work continuation");

        return result;
    }

    private static RecipeStartPlan plan(Fixture fixture, MachineRecipe definition) {
        var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
        var candidate = definition.compile(RECIPE, ticket.level().registryAccess());
        var catalog = RecipeCatalog.fromDefinitions(
                MACHINE,
                List.of(candidate),
                Map.of(RECIPE.toString(), definition),
                () -> true,
                null,
                List.of());

        return RecipeStartPlan.prepared(ticket, catalog, candidate, List.of(), List.of(), 918273, null);
    }

    private static MachineRecipe fluidDefinition(GameTestHelper helper) {
        var rows = new ArrayList<JsonObject>();
        rows.add(fluidRow(helper, new FluidStack(Fluids.WATER, 1), true));
        rows.add(fluidRow(helper, new FluidStack(Fluids.WATER, 2), false));
        rows.add(fluidRow(helper, new FluidStack(Fluids.WATER, 1), false));
        rows.add(fluidRow(helper, namedWater(1), true));
        rows.add(fluidRow(helper, namedWater(4), false));

        return definition(helper, List.of(itemRow(helper, new ItemStack(Items.IRON_INGOT), 1, false)), rows);
    }

    private static MachineRecipe definition(GameTestHelper helper, List<JsonObject> outputs, List<JsonObject> fluidInputs) {
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_parallel_capacity_budgeted","duration":20,"parallelized":true,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[],"selectors":{"fluid_input":"feed"}}
                """).getAsJsonObject();
        var itemRows = new JsonArray();
        outputs.forEach(itemRows::add);
        json.add("outputs", itemRows);
        var fluidRows = new JsonArray();
        fluidInputs.forEach(fluidRows::add);
        if (!fluidRows.isEmpty()) {
            json.add("fluid_inputs", fluidRows);
        }

        return RecipeTestDefinitions.compile(json, helper.getLevel().registryAccess());
    }

    private static JsonObject itemRow(GameTestHelper helper, ItemStack stack, long amount, boolean fixed) {
        var row = new JsonObject();
        var encoded = ItemStack.CODEC
                .encodeStart(helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE), stack)
                .getOrThrow().getAsJsonObject();
        encoded.remove("count");
        row.add("stack", encoded);
        row.addProperty("amount", amount);
        row.addProperty("selector", "feed");
        row.addProperty("parallel_unaffected", fixed);

        return row;
    }

    private static JsonObject fluidRow(GameTestHelper helper, FluidStack stack, boolean fixed) {
        var row = FluidStack.CODEC
                .encodeStart(helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE), stack)
                .getOrThrow().getAsJsonObject();
        row.addProperty("parallel_unaffected", fixed);

        return row;
    }

    private static ItemStack namedIron(int amount) {
        var stack = new ItemStack(Items.IRON_INGOT, amount);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Capacity exact iron"));

        return stack;
    }

    private static FluidStack namedWater(int amount) {
        var stack = new FluidStack(Fluids.WATER, amount);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Capacity exact water"));

        return stack;
    }

    private static Image image(Fixture fixture) {
        var revisions = new ArrayList<Long>();
        var items = new ArrayList<List<ItemStack>>();
        for (var hatch : List.of(fixture.input(), fixture.output())) {
            revisions.add(hatch.resources().resourceRevision());
            var contents = new ArrayList<ItemStack>();
            for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
                contents.add(hatch.resources().inventory().getStackInSlot(slot).copy());
            }
            items.add(List.copyOf(contents));
        }
        var fluids = new ArrayList<FluidStack>();
        for (var hatch : fixture.fluids()) {
            revisions.add(hatch.resources().resourceRevision());
            fluids.add(hatch.resources().fluidTank().getFluid().copy());
        }

        return new Image(List.copyOf(revisions), List.copyOf(items), List.copyOf(fluids));
    }

    private static void assertUnchanged(GameTestHelper helper, Fixture fixture, Image before) {
        var after = image(fixture);
        helper.assertTrue(before.revisions().equals(after.revisions()), "Read-only capacity changed a resource revision");
        for (int bus = 0; bus < before.items().size(); bus++) {
            helper.assertTrue(
                    before.items().get(bus).size() == after.items().get(bus).size(),
                    "Read-only capacity changed the physical bus size");
            for (int slot = 0; slot < before.items().get(bus).size(); slot++) {
                helper.assertTrue(
                        ItemStack.matches(before.items().get(bus).get(slot), after.items().get(bus).get(slot)),
                        "Read-only capacity changed an Item stack or its components");
            }
        }
        for (int tank = 0; tank < before.fluids().size(); tank++) {
            helper.assertTrue(
                    FluidStack.matches(before.fluids().get(tank), after.fluids().get(tank)),
                    "Read-only capacity changed a Fluid amount or its components");
        }
        helper.assertTrue(fixture.owner().runningRecipe().isEmpty(), "Read-only capacity installed a paid run");
    }

    private static void withFixture(GameTestHelper helper, Consumer<Fixture> test) {
        withFixture(helper, "item_output_bus_normal", test);
    }

    private static void withFixture(GameTestHelper helper, String outputHatch, Consumer<Fixture> test) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(
                origin.offset(-1, 0, 1),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(origin.offset(1, 0, 1), MachineRegistries.HATCHES.get(outputHatch).get().defaultBlockState());
        var fluids = new ArrayList<MachineHatchBlockEntity>();
        for (var offset : FLUID_OFFSETS) {
            var position = origin.offset(offset[0], offset[1], offset[2]);
            level.setBlockAndUpdate(
                    position,
                    MachineRegistries.HATCHES.get("fluid_input_hatch_normal").get().defaultBlockState());
            fluids.add((MachineHatchBlockEntity) level.getBlockEntity(position));
        }
        var owner = (MachineControllerBlockEntity) level.getBlockEntity(origin);
        owner.bindMachine(MACHINE);
        var input = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
        var output = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 1));
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 8));
        setFluid(fluids.get(0).resources(), new FluidStack(Fluids.WATER, 3));
        setFluid(fluids.get(1).resources(), new FluidStack(Fluids.WATER, 4));
        setFluid(fluids.get(2).resources(), namedWater(9));
        setFluid(fluids.get(3).resources(), new FluidStack(Fluids.WATER, 100));
        helper.runAfterDelay(2, () -> {
            for (int visit = 0; visit < 200 && RecipeExecutionTicket.capture(owner).isEmpty(); visit++) {
                StructureService.advance(level, 512, 64, 50_000_000L);
            }
            helper.assertTrue(RecipeExecutionTicket.capture(owner).isPresent(), "Parallel capacity fixture did not settle");
            test.accept(new Fixture(owner, input, output, List.copyOf(fluids)));
        });
    }
}
