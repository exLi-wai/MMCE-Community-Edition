package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeCommitGuard;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Set;

/**
 * Output additions retain their target but always derive replacements from
 * fresh contents.
 */
@GameTestHolder("mmcece_output_fresh_rebind")
@PrefixGameTestTemplate(false)
public final class RecipeOutputFreshRebindGameTests {

    private RecipeOutputFreshRebindGameTests() {}

    @GameTest(templateNamespace = "mmcece_input_preparation", template = "empty16", timeoutTicks = 100)
    public static void currentCompatibleCountsAndEmptiedTargetUseFreshReplacementBaseline(GameTestHelper helper) {
        var fixture = fixture(helper, new ItemStack(Items.GLASS, 10));
        var key = ItemResourceKey.of(new ItemStack(Items.GLASS), helper.getLevel().registryAccess());
        var plan = planned(helper, fixture.ticket(), key, 3, false);
        for (int count : new int[] { 7, 20, 0 }) {
            fixture.output().resources().inventory()
                    .setStackInSlot(0, count == 0 ? ItemStack.EMPTY : new ItemStack(Items.GLASS, count));
            fixture.output().resources().inventory().setStackInSlot(1, new ItemStack(Items.DIRT, 9 + count));
            var fresh = RecipeExecutionTicket.capture(fixture.ticket().owner()).orElseThrow();
            helper.assertTrue(RecipeCommitGuard.validate(fresh), "Rebinding needs a strict current full ticket");
            var replacements = plan.prepare(fresh);
            var hatch = fresh.hatches().stream().filter(value -> value.kind() == HatchKind.ITEM_OUTPUT).findFirst().orElseThrow();
            var after = replacements.get(hatch.partId()).items();
            helper.assertValueEqual(after.get(0).getCount(), count + 3, "The output target must add to its current count");
            helper.assertTrue(key.matches(after.get(0)), "The planned exact output key changed during rebind");
            helper.assertTrue(
                    after.get(1).is(Items.DIRT) && after.get(1).getCount() == 9 + count,
                    "Rebinding overwrote an unrelated fresh slot with its captured contents");
            helper.assertValueEqual(
                    fixture.output().resources().inventory().getStackInSlot(0).getCount(),
                    count,
                    "Replacement preparation wrote live inventory before transaction acquisition");
            helper.assertTrue(RecipeCommitGuard.validate(fresh), "Detached preparation changed the current payment proof");
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_input_preparation", template = "empty16", timeoutTicks = 100)
    public static void incompatibleComponentsAndInsufficientFreshSpaceRejectWithoutOverwriting(GameTestHelper helper) {
        var fixture = fixture(helper, namedGlass(10, "planned"));
        var key = ItemResourceKey.of(namedGlass(1, "planned"), helper.getLevel().registryAccess());
        var plan = planned(helper, fixture.ticket(), key, 3, false);
        for (var changed : List.of(new ItemStack(Items.STONE, 1), namedGlass(10, "different"), namedGlass(63, "planned"))) {
            fixture.output().resources().inventory().setStackInSlot(0, changed);
            var fresh = RecipeExecutionTicket.capture(fixture.ticket().owner()).orElseThrow();
            boolean rejected = false;
            try {
                plan.prepare(fresh);
            } catch (UpgradeRecipeCheckHandlers.StaleException expected) {
                rejected = true;
            }
            helper.assertTrue(rejected, "A changed physical target must still accept the complete exact addition");
            helper.assertTrue(
                    ItemStack.matches(fixture.output().resources().inventory().getStackInSlot(0), changed),
                    "Rejected rebind modified the incompatible or full live target");
            helper.assertTrue(RecipeCommitGuard.validate(fresh), "Rejected rebind changed its fresh ticket's inventory");
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_input_preparation", template = "empty16", timeoutTicks = 100)
    public static void freshSpaceDoesNotResampleOrRestorePreviouslyDiscardedOverflow(GameTestHelper helper) {
        var fixture = fixture(helper, new ItemStack(Items.COBBLESTONE, 64));
        var key = ItemResourceKey.of(new ItemStack(Items.GLASS), helper.getLevel().registryAccess());
        var plan = planned(helper, fixture.ticket(), key, 3, true);
        helper.assertTrue(
                plan.targetParts().isEmpty() && plan.discardedOverflow().equals(Set.of(key)),
                "The initial full bus must discard only its ignored overflow");
        fixture.output().resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
        var fresh = RecipeExecutionTicket.capture(fixture.ticket().owner()).orElseThrow();
        helper.assertTrue(plan.prepare(fresh).isEmpty(), "Rebind silently restored output discarded by the frozen plan");
        helper.assertTrue(
                fixture.output().resources().inventory().getStackInSlot(0).isEmpty(),
                "Discarded-output rebind wrote inventory");
        helper.succeed();
    }

    private record Fixture(RecipeExecutionTicket ticket, MachineHatchBlockEntity output) {}

    private static Fixture fixture(GameTestHelper helper, ItemStack target) {
        var original = RecipeResourceRegressionGameTests.build(helper, false);
        var hatch = original.hatches().stream().filter(value -> value.kind() == HatchKind.ITEM_OUTPUT).findFirst()
                .orElseThrow();
        var output = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(hatch.position());
        helper.assertTrue(output.resources().inventory().getSlots() > 1, "Output fixture needs an unrelated physical slot");
        for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
            output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
        }
        output.resources().inventory().setStackInSlot(0, target);
        return new Fixture(RecipeExecutionTicket.capture(original.owner()).orElseThrow(), output);
    }

    private static ItemOutputLayout.Planning planned(GameTestHelper helper, RecipeExecutionTicket ticket, ItemResourceKey key, int amount, boolean ignored) {
        var plan = new ItemOutputLayout(ticket, Set.of(key)).plan(
                RecipeCandidate
                        .outputOnly("test:fresh_output", List.of(new RecipeCandidate.Output<>(key, amount, false, ignored))));
        for (int visit = 0; plan.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 512; visit++) {
            helper.assertTrue(plan.advance(1).workUsed() <= 1, "Output planning exceeded its remaining owner work");
        }
        helper.assertValueEqual(
                plan.status(),
                RecipePlanner.Status.SELECTED,
                "Output fixture did not finish a real insertion plan");
        return plan;
    }

    private static ItemStack namedGlass(int count, String name) {
        var result = new ItemStack(Items.GLASS, count);
        result.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return result;
    }
}
