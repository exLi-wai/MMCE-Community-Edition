package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.gametest.RecipeResourceTicketGameTests;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeSearchLivenessGameTests;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.lw.modularmachine.machine.component.HatchMenuFixtures.menuSlots;

/**
 * Quantity-only preparation retention never grants an old ticket permission to
 * pay.
 */
@GameTestHolder("mmcece_input_preparation")
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = "mmcece")
public final class RecipeInputPreparationGameTests {

    private static final Set<RequiredHatch> ROLES = Set
            .of(new RequiredHatch(HatchKind.ITEM_INPUT, ""), new RequiredHatch(HatchKind.ITEM_OUTPUT, ""));
    private static final ResourceLocation ZERO_CHANCE = ResourceLocation.parse("mmcece_test:input_zero_chance");
    private static final ResourceLocation CATALYST = ResourceLocation.parse("mmcece_test:input_selected_catalyst");
    private static final ResourceLocation CHECKED = ResourceLocation.parse("mmcece_test:input_fresh_checker");
    private static final ResourceLocation CHECKER = ResourceLocation.parse("mmcece_test:input_fresh_stack_count");

    private RecipeInputPreparationGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (!List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(","))
                .contains("mmcece_input_preparation")) {
            return;
        }
        event.add(ZERO_CHANCE, RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"parallelized":false,
                 "inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":2,"chance":0}],
                 "outputs":[{"stack":{"id":"minecraft:redstone"},"amount":1}]}
                """).getAsJsonObject(), event.registries()));
        event.add(CATALYST, RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"parallelized":false,
                 "inputs":[{"stack":{"id":"minecraft:coal"},"amount":1}],
                 "ingredient_arrays":[{"optional":true,"chance":0,
                   "alternatives":[{"resource":"item","item":{"id":"minecraft:diamond"},"amount":2}]}],
                 "outputs":[{"stack":{"id":"minecraft:redstone"},"amount":1}]}
                """).getAsJsonObject(), event.registries()));
        event.add(CHECKED, RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"parallelized":false,
                 "inputs":[{"stack":{"id":"minecraft:quartz"},"amount":2}],
                 "item_callbacks":[{"io":"input","row":0,"checker":"mmcece_test:input_fresh_stack_count"}],
                 "outputs":[{"stack":{"id":"minecraft:redstone"},"amount":1}]}
                """).getAsJsonObject(), event.registries()));
    }

    @GameTest(template = "empty16", batch = "input_count_contract", timeoutTicks = 100)
    public static void positive_input_count_changes_retain_scoped_work_but_require_a_fresh_commit_ticket(GameTestHelper helper) {
        fixture(helper, scenario -> scenario.unpaused(() -> {
            var original = scenario.capture();
            var projected = scenario.project(original);
            for (int amount : new int[] { 3, 1, 4 }) {
                scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, amount));
                helper.assertTrue(
                        projected.preparationDependenciesCurrent() && projected.preparationInvalidation().isEmpty(),
                        "Positive same-key input quantity changes may retain only scoped preparation");
                helper.assertTrue(
                        !projected.dependenciesCurrent() && !RecipeCommitGuard.validate(projected) && !original.preparationDependenciesCurrent() && !RecipeCommitGuard.validate(original),
                        "The old scoped and unscoped full inventory tickets must never regain payment authority");
                var fresh = projected.refreshForPreparation().orElseThrow();
                helper.assertTrue(
                        RecipeCommitGuard.validate(fresh) && projected.canBindPreparation(fresh),
                        "Retained work must bind an actually captured, complete current inventory image");
            }

            var beforeEmpty = scenario.project(scenario.capture());
            scenario.input.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
            rejected(helper, beforeEmpty, "Removing the occupied input changes its key domain");
            scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
            var beforeComponents = scenario.project(scenario.capture());
            long revision = scenario.input.resources().resourceRevision();
            menuSlots(scenario.input.resources()).getStackInSlot(0)
                    .set(DataComponents.CUSTOM_NAME, Component.literal("different input"));
            helper.assertValueEqual(
                    scenario.input.resources().resourceRevision(),
                    revision,
                    "The component edit bypasses notifications");
            rejected(helper, beforeComponents, "The same item with different exact components is a different input");
            helper.assertTrue(scenario.owner.runningRecipe().isEmpty(), "Projection checks cannot create a paid run");
            helper.succeed();
            return null;
        }));
    }

    @GameTest(template = "empty16", batch = "input_count_jitter", timeoutTicks = 1000)
    public static void repeated_positive_input_count_changes_keep_one_cross_tick_search_and_pay_each_round_once(GameTestHelper helper) {
        fixture(helper, scenario -> scenario.jitterRound(2, 1, () -> scenario.jitterRound(3, 2, helper::succeed)));
    }

    @GameTest(template = "empty16", batch = "input_count_shortage", timeoutTicks = 300)
    public static void decreased_input_cannot_pay_an_old_plan_or_publish_a_stale_shortage_after_refill(GameTestHelper helper) {
        fixture(helper, scenario -> {
            scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 3));
            try (var search = scenario.unpaused(scenario::beginSearch)) {
                var plan = scenario.unpaused(() -> selected(helper, search));
                scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
                var result = scenario.unpaused(() -> plan.start(65_536));
                helper.assertTrue(!result.committed(), "A plan captured before a shortage must not consume any input");
                scenario.assertUnpaid(1);
            }

            try (var shortage = scenario.unpaused(scenario::beginSearch)) {
                helper.assertTrue(
                        scenario.unpaused(() -> shortage.advance(1)).status() == RecipePlanner.Status.BUDGET_EXHAUSTED,
                        "The shortage search must retain a real unfinished input snapshot");
                scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 3));
                var result = scenario.unpaused(() -> shortage.advance(1));
                for (int visit = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 16_384; visit++) {
                    result = scenario.unpaused(() -> shortage.advance(1));
                }
                helper.assertTrue(
                        result.status() == RecipePlanner.Status.NO_MATCH && result.plan().isEmpty(),
                        "The captured shortage pass must finish within finite work without granting a payment plan");
                helper.assertTrue(
                        shortage.resourcesChangedAtCompletion() && shortage.missingInputs() == null,
                        "Refilling input prevents retention of the obsolete shortage conclusion");
                scenario.assertUnpaid(3);
            }

            try (var fresh = scenario.unpaused(scenario::beginSearch)) {
                scenario.unpaused(() -> {
                    var plan = selected(helper, fresh);
                    helper.assertTrue(plan.start(65_536).committed(), "A fresh post-refill plan must pay exactly once");
                    return null;
                });
            }
            scenario.assertPaid();
            scenario.finish(1, helper::succeed);
        });
    }

    @GameTest(template = "empty16", batch = "input_count_growth_debit", timeoutTicks = 100)
    public static void a_fresh_payment_after_growth_debits_fifteen_to_thirteen(GameTestHelper helper) {
        changedCountPaysCurrentStock(helper, 15, 13);
    }

    @GameTest(template = "empty16", batch = "input_count_decrease_debit", timeoutTicks = 100)
    public static void a_fresh_payment_after_decrease_debits_six_to_four(GameTestHelper helper) {
        changedCountPaysCurrentStock(helper, 6, 4);
    }

    @GameTest(template = "empty16", batch = "input_count_zero_debits", timeoutTicks = 100)
    public static void zero_chance_and_selected_catalyst_still_require_their_full_current_quantity(GameTestHelper helper) {
        fixture(helper, scenario -> {
            scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 2));
            try (var search = scenario.unpaused(() -> scenario.beginSearch(ZERO_CHANCE))) {
                var plan = scenario.unpaused(() -> selected(helper, search));
                helper.assertTrue(plan.deductions().isEmpty(), "The zero-chance row has no sampled physical debit");
                scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
                helper.assertTrue(
                        !scenario.unpaused(() -> plan.start(65_536)).committed(),
                        "A zero debit cannot bypass the current full two-item presence requirement");
                helper
                        .assertTrue(scenario.owner.runningRecipe().isEmpty(), "A missing zero-chance requirement installs no run");
                helper.assertValueEqual(
                        scenario.input.resources().inventory().getStackInSlot(0).getCount(),
                        1,
                        "Rejecting a stale zero-chance proof does not change live stock");
            }

            scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.COAL));
            scenario.input.resources().inventory().setStackInSlot(1, new ItemStack(Items.DIAMOND, 2));
            try (var search = scenario.unpaused(() -> scenario.beginSearch(CATALYST))) {
                var plan = scenario.unpaused(() -> selected(helper, search));
                helper.assertTrue(
                        plan.recipe().inputs().stream().anyMatch(row -> row.count() == 2 && row.chance() == 0),
                        "The available optional catalyst must actually be selected and frozen into this plan");
                scenario.input.resources().inventory().setStackInSlot(1, new ItemStack(Items.DIAMOND));
                helper.assertTrue(
                        !scenario.unpaused(() -> plan.start(65_536)).committed(),
                        "An already selected catalyst cannot be silently dropped when its current quantity falls short");
                helper.assertTrue(scenario.owner.runningRecipe().isEmpty(), "The stale selected catalyst installs no run");
                helper.assertValueEqual(
                        scenario.input.resources().inventory().getStackInSlot(0).getCount(),
                        1,
                        "The missing catalyst must not partially consume the ordinary coal row");
                helper.assertValueEqual(
                        scenario.input.resources().inventory().getStackInSlot(1).getCount(),
                        1,
                        "The rejected catalyst keeps its actual remaining diamond");
            }
            helper.assertTrue(
                    scenario.output.resources().inventory().getStackInSlot(0).isEmpty(),
                    "Neither rejected plan produces output");
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", batch = "input_count_checker", timeoutTicks = 100)
    public static void a_fresh_checker_rejects_the_live_stack_count_instead_of_the_old_snapshot(GameTestHelper helper) {
        fixture(helper, scenario -> {
            var seen = new ArrayList<Integer>();
            RecipeItemCallbacks.registerChecker(CHECKER, (context, stack) -> {
                seen.add(stack.getCount());
                return stack.getCount() >= 3;
            });
            try {
                scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.QUARTZ, 10));
                try (var search = scenario.unpaused(() -> scenario.beginSearch(CHECKED))) {
                    var plan = scenario.unpaused(() -> selected(helper, search));
                    scenario.unpaused(() -> {
                        var ticket = scenario.capture();
                        var definition = MachineRecipeService.definition(helper.getLevel().getServer(), CHECKED).orElseThrow();
                        helper.assertTrue(
                                definition.scriptOptions().itemCallbacks().stream()
                                        .anyMatch(binding -> binding.checker().filter(CHECKER::equals).isPresent()),
                                "The actual published recipe must retain its input checker declaration");
                        var slices = RecipeIngredientArrayResolution.checkerSlices(definition, ticket, 1, plan.inputAllocation())
                                .orElseThrow();
                        helper.assertValueEqual(
                                RecipeItemCallbackService.checkInputs(
                                        definition.scriptOptions(),
                                        RecipeItemPreparation.context(ticket, CHECKED, Optional.empty(), 1),
                                        slices,
                                        helper.getLevel().registryAccess(),
                                        RecipeItemCallbackService.epoch()),
                                RecipeItemCallbackService.InputCheck.ALLOWED,
                                "The ten-quartz captured baseline must pass the real declared checker");
                        return null;
                    });
                    helper.assertTrue(seen.contains(10), "The initial checker must inspect the actual captured ten-quartz stack");
                    seen.clear();
                    scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.QUARTZ, 2));
                    helper.assertTrue(
                            !scenario.unpaused(() -> plan.start(65_536)).committed(),
                            "Enough full demand cannot bypass a checker that rejects the fresh two-quartz stack");
                    helper.assertTrue(
                            seen.contains(2) && !seen.contains(10),
                            "Post-change checker callbacks must receive fresh physical stack counts: " + seen);
                    helper.assertTrue(scenario.owner.runningRecipe().isEmpty(), "A rejected fresh checker installs no run");
                    helper.assertValueEqual(
                            scenario.input.resources().inventory().getStackInSlot(0).getCount(),
                            2,
                            "The fresh checker rejection preserves both actual quartz");
                }
            } finally {
                RecipeItemCallbacks.removeChecker(CHECKER);
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", batch = "input_count_key_regression", timeoutTicks = 100)
    public static void changing_the_input_key_still_rejects_the_old_search_proof(GameTestHelper helper) {
        RecipeSearchLivenessGameTests.changed_input_is_a_lost_proof_not_a_complete_no_match(helper);
    }

    @GameTest(template = "empty16", batch = "input_count_full_ticket_regression", timeoutTicks = 100)
    public static void unnotified_full_ticket_count_and_component_changes_still_reject_old_payment(GameTestHelper helper) {
        RecipeResourceTicketGameTests.silent_item_edits_invalidate_tickets_and_fluid_queries_are_detached(helper);
    }

    @GameTest(template = "empty16", batch = "input_count_failure_regression", timeoutTicks = 100)
    public static void quantity_changes_still_revoke_a_retained_failure_conclusion(GameTestHelper helper) {
        RecipeAllocationFailureGameTests.changedItemQuantityInvalidatesTheRetainedFailureProof(helper);
    }

    @GameTest(template = "empty16", batch = "input_count_factory_regression", timeoutTicks = 100)
    public static void factory_quantity_changes_preserve_pending_work_and_pay_only_fresh_stock(GameTestHelper helper) {
        FragmentedItemPaymentGameTests.tinyFactorySlicesReuseInputCapacityAndStillRejectStaleStock(helper);
    }

    @GameTest(template = "empty16", batch = "input_count_factory_late_shortage", timeoutTicks = 100)
    public static void factory_frozen_batch_rechecks_a_late_unnotified_shortage_before_payment(GameTestHelper helper) {
        FragmentedItemPaymentGameTests.lateUnnotifiedShortageRejectsFrozenFactoryBatch(helper);
    }

    public static void selectedJointWitnessAdmitsOneWithoutWorkButStillRejectsFreshShortage(GameTestHelper helper) {
        fixture(helper, scenario -> scenario.unpaused(() -> {
            try (var search = scenario.beginSearch()) {
                var plan = selected(helper, search);
                var allocation = plan.inputAllocation();
                helper.assertTrue(
                        allocation != null && allocation.paymentWitness() != null,
                        "A real selected search must supply the complete ordinary/tool witness");
                var definition = MachineRecipeService.definitionForStart(scenario.owner, plan).orElseThrow();
                plan.withPreparedInputs(definition, plan.recipe(), RecipeItemCallbackService.epoch());
                for (int budget : new int[] { 0, 1 }) {
                    var one = plan.prepareInputLimit(1, budget);
                    helper.assertTrue(
                            one.complete() && one.maximum() == 1 && one.workUsed() == 0,
                            "A selected one-run witness should not reopen its captured allocation solver");
                }
                var two = plan.prepareInputLimit(2, 0);
                helper.assertTrue(
                        !two.complete() && two.maximum() == 0 && two.workUsed() == 0,
                        "A single joint witness cannot prove a second run without work");
                scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 1));
                helper.assertTrue(
                        !plan.start(65_536).committed(),
                        "Reused captured admission must not authorize a fresh one-item shortage");
                scenario.assertUnpaid(1);
                helper.succeed();
            }
            return null;
        }));
    }

    public static void ordinaryOnlySlicesCannotAdmitAnAbsentToolForFree(GameTestHelper helper) {
        fixture(helper, scenario -> scenario.unpaused(() -> {
            var registries = helper.getLevel().registryAccess();
            var definition = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_recipe_resources","duration":5,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":2},
                       {"stack":{"id":"minecraft:diamond_pickaxe"},"amount":1}],
                     "item_payments":{"tools":[{"row":1,"durability":1}]},
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                    """).getAsJsonObject(), registries));
            var id = ResourceLocation.parse("mmcece_test:missing_tool_admission");
            var candidate = definition.compile(id, registries);
            var catalog = RecipeCatalog.fromDefinitions(
                    scenario.owner.structureMachineId(),
                    List.of(candidate),
                    Map.of(id.toString(), definition),
                    () -> true,
                    null,
                    List.of());
            var ticket = scenario.capture();
            var ordinary = RecipeItemInputAllocation.begin(candidate, ticket, 1, true);
            try {
                for (int visit = 0; !ordinary.complete() && visit < 64; visit++) {
                    ordinary.advance(32);
                }
                helper.assertTrue(
                        ordinary.complete() && ordinary.allocation().isPresent(),
                        "Ordinary-only fixture must prove its two dirt while omitting the absent tool");
                var allocation = ordinary.allocation().orElseThrow();
                helper.assertTrue(
                        allocation.paymentWitness() == null,
                        "Ordinary-only slices accidentally acquired a joint witness");
                var plan = RecipeStartPlan.prepared(ticket, catalog, candidate, List.of(), List.of(), 1, null)
                        .withInputAllocation(allocation);
                try {
                    var zero = plan.prepareInputLimit(1, 0);
                    helper.assertTrue(
                            !zero.complete() && zero.maximum() == 0 && zero.workUsed() == 0,
                            "Ordinary-only slices cannot authorize free one-run tool admission");
                    var checked = zero;
                    for (int visit = 0; !checked.complete() && visit < 64; visit++) {
                        checked = plan.prepareInputLimit(1, 32);
                    }
                    helper.assertTrue(
                            checked.complete() && checked.maximum() == 0,
                            "The missing tool must reject the ordinary-only plan after real joint proof work");
                } finally {
                    plan.close();
                }
                scenario.assertUnpaid(2);
                helper.succeed();
            } finally {
                ordinary.close();
            }
            return null;
        }));
    }

    private static void changedCountPaysCurrentStock(GameTestHelper helper, int current, int expected) {
        fixture(helper, scenario -> {
            scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 10));
            try (var search = scenario.unpaused(scenario::beginSearch)) {
                var plan = scenario.unpaused(() -> selected(helper, search));
                scenario.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, current));
                helper.assertTrue(
                        scenario.unpaused(() -> plan.start(65_536)).committed(),
                        "The changed sufficient stock must be paid through a complete fresh ticket");
            }
            helper.assertValueEqual(
                    scenario.input.resources().inventory().getStackInSlot(0).getCount(),
                    expected,
                    "The two-item replacement must derive from current stock, never the old ten-item snapshot");
            helper.assertTrue(
                    scenario.owner.runningRecipe().filter(run -> run.parallelInstances() == 1 && run.progress() == 0).isPresent(),
                    "The fresh replacement installs exactly one paid native run");
            helper.succeed();
        });
    }

    private static void fixture(GameTestHelper helper, Consumer<Scenario> verification) {
        var initial = RecipeResourceRegressionGameTests.build(helper, false);
        var owner = (MachineControllerBlockEntity) initial.owner();
        var input = hatch(helper, initial, HatchKind.ITEM_INPUT);
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 2));
        var scenario = new Scenario(helper, owner, input, hatch(helper, initial, HatchKind.ITEM_OUTPUT));
        scenario.pause();
        helper.runAfterDelay(2, () -> {
            for (int attempt = 0; attempt < 200 && !owner.canCommitStructure(); attempt++) {
                StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            }
            helper.assertTrue(owner.canCommitStructure(), "The actual ordinary controller must settle before input proofs");
            owner.refreshUpgradeSources();
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
            verification.accept(scenario);
        });
    }

    private static void rejected(GameTestHelper helper, RecipeExecutionTicket ticket, String reason) {
        helper.assertTrue(
                !ticket.preparationDependenciesCurrent() && ticket.refreshForPreparation().isEmpty() && !RecipeCommitGuard.validate(ticket),
                reason + " must revoke preparation and the old full commit ticket");
    }

    private static RecipeStartPlan selected(GameTestHelper helper, RecipeSearch search) {
        for (int visit = 0; visit < 64; visit++) {
            var result = search.advance(65_536);
            helper.assertTrue(result.status() != RecipePlanner.Status.NO_MATCH, "The published dirt recipe must match");
            if (result.plan().isPresent()) {
                return result.plan().orElseThrow();
            }
        }
        throw new IllegalStateException("The published recipe did not finish bounded preparation");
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

        private Scenario(GameTestHelper helper, MachineControllerBlockEntity owner, MachineHatchBlockEntity input, MachineHatchBlockEntity output) {
            this.helper = helper;
            this.owner = owner;
            this.input = input;
            this.output = output;
        }

        private RecipeExecutionTicket capture() {
            return RecipeExecutionTicket.capture(owner).orElseThrow();
        }

        private RecipeExecutionTicket project(RecipeExecutionTicket ticket) {
            return ticket.forRecipeHatches(
                    ROLES,
                    Set.of(ItemResourceKey.of(new ItemStack(Items.IRON_INGOT), helper.getLevel().registryAccess())));
        }

        private RecipeSearch beginSearch() {
            return RecipeSearch.begin(owner, MachineRecipeService.catalogFor(owner).orElseThrow()).orElseThrow();
        }

        private RecipeSearch beginSearch(ResourceLocation recipe) {
            return RecipeSearch.begin(owner, MachineRecipeService.catalogFor(owner).orElseThrow(), Set.of(recipe.toString()))
                    .orElseThrow();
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
            helper.assertValueEqual(
                    helper.getLevel().getDirectSignalTo(owner.getBlockPos()),
                    15,
                    "The native ticker must be strongly paused between independent search visits");
            helper.getLevel().removeBlock(owner.getBlockPos().below(), false);
            try {
                helper.assertValueEqual(
                        helper.getLevel().getDirectSignalTo(owner.getBlockPos()),
                        0,
                        "This synchronous search or payment visit needs actual production authority");
                return visit.get();
            } finally {
                pause();
            }
        }

        private void jitterRound(int lower, int completedRounds, Runnable complete) {
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, lower));
            var search = unpaused(this::beginSearch);
            var fullTicket = unpaused(this::capture);
            int[] visits = { 0 };
            Runnable[] next = new Runnable[1];
            next[0] = () -> {
                try {
                    // Every visit changes only a positive count. The pending search must
                    // survive both directions instead of restarting behind a live feeder.
                    int amount = lower + ((visits[0] & 1) == 0 ? 1 : 0);
                    input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, amount));
                    var result = unpaused(() -> search.advance(1));
                    visits[0]++;
                    helper.assertTrue(result.workUsed() <= 1, "A search visit exceeded its remaining owner budget");
                    helper.assertTrue(
                            result.status() != RecipePlanner.Status.NO_MATCH,
                            "Enough same-key stock must never become a cached shortage");
                    helper.assertTrue(
                            !unpaused(() -> RecipeCommitGuard.validate(fullTicket)),
                            "Quantity edits must not revive the original full ticket");
                    helper.assertTrue(owner.runningRecipe().isEmpty(), "An unfinished search cannot debit input or create a run");
                    helper.assertValueEqual(
                            input.resources().inventory().getStackInSlot(0).getCount(),
                            amount,
                            "Preparation must not pay any part of the live feeder's stock");
                    if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                        helper.assertTrue(
                                result.workUsed() > 0 && visits[0] < 350,
                                "Repeated positive quantity updates starved the retained one-work search");
                        helper.runAfterDelay(1, () -> next[0].run());
                        return;
                    }
                    helper.assertTrue(visits[0] > 2, "The retained search must actually span distinct server ticks");
                    var plan = result.plan().orElseThrow();
                    // A final count different from the selected snapshot forces the
                    // starter to acquire a complete fresh ticket before the exact debit.
                    input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 3));
                    var started = unpaused(() -> plan.start(65_536));
                    helper.assertTrue(started.committed(), "Retained preparation must admit a fresh complete payment proof");
                    search.close();
                    assertPaid();
                    finish(completedRounds, complete);
                } catch (RuntimeException | Error failure) {
                    search.close();
                    throw failure;
                }
            };
            helper.runAfterDelay(1, () -> next[0].run());
        }

        private void assertUnpaid(int amount) {
            helper.assertTrue(owner.runningRecipe().isEmpty(), "Rejected payment must leave no paid run");
            helper.assertValueEqual(
                    input.resources().inventory().getStackInSlot(0).getCount(),
                    amount,
                    "Rejected or unfinished work must preserve the current live input exactly");
            helper.assertValueEqual(outputCount(), 0, "Rejected payment must not produce any output");
        }

        private void assertPaid() {
            helper.assertValueEqual(
                    input.resources().inventory().getStackInSlot(0).getCount(),
                    1,
                    "One fresh start must consume two of the actual three dirt exactly once");
            helper.assertTrue(
                    owner.runningRecipe().filter(run -> run.parallelInstances() == 1 && run.progress() == 0).isPresent(),
                    "One fresh start must install exactly one zero-progress paid run");
        }

        private int outputCount() {
            int count = 0;
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                var stack = output.resources().inventory().getStackInSlot(slot);
                helper.assertTrue(
                        stack.isEmpty() || stack.is(Items.IRON_INGOT),
                        "The higher-priority published native recipe must win");
                count += stack.getCount();
            }
            return count;
        }

        private void finish(int completedRounds, Runnable complete) {
            var runId = owner.runningRecipe().orElseThrow().runId();
            helper.getLevel().removeBlock(owner.getBlockPos().below(), false);
            helper.runAfterDelay(50, () -> {
                helper.assertTrue(owner.runningRecipe().isEmpty(), "The one paid native run must complete on the real ticker");
                helper.assertValueEqual(outputCount(), completedRounds, "Each paid round must produce exactly one iron");
                helper.assertValueEqual(
                        input.resources().inventory().getStackInSlot(0).getCount(),
                        1,
                        "The saved remainder must not be repaid after the run completes: " + runId);
                helper.runAfterDelay(12, () -> {
                    helper.assertTrue(owner.runningRecipe().isEmpty(), "Insufficient remainder must not replay a paid run");
                    helper.assertValueEqual(
                            outputCount(),
                            completedRounds,
                            "Completed output must not replay after an idle window");
                    pause();
                    complete.run();
                });
            });
        }
    }
}
