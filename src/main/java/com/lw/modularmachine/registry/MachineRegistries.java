package com.lw.modularmachine.registry;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.block.RecipeResourceHatchBlock;
import com.lw.modularmachine.block.ae2.NetworkHatchBlock;
import com.lw.modularmachine.block.ae2.PatternMirrorBlock;
import com.lw.modularmachine.block.ae2.PatternProviderBlock;
import com.lw.modularmachine.block.astralsorcery.StarlightHatchBlock;
import com.lw.modularmachine.block.botania.SparkManaHatchBlock;
import com.lw.modularmachine.block.embers.EmberInputHatchBlock;
import com.lw.modularmachine.block.mekanism.LaserInputHatchBlock;
import com.lw.modularmachine.block.mmcece.MachineCasingBlock;
import com.lw.modularmachine.block.mmcece.MachineHatchBlock;
import com.lw.modularmachine.block.mmcece.UpgradeBusBlock;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.ParallelControllerBlock;
import com.lw.modularmachine.block.neovitae.LifeEssenceHatchBlock;
import com.lw.modularmachine.block.neovitae.MeteorHatchBlock;
import com.lw.modularmachine.block.pneumaticcraft.CompressedAirHatchBlock;
import com.lw.modularmachine.block.thaumaturge.EssentiaHatchBlock;
import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.appliedthaumaturge.MeEssentiaHatch;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightInputHatch;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightOutputHatch;
import com.lw.modularmachine.blockentity.botania.SparkManaHatchBlockEntity;
import com.lw.modularmachine.blockentity.embers.EmberInputHatchBlockEntity;
import com.lw.modularmachine.blockentity.mekanism.HeatHatchBlockEntity;
import com.lw.modularmachine.blockentity.mekanism.LaserInputHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineCasingBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.ParallelControllerBlockEntity;
import com.lw.modularmachine.blockentity.naturesaura.AuraInputHatchBlockEntity;
import com.lw.modularmachine.blockentity.neovitae.LifeEssenceHatchBlockEntity;
import com.lw.modularmachine.blockentity.neovitae.MeteorHatchBlockEntity;
import com.lw.modularmachine.blockentity.pneumaticcraft.CompressedAirHatchBlockEntity;
import com.lw.modularmachine.blockentity.thaumaturge.PipeEssentiaHatch;
import com.lw.modularmachine.item.ConfigurationCardItem;
import com.lw.modularmachine.item.MachineBlueprintItem;
import com.lw.modularmachine.item.tool.MachineConstructionTool;
import com.lw.modularmachine.item.tool.MachineWrenchItem;
import com.lw.modularmachine.item.tool.RangedConstructToolItem;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.menu.controller.MachineControllerMenu;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.menu.hatch.LegacyHatchMenu;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;
import com.lw.modularmachine.menu.network.PatternProviderMenu;
import com.lw.modularmachine.menu.upgrade.UpgradeBusMenu;
import com.lw.modularmachine.registry.MachineBlockCatalog.CreativeSection;
import com.lw.modularmachine.registry.MachineBlockEntityFactories.Factory;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

import static com.lw.modularmachine.registry.MachineBlockEntityFactories.entity;
import static com.lw.modularmachine.registry.MachineContentRegistration.block;
import static com.lw.modularmachine.registry.MachineContentRegistration.hatch;
import static com.lw.modularmachine.registry.MachineContentRegistration.meEssentia;
import static com.lw.modularmachine.registry.MachineContentRegistration.pattern;
import static com.lw.modularmachine.registry.MachineContentRegistration.starlight;
import static com.lw.modularmachine.registry.MachineContentRegistration.worldHatch;

/**
 * Ordered registration identities; declaration implementations live in focused
 * registry helpers.
 */
