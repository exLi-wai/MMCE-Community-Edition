package com.lw.modularmachine.registry;

import static com.lw.modularmachine.registry.MachineRegistries.BLOCKS;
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
import static com.lw.modularmachine.registry.MachineRegistries.SMART_INTERFACE;
import static com.lw.modularmachine.registry.MachineRegistries.UPGRADE_BUSES;
import com.lw.modularmachine.api.component.ResourceType;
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
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.EmberHatchTier;
import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.network.MachineNetworkPlatform;
import com.lw.modularmachine.machine.parallel.ParallelControllerTier;
import com.lw.modularmachine.machine.upgrade.UpgradeBusTier;
import com.lw.modularmachine.util.Mods;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * Ordered block/item variants; called from the identity table after its base
 * holders exist.
 */
final class MachineContentRegistration {
  private MachineContentRegistration() {
  }

  private static final Map<Block, ResourceLocation> CASING_MODELS = new IdentityHashMap<>();

  static Map<Block, ResourceLocation> casingModels() {
    return Collections.unmodifiableMap(CASING_MODELS);
  }

  static <B extends MMBaseBlock<?>> DeferredBlock<B> block(String name, float strength, Function<BlockBehaviour.Properties, B> factory) {
    return BLOCKS.register(name, () -> factory.apply(properties().strength(strength, 10F)));
  }

  static <B extends MMBaseBlock<?>> DeferredBlock<B> casing(String name, float strength, Function<BlockBehaviour.Properties, B> factory) {
    return BLOCKS.register(name, id -> {
      B block = factory.apply(properties().strength(strength, 10F));
      CASING_MODELS.put(block, id);
      return block;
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
    ITEMS.registerSimpleBlockItem(SMART_INTERFACE);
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
      variant(MachineRegistries.EMBER_INPUT_HATCHES, id, casing(id, 3F, p -> new EmberInputHatchBlock(p, tier)));
    }
  }

  static <B extends MMBaseBlock<?>> DeferredBlock<B> pattern(String id, Function<BlockBehaviour.Properties, B> factory) {
    if (!Mods.AE2.isLoaded()) {
      return null;
    }
    return block(id, 3F, factory);
  }

  static DeferredBlock<LaserInputHatchBlock> laserInput() {
    if (!Mods.MEKANISM.isLoaded()) {
      return null;
    }
    return casing("laser_input_hatch", 3F, LaserInputHatchBlock::new);
  }

  static <B extends MMBaseBlock<?>> DeferredBlock<B> hatch(Mods dependency, String id, Function<BlockBehaviour.Properties, B> factory) {
    if (!dependency.isLoaded()) {
      return null;
    }
    return variant(MachineRegistries.TICKING_RECIPE_HATCHES, id, casing(id, 3F, factory));
  }

  static DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> worldHatch(Mods dependency, String id) {
    if (!dependency.isLoaded()) {
      return null;
    }
    return variant(CASINGS, id, casing(id, 3F, RecipeResourceHatchBlock::new));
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
        var factory = block(path, 5F, p -> new FactoryControllerBlock(p, entry));
        DEDICATED_FACTORIES.put(entry.id(), factory);
        controller = factory;
      } else {
        var machine = block(path, 5F, p -> new MachineControllerBlock(p, entry));
        DEDICATED_CONTROLLERS.put(entry.id(), machine);
        controller = machine;
      }
      item(controller, (block, properties) -> new DedicatedControllerItem(block, properties, entry));
    }
  }

  private static void registerParallelControllers() {
    for (var tier : ParallelControllerTier.values()) {
      String id = "parallel_controller_" + tier.path();
      variant(PARALLEL_CONTROLLERS, id, block(id, 5F, p -> new ParallelControllerBlock(p, tier)));
    }
  }

  private static void registerUpgradeBuses() {
    for (var tier : UpgradeBusTier.values()) {
      String id = "upgrade_bus_" + tier.name().toLowerCase(Locale.ROOT);
      variant(UPGRADE_BUSES, id, block(id, 3F, p -> new UpgradeBusBlock(p, tier)));
    }
  }

  private static void registerCasings() {
    variant(CASINGS, "environment_hatch", MachineRegistries.ENVIRONMENT_HATCH);
    for (String name : new String[]{"plain", "vent", "firebox", "gearbox", "reinforced", "circuitry"}) {
      String id = "machine_casing_" + name;
      variant(CASINGS, name, casing(id, 2F, MachineCasingBlock::new));
    }
  }

  private static void registerResourcePorts() {
    for (PortKind kind : PortKind.values()) {
      if (kind.resource() == ResourceType.CHEMICAL && !ChemicalPlatform.available()) {
        continue;
      }
      for (HatchTier tier : HatchTier.forResource(kind.resource())) {
        String id = kind.path() + "_" + tier.name();
        variant(PORTS, id, block(id, 3F, p -> new MachinePortBlock(p, kind, tier)));
      }
    }
  }

  private static void registerNetworkPorts() {
    if (MachineNetworkPlatform.available()) {
      for (PortKind kind : new PortKind[]{
              PortKind.ITEM_INPUT,
              PortKind.ITEM_OUTPUT,
              PortKind.FLUID_INPUT,
              PortKind.FLUID_OUTPUT,
              PortKind.CHEMICAL_INPUT,
              PortKind.CHEMICAL_OUTPUT
      }) {
        if (kind.resource() == ResourceType.CHEMICAL && !MachineNetworkPlatform.chemicalAvailable()) {
          continue;
        }
        String direction = kind.isInput() ? "input" : "output";
        String id = "me_" + kind.resource().name().toLowerCase(Locale.ROOT) + "_" + direction + "_bus";
        var port = block(id, 3F, p -> new NetworkPortBlock(p, kind));
        NETWORK_PORTS.put(id, port);
        item(port, NetworkPortBlockItem::new);
      }
    }
  }

  private static BlockBehaviour.Properties properties() {
    return BlockBehaviour.Properties.of().mapColor(MapColor.METAL).sound(SoundType.METAL).requiresCorrectToolForDrops();
  }
}
