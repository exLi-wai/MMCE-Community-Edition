package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Real search continuation keeps resource planning separate from fresh payment.
 */
@GameTestHolder("mmcece_input_preparation")
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = "mmcece")
public final class ResourceSearchContinuationGameTests {

    private static final String NAMESPACE = "mmcece_input_preparation";
    private static final ResourceLocation MAIN = ResourceLocation.parse("mmcece_test:resource_continuation_quartz");
    private static final ResourceLocation FALLBACK = ResourceLocation.parse("mmcece_test:resource_continuation_lapis");
    private static final ResourceLocation FLUID_ARRAY = ResourceLocation.parse("mmcece_test:resource_continuation_array");
    private static final int SEARCH_WORK = 4;

    private ResourceSearchContinuationGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        // NeoForge also runs these tests under their explicit "mmcece" template namespace.
        var namespaces = List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(","));
        if (!namespaces.contains("mmcece") && !namespaces.contains(NAMESPACE)) {
            return;
        }
        event.add(MAIN, RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"parallelized":false,"priority":1000,
                 "inputs":[{"stack":{"id":"minecraft:quartz"},"amount":2}],
                 "outputs":[{"stack":{"id":"minecraft:redstone"},"amount":1}]}
                """).getAsJsonObject(), event.registries()));
        event.add(FALLBACK, RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"parallelized":false,"priority":999,
                 "inputs":[{"stack":{"id":"minecraft:lapis_lazuli"},"amount":2}],
                 "outputs":[{"stack":{"id":"minecraft:emerald"},"amount":1}]}
                """).getAsJsonObject(), event.registries()));
        event.add(FLUID_ARRAY, RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"parallelized":false,"priority":998,
                 "inputs":[],
                 "ingredient_arrays":[{"alternatives":[
                   {"resource":"item","item":{"id":"minecraft:diamond"},"amount":2},
                   {"resource":"item","item":{"id":"minecraft:emerald"},"amount":2}]}],
                 "fluid_inputs":[{"id":"minecraft:water","amount":250}],
                 "fluid_outputs":[{"id":"minecraft:lava","amount":100}],
                 "outputs":[{"stack":{"id":"minecraft:amethyst_shard"},"amount":1}]}
                """).getAsJsonObject(), event.registries()));
    }

    @GameTest(templateNamespace = "mmcece", template = "empty16", timeoutTicks = 600)
    public static void input_empty_refill_and_output_drain_keep_one_search_and_pay_once(GameTestHelper helper) {
        fixture(helper, scenario -> {
            var search = scenario.begin(MAIN);
            scenario.continueToPlan(search, visit -> {
                scenario.input.resources().inventory()
                        .setStackInSlot(0, (visit & 1) == 0 ? ItemStack.EMPTY : new ItemStack(Items.QUARTZ, 4));
                scenario.input.resources().inventory()
                        .setStackInSlot(1, (visit & 1) == 0 ? new ItemStack(Items.IRON_INGOT, 3) : ItemStack.EMPTY);
                scenario.output.resources().inventory()
                        .setStackInSlot(0, (visit & 1) == 0 ? ItemStack.EMPTY : new ItemStack(Items.REDSTONE, 7));
            }, plan -> {
                helper.assertTrue(plan.recipe().id().equals(MAIN.toString()), "The captured quartz candidate must survive");
                scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.QUARTZ, 3));
                scenario.input.resources().inventory().setStackInSlot(1, new ItemStack(Items.IRON_INGOT, 3));
                scenario.output.resources().inventory().setStackInSlot(0, new ItemStack(Items.REDSTONE, 2));
                scenario.start(plan);
                search.close();
                helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 1, "Only the fresh two-quartz demand is paid");
                helper.assertValueEqual(scenario.countInput(Items.IRON_INGOT), 3, "Unrelated input remains untouched");
                helper.assertValueEqual(scenario.countOutput(Items.REDSTONE), 2, "Startup preserves the live output image");
                scenario.finish(() -> {
                    helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 1, "Completion does not debit input again");
                    helper.assertValueEqual(scenario.countInput(Items.IRON_INGOT), 3, "Completion preserves unrelated input");
                    helper.assertValueEqual(scenario.countOutput(Items.REDSTONE), 3, "Exactly one new redstone is produced");
                });
            });
        });
    }

    @GameTest(templateNamespace = "mmcece", template = "empty16", timeoutTicks = 600)
    public static void moved_selected_slot_retries_the_same_unpaid_recipe_in_the_same_search(GameTestHelper helper) {
        fixture(helper, scenario -> {
            var search = scenario.begin(MAIN);
            var original = scenario.selected(search);
            scenario.input.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
            scenario.input.resources().inventory().setStackInSlot(2, new ItemStack(Items.QUARTZ, 3));
            helper.assertTrue(
                    scenario.unpaused(() -> original.start(65_536)) == AtomicRecipeStarter.Result.STALE,
                    "An emptied physical witness must reject the old selected payment");
            scenario.assertUnpaid();
            helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 3, "A stale witness cannot debit its new slot");
            helper.assertTrue(
                    scenario.unpaused(() -> search.retrySelectedResources(original)),
                    "The enclosing search must accept local resource retry");
            scenario.continueToPlan(search, visit -> {}, fresh -> {
                helper.assertTrue(fresh != original, "Retry must acquire a new physical resource witness");
                helper.assertTrue(fresh.recipe().id().equals(MAIN.toString()), "Local retry must retain the selected recipe");
                scenario.start(fresh);
                search.close();
                helper.assertTrue(
                        scenario.input.resources().inventory().getStackInSlot(0).isEmpty(),
                        "The abandoned slot stays empty");
                helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 1, "The fresh slot is charged exactly once");
                scenario.finish(() -> {
                    helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 1, "The moved remainder is never paid twice");
                    helper.assertValueEqual(scenario.countOutput(Items.REDSTONE), 1, "The locally retried run produces once");
                });
            });
        });
    }

    @GameTest(templateNamespace = "mmcece", template = "empty16", timeoutTicks = 600)
    public static void shortage_during_local_retry_skips_only_that_candidate_without_partial_payment(GameTestHelper helper) {
        fixture(helper, scenario -> {
            scenario.input.resources().inventory().setStackInSlot(2, new ItemStack(Items.LAPIS_LAZULI, 3));
            var search = scenario.begin(MAIN, FALLBACK);
            var original = scenario.selected(search);
            helper.assertTrue(original.recipe().id().equals(MAIN.toString()), "The higher-priority quartz recipe wins first");
            scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.QUARTZ));
            helper.assertTrue(
                    scenario.unpaused(() -> original.start(65_536)) == AtomicRecipeStarter.Result.STALE,
                    "An actual shortage must reject the selected payment");
            scenario.assertUnpaid();
            helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 1, "Rejected start preserves the incomplete quartz");
            helper.assertValueEqual(scenario.countInput(Items.LAPIS_LAZULI), 3, "Rejected start preserves other demand");
            helper.assertTrue(
                    scenario.unpaused(() -> search.retrySelectedResources(original)),
                    "A failed current witness must allow bounded candidate-local retry");
            scenario.continueToPlan(search, visit -> {}, fallback -> {
                helper.assertTrue(
                        fallback.recipe().id().equals(FALLBACK.toString()),
                        "An infeasible local retry must resume the enclosing cursor at the next legal recipe");
                scenario.start(fallback);
                search.close();
                helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 1, "Fallback cannot partly pay the rejected recipe");
                helper.assertValueEqual(scenario.countInput(Items.LAPIS_LAZULI), 1, "Fallback pays only its own full demand");
                scenario.finish(() -> {
                    helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 1, "The rejected input remains after completion");
                    helper.assertValueEqual(scenario.countInput(Items.LAPIS_LAZULI), 1, "Fallback cannot replay its payment");
                    helper.assertValueEqual(scenario.countOutput(Items.EMERALD), 1, "Only the fallback output is produced");
                });
            });
        });
    }

    @GameTest(templateNamespace = "mmcece", template = "empty16", timeoutTicks = 600)
    public static void stale_preselected_candidate_retries_locally_then_resumes_next_recipe(GameTestHelper helper) {
        fixture(helper, scenario -> {
            scenario.input.resources().inventory().setStackInSlot(1, new ItemStack(Items.LAPIS_LAZULI, 3));
            var search = scenario.begin(MAIN, FALLBACK);
            boolean preselected = false;
            for (int visit = 0; visit < 512; visit++) {
                var result = scenario.unpaused(() -> search.advance(SEARCH_WORK));
                if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && activeCandidateRecipeId(search) != null) {
                    preselected = true;
                    break;
                }
                helper.assertTrue(
                        result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED,
                        "The search must still be preparing the higher-priority candidate");
            }
            helper.assertTrue(preselected, "The test must mutate resources during candidate preparation");

            // Emptying the selected recipe's input invalidates its in-flight resource
            // witness after the planner has already selected it. The search must
            // rebuild only this candidate, reject its current shortage, then continue
            // at the lower-priority recipe using the same outer search cursor.
            scenario.input.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
            var fresh = scenario.selected(search);
            helper.assertTrue(
                    fresh.recipe().id().equals(FALLBACK.toString()),
                    "A stale preselected recipe must resume at the next feasible catalog entry");
            scenario.start(fresh);
            search.close();
            helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 0, "The stale recipe cannot debit its old input");
            helper.assertValueEqual(scenario.countInput(Items.LAPIS_LAZULI), 1, "The fallback pays its full input once");
            scenario.finish(() -> {
                helper.assertValueEqual(scenario.countInput(Items.LAPIS_LAZULI), 1, "Completion cannot repay the fallback");
                helper.assertValueEqual(scenario.countOutput(Items.EMERALD), 1, "Only the fallback recipe produces output");
            });
        });
    }

    @GameTest(templateNamespace = "mmcece", template = "empty16", timeoutTicks = 600)
    public static void fluid_amounts_and_ingredient_array_work_continue_until_one_fresh_payment(GameTestHelper helper) {
        fixture(helper, scenario -> {
            scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 3));
            setFluid(scenario.fluidInput.resources(), new FluidStack(Fluids.WATER, 500));
            setFluid(scenario.fluidOutput.resources(), new FluidStack(Fluids.LAVA, 100));
            var search = scenario.begin(FLUID_ARRAY);
            scenario.continueToPlan(search, visit -> {
                scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 3 + (visit & 1)));
                setFluid(scenario.fluidInput.resources(), new FluidStack(Fluids.WATER, (visit & 1) == 0 ? 400 : 600));
                setFluid(scenario.fluidOutput.resources(), new FluidStack(Fluids.LAVA, (visit & 1) == 0 ? 50 : 200));
            }, plan -> {
                helper.assertTrue(plan.recipe().id().equals(FLUID_ARRAY.toString()), "The material-group recipe must match");
                scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 3));
                setFluid(scenario.fluidInput.resources(), new FluidStack(Fluids.WATER, 249));
                setFluid(scenario.fluidOutput.resources(), new FluidStack(Fluids.LAVA, 200));
                helper.assertTrue(
                        scenario.unpaused(() -> plan.start(65_536)) == AtomicRecipeStarter.Result.STALE,
                        "A fresh fluid shortage must reject the combined item/fluid payment");
                scenario.assertUnpaid();
                helper.assertValueEqual(
                        scenario.countInput(Items.DIAMOND),
                        3,
                        "Fluid shortage cannot partly debit the array item");
                helper.assertValueEqual(
                        scenario.fluidInput.resources().fluidTank().getFluidAmount(),
                        249,
                        "Short fluid stock stays intact");
                helper.assertValueEqual(
                        scenario.fluidOutput.resources().fluidTank().getFluidAmount(),
                        200,
                        "Rejected output stays intact");
                setFluid(scenario.fluidInput.resources(), new FluidStack(Fluids.WATER, 700));
                helper.assertTrue(
                        scenario.unpaused(() -> search.retrySelectedResources(plan)),
                        "Refilled fluid stock must allow candidate-local resource retry");
                scenario.continueToPlan(search, visit -> {}, fresh -> {
                    scenario.start(fresh);
                    search.close();
                    helper
                            .assertValueEqual(scenario.countInput(Items.DIAMOND), 1, "The selected ingredient alternative pays once");
                    helper.assertValueEqual(
                            scenario.fluidInput.resources().fluidTank().getFluidAmount(),
                            450,
                            "Fresh water pays exactly 250 mB");
                    helper.assertValueEqual(
                            scenario.fluidOutput.resources().fluidTank().getFluidAmount(),
                            200,
                            "Startup does not replay output");
                    scenario.finish(() -> {
                        helper.assertValueEqual(scenario.countInput(Items.DIAMOND), 1, "Array input remains paid exactly once");
                        helper.assertValueEqual(
                                scenario.fluidInput.resources().fluidTank().getFluidAmount(),
                                450,
                                "Water is not charged twice");
                        helper.assertValueEqual(
                                scenario.fluidOutput.resources().fluidTank().getFluidAmount(),
                                300,
                                "One 100 mB output completes");
                        helper.assertValueEqual(
                                scenario.countOutput(Items.AMETHYST_SHARD),
                                1,
                                "The combined native run produces once");
                    });
                });
            });
        });
    }

    @GameTest(templateNamespace = "mmcece", template = "empty16", timeoutTicks = 100)
    public static void refilled_snapshot_continues_from_item_index_candidates(GameTestHelper helper) {
        fixture(helper, scenario -> {
            scenario.input.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
            var continuation = new RecipeSearch.IndexContinuation[1];
            try (var search = scenario.begin(MAIN)) {
                scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.QUARTZ, 3));
                var result = scenario.unpaused(() -> terminal(helper, search));
                helper.assertTrue(result.status() == RecipePlanner.Status.NO_MATCH, "The captured empty pass must terminate");
                helper.assertTrue(
                        search.resourcesChangedAtCompletion(),
                        "A changed completed pass must not be retained as a current resource-negative conclusion");
                continuation[0] = search.indexContinuation();
                helper.assertTrue(continuation[0] != null, "The item-index candidate set must be resumable after a refill");
                scenario.assertUnpaid();
                helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 3, "A completed search never pays the refill");
            }
            try (var fresh = scenario.beginContinuation(continuation[0], MAIN)) {
                scenario.start(scenario.selected(fresh));
            }
            helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 1, "The next pass pays the current refill once");
            scenario.finish(() -> {
                helper.assertValueEqual(scenario.countInput(Items.QUARTZ), 1, "The fresh refill is never repaid");
                helper.assertValueEqual(scenario.countOutput(Items.REDSTONE), 1, "The fresh pass produces exactly once");
            });
        });
    }

    private static RecipeSearch.Result terminal(GameTestHelper helper, RecipeSearch search) {
        for (int visit = 0; visit < 256; visit++) {
            var result = search.advance(256);
            if (result.status() != RecipePlanner.Status.BUDGET_EXHAUSTED) {
                return result;
            }
        }
        throw new IllegalStateException("The finite test catalog did not finish its captured search pass");
    }

    private static String activeCandidateRecipeId(RecipeSearch search) {
        try {
            var field = RecipeSearch.class.getDeclaredField("activeCandidateRecipeId");
            field.setAccessible(true);
            return (String) field.get(search);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Could not inspect candidate-local search fixture state", failure);
        }
    }

    private static void fixture(GameTestHelper helper, Consumer<Scenario> verification) {
        var initial = RecipeResourceRegressionGameTests.build(helper, false);
        var scenario = new Scenario(helper, initial);
        for (int slot = 0; slot < scenario.input.resources().inventory().getSlots(); slot++) {
            scenario.input.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
        }
        scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.QUARTZ, 3));
        helper.assertTrue(
                scenario.input.resources().inventory().getSlots() >= 3,
                "The normal input fixture needs its native six slots");
        scenario.pause();
        helper.runAfterDelay(2, () -> {
            for (int attempt = 0; attempt < 200 && !scenario.owner.canCommitStructure(); attempt++) {
                StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            }
            helper.assertTrue(scenario.owner.canCommitStructure(), "The real controller structure must settle first");
            scenario.owner.refreshUpgradeSources();
            verification.accept(scenario);
        });
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, RecipeExecutionTicket ticket, HatchKind kind) {
        var snapshot = ticket.hatches().stream().filter(value -> value.kind() == kind).findFirst().orElseThrow();
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(snapshot.position());
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final MachineControllerBlockEntity owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity fluidInput;
        private final MachineHatchBlockEntity fluidOutput;

        private Scenario(GameTestHelper helper, RecipeExecutionTicket ticket) {
            this.helper = helper;
            owner = (MachineControllerBlockEntity) ticket.owner();
            input = hatch(helper, ticket, HatchKind.ITEM_INPUT);
            output = hatch(helper, ticket, HatchKind.ITEM_OUTPUT);
            fluidInput = hatch(helper, ticket, HatchKind.FLUID_INPUT);
            fluidOutput = hatch(helper, ticket, HatchKind.FLUID_OUTPUT);
        }

        private RecipeSearch begin(ResourceLocation... recipes) {
            return unpaused(
                    () -> RecipeSearch.begin(
                            owner,
                            MachineRecipeService.catalogFor(owner).orElseThrow(),
                            Set.copyOf(List.of(recipes).stream().map(ResourceLocation::toString).toList())).orElseThrow());
        }

        private RecipeSearch beginContinuation(RecipeSearch.IndexContinuation continuation, ResourceLocation... recipes) {
            return unpaused(
                    () -> RecipeSearch.begin(
                            owner,
                            MachineRecipeService.catalogFor(owner).orElseThrow(),
                            Set.copyOf(List.of(recipes).stream().map(ResourceLocation::toString).toList()),
                            continuation).orElseThrow());
        }

        private RecipeStartPlan selected(RecipeSearch search) {
            var result = unpaused(() -> terminal(helper, search));
            helper.assertTrue(result.status() == RecipePlanner.Status.SELECTED, "The published test recipe must be selected");
            return result.plan().orElseThrow();
        }

        private void continueToPlan(RecipeSearch search, IntConsumer mutate, Consumer<RecipeStartPlan> completion) {
            long capturedTick = helper.getLevel().getGameTime();
            int[] visits = { 0 };
            Runnable[] next = new Runnable[1];
            next[0] = () -> {
                try {
                    mutate.accept(visits[0]++);
                    var result = unpaused(() -> search.advance(SEARCH_WORK));
                    helper.assertTrue(result.workUsed() <= SEARCH_WORK, "A visit must use the shared bounded search allowance");
                    helper.assertTrue(owner.runningRecipe().isEmpty(), "Unpaid continuation cannot install a native run");
                    if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                        helper.assertTrue(visits[0] < 500, "Resource changes starved the retained finite search session");
                        helper.runAfterDelay(1, () -> next[0].run());
                        return;
                    }
                    helper
                            .assertTrue(result.status() == RecipePlanner.Status.SELECTED, "The eligible captured recipe must finish");
                    helper.assertTrue(helper.getLevel().getGameTime() > capturedTick, "The same search must span server ticks");
                    completion.accept(result.plan().orElseThrow());
                } catch (RuntimeException | Error failure) {
                    search.close();
                    throw failure;
                }
            };
            helper.runAfterDelay(1, () -> next[0].run());
        }

        private void start(RecipeStartPlan plan) {
            helper.assertTrue(unpaused(() -> plan.start(65_536)).committed(), "A complete fresh proof must commit one run");
            helper.assertTrue(
                    owner.runningRecipe().filter(run -> run.parallelInstances() == 1 && run.progress() == 0).isPresent(),
                    "Payment must publish exactly one zero-progress paid run");
        }

        private void assertUnpaid() {
            helper.assertTrue(owner.runningRecipe().isEmpty(), "Rejected resource payment installs no run");
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(
                        output.resources().inventory().getStackInSlot(slot).isEmpty(),
                        "Rejected resource payment emits no output");
            }
        }

        private int countInput(Item item) {
            return count(input, item);
        }

        private int countOutput(Item item) {
            return count(output, item);
        }

        private int count(MachineHatchBlockEntity bus, Item item) {
            int count = 0;
            for (int slot = 0; slot < bus.resources().inventory().getSlots(); slot++) {
                var stack = bus.resources().inventory().getStackInSlot(slot);
                if (bus == output) {
                    helper.assertTrue(stack.isEmpty() || stack.is(item), "Only the expected native output may be produced");
                }
                if (stack.is(item)) {
                    count += stack.getCount();
                }
            }
            return count;
        }

        private void finish(Runnable verification) {
            helper.getLevel().removeBlock(owner.getBlockPos().below(), false);
            helper.runAfterDelay(40, () -> {
                helper.assertTrue(owner.runningRecipe().isEmpty(), "The paid native run must complete on the real ticker");
                verification.run();
                helper.runAfterDelay(12, () -> {
                    helper.assertTrue(owner.runningRecipe().isEmpty(), "Insufficient remainders must not create a second run");
                    verification.run();
                    pause();
                    helper.succeed();
                });
            });
        }

        private void pause() {
            var origin = owner.getBlockPos();
            helper.getLevel().setBlockAndUpdate(origin.below(2), Blocks.STONE.defaultBlockState());
            helper.getLevel().setBlockAndUpdate(
                    origin.below(),
                    Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.CEILING)
                            .setValue(LeverBlock.FACING, Direction.NORTH).setValue(LeverBlock.POWERED, true));
        }

        private <T> T unpaused(Supplier<T> visit) {
            helper.assertValueEqual(helper.getLevel().getDirectSignalTo(owner.getBlockPos()), 15, "Native ticker is paused");
            helper.getLevel().removeBlock(owner.getBlockPos().below(), false);
            try {
                helper
                        .assertValueEqual(helper.getLevel().getDirectSignalTo(owner.getBlockPos()), 0, "Synchronous visit is live");
                return visit.get();
            } finally {
                pause();
            }
        }
    }
}
