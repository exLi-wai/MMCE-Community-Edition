package com.lw.modularmachine.gametest;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ResultCode;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemStackHandler;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.lw.modularmachine.gametest.ExternalHatchGameTestAddon.requireRegisteredHatches;

@GameTestHolder("mmcece_external_port")
@PrefixGameTestTemplate(false)
public final class ExternalHatchMenuGameTest {

    @GameTest(template = "empty16")
    public static void customGaugesSendOnlyAfterTheirMenuBecomesCurrent(GameTestHelper helper) {
        var level = helper.getLevel();
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "custom_gauges"), false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        // FakePlayer skips openMenu entirely. Keep the real container lifecycle and capture only the outgoing packets.
        record Sent(AbstractContainerMenu current, ClientboundCustomPayloadPacket packet) {}
        var sent = new ArrayList<Sent>();
        var open = ResourceLocation.parse("neoforge:advanced_open_screen");
        var kinds = List.of(HatchKind.FLUID_INPUT, HatchKind.ENERGY_INPUT, HatchKind.CHEMICAL_INPUT);
        var gauges = requireRegisteredHatches().singleGauges();
        helper.assertValueEqual(gauges.size(), kinds.size(), "Missing single gauges");
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        try {
            new ServerGamePacketListenerImpl(level.getServer(), connection, player, cookie) {

                @Override
                public void send(Packet<?> packet) {
                    if (packet instanceof ClientboundCustomPayloadPacket custom) {
                        sent.add(new Sent(player.containerMenu, custom));
                    }
                }
            };
            player.setGameMode(GameType.SURVIVAL);
            for (int index = 0; index < gauges.size(); index++) {
                var pos = helper.absolutePos(new BlockPos(4 + index, 4, 4));
                level.setBlockAndUpdate(pos, gauges.get(index).get().defaultBlockState());
                player.setPos(pos.getCenter());
                var hatch = (MachineHatchBlockEntity) level.getBlockEntity(pos);
                var previous = player.containerMenu;
                sent.clear();
                hatch.openMenu(player);
                helper.assertFalse(sent.isEmpty(), "Missing screen open packet");
                helper.assertValueEqual(sent.getFirst().packet().payload().type().id(), open, "Expected the screen to open first");
                var menu = (MachineResourceMenu) player.containerMenu;
                helper.assertTrue(menu.hatch() == hatch && menu.stillValid(player), "Wrong resource menu");
                if (previous instanceof MachineResourceMenu old) {
                    helper.assertTrue(old.stillValid(player) && old.status() == null, "Old menu still shows its snapshot");
                }
                // KubeJS may already have triggered a first broadcast by adding a listener after installation.
                menu.broadcastChanges();
                helper.assertValueEqual(sent.size(), 2, "Expected exactly one initial resource status");
                helper.assertTrue(sent.getLast().current() == menu, "Status sent before menu installation");
                var snapshot = decodeResourceStatus(helper, sent.getLast().packet());
                menu.broadcastChanges();
                helper.assertValueEqual(sent.size(), 2, "Unchanged status sent again");
                helper.assertValueEqual(snapshot.position(), pos, "Wrong resource position");
                helper.assertValueEqual(snapshot.kind(), kinds.get(index), "Wrong resource kind");
                helper.assertValueEqual(snapshot.tier(), "g".repeat(32), "Custom tier was truncated");
                helper.assertValueEqual(snapshot.capacity(), 1000L, "Wrong custom capacity");
                menu.acceptStatus(snapshot);
                helper.assertTrue(menu.status() == snapshot, "Current menu rejected its snapshot");
            }
        } finally {
            try {
                player.doCloseContainer();
                player.getTextFilter().leave();
            } finally {
                channel.finishAndReleaseAll();
            }
        }
        helper.succeed();
    }

    private static MachinePayloads.ResourceHatchStatusPayload decodeResourceStatus(GameTestHelper helper, ClientboundCustomPayloadPacket packet) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        try {
            ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC.encode(buffer, packet);
            helper.assertValueEqual(buffer.readResourceLocation(), ResourceLocation.parse("mmcece:machine_transport"), "Unexpected transport");
            helper.assertValueEqual(buffer.readResourceLocation(), MachinePayloads.RESOURCE_STATUS_ID, "Unexpected message");
            helper.assertValueEqual(buffer.readUtf(32), "1", "Unexpected resource protocol");
            helper.assertFalse(buffer.readBoolean(), "Resource status must be required");
            helper.assertValueEqual(buffer.readInt(), buffer.readableBytes(), "Wrong envelope length");
            var snapshot = MachinePayloads.RESOURCE_STATUS_CODEC.decode(buffer);
            helper.assertFalse(buffer.isReadable(), "Trailing resource data");
            return snapshot;
        } finally {
            buffer.release();
        }
    }

    @GameTest(template = "empty16")
    public static void faceEditsOnlyChangeTheTargetAndRejectStaleRevisions(GameTestHelper helper) {
        var player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(new UUID(0, 0xA041), "mixed_faces"));
        player.setGameMode(GameType.SURVIVAL);
        var hatch = place(helper, player, requireRegisteredHatches().mixedHatch().get());
        var items = hatch.resources("items").configuration();
        var water = hatch.resources("water").configuration();
        long itemsRevision = items.autoIoRevision();
        long waterRevision = water.autoIoRevision();
        var plan = HatchItemSlots.capture(hatch).plan();
        var server = HatchMenuModules.combined(1, plan, hatch, player);
        var client = HatchMenuModules.view(plan, hatch.definition());
        client.accept(server.open());
        long tick = helper.getLevel().getGameTime();
        server.broadcast(tick, client::accept);
        var index = client.descriptors().stream().filter(d -> d.instanceId().equals("io_water")).findFirst().orElseThrow().moduleIndex();
        var on = HatchMenuModules.AUTO_IO.encodeAction(HatchMenuModules.SET_FACE, new HatchMenuModules.SetFace(Direction.SOUTH, true));
        var off = HatchMenuModules.AUTO_IO.encodeAction(HatchMenuModules.SET_FACE, new HatchMenuModules.SetFace(Direction.SOUTH, false));
        var result = server.apply(client.request(index, HatchMenuModules.SET_FACE, on), tick);
        helper.assertValueEqual(result.code(), ResultCode.OK, "First water edit");
        client.accept(result);
        // The second request has a new sequence but precedes the updated state.
        var stale = server.apply(client.request(index, HatchMenuModules.SET_FACE, off), tick);
        helper.assertValueEqual(stale.code(), ResultCode.CONFLICT, "Stale edit must not disable the face");
        client.accept(stale);
        server.broadcast(tick, client::accept);
        helper.assertTrue(water.autoIoEnabled(Direction.SOUTH) && water.autoIoRevision() == waterRevision + 1, "Wrong water state");
        helper.assertTrue(items.autoIoRevision() == itemsRevision && items.autoIoMask() == 63, "Sibling input changed");
        helper.assertValueEqual(client.integer("io_water.mask"), 1 << Direction.SOUTH.get3DDataValue(), "Missing corrected mask");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void invalidInputSchemaBlocksGroupEditsUntilAValidRestore(GameTestHelper helper) {
        var level = helper.getLevel();
        var registries = level.registryAccess();
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        level.setBlockAndUpdate(pos, requireRegisteredHatches().mixedHatch().get().defaultBlockState());
        var hatch = (MachineHatchBlockEntity) level.getBlockEntity(pos);
        var group = hatch.inputGroup();
        helper.assertTrue(group.configureInputGroup(3, group.revision()), "Could not configure the initial group");
        var items = hatch.resources("items");
        items.inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 9));
        var valid = hatch.saveWithoutMetadata(registries);
        var saved = valid.copy();
        var water = saved.getCompound("mmcece_water");
        water.putString("schema", "0");
        water.putString("unknown", "retain");
        var original = water.copy();
        for (int pass = 0; pass < 2; pass++) {
            hatch.loadWithComponents(saved, registries);
            helper.assertFalse(hatch.resources("water").schemaSupported(), "Invalid water schema was accepted");
            helper.assertTrue(items.schemaSupported() && items.inventory().getStackInSlot(0).getCount() == 9, "Sibling input changed");
            long revision = group.revision();
            long itemRevision = items.resourceRevision();
            helper.assertFalse(group.configureInputGroup(8, revision), "Invalid input allowed group edit");
            helper.assertTrue(group.number() == 3 && group.revision() == revision && items.resourceRevision() == itemRevision, "Rejected edit mutated state");
            saved = hatch.saveWithoutMetadata(registries);
            helper.assertValueEqual(saved.getCompound("mmcece_water"), original, "Rejected data changed on save");
        }
        hatch.loadWithComponents(valid, registries);
        helper.assertTrue(hatch.resources("water").schemaSupported() && group.configureInputGroup(8, group.revision()), "Valid restore did not enable edits");
        helper.assertValueEqual(group.number(), 8, "Restored group number");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void retainedStockIsExtractOnlyInSingleAndDuplexMenus(GameTestHelper helper) {
        var player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(new UUID(0, 0xA091), "hatch_tail"));
        player.setGameMode(GameType.SURVIVAL);
        try {
            var single = place(helper, player, MachineRegistries.HATCHES.get("item_input_bus_normal").get());
            checkRetainedStock(helper, player, single, "main");
            var duplex = place(helper, player, requireRegisteredHatches().duplexBus().get());
            checkRetainedStock(helper, player, duplex, "in");
        } finally {
            player.containerMenu = player.inventoryMenu;
            player.getInventory().clearContent();
        }
        helper.succeed();
    }

    private static void checkRetainedStock(GameTestHelper helper, ServerPlayer player, MachineHatchBlockEntity hatch, String channel) {
        var registries = helper.getLevel().registryAccess();
        var inventory = player.getInventory();
        inventory.clearContent();
        var old = open(hatch, player);
        var input = hatch.resources(channel);
        int tail = input.inventory().writableSlots();
        var previous = new ItemStackHandler(tail + 1);
        for (int slot = 0; slot < tail; slot++) {
            previous.setStackInSlot(slot, new ItemStack(Items.STONE, 64));
        }
        previous.setStackInSlot(tail, new ItemStack(Items.DIAMOND, 5));
        var saved = hatch.saveWithoutMetadata(registries);
        saved.getCompound(input.items().nbtKey()).put("items", previous.serializeNBT(registries));
        hatch.loadWithComponents(saved, registries);
        helper.assertFalse(old.stillValid(player), "Reload left the old slot layout active");
        helper.assertTrue(old.quickMoveStack(player, 0).isEmpty(), "Old menu could take new stock");

        var menu = open(hatch, player);
        helper.assertTrue(menu.stillValid(player) && !menu.legacyLayout(), "Expected a live non-classic layout");
        if (hatch.definition().hasSingleChannel()) {
            menu.scrollTo(menu.maximumScrollRow());
        } else {
            var output = hatch.resources("out").inventory();
            output.setStackInSlot(0, new ItemStack(Items.COAL, 3));
            int firstOutput = tail + 1;
            helper.assertFalse(menu.getSlot(firstOutput).mayPlace(new ItemStack(Items.COAL)), "Output accepted insertion");
            helper.assertValueEqual(menu.quickMoveStack(player, firstOutput).getCount(), 3, "Wrong output offset");
            helper.assertTrue(output.getStackInSlot(0).isEmpty() && inventory.countItem(Items.COAL) == 3, "Output transfer changed the total");
            menu.setCarried(new ItemStack(Items.COAL, 2));
            menu.clicked(firstOutput, 0, ClickType.PICKUP, player);
            helper.assertTrue(output.getStackInSlot(0).isEmpty() && menu.getCarried().getCount() == 2, "Click inserted into an empty output");
            menu.setCarried(ItemStack.EMPTY);
        }
        var spare = new ItemStack(Items.DIAMOND, 2);
        inventory.setItem(9, spare);
        helper.assertFalse(menu.getSlot(tail).mayPlace(spare), "Tail permits ordinary insertion");
        helper.assertTrue(menu.quickMoveStack(player, menu.hatchSlots()).isEmpty(), "Shift-click filled a retained slot or an output");
        helper.assertValueEqual(menu.quickMoveStack(player, tail).getCount(), 5, "Could not recover the tail");
        helper.assertTrue(input.inventory().getStackInSlot(tail).isEmpty() && inventory.countItem(Items.DIAMOND) == 7, "Tail transfer changed the total");
        helper.assertTrue(menu.quickMoveStack(player, menu.hatchSlots()).isEmpty(), "Empty retained slot accepted stock");
        helper.assertTrue(menu.quickMoveStack(player, tail).isEmpty(), "Repeated extraction returned more stock");

        hatch.loadWithComponents(hatch.saveWithoutMetadata(registries), registries);
        helper.assertFalse(menu.stillValid(player), "Trimmed layout left the old menu open");
        helper.assertValueEqual(input.inventory().getSlots(), tail, "Reload did not trim the empty tail");
    }

    @GameTest(template = "empty16")
    public static void gaugesAloneHaveNoItemDestination(GameTestHelper helper) {
        var player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(new UUID(0, 0xA092), "hatch_gauges"));
        player.setGameMode(GameType.SURVIVAL);
        try {
            var hatch = place(helper, player, requireRegisteredHatches().energyFluidHatch().get());
            var menu = open(hatch, player);
            helper.assertTrue(menu.stillValid(player) && menu.hatchSlots() == 0 && menu.slots.size() == 36, "Expected only player slots");
            player.getInventory().setItem(9, new ItemStack(Items.GOLD_INGOT, 4));
            helper.assertTrue(menu.quickMoveStack(player, 0).isEmpty(), "Gauge accepted items");
            helper.assertValueEqual(player.getInventory().getItem(9).getCount(), 4, "Player stock moved");
        } finally {
            player.containerMenu = player.inventoryMenu;
            player.getInventory().clearContent();
        }
        helper.succeed();
    }

    private static MachineHatchBlockEntity place(GameTestHelper helper, ServerPlayer player, Block block) {
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        helper.getLevel().setBlockAndUpdate(pos, block.defaultBlockState());
        player.setPos(pos.getCenter());
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(pos);
    }

    private static MachineHatchMenu open(MachineHatchBlockEntity hatch, ServerPlayer player) {
        var menu = (MachineHatchMenu) hatch.createMenu(3, player.getInventory(), player);
        player.containerMenu = menu;
        return menu;
    }
}
