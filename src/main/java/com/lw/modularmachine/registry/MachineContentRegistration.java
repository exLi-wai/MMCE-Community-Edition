package com.lw.modularmachine.registry;

import com.lw.modularmachine.api.port.ExternalPortSpec;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.block.RecipeResourceHatchBlock;
import com.lw.modularmachine.block.ae2.NetworkPortBlock;
import com.lw.modularmachine.block.astralsorcery.StarlightHatchBlock;
import com.lw.modularmachine.block.embers.EmberInputHatchBlock;
import com.lw.modularmachine.block.mekanism.LaserInputHatchBlock;
import com.lw.modularmachine.block.mmcece.MachineCasingBlock;
import com.lw.modularmachine.block.mmcece.MachinePortBlock;
import com.lw.modularmachine.block.mmcece.UpgradeBusBlock;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.ParallelControllerBlock;
import com.lw.modularmachine.block.thaumaturge.EssentiaHatchBlock;
import com.lw.modularmachine.blockentity.appliedthaumaturge.MeEssentiaHatch;
import com.lw.modularmachine.blockentity.mmcece.MachineCasingBlockEntity;
import com.lw.modularmachine.item.MachineBlueprintItem;
import com.lw.modularmachine.item.ae2.NetworkPortBlockItem;
import com.lw.modularmachine.item.ae2.PatternMirrorBlockItem;
import com.lw.modularmachine.item.ae2.PatternProviderBlockItem;
import com.lw.modularmachine.item.controller.ControllerBlockItem;
import com.lw.modularmachine.item.controller.DedicatedControllerItem;
import com.lw.modularmachine.item.controller.MachineControllerItem;
import com.lw.modularmachine.machine.component.EmberHatchTier;
import com.lw.modularmachine.machine.component.PortBlockVariants;
import com.lw.modularmachine.machine.component.PortDefinition;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.parallel.ParallelControllerTier;
import com.lw.modularmachine.machine.upgrade.UpgradeBusTier;
import com.lw.modularmachine.registry.MachineBlockCatalog.BlockPresentation;
import com.lw.modularmachine.registry.MachineBlockCatalog.CreativeSection;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

import static com.lw.modularmachine.registry.MachineRegistries.BLOCKS;
import static com.lw.modularmachine.registry.MachineRegistries.BLOCK_CATALOG;
import static com.lw.modularmachine.registry.MachineRegistries.BLUEPRINTS;
import static com.lw.modularmachine.registry.MachineRegistries.CASINGS;
import static com.lw.modularmachine.registry.MachineRegistries.CONTROLLER;
import static com.lw.modularmachine.registry.MachineRegistries.DEDICATED_CONTROLLERS;
import static com.lw.modularmachine.registry.MachineRegistries.DEDICATED_FACTORIES;
import static com.lw.modularmachine.registry.MachineRegistries.FACTORY_CONTROLLER;
import static com.lw.modularmachine.registry.MachineRegistries.ITEMS;
import static com.lw.modularmachine.registry.MachineRegistries.ME_PATTERN_MIRROR;
import static com.lw.modularmachine.registry.MachineRegistries.ME_PATTERN_PROVIDER;
import static com.lw.modularmachine.registry.MachineRegistries.NETWORK_PORTS;
import static com.lw.modularmachine.registry.MachineRegistries.PARALLEL_CONTROLLERS;
import static com.lw.modularmachine.registry.MachineRegistries.PORTS;
import static com.lw.modularmachine.registry.MachineRegistries.UPGRADE_BUSES;

/**
 * Ordered block/item variants; called from the identity table after its base
 * holders exist.
 */
final class MachineContentRegistration {

    private MachineContentRegistration() {}

    static <B extends MMBaseBlock<?>> DeferredBlock<B> block(String name, float strength, Function<BlockBehaviour.Properties, B> factory, CreativeSection section) {
        var holder = registerBlock(name, strength, factory, section.presentation);
        BLOCK_CATALOG.declare(section, holder);

        return holder;
    }

