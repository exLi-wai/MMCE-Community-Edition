package com.lw.modularmachine.gametest;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.module.MenuModuleSession;
import com.lw.modularmachine.menu.module.MenuModuleView;
import com.lw.modularmachine.network.gui.MenuModulePayloads;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.mojang.authlib.GameProfile;
import mekanism.api.Action;
import mekanism.api.RelativeSide;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismChemicals;
import mekanism.common.tile.TileEntityChemicalTank;
import mekanism.common.tile.TileEntityFluidTank;
import mekanism.common.tile.component.config.DataType;

import java.util.UUID;

@GameTestHolder("mmcece_external_port")
@PrefixGameTestTemplate(false)
public final class CombinedHatchAutoTransferGameTest {

    @GameTest(template = "empty16")
    public static void combinedPullsFromCreativeTanks(GameTestHelper helper) {
        if (!Mods.MEKANISM.isLoaded()) {
            helper.succeed();
            return;
        }
        MekanismChecks.run(helper);
    }

    private static final class MekanismChecks {

        private static void run(GameTestHelper helper) {
            var level = helper.getLevel();
            var pos = helper.absolutePos(new BlockPos(4, 3, 4));
            level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("mmcece:quad_input_hatch")).defaultBlockState());
            level.setBlockAndUpdate(pos.south(), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("mekanism:creative_fluid_tank")).defaultBlockState());
            level.setBlockAndUpdate(pos.above(), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("mekanism:creative_chemical_tank")).defaultBlockState());
            var hatch = (MachineHatchBlockEntity) level.getBlockEntity(pos);
            var water = (TileEntityFluidTank) level.getBlockEntity(pos.south());
            var gas = (TileEntityChemicalTank) level.getBlockEntity(pos.above());
            water.fluidTank.setStack(new FluidStack(Fluids.WATER, Integer.MAX_VALUE));
            gas.getChemicalTank().setStack(new ChemicalStack(MekanismChemicals.URANIUM_HEXAFLUORIDE, Long.MAX_VALUE));
            var config = gas.getConfig().getConfig(TransmissionType.CHEMICAL);
            config.setEjecting(false);
            config.setDataType(DataType.OUTPUT, RelativeSide.BOTTOM);
            gas.getConfig().sideChanged(TransmissionType.CHEMICAL, RelativeSide.BOTTOM);
            var fluid = level.getCapability(Capabilities.FluidHandler.BLOCK, pos.south(), Direction.NORTH);
            var chemical = level.getCapability(mekanism.common.capabilities.Capabilities.CHEMICAL.block(), pos.above(), Direction.DOWN);
            helper.assertTrue(fluid != null && !fluid.drain(1000, IFluidHandler.FluidAction.SIMULATE).isEmpty(), "North cannot supply water");
            helper.assertTrue(chemical != null && !chemical.extractChemical(0, 1000, Action.SIMULATE).isEmpty(), "Bottom cannot supply chemical");
            var viewer = FakePlayerFactory.get(level, new GameProfile(new UUID(0, 0xA070), "combined_io"));
            viewer.setPos(pos.getCenter());
            var plan = HatchItemSlots.capture(hatch).plan();
            var server = HatchMenuModules.combined(1, plan, hatch, viewer);
            var client = HatchMenuModules.view(plan, hatch.definition());
            client.accept(server.open());
            server.broadcast(level.getGameTime(), client::accept);
            enable(helper, server, client, "io_fluid", Direction.SOUTH);
            enable(helper, server, client, "io_chemical", Direction.UP);
            helper.runAfterDelay(10, () -> {
                server.broadcast(level.getGameTime(), client::accept);
                for (var suffix : new String[] { "", "_2" }) {
                    helper.assertTrue(client.integer("gauge_fluid" + suffix + ".amount") == 1000, "Missing water " + suffix);
                    helper.assertTrue("minecraft:water".equals(client.get("gauge_fluid" + suffix + ".resource").text()), "Wrong fluid");
                    helper.assertTrue(client.integer("gauge_chemical" + suffix + ".amount") == 1000, "Missing chemical " + suffix);
                    helper.assertTrue("mekanism:uranium_hexafluoride".equals(client.get("gauge_chemical" + suffix + ".resource").text()), "Wrong chemical");
                }
                for (var face : Direction.values()) {
                    if (face != Direction.SOUTH) {
                        enable(helper, server, client, "io_fluid", face);
                    }
                    if (face != Direction.UP) {
                        enable(helper, server, client, "io_chemical", face);
                    }
                }
            });
            helper.runAfterDelay(62, () -> {
                server.broadcast(level.getGameTime(), client::accept);
                helper.assertTrue(client.integer("gauge_fluid_4.amount") == 1000, "All sides delayed water");
                helper.assertTrue(client.integer("gauge_chemical_4.amount") == 1000, "All sides delayed chemical");
                helper.succeed();
            });
        }

        private static void enable(GameTestHelper helper, MenuModuleSession server, MenuModuleView client, String name, Direction side) {
            var module = client.descriptors().stream().filter(d -> d.instanceId().equals(name)).findFirst().orElseThrow();
            var action = HatchMenuModules.AUTO_IO.encodeAction(HatchMenuModules.SET_FACE, new HatchMenuModules.SetFace(side, true));
            int expected = client.integer(name + ".mask") | (1 << side.get3DDataValue());
            long tick = helper.getLevel().getGameTime();
            var result = server.apply(client.request(module.moduleIndex(), HatchMenuModules.SET_FACE, action), tick);
            helper.assertTrue(result.code() == MenuModulePayloads.ResultCode.OK, "Rejected " + name);
            client.accept(result);
            server.broadcast(tick, client::accept);
            helper.assertTrue(client.integer(name + ".mask") == expected, "Face not confirmed " + name);
        }
    }
}
