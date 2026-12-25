package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.mmcece.HatchTestAccess;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.EnergyStorageComponent;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.component.StorageAccess;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.NoSuchElementException;
import java.util.Set;

import static com.lw.modularmachine.machine.component.HatchMenuFixtures.menuSlots;

/**
 * Preparation tolerates native FE amounts, never stale input or hatch authority.
 */
@GameTestHolder("mmcece_energy_preparation")
@PrefixGameTestTemplate(false)
public final class RecipeEnergyPreparationGameTests {

    private static final Set<RequiredHatch> ROLES = Set.of(
            new RequiredHatch(HatchKind.ITEM_INPUT, ""),
            new RequiredHatch(HatchKind.ITEM_OUTPUT, ""),
            new RequiredHatch(HatchKind.ENERGY_INPUT, ""));

    private RecipeEnergyPreparationGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void energy_transfers_refresh_scoped_preparation_but_unscoped_tickets_stay_strict(GameTestHelper helper) {
        checkTransfer(helper, false, () -> checkTransfer(helper, true, helper::succeed));
    }

    private static void checkTransfer(GameTestHelper helper, boolean factory, Runnable next) {
        var initial = build(helper, factory);
        // Keep this proof-only fixture idle even when the test pack contains dirt
        // recipes.
        hatch(helper, initial, HatchKind.ITEM_INPUT).resources().inventory()
                .setStackInSlot(0, new ItemStack(Items.DIAMOND, 2));
        // Initial hatch onLoad invalidates the construction-time structural proof.
        helper.runAfterDelay(2, () -> {
            var original = confirm(helper, initial.owner(), "Transfer setup; factory=" + factory);
            var scoped = original.forRecipeHatches(ROLES);
            var energy = hatch(helper, original, HatchKind.ENERGY_INPUT);
            helper.assertTrue(energy.resources().energy().receiveEnergy(64, false) == 64, "Fixture did not receive FE");
            helper.assertTrue(
                    scoped.preparationDependenciesCurrent() && !scoped.dependenciesCurrent() && !RecipeCommitGuard.validate(scoped),
                    "A transfer must preserve detached preparation without authorizing the old commit");
            helper.assertTrue(
                    !original.preparationDependenciesCurrent() && original.refreshForPreparation().isEmpty(),
                    "Unscoped extension authority must remain strict");
            helper.runAfterDelay(1, () -> {
                var fresh = scoped.refreshForPreparation().orElseThrow(
                        () -> new IllegalStateException(
                                "Transfer refresh unavailable; factory=" + factory + ", preparationCurrent=" + scoped
                                        .preparationDependenciesCurrent() + ", contextCurrent=" + scoped.searchContextCurrent()));
                helper.assertTrue(
                        RecipeCommitGuard.validate(fresh) && fresh.hatches().stream().filter(value -> value.kind() == HatchKind.ENERGY_INPUT)
                                .allMatch(value -> value.energy() == energy.resources().energy().stored()) && hatch(helper, fresh, HatchKind.ITEM_INPUT).resources().inventory().getStackInSlot(0).getCount() == 2,
                        "Preparation must recapture current-tick FE and preserve the real input");
                next.run();
            });
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void changed_input_components_keys_and_outputs_reject_preparation(GameTestHelper helper) {
        for (boolean factory : new boolean[] { false, true }) {
            var ticket = build(helper, factory).forRecipeHatches(ROLES);
            var input = hatch(helper, ticket, HatchKind.ITEM_INPUT);
            long revision = input.resources().resourceRevision();
            menuSlots(input.resources()).getStackInSlot(0)
                    .set(DataComponents.CUSTOM_NAME, Component.literal("changed silently"));
            helper.assertTrue(
                    input.resources().resourceRevision() == revision,
                    "Fixture did not exercise a silent component edit");
            assertRejected(helper, ticket, "Changed input components");
            menuSlots(input.resources()).getStackInSlot(0).remove(DataComponents.CUSTOM_NAME);
            helper.assertTrue(ticket.preparationDependenciesCurrent(), "Restored exact components did not match");
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.COARSE_DIRT, 2));
            assertRejected(helper, ticket, "Changed input key");
            var fresh = RecipeExecutionTicket.capture(ticket.owner())
                    .orElseThrow(() -> new IllegalStateException("Changed item key recapture unavailable; factory=" + factory))
                    .forRecipeHatches(ROLES);
            hatch(helper, fresh, HatchKind.ITEM_OUTPUT).resources().inventory().setStackInSlot(0, new ItemStack(Items.STONE));
            assertRejected(helper, fresh, "Changed output contents");
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void energy_identity_capacity_and_transfer_limit_remain_fenced(GameTestHelper helper) {
        var level = helper.getLevel();
        for (boolean factory : new boolean[] { false, true }) {
            var initial = build(helper, factory);
            var old = hatch(helper, initial, HatchKind.ENERGY_INPUT);
            var pos = old.getBlockPos();
            var entity = HatchTestAccess.create(pos, old.getBlockState(), ConfigurableEnergyHatch::new);
            var replacement = (ConfigurableEnergyHatch) entity.resources();
            level.removeBlockEntity(pos);
            level.setBlockEntity(entity);
            assertRejected(helper, initial.forRecipeHatches(ROLES), "Replaced energy BE");
            var ticket = confirm(helper, initial.owner(), "Replacement energy BE setup; factory=" + factory)
                    .forRecipeHatches(ROLES);
            helper.assertTrue(ticket.preparationDependenciesCurrent(), "Replacement fixture was not current");
            long capacity = replacement.energy().capacity();
            long transfer = replacement.energy().transferLimit();
            long revision = replacement.resourceRevision();
            replacement.configure(capacity + 1, transfer);
            helper.assertTrue(replacement.resourceRevision() == revision, "Capacity probe unexpectedly notified a change");
            assertRejected(helper, ticket, "Changed energy capacity");
            replacement.configure(capacity, transfer);
            ticket = RecipeExecutionTicket.capture(initial.owner())
                    .orElseThrow(
                            () -> new IllegalStateException("Restored energy capacity recapture unavailable; factory=" + factory))
                    .forRecipeHatches(ROLES);
            replacement.configure(capacity, transfer + 1);
            assertRejected(helper, ticket, "Changed energy transfer limit");
        }
        helper.succeed();
    }

    private static RecipeExecutionTicket build(GameTestHelper helper, boolean factory) {
        try {
            return RecipeResourceRegressionGameTests.build(helper, factory);
        } catch (NoSuchElementException unavailable) {
            throw new IllegalStateException("Initial fixture capture unavailable; factory=" + factory, unavailable);
        }
    }

    private static RecipeExecutionTicket confirm(GameTestHelper helper, StructureService.StructureSubject owner, String context) {
        for (int attempt = 0; attempt < 200; attempt++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            var captured = RecipeExecutionTicket.capture(owner);
            if (captured.isPresent()) {
                return captured.orElseThrow(() -> new IllegalStateException(context + ": capture disappeared"));
            }
        }
        throw new IllegalStateException(context + ": structure did not become ready for capture");
    }

    private static void assertRejected(GameTestHelper helper, RecipeExecutionTicket ticket, String reason) {
        helper.assertTrue(
                !ticket.preparationDependenciesCurrent() && ticket.refreshForPreparation().isEmpty() && !RecipeCommitGuard.validate(ticket),
                reason + " retained preparation or commit authority");
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, RecipeExecutionTicket ticket, HatchKind kind) {
        var snapshot = ticket.hatches().stream().filter(value -> value.kind() == kind).findFirst().orElseThrow();
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(snapshot.position());
    }

    /**
     * Simulates a storage reconfiguration without relying on a content
     * notification.
     */
    private static final class ConfigurableEnergyHatch extends ResourceHatchComponent {

        private EnergyStorageComponent configured;

        private ConfigurableEnergyHatch(MachineHatchBlockEntity hatch, BlockState state) {
            super(hatch, state);
        }

        private void configure(long capacity, long transfer) {
            configured = new EnergyStorageComponent(owner(), "energy_probe", capacity, transfer, StorageAccess.INPUT);
        }

        @Override
        public EnergyStorageComponent energy() {
            return configured == null ? super.energy() : configured;
        }
    }
}