    private static <B extends MMBaseBlock<?>> DeferredBlock<B> registerBlock(String name, float strength, Function<BlockBehaviour.Properties, B> factory, BlockPresentation presentation) {
        return BLOCKS.register(name, id -> {
            B block = factory.apply(properties().strength(strength, 10F));
            BLOCK_CATALOG.add(block, id, presentation);

            return block;
        });
    }

    static DeferredBlock<MachinePortBlock> externalPort(DeferredRegister.Blocks blocks, ExternalPortSpec spec, PortDefinition definition) {
        return blocks.register(spec.id().getPath(), id -> {
            var port = MachinePortBlock.external(properties().strength(3F, 10F), definition);
            BLOCK_CATALOG.addExternalPort(port, id);

            return port;
        });
    }

    private static void item(DeferredBlock<?> block, BiFunction<Block, Item.Properties, BlockItem> factory) {
        ITEMS.register(block.getId().getPath(), () -> factory.apply(block.get(), new Item.Properties()));
    }

    private static <B extends MMBaseBlock<?>> DeferredBlock<B> variant(Map<String, ? super DeferredBlock<B>> group, String key, DeferredBlock<B> block) {
        group.put(key, block);
        ITEMS.registerSimpleBlockItem(block);
        return block;
    }

    static void registerVariants() {
        // These items historically follow the first addon hatches, in this order.
        if (ME_PATTERN_PROVIDER != null) {
            item(ME_PATTERN_PROVIDER, PatternProviderBlockItem::new);
            item(ME_PATTERN_MIRROR, PatternMirrorBlockItem::new);
        }
        item(CONTROLLER, MachineControllerItem::new);
        item(FACTORY_CONTROLLER, ControllerBlockItem::new);
        if (MachineRegistries.LASER_INPUT_HATCH != null) {
            ITEMS.registerSimpleBlockItem(MachineRegistries.LASER_INPUT_HATCH);
        }
        registerParallelControllers();
        registerUpgradeBuses();
        registerCasings();
        registerResourcePorts();
        registerNetworkPorts();
        registerEmberHatches();
    }

    private static void registerEmberHatches() {
        if (!Mods.EMBERS.isLoaded()) {
            return;
        }
        for (var tier : EmberHatchTier.values()) {
            String id = "ember_input_hatch_" + tier.path();
            var hatch = block(id, 3F, p -> new EmberInputHatchBlock(p, tier), CreativeSection.EMBER_HATCHES);
            variant(MachineRegistries.EMBER_INPUT_HATCHES, id, hatch);
        }
    }

    static <B extends MMBaseBlock<?>> DeferredBlock<B> pattern(String id, Function<BlockBehaviour.Properties, B> factory) {
        if (!Mods.AE2.isLoaded()) {
            return null;
        }
        return block(id, 3F, factory, CreativeSection.PATTERN_BLOCKS);
    }

    static DeferredBlock<LaserInputHatchBlock> laserInput() {
        if (!Mods.MEKANISM.isLoaded()) {
            return null;
        }
        return block("laser_input_hatch", 3F, LaserInputHatchBlock::new, CreativeSection.LASER_HATCH);
    }

    static <B extends MMBaseBlock<?>> DeferredBlock<B> hatch(Mods dependency, String id, Function<BlockBehaviour.Properties, B> factory) {
        return hatch(dependency, id, factory, CreativeSection.TICKING_HATCHES, MachineRegistries.TICKING_RECIPE_HATCHES);
    }

    static DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> worldHatch(Mods dependency, String id) {
        return hatch(dependency, id, RecipeResourceHatchBlock::new, CreativeSection.CASINGS, CASINGS);
    }

    private static <B extends MMBaseBlock<?>> DeferredBlock<B> hatch(Mods dependency, String id, Function<BlockBehaviour.Properties, B> factory, CreativeSection section, Map<String, ? super DeferredBlock<B>> group) {
        if (!dependency.isLoaded()) {
            return null;
        }
        return variant(group, id, block(id, 3F, factory, section));
    }

