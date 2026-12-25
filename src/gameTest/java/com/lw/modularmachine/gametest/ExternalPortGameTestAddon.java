package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.port.ExternalPortSpec;
import com.lw.modularmachine.api.port.PortChannelDeclaration;
import com.lw.modularmachine.api.port.PortDirection;
import com.lw.modularmachine.api.port.PortRegistration;
import com.lw.modularmachine.block.PortBlock;
import com.lw.modularmachine.block.mmcece.MachinePortBlock;
import com.lw.modularmachine.blockentity.mmcece.MachinePortBlockEntity;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;

/** Loaded only by the explicitly enabled external-port GameTest run. */
@GameTestHolder("mmcece_external_port")
@PrefixGameTestTemplate(false)
public final class ExternalPortGameTestAddon {

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks("mmcece_testaddon");
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems("mmcece_testaddon");
    private static final DeferredBlock<? extends Block> MIXED_HATCH = register(
            "mixed_hatch",
            channel("items", ResourceType.ITEM, PortDirection.INPUT, "normal"),
            channel("water", ResourceType.FLUID, PortDirection.INPUT, "normal"));
    private static final DeferredBlock<? extends Block> DUPLEX_BUS = register(
            "duplex_bus",
            channel("in", ResourceType.ITEM, PortDirection.INPUT, "normal"),
            channel("out", ResourceType.ITEM, PortDirection.OUTPUT, "small"));
    private static final DeferredBlock<? extends Block> MULTI_HATCH = register(
            "multi_hatch",
            channel("in", ResourceType.ITEM, PortDirection.INPUT, "small"),
            channel("out", ResourceType.ITEM, PortDirection.OUTPUT, "tiny"),
            channel("gas", ResourceType.CHEMICAL, PortDirection.INPUT, "normal"));
    private static final DeferredBlock<? extends Block> ENERGY_FLUID_HATCH = register(
            "energy_fluid_hatch",
            channel("energy", ResourceType.ENERGY, PortDirection.OUTPUT, "normal"),
            channel("fluid", ResourceType.FLUID, PortDirection.INPUT, "normal"));

    private ExternalPortGameTestAddon() {}

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        registerItem("mixed_hatch", MIXED_HATCH);
        registerItem("duplex_bus", DUPLEX_BUS);
        registerItem("multi_hatch", MULTI_HATCH);
        registerItem("energy_fluid_hatch", ENERGY_FLUID_HATCH);
    }

    private static DeferredBlock<? extends Block> register(String path, PortChannelDeclaration... channels) {
        var spec = ExternalPortSpec.builder(ResourceLocation.fromNamespaceAndPath("mmcece_testaddon", path));
        for (var channel : channels) {
            spec.channel(channel);
        }
        return PortRegistration.register(BLOCKS, spec.build());
    }

    private static PortChannelDeclaration channel(String id, ResourceType resource, PortDirection direction, String tier) {
        return PortChannelDeclaration.preset(id, resource, direction, tier);
    }

    private static void registerItem(String path, DeferredBlock<? extends Block> block) {
        ITEMS.register(path, () -> new net.minecraft.world.item.BlockItem(block.get(), new net.minecraft.world.item.Item.Properties()));
    }

    @GameTest(template = "empty16")
    public static void addonPortsBindSharedEntityCapabilitiesAndCatalogMetadata(GameTestHelper helper) {
        var origin = helper.absolutePos(new BlockPos(2, 2, 2));
        verifyPort(helper, origin, MIXED_HATCH, List.of("items", "water"), true, true, false, false);
        verifyPort(helper, origin.east(), DUPLEX_BUS, List.of("in", "out"), true, false, false, false);
        verifyPort(helper, origin.east(2), MULTI_HATCH, List.of("in", "out", "gas"), true, false, false, true);
        verifyPort(helper, origin.east(3), ENERGY_FLUID_HATCH, List.of("energy", "fluid"), false, true, true, false);
        helper.succeed();
    }

    private static void verifyPort(
                                   GameTestHelper helper,
                                   BlockPos position,
                                   DeferredBlock<? extends Block> holder,
                                   List<String> channels,
                                   boolean item,
                                   boolean fluid,
                                   boolean energy,
                                   boolean chemical) {
        Block block = holder.get();
        helper.getLevel().setBlock(position, block.defaultBlockState(), 3);
        helper.assertTrue(block instanceof MachinePortBlock, "External port must be a MachinePortBlock instance");
        var entity = helper.getLevel().getBlockEntity(position);
        helper.assertTrue(entity instanceof MachinePortBlockEntity, "Shared port entity missing");
        var port = (MachinePortBlockEntity) entity;
        helper.assertTrue(port.portChannels().stream().map(channel -> channel.id()).toList().equals(channels), "Channel order changed");
        helper.assertTrue(
                java.util.Arrays.stream(PortKind.values()).noneMatch(((PortBlock) block)::matchesAlias) && ((PortBlock) block).selectionId(holder.getId()).equals(holder.getId().toString()),
                "External port structure identity must use its full block ID");
        helper.assertTrue(
                com.lw.modularmachine.registry.MachineRegistries.BLOCK_CATALOG.hasMachineTint(block),
                "External port tint metadata missing");
        helper.assertTrue(
                com.lw.modularmachine.registry.MachineRegistries.BLOCK_CATALOG.visibilityModels().contains(holder.getId()),
                "External port visibility metadata missing");
        helper.assertTrue(
                ((MachinePortBlock) block).getTicker(
                        helper.getLevel(),
                        block.defaultBlockState(),
                        MachineRegistries.PORT_ENTITY.get()) != null,
                "Shared automatic IO ticker missing");
        helper.assertTrue(
                (helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, position, null) != null) == item,
                "External item capability mismatch");
        helper.assertTrue(
                (helper.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, position, null) != null) == fluid,
                "External fluid capability mismatch");
        helper.assertTrue(
                (helper.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, position, null) != null) == energy,
                "External energy capability mismatch");
        helper.assertTrue(
                port.portChannels().stream().anyMatch(channel -> channel.kind().resource() == ResourceType.CHEMICAL) == chemical,
                "External chemical channel mismatch");
    }
}
