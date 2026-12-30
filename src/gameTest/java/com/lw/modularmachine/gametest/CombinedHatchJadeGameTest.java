package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import snownee.jade.impl.BlockAccessorImpl;
import snownee.jade.impl.WailaCommonRegistration;
import snownee.jade.network.ReceiveDataPacket;

import java.util.Set;

@GameTestHolder("mmcece_external_port")
@PrefixGameTestTemplate(false)
public final class CombinedHatchJadeGameTest {

    @GameTest(template = "empty16")
    public static void jadeKeepsLastTankAndFullHydrogenBank(GameTestHelper helper) {
        if (!Mods.MEKANISM.isLoaded() || !Mods.JADE.isLoaded()) {
            helper.succeed();
            return;
        }
        JadeChecks.run(helper);
    }

    private static final class JadeChecks {

        private static final Set<String> PROVIDERS = Set.of("mekanism", "minecraft", "mmcece");

        private static void run(GameTestHelper helper) {
            var level = helper.getLevel();
            var pos = helper.absolutePos(new BlockPos(2, 2, 2));
            var state = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("mmcece:quad_input_hatch")).defaultBlockState();
            level.setBlockAndUpdate(pos, state);
            var hatch = (MachineHatchBlockEntity) level.getBlockEntity(pos);
            var hydrogen = new ChemicalStackData(ResourceLocation.parse("mekanism:hydrogen"), 100);
            hatch.resources("chemical_100").chemicals().insert(0, hydrogen, false);
            hatch.resources("fluid").fluids().fill(new FluidStack(Fluids.WATER, 500), IFluidHandler.FluidAction.EXECUTE);
            verifyData(helper, hatch, 100);
            for (var channel : hatch.supported(com.lw.modularmachine.api.component.ResourceType.CHEMICAL)) {
                channel.chemicals().insert(0, hydrogen.withAmount(100000), false);
            }
            verifyData(helper, hatch, 10000000);
            helper.succeed();
        }

        private static void verifyData(GameTestHelper helper, MachineHatchBlockEntity hatch, long expected) {
            var level = helper.getLevel();
            var pos = hatch.getBlockPos();
            var state = hatch.getBlockState();
            var data = new CompoundTag();
            var accessor = new BlockAccessorImpl.Builder().level(level).player(FakePlayerFactory.getMinecraft(level))
                    .serverData(data).blockState(state).blockEntity(() -> hatch)
                    .hit(new BlockHitResult(pos.getCenter(), Direction.UP, pos, false)).build();
            var providers = WailaCommonRegistration.instance().getBlockNBTProviders(state.getBlock(), hatch);
            for (var provider : providers) {
                if (PROVIDERS.contains(provider.getUid().getNamespace())) {
                    provider.appendServerData(data, accessor);
                }
            }
            helper.assertTrue(data.sizeInBytes() < ReceiveDataPacket.MAX_SIZE, "Jade would discard the Mekanism list");
            var rows = data.getList("mek_data", Tag.TAG_COMPOUND);
            long hydrogen = 0;
            boolean water = false;
            boolean energy = false;
            for (int index = 0; index < rows.size(); index++) {
                var row = rows.getCompound(index);
                var chemical = row.getCompound("chemical");
                if ("mekanism:hydrogen".equals(chemical.getString("id"))) {
                    helper.assertTrue(index > 0 && rows.getCompound(index - 1).contains("text"), "Missing native chemical label");
                    hydrogen = chemical.getLong("amount");
                }
                water |= "minecraft:water".equals(row.getCompound("fluid").getString("id"));
                energy |= row.contains("energy");
            }
            helper.assertTrue(hydrogen == expected && water && energy, "Incomplete Mekanism tooltip: " + rows);
        }
    }
}