public final class MachineRegistries {

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ModularMachine.MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ModularMachine.MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister
            .create(Registries.BLOCK_ENTITY_TYPE, ModularMachine.MODID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister
            .create(Registries.MENU, ModularMachine.MODID);
    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister
            .create(Registries.CREATIVE_MODE_TAB, ModularMachine.MODID);
    public static final MachineBlockCatalog BLOCK_CATALOG = new MachineBlockCatalog();
    /**
     * Read-only after block registration. Independent of entity types and ticking.
     */
    public static final Map<Block, ResourceLocation> CASING_MODELS = BLOCK_CATALOG.casingModels();
    public static final Map<String, DeferredBlock<MachineControllerBlock>> DEDICATED_CONTROLLERS = new LinkedHashMap<>();
    public static final Map<String, DeferredBlock<FactoryControllerBlock>> DEDICATED_FACTORIES = new LinkedHashMap<>();
    public static final Map<ResourceLocation, DeferredItem<MachineBlueprintItem>> BLUEPRINTS = new LinkedHashMap<>();
    public static final Map<String, DeferredBlock<? extends MMBaseBlock<MachineCasingBlockEntity>>> CASINGS = new LinkedHashMap<>();
    public static final Map<String, DeferredBlock<MachineHatchBlock>> HATCHES = new LinkedHashMap<>();
    public static final Map<String, DeferredBlock<NetworkHatchBlock>> NETWORK_HATCHES = new LinkedHashMap<>();
    public static final Map<String, DeferredBlock<EmberInputHatchBlock>> EMBER_INPUT_HATCHES = new LinkedHashMap<>();
    public static final Map<String, DeferredBlock<? extends MMBaseBlock<?>>> TICKING_RECIPE_HATCHES = new LinkedHashMap<>();
    public static final Map<String, DeferredBlock<UpgradeBusBlock>> UPGRADE_BUSES = new LinkedHashMap<>();
    public static final Map<String, DeferredBlock<ParallelControllerBlock>> PARALLEL_CONTROLLERS = new LinkedHashMap<>();

    public static final DeferredBlock<MachineControllerBlock> CONTROLLER = block(
            "machine_controller",
            5F,
            MachineControllerBlock::new,
            CreativeSection.CONTROLLERS);
    public static final DeferredBlock<FactoryControllerBlock> FACTORY_CONTROLLER = block(
            "factory_controller",
            5F,
            FactoryControllerBlock::new,
            CreativeSection.CONTROLLERS);
    public static final DeferredItem<Item> MODULARIUM_INGOT = ITEMS.registerSimpleItem("modularium_ingot");
    public static final DeferredItem<MachineWrenchItem> WRENCH = ITEMS
            .register("machine_wrench", () -> new MachineWrenchItem(new Item.Properties().stacksTo(1)));
    public static final DeferredItem<ConfigurationCardItem> CONFIGURATION_CARD = ITEMS
            .register("configuration_card", () -> new ConfigurationCardItem(new Item.Properties().stacksTo(1)));
    public static final DeferredItem<MachineConstructionTool> PROJECTOR = ITEMS
            .register("machine_projector", () -> new MachineConstructionTool(new Item.Properties().stacksTo(1)));
    /**
     * Ranged tool identity with local selection previews and config export.
     */
    public static final DeferredItem<RangedConstructToolItem> RANGED_CONSTRUCT_TOOL = ITEMS
            .register("ranged_construct_tool", () -> new RangedConstructToolItem(new Item.Properties().stacksTo(1)));
    public static final DeferredBlock<MachineCasingBlock> ENVIRONMENT_HATCH = block(
            "environment_hatch",
            3F,
            MachineCasingBlock::new,
            CreativeSection.CASINGS);
    public static final DeferredBlock<LaserInputHatchBlock> LASER_INPUT_HATCH = MachineContentRegistration.laserInput();
    public static final DeferredBlock<SparkManaHatchBlock> SPARK_MANA_INPUT = hatch(
            Mods.BOTANIA,
            "spark_mana_input_hatch",
            SparkManaHatchBlock::new);
    public static final DeferredBlock<SparkManaHatchBlock> SPARK_MANA_OUTPUT = hatch(
            Mods.BOTANIA,
            "spark_mana_output_hatch",
            SparkManaHatchBlock::new);
    public static final DeferredBlock<RecipeResourceHatchBlock<AuraInputHatchBlockEntity>> AURA_INPUT = hatch(
            Mods.NATURES_AURA,
            "aura_input_hatch",
            RecipeResourceHatchBlock::new);

    public static final DeferredBlock<RecipeResourceHatchBlock<HeatHatchBlockEntity>> HEAT_INPUT = hatch(
            Mods.MEKANISM,
            "heat_input_hatch",
            RecipeResourceHatchBlock::new);
    public static final DeferredBlock<RecipeResourceHatchBlock<HeatHatchBlockEntity>> HEAT_OUTPUT = hatch(
            Mods.MEKANISM,
            "heat_output_hatch",
            RecipeResourceHatchBlock::new);

    public static final DeferredBlock<PatternProviderBlock> ME_PATTERN_PROVIDER = pattern(
            "me_pattern_provider",
            PatternProviderBlock::new);
    public static final DeferredBlock<CompressedAirHatchBlock> COMPRESSED_AIR_INPUT = hatch(
            Mods.PNEUMATIC_CRAFT,
            "compressed_air_input_hatch",
            CompressedAirHatchBlock::new);
    public static final DeferredBlock<CompressedAirHatchBlock> COMPRESSED_AIR_OUTPUT = hatch(
            Mods.PNEUMATIC_CRAFT,
            "compressed_air_output_hatch",
            CompressedAirHatchBlock::new);
    public static final DeferredBlock<PatternMirrorBlock> ME_PATTERN_MIRROR = pattern(
            "me_pattern_mirror",
            PatternMirrorBlock::new);

    static {
        MachineContentRegistration.registerVariants();
    }

    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> AURA_OUTPUT = worldHatch(
            Mods.NATURES_AURA,
            "aura_output_hatch");
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> WILL_INPUT = worldHatch(
            Mods.NEO_VITAE,
            "will_input_hatch");
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> WILL_OUTPUT = worldHatch(
            Mods.NEO_VITAE,
            "will_output_hatch");
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> MULTI_WILL_INPUT = worldHatch(
            Mods.NEO_VITAE,
            "multi_will_input_hatch");
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> MULTI_WILL_OUTPUT = worldHatch(
            Mods.NEO_VITAE,
            "multi_will_output_hatch");
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> VIS_INPUT = worldHatch(
            Mods.THAUMATURGE,
            "vis_input_hatch");
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> VIS_OUTPUT = worldHatch(
            Mods.THAUMATURGE,
            "vis_output_hatch");
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> FLUX_INPUT = worldHatch(
            Mods.THAUMATURGE,
            "flux_input_hatch");
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> FLUX_OUTPUT = worldHatch(
            Mods.THAUMATURGE,
            "flux_output_hatch");
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> CONSTELLATION = worldHatch(
            Mods.ASTRAL_SORCERY,
            "constellation_hatch");
    public static final DeferredBlock<StarlightHatchBlock<StarlightInputHatch>> STARLIGHT_INPUT = starlight(
            "starlight_input_hatch",
            true);
    public static final DeferredBlock<StarlightHatchBlock<StarlightInputHatch>> STARLIGHT_INPUT_TRAIT = starlight(
            "starlight_input_hatch_trait",
            true);
    public static final DeferredBlock<StarlightHatchBlock<StarlightInputHatch>> STARLIGHT_INPUT_BRILLIANT = starlight(
            "starlight_input_hatch_brilliant",
            true);
    public static final DeferredBlock<StarlightHatchBlock<StarlightOutputHatch>> STARLIGHT_OUTPUT = starlight(
            "starlight_output_hatch",
            false);

    public static final DeferredBlock<EssentiaHatchBlock<PipeEssentiaHatch>> ESSENTIA_INPUT = hatch(
            Mods.THAUMATURGE,
            "essentia_input_hatch",
            EssentiaHatchBlock::new);
    public static final DeferredBlock<EssentiaHatchBlock<PipeEssentiaHatch>> ESSENTIA_OUTPUT = hatch(
            Mods.THAUMATURGE,
            "essentia_output_hatch",
            EssentiaHatchBlock::new);
    public static final DeferredBlock<EssentiaHatchBlock<MeEssentiaHatch>> ME_ESSENTIA_INPUT = meEssentia(
            "me_essentia_input_bus");
    public static final DeferredBlock<EssentiaHatchBlock<MeEssentiaHatch>> ME_ESSENTIA_STOCK = meEssentia(
            "me_essentia_stock_bus");
    public static final DeferredBlock<EssentiaHatchBlock<MeEssentiaHatch>> ME_ESSENTIA_OUTPUT = meEssentia(
            "me_essentia_output_bus");

    public static final DeferredBlock<LifeEssenceHatchBlock> LIFE_ESSENCE_INPUT = hatch(
            Mods.NEO_VITAE,
            "life_essence_input_hatch",
            LifeEssenceHatchBlock::new);
    public static final DeferredBlock<LifeEssenceHatchBlock> LIFE_ESSENCE_OUTPUT = hatch(
            Mods.NEO_VITAE,
            "life_essence_output_hatch",
            LifeEssenceHatchBlock::new);
    public static final DeferredBlock<MeteorHatchBlock> METEOR_OUTPUT = hatch(
            Mods.NEO_VITAE,
            "meteor_output_hatch",
            MeteorHatchBlock::new);

    // Block entity types, in registration order.
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StarlightInputHatch>> STARLIGHT_INPUT_ENTITY = entity(
            "starlight_input_hatch",
            () -> new Factory<>(StarlightInputHatch.class, StarlightInputHatch::new),
            STARLIGHT_INPUT,
            STARLIGHT_INPUT_TRAIT,
            STARLIGHT_INPUT_BRILLIANT);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StarlightOutputHatch>> STARLIGHT_OUTPUT_ENTITY = entity(
            "starlight_output_hatch",
            () -> new Factory<>(StarlightOutputHatch.class, StarlightOutputHatch::new),
            STARLIGHT_OUTPUT);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PipeEssentiaHatch>> PIPE_ESSENTIA_ENTITY = entity(
            "essentia_hatch",
            () -> new Factory<>(PipeEssentiaHatch.class, PipeEssentiaHatch::new),
            ESSENTIA_INPUT,
            ESSENTIA_OUTPUT);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MeEssentiaHatch>> ME_ESSENTIA_ENTITY = entity(
            "me_essentia_bus",
            () -> new Factory<>(MeEssentiaHatch.class, MeEssentiaHatch::new),
            ME_ESSENTIA_INPUT,
            ME_ESSENTIA_STOCK,
            ME_ESSENTIA_OUTPUT);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MeteorHatchBlockEntity>> METEOR_ENTITY = entity(
            "meteor_output_hatch",
            () -> new Factory<>(MeteorHatchBlockEntity.class, MeteorHatchBlockEntity::new),
            METEOR_OUTPUT);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<LifeEssenceHatchBlockEntity>> LIFE_ESSENCE_ENTITY = entity(
            "life_essence_hatch",
            () -> new Factory<>(LifeEssenceHatchBlockEntity.class, LifeEssenceHatchBlockEntity::new),
            LIFE_ESSENCE_INPUT,
            LIFE_ESSENCE_OUTPUT);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PatternProviderBlockEntity>> PATTERN_PROVIDER_ENTITY = entity(
            "pattern_provider",
            () -> new Factory<>(PatternProviderBlockEntity.class, PatternProviderBlockEntity::new),
            () -> Stream.ofNullable(ME_PATTERN_PROVIDER));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PatternMirrorBlockEntity>> PATTERN_MIRROR_ENTITY = entity(
            "pattern_mirror",
            () -> new Factory<>(PatternMirrorBlockEntity.class, PatternMirrorBlockEntity::new),
            () -> Stream.ofNullable(ME_PATTERN_MIRROR));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineHatchBlockEntity>> HATCH_ENTITY = entity(
            "machine_port",
            () -> new Factory<>(MachineHatchBlockEntity.class, MachineHatchBlockEntity::new),
            () -> Stream.concat(HATCHES.values().stream(), ExternalHatchRegistrationRegistry.freeze().stream()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineCasingBlockEntity>> CASING_ENTITY = entity(
            "machine_casing",
            () -> new Factory<>(MachineCasingBlockEntity.class, MachineCasingBlockEntity::new),
            CASINGS.values());
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<LaserInputHatchBlockEntity>> LASER_INPUT_ENTITY = entity(
            "laser_input_hatch",
            () -> new Factory<>(LaserInputHatchBlockEntity.class, LaserInputHatchBlockEntity::new),
            LASER_INPUT_HATCH);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<EmberInputHatchBlockEntity>> EMBER_INPUT_ENTITY = entity(
            "ember_input_hatch",
            () -> new Factory<>(EmberInputHatchBlockEntity.class, EmberInputHatchBlockEntity::new),
            EMBER_INPUT_HATCHES.values());
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SparkManaHatchBlockEntity>> SPARK_MANA_ENTITY = entity(
            "spark_mana_hatch",
            () -> new Factory<>(SparkManaHatchBlockEntity.class, SparkManaHatchBlockEntity::new),
            SPARK_MANA_INPUT,
            SPARK_MANA_OUTPUT);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AuraInputHatchBlockEntity>> AURA_INPUT_ENTITY = entity(
            "aura_input_hatch",
            () -> new Factory<>(AuraInputHatchBlockEntity.class, AuraInputHatchBlockEntity::new),
            AURA_INPUT);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<HeatHatchBlockEntity>> HEAT_ENTITY = entity(
            "heat_hatch",
            () -> new Factory<>(HeatHatchBlockEntity.class, HeatHatchBlockEntity::new),
            HEAT_INPUT,
            HEAT_OUTPUT);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NetworkHatchBlockEntity>> NETWORK_HATCH_ENTITY = entity(
            "network_port",
            () -> new Factory<>(NetworkHatchBlockEntity.class, NetworkHatchBlockEntity::new),
            () -> NETWORK_HATCHES.values().stream());
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CompressedAirHatchBlockEntity>> COMPRESSED_AIR_ENTITY = entity(
            "compressed_air_hatch",
            () -> new Factory<>(CompressedAirHatchBlockEntity.class, CompressedAirHatchBlockEntity::new),
            COMPRESSED_AIR_INPUT,
            COMPRESSED_AIR_OUTPUT);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineControllerBlockEntity>> CONTROLLER_ENTITY = entity(
            "machine_controller",
            () -> new Factory<>(MachineControllerBlockEntity.class, MachineControllerBlockEntity::new),
            () -> Stream.concat(Stream.of(CONTROLLER), DEDICATED_CONTROLLERS.values().stream()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FactoryControllerBlockEntity>> FACTORY_CONTROLLER_ENTITY = entity(
            "factory_controller",
            () -> new Factory<>(FactoryControllerBlockEntity.class, FactoryControllerBlockEntity::new),
            () -> Stream.concat(Stream.of(FACTORY_CONTROLLER), DEDICATED_FACTORIES.values().stream()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<UpgradeBusBlockEntity>> UPGRADE_BUS_ENTITY = entity(
            "upgrade_bus",
            () -> new Factory<>(UpgradeBusBlockEntity.class, UpgradeBusBlockEntity::new),
            UPGRADE_BUSES.values());
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ParallelControllerBlockEntity>> PARALLEL_CONTROLLER_ENTITY = entity(
            "parallel_controller",
            () -> new Factory<>(ParallelControllerBlockEntity.class, ParallelControllerBlockEntity::new),
            PARALLEL_CONTROLLERS.values());

    // Menus
    public static final DeferredHolder<MenuType<?>, MenuType<PatternProviderMenu>> PATTERN_PROVIDER_MENU = MENUS
            .register("pattern_provider", () -> IMenuTypeExtension.create(PatternProviderMenu::fromNetwork));
    public static final DeferredHolder<MenuType<?>, MenuType<MachineHatchMenu>> HATCH_MENU = MENUS
            .register("machine_port", () -> IMenuTypeExtension.create(MachineHatchMenu::new));
    public static final DeferredHolder<MenuType<?>, MenuType<NetworkHatchMenu>> NETWORK_HATCH_MENU = MENUS
            .register("network_port", () -> IMenuTypeExtension.create(NetworkHatchMenu::new));
    public static final DeferredHolder<MenuType<?>, MenuType<GroupInputMenu>> GROUP_INPUT_MENU = MENUS
            .register("input_group", () -> IMenuTypeExtension.create(GroupInputMenu::new));
    public static final DeferredHolder<MenuType<?>, MenuType<MachineControllerMenu>> CONTROLLER_MENU = MENUS
            .register("machine_controller", () -> IMenuTypeExtension.create(MachineControllerMenu::new));
    public static final DeferredHolder<MenuType<?>, MenuType<MachineResourceMenu>> RESOURCE_MENU = MENUS
            .register("machine_resource", () -> IMenuTypeExtension.create(MachineResourceMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<LegacyHatchMenu>> LIFE_ESSENCE_MENU = MENUS.register(
            "life_essence_hatch",
            () -> new MenuType<>(LegacyHatchMenu.Kind.LIFE_ESSENCE::clientMenu, FeatureFlags.DEFAULT_FLAGS));

    public static final DeferredHolder<MenuType<?>, MenuType<LegacyHatchMenu>> COMPRESSED_AIR_MENU = MENUS.register(
            "compressed_air_hatch",
            () -> new MenuType<>(LegacyHatchMenu.Kind.COMPRESSED_AIR::clientMenu, FeatureFlags.DEFAULT_FLAGS));

    public static final DeferredHolder<MenuType<?>, MenuType<LegacyHatchMenu>> STARLIGHT_MENU = MENUS.register(
            "starlight_hatch",
            () -> new MenuType<>(LegacyHatchMenu.Kind.STARLIGHT::clientMenu, FeatureFlags.DEFAULT_FLAGS));

    public static final DeferredHolder<MenuType<?>, MenuType<FactoryControllerMenu>> FACTORY_CONTROLLER_MENU = MENUS
            .register("factory_controller", () -> IMenuTypeExtension.create(FactoryControllerMenu::new));
    public static final DeferredHolder<MenuType<?>, MenuType<UpgradeBusMenu>> UPGRADE_BUS_MENU = MENUS
            .register("upgrade_bus", () -> IMenuTypeExtension.create(UpgradeBusMenu::new));
    public static final DeferredHolder<MenuType<?>, MenuType<ParallelControllerMenu>> PARALLEL_CONTROLLER_MENU = MENUS
            .register("parallel_controller", () -> IMenuTypeExtension.create(ParallelControllerMenu::new));

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS
            .register("machines", MachineCreativeTab::create);

    private MachineRegistries() {}

    public static void register(IEventBus bus) {
        bus.addListener(EventPriority.HIGHEST, MachineContentRegistration::registerMachines);
        BLOCKS.register(bus);
        ITEMS.register(bus);
        BLOCK_ENTITIES.register(bus);
        bus.addListener(EventPriority.LOWEST, MachineBlockEntityFactories::verifyBindings);
        MENUS.register(bus);
        TABS.register(bus);
    }
}
