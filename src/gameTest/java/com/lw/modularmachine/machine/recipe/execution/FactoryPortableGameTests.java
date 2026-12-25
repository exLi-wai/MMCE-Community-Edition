package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.upgrade.UpgradeModifierRule;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.factory.FactoryPortableData;
import com.lw.modularmachine.machine.factory.thread.FactoryScheduler;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadStateCodec;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.network.machine.CreativeFactoryDestroy;
import com.lw.modularmachine.network.machine.FactoryStatusSync;
import com.lw.modularmachine.registry.MachineDataComponents;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

@GameTestHolder("mmcece_factory_portable")
@PrefixGameTestTemplate(false)
public final class FactoryPortableGameTests {

    private FactoryPortableGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void priorityThreadStartsOutsideSweep(GameTestHelper helper) {
        var level = helper.getLevel();
        var machine = ResourceLocation.parse("mmcece:test_factory_search_alignment");
        var recipe = ResourceLocation.parse("mmcece:mmcece/test_factory_search_alignment");
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(
                origin.offset(-1, 0, 1),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(1, 0, 1),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        var factory = (FactoryControllerBlockEntity) level.getBlockEntity(origin);
        var input = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
        factory.bindMachine(machine);
        helper.startSequence().thenWaitUntil(() -> {
            StructureService.advance(level, 1024, 128, 50_000_000L);
            helper.assertTrue(
                    factory.canCommitStructure() && MachineRecipeService.catalogFor(factory)
                            .filter(catalog -> catalog.definition(recipe.toString()) != null).isPresent(),
                    "Await factory recipe");
        }).thenExecute(() -> {
            var previous = MachineConfig.FACTORY_THREADS_PER_TICK.get();
            try {
                MachineConfig.FACTORY_THREADS_PER_TICK.set(1);
                var rows = IntStream.range(0, 1024)
                        .mapToObj(
                                i -> new FactoryThreadPreset.Thread(i == 1023 ? "z_start" : "idle_" + i, recipe, i == 1023, 0, 1)
                                        .instantiate(machine))
                        .toList();
                factory.threadConfiguration().replaceThreads(rows);
                factory.scheduler().recordAttempt("z_start", false);
                factory.upgrades().restoreManaged(true);
                factory.upgrades().clearPublished();
                factory.upgrades().refreshSnapshot();
                var scheduler = factory.scheduler();
                long epoch = scheduler.maximumUpgradeRevision();
                helper.assertTrue(
                        epoch > 0 && scheduler.cursor() == 0 && scheduler.channels().stream().filter(row -> row.upgradeRevision() == epoch).count() == 512,
                        "Exceeded shared publication allowance");
                input.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
                factory.threadConfiguration().visitWindow(MachineConfig.FACTORY_THREADS_PER_TICK.get(), thread -> {
                    helper.assertTrue(thread.threadId().equals("z_start"), "Did not visit waiting thread first");
                    try (var search = RecipeSearch.beginFactory(factory, thread.threadId()).orElseThrow()) {
                        var plan = search.advance(65536).plan().orElseThrow();
                        var result = FactoryRecipeStarter.start(factory, thread.threadId(), plan, 65536);
                        helper.assertTrue(result == FactoryRecipeStarter.Result.STARTED, "Priority start failed " + result);
                    }
                    return true;
                });
                helper.assertTrue(
                        factory.run("z_start").orElseThrow().recipeId().equals(recipe) && input.resources().inventory().getStackInSlot(0).isEmpty(),
                        "Priority run not paid");
            } finally {
                MachineConfig.FACTORY_THREADS_PER_TICK.set(previous);
                level.removeBlock(origin, false);
            }
        }).thenSucceed();
    }

    @GameTest(template = "empty16")
    public static void largeFactoryDrop(GameTestHelper helper) {
        roundTrip(helper, 2048);
    }

    @GameTest(template = "empty16")
    public static void oversizedFactoryDrop(GameTestHelper helper) {
        roundTrip(helper, 18000);
    }

    @GameTest(template = "empty16", timeoutTicks = 240)
    public static void hugeSharedUpgradeKey(GameTestHelper helper) {
        var add = new RecipeModifier(
                RecipeModifier.Target.ENERGY,
                RecipeModifier.Io.INPUT,
                RecipeModifier.Operation.ADD,
                2,
                false);
        var snapshot = new UpgradeSnapshot(
                1,
                1,
                1,
                1,
                1,
                1,
                1,
                1,
                List.of(),
                List.of(new UpgradeModifierRule(true, "k".repeat(1024 * 1024), add)));
        roundTrip(helper, 2048, snapshot);
    }

    @GameTest(template = "empty16")
    public static void publicationRotatesAcrossWithdrawals(GameTestHelper helper) {
        var factory = (FactoryControllerBlockEntity) RecipeResourceRegressionGameTests.build(helper, true).owner();
        var rows = IntStream.range(0, 4096)
                .mapToObj(
                        i -> new FactoryThreadPreset.Thread("rotate_" + i, null, false, 0, 1).instantiate(factory.machineId()))
                .toList();
        factory.threadConfiguration().initializeIfNeeded();
        factory.threadConfiguration().replaceRuntime(new FactoryScheduler(rows));
        var upgrades = factory.upgrades();
        upgrades.configurationInstalled();
        upgrades.restoreManaged(true);
        int[] visits = { 0 };
        long[] previousEpoch = { 0 };
        helper.onEachTick(() -> {
            upgrades.refreshSnapshot();
            var scheduler = factory.scheduler();
            long epoch = scheduler.maximumUpgradeRevision();
            int step = visits[0]++;
            if (step < 10) {
                helper.assertTrue(epoch > previousEpoch[0], "No fresh source epoch");
                previousEpoch[0] = epoch;
                int first = (step % 8) * 512;
                helper.assertTrue(upgrades.appliedTo(scheduler.channels().get(first + 511)), "Lost rotation at " + first);
                helper.assertTrue(!upgrades.appliedTo(scheduler.channels().get((first + 512) % 4096)), "Accepted stale row");
                if (step < 9) {
                    upgrades.clearPublished();
                }
            } else if (step == 15) {
                helper.assertTrue(!upgrades.appliedTo(scheduler.channels().getFirst()), "Wrap accepted stale prefix");
            } else if (step == 16) {
                helper.assertTrue(
                        scheduler.channels().stream().allMatch(t -> t.upgradeRevision() == epoch && upgrades.appliedTo(t)),
                        "Incomplete stable pass");
                helper.getLevel().removeBlock(factory.getBlockPos(), false);
                helper.succeed();
            }
        });
    }

    @GameTest(template = "empty16")
    public static void publicationSpendsOneOwnerBudget(GameTestHelper helper) {
        var factory = (FactoryControllerBlockEntity) RecipeResourceRegressionGameTests.build(helper, true).owner();
        var machine = factory.machineId();
        var rows = IntStream.range(0, 4096)
                .mapToObj(i -> new FactoryThreadPreset.Thread("budget_" + i, null, false, 0, 1).instantiate(machine)).toList();
        var threads = factory.threadConfiguration();
        var previous = MachineConfig.FACTORY_SEARCH_WORK.get();
        try {
            MachineConfig.FACTORY_SEARCH_WORK.set(32);
            threads.replaceRuntime(new FactoryScheduler(rows, 17));
            factory.upgrades().configurationInstalled();
            factory.upgrades().restoreManaged(true);
            factory.upgrades().refreshSnapshot();
            var after = factory.scheduler();
            helper.assertTrue(
                    after.cursor() == 17 && after.channels().stream().filter(t -> t.upgradeRevision() > 0).count() == 32,
                    "Upgrade publication ignored the work allowance or moved the round");
            factory.upgrades().refreshSnapshot();
            helper.assertTrue(
                    after == factory.scheduler() && !factory.upgrades().appliedTo(after.channels().getLast()),
                    "Second refresh reset the budget or admitted an old snapshot");
        } finally {
            MachineConfig.FACTORY_SEARCH_WORK.set(previous);
            helper.getLevel().removeBlock(factory.getBlockPos(), false);
        }
        helper.succeed();
    }

    private static void roundTrip(GameTestHelper helper, int count) {
        roundTrip(helper, count, null);
    }

    private static void roundTrip(GameTestHelper helper, int count, UpgradeSnapshot upgrade) {
        var level = helper.getLevel();
        var registries = level.registryAccess();
        var ticket = RecipeResourceRegressionGameTests.build(helper, true);
        var factory = (FactoryControllerBlockEntity) ticket.owner();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        factory.initializePlayerOwner(player.getUUID());
        var pos = factory.getBlockPos();
        var machine = factory.structureMachineId();
        var rows = IntStream.range(0, count)
                .mapToObj(i -> new FactoryThreadPreset.Thread("thread_" + i, null, true, 0, 1).instantiate(machine))
                .map(row -> upgrade == null ? row : row.withUpgradeSnapshot(upgrade)).toList();
        var root = factory.saveWithoutMetadata(registries);
        root.putBoolean("threads_initialized", true);
        root.put("threads", FactoryThreadStateCodec.write(rows));
        var round = new ListTag();
        rows.forEach(row -> round.add(StringTag.valueOf(row.threadId())));
        root.put("scheduler_round", round);
        root.putInt("scheduler_cursor", 3);
        var id = ResourceLocation.parse("mmcece_test:factory_drop");
        var source = MachineRecipeBuilder.create(id, machine, 20).itemInput(new ItemStack(Items.DIRT), 1)
                .itemOutput(new ItemStack(Items.DIAMOND), 1).build(registries);
        var paid = FrozenRecipeFactory.freeze(
                id,
                MachineRecipeCompiler.compile(source),
                StructureService.definitionEpoch(),
                registries,
                ticket.hatches(),
                level.getGameTime());
        var batch = new CompoundTag();
        var set = new ListTag();
        var run = new CompoundTag();
        run.put("run", paid.save());
        set.add(run);
        String running = rows.getLast().threadId();
        batch.putString("thread", running);
        batch.put("set", set);
        var runs = new ListTag();
        runs.add(batch);
        root.put("runs", runs);
        factory.loadWithComponents(root, registries);
        helper.assertTrue(factory.run(running).isPresent(), "Fixture did not recover paid run");
        var expected = factory.scheduler().channels();
        boolean overflow = count > 2048 || upgrade != null;
        if (overflow) {
            var preview = Block.getDrops(factory.getBlockState(), level, pos, factory).getFirst();
            helper.assertTrue(
                    preview.has(MachineDataComponents.FACTORY_DROP.get()) && !preview.get(DataComponents.BLOCK_ENTITY_DATA).copyTag().contains("mmcece_factory_stored_v1"),
                    "Preview created a world reference");
        }
        helper.assertTrue(level.destroyBlock(pos, true), "Failed to break controller");
        var items = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1));
        helper.assertTrue(items.size() == 1, "Expected one controller drop");
        var item = items.getFirst();
        item.setNoPickUpDelay();
        item.playerTouch(player);
        var stack = player.getMainHandItem();
        helper.assertTrue(item.isRemoved() && !stack.isEmpty(), "Could not pick up controller");
        var tag = stack.get(DataComponents.BLOCK_ENTITY_DATA).copyTag();
        helper.assertTrue(
                overflow ? tag.hasUUID("mmcece_factory_item_v1") : tag.contains("mmcece_factory_packed_v1"),
                "Unexpected transport");
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            var codec = ClientboundContainerSetSlotPacket.STREAM_CODEC;
            codec.encode(buffer, new ClientboundContainerSetSlotPacket(0, 1, 36, stack));
            var received = codec.decode(buffer).getItem();
            helper.assertTrue(ItemStack.matches(stack, received) && !buffer.isReadable(), "Inventory sync lost data");
            if (overflow) {
                helper.assertTrue(
                        buffer.writerIndex() < 1024 && FactoryPortableData.resolve(level, received, tag) == null,
                        "Client packet carried or authorized overflow data");
            }
            var moved = overflow ? creativeMove(helper, buffer, stack, received) : stack;
            player
                    .setItemInHand(InteractionHand.MAIN_HAND, ItemStack.parse(registries, moved.save(registries)).orElseThrow());
        } finally {
            buffer.release();
        }
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        var context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, player.getMainHandItem(), hit);
        helper.assertTrue(
                ((BlockItem) stack.getItem()).place(context).consumesAction() && player.getMainHandItem().isEmpty(),
                "Could not replace factory");
        var placed = (FactoryControllerBlockEntity) level.getBlockEntity(pos);
        helper.assertTrue(
                !placed.collectComponents().has(MachineDataComponents.FACTORY_DROP.get()) && placed.persistentStateValid() && placed.scheduler().channels().equals(expected) && placed.scheduler().cursor() == 3 && placed.ownershipState().ownerId().orElseThrow().equals(player.getUUID()) && placed.run(running).orElseThrow().save().equals(paid.save()),
                "Changed factory or paid run");
        checkMenu(helper, placed, running, count);
        if (upgrade != null) {
            checkChunkReload(helper, placed, running);
        }
        level.removeBlock(pos, false);
        if (upgrade == null) {
            helper.succeed();
        }
    }

    private static ItemStack creativeMove(GameTestHelper helper, RegistryFriendlyByteBuf buffer, ItemStack serverStack, ItemStack received) {
        var level = helper.getLevel();
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "creative_move"), false);
        var creative = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        var listener = new ServerGamePacketListenerImpl(
                level.getServer(),
                new Connection(PacketFlow.SERVERBOUND),
                creative,
                cookie);
        creative.setGameMode(GameType.CREATIVE);
        var menu = creative.inventoryMenu;
        creativeWrite(listener, buffer, 37, received);
        helper.assertTrue(menu.getSlot(37).getItem().isEmpty(), "Accepted unowned UUID");
        menu.getSlot(36).set(serverStack);
        creativeWrite(listener, buffer, 36, received);
        creativeWrite(listener, buffer, 36, ItemStack.EMPTY);
        creativeWrite(listener, buffer, 37, received);
        helper.assertTrue(
                menu.getSlot(36).getItem().isEmpty() && menu.getCarried().isEmpty() && ItemStack.matches(received, menu.getSlot(37).getItem()),
                "Creative cursor transfer failed");
        creativeWrite(listener, buffer, 38, received);
        helper.assertTrue(menu.getSlot(37).getItem().isEmpty(), "Hotbar swap duplicated authority");
        creativeWrite(listener, buffer, 37, ItemStack.EMPTY);
        var moved = menu.getSlot(38).getItem();
        creativeWrite(listener, buffer, 38, ItemStack.EMPTY);
        var id = received.get(MachineDataComponents.FACTORY_DROP.get()).id();
        destroy(creative, buffer, Optional.of(UUID.randomUUID()));
        helper.assertTrue(!menu.getCarried().isEmpty(), "Stale trash request deleted a different cursor");
        destroy(creative, buffer, Optional.of(id));
        creative.doCloseContainer();
        helper.assertTrue(
                menu.getCarried().isEmpty() && creative.getInventory().isEmpty(),
                "Trashed controller returned on close");
        menu.getSlot(36).set(moved.copy());
        menu.getSlot(37).set(moved.copy());
        menu.getSlot(38).set(new ItemStack(Items.DIRT));
        destroy(creative, buffer, Optional.empty());
        for (int slot = 0; slot < menu.slots.size(); slot++) {
            creativeWrite(listener, buffer, slot, ItemStack.EMPTY);
        }
        creative.doCloseContainer();
        helper.assertTrue(
                menu.getCarried().isEmpty() && creative.getInventory().isEmpty(),
                "Shift trash returned controllers on close");
        return moved;
    }

    private static void destroy(ServerPlayer player, RegistryFriendlyByteBuf buffer, Optional<UUID> cursor) {
        buffer.clear();
        CreativeFactoryDestroy.CODEC.encode(buffer, new CreativeFactoryDestroy(cursor));
        CreativeFactoryDestroy.CODEC.decode(buffer).handle(player);
    }

    private static void creativeWrite(ServerGamePacketListenerImpl listener, RegistryFriendlyByteBuf buffer, int slot, ItemStack stack) {
        var codec = ServerboundSetCreativeModeSlotPacket.STREAM_CODEC;
        buffer.clear();
        codec.encode(buffer, new ServerboundSetCreativeModeSlotPacket(slot, stack));
        codec.decode(buffer).handle(listener);
    }

    private static void checkChunkReload(GameTestHelper helper, FactoryControllerBlockEntity placed, String running) {
        var level = helper.getLevel();
        var root = placed.saveWithoutMetadata(level.registryAccess());
        var rows = root.getList("threads", Tag.TAG_COMPOUND);
        helper.assertTrue(
                rows.stream().filter(t -> ((CompoundTag) t).contains("upgrade_snapshot")).count() == 1 && root.sizeInBytes() < 8 * 1024 * 1024,
                "Repeated world snapshot");
        // GameTest keeps its own chunks loaded. A distant, unticketed chunk can
        // go through the normal ChunkMap save and unload path.
        var pos = new BlockPos(
                placed.getBlockPos().getX() + 2048,
                level.getMaxBuildHeight() - 5,
                placed.getBlockPos().getZ());
        helper.assertTrue(level.isEmptyBlock(pos), "Expected empty test location");
        level.setBlockAndUpdate(pos, placed.getBlockState());
        var remote = (FactoryControllerBlockEntity) level.getBlockEntity(pos);
        remote.loadWithComponents(root, level.registryAccess());
        remote.setChanged();
        var expected = placed.scheduler().channels();
        var paid = placed.run(running).orElseThrow().save();
        helper.onEachTick(() -> {
            if (!remote.isRemoved() || level.hasChunkAt(pos)) {
                return;
            }
            var loaded = (FactoryControllerBlockEntity) level.getBlockEntity(pos);
            try {
                helper.assertTrue(
                        loaded != null && loaded != remote && loaded.persistentStateValid() && loaded.scheduler().channels().equals(expected) && loaded.run(running).orElseThrow().save().equals(paid),
                        "Chunk reload changed factory state");
            } finally {
                level.removeBlock(pos, false);
            }
            helper.succeed();
        });
    }

    private static void checkMenu(GameTestHelper helper, FactoryControllerBlockEntity factory, String running, int count) {
        var sender = new FactoryStatusSync.Sender();
        var receiver = new FactoryStatusSync.Receiver();
        var registries = helper.getLevel().registryAccess();
        int tick = 1;
        while (receiver.status() == null && tick < 150) {
            var part = sender.poll(factory, tick, registries);
            helper.assertTrue(part != null && sender.poll(factory, tick, registries) == null, "Menu tick budget");
            receiver.accept(part, factory.getBlockPos(), registries);
            tick++;
        }
        helper.assertTrue(
                receiver.threads().size() == count && receiver.thread(running).duration() == 20,
                "Missing initial rows");
        factory.scheduler().setCursor(4);
        receiver.accept(sender.poll(factory, tick++, registries), factory.getBlockPos(), registries);
        helper.assertTrue(
                receiver.status().schedulerCursor() == 4 && receiver.status().threads().isEmpty(),
                "Cursor resent rows");
        var id = factory.scheduler().channels().getLast().threadId();
        factory.threadConfiguration()
                .updateThreadState(id, FactoryThreadState.State.WAITING, FactoryThreadState.Reason.INPUT_MISSING);
        for (int step = 0; step < 30; step++) {
            var page = sender.poll(factory, tick++, registries);
            if (page != null) {
                receiver.accept(page, factory.getBlockPos(), registries);
            }
        }
        helper.assertTrue(
                receiver.status().threads().size() == 1 && receiver.threads().size() == count && receiver.thread(id).reason().equals("INPUT_MISSING"),
                "Incorrect thread delta");
    }
}