    static <T extends BlockEntity> DeferredBlock<StarlightHatchBlock<T>> starlight(String id, boolean input) {
        return hatch(Mods.ASTRAL_SORCERY, id, properties -> new StarlightHatchBlock<>(properties, input));
    }

    static DeferredBlock<EssentiaHatchBlock<MeEssentiaHatch>> meEssentia(String id) {
        if (!Mods.AE2.isLoaded() || !Mods.THAUMATURGE.isLoaded()) {
            return null;
        }
        return hatch(Mods.APPLIED_THAUMATURGE, id, EssentiaHatchBlock::new);
    }

    static void registerMachines(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            registerBlueprints();
            registerDedicatedControllers();
        }
    }

    private static void registerBlueprints() {
        for (var machine : DedicatedControllerCatalog.machines()) {
            String path = "blueprint/" + machine.id().getNamespace() + "/" + machine.id().getPath();
            var blueprint = ITEMS.register(path, () -> new MachineBlueprintItem(new Item.Properties().stacksTo(16), machine));
            BLUEPRINTS.put(machine.id(), blueprint);
        }
    }

    private static void registerDedicatedControllers() {
        for (var entry : DedicatedControllerCatalog.entries()) {
            String path = entry.registryPath();
            DeferredBlock<?> controller;
            if (entry.factory()) {
                var factory = registerBlock(path, 5F, p -> new FactoryControllerBlock(p, entry), BlockPresentation.COMPONENT);
                DEDICATED_FACTORIES.put(entry.id(), factory);
                controller = factory;
            } else {
                var machine = registerBlock(path, 5F, p -> new MachineControllerBlock(p, entry), BlockPresentation.COMPONENT);
                DEDICATED_CONTROLLERS.put(entry.id(), machine);
                controller = machine;
            }
            item(controller, (block, properties) -> new DedicatedControllerItem(block, properties, entry));
        }
    }

    private static void registerParallelControllers() {
        for (var tier : ParallelControllerTier.values()) {
            String id = "parallel_controller_" + tier.path();
            var controller = block(id, 5F, p -> new ParallelControllerBlock(p, tier), CreativeSection.PARALLEL_CONTROLLERS);
            variant(PARALLEL_CONTROLLERS, id, controller);
        }
    }

    private static void registerUpgradeBuses() {
        for (var tier : UpgradeBusTier.values()) {
            String id = "upgrade_bus_" + tier.name().toLowerCase(Locale.ROOT);
            var bus = block(id, 3F, p -> new UpgradeBusBlock(p, tier), CreativeSection.UPGRADE_BUSES);
            variant(UPGRADE_BUSES, id, bus);
        }
    }

    private static void registerCasings() {
        variant(CASINGS, "environment_hatch", MachineRegistries.ENVIRONMENT_HATCH);
        for (String name : new String[] { "plain", "vent", "firebox", "gearbox", "reinforced", "circuitry" }) {
            String id = "machine_casing_" + name;
            variant(CASINGS, name, block(id, 2F, MachineCasingBlock::new, CreativeSection.CASINGS));
        }
    }

    private static void registerResourcePorts() {
        for (PortKind kind : PortKind.values()) {
            PortBlockVariants.forKind(kind).tiers().forEach((tier, location) -> {
                String id = location.getPath();
                var port = block(id, 3F, p -> new MachinePortBlock(p, kind, tier), CreativeSection.RESOURCE_PORTS);
                variant(PORTS, id, port);
            });
        }
    }

    private static void registerNetworkPorts() {
        for (PortKind kind : PortKind.values()) {
            PortBlockVariants.forKind(kind).network().ifPresent(location -> {
                String id = location.getPath();
                var port = block(id, 3F, p -> new NetworkPortBlock(p, kind), CreativeSection.NETWORK_PORTS);
                NETWORK_PORTS.put(id, port);
                item(port, NetworkPortBlockItem::new);
            });
        }
    }

    private static BlockBehaviour.Properties properties() {
        return BlockBehaviour.Properties.of().mapColor(MapColor.METAL).sound(SoundType.METAL).requiresCorrectToolForDrops();
    }
}
