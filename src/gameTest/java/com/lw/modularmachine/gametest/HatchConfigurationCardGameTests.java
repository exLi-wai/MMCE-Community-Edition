package com.lw.modularmachine.gametest;

import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.ParallelControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfigurationData;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.network.pattern.PatternProviderConfigurationData;
import com.lw.modularmachine.machine.parallel.ParallelConfigurationData;
import com.lw.modularmachine.registry.MachineDataComponents;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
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
import java.util.stream.IntStream;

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
        helper.assertValueEqual(player.getMainHandItem().get(MachineDataComponents.CONFIGURATION_CARD.get()).entries().size(), 1, "Network copy left previous settings on card");
        click(player, target, false);
        helper.assertTrue(
                target.resources().configuration().inputGroup() == 5 && target.resources().configuration().autoIoMask() == oldMask,
                "Group-only card should preserve the target's faces");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void combinedInventoryAndCursorSizeRejectsEvenASmallCopy(GameTestHelper helper) {
        var source = hatch(helper, 2, HatchKind.ITEM_INPUT);
        var player = player(helper, 4);
        var type = MachineDataComponents.CONFIGURATION_CARD.get();
        var original = ConfigurationSnapshot.of(new ParallelConfigurationData(12));
        player.getMainHandItem().set(type, original);
        var recipe = ResourceLocation.parse("mmcece:" + "a".repeat(32760));
        var rows = IntStream.range(0, 33)
                .mapToObj(i -> new FactoryThreadPreset.Thread("row" + i, recipe, true, 0, 1)).toList();
        var large = new ItemStack(MachineRegistries.CONFIGURATION_CARD.get());
        large.set(type, ConfigurationSnapshot.of(new FactoryThreadConfigurationData(ResourceLocation.parse("mmcece:test"), new FactoryThreadPreset(rows))));
        player.getInventory().setItem(9, large);
        player.inventoryMenu.setCarried(large.copy());
        click(player, source, true);
        helper.assertValueEqual(player.getMainHandItem().get(type), original, "Oversized inventory replaced held configuration");
        var settings = source.resources().configuration();
        long revision = settings.groupRevision();
        click(player, source, false);
        helper.assertTrue(settings.groupRevision() == revision && settings.inputGroup() == -1 && settings.autoIoMask() == 63,
                "Incompatible paste changed hatch settings");
        player.inventoryMenu.setCarried(ItemStack.EMPTY);
        click(player, source, true);
        helper.assertValueEqual(player.getMainHandItem().get(type), source.copyConfiguration(player).left().orElseThrow(),
                "One large inventory card should fit with a small held card");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void providerReferenceBindsTwiceAndSurvivesCardClear(GameTestHelper helper) {
        if (!Mods.AE2.isLoaded()) {
            helper.succeed();
            return;
        }
        var level = helper.getLevel();
        var provider = helper.absolutePos(new BlockPos(2, 4, 4));
        var first = provider.east(2);
        var second = provider.east(4);
        level.setBlockAndUpdate(provider, MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
        level.setBlockAndUpdate(first, MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
        level.setBlockAndUpdate(second, MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
        var left = (PatternMirrorBlockEntity) level.getBlockEntity(first);
        var right = (PatternMirrorBlockEntity) level.getBlockEntity(second);
        var player = player(helper, 5);
        var type = MachineDataComponents.CONFIGURATION_CARD.get();
        click(player, provider, true);
        var stack = player.getMainHandItem();
        var saved = stack.get(type);
        var providerData = saved.find(PatternProviderConfigurationData.TYPE).orElseThrow();
        click(player, first, false);
        click(player, second, false);
        helper.assertValueEqual(left.binding().orElseThrow(), providerData.reference(), "First mirror binding");
        helper.assertValueEqual(right.binding().orElseThrow(), providerData.reference(), "Second mirror binding");
        long revision = right.bindingRevision();
        click(player, second, true);
        helper.assertValueEqual(stack.get(type), saved, "Target-only mirror replaced the card");
        player.setShiftKeyDown(true);
        stack.use(level, player, InteractionHand.MAIN_HAND);
        helper.assertTrue(!stack.has(type) && left.resolveProvider().isPresent() && right.resolveProvider().isPresent(),
                "Clearing a card should leave both bindings live");
        stack.set(type, saved);
        level.removeBlock(provider, false);
        level.setBlockAndUpdate(provider, MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
        click(player, second, false);
        helper.assertTrue(right.resolveProvider().isEmpty() && right.bindingRevision() == revision && right.binding().orElseThrow().equals(providerData.reference()), "Stale provider id rebound a mirror");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void parallelPasteRespectsTierAndFixedController(GameTestHelper helper) {
        var level = helper.getLevel();
        var high = helper.absolutePos(new BlockPos(2, 4, 4));
        var low = high.east(2);
        var fixed = high.east(4);
        level.setBlockAndUpdate(high, MachineRegistries.PARALLEL_CONTROLLERS.get("parallel_controller_reinforced").get().defaultBlockState());
        level.setBlockAndUpdate(low, MachineRegistries.PARALLEL_CONTROLLERS.get("parallel_controller_normal").get().defaultBlockState());
        level.setBlockAndUpdate(fixed, MachineRegistries.PARALLEL_CONTROLLERS.get("parallel_controller_pig").get().defaultBlockState());
        var normal = (ParallelControllerBlockEntity) level.getBlockEntity(low);
        var pig = (ParallelControllerBlockEntity) level.getBlockEntity(fixed);
        var player = player(helper, 6);
        long revision = normal.revision();
        click(player, high, true);
        click(player, low, false);
        helper.assertTrue(normal.revision() == revision && normal.parallelism() == normal.maximum(), "Over-tier paste changed target");
        player.getMainHandItem().set(MachineDataComponents.CONFIGURATION_CARD.get(), ConfigurationSnapshot.of(new ParallelConfigurationData(0)));
        click(player, low, false);
        click(player, fixed, false);
        helper.assertTrue(normal.parallelism() == 0 && pig.parallelism() == 1, "Zero or fixed parallelism changed");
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
        click(player, hatch.getBlockPos(), copy);
    }

    private static void click(FakePlayer player, BlockPos pos, boolean copy) {
        player.setPos(pos.getX() + 0.5, pos.getY() - 1, pos.getZ() - 2);
        player.setShiftKeyDown(copy);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0, -0.5), Direction.NORTH, pos, false);
        player.gameMode.useItemOn(player, player.serverLevel(), player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
    }
}
