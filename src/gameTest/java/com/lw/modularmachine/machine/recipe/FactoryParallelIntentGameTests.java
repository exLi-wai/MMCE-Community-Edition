package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.ParallelControllerBlockEntity;
import com.lw.modularmachine.machine.configuration.ConfigurationCardService;
import com.lw.modularmachine.machine.factory.FactoryPortableData;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.Change;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfigurationData;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.registry.MachineDataComponents;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.mojang.authlib.GameProfile;

import java.util.List;
import java.util.UUID;

@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_parallel_switches")
@PrefixGameTestTemplate(false)
public final class FactoryParallelIntentGameTests {

    private static final String BATCH = "factory_parallel_intent";
    private static final int UNLIMITED = Integer.MAX_VALUE;
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_factory_parallel_intent");
    private static final ResourceLocation IRON = MACHINE.withSuffix("/iron");
    private static final ResourceLocation GOLD = MACHINE.withSuffix("/gold");

    private FactoryParallelIntentGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (!List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(","))
                .contains("mmcece_parallel_switches")) {
            return;
        }
        event.add(
                MachineRecipeBuilder.create(IRON, MACHINE, 60).parallelized(true).itemInput(new ItemStack(Items.IRON_INGOT), 2L)
                        .itemOutput(new ItemStack(Items.DIAMOND), 3L));
        event.add(
                MachineRecipeBuilder.create(GOLD, MACHINE, 60).parallelized(true).itemInput(new ItemStack(Items.GOLD_INGOT), 2L)
                        .itemOutput(new ItemStack(Items.EMERALD), 3L));
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void busyRowRejoinsEditedIdleRowAfterSourceChange(GameTestHelper helper) {
        var rig = new Fixture(helper, 7, 3);
        var factory = rig.factory();
        factory.threadConfiguration().replaceThreads(
                List.of(
                        new FactoryThreadPreset.Thread("main", IRON, true, 1, 8).instantiate(MACHINE),
                        new FactoryThreadPreset.Thread("idle", GOLD, true, 0, UNLIMITED).instantiate(MACHINE)));
        long[] editedEpoch = new long[1];
        helper.startSequence().thenWaitUntil(() -> {
            rig.checkRow("main", 8, 4, 7);
            rig.checkRow("idle", UNLIMITED, 4, 7);
        }).thenExecute(() -> rig.supply(7)).thenWaitUntil(rig::started).thenExecute(() -> {
            rig.checkPaid(7, 4);
            rig.checkRow("idle", UNLIMITED, 4, 4);
            rig.setUpgrade(1);
        }).thenWaitUntil(() -> rig.checkRow("idle", UNLIMITED, 2, 2)).thenExecute(() -> {
            rig.checkPaid(7, 4);
            var busy = rig.row("main");
            var idle = rig.row("idle");
            helper.assertTrue(
                    busy.parallelIntent() == 8 && busy.parallelLimit() == 4 && busy.upgradeRevision() < idle.upgradeRevision(),
                    "Busy row lost the installed source of its paid batch");
            helper.assertTrue(factory.runSet("idle").isEmpty(), "The gold row must remain idle");
            editedEpoch[0] = idle.upgradeRevision();
            rig.edit("idle", 7);
            var edited = rig.row("idle");
            helper.assertTrue(
                    !factory.threadConfiguration().update("idle", idle.revision(), Change.parallelLimit(3, editedEpoch[0])) && !factory.threadConfiguration()
                            .update("idle", edited.revision(), Change.parallelLimit(3, busy.upgradeRevision())),
                    "Accepted a stale row or source revision");
            rig.checkRow("idle", 7, 2, 2);
        }).thenWaitUntil(rig::finished).thenWaitUntil(() -> {
            rig.checkRow("main", 8, 2, 5);
            rig.checkRow("idle", 7, 2, 5);
        }).thenExecute(() -> {
            rig.checkOutput(7);
            helper.assertValueEqual(rig.row("idle").upgradeRevision(), editedEpoch[0], "Edit caused a new source epoch");
            helper.assertValueEqual(rig.row("main").upgradeSnapshot(), rig.row("idle").upgradeSnapshot(), "Source mismatch");
            rig.withdrawBus();
        }).thenWaitUntil(() -> {
            rig.checkRow("main", 8, 0, 4);
            rig.checkRow("idle", 7, 0, 4);
        }).thenExecute(() -> {
            helper.assertTrue(
                    rig.row("main").upgradeRevision() > editedEpoch[0] && rig.row("main").upgradeRevision() == rig.row("idle").upgradeRevision(),
                    "Withdrawal did not advance both sources");
            rig.checkOutput(7);
        }).thenSucceed();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void configurationCardTransfersIntentAcrossBusHistories(GameTestHelper helper) {
        var source = new Fixture(helper, 2, 2);
        var managed = new Fixture(helper, 6, 1);
        var bare = new Fixture(helper, 10, 0);
        var former = new Fixture(helper, 14, 1);
        helper.startSequence().thenWaitUntil(() -> {
            source.checkRow("main", UNLIMITED, 3, 6);
            managed.checkRow("main", UNLIMITED, 2, 5);
            bare.checkRow("main", UNLIMITED, 0, 4);
            former.checkRow("main", UNLIMITED, 2, 5);
        }).thenExecute(former::withdrawBus).thenWaitUntil(() -> {
            former.checkRow("main", UNLIMITED, 0, 4);
        }).thenExecute(() -> {
            source.edit("main", 7);
            source.checkRow("main", 7, 3, 6);
            var level = helper.getLevel();
            var player = FakePlayerFactory.get(level, new GameProfile(new UUID(0, 0xFA030), "factory_card"));
            player.setGameMode(GameType.SURVIVAL);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(MachineRegistries.CONFIGURATION_CARD.get()));
            try {
                source.click(player, true);
                var registries = level.registryAccess();
                var card = ItemStack.parse(registries, player.getMainHandItem().save(registries)).orElseThrow();
                var data = card.get(MachineDataComponents.CONFIGURATION_CARD.get());
                helper.assertTrue(
                        data.find(FactoryThreadConfigurationData.TYPE).orElseThrow().preset().threads().getFirst().parallelLimit() == 7,
                        "Saved card did not contain the player's parallel intent");
                player.setItemInHand(InteractionHand.MAIN_HAND, card);
                for (var target : List.of(managed, bare, former)) {
                    target.click(player, false);
                    helper.assertValueEqual(target.row("main").parallelIntent(), 7, "Card failed at " + target.pos);
                }
            } finally {
                ConfigurationCardService.clear(player, InteractionHand.MAIN_HAND);
            }
        }).thenWaitUntil(() -> {
            managed.checkRow("main", 7, 2, 5);
            bare.checkRow("main", 7, 0, 4);
            former.checkRow("main", 7, 0, 4);
        }).thenExecute(() -> {
            helper.assertTrue(
                    managed.factory().upgrades().managed() && !bare.factory().upgrades().managed() && former.factory().upgrades().managed(),
                    "Paste changed the receiving factories' source histories");
            helper.assertTrue(
                    bare.row("main").upgradeRevision() == 0 && former.row("main").upgradeRevision() > 0,
                    "Never-managed and withdrawn rows lost their distinct source epochs");
        }).thenSucceed();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void savedAndReplacedFactoryKeepsPaidBaseBelowHardware(GameTestHelper helper) {
        var rig = new Fixture(helper, 7, 0);
        helper.startSequence().thenWaitUntil(() -> rig.checkRow("main", UNLIMITED, 0, 4)).thenExecute(() -> {
            rig.edit("main", 2);
            rig.checkRow("main", 2, 0, 2);
            rig.supply(5);
        }).thenWaitUntil(rig::started).thenExecute(() -> {
            rig.keepOneAfterPayment(7);
            rig.checkPaid(2, 1);
            rig.reloadAndReplace();
        }).thenWaitUntil(() -> rig.checkRow("main", 2, 0, 2)).thenExecute(() -> rig.checkPaid(2, 1))
                .thenWaitUntil(rig::finished).thenExecute(() -> {
                    rig.checkOutput(2);
                    rig.checkRow("main", 2, 0, 2);
                }).thenSucceed();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 1200)
    public static void machineCeilingCapsSuperControllerBeforeCharging(GameTestHelper helper) {
        var rig = new Fixture(helper, 7, 0, true);
        helper.startSequence().thenWaitUntil(() -> rig.checkRow("main", UNLIMITED, 0, 128)).thenExecute(() -> {
            var hardware = (ParallelControllerBlockEntity) helper.getLevel().getBlockEntity(rig.pos.south().above());
            helper.assertValueEqual(hardware.parallelism(), 256, "Super parallel controller hardware");
            rig.supply(130);
        }).thenWaitUntil(rig::started).thenExecute(() -> {
            rig.keepOneAfterPayment(5);
            rig.checkPaid(128, 1);
        }).thenWaitUntil(rig::finished).thenExecute(() -> {
            rig.checkOutput(128);
            rig.checkRow("main", UNLIMITED, 0, 128);
        }).thenSucceed();
    }

    private static final class Fixture {

        private final GameTestHelper helper;
        private final ServerLevel level;
        private final BlockPos pos;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;

        private Fixture(GameTestHelper helper, int x, int upgrade) {
            this(helper, x, upgrade, false);
        }

        private Fixture(GameTestHelper helper, int x, int upgrade, boolean superHardware) {
            this.helper = helper;
            level = helper.getLevel();
            pos = helper.absolutePos(new BlockPos(x, 5, 7));
            var back = pos.south();
            var tier = superHardware ? "ludicrous" : "normal";
            input = hatch(back.west(), "item_input_bus_" + tier);
            output = hatch(back.east(), "item_output_bus_" + tier);
            var controller = superHardware ? "parallel_controller_super" : "parallel_controller_normal";
            var hardware = MachineRegistries.PARALLEL_CONTROLLERS.get(controller).get();
            level.setBlockAndUpdate(back.above(), hardware.defaultBlockState());
            if (upgrade == 0) {
                withdrawBus();
            } else {
                level.setBlockAndUpdate(
                        back,
                        MachineRegistries.UPGRADE_BUSES.get("upgrade_bus_normal").get().defaultBlockState());
                setUpgrade(upgrade);
            }
            level.setBlockAndUpdate(pos, MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState());
            factory().bindMachine(MACHINE);
        }

        private MachineHatchBlockEntity hatch(BlockPos position, String type) {
            level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(type).get().defaultBlockState());
            return (MachineHatchBlockEntity) level.getBlockEntity(position);
        }

        private FactoryControllerBlockEntity factory() {
            return (FactoryControllerBlockEntity) level.getBlockEntity(pos);
        }

        private void withdrawBus() {
            level.setBlockAndUpdate(pos.south(), Blocks.STONE_BRICKS.defaultBlockState());
        }

        private void setUpgrade(int bonus) {
            var stack = new ItemStack(Items.STONE);
            var data = new CompoundTag();
            data.putBoolean("mmcece:factory_upgrade", true);
            data.putInt("parallel_add", bonus);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
            var bus = (UpgradeBusBlockEntity) level.getBlockEntity(pos.south());
            bus.inventory().setStackInSlot(0, stack);
        }

        private FactoryThreadState row(String id) {
            return factory().scheduler().channel(id);
        }

        // A zero source means the factory has no physical bus. Its identity snapshot
        // still carries a revision after withdrawal.
        private void checkRow(String id, int intent, int source, int available) {
            var factory = factory();
            var row = row(id);
            var where = id + " at " + pos;
            helper.assertTrue(
                    factory.canCommitStructure() && row != null && factory.upgrades().appliedTo(row),
                    "Await installed source for " + where + " machine=" + factory.machineId() + " verification=" + factory
                            .verificationState() + "/" +
                            factory
                                    .verificationFailure() +
                            " row=" + (row != null) + " sources=" + factory.upgrades().valid());
            helper.assertValueEqual(row.parallelIntent(), intent, "Intent for " + where);
            helper.assertValueEqual(row.upgradeActive(), source != 0, "Active bus for " + where);
            helper.assertValueEqual(row.upgradeSnapshot().parallelLimit(), Math.max(source, 1), "Snapshot for " + where);
            helper.assertValueEqual(row.parallelLimit(), Math.max(source, 1), "Base for " + where);
            helper.assertValueEqual(factory.effectiveParallelLimit(id), available, "Available parallelism for " + where);
        }

        private void edit(String id, int intent) {
            var config = factory().threadConfiguration();
            var before = row(id);
            long revision = config.revision();
            helper.assertTrue(
                    config.update(id, before.revision(), Change.parallelLimit(intent, before.upgradeRevision())),
                    "Failed to edit " + id);
            var after = row(id);
            helper.assertTrue(
                    after.parallelIntent() == intent && after.revision() > before.revision() && config.revision() > revision,
                    "Parallel edit did not advance both row and configuration");
            helper.assertValueEqual(after.upgradeSnapshot(), before.upgradeSnapshot(), "Edit rewrote installed effects");
            helper.assertValueEqual(after.upgradeRevision(), before.upgradeRevision(), "Edit advanced source epoch");
        }

        private void click(FakePlayer player, boolean copy) {
            player.setPos(pos.getX() + 0.5, pos.getY() - 1, pos.getZ() - 2);
            player.setShiftKeyDown(copy);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0, -0.5), Direction.NORTH, pos, false);
            player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        }

        private void supply(int count) {
            var inventory = input.resources().inventory();
            int stock = 2 * count + 1;
            for (int slot = 0; stock > 0; slot++) {
                int amount = Math.min(stock, 64);
                inventory.setStackInSlot(slot, new ItemStack(Items.IRON_INGOT, amount));
                stock -= amount;
            }
        }

        // Check excess stock before removing it to prevent a second paid batch.
        private void keepOneAfterPayment(int expected) {
            checkStacks(input, Items.IRON_INGOT, expected);
            var inventory = input.resources().inventory();
            int excess = expected - 1;
            for (int slot = 0; slot < inventory.getSlots() && excess > 0; slot++) {
                var stack = inventory.getStackInSlot(slot);
                if (!stack.isEmpty()) {
                    int removed = Math.min(stack.getCount(), excess);
                    inventory.setStackInSlot(slot, stack.copyWithCount(stack.getCount() - removed));
                    excess -= removed;
                }
            }
        }

        private void started() {
            helper.assertTrue(factory().run("main").isPresent(), "Await paid iron batch");
        }

        private void checkPaid(int count, int base) {
            var runs = factory().runSet("main").runs();
            helper.assertValueEqual(runs.size(), count, "Paid batch size");
            for (var run : runs) {
                helper.assertValueEqual(run.recipeId(), IRON, "Wrong recipe");
                helper.assertValueEqual(run.parallelInstances(), 1, "Factory instance count");
                helper.assertValueEqual(run.parallelBase(), base, "Frozen parallel base");
            }
            checkStacks(input, Items.IRON_INGOT, 1);
            checkStacks(output, Items.DIAMOND, 0);
        }

        private void finished() {
            helper.assertTrue(factory().runState().view().isEmpty(), "Await paid batch completion");
        }

        private void checkOutput(int count) {
            checkStacks(output, Items.DIAMOND, 3 * count);
            checkStacks(input, Items.IRON_INGOT, 1);
        }

        private void checkStacks(MachineHatchBlockEntity hatch, Item item, int expected) {
            var inventory = hatch.resources().inventory();
            int count = 0;
            for (int slot = 0; slot < inventory.getSlots(); slot++) {
                var stack = inventory.getStackInSlot(slot);
                helper.assertTrue(stack.isEmpty() || stack.is(item), "Expected " + item + " in " + hatch.getBlockPos());
                count += stack.getCount();
            }
            helper.assertValueEqual(count, expected, "Total " + item + " at " + hatch.getBlockPos());
        }

        private void reloadAndReplace() {
            var registries = level.registryAccess();
            var original = factory();
            var saved = original.saveWithoutMetadata(registries);
            helper.assertValueEqual(saved.getInt("mmcece_factory_schema"), 8, "Factory schema");
            var thread = saved.getList("threads", Tag.TAG_COMPOUND).getCompound(0);
            helper.assertTrue(
                    thread.getInt("parallel_intent") == 2 && thread.getInt("parallel_limit") == 1 && thread.contains("upgrade_active", Tag.TAG_BYTE) && !thread.getBoolean("upgrade_active"),
                    "Save conflated player intent with the identity snapshot");
            var state = original.getBlockState();
            level.removeBlock(pos, false);
            level.setBlockAndUpdate(pos, state);
            helper.assertTrue(factory() != original, "Reload reused the original controller");
            factory().loadWithComponents(saved.copy(), registries);
            checkRestored(saved);

            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            player.setYRot(0);
            player.setXRot(0);
            helper.assertTrue(level.destroyBlock(pos, true), "Failed to break the loaded factory");
            var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1));
            helper.assertValueEqual(drops.size(), 1, "Factory drops");
            var drop = drops.getFirst();
            drop.setNoPickUpDelay();
            drop.playerTouch(player);
            var stack = player.getMainHandItem();
            helper.assertTrue(drop.isRemoved() && !stack.isEmpty(), "Failed to pick up the factory");
            var carried = ItemStack.parse(registries, stack.save(registries)).orElseThrow();
            var packed = carried.get(DataComponents.BLOCK_ENTITY_DATA).copyTag();
            var portable = FactoryPortableData.resolve(level, carried, packed);
            helper.assertTrue(portable != null, "Failed to resolve the factory drop");
            checkSavedFields(saved, portable);
            player.setItemInHand(InteractionHand.MAIN_HAND, carried);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
            var context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, carried, hit);
            helper.assertTrue(
                    ((BlockItem) carried.getItem()).place(context).consumesAction() && player.getMainHandItem().isEmpty(),
                    "Factory placement failed or duplicated the carried item");
            checkRestored(saved);
        }

        private void checkRestored(CompoundTag expected) {
            var factory = factory();
            helper.assertTrue(
                    factory.persistentStateValid() && factory.runState().rejectedRunCount() == 0,
                    "Rejected the restored factory or its paid runs");
            checkSavedFields(expected, factory.saveWithoutMetadata(level.registryAccess()));
            checkPaid(2, 1);
        }

        private void checkSavedFields(CompoundTag expected, CompoundTag actual) {
            for (String key : List.of("mmcece_factory_schema", "upgrade_sources_managed", "threads", "runs")) {
                helper.assertValueEqual(actual.get(key), expected.get(key), "Factory round trip changed " + key);
            }
        }
    }
}
