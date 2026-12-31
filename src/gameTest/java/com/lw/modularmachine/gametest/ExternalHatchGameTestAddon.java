package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.ExternalHatchSpec;
import com.lw.modularmachine.api.hatch.HatchChannelDeclaration;
import com.lw.modularmachine.api.hatch.HatchDirection;
import com.lw.modularmachine.api.hatch.HatchRegistration;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.block.mmcece.MachineHatchBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.item.controller.DedicatedControllerItem;
import com.lw.modularmachine.item.controller.MachineControllerItem;
import com.lw.modularmachine.machine.component.HatchBlockVariants;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.network.MachineNetworkPlatform;
import com.lw.modularmachine.machine.selection.RangedSelectionService;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;
import com.lw.modularmachine.registry.MMDefinition.EntityBlockEntry;
import com.lw.modularmachine.registry.MachineMenu;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import com.google.gson.JsonParser;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Loaded only by the explicitly enabled external-hatch GameTest run. */
@GameTestHolder("mmcece_external_port")
@PrefixGameTestTemplate(false)
public final class ExternalHatchGameTestAddon {

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks("mmcece_testaddon");
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems("mmcece_testaddon");
    private static @Nullable RegisteredHatches registeredHatches;

    private ExternalHatchGameTestAddon() {}

    public static void register(IEventBus modEventBus) {
        if (registeredHatches != null) {
            throw new IllegalStateException("External hatch GameTest add-on was already registered");
        }
        var hatches = declareHatches();
        registeredHatches = hatches;
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        registerItem("mixed_hatch", hatches.mixedHatch());
        registerItem("duplex_bus", hatches.duplexBus());
        registerItem("multi_hatch", hatches.multiHatch());
        registerItem("energy_fluid_hatch", hatches.energyFluidHatch());
        registerItem("powered_bus", hatches.poweredBus());
        registerItem("dual_input", hatches.dualInput());
        registerItem("energy_pair", hatches.energyPair());
        for (var gauge : hatches.singleGauges()) {
            registerItem(gauge.getId().getPath(), gauge);
        }
    }

    private static RegisteredHatches declareHatches() {
        return new RegisteredHatches(
                registerHatch(
                        "mixed_hatch",
                        channel("items", ResourceType.ITEM, HatchDirection.INPUT, "normal"),
                        channel("water", ResourceType.FLUID, HatchDirection.INPUT, "normal")),
                registerHatch(
                        "duplex_bus",
                        channel("in", ResourceType.ITEM, HatchDirection.INPUT, "normal"),
                        channel("out", ResourceType.ITEM, HatchDirection.OUTPUT, "small")),
                registerHatch(
                        "multi_hatch",
                        channel("in", ResourceType.ITEM, HatchDirection.INPUT, "small"),
                        channel("out", ResourceType.ITEM, HatchDirection.OUTPUT, "tiny"),
                        channel("gas", ResourceType.CHEMICAL, HatchDirection.INPUT, "normal")),
                registerHatch(
                        "energy_fluid_hatch",
                        channel("energy", ResourceType.ENERGY, HatchDirection.OUTPUT, "normal"),
                        channel("fluid", ResourceType.FLUID, HatchDirection.INPUT, "normal")),
                registerHatch(
                        "powered_bus",
                        channel("items", ResourceType.ITEM, HatchDirection.INPUT, "normal"),
                        channel("supply", ResourceType.ENERGY, HatchDirection.INPUT, "normal")),
                registerHatch(
                        "dual_input",
                        channel("left", ResourceType.ENERGY, HatchDirection.INPUT, "normal"),
                        channel("right", ResourceType.ENERGY, HatchDirection.INPUT, "normal")),
                registerHatch(
                        "energy_pair",
                        channel("supply", ResourceType.ENERGY, HatchDirection.INPUT, "normal"),
                        channel("return_power", ResourceType.ENERGY, HatchDirection.OUTPUT, "normal")),
                List.of(
                        singleGauge("custom_fluid", ResourceType.FLUID, 0),
                        singleGauge("custom_energy", ResourceType.ENERGY, 64),
                        singleGauge("custom_chemical", ResourceType.CHEMICAL, 0)));
    }

