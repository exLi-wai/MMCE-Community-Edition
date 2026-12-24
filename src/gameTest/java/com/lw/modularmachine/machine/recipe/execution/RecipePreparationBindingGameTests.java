package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.mmcece.MachinePortBlockEntity;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredPort;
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

import static com.lw.modularmachine.machine.component.PortMenuFixtures.menuSlots;

/** Preparation binding keeps the exact owner and resource view fenced. */
@GameTestHolder("mmcece_search_liveness")
@PrefixGameTestTemplate(false)
public final class RecipePreparationBindingGameTests {

    private static final Set<RequiredPort> ROLES = Set.of(
            new RequiredPort(PortKind.ITEM_INPUT, ""),
            new RequiredPort(PortKind.ITEM_OUTPUT, ""),
            new RequiredPort(PortKind.ENERGY_INPUT, ""));

    private RecipePreparationBindingGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void preparation_binds_fresh_fe_proof_without_authorizing_old_commit(GameTestHelper helper) {
        checkTransfer(helper, false, () -> checkTransfer(helper, true, helper::succeed));
    }

    private static void checkTransfer(GameTestHelper helper, boolean factory, Runnable next) {
        var initial = RecipeResourceRegressionGameTests.build(helper, factory);
        port(helper, initial, PortKind.ITEM_INPUT).resources().inventory()
                .setStackInSlot(0, new ItemStack(Items.DIAMOND, 2));
        helper.runAfterDelay(2, () -> {
            var original = confirm(helper, initial.owner()).forRecipePorts(ROLES);
            var energy = port(helper, original, PortKind.ENERGY_INPUT);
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
        port(helper, initial, PortKind.ITEM_INPUT).resources().inventory()
                .setStackInSlot(0, new ItemStack(Items.DIAMOND, 2));
        helper.runAfterDelay(2, () -> {
            var capture = confirm(helper, initial.owner());
            var original = capture.forRecipePorts(ROLES);
            helper.assertTrue(original.canBindPreparation(original), "Current identical view was rejected");
            helper.assertTrue(
                    !original.canBindPreparation(original.withInputGroup(1)),
                    "Different input group substituted for the original view");
            helper.assertTrue(
                    !original.canBindPreparation(capture.forRecipePorts(Set.of(new RequiredPort(PortKind.ITEM_INPUT, "")))),
                    "Different role set substituted for the original view");
            var outputs = RecipeExecutionTicket.captureOutputs(initial.owner()).orElseThrow().forRecipePorts(
                    Set.of(new RequiredPort(PortKind.ITEM_OUTPUT, ""), new RequiredPort(PortKind.FLUID_OUTPUT, "")));
            var itemOnly = outputs.forOutputParts(value -> value.kind() == PortKind.ITEM_OUTPUT);
            helper.assertTrue(
                    !outputs.canBindPreparation(itemOnly) && !itemOnly.canBindPreparation(outputs),
                    "Narrowed output selection substituted despite equal role metadata");
            var input = port(helper, original, PortKind.ITEM_INPUT);
            long revision = input.resources().resourceRevision();
            menuSlots(input.resources()).getStackInSlot(0)
                    .set(DataComponents.CUSTOM_NAME, Component.literal("silent binding edit"));
            helper.assertTrue(
                    input.resources().resourceRevision() == revision,
                    "Component probe unexpectedly changed revision");
            var changed = RecipeExecutionTicket.capture(initial.owner()).orElseThrow().forRecipePorts(ROLES);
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

    private static MachinePortBlockEntity port(GameTestHelper helper, RecipeExecutionTicket ticket, PortKind kind) {
        var snapshot = ticket.ports().stream().filter(value -> value.kind() == kind).findFirst().orElseThrow();
        return (MachinePortBlockEntity) helper.getLevel().getBlockEntity(snapshot.position());
    }
}
