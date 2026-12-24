package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState.State;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeBusBinding;
import com.lw.modularmachine.machine.upgrade.UpgradeBusTier;
import com.lw.modularmachine.menu.upgrade.UpgradeBusMenu;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemStackHandler;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class UpgradeBusGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation
            .fromNamespaceAndPath("mmcece", "test_upgrade_bus_binding");

    @GameTest(template = "empty16", batch = "upgrade_bus_lifecycle", timeoutTicks = 100)
    public static void upgrade_sources_refresh_suspend_restore_and_withdraw(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        var busPos = origin.south();
        var framePos = origin.south().east();
        level.setBlockAndUpdate(origin, MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState());
        var bus = placeBus(helper, busPos, "normal");
        level.setBlockAndUpdate(framePos, Blocks.STONE_BRICKS.defaultBlockState());
        var factory = (FactoryControllerBlockEntity) level.getBlockEntity(origin);
        factory.bindMachine(MACHINE);
        factory.threadConfiguration().replaceThreads(
                List.of(
                        new FactoryThreadState(
                                "upgrade_thread",
                                MACHINE,
                                null,
                                true,
                                0,
                                1,
                                0,
                                State.IDLE,
                                FactoryThreadState.Reason.NONE,
                                0,
                                UpgradeSnapshot.identity(0))));
        confirm(helper, factory);

        var unrelated = placeBus(helper, origin.east(3), "normal");
        helper.assertTrue(!unrelated.bindOwner(factory), "Nearby bus outside the pattern was allowed to bind");
        helper.assertTrue(bus.bindOwner(factory), "Structure member upgrade bus could not bind");
        helper.assertTrue(factory.upgrades().sources().size() == 1, "Bound bus did not publish a source");
        helper.assertTrue(
                bus.upgradeCatalog().snapshot().equals(UpgradeSnapshot.identity(bus.upgradeRevision())),
                "Empty bus did not publish identity");

        var marked = markedUpgrade();
        var before = marked.copy();
        bus.inventory().setStackInSlot(0, marked);
        long revision = bus.upgradeRevision();
        var source = factory.upgrades().sources().get(0);
        helper.assertTrue(
                source.catalog().entries().size() == 1 && source.catalog().snapshot().revision() == revision && source.catalog().snapshot().parallelLimit() == 3 && ItemStack.matches(marked, before),
                "Slot change did not refresh the source or mutated item components");
        factory.serverTick();
        var upgradedThread = factory.scheduler().channels().getFirst();
        helper.assertTrue(
                upgradedThread.upgradeSnapshot().parallelLimit() == 3 && upgradedThread.upgradeSnapshot().speedNumerator() == 9 && upgradedThread.upgradeSnapshot().speedDenominator() == 4,
                "Published upgrade catalog was not applied: " + upgradedThread.upgradeSnapshot() + ", sources=" + factory
                        .upgrades().sources()
                        .size() + ", state=" + upgradedThread.state() + ", revision=" + upgradedThread.revision());
        var malformed = markedUpgrade();
        var malformedData = malformed.get(DataComponents.CUSTOM_DATA).copyTag();
        malformedData.putInt("parallel_add", -1);
        malformed.set(DataComponents.CUSTOM_DATA, CustomData.of(malformedData));
        bus.inventory().setStackInSlot(0, malformed);
        helper.assertTrue(
                !bus.upgradeCatalogValid() && factory.upgrades().sources().isEmpty(),
                "Malformed effect kept publishing an old catalog");
        bus.inventory().setStackInSlot(0, markedUpgrade());
        helper.assertTrue(
                bus.upgradeCatalogValid() && factory.upgrades().sources().size() == 1,
                "Corrected upgrade did not republish");
        revision = bus.upgradeRevision();
        bus.inventory().extractItem(0, 2, false);
        helper.assertTrue(
                factory.upgrades().sources().get(0).catalog().entries().isEmpty() && bus.upgradeCatalog().snapshot().equals(UpgradeSnapshot.identity(revision + 1)),
                "Removing the last upgrade retained a stale catalog");
        factory.serverTick();
        helper.assertTrue(
                factory.scheduler().channels().getFirst().upgradeSnapshot().parallelLimit() == 1,
                "Removing the last upgrade did not clear the published thread snapshot");

        level.setBlockAndUpdate(framePos, Blocks.AIR.defaultBlockState());
        bus.refreshBinding();
        helper.assertTrue(
                factory.upgrades().sources().isEmpty() && bus.boundOwner().isPresent(),
                "Broken or pending proof retained authority or erased the binding intent");
        level.setBlockAndUpdate(framePos, Blocks.STONE_BRICKS.defaultBlockState());
        confirm(helper, factory);
        bus.refreshBinding();
        helper.assertTrue(factory.upgrades().sources().size() == 1, "Structure repair did not restore the source");

        bus.onChunkUnloaded();
        helper.assertTrue(factory.upgrades().sources().isEmpty(), "Bus unload retained a published source");
        bus.onLoad();
        helper.assertTrue(factory.upgrades().sources().size() == 1, "Bus load did not revalidate the source");

        bus.inventory().setStackInSlot(0, markedUpgrade());
        var saved = bus.saveWithFullMetadata(level.registryAccess());
        long savedRevision = bus.upgradeRevision();
        var busState = bus.getBlockState();
        level.removeBlockEntity(busPos);
        var restored = (UpgradeBusBlockEntity) BlockEntity.loadStatic(busPos, busState, saved, level.registryAccess());
        level.setBlockEntity(restored);
        restored.onLoad();
        helper.assertTrue(
                restored.schemaSupported() && restored.upgradeRevision() == savedRevision && restored.boundOwner().orElseThrow().equals(origin) && factory.upgrades().sources().get(0).catalog().entries().size() == 1,
                "Bus rebuild changed revision, lost binding, or retained an old source");

        factory.bindMachine(ResourceLocation.fromNamespaceAndPath("mmcece", "missing_upgrade_machine"));
        restored.refreshBinding();
        helper.assertTrue(
                restored.boundOwner().isEmpty() && factory.upgrades().sources().isEmpty(),
                "Factory rebind retained an upgrade source");
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "upgrade_bus_lifecycle", timeoutTicks = 80)
    public static void five_upgrade_bus_tiers_restore_inventory_without_revision_drift(GameTestHelper helper) {
        var level = helper.getLevel();
        int offset = 0;
        for (var tier : new String[] { "normal", "reinforced", "elite", "super", "ultimate" }) {
            var position = helper.absolutePos(new BlockPos(3 + offset++, 5, 7));
            var bus = placeBus(helper, position, tier);
            int slots = bus.writableSlots();
            bus.inventory().setStackInSlot(slots - 1, new ItemStack(Items.STONE, 7));
            long revision = bus.upgradeRevision();
            var saved = bus.saveWithFullMetadata(level.registryAccess());
            var state = bus.getBlockState();
            level.removeBlockEntity(position);
            var restored = (UpgradeBusBlockEntity) BlockEntity.loadStatic(position, state, saved, level.registryAccess());
            level.setBlockEntity(restored);
            restored.onLoad();
            helper.assertTrue(
                    restored.schemaSupported() && restored.inventory().getSlots() == slots && restored.inventory().getStackInSlot(slots - 1).getCount() == 7 && restored.upgradeRevision() == revision,
                    "Upgrade bus tier or revision changed during restore: " + tier);
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "upgrade_bus_lifecycle", timeoutTicks = 100)
    public static void occupied_tail_stays_bound_until_extracted_and_crops_on_load(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        var factory = buildUpgradeFactory(helper, origin, MACHINE);
        var bus = placeBus(helper, origin.south(), "normal");
        level.setBlockAndUpdate(origin.south().east(), Blocks.STONE_BRICKS.defaultBlockState());
        confirm(helper, factory);
        helper.assertTrue(bus.bindOwner(factory), "Could not bind resize fixture");
        int writable = bus.writableSlots();
        int last = UpgradeBusTier.MAX_SLOTS - 1;
        helper.assertTrue(writable <= last, "Resize fixture needs normal upgrade slots below 18");
        var stored = new ItemStackHandler(last + 1);
        for (int slot = 0; slot < writable; slot++) {
            stored.setStackInSlot(slot, new ItemStack(Items.DIRT, 64));
        }
        stored.setStackInSlot(last, markedUpgrade());
        var saved = bus.saveWithoutMetadata(level.registryAccess());
        saved.getCompound(UpgradeBusBlockEntity.DATA_KEY).put("inventory", stored.serializeNBT(level.registryAccess()));
        var player = FakePlayerFactory.get(level, new GameProfile(new UUID(3, 74), "upgrade_resize"));
        player.setPos(origin.getCenter());
        var inventory = player.getInventory();
        inventory.clearContent();
        var stale = new UpgradeBusMenu(7, inventory, bus);
        bus.loadWithComponents(saved, level.registryAccess());
        helper.assertTrue(!stale.stillValid(player), "Resize kept the old player slot offsets");
        helper.assertTrue(
                bus.isBoundTo(factory) && factory.upgrades().sources().size() == 1 && factory.upgrades().sources().getFirst().catalog().snapshot().parallelLimit() == 3,
                "Retained upgrade lost its binding or effect");
        var menu = new UpgradeBusMenu(8, inventory, bus);
        helper.assertTrue(
                menu.upgradeSlots() == last + 1 && menu.writableSlots() == writable && menu.slots.size() == last + 37,
                "Wrong upgrade menu layout");
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            UpgradeBusMenu.writeOpenData(buffer, bus);
            var local = placeBus(helper, origin.east(3), "normal");
            buffer.setLong(1, local.getBlockPos().asLong());
            var client = new UpgradeBusMenu(8, inventory, buffer);
            client.getSlot(last).set(markedUpgrade());
            helper.assertTrue(
                    client.getSlot(last).getMaxStackSize() == menu.getSlot(last).getMaxStackSize() && client.getSlot(0).getMaxStackSize() == menu.getSlot(0).getMaxStackSize(),
                    "Client prediction differs from server slot limits");
            helper.assertTrue(
                    client.upgradeSlots() == menu.upgradeSlots() && client.writableSlots() == writable && client.slots.size() == menu.slots.size() && !client.getSlot(last).mayPlace(markedUpgrade()) && local.slotCount() == writable,
                    "Client used local block entity storage instead of the opening layout");
        } finally {
            buffer.release();
        }
        var input = markedUpgrade();
        inventory.setItem(0, input);
        menu.clicked(last, 0, ClickType.SWAP, player);
        helper.assertTrue(
                !menu.canDragTo(menu.getSlot(last)) && !menu.getSlot(last).mayPlace(input) && menu.quickMoveStack(player, menu.upgradeSlots() + 27).isEmpty() && inventory.getItem(0) == input && ItemStack.matches(bus.inventory().getStackInSlot(last), markedUpgrade()),
                "An insertion or exchange reached the retained tail");
        long revision = bus.upgradeRevision();
        helper.assertTrue(ItemStack.matches(menu.quickMoveStack(player, last), markedUpgrade()), "Tail extraction failed");
        helper.assertTrue(
                bus.upgradeRevision() > revision && bus.inventory().getStackInSlot(last).isEmpty() && factory.upgrades().sources().getFirst().catalog().entries().isEmpty() && inventory.getItem(0).getCount() == 4 && menu.stillValid(player),
                "Extraction changed layout, lost items or left a stale upgrade");
        var emptyTail = bus.saveWithoutMetadata(level.registryAccess());
        bus.loadWithComponents(emptyTail, level.registryAccess());
        helper.assertTrue(!menu.stillValid(player) && bus.slotCount() == writable, "Empty tail did not crop on reload");
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "upgrade_bus_lifecycle", timeoutTicks = 80)
    public static void corrupt_upgrade_inventory_is_preserved_and_worker_mutation_is_rejected(GameTestHelper helper) {
        var level = helper.getLevel();
        var bus = placeBus(helper, helper.absolutePos(new BlockPos(7, 5, 7)), "normal");
        bus.inventory().setStackInSlot(0, new ItemStack(Items.STONE, 3));
        boolean rejected = CompletableFuture.supplyAsync(() -> {
            try {
                bus.inventory().setStackInSlot(0, ItemStack.EMPTY);
                return false;
            } catch (IllegalStateException expected) {
                return true;
            }
        }).join();
        helper
                .assertTrue(rejected && bus.inventory().getStackInSlot(0).getCount() == 3, "Worker mutated upgrade inventory");
        var good = bus.saveWithoutMetadata(level.registryAccess());
        var bad = good.copy();
        var wrongItems = new ListTag();
        wrongItems.add(StringTag.valueOf("wrong"));
        String key = UpgradeBusBlockEntity.DATA_KEY;
        bad.getCompound(key).getCompound("inventory").put("Items", wrongItems);
        bus.loadWithComponents(bad, level.registryAccess());
        helper.assertTrue(
                !bus.schemaSupported() && bus.saveWithoutMetadata(level.registryAccess()).getCompound(key).equals(bad.getCompound(key)),
                "Invalid item list was silently filtered or overwritten");
        try {
            bus.inventory().extractItem(0, 1, false);
            helper.fail("Invalid upgrade inventory remained writable");
        } catch (IllegalStateException expected) {
            // Recovery below uses the last valid complete image.
        }
        var unknown = good.copy();
        unknown.getCompound(key).putInt("schema", UpgradeBusBlockEntity.DATA_SCHEMA + 1);
        bus.loadWithComponents(unknown, level.registryAccess());
        helper.assertTrue(
                !bus.schemaSupported() && bus.bindings().isEmpty() && !bus.upgradeCatalogValid() && bus.saveWithoutMetadata(level.registryAccess()).getCompound(key).equals(unknown.getCompound(key)),
                "Unknown schema became active or lost its original payload");
        bus.loadWithComponents(good, level.registryAccess());
        helper.assertTrue(
                bus.schemaSupported() && bus.inventory().getStackInSlot(0).getCount() == 3 && bus.upgradeRevision() > good.getCompound(key).getLong("upgrade_revision"),
                "Valid inventory image did not restore exactly");
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "upgrade_bus_lifecycle", timeoutTicks = 80)
    public static void unavailable_upgrade_binding_does_not_force_load_factory_chunk(GameTestHelper helper) {
        var level = helper.getLevel();
        var bus = placeBus(helper, helper.absolutePos(new BlockPos(7, 5, 7)), "normal");
        var unavailable = bus.getBlockPos().offset(20000, 0, 20000);
        helper.assertTrue(!level.hasChunkAt(unavailable), "Unavailable binding fixture was already loaded");
        var saved = bus.saveWithoutMetadata(level.registryAccess());
        saved.getCompound(UpgradeBusBlockEntity.DATA_KEY)
                .put("bindings", UpgradeBusBinding.write(List.of(new UpgradeBusBinding(unavailable, MACHINE))));
        bus.loadWithComponents(saved, level.registryAccess());
        bus.refreshBinding();
        helper.assertTrue(
                !level.hasChunkAt(unavailable) && bus.boundOwner().orElseThrow().equals(unavailable),
                "Binding refresh force-loaded an unavailable chunk or lost its suspended intent");
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "upgrade_bus_lifecycle", timeoutTicks = 100)
    public static void factory_rebuild_drops_withdrawn_source_effects(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        var factory = buildUpgradeFactory(helper, origin, MACHINE);
        var bus = placeBus(helper, origin.south(), "normal");
        level.setBlockAndUpdate(origin.south().east(), Blocks.STONE_BRICKS.defaultBlockState());
        confirm(helper, factory);
        helper.assertTrue(bus.bindOwner(factory), "Could not bind rebuild fixture");
        bus.inventory().setStackInSlot(0, markedUpgrade());
        factory.serverTick();
        helper.assertTrue(factory.scheduler().channels().getFirst().parallelLimit() == 3, "Upgrade was not applied");
        var saved = factory.saveWithFullMetadata(level.registryAccess());
        var state = factory.getBlockState();
        bus.unbindOwner();
        level.setBlockAndUpdate(bus.getBlockPos(), Blocks.STONE_BRICKS.defaultBlockState());
        level.removeBlockEntity(origin);
        var restored = (FactoryControllerBlockEntity) BlockEntity.loadStatic(origin, state, saved, level.registryAccess());
        level.setBlockEntity(restored);
        restored.onLoad();
        confirm(helper, restored);
        restored.serverTick();
        var snapshot = restored.scheduler().channels().getFirst().upgradeSnapshot();
        helper.assertTrue(
                restored.upgrades().sources().isEmpty() && snapshot.equals(UpgradeSnapshot.identity(snapshot.revision())) && snapshot.revision() > factory.scheduler().channels().getFirst().upgradeRevision(),
                "Rebuild retained a withdrawn upgrade source or rolled back its revision");
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "upgrade_bus_lifecycle", timeoutTicks = 100)
    public static void high_speed_upgrade_sources_allow_starts_and_recompute_on_removal(GameTestHelper helper) {
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        var machine = ResourceLocation.fromNamespaceAndPath("mmcece", "test_upgrade_bus_pair");
        var factory = buildUpgradeFactory(helper, origin, machine);
        var first = placeBus(helper, origin.south(), "normal");
        var second = placeBus(helper, origin.south().east(), "normal");
        confirm(helper, factory);
        helper.assertTrue(first.bindOwner(factory) && second.bindOwner(factory), "Could not bind both sources");
        var stack = markedUpgrade().copyWithCount(1);
        var data = stack.get(DataComponents.CUSTOM_DATA).copyTag();
        data.putInt("speed_numerator", 128);
        data.putInt("speed_denominator", 1);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        first.inventory().setStackInSlot(0, stack.copy());
        second.inventory().setStackInSlot(0, stack.copy());
        factory.serverTick();
        var combined = factory.scheduler().channels().getFirst();
        helper.assertTrue(
                combined.upgradeSnapshot().speedNumerator() == 16_384 && combined.upgradeSnapshot().durationFor(16_385) == 2 && combined.reason() != FactoryThreadState.Reason.CHECK_ERROR && factory.runState().beginRunStart("upgrade_thread"),
                "Two 128x sources should allow new starts at 16384x speed");
        factory.runState().finishRunStart("upgrade_thread", false);
        second.inventory().setStackInSlot(0, ItemStack.EMPTY);
        factory.serverTick();
        var recovered = factory.scheduler().channels().getFirst();
        helper.assertTrue(
                recovered.upgradeSnapshot().speedNumerator() == 128 && recovered.reason() != FactoryThreadState.Reason.CHECK_ERROR && factory.runState().beginRunStart("upgrade_thread"),
                "Removing the second source did not restore the first source's speed");
        factory.runState().finishRunStart("upgrade_thread", false);
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "upgrade_bus_lifecycle", timeoutTicks = 100)
    public static void confirmed_factory_discovers_upgrade_parts_and_restores_their_binding(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        var factory = buildUpgradeFactory(helper, origin, MACHINE);
        var bus = placeBus(helper, origin.south(), "normal");
        var unrelated = placeBus(helper, origin.east(3), "normal");
        var frame = origin.south().east();
        level.setBlockAndUpdate(frame, Blocks.STONE_BRICKS.defaultBlockState());
        bus.inventory().setStackInSlot(0, markedUpgrade());
        factory.serverTick();
        helper.assertTrue(bus.boundOwner().isEmpty(), "Pending structure acquired an upgrade source");
        confirm(helper, factory);
        factory.serverTick();
        helper.assertTrue(
                bus.boundOwner().orElseThrow().equals(origin) && unrelated.boundOwner().isEmpty() && factory.upgrades().sources().size() == 1 && factory.scheduler().channels().getFirst().parallelLimit() == 3,
                "Confirmed factory did not discover and apply only its own upgrade bus");
        long revision = factory.scheduler().channels().getFirst().upgradeRevision();
        for (int attempt = 0; attempt < 100; attempt++) {
            factory.serverTick();
        }
        helper.assertTrue(
                factory.scheduler().channels().getFirst().upgradeRevision() == revision,
                "Unchanged discovery repeatedly republished upgrade revisions");
        level.setBlockAndUpdate(frame, Blocks.AIR.defaultBlockState());
        factory.serverTick();
        helper.assertTrue(
                factory.upgrades().sources().isEmpty() && bus.boundOwner().isPresent(),
                "Pending proof retained a source or discarded its repairable binding");
        level.setBlockAndUpdate(frame, Blocks.STONE_BRICKS.defaultBlockState());
        confirm(helper, factory);
        factory.serverTick();
        helper.assertTrue(factory.upgrades().sources().size() == 1, "Repair did not rediscover the upgrade bus");
        var saved = factory.saveWithFullMetadata(level.registryAccess());
        var state = factory.getBlockState();
        level.removeBlockEntity(origin);
        var restored = (FactoryControllerBlockEntity) BlockEntity.loadStatic(origin, state, saved, level.registryAccess());
        level.setBlockEntity(restored);
        restored.onLoad();
        confirm(helper, restored);
        restored.serverTick();
        helper.assertTrue(
                restored.upgrades().sources().size() == 1 && bus.isBoundTo(restored) && restored.scheduler().channels().getFirst().parallelLimit() == 3,
                "Factory rebuild did not revalidate and rediscover its upgrade source");
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "upgrade_bus_lifecycle", timeoutTicks = 100)
    public static void automatic_upgrade_discovery_never_steals_another_factory_binding(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        var first = buildUpgradeFactory(helper, origin, MACHINE);
        var bus = placeBus(helper, origin.south(), "normal");
        level.setBlockAndUpdate(origin.south().east(), Blocks.STONE_BRICKS.defaultBlockState());
        confirm(helper, first);
        first.serverTick();
        var second = buildUpgradeFactory(
                helper,
                origin.east(2),
                ResourceLocation.fromNamespaceAndPath("mmcece", "test_upgrade_bus_shared_binding"));
        confirm(helper, second);
        second.serverTick();
        assertSharedBinding(helper, bus, first, second);
        long revision = bus.bindingRevision();
        helper.assertTrue(bus.bindOwner(second), "Reaffirming an existing shared binding failed");
        helper.runAfterDelay(21, () -> {
            first.serverTick();
            second.serverTick();
            assertSharedBinding(helper, bus, first, second);
            helper.assertTrue(bus.bindingRevision() == revision, "Unchanged shared bindings were republished");
            helper.succeed();
        });
    }

    private static void assertSharedBinding(GameTestHelper helper, UpgradeBusBlockEntity bus, FactoryControllerBlockEntity first, FactoryControllerBlockEntity second) {
        helper.assertValueEqual(bus.bindings().size(), 2, "Expected both upgrade bus bindings");
        for (var factory : List.of(first, second)) {
            var sources = factory.upgrades().sources();
            helper.assertTrue(
                    bus.isBoundTo(factory) && sources.size() == 1 && sources.getFirst().position().equals(bus.getBlockPos()),
                    "Expected exactly one source from the shared upgrade bus for " + factory.machineId());
        }
    }

    static FactoryControllerBlockEntity buildUpgradeFactory(GameTestHelper helper, BlockPos origin, ResourceLocation machine) {
        helper.getLevel().setBlockAndUpdate(origin, MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState());
        var factory = (FactoryControllerBlockEntity) helper.getLevel().getBlockEntity(origin);
        factory.bindMachine(machine);
        factory.threadConfiguration().replaceThreads(
                List.of(
                        new FactoryThreadState(
                                "upgrade_thread",
                                machine,
                                null,
                                true,
                                0,
                                Integer.MAX_VALUE,
                                0,
                                State.IDLE,
                                FactoryThreadState.Reason.NONE,
                                0,
                                UpgradeSnapshot.identity(0))));

        return factory;
    }

    static UpgradeBusBlockEntity placeBus(GameTestHelper helper, BlockPos position, String tier) {
        helper.getLevel().setBlockAndUpdate(
                position,
                MachineRegistries.UPGRADE_BUSES.get("upgrade_bus_" + tier).get().defaultBlockState());

        return (UpgradeBusBlockEntity) helper.getLevel().getBlockEntity(position);
    }

    private static ItemStack markedUpgrade() {
        var stack = new ItemStack(Items.STONE, 2);
        var data = new CompoundTag();
        data.putBoolean("mmcece:factory_upgrade", true);
        data.putInt("parallel_add", 1);
        data.putInt("speed_numerator", 3);
        data.putInt("speed_denominator", 2);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));

        return stack;
    }

    static void confirm(GameTestHelper helper, FactoryControllerBlockEntity factory) {
        for (int index = 0; index < 200 && !factory.canCommitStructure(); index++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        }
        helper.assertTrue(factory.canCommitStructure(), "Upgrade bus fixture did not confirm its structure");
    }
}
