package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Set;
import java.util.function.Consumer;

/**
 * Output preparation retains only changes that leave the exact capacity image
 * unchanged.
 */
@GameTestHolder("mmcece_output_preparation")
@PrefixGameTestTemplate(false)
public final class RecipeOutputPreparationGameTests {

    private static final Set<RequiredHatch> ROLES = Set
            .of(new RequiredHatch(HatchKind.ITEM_INPUT, ""), new RequiredHatch(HatchKind.ITEM_OUTPUT, ""));

    private RecipeOutputPreparationGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void incompatible_output_quantity_retains_preparation_but_never_old_commit_authority(GameTestHelper helper) {
        fixture(helper, scenario -> {
            scenario.output.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
            var original = scenario.capture();
            var projected = scenario.project(original);
            scenario.output.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
            helper.assertTrue(
                    projected.preparationDependenciesCurrent() && projected.preparationInvalidation().isEmpty() && !projected.dependenciesCurrent() && !RecipeCommitGuard.validate(projected) && !RecipeCommitGuard.validate(original),
                    "The same incompatible occupied key may preserve preparation, while both old full commit proofs stay invalid");
            helper.assertTrue(
                    !original.preparationDependenciesCurrent(),
                    "An unscoped external observer must retain its full original inventory proof");
            var fresh = projected.refreshForPreparation().orElseThrow();
            helper.assertTrue(
                    RecipeCommitGuard.validate(fresh) && projected.canBindPreparation(fresh),
                    "The retained preparation must bind a newly captured complete current inventory image");
            helper.assertTrue(
                    !RecipeCommitGuard.validate(projected),
                    "Binding a fresh proof must not revive the old authority");
            scenario.payFresh();
            helper.assertValueEqual(
                    scenario.output.resources().inventory().getStackInSlot(0).getCount(),
                    2,
                    "Startup cannot debit or replace the unrelated incompatible output stack");
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void compatible_output_quantity_and_empty_slot_changes_reject_old_preparation_and_payment(GameTestHelper helper) {
        fixture(helper, scenario -> {
            scenario.fillOutput();
            scenario.output.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 63));
            try (var search = scenario.search()) {
                var plan = selected(helper, search);
                var original = scenario.project(scenario.capture());
                scenario.output.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 64));
                rejected(helper, original, "A compatible stack count removes the last output space");
                helper.assertTrue(
                        plan.start(1_000_000) == AtomicRecipeStarter.Result.STALE,
                        "An output-full change must reject the old plan before installing a paid run");
                scenario.unpaid();
            }
            scenario.output.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
            var empty = scenario.project(scenario.capture());
            scenario.output.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
            rejected(helper, empty, "An empty slot becoming occupied changes output capacity");
            var occupied = scenario.project(scenario.capture());
            scenario.output.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
            rejected(helper, occupied, "Clearing an incompatible occupied slot adds output capacity");
            scenario.unpaid();
            scenario.payFresh();
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void clearing_output_after_search_capture_cannot_publish_stale_no_match(GameTestHelper helper) {
        fixture(helper, scenario -> {
            scenario.fillOutput();
            try (var search = scenario.search()) {
                helper.assertTrue(
                        search.advance(1).status() == RecipePlanner.Status.BUDGET_EXHAUSTED,
                        "The search must actually retain an unfinished blocked-output image");
                scenario.output.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
                var result = search.advance(1);
                for (int visit = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 16_384; visit++) {
                    result = search.advance(1);
                }
                helper.assertTrue(
                        result.status() == RecipePlanner.Status.NO_MATCH && result.plan().isEmpty(),
                        "The captured blocked-output pass must finish within finite work without granting a payment plan");
                helper.assertTrue(
                        search.resourcesChangedAtCompletion() && search.missingInputs() == null,
                        "Opened capacity prevents retention of the captured negative resource conclusion");
            }
            scenario.unpaid();
            scenario.payFresh();
            helper.succeed();
        });
    }

    private static void fixture(GameTestHelper helper, Consumer<Scenario> verification) {
        var initial = RecipeResourceRegressionGameTests.build(helper, false);
        var owner = (MachineControllerBlockEntity) initial.owner();
        var input = hatch(helper, initial, HatchKind.ITEM_INPUT);
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 2));
        helper.runAfterDelay(2, () -> {
            for (int attempt = 0; attempt < 200 && !owner.canCommitProduction(); attempt++) {
                StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            }
            helper
                    .assertTrue(owner.canCommitProduction(), "The real ordinary controller must settle before capturing proofs");
            owner.refreshUpgradeSources();
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
            var current = RecipeExecutionTicket.capture(owner).orElseThrow();
            verification.accept(new Scenario(helper, owner, input, hatch(helper, current, HatchKind.ITEM_OUTPUT)));
        });
    }

    private static void rejected(GameTestHelper helper, RecipeExecutionTicket ticket, String reason) {
        helper.assertTrue(
                !ticket.preparationDependenciesCurrent() && ticket.preparationInvalidation().isPresent() && ticket.refreshForPreparation().isEmpty() && !RecipeCommitGuard.validate(ticket),
                reason + " must invalidate preparation and full commit authority");
    }

    private static RecipeStartPlan selected(GameTestHelper helper, RecipeSearch search) {
        for (int visit = 0; visit < 16; visit++) {
            var result = search.advance(65_536);
            helper.assertTrue(
                    result.status() != RecipePlanner.Status.NO_MATCH,
                    "The fresh native dirt-to-iron recipe must match");
            if (result.plan().isPresent()) {
                return result.plan().orElseThrow();
            }
        }
        throw new IllegalStateException("The small native recipe did not finish its bounded search");
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, RecipeExecutionTicket ticket, HatchKind kind) {
        var snapshot = ticket.hatches().stream().filter(value -> value.kind() == kind).findFirst().orElseThrow();
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(snapshot.position());
    }

    private record Scenario(
                            GameTestHelper helper,
                            MachineControllerBlockEntity owner,
                            MachineHatchBlockEntity input,
                            MachineHatchBlockEntity output) {

        private RecipeExecutionTicket capture() {
            return RecipeExecutionTicket.capture(owner).orElseThrow();
        }

        private RecipeExecutionTicket project(RecipeExecutionTicket ticket) {
            return ticket.forRecipeHatches(
                    ROLES,
                    Set.of(ItemResourceKey.of(new ItemStack(Items.IRON_INGOT), helper.getLevel().registryAccess())));
        }

        private RecipeSearch search() {
            return RecipeSearch.begin(owner, MachineRecipeService.catalogFor(owner).orElseThrow()).orElseThrow();
        }

        private void fillOutput() {
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
            }
        }

        private void unpaid() {
            helper.assertTrue(
                    owner.runningRecipe().isEmpty() && input.resources().inventory().getStackInSlot(0).is(Items.DIRT) && input.resources().inventory().getStackInSlot(0).getCount() == 2,
                    "Rejected old output proofs must preserve the actual input bus and leave no paid run");
        }

        private void payFresh() {
            try (var search = search()) {
                var plan = selected(helper, search);
                helper.assertTrue(
                        plan.start(1_000_000).committed(),
                        "A fresh complete output proof must admit and pay the actual native recipe");
            }
            helper.assertTrue(
                    input.resources().inventory().getStackInSlot(0).isEmpty() && owner.runningRecipe().filter(run -> run.parallelInstances() == 1 && run.progress() == 0).isPresent(),
                    "The fresh starter must debit exactly two dirt and install exactly one new paid run");
        }
    }
}