    private static DeferredBlock<? extends Block> singleGauge(String path, ResourceType type, long transfer) {
        return registerHatch(path, HatchChannelDeclaration.custom("supply", type, HatchDirection.INPUT, "g".repeat(32), 1000, transfer));
    }

    private static DeferredBlock<? extends Block> registerHatch(String path, HatchChannelDeclaration... channels) {
        var spec = ExternalHatchSpec.builder(ResourceLocation.fromNamespaceAndPath("mmcece_testaddon", path));
        for (var channel : channels) {
            spec.channel(channel);
        }
        return HatchRegistration.register(BLOCKS, spec.build());
    }

    static RegisteredHatches requireRegisteredHatches() {
        if (registeredHatches == null) {
            throw new IllegalStateException("External hatch GameTest add-on was not enabled during mod construction");
        }
        return registeredHatches;
    }

    private static HatchChannelDeclaration channel(String id, ResourceType resource, HatchDirection direction, String tier) {
        return HatchChannelDeclaration.preset(id, resource, direction, tier);
    }

    private static void registerItem(String path, DeferredBlock<? extends Block> block) {
        ITEMS.register(path, () -> new BlockItem(block.get(), new Item.Properties()));
    }

    @GameTest(template = "empty16")
    public static void registeredDefinitionsRetainStartupIdentities(GameTestHelper helper) {
        MachineControllerItem controllerItem = MachineRegistries.CONTROLLER.item().get();
        helper.assertTrue(controllerItem.getBlock() == MachineRegistries.CONTROLLER.get(), "Controller block item");
        helper.assertTrue(!MachineRegistries.BLUEPRINTS.isEmpty(), "Missing startup fixture");
        helper.assertTrue(MachineRegistries.BLUEPRINTS.size() == DedicatedControllerCatalog.machines().size(), "Blueprint count");
        for (var machine : DedicatedControllerCatalog.machines()) {
            var id = machine.id();
            var blueprint = MachineRegistries.BLUEPRINTS.get(id);
            helper.assertTrue(blueprint.id().equals(ResourceLocation.fromNamespaceAndPath("mmcece", "blueprint/" + id.getNamespace() + "/" + id.getPath())), "Blueprint path " + id);
            helper.assertTrue(blueprint.get().machineId().equals(id), "Blueprint identity " + id);
        }
        var fixture = ResourceLocation.parse("mmcece:test_combined_transfer");
        var entries = DedicatedControllerCatalog.entries();
        helper.assertTrue(entries.stream().anyMatch(entry -> entry.machine().equals(fixture) && !entry.factory()), "Missing ordinary controller for " + fixture);
        helper.assertTrue(entries.stream().anyMatch(entry -> entry.machine().equals(fixture) && entry.factory()), "Missing factory controller for " + fixture);
        for (var entry : entries) {
            EntityBlockEntry<?, ?, DedicatedControllerItem> block;
            EntityBlockEntry<?, ?, ?> primary;
            if (entry.factory()) {
                block = MachineRegistries.DEDICATED_FACTORIES.get(entry.id());
                primary = MachineRegistries.FACTORY_CONTROLLER;
            } else {
                block = MachineRegistries.DEDICATED_CONTROLLERS.get(entry.id());
                primary = MachineRegistries.CONTROLLER;
            }
            helper.assertTrue(block != null && block.id().getPath().equals(entry.registryPath()), "Controller path " + entry.id());
            helper.assertTrue(block.entityType() == primary.entityType() && primary.entityType().isValid(block.get().defaultBlockState()), "Controller family " + entry.id());
            DedicatedControllerItem item = block.itemHolder().get();
            helper.assertTrue(item.getBlock() == block.get() && item.entry().equals(entry), "Controller item " + entry.id());
        }
        for (var hatch : MachineRegistries.HATCHES.values()) {
            helper.assertTrue(hatch.entityType() == MachineRegistries.HATCH_ENTITY.get() && hatch.entityType().isValid(hatch.get().defaultBlockState()), "Hatch family " + hatch.id());
            helper.assertTrue(hatch.menu(MachineMenu.RESOURCE).isBound() && hatch.menu(MachineMenu.HATCH).isBound() && hatch.menu(MachineMenu.GROUP_INPUT).isBound(), "Hatch menus " + hatch.id());
            helper.assertTrue(hatch.itemHolder().get().getBlock() == hatch.get(), "Hatch item " + hatch.id());
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void starlightInputAndOutputShareMenu(GameTestHelper helper) {
        if (Mods.ASTRAL_SORCERY.isLoaded()) {
            helper.assertTrue(MachineRegistries.STARLIGHT_INPUT.menu(MachineMenu.STARLIGHT).isBound(), "Starlight input menu");
            helper.assertTrue(MachineRegistries.STARLIGHT_OUTPUT.menu(MachineMenu.STARLIGHT).isBound(), "Starlight output menu");
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void onlyNetworkInputsExposeGroupMenu(GameTestHelper helper) {
        if (MachineNetworkPlatform.available()) {
            verifyNetworkMenus(helper, HatchKind.ITEM_INPUT, HatchKind.ITEM_OUTPUT);
            verifyNetworkMenus(helper, HatchKind.FLUID_INPUT, HatchKind.FLUID_OUTPUT);
            if (MachineNetworkPlatform.chemicalAvailable()) {
                verifyNetworkMenus(helper, HatchKind.CHEMICAL_INPUT, HatchKind.CHEMICAL_OUTPUT);
            }
        }
        helper.succeed();
    }

    private static void verifyNetworkMenus(GameTestHelper helper, HatchKind inputKind, HatchKind outputKind) {
        var input = MachineRegistries.NETWORK_HATCHES.get(HatchBlockVariants.networkPath(inputKind));
        var output = MachineRegistries.NETWORK_HATCHES.get(HatchBlockVariants.networkPath(outputKind));
        helper.assertTrue(input != null && input.menu(MachineMenu.NETWORK_HATCH).isBound(), "Network menu for " + inputKind);
        helper.assertTrue(output != null && output.menu(MachineMenu.NETWORK_HATCH).isBound(), "Network menu for " + outputKind);
        helper.assertTrue(input.menu(MachineMenu.GROUP_INPUT).isBound(), "Group menu for " + inputKind);
        helper.assertTrue(!output.menus().contains(MachineMenu.GROUP_INPUT), "Unexpected group menu for " + outputKind);
    }

    @GameTest(template = "empty16")
    public static void addonHatchesBindSharedEntityCapabilitiesAndCatalogMetadata(GameTestHelper helper) {
        var hatches = requireRegisteredHatches();
        var origin = helper.absolutePos(new BlockPos(2, 2, 2));
        verifyHatch(helper, origin, hatches.mixedHatch(), List.of("items", "water"), true, true, false, false);
        verifyHatch(helper, origin.east(), hatches.duplexBus(), List.of("in", "out"), true, false, false, false);
        verifyHatch(helper, origin.east(2), hatches.multiHatch(), List.of("in", "out", "gas"), true, false, false, true);
        verifyHatch(helper, origin.east(3), hatches.energyFluidHatch(), List.of("energy", "fluid"), false, true, true, false);
        verifyDefaultBlockItemTooltips(helper, hatches.duplexBus());
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void combinedInputsMatchBothAliasesAndKeepAllChannels(GameTestHelper helper) {
        var hatches = requireRegisteredHatches();
        var mixed = hatches.mixedHatch().get();
        var state = mixed.defaultBlockState();
        var parts = MachineDefinitionParser.parse(ResourceLocation.parse("mmcece_testaddon:alias_check"), JsonParser.parseString("""
                {"parts":[
                  {"offset":[1,0,0],"block":"item_input"},
                  {"offset":[2,0,0],"block":"fluid_input"},
                  {"offset":[3,0,0],"block":["item_input","fluid_input","minecraft:stone"]},
                  {"offset":[4,0,0],"block":"mmcece_testaddon:mixed_hatch"}
                ]}
                """).getAsJsonObject()).parts();
        for (var part : parts) {
            helper.assertTrue(part.rule().matches(state), "Mixed input did not match " + part.id());
            var resolved = part.resolveHatch(mixed);
            helper.assertTrue(
                    resolved.acceptsHatch(HatchKind.ITEM_INPUT) && resolved.acceptsHatch(HatchKind.FLUID_INPUT),
                    "Alias matching discarded a channel at " + part.id());
        }
        helper.assertTrue(
                parts.get(2).rule().alternatives().stream().filter(candidate -> candidate.block() == mixed).count() == 1,
                "Overlapping aliases must expand the mixed hatch exactly once");
        helper.assertTrue(
                !parts.get(3).rule().matches(hatches.duplexBus().get().defaultBlockState()),
                "Exact mixed hatch ID accepted another item input");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void sparkManaOutputItemShowsStorageTooltip(GameTestHelper helper) {
        if (!Mods.BOTANIA.isLoaded()) {
            helper.succeed();
            return;
        }
        var stack = new ItemStack(MachineRegistries.SPARK_MANA_OUTPUT.get());
        var tooltip = new ArrayList<Component>();
        stack.getItem().appendHoverText(stack, Item.TooltipContext.EMPTY, tooltip, TooltipFlag.NORMAL);
        helper.assertTrue(tooltip.size() == 1, "Spark mana output item must show its storage tooltip");
        helper.succeed();
    }

    private static void verifyDefaultBlockItemTooltips(GameTestHelper helper, DeferredBlock<? extends Block> holder) {
        var stack = new ItemStack(holder.get());
        var tooltip = new ArrayList<Component>();
        stack.getItem().appendHoverText(stack, Item.TooltipContext.EMPTY, tooltip, TooltipFlag.NORMAL);
        helper.assertTrue(tooltip.size() == 3, "Default external BlockItem must show all input and output channel details");
    }

    record RegisteredHatches(
                             DeferredBlock<? extends Block> mixedHatch,
                             DeferredBlock<? extends Block> duplexBus,
                             DeferredBlock<? extends Block> multiHatch,
                             DeferredBlock<? extends Block> energyFluidHatch,
                             DeferredBlock<? extends Block> poweredBus,
                             DeferredBlock<? extends Block> dualInput,
                             DeferredBlock<? extends Block> energyPair,
                             List<DeferredBlock<? extends Block>> singleGauges) {}

    private static void verifyHatch(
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
        helper.assertTrue(block instanceof MachineHatchBlock, "External port must be a MachinePortBlock instance");
        var entity = helper.getLevel().getBlockEntity(position);
        helper.assertTrue(entity instanceof MachineHatchBlockEntity, "Shared port entity missing");
        var hatch = (MachineHatchBlockEntity) entity;
        helper.assertTrue(hatch.hatchChannels().stream().map(channel -> channel.id()).toList().equals(channels), "Channel order changed");
        for (var kind : HatchKind.values()) {
            boolean expected = hatch.hatchChannels().stream().anyMatch(channel -> channel.kind() == kind);
            helper.assertTrue(((HatchBlock) block).matchesAlias(kind) == expected, "Wrong alias for " + holder.getId() + " / " + kind);
            helper.assertTrue(
                    HatchBlockVariants.forKind(kind).ids().contains(holder.getId()) == expected,
                    "Wrong assembly candidate for " + holder.getId() + " / " + kind);
        }
        var exported = RangedSelectionService.exportPart(block.defaultBlockState(), MachineOrientation.IDENTITY, BlockPos.ZERO);
        helper.assertTrue(exported.get("block").getAsString().equals(holder.getId().toString()), "Combined hatch export must preserve its full block ID");
        helper.assertTrue(
                MachineRegistries.BLOCK_CATALOG.hasMachineTint(block),
                "External port tint metadata missing");
        long revision = StructureService.worldRevision(helper.getLevel());
        hatch.setMachineColor(0x38A6D2);
        helper.assertTrue(
                StructureService.worldRevision(helper.getLevel()) == revision + channels.size(),
                "Color change must notify each external port channel once");
        helper.assertTrue(
                MachineRegistries.BLOCK_CATALOG.visibilityModels().contains(holder.getId()),
                "External port visibility metadata missing");
        helper.assertTrue(
                ((MachineHatchBlock) block).getTicker(
                        helper.getLevel(),
                        block.defaultBlockState(),
                        MachineRegistries.HATCH_ENTITY.get()) != null,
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
                hatch.hatchChannels().stream().anyMatch(channel -> channel.kind().resource() == ResourceType.CHEMICAL) == chemical,
                "External chemical channel mismatch");
    }
}
