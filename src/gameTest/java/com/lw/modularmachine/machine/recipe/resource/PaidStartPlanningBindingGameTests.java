package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeCommitGuard;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Set;

/**
 * Dispatcher and real-ticket binding checks; no physical payment is exercised.
 */
@GameTestHolder("mmcece_search_liveness")
@PrefixGameTestTemplate(false)
public final class PaidStartPlanningBindingGameTests {

    private static final Set<RequiredHatch> ROLES = Set.of(
            new RequiredHatch(HatchKind.ITEM_INPUT, ""),
            new RequiredHatch(HatchKind.ITEM_OUTPUT, ""),
            new RequiredHatch(HatchKind.ENERGY_INPUT, ""));

    private PaidStartPlanningBindingGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void paid_dispatcher_retains_cursor_and_lazily_uses_current_ticket(GameTestHelper helper) {
        checkDispatcher(helper, false, () -> checkDispatcher(helper, true, helper::succeed));
    }

    private static void checkDispatcher(GameTestHelper helper, boolean factory, Runnable next) {
        var initial = RecipeResourceRegressionGameTests.build(helper, factory);
        hatch(helper, initial, HatchKind.ITEM_INPUT).resources().inventory()
                .setStackInSlot(0, new ItemStack(Items.DIAMOND, 2));
        helper.runAfterDelay(2, () -> {
            var original = confirm(helper, initial.owner()).forRecipeHatches(ROLES);
            var first = new RecordingStart<String>(2, List.of("first"));
            var second = new RecordingStart<Integer>(1, List.of(7));
            var planning = new RecipeResourceExecutionRegistry.PaidStartPlanning(
                    original,
                    List.of(
                            new RecipeResourceExecutionRegistry.PlannedInput<>(first, List.of("first")),
                            new RecipeResourceExecutionRegistry.PlannedInput<>(second, List.of(7))));
            assertProgress(helper, planning.advance(original, 0), RecipeResourcePlanning.Status.PENDING, 0);
            helper.assertTrue(first.created == 0 && second.created == 0, "Zero budget constructed a strategy");
            assertProgress(helper, planning.advance(original, 1), RecipeResourcePlanning.Status.PENDING, 1);
            helper.assertTrue(first.created == 1 && first.work == 1 && second.created == 0, "First cursor was not lazy");
            boolean incompleteRejected = false;
            try {
                planning.prepared(original);
            } catch (IllegalStateException expected) {
                incompleteRejected = true;
            }
            helper.assertTrue(incompleteRejected && first.materialized == 0, "Incomplete plan materialized a participant");
            var energy = hatch(helper, original, HatchKind.ENERGY_INPUT);
            helper.assertTrue(energy.resources().energy().receiveEnergy(64, false) == 64, "First FE change failed");
            helper.assertTrue(!RecipeCommitGuard.validate(original), "Old commit survived FE change");
            helper.runAfterDelay(1, () -> {
                var fresh = original.refreshForPreparation().orElseThrow();
                assertProgress(helper, planning.advance(fresh, 1), RecipeResourcePlanning.Status.PENDING, 1);
                helper.assertTrue(
                        first.created == 1 && first.work == 2 && second.created == 0,
                        "Continuation restarted a cursor");
                helper.assertTrue(energy.resources().energy().receiveEnergy(32, false) == 32, "Second FE change failed");
                helper.runAfterDelay(1, () -> {
                    var current = original.refreshForPreparation().orElseThrow();
                    assertProgress(helper, planning.advance(current, 1), RecipeResourcePlanning.Status.READY, 1);
                    helper.assertTrue(
                            first.created == 1 && first.work == 2 && second.created == 1 && second.work == 1 && second.createdTicket != null && current.canBindPreparation(second.createdTicket),
                            "Later strategy did not use the fresh ticket while retaining earlier work");
                    helper.assertTrue(first.materialized == 0 && second.materialized == 0, "Advance materialized participants");
                    var participants = planning.prepared(current);
                    helper.assertTrue(
                            participants.size() == 2 && first.materialized == 1 && second.materialized == 1 && first.boundTicket == current && second.boundTicket == current && first.acquired == 0 && second.acquired == 0,
                            "READY did not bind both witnesses without acquisition");
                    helper.assertTrue(
                            hatch(helper, current, HatchKind.ITEM_INPUT).resources().inventory().getStackInSlot(0).getCount() == 2 && hatch(helper, current, HatchKind.ITEM_OUTPUT).resources().inventory().getStackInSlot(0).isEmpty(),
                            "Dispatcher changed real inventories");
                    next.run();
                });
            });
        });
    }

    private static void assertProgress(GameTestHelper helper, RecipeResourcePlanning.Progress progress, RecipeResourcePlanning.Status expected, int used) {
        helper
                .assertTrue(progress.status() == expected && progress.workUsed() == used, "Unexpected planning budget/status");
    }

    private static RecipeExecutionTicket confirm(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int attempt = 0; attempt < 200; attempt++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            var captured = RecipeExecutionTicket.capture(owner);
            if (captured.isPresent()) {
                return captured.orElseThrow();
            }
        }
        throw new IllegalStateException("Paid dispatcher fixture did not become ready");
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, RecipeExecutionTicket ticket, HatchKind kind) {
        var snapshot = ticket.hatches().stream().filter(value -> value.kind() == kind).findFirst().orElseThrow();
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(snapshot.position());
    }

    private static final class RecordingStart<D> implements RecipeResourceExecution.PlannedStart<D> {

        private final int requiredWork;
        private final List<D> expected;
        private int created;
        private int work;
        private int materialized;
        private int acquired;
        private RecipeExecutionTicket createdTicket;
        private RecipeExecutionTicket boundTicket;

        private RecordingStart(int requiredWork, List<D> expected) {
            this.requiredWork = requiredWork;
            this.expected = expected;
        }

        @Override
        public RecipeResourceExecution.Preparation prepare(RecipeExecutionTicket ticket, List<D> frozenData) {
            if (!frozenData.equals(expected)) {
                throw new IllegalStateException("Dispatcher changed frozen claims");
            }
            created++;
            createdTicket = ticket;
            return new RecipeResourceExecution.Preparation() {

                @Override
                public RecipeResourcePlanning.Status status() {
                    return work == requiredWork ? RecipeResourcePlanning.Status.READY : RecipeResourcePlanning.Status.PENDING;
                }

                @Override
                public RecipeResourcePlanning.Progress advance(int budget) {
                    int used = Math.min(budget, requiredWork - work);
                    work += used;
                    return new RecipeResourcePlanning.Progress(status(), used);
                }

                @Override
                public PreparedRecipeResource prepared(RecipeExecutionTicket fresh) {
                    if (status() != RecipeResourcePlanning.Status.READY) {
                        throw new IllegalStateException("Incomplete recording witness");
                    }
                    materialized++;
                    boundTicket = fresh;
                    return new PreparedRecipeResource() {

                        @Override
                        public void acquire() {
                            acquired++;
                        }

                        @Override
                        public void resolve(boolean commit) {}
                    };
                }
            };
        }
    }
}
