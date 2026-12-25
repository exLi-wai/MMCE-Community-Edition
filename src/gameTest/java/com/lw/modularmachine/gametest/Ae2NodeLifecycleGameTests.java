package com.lw.modularmachine.gametest;

import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.features.IPlayerRegistry;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.networking.crafting.ICraftingProvider;
import com.mojang.authlib.GameProfile;

import java.util.UUID;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class Ae2NodeLifecycleGameTests {

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void hatch_and_provider_nodes_survive_repeated_unload_and_reload(GameTestHelper helper) {
        if (Mods.AE2.isLoaded()) {
            Scenario.run(helper);
        } else {
            helper.succeed();
        }
    }

    private static final class Scenario {

        static void run(GameTestHelper helper) {
            var level = helper.getLevel();
            var registries = level.registryAccess();
            var hatchPos = new BlockPos(4, 4, 4);
            var providerPos = hatchPos.east(2);
            helper.setBlock(hatchPos, MachineRegistries.NETWORK_HATCHES.get("me_item_input_bus").get());
            helper.setBlock(providerPos, MachineRegistries.ME_PATTERN_PROVIDER.get());
            var hatch = (NetworkHatchBlockEntity) helper.getBlockEntity(hatchPos);
            var provider = (PatternProviderBlockEntity) helper.getBlockEntity(providerPos);
            var first = hatch.connection();
            var second = provider.connection();
            var firstHost = (IInWorldGridNodeHost) first;
            var secondHost = (IInWorldGridNodeHost) second;
            var player = FakePlayerFactory.get(level, new GameProfile(new UUID(0, 203), "node_owner"));
            var other = FakePlayerFactory.get(level, new GameProfile(new UUID(0, 204), "provider_owner"));
            int owner = IPlayerRegistry.getPlayerId(player), providerOwner = IPlayerRegistry.getPlayerId(other);
            first.setOwningPlayer(player);
            second.setOwningPlayer(other);
            hatch.onLoad();
            provider.onLoad();
            hatch.onChunkUnloaded();
            provider.onChunkUnloaded();
            hatch.onLoad();
            provider.onLoad();
            helper.assertTrue(
                    firstHost.getGridNode(Direction.UP) == null && secondHost.getGridNode(Direction.UP) == null,
                    "Nodes created before first tick");
            helper.runAfterDelay(4, () -> {
                var oldHatch = firstHost.getGridNode(Direction.UP);
                var oldProvider = secondHost.getGridNode(Direction.UP);
                helper.assertTrue(oldHatch != null && oldHatch.getOwningPlayerId() == owner, "Port first tick lost owner");
                helper.assertTrue(
                        oldProvider != null && oldProvider.getOwningPlayerId() == providerOwner,
                        "Provider first tick lost owner");
                helper.assertTrue(oldProvider.getService(ICraftingProvider.class) == second, "Provider service missing");
                rejectLiveLoad(helper, () -> first.load(new CompoundTag(), registries));
                rejectLiveLoad(helper, () -> second.load(new CompoundTag(), registries));
                try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
                    helper
                            .assertTrue(secondHost.getGridNode(Direction.UP) == oldProvider, "Active transaction hid provider node");
                    lease.resolve(false);
                }
                hatch.onChunkUnloaded();
                provider.onChunkUnloaded();
                first.destroy();
                second.destroy();
                helper.assertTrue(
                        firstHost.getGridNode(Direction.UP) == null && secondHost.getGridNode(Direction.UP) == null,
                        "Destroyed nodes still exposed");
                var saved = new CompoundTag();
                var providerSaved = new CompoundTag();
                first.save(saved, registries);
                second.save(providerSaved, registries);
                helper.assertTrue(
                        saved.contains("node") && saved.getInt("owner_id") == owner,
                        "Port retained NBT or owner missing");
                helper.assertTrue(
                        providerSaved.contains("node") && providerSaved.getInt("owner_id") == providerOwner,
                        "Provider retained NBT or owner missing");
                first.load(saved, registries);
                second.load(providerSaved, registries);
                saved.remove("node");
                providerSaved.remove("node");
                var copy = new CompoundTag();
                second.save(copy, registries);
                helper.assertTrue(copy.contains("node"), "Provider retained caller-owned NBT");
                hatch.onLoad();
                provider.onLoad();
                helper.runAfterDelay(4, () -> {
                    var nextHatch = firstHost.getGridNode(Direction.UP);
                    var nextProvider = secondHost.getGridNode(Direction.UP);
                    helper.assertTrue(
                            nextHatch != null && nextHatch != oldHatch && nextHatch.getOwningPlayerId() == owner,
                            "Port did not recreate its owned node");
                    helper.assertTrue(
                            nextProvider != null && nextProvider != oldProvider && nextProvider.getOwningPlayerId() == providerOwner,
                            "Provider did not recreate its owned node");
                    helper.assertTrue(
                            nextProvider.getService(ICraftingProvider.class) == second,
                            "Restored node lacks crafting provider service");
                    helper.succeed();
                });
            });
        }

        private static void rejectLiveLoad(GameTestHelper helper, Runnable load) {
            try {
                load.run();
            } catch (IllegalStateException expected) {
                return;
            }
            helper.fail("Live managed node accepted replacement NBT");
        }
    }
}
