package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.component.BlockEntityVisualState;
import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.menu.hatch.HatchAutoIoMenu;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.energy.EnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.mojang.authlib.GameProfile;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BiFunction;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.restoreEnergy;
import static com.lw.modularmachine.gametest.HatchStorageFixtures.setChemical;
import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

@GameTestHolder("mmcece_port_auto_io")
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = "mmcece")
public final class HatchAutoTransferGameTests {

    private record Battery(Direction side, EnergyStorage energy) {}

    // Only barrels explicitly placed by the FE test expose this capability.
    private static final Map<BarrelBlockEntity, Battery> BATTERIES = new WeakHashMap<>();

    @SubscribeEvent
    public static void registerTestEnergy(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, BlockEntityType.BARREL, (barrel, side) -> {
            var battery = BATTERIES.get(barrel);
            return battery != null && battery.side() == side ? battery.energy() : null;
        });
    }

    @GameTest(template = "empty16")
    public static void worldAndMenuUseTheSameOffhandContainerAndDetachedStatus(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var hatch = hatch(helper, pos, HatchKind.FLUID_INPUT);
        var player = FakePlayerFactory.get(level, new GameProfile(new UUID(0, 0xAC714), "port_bucket"));
        var hand = InteractionHand.OFF_HAND;
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(pos.getX() + 0.5, pos.getY() - 1, pos.getZ() - 2);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
        player.setItemInHand(hand, new ItemStack(Items.WATER_BUCKET));
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false);
        try {
            player.setShiftKeyDown(true);
            hatch.getBlockState().useItemOn(player.getItemInHand(hand), level, player, hand, hit);
            helper.assertTrue(hatch.resources().fluidTank().isEmpty(), "Sneaking emptied the container");
            player.setShiftKeyDown(false);
            player.gameMode.useItemOn(player, level, player.getItemInHand(hand), hand, hit);
            var snapshot = MachinePayloads.resourceStatus(hatch);
            helper.assertTrue(snapshot.amount() == 1000 && player.getItemInHand(hand).is(Items.BUCKET), "World action did not empty one bucket");
            snapshot.fluid().setAmount(7);
            var menu = (MachineResourceMenu) hatch.createMenu(3, player.getInventory(), player);
            player.containerMenu = menu;
            helper.assertTrue(menu.interact(player, hand) && player.getItemInHand(hand).is(Items.WATER_BUCKET), "Menu did not refill offhand");
            helper.assertTrue(hatch.resources().fluidTank().isEmpty() && snapshot.fluid().getAmount() == 1000, "Snapshot aliases live storage");
            helper.assertFalse(menu.interact(player, InteractionHand.MAIN_HAND), "Stick transferred fluid");
            helper.assertTrue(player.getMainHandItem().is(Items.STICK) && hatch.resources().fluidTank().isEmpty(), "Rejected transfer changed resources");
        } finally {
            player.setShiftKeyDown(false);
            player.containerMenu = player.inventoryMenu;
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void movingInventoryDoesNotScatterDrops(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var hatch = hatch(helper, pos, HatchKind.ITEM_OUTPUT);
        hatch.resources().inventory().setStackInSlot(0, new ItemStack(Items.EMERALD, 4));
        hatch.getBlockState().onRemove(level, pos, Blocks.AIR.defaultBlockState(), true);
        helper.assertValueEqual(hatch.resources().inventory().getStackInSlot(0).getCount(), 4, "Movement drained the old inventory");
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1)).isEmpty(), "Moving block scattered items");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void replacementDropsCommittedInventoryOnceAndRetainsTintInSave(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var hatch = hatch(helper, pos, HatchKind.ITEM_INPUT);
        hatch.setMachineColor(0xAB112233);
        var data = hatch.saveWithoutMetadata(level.registryAccess());
        helper.assertTrue(data.getInt(MachineColorable.COLOR_TAG) == 0x112233 && !(hatch.machineTint() instanceof BlockEntityVisualState), "Wrong tint or exposed restore");
        hatch.resources().inventory().setStackInSlot(0, new ItemStack(Items.EMERALD, 7));
        var state = hatch.getBlockState();
        state.onRemove(level, pos, state, false);
        helper.assertValueEqual(hatch.resources().inventory().getStackInSlot(0).getCount(), 7, "Same block inventory");
        level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        hatch.dropContents(stack -> helper.fail("Detached hatch dropped twice"));
        int dropped = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1)).stream()
                .map(ItemEntity::getItem).filter(stack -> stack.is(Items.EMERALD)).mapToInt(ItemStack::getCount).sum();
        helper.assertValueEqual(dropped, 7, "Actual removal drops");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 220)
    public static void itemHatchesPullAndPushOnSelectedFaces(GameTestHelper helper) {
        checkPair(helper, HatchKind.ITEM_OUTPUT, HatchKind.ITEM_INPUT);
    }

    @GameTest(template = "empty16")
    public static void fluidHatchesPullAndPushOnSelectedFaces(GameTestHelper helper) {
        checkPair(helper, HatchKind.FLUID_OUTPUT, HatchKind.FLUID_INPUT);
    }

    @GameTest(template = "empty16")
    public static void chemicalHatchesPullAndPushOnSelectedFaces(GameTestHelper helper) {
        if (Mods.MEKANISM.isLoaded()) {
            checkPair(helper, HatchKind.CHEMICAL_OUTPUT, HatchKind.CHEMICAL_INPUT);
        } else {
            helper.succeed();
        }
    }

    private static void checkPair(GameTestHelper helper, HatchKind sourceKind, HatchKind targetKind) {
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = hatch(helper, pos, sourceKind);
        var target = hatch(helper, pos.east(), targetKind);
        int expected = sourceKind == HatchKind.ITEM_OUTPUT ? 63 : 0;
        helper.assertValueEqual(source.resources().configuration().autoIoMask(), expected, "Default output faces");
        helper.assertValueEqual(target.resources().configuration().autoIoMask(), expected, "Default input faces");
        source.resources().configuration().setAutoIoEnabled(Direction.EAST, false);
        target.resources().configuration().setAutoIoEnabled(Direction.WEST, false);
        target.resources().configuration().setAutoIoEnabled(Direction.EAST, true);
        seed(source);
        helper.startSequence().thenExecuteAfter(12, () -> {
            helper.assertTrue(amount(target) == 0 && amount(source) == 17, "Unselected face transferred");
            target.resources().configuration().setAutoIoEnabled(Direction.WEST, true);
        }).thenWaitUntil(() -> helper.assertTrue(amount(target) == 17 && amount(source) == 0, "Waiting for input pull"))
                .thenExecute(() -> {
                    target.resources().configuration().setAutoIoEnabled(Direction.WEST, false);
                    seed(source);
                }).thenExecuteAfter(12, () -> {
                    helper.assertTrue(amount(target) == 17 && amount(source) == 17, "Disabled face kept pulling");
                    source.resources().configuration().setAutoIoEnabled(Direction.EAST, true);
                })
                .thenWaitUntil(() -> helper.assertTrue(amount(target) == 34 && amount(source) == 0, "Waiting for output push"))
                .thenSucceed();
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, BlockPos pos, HatchKind kind) {
        helper.getLevel()
                .setBlockAndUpdate(pos, MachineRegistries.HATCHES.get(kind.path() + "_normal").get().defaultBlockState());
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(pos);
    }

    static MachineHatchBlockEntity configuredItemBus(GameTestHelper helper, BlockPos pos, HatchKind kind, String tier, int slots) {
        return configuredItemBus(helper, pos, kind, tier, slots, null);
    }

    static MachineHatchBlockEntity configuredItemBus(GameTestHelper helper, BlockPos pos, HatchKind kind, String tier, int slots, @Nullable BiFunction<BlockPos, BlockState, MachineHatchBlockEntity> replacement) {
        var level = helper.getLevel();
        var setting = (kind.isInput() ? MachineConfig.ITEM_INPUT_BUS_SLOTS : MachineConfig.ITEM_OUTPUT_BUS_SLOTS).get(tier);
        int effective = setting.get();
        int configured = setting.getRaw();
        try {
            setting.set(slots);
            setting.clearCache();
            var state = MachineRegistries.HATCHES.get(kind.path() + "_" + tier).get().defaultBlockState();
            level.setBlockAndUpdate(pos, state);
            if (replacement != null) {
                level.removeBlockEntity(pos);
                level.setBlockEntity(replacement.apply(pos, state));
            }
            var bus = (MachineHatchBlockEntity) level.getBlockEntity(pos);
            helper.assertTrue(
                    bus.resources().inventory().writableSlots() == slots && bus.resources().inventory().getSlots() == slots,
                    "Expected " + slots + " writable slots");
            return bus;
        } finally {
            // Preserve both the active value and a possible pending world-restart change.
            setting.set(effective);
            setting.clearCache();
            setting.get();
            setting.set(configured);
        }
    }

    @GameTest(template = "empty16")
    public static void itemInputPullsNineStacksFromChestInOneTick(GameTestHelper helper) {
        checkChestBatch(helper, HatchKind.ITEM_INPUT);
    }

    @GameTest(template = "empty16")
    public static void itemOutputPushesNineStacksToChestInOneTick(GameTestHelper helper) {
        checkChestBatch(helper, HatchKind.ITEM_OUTPUT);
    }

    private static void checkChestBatch(GameTestHelper helper, HatchKind kind) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var bus = configuredItemBus(helper, pos, kind, "reinforced", 9);
        level.setBlockAndUpdate(pos.below(), Blocks.CHEST.defaultBlockState());
        var chest = (ChestBlockEntity) level.getBlockEntity(pos.below());
        for (int i = 0; i < 9; i++) {
            var stack = new ItemStack(Items.DIAMOND, 64);
            if (kind.isInput()) {
                chest.setItem(i, stack);
            } else {
                bus.resources().inventory().setStackInSlot(i, stack);
            }
        }
        bus.resources().autoTransfer().tick(level, bus);
        for (int i = 0; i < 9; i++) {
            var received = kind.isInput() ? bus.resources().inventory().getStackInSlot(i) : chest.getItem(i);
            var spent = kind.isInput() ? chest.getItem(i) : bus.resources().inventory().getStackInSlot(i);
            helper.assertTrue(
                    received.is(Items.DIAMOND) && received.getCount() == 64 && spent.isEmpty(),
                    "First working tick should move a full stack from source slot " + i);
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 430)
    public static void itemBusRampsFromSixtyIdleTicksToFiveBusyTicks(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var bus = configuredItemBus(helper, pos, HatchKind.ITEM_INPUT, "normal", 1);
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        var barrel = (BarrelBlockEntity) level.getBlockEntity(pos.east());
        bus.resources().autoTransfer().tick(level, bus);
        barrel.setItem(0, new ItemStack(Items.DIAMOND));
        var sequence = helper.startSequence();
        for (int delivery = 1; delivery <= 13; delivery++) {
            int delivered = delivery;
            int interval = Math.max(5, 60 - 5 * (delivery - 1));
            sequence.thenExecuteAfter(interval - 1, () -> {
                bus.resources().autoTransfer().tick(level, bus);
                helper.assertValueEqual(amount(bus), (long) delivered - 1, "Transfer ran during cooldown");
            }).thenExecuteAfter(1, () -> {
                bus.resources().autoTransfer().tick(level, bus);
                helper.assertValueEqual(amount(bus), (long) delivered, "Delivery at interval " + interval);
                helper.assertTrue(barrel.getItem(0).isEmpty(), "Transferred item left in barrel");
                barrel.setItem(0, new ItemStack(Items.DIAMOND));
            });
        }
        sequence.thenSucceed();
    }

    private static void seed(MachineHatchBlockEntity source) {
        switch (source.resources().kind()) {
            case ITEM_OUTPUT -> source.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 17));
            case FLUID_OUTPUT -> setFluid(source.resources(), new FluidStack(Fluids.WATER, 17));
            case CHEMICAL_OUTPUT -> setChemical(source.resources(), new ChemicalStackData(ResourceLocation.parse("mekanism:oxygen"), 17));
            default -> throw new AssertionError(source.resources().kind());
        }
    }

    private static long amount(MachineHatchBlockEntity hatch) {
        return switch (hatch.resources().kind()) {
            case ITEM_INPUT, ITEM_OUTPUT -> {
                int total = 0;
                for (int i = 0; i < hatch.resources().inventory().getSlots(); i++) {
                    var stack = hatch.resources().inventory().getStackInSlot(i);
                    if (!stack.isEmpty() && !stack.is(Items.DIAMOND)) {
                        throw new AssertionError("Wrong item");
                    }
                    total += stack.getCount();
                }
                yield total;
            }
            case FLUID_INPUT, FLUID_OUTPUT -> hatch.resources().fluidTank().getFluidAmount();
            case CHEMICAL_INPUT, CHEMICAL_OUTPUT -> hatch.resources().chemicalTank().getAmount();
            default -> throw new AssertionError(hatch.resources().kind());
        };
    }

    @GameTest(template = "empty16")
    public static void faceSettingsSurviveBlockEntityReplacement(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = hatch(helper, pos, HatchKind.ITEM_INPUT);
        source.resources().configuration().setAutoIoMask((1 << Direction.UP.get3DDataValue()) | (1 << Direction.WEST.get3DDataValue()));
        var saved = source.saveWithoutMetadata(level.registryAccess());
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        var restored = hatch(helper, pos, HatchKind.ITEM_INPUT);
        restored.loadWithComponents(saved, level.registryAccess());
        for (var face : Direction.values()) {
            helper.assertValueEqual(
                    restored.resources().configuration().autoIoEnabled(face),
                    face == Direction.UP || face == Direction.WEST,
                    face.getName());
        }
        restored.resources().configuration().setAutoIoMask(0);
        var allOff = restored.saveWithoutMetadata(level.registryAccess());
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        var disabled = hatch(helper, pos, HatchKind.ITEM_INPUT);
        disabled.loadWithComponents(allOff, level.registryAccess());
        helper.assertValueEqual(
                disabled.resources().configuration().autoIoMask(),
                0,
                "Explicit all-off setting after reload");
        allOff.getCompound("mmcece").remove("auto_io_faces");
        disabled.loadWithComponents(allOff, level.registryAccess());
        helper.assertValueEqual(
                disabled.resources().configuration().autoIoMask(),
                0,
                "Legacy item bus saved without face settings");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void rejectedHatchDataSurvivesReload(GameTestHelper helper) {
        var future = new CompoundTag();
        future.putInt("schema", 999);
        future.putString("payload", "preserve");
        checkRejectedHatchData(helper, future);
        var negative = future.copy();
        negative.putInt("schema", -1);
        checkRejectedHatchData(helper, negative);
        var invalidType = future.copy();
        invalidType.putString("schema", "0");
        checkRejectedHatchData(helper, invalidType);
        checkRejectedHatchData(helper, StringTag.valueOf("wrong-type"));
        helper.succeed();
    }

    private static void checkRejectedHatchData(GameTestHelper helper, Tag original) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var player = FakePlayerFactory.get(level, new GameProfile(new UUID(0, 0xAC711), "port_restore"));
        var saved = new CompoundTag();
        saved.put("mmcece", original.copy());
        for (int pass = 1; pass <= 2; pass++) {
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            var hatch = hatch(helper, pos, HatchKind.ITEM_INPUT);
            hatch.loadWithComponents(saved, level.registryAccess());
            helper.assertFalse(hatch.resources().schemaSupported(), "Rejected data accepted on load " + pass);
            helper.assertTrue(hatch.createMenu(1, player.getInventory(), player) == null, "Rejected port opened a menu");
            helper.assertTrue(
                    level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP) == null,
                    "Rejected port exposed its inventory");
            saved = hatch.saveWithoutMetadata(level.registryAccess());
            helper.assertValueEqual(saved.get("mmcece"), original, "Rejected port data changed on save " + pass);
        }
    }

    @GameTest(template = "empty16")
    public static void itemMenuMergePublishesLiveCountChanges(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var hatch = hatch(helper, pos, HatchKind.ITEM_INPUT);
        var player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(new UUID(0, 0xAC712), "port_merge"));
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 1.5);
        var inventory = hatch.resources().inventory();
        inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 10));
        var menu = hatch.createMenu(1, player.getInventory(), player);
        long revision = hatch.resources().resourceRevision();
        inventory.getStackInSlot(0).shrink(1);
        hatch.resources().itemCapability().getStackInSlot(0).shrink(1);
        helper.assertValueEqual(inventory.getStackInSlot(0).getCount(), 10, "Snapshot edits changed the port");
        player.getInventory().setItem(9, new ItemStack(Items.IRON_INGOT, 3));
        menu.quickMoveStack(player, inventory.getSlots());
        helper.assertTrue(player.getInventory().getItem(9).isEmpty(), "Shift-click left items in the player slot");
        helper.assertValueEqual(inventory.getStackInSlot(0).getCount(), 13, "Menu merge lost items");
        helper.assertTrue(hatch.resources().resourceRevision() > revision, "Menu merge did not advance the revision");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void menuActionsArePerFaceAndRequireTheCurrentReachableHatch(GameTestHelper helper) {
        var level = helper.getLevel();
        var player = FakePlayerFactory.get(level, new GameProfile(new UUID(0, 0xAC710), "port_faces"));
        player.setGameMode(GameType.SURVIVAL);
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        try {
            for (var kind : new HatchKind[] { HatchKind.ITEM_INPUT, HatchKind.FLUID_OUTPUT, HatchKind.ENERGY_INPUT }) {
                var hatch = hatch(helper, pos, kind);
                player.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 1.5);
                var menu = hatch.createMenu(2, player.getInventory(), player);
                player.containerMenu = menu;
                var settings = (HatchAutoIoMenu) menu;
                int eastOn = HatchAutoIoMenu.button(Direction.EAST, true, 1);
                int upOn = HatchAutoIoMenu.button(Direction.UP, true, 2);
                int eastOff = HatchAutoIoMenu.button(Direction.EAST, false, 3);
                if (kind == HatchKind.ENERGY_INPUT) {
                    helper.assertFalse(settings.mayEditAutoIo(), "Energy menu advertised editable faces");
                    helper.assertFalse(menu.clickMenuButton(player, eastOff), "Energy menu accepted configurable I/O");
                    helper.assertTrue(settings.autoIoEnabled(Direction.EAST), "Rejected action changed energy I/O");
                    continue;
                }
                helper.assertTrue(settings.mayEditAutoIo(), "Survival player cannot edit");
                helper.assertTrue(
                        menu.clickMenuButton(player, eastOn) && menu.clickMenuButton(player, eastOn) && menu.clickMenuButton(player, upOn),
                        "Valid and repeated face commands should succeed");
                helper.assertTrue(
                        settings.autoIoEnabled(Direction.EAST) && settings.autoIoEnabled(Direction.UP),
                        "Face commands interfered with one another");
                helper.assertTrue(
                        menu.clickMenuButton(player, eastOff) && menu.clickMenuButton(player, eastOff) && !settings.autoIoEnabled(Direction.EAST) && settings.autoIoEnabled(Direction.UP),
                        "Duplicate disable toggled a face");
                helper.assertValueEqual(settings.autoIoAcknowledgement(), 3, "Duplicate packet changed the acknowledgement");
                player.setGameMode(GameType.ADVENTURE);
                helper.assertFalse(settings.mayEditAutoIo(), "Adventure player sees editable face settings");
                helper.assertFalse(
                        menu.clickMenuButton(player, HatchAutoIoMenu.button(Direction.EAST, true, 4)),
                        "Read-only face edit was accepted");
                helper.assertValueEqual(settings.autoIoAcknowledgement(), 4, "Rejected edit did not echo the request sequence");
                helper.assertFalse(settings.autoIoEnabled(Direction.EAST), "Read-only request changed a face");
                player.setGameMode(GameType.SURVIVAL);
                helper.assertTrue(settings.mayEditAutoIo(), "Permission was not restored in the open menu");
                player.setPos(pos.getX() + 20.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                helper.assertFalse(menu.clickMenuButton(player, eastOn), "Distant player changed face settings");
                player.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 1.5);
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                var replacement = hatch(helper, pos, kind);
                helper.assertFalse(menu.clickMenuButton(player, eastOn), "Stale menu changed a replacement port");
                helper.assertTrue(
                        replacement.resources().configuration().autoIoMask() == (kind == HatchKind.ITEM_INPUT ? 63 : 0) && !settings.autoIoEnabled(Direction.EAST),
                        "Rejected commands modified face settings");
            }
        } finally {
            player.containerMenu = player.inventoryMenu;
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void networkItemHatchDoesNotPullAdjacentInventory(GameTestHelper helper) {
        if (!Mods.AE2.isLoaded()) {
            helper.succeed();
            return;
        }
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        level.setBlockAndUpdate(pos, MachineRegistries.NETWORK_HATCHES.get("me_item_input_bus").get().defaultBlockState());
        var network = (ResourceHatchHost) level.getBlockEntity(pos);
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        var barrel = (BarrelBlockEntity) level.getBlockEntity(pos.east());
        barrel.setItem(0, new ItemStack(Items.DIAMOND, 17));
        helper.assertFalse(
                network.resources().configuration().setAutoIoEnabled(Direction.EAST, true),
                "Network bus accepted ordinary-port setting");
        helper.startSequence().thenExecuteAfter(20, () -> {
            helper.assertTrue(
                    network.resources().configuration().autoIoMask() == 0 && barrel.getItem(0).getCount() == 17,
                    "Network bus pulled from barrel");
        }).thenSucceed();
    }

    @GameTest(template = "empty16")
    public static void energyTransfersShareThePassiveCapabilityTickLimit(GameTestHelper helper) {
        var level = helper.getLevel();
        int offset = 0;
        for (var kind : new HatchKind[] { HatchKind.ENERGY_INPUT, HatchKind.ENERGY_OUTPUT }) {
            var pos = helper.absolutePos(new BlockPos(4 + offset, 4, 4));
            offset += 5;
            var hatch = hatch(helper, pos, kind);
            int limit = Math.toIntExact(hatch.resources().energy().transferLimit());
            if (!kind.isInput()) {
                restoreEnergy(hatch, limit * 2L);
            }
            var peer = new EnergyStorage(limit, limit, limit, kind.isInput() ? limit : 0);
            level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
            var barrel = (BarrelBlockEntity) level.getBlockEntity(pos.east());
            BATTERIES.put(barrel, new Battery(Direction.WEST, peer));
            level.invalidateCapabilities(pos.east());
            var passive = level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.DOWN);
            int first = kind.isInput() ? passive.receiveEnergy(limit - 1, false) : passive.extractEnergy(limit - 1, false);
            helper.assertValueEqual(first, limit - 1, "Passive transfer must consume the tick allowance");
            hatch.resources().autoTransfer().tick(level, hatch);
            helper.assertValueEqual(
                    peer.getEnergyStored(),
                    kind.isInput() ? limit - 1 : 1,
                    "Active transfer used the remaining FE");
            helper.assertValueEqual(
                    hatch.resources().energy().stored(),
                    (long) limit,
                    "Passive and active transfers total the port's limit");
            hatch.resources().autoTransfer().tick(level, hatch);
            int last = kind.isInput() ? passive.receiveEnergy(1, false) : passive.extractEnergy(1, false);
            helper.assertValueEqual(last, 0, "Exhausted port accepted another passive transfer");
            helper.assertValueEqual(
                    hatch.resources().energy().stored(),
                    (long) limit,
                    "Exhausted port repeated the active transfer");
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void energyHatchesActivelyUseAllSixOppositeCapabilities(GameTestHelper helper) {
        var level = helper.getLevel();
        var input = hatch(helper, helper.absolutePos(new BlockPos(4, 4, 4)), HatchKind.ENERGY_INPUT);
        var output = hatch(helper, helper.absolutePos(new BlockPos(10, 4, 4)), HatchKind.ENERGY_OUTPUT);
        restoreEnergy(output, 48);
        for (var hatch : new MachineHatchBlockEntity[] { input, output }) {
            for (var face : Direction.values()) {
                helper.assertTrue(
                        hatch.resources().configuration().autoIoEnabled(face) && !hatch.resources().configuration().setAutoIoEnabled(face, false),
                        "Fixed energy face " + face);
                var neighbor = hatch.getBlockPos().relative(face);
                level.setBlockAndUpdate(neighbor, Blocks.BARREL.defaultBlockState());
                var barrel = (BarrelBlockEntity) level.getBlockEntity(neighbor);
                var energy = hatch == input ? new EnergyStorage(8, 0, 8, 8) : new EnergyStorage(8, 8, 0);
                BATTERIES.put(barrel, new Battery(face.getOpposite(), energy));
                level.invalidateCapabilities(neighbor);
            }
        }
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(
                    input.resources().energy().stored() == 48 && output.resources().energy().stored() == 0,
                    "Waiting for active FE transfers");
            for (var face : Direction.values()) {
                for (var hatch : new MachineHatchBlockEntity[] { input, output }) {
                    var barrel = level.getBlockEntity(hatch.getBlockPos().relative(face));
                    helper.assertValueEqual(
                            BATTERIES.get(barrel).energy().getEnergyStored(),
                            hatch == input ? 0 : 8,
                            face.getName());
                }
            }
        }).thenSucceed();
    }
}
