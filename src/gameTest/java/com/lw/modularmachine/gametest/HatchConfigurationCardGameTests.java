package com.lw.modularmachine.gametest;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.registry.MachineDataComponents;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;

import java.util.UUID;

@GameTestHolder("mmcece_port_auto_io")
@PrefixGameTestTemplate(false)
public final class HatchConfigurationCardGameTests {

    @GameTest(template = "empty16")
    public static void savedInputCardTransfersFacesAcrossKindsAndPreservesGroupCompatibility(GameTestHelper helper) {
        var source = hatch(helper, 2, HatchKind.ITEM_INPUT);
        var item = hatch(helper, 4, HatchKind.ITEM_INPUT);
        var fluid = hatch(helper, 6, HatchKind.FLUID_INPUT);
        var output = hatch(helper, 8, HatchKind.FLUID_OUTPUT);
        int mask = (1 << Direction.WEST.get3DDataValue()) | (1 << Direction.UP.get3DDataValue());
        source.resources().configuration().configureInputGroup(7, source.resources().configuration().groupRevision());
        source.resources().configuration().configure(mask, null, source.resources().configuration().groupRevision());
        fluid.resources().configuration().configureInputGroup(3, fluid.resources().configuration().groupRevision());
        fluid.resources().configuration().setAutoIoEnabled(Direction.DOWN, true);
        output.resources().configuration().setAutoIoEnabled(Direction.SOUTH, true);
        var player = player(helper, 1);
        click(player, source, true);
        var registries = helper.getLevel().registryAccess();
        var saved = ItemStack.parse(registries, player.getMainHandItem().save(registries)).orElseThrow();
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            ItemStack.STREAM_CODEC.encode(buffer, saved);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.STREAM_CODEC.decode(buffer));
            helper.assertValueEqual(buffer.readableBytes(), 0, "Unconsumed configuration card bytes");
        } finally {
            buffer.release();
        }
        click(player, item, false);
        click(player, fluid, false);
        click(player, output, false);
        helper.assertValueEqual(item.resources().configuration().inputGroup(), 7, "Compatible item input group");
        helper.assertValueEqual(
                fluid.resources().configuration().inputGroup(),
                3,
                "Cross-kind paste overwrote a fluid group");
        helper.assertTrue(
                item.resources().configuration().autoIoMask() == mask && fluid.resources().configuration().autoIoMask() == mask && output.resources().configuration().autoIoMask() == mask,
                "Repeated pastes must replace exactly the six faces on compatible and cross-kind ports");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void outputCardCanClearAllFacesAndBypassesEnergyHatches(GameTestHelper helper) {
        var output = hatch(helper, 2, HatchKind.ITEM_OUTPUT);
        var target = hatch(helper, 4, HatchKind.FLUID_INPUT);
        var energy = hatch(helper, 6, HatchKind.ENERGY_OUTPUT);
        var player = player(helper, 2);
        target.resources().configuration().configureInputGroup(4, target.resources().configuration().groupRevision());
        target.resources().configuration().setAutoIoEnabled(Direction.SOUTH, true);
        helper.assertValueEqual(
                output.resources().configuration().autoIoMask(),
                63,
                "Fresh item output should enable all faces");
        for (var face : Direction.values()) {
            output.resources().configuration().setAutoIoEnabled(face, false);
        }
        click(player, output, true);
        var contents = player.getMainHandItem().get(MachineDataComponents.CONFIGURATION_CARD.get());
        helper.assertTrue(contents != null, "All-off source should fill a fresh card");
        click(player, energy, true);
        helper.assertValueEqual(
                player.getMainHandItem().get(MachineDataComponents.CONFIGURATION_CARD.get()),
                contents,
                "Unsupported energy copy replaced existing card data");
        click(player, energy, false);
        helper.assertValueEqual(energy.resources().configuration().autoIoMask(), 63, "Energy directions must remain fixed");
        click(player, target, false);
        helper.assertValueEqual(
                target.resources().configuration().autoIoMask(),
                0,
                "Explicit zero should clear previously enabled faces");
        helper.assertValueEqual(target.resources().configuration().inputGroup(), 4, "Output source has no input group");
        if (Mods.MEKANISM.isLoaded()) {
            var chemical = hatch(helper, 8, HatchKind.CHEMICAL_INPUT);
            target.resources().configuration().setAutoIoEnabled(Direction.NORTH, true);
            click(player, target, true);
            click(player, chemical, false);
            helper.assertTrue(
                    chemical.resources().configuration().inputGroup() == 4 && chemical.resources().configuration().autoIoMask() == target.resources().configuration().autoIoMask(),
                    "Chemical input did not retain the existing fluid-group compatibility and faces");
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void networkInputStillExchangesOnlyCompatibleGroupSettings(GameTestHelper helper) {
        if (!Mods.AE2.isLoaded()) {
            helper.succeed();
            return;
        }
        var ordinary = hatch(helper, 2, HatchKind.ITEM_INPUT);
        var target = hatch(helper, 4, HatchKind.ITEM_INPUT);
        var networkPos = helper.absolutePos(new BlockPos(6, 4, 4));
        var level = helper.getLevel();
        level.setBlockAndUpdate(
                networkPos,
                MachineRegistries.NETWORK_HATCHES.get("me_item_input_bus").get().defaultBlockState());
        var network = (ResourceHatchHost) level.getBlockEntity(networkPos);
        ordinary.resources().configuration().configureInputGroup(3, ordinary.resources().configuration().groupRevision());
        ordinary.resources().configuration().setAutoIoEnabled(Direction.UP, false);
        var player = player(helper, 3);
        click(player, ordinary, true);
        click(player, network, false);
        helper.assertTrue(
                network.resources().configuration().inputGroup() == 3 && network.resources().configuration().autoIoMask() == 0,
                "Network input should accept the group from an ordinary input");
        network.resources().configuration().configureInputGroup(5, network.resources().configuration().groupRevision());
        target.resources().configuration().setAutoIoEnabled(Direction.DOWN, false);
        int oldMask = target.resources().configuration().autoIoMask();
        click(player, network, true);
        click(player, target, false);
        helper.assertTrue(
                target.resources().configuration().inputGroup() == 5 && target.resources().configuration().autoIoMask() == oldMask,
                "Group-only card should preserve the target's faces");
        helper.succeed();
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, int x, HatchKind kind) {
        var pos = helper.absolutePos(new BlockPos(x, 4, 4));
        var level = helper.getLevel();
        level.setBlockAndUpdate(pos, MachineRegistries.HATCHES.get(kind.path() + "_normal").get().defaultBlockState());
        return (MachineHatchBlockEntity) level.getBlockEntity(pos);
    }

    private static FakePlayer player(GameTestHelper helper, int index) {
        var player = FakePlayerFactory
                .get(helper.getLevel(), new GameProfile(new UUID(0, 0xCD000 + index), "port_card" + index));
        player.setGameMode(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(MachineRegistries.CONFIGURATION_CARD.get()));
        return player;
    }

    private static void click(FakePlayer player, ResourceHatchHost hatch, boolean copy) {
        var pos = hatch.getBlockPos();
        player.setPos(pos.getX() + 0.5, pos.getY() - 1, pos.getZ() - 2);
        player.setShiftKeyDown(copy);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0, -0.5), Direction.NORTH, pos, false);
        player.gameMode.useItemOn(player, player.serverLevel(), player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
    }
}
