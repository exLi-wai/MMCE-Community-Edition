package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeCommitGuard;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeHatchSnapshot;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;
import static com.lw.modularmachine.gametest.ProductionStructureFixture.hatch;
import static com.lw.modularmachine.machine.component.HatchMenuFixtures.menuSlots;
import static com.lw.modularmachine.machine.component.HatchMenuFixtures.resizeFluidTank;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class RecipeResourceTicketGameTests {

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void recipe_fixture_preserves_ready_proofs_part_ids_and_independent_stacks(GameTestHelper helper) {
        var controller = ProductionStructureFixture.buildRecipeResources(helper, helper.absolutePos(new BlockPos(7, 5, 7)), MachineOrientation.IDENTITY);
        var registration = controller.registration();
        long revision = registration.verifier.revision();
        ProductionStructureFixture.advanceUntilReady(helper, controller);
        helper.assertTrue(
                controller.canCommitProduction() && controller.registration() == registration && registration.verifier.revision() == revision,
                "Reusing a ready structure changed its verification proof");
        try {
            hatch(helper, controller, "missing_part");
            helper.fail("Looking up a missing part did not fail");
        } catch (IllegalArgumentException expected) {
            helper.assertTrue("missing_part".equals(expected.getMessage()), "Missing part failure lost the requested ID");
        }

        var output = hatch(helper, controller, "item_out");
        var inventory = output.resources().inventory();
        var stack = new ItemStack(Items.DIRT, 32);
        HatchStorageFixtures.fillItemSlots(output, stack);
        helper.assertTrue(inventory.getSlots() > 1, "Expected multiple slots for the copy check");
        stack.setCount(1);
        helper.assertTrue(inventory.getStackInSlot(0).getCount() == 32, "Slot zero retained the supplied stack");
        var slots = menuSlots(output.resources());
        slots.getStackInSlot(0).setCount(2);
        slots.menuSlotChanged(0);
        var first = inventory.getStackInSlot(0);
        helper.assertTrue(first.is(Items.DIRT) && first.getCount() == 2, "Menu edit did not change slot zero");
        for (int slot = 1; slot < inventory.getSlots(); slot++) {
            var stored = inventory.getStackInSlot(slot);
            helper.assertTrue(stored.is(Items.DIRT) && stored.getCount() == 32, "Shared or incorrect stack in slot " + slot);
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void full_resource_ticket_never_lends_input_slots_to_output_planning(GameTestHelper helper) {
        var controller = ProductionStructureFixture.buildRecipeResources(helper, helper.absolutePos(new BlockPos(7, 5, 7)), MachineOrientation.IDENTITY);
        var input = hatch(helper, controller, "item_in");
        var output = hatch(helper, controller, "item_out");
        for (int slot = 2; slot < output.resources().inventory().getSlots(); slot++) {
            output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
        }
        long inputRevision = input.resources().resourceRevision();
        long outputRevision = output.resources().resourceRevision();
        var ticket = capture(helper, controller);
        var iron = ItemResourceKey.of(new ItemStack(Items.IRON_INGOT));
        var gold = ItemResourceKey.of(new ItemStack(Items.GOLD_INGOT));
        var capture = new ItemOutputLayout.Capture(ticket, Set.of(iron, gold));
        while (!capture.complete()) {
            capture.advance(1);
        }
        var layout = capture.layout();
        helper.assertTrue(
                layout.snapshot().outputs().size() == output.resources().inventory().getSlots(),
                "Full resource ticket exposed non-output slots to the output planner");
        for (int instances = 1; instances <= 3; instances++) {
            var candidate = RecipeCandidate.outputOnly(
                    "mmcece/output_capacity_" + instances,
                    List.of(
                            new RecipeCandidate.Output<>(iron, 40L * instances),
                            new RecipeCandidate.Output<>(gold, 40L * instances)));
            var planning = layout.plan(candidate);
            var result = planning.advance(65_536);
            helper.assertTrue(
                    result.status() == (instances == 1 ? RecipePlanner.Status.SELECTED : RecipePlanner.Status.NO_MATCH),
                    "Two output slots incorrectly admitted " + instances + " batches of two 40-item outputs");
            if (instances == 1) {
                var replacements = planning.prepare(ticket);
                helper.assertTrue(
                        replacements.keySet().equals(Set.of(view(ticket, "item_out").partId())) && replacements.values().stream().flatMap(replacement -> replacement.items().stream())
                                .filter(stack -> stack.is(Items.IRON_INGOT) || stack.is(Items.GOLD_INGOT))
                                .mapToInt(ItemStack::getCount).sum() == 80,
                        "Prepared output replacements addressed input storage or lost output claims");
                helper.assertTrue(
                        planning.targetParts().equals(replacements.keySet()) && replacements.values().stream()
                                .allMatch(replacement -> replacement.hatch().kind() == HatchKind.ITEM_OUTPUT),
                        "Budgeted Item metadata changed its target parts or fresh output binding");
                replacements.values().iterator().next().items().set(0, ItemStack.EMPTY);
                var repeated = planning.prepare(ticket);
                helper.assertTrue(
                        repeated.values().stream().flatMap(replacement -> replacement.items().stream())
                                .filter(stack -> stack.is(Items.IRON_INGOT) || stack.is(Items.GOLD_INGOT)).mapToInt(ItemStack::getCount)
                                .sum() == 80,
                        "Mutating an earlier replacement changed the pending planner's immutable metadata");
            }
        }
        helper.assertTrue(
                input.resources().resourceRevision() == inputRevision && output.resources().resourceRevision() == outputRevision && input.resources().inventory().getStackInSlot(0).isEmpty() && output.resources().inventory().getStackInSlot(0).isEmpty() && output.resources().inventory().getStackInSlot(1).isEmpty(),
                "Output capacity planning wrote to physical storage");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void all_24_poses_keep_stable_part_ids_and_defensive_component_snapshots(GameTestHelper helper) {
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        for (var orientation : MachineOrientation.all()) {
            var controller = ProductionStructureFixture.buildRecipeResources(helper, origin, orientation);
            var input = hatch(helper, controller, "item_in");
            var stack = new ItemStack(Items.DIRT, 3);
            stack.set(DataComponents.CUSTOM_NAME, Component.literal("keep components"));
            input.resources().inventory().setStackInSlot(0, stack);
            var ticket = capture(helper, controller);
            helper.assertTrue(
                    ticket.hatches().stream().map(RecipeHatchSnapshot::logicalPartId).toList()
                            .equals(List.of("energy_in", "energy_out", "fluid_in", "fluid_out", "item_in", "item_out")),
                    "Part order depends on world axes");
            var view = view(ticket, "item_in");
            helper.assertTrue(ItemStack.matches(stack, view.items().getFirst()), "Snapshot lost item components");
            view.items().getFirst().setCount(1);
            ((MutableComponent) view.items().getFirst().get(DataComponents.CUSTOM_NAME)).append("mutated exported view");
            helper.assertTrue(
                    view.items().getFirst().getCount() == 3 && input.resources().inventory().getStackInSlot(0).getCount() == 3,
                    "Snapshot exposes mutable storage");
            helper.assertTrue(
                    input.resources().inventory().getStackInSlot(0).get(DataComponents.CUSTOM_NAME).getString()
                            .equals("keep components"),
                    "Snapshot shares a nested component with real storage");
            helper.assertTrue(RecipeCommitGuard.validate(ticket), "Unchanged snapshot rejected");
            ProductionStructureFixture.clearRecipeResources(helper, origin, orientation);
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void input_output_fluid_and_energy_changes_expire_only_the_resource_ticket(GameTestHelper helper) {
        var controller = ProductionStructureFixture.buildRecipeResources(helper, helper.absolutePos(new BlockPos(7, 5, 7)), MachineOrientation.IDENTITY);
        long structural = controller.registration().verifier.revision();
        for (String id : List.of("item_in", "item_out", "fluid_in", "fluid_out", "energy_in")) {
            var ticket = capture(helper, controller);
            var hatch = hatch(helper, controller, id);
            if (id.startsWith("item")) {
                hatch.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
            } else {
                if (id.startsWith("fluid")) {
                    setFluid(hatch.resources(), new FluidStack(Fluids.WATER, 100));
                } else {
                    hatch.resources().energy().receiveEnergy(128, false);
                }
            }
            helper.assertTrue(!RecipeCommitGuard.validate(ticket), "Changed resource retained ticket: " + id);
            helper.assertTrue(
                    controller.canCommitProduction() && controller.registration().verifier.revision() == structural,
                    "Ordinary resource change dirtied a structure that does not read contents");
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void silent_item_edits_invalidate_tickets_and_fluid_queries_are_detached(GameTestHelper helper) {
        var controller = ProductionStructureFixture.buildRecipeResources(helper, helper.absolutePos(new BlockPos(7, 5, 7)), MachineOrientation.IDENTITY);
        var input = hatch(helper, controller, "item_in");
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
        var ticket = capture(helper, controller);
        menuSlots(input.resources()).getStackInSlot(0).grow(1);
        helper.assertTrue(
                input.resources().resourceRevision() == view(ticket, "item_in").revision() && !RecipeCommitGuard.validate(ticket),
                "Direct item count mutation escaped snapshot equality");
        ticket = capture(helper, controller);
        menuSlots(input.resources()).getStackInSlot(0)
                .set(DataComponents.CUSTOM_NAME, Component.literal("changed without callback"));
        helper.assertTrue(!RecipeCommitGuard.validate(ticket), "Direct component mutation retained ticket");
        var fluid = hatch(helper, controller, "fluid_in");
        setFluid(fluid.resources(), new FluidStack(Fluids.WATER, 100));
        ticket = capture(helper, controller);
        fluid.resources().fluidTank().getFluid().setAmount(101);
        helper.assertTrue(
                fluid.resources().fluidTank().getFluidAmount() == 100 && RecipeCommitGuard.validate(ticket),
                "Mutating a fluid snapshot affected the physical tank or its proof");
        fluid.resources().fluids().fill(new FluidStack(Fluids.WATER, 1), FluidAction.EXECUTE);
        helper.assertTrue(!RecipeCommitGuard.validate(ticket), "A committed fluid change retained the ticket");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void rotation_and_reconfirmation_never_reauthorize_the_old_resource_ticket(GameTestHelper helper) {
        var controller = ProductionStructureFixture.buildRecipeResources(helper, helper.absolutePos(new BlockPos(7, 5, 7)), MachineOrientation.IDENTITY);
        var ticket = capture(helper, controller);
        StructureService.reorient(controller, MachineOrientation.of(Direction.NORTH, 1));
        helper.assertTrue(!RecipeCommitGuard.validate(ticket), "Pending rotation retained ticket");
        StructureService.reorient(controller, MachineOrientation.IDENTITY);
        ProductionStructureFixture.confirm(helper, controller);
        helper.assertTrue(
                !RecipeCommitGuard.validate(ticket) && RecipeCommitGuard.validate(capture(helper, controller)),
                "Reconfirmed generation reused old resources");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void unnotified_tank_capacity_change_invalidates_the_resource_snapshot(GameTestHelper helper) {
        var controller = ProductionStructureFixture.buildRecipeResources(helper, helper.absolutePos(new BlockPos(7, 5, 7)), MachineOrientation.IDENTITY);
        var hatch = hatch(helper, controller, "fluid_out");
        var ticket = capture(helper, controller);
        int before = hatch.resources().fluidTank().getCapacity();
        resizeFluidTank(hatch.resources(), before - 1);
        helper.assertTrue(!RecipeCommitGuard.validate(ticket), "Unnotified output capacity change retained ticket");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void same_position_hatch_or_controller_replacement_cannot_reuse_old_identity(GameTestHelper helper) {
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        var controller = ProductionStructureFixture.buildRecipeResources(helper, origin, MachineOrientation.IDENTITY);
        var ticket = capture(helper, controller);
        var old = hatch(helper, controller, "item_out");
        var pos = old.getBlockPos();
        helper.getLevel().removeBlockEntity(pos);
        var replacement = MachineRegistries.HATCH_ENTITY.get().create(pos, old.getBlockState());
        helper.getLevel().setBlockEntity(replacement);
        ProductionStructureFixture.confirm(helper, controller);
        helper.assertTrue(!RecipeCommitGuard.validate(ticket), "Same revision/position but new port identity accepted");
        var fresh = capture(helper, controller);
        helper.getLevel().removeBlockEntity(origin);
        var newController = MachineRegistries.CONTROLLER.entityType().create(origin, controller.getBlockState());
        helper.getLevel().setBlockEntity(newController);
        newController.onLoad();
        newController.bindMachine(id("test_recipe_resources"));
        ProductionStructureFixture.confirm(helper, newController);
        helper.assertTrue(!RecipeCommitGuard.validate(fresh), "New controller instance inherited old resource ticket");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void redstone_pending_and_invalid_structure_deny_capture_and_validation(GameTestHelper helper) {
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        var controller = ProductionStructureFixture.buildRecipeResources(helper, origin, MachineOrientation.IDENTITY);
        var ticket = capture(helper, controller);
        helper.getLevel().setBlockAndUpdate(
                origin.north(),
                Blocks.LEVER.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE, AttachFace.WALL)
                        .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                        .setValue(BlockStateProperties.POWERED, true));
        helper.assertTrue(
                RecipeExecutionTicket.capture(controller).isEmpty() && !RecipeCommitGuard.validate(ticket),
                "Redstone pause bypassed");
        helper.getLevel().setBlockAndUpdate(origin.north(), Blocks.AIR.defaultBlockState());
        ProductionStructureFixture.confirm(helper, controller);
        ticket = capture(helper, controller);
        helper.getLevel()
                .setBlockAndUpdate(hatch(helper, controller, "item_out").getBlockPos(), Blocks.AIR.defaultBlockState());
        helper.assertTrue(
                RecipeExecutionTicket.capture(controller).isEmpty() && !RecipeCommitGuard.validate(ticket),
                "Pending structure authorized resources");
        StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        helper.assertTrue(
                controller.verificationState() == VerificationState.INVALID && RecipeExecutionTicket.capture(controller).isEmpty(),
                "Invalid structure captured resources");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void conservative_preflight_catches_untracked_world_damage(GameTestHelper helper) {
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        var controller = ProductionStructureFixture.buildRecipeResources(helper, origin, MachineOrientation.IDENTITY);
        var ticket = capture(helper, controller);
        var pos = hatch(helper, controller, "item_out").getBlockPos();
        var chunk = helper.getLevel().getChunkAt(pos);
        chunk.getSection(chunk.getSectionIndex(pos.getY()))
                .setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, Blocks.AIR.defaultBlockState());
        helper.assertTrue(
                !RecipeCommitGuard.validate(ticket) && !controller.canCommitProduction(),
                "Conservative recipe guard missed untracked block change");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void capture_and_validation_reject_workers_and_expire_across_ticks(GameTestHelper helper) {
        var controller = ProductionStructureFixture.buildRecipeResources(helper, helper.absolutePos(new BlockPos(7, 5, 7)), MachineOrientation.IDENTITY);
        var ticket = capture(helper, controller);
        boolean rejected = CompletableFuture.supplyAsync(() -> {
            try {
                RecipeExecutionTicket.capture(controller);
                return false;
            } catch (IllegalStateException expected) {
                try {
                    RecipeCommitGuard.validate(ticket);
                    return false;
                } catch (IllegalStateException alsoExpected) {
                    return true;
                }
            }
        }).join();
        helper.assertTrue(rejected, "Worker reached live resources");
        helper.runAfterDelay(1, () -> {
            helper
                    .assertTrue(!RecipeCommitGuard.validate(ticket), "Same-tick resource ticket survived FE tick-limit rollover");
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", batch = "recipe_ticket_reentrant", timeoutTicks = 80)
    public static void full_scan_callback_resource_mutation_is_rechecked_before_authorizing(GameTestHelper helper) {
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        var pose = MachineOrientation.of(Direction.EAST, 0);
        helper.getLevel().setBlockAndUpdate(
                origin,
                MachineControllerBlock.withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), pose));
        var inputPos = origin.offset(pose.toWorldOffset(new BlockPos(-1, 0, 1)));
        helper.getLevel().setBlockAndUpdate(
                inputPos,
                MachineRegistries.HATCHES.get("energy_input_hatch_normal").get().defaultBlockState());
        helper.getLevel().setBlockAndUpdate(
                origin.offset(pose.toWorldOffset(new BlockPos(1, 0, 1))),
                MachineRegistries.HATCHES.get("energy_output_hatch_normal").get().defaultBlockState());
        helper.getLevel().setBlockAndUpdate(
                origin.offset(pose.toWorldOffset(new BlockPos(0, 1, 1))),
                TestPredicateBlock.INSTANCE.defaultBlockState()
                        .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        var controller = (MachineControllerBlockEntity) helper.getLevel().getBlockEntity(origin);
        controller.bindMachine(id("test_reentrant_machine"));
        ProductionStructureFixture.confirm(helper, controller);
        var ticket = capture(helper, controller);
        var source = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(inputPos);
        var called = new AtomicBoolean();
        TestPredicateBlock.CALLBACK.set(() -> {
            called.set(true);
            source.resources().energy().receiveEnergy(1, false);
        });
        try {
            helper.assertTrue(
                    !RecipeCommitGuard.validate(ticket) && called.get() && source.resources().energy().stored() == 1,
                    "Post-callback resource fence failed or preflight changed resources itself");
            helper.succeed();
        } finally {
            TestPredicateBlock.CALLBACK.set(null);
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void invalid_machine_binding_and_worker_status_queries_leave_the_live_controller_unchanged(GameTestHelper helper) {
        var controller = ProductionStructureFixture.buildRecipeResources(helper, helper.absolutePos(new BlockPos(7, 5, 7)), MachineOrientation.IDENTITY);
        var machine = controller.machineId();
        var registration = controller.registration();
        try {
            controller.bindMachine(null);
            helper.fail("Null machine binding was accepted");
        } catch (NullPointerException expected) {
            helper.assertTrue(
                    controller.machineId().equals(machine) && controller.registration() == registration,
                    "Rejected binding changed machine/proof");
        }
        boolean rejected = CompletableFuture.supplyAsync(() -> {
            try {
                controller.verificationFailure();
                return false;
            } catch (IllegalStateException expected) {
                return true;
            }
        }).join();
        helper.assertTrue(
                rejected && controller.canCommitProduction(),
                "Worker status query bypassed guard or invalidated the controller");
        helper.succeed();
    }

    private static RecipeExecutionTicket capture(GameTestHelper helper, MachineControllerBlockEntity controller) {
        var ticket = RecipeExecutionTicket.capture(controller);
        helper.assertTrue(
                ticket.isPresent(),
                "Cannot capture confirmed resources: " + controller.statusMessage().getString());
        return ticket.orElseThrow();
    }

    private static RecipeHatchSnapshot view(RecipeExecutionTicket ticket, String part) {
        return ticket.hatches().stream().filter(p -> p.logicalPartId().equals(part)).findFirst().orElseThrow();
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("mmcece", path);
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void resource_status_payload_tracks_fluid_and_energy_changes(GameTestHelper helper) {
        BlockPos fluidPos = helper.absolutePos(new BlockPos(4, 3, 4));
        BlockPos energyPos = helper.absolutePos(new BlockPos(6, 3, 4));
        helper.getLevel()
                .setBlockAndUpdate(fluidPos, MachineRegistries.HATCHES.get("fluid_input_hatch_normal").get().defaultBlockState());
        helper.getLevel().setBlockAndUpdate(
                energyPos,
                MachineRegistries.HATCHES.get("energy_input_hatch_normal").get().defaultBlockState());
        var fluidHatch = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(fluidPos);
        var energyHatch = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(energyPos);
        fluidHatch.resources().fluids().fill(new FluidStack(Fluids.WATER, 320), FluidAction.EXECUTE);
        energyHatch.resources().energy().receiveEnergy(512, false);

        var fluidStatus = MachinePayloads.resourceStatus(fluidHatch);
        var energyStatus = MachinePayloads.resourceStatus(energyHatch);
        helper.assertTrue(
                fluidStatus.kind() == HatchKind.FLUID_INPUT && fluidStatus.amount() == 320 && fluidStatus.capacity() == 1_000 && fluidStatus.fluid().getFluid() == Fluids.WATER,
                "Fluid menu status did not capture its current server-side tank snapshot");
        helper.assertTrue(
                energyStatus.kind() == HatchKind.ENERGY_INPUT && energyStatus.amount() == 512 && energyStatus.capacity() == 8_192 && energyStatus.transferLimit() == 512,
                "Energy menu status did not capture its current server-side long snapshot");
        fluidHatch.resources().fluids().fill(new FluidStack(Fluids.WATER, 80), FluidAction.EXECUTE);
        helper.assertTrue(
                MachinePayloads.resourceStatus(fluidHatch).amount() == 400,
                "Fluid status snapshot did not update after a tank change");
        helper.succeed();
    }
}
