package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.controller.MachineEvents;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeNotifications;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.machine.controller.MachineEventPublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeCompatibility;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeDefinition;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@GameTestHolder("mmcece_upgrade_source_notifications")
@PrefixGameTestTemplate(false)
public final class UpgradeNotificationGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_upgrade_compatibility_run");
    private static final ResourceLocation HANDLER = ResourceLocation.parse("mmcece:test_upgrade_notifications");
    private static List<UpgradeDefinition> savedDefinitions;

    @AfterBatch(batch = "upgrade_source_notifications")
    public static void cleanup(ServerLevel level) {
        UpgradeNotifications.remove(HANDLER);
        if (savedDefinitions != null) {
            UpgradeCatalogService.replaceDefinitions(savedDefinitions);
            savedDefinitions = null;
        }
    }

    @GameTest(template = "empty16", batch = "upgrade_source_notifications", timeoutTicks = 800)
    public static void notifications_follow_installed_sources_and_reject_callback_mutation(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        server.reloadResources(server.getPackRepository().getSelectedIds())
                .whenComplete((ignored, failure) -> server.execute(() -> helper.runAfterDelay(1, () -> {
                    if (failure != null) {
                        helper.fail("Notification fixture reload failed: " + failure);
                        return;
                    }
                    GameTestUpgradeFixtures.install();
                    savedDefinitions = UpgradeCatalogService.snapshot().definitions();
                    var events = new ArrayList<UpgradeNotifications.Type>();
                    var replacementCalls = new AtomicInteger();
                    var source = new AtomicReference<UpgradeBusBlockEntity>();
                    UpgradeNotifications.register(HANDLER, (context, upgrade) -> {
                        helper.assertTrue(
                                upgrade.slot() == 0 && upgrade.count() == 4 && upgrade.busPosition().equals(source.get().getBlockPos()),
                                "Notification lost actual whole-slot source");
                        try {
                            source.get().inventory().setStackInSlot(0, ItemStack.EMPTY);
                            helper.fail("Upgrade notification mutated its source");
                        } catch (IllegalStateException expected) {}
                        events.add(context.type());
                    });
                    UpgradeCatalogService.replaceDefinitions(
                            List.of(
                                    new UpgradeDefinition(
                                            ResourceLocation.parse("minecraft:paper"),
                                            new UpgradeEntry(HANDLER, 0, 1, 1, 1, 1, 1, 1),
                                            UpgradeCompatibility.unrestricted(),
                                            null,
                                            null,
                                            null,
                                            null,
                                            null,
                                            null,
                                            null,
                                            UpgradeRestrictions.NONE,
                                            null,
                                            null,
                                            null,
                                            HANDLER)));
                    var origin = helper.absolutePos(new BlockPos(7, 5, 7));
                    var factory = UpgradeBusGameTests.buildUpgradeFactory(helper, origin, MACHINE);
                    helper.getLevel().setBlockAndUpdate(
                            origin.offset(-1, 0, 1),
                            MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
                    helper.getLevel().setBlockAndUpdate(
                            origin.offset(1, 0, 1),
                            MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
                    var bus = UpgradeBusGameTests.placeBus(helper, origin.south(), "normal");
                    source.set(bus);
                    bus.inventory().setStackInSlot(0, new ItemStack(Items.PAPER, 4));
                    UpgradeBusGameTests.confirm(helper, factory);
                    factory.serverTick();
                    helper.assertTrue(
                            events.stream().filter(type -> type == UpgradeNotifications.Type.STRUCTURE_FORMED).count() == 1,
                            "First structure formation was lost before upgrade binding or repeated per item");
                    helper.assertTrue(
                            events.contains(UpgradeNotifications.Type.STRUCTURE_UPDATE) && events.contains(UpgradeNotifications.Type.MACHINE_POST_TICK),
                            "Machine/structure notification not connected");
                    helper.assertTrue(!UpgradeLifecyclePublisher.isDispatchingAny(), "Notification guard leaked");
                    var previous = new AtomicInteger();
                    var withdrawnCount = new AtomicInteger();
                    helper.startSequence().thenWaitUntil(() -> {
                        factory.serverTick();
                        helper.assertTrue(
                                events.contains(UpgradeNotifications.Type.MACHINE_PRE_TICK),
                                "Wait for a confirmed structure at the pre-tick boundary: " + factory
                                        .verificationState() + "/" + factory.verificationFailure() + " " + events);
                    }).thenExecute(() -> {
                        previous.set(events.size());
                        UpgradeNotifications.register(HANDLER, (context, upgrade) -> replacementCalls.incrementAndGet());
                        bus.serverTick();
                    }).thenWaitUntil(() -> {
                        factory.serverTick();
                        helper.assertTrue(events.size() == previous.get(), "Reload retained previous source listener");
                        helper.assertTrue(replacementCalls.get() > 0, "Wait for replacement source interpretation");
                    }).thenExecute(() -> {
                        bus.inventory().setStackInSlot(0, ItemStack.EMPTY);
                        withdrawnCount.set(replacementCalls.get());
                    }).thenIdle(2).thenExecute(() -> {
                        factory.serverTick();
                        helper.assertTrue(
                                replacementCalls.get() == withdrawnCount.get(),
                                "Withdrawn upgrade source continued notifying");
                        helper.assertTrue(
                                events.stream().filter(type -> type == UpgradeNotifications.Type.STRUCTURE_FORMED).count() == 1,
                                "An unchanged structure repeated its formation notification");
                    }).thenExecute(() -> {
                        verifySharedFormation(helper, new BlockPos(3, 5, 3), false);
                        verifySharedFormation(helper, new BlockPos(3, 5, 10), true);
                    }).thenSucceed();
                })));
    }

    private static void verifySharedFormation(GameTestHelper helper, BlockPos relativeOrigin, boolean rebindSecond) {
        var formed = new HashMap<BlockPos, Integer>();
        UpgradeNotifications.register(HANDLER, (context, upgrade) -> {
            if (context.type() == UpgradeNotifications.Type.STRUCTURE_FORMED) {
                formed.merge(context.machineEvent().controllerPosition(), 1, Integer::sum);
            }
        });
        var origin = helper.absolutePos(relativeOrigin);
        var first = UpgradeBusGameTests
                .buildUpgradeFactory(helper, origin, ResourceLocation.parse("mmcece:test_upgrade_bus_binding"));
        var second = UpgradeBusGameTests
                .buildUpgradeFactory(helper, origin.east(2), ResourceLocation.parse("mmcece:test_upgrade_bus_shared_binding"));
        var bus = UpgradeBusGameTests.placeBus(helper, origin.south(), "normal");
        helper.getLevel().setBlockAndUpdate(origin.south().east(), Blocks.STONE_BRICKS.defaultBlockState());
        bus.inventory().setStackInSlot(0, new ItemStack(Items.PAPER, 4));
        UpgradeBusGameTests.confirm(helper, first);
        UpgradeBusGameTests.confirm(helper, second);
        MachineEventPublisher.observeStructure(first);
        MachineEventPublisher.observeStructure(second);
        helper.assertTrue(formed.isEmpty(), "An unbound source notified before owner discovery");
        helper.assertTrue(bus.bindOwner(first) && bus.bindOwner(second), "Shared upgrade bus did not bind both owners");
        if (rebindSecond) {
            bus.unbindOwner(second);
            helper.assertTrue(bus.bindOwner(second), "Shared upgrade bus did not rebind the second owner");
        }
        MachineEventPublisher.tick(first, MachineEvents.Type.MACHINE_PRE_TICK);
        MachineEventPublisher.tick(second, MachineEvents.Type.MACHINE_PRE_TICK);
        helper.assertTrue(
                formed.getOrDefault(first.getBlockPos(), 0) == 1,
                "Another owner's binding change lost the first owner's formation notification");
        helper.assertTrue(
                formed.getOrDefault(second.getBlockPos(), 0) == (rebindSecond ? 0 : 1),
                rebindSecond ? "An ABA rebind revived a stale formation notification" : "The second shared owner lost its first formation notification");
        MachineEventPublisher.tick(first, MachineEvents.Type.MACHINE_POST_TICK);
        MachineEventPublisher.tick(second, MachineEvents.Type.MACHINE_POST_TICK);
        helper.assertTrue(
                formed.values().stream().mapToInt(Integer::intValue).sum() == (rebindSecond ? 1 : 2),
                "Deferred formation notification was delivered more than once");
    }
}
