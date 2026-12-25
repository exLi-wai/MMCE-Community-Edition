package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Set;

import static com.lw.modularmachine.machine.component.HatchMenuFixtures.menuSlots;

/** Preparation binding keeps the exact owner and resource view fenced. */
@GameTestHolder("mmcece_search_liveness")
@PrefixGameTestTemplate(false)
public final class RecipePreparationBindingGameTests {

    private static final Set<RequiredHatch> ROLES = Set.of(
            new RequiredHatch(HatchKind.ITEM_INPUT, ""),
            new RequiredHatch(HatchKind.ITEM_OUTPUT, ""),
            new RequiredHatch(HatchKind.ENERGY_INPUT, ""));

    private RecipePreparationBindingGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void preparation_binds_fresh_fe_proof_without_authorizing_old_commit(GameTestHelper helper) {
        checkTransfer(helper, false, () -> checkTransfer(helper, true, helper::succeed));
    }

    private static void checkTransfer(GameTestHelper helper, boolean factory, Runnable next) {
        var initial = RecipeResourceRegressionGameTests.build(helper, factory);
        hatch(helper, initial, HatchKind.ITEM_INPUT).resources().inventory()
                .setStackInSlot(0, new ItemStack(Items.DIAMOND, 2));
        helper.runAfterDelay(2, () -> {
            var original = confirm(helper, initial.owner()).forRecipeHatches(ROLES);
            var energy = hatch(helper, original, HatchKind.ENERGY_INPUT);
            helper.assertTrue(energy.resources().energy().receiveEnergy(64, false) == 64, "Fixture did not receive FE");
            helper.assertTrue(!RecipeCommitGuard.validate(original), "Old FE proof authorized a commit");
            helper.runAfterDelay(1, () -> {
                var fresh = original.refreshForPreparation().orElseThrow();
                helper.assertTrue(
                        RecipeCommitGuard.validate(fresh) && original.canBindPreparation(fresh),
                        "Scoped preparation did not bind the current FE proof; factory=" + factory);
                helper.assertTrue(!RecipeCommitGuard.validate(original), "Binding revived the old commit proof");
                next.run();
            });
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void preparation_rejects_changed_views_and_silent_item_components(GameTestHelper helper) {
        checkViews(helper, false, () -> checkViews(helper, true, helper::succeed));
    }

    private static void checkViews(GameTestHelper helper, boolean factory, Runnable next) {
        var initial = RecipeResourceRegressionGameTests.build(helper, factory);
        hatch(helper, initial, HatchKind.ITEM_INPUT).resources().inventory()
                .setStackInSlot(0, new ItemStack(Items.DIAMOND, 2));
        helper.runAfterDelay(2, () -> {
            var capture = confirm(helper, initial.owner());
            var original = capture.forRecipeHatches(ROLES);
            helper.assertTrue(original.canBindPreparation(original), "Current identical view was rejected");
            helper.assertTrue(
                    !original.canBindPreparation(original.withInputGroup(1)),
                    "Different input group substituted for the original view");
            helper.assertTrue(
                    !original.canBindPreparation(capture.forRecipeHatches(Set.of(new RequiredHatch(HatchKind.ITEM_INPUT, "")))),
                    "Different role set substituted for the original view");
            var outputs = RecipeExecutionTicket.captureOutputs(initial.owner()).orElseThrow().forRecipeHatches(
                    Set.of(new RequiredHatch(HatchKind.ITEM_OUTPUT, ""), new RequiredHatch(HatchKind.FLUID_OUTPUT, "")));
            var itemOnly = outputs.forOutputParts(value -> value.kind() == HatchKind.ITEM_OUTPUT);
            helper.assertTrue(
                    !outputs.canBindPreparation(itemOnly) && !itemOnly.canBindPreparation(outputs),
                    "Narrowed output selection substituted despite equal role metadata");
            var input = hatch(helper, original, HatchKind.ITEM_INPUT);
            long revision = input.resources().resourceRevision();
            menuSlots(input.resources()).getStackInSlot(0)
                    .set(DataComponents.CUSTOM_NAME, Component.literal("silent binding edit"));
            helper.assertTrue(
                    input.resources().resourceRevision() == revision,
                    "Component probe unexpectedly changed revision");
            var changed = RecipeExecutionTicket.capture(initial.owner()).orElseThrow().forRecipeHatches(ROLES);
            helper.assertTrue(!original.canBindPreparation(changed), "Silent item component edit retained binding authority");
            next.run();
        });
    }

    private static RecipeExecutionTicket confirm(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int attempt = 0; attempt < 200; attempt++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            var captured = RecipeExecutionTicket.capture(owner);
            if (captured.isPresent()) {
                return captured.orElseThrow();
            }
        }
        throw new IllegalStateException("Preparation binding fixture did not become ready");
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, RecipeExecutionTicket ticket, HatchKind kind) {
        var snapshot = ticket.hatches().stream().filter(value -> value.kind() == kind).findFirst().orElseThrow();
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(snapshot.position());
    }
}
