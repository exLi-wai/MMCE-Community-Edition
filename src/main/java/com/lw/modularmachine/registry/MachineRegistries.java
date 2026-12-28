package com.lw.modularmachine.registry;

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
import com.lw.modularmachine.item.ae2.PatternMirrorBlockItem;
import com.lw.modularmachine.item.ae2.PatternProviderBlockItem;
import com.lw.modularmachine.item.controller.ControllerBlockItem;
import com.lw.modularmachine.item.controller.MachineControllerItem;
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
import com.lw.modularmachine.registry.MachineRegistrar.Factory;
import com.lw.modularmachine.util.Mods;

import net.minecraft.ChatFormatting;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;

import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

/** Public holder names and typed views into the registrar-owned platform registries. */
public final class MachineRegistries {

    public static final MachineBlockCatalog BLOCK_CATALOG = MachineRegistrar.REGISTRATE.catalog();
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

    public static final DeferredItem<Item> MODULARIUM_INGOT = MachineRegistrar.REGISTRATE
            .simpleItem("modularium_ingot")
            .register();
    public static final DeferredItem<MachineWrenchItem> WRENCH = MachineRegistrar.REGISTRATE
            .item("machine_wrench", MachineWrenchItem::new)
            .properties(properties -> properties.stacksTo(1))
            .lang("en_us", "Machine Wrench")
            .lang("zh_cn", "机器扳手")
            .tooltip("tooltip.mmcece.machine_wrench",
                    "Main hand: click the front to roll; sneak to reverse; click another face to set the front.",
                    "主手使用：点正面滚转，潜行反向滚转，点其他面设为正面。", ChatFormatting.WHITE)
            .register();
    public static final DeferredItem<ConfigurationCardItem> CONFIGURATION_CARD = MachineRegistrar.REGISTRATE
            .item("configuration_card", ConfigurationCardItem::new)
            .properties(properties -> properties.stacksTo(1))
            .lang("en_us", "Configuration Memory Card")
            .lang("zh_cn", "配置存储卡")
            .tooltip("tooltip.mmcece.configuration_card",
                    "Main hand: sneak-use a block to save, use to apply; sneak-use air to clear",
                    "主手潜行右键保存，右键应用；潜行对空气使用清空")
            .register();
    public static final DeferredItem<MachineConstructionTool> PROJECTOR = MachineRegistrar.REGISTRATE
            .item("machine_projector", MachineConstructionTool::new)
            .properties(properties -> properties.stacksTo(1))
            .lang("en_us", "Machine Projector")
            .lang("zh_cn", "机器结构投影仪")
            .tooltip("tooltip.mmcece.machine_projector",
                    "Shift-scroll to change the layers stored in this tool. Right-click a controller to project with those layers. Sneak-use clears projection. Construction uses the configured item and the projected layers.",
                    "Shift＋滚轮调整保存在此工具中的层数，右键控制器按该层数投影。潜行使用取消投影。配置物品触发搭建并沿用投影层数。", ChatFormatting.WHITE)
            .register();
    public static final DeferredItem<RangedConstructToolItem> RANGED_CONSTRUCT_TOOL = MachineRegistrar.REGISTRATE
            .item("ranged_construct_tool", RangedConstructToolItem::new)
            .properties(properties -> properties.stacksTo(1))
            .lang("en_us", "Ranged Construction Selection Tool")
            .lang("zh_cn", "范围建造选择工具")
            .tooltip("tooltip.mmcece.ranged_construct_tool",
                    "Right-click in your main hand to open the editor. Choose a structure button, then Ctrl + right-click two corners.",
                    "主手右键打开界面；点击结构按钮后 Ctrl＋右键选两点。")
            .register();

    private static final MachineDefinition<MachineControllerBlock> CONTROLLER_DEFINITION = MachineRegistrar.REGISTRATE
            .block("machine_controller", MachineControllerBlock::new)
            .strength(5F)
            .creative(CreativeSection.CONTROLLERS)
            .item(MachineControllerItem::new)
            .entity("machine_controller", () -> new Factory<>(MachineControllerBlockEntity.class, MachineControllerBlockEntity::new), MachineRegistries::controllerBlocks)
            .menu("machine_controller", MachineControllerMenu::new, "machine_controller")
            .renderer("controller_geo")
            .register();
    public static final DeferredBlock<MachineControllerBlock> CONTROLLER = CONTROLLER_DEFINITION.block();

    private static final MachineDefinition<FactoryControllerBlock> FACTORY_CONTROLLER_DEFINITION = MachineRegistrar.REGISTRATE
            .block("factory_controller", FactoryControllerBlock::new)
            .strength(5F)
            .creative(CreativeSection.CONTROLLERS)
            .item(ControllerBlockItem::new)
            .entity("factory_controller", () -> new Factory<>(FactoryControllerBlockEntity.class, FactoryControllerBlockEntity::new), MachineRegistries::factoryControllerBlocks)
            .menu("factory_controller", FactoryControllerMenu::new, "factory_controller")
            .renderer("controller_geo")
            .register();
    public static final DeferredBlock<FactoryControllerBlock> FACTORY_CONTROLLER = FACTORY_CONTROLLER_DEFINITION.block();

    private static final MachineDefinition<MachineCasingBlock> ENVIRONMENT_HATCH_DEFINITION = MachineRegistrar.REGISTRATE
            .block("environment_hatch", MachineCasingBlock::new)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .simpleItem()
            .entity("machine_casing", () -> new Factory<>(MachineCasingBlockEntity.class, MachineCasingBlockEntity::new), MachineRegistries::casingBlocks)
            .register();
    public static final DeferredBlock<MachineCasingBlock> ENVIRONMENT_HATCH = ENVIRONMENT_HATCH_DEFINITION.block();

    private static final @Nullable MachineDefinition<LaserInputHatchBlock> LASER_INPUT_HATCH_DEFINITION = MachineRegistrar.REGISTRATE
            .block("laser_input_hatch", LaserInputHatchBlock::new)
            .requires(Mods.MEKANISM)
            .strength(3F)
            .creative(CreativeSection.LASER_HATCH)
            .simpleItem()
            .entity("laser_input_hatch", () -> new Factory<>(LaserInputHatchBlockEntity.class, LaserInputHatchBlockEntity::new))
            .register();
    public static final @Nullable DeferredBlock<LaserInputHatchBlock> LASER_INPUT_HATCH = LASER_INPUT_HATCH_DEFINITION == null ? null : LASER_INPUT_HATCH_DEFINITION.block();

    private static final @Nullable MachineDefinition<SparkManaHatchBlock> SPARK_MANA_INPUT_DEFINITION = MachineRegistrar.REGISTRATE
            .block("spark_mana_input_hatch", SparkManaHatchBlock::new)
            .requires(Mods.BOTANIA)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .tooltips(SparkManaHatchBlock::registrationTooltipLines)
            .entity("spark_mana_hatch", () -> new Factory<>(SparkManaHatchBlockEntity.class, SparkManaHatchBlockEntity::new), MachineRegistries::sparkManaBlocks)
            .register();
    public static final @Nullable DeferredBlock<SparkManaHatchBlock> SPARK_MANA_INPUT = SPARK_MANA_INPUT_DEFINITION == null ? null : SPARK_MANA_INPUT_DEFINITION.block();

    public static final DeferredBlock<SparkManaHatchBlock> SPARK_MANA_OUTPUT = MachineRegistrar.REGISTRATE
            .block("spark_mana_output_hatch", SparkManaHatchBlock::new)
            .requires(Mods.BOTANIA)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .tooltips(SparkManaHatchBlock::registrationTooltipLines)
            .registerBlock();
    private static final @Nullable MachineDefinition<RecipeResourceHatchBlock<AuraInputHatchBlockEntity>> AURA_INPUT_DEFINITION = MachineRegistrar.REGISTRATE
            .block("aura_input_hatch", properties -> new RecipeResourceHatchBlock<AuraInputHatchBlockEntity>(properties))
            .requires(Mods.NATURES_AURA)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity("aura_input_hatch", () -> new Factory<>(AuraInputHatchBlockEntity.class, AuraInputHatchBlockEntity::new))
            .register();
    public static final @Nullable DeferredBlock<RecipeResourceHatchBlock<AuraInputHatchBlockEntity>> AURA_INPUT = AURA_INPUT_DEFINITION == null ? null : AURA_INPUT_DEFINITION.block();

    private static final @Nullable MachineDefinition<RecipeResourceHatchBlock<HeatHatchBlockEntity>> HEAT_INPUT_DEFINITION = MachineRegistrar.REGISTRATE
            .block("heat_input_hatch", properties -> new RecipeResourceHatchBlock<HeatHatchBlockEntity>(properties))
            .requires(Mods.MEKANISM)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity("heat_hatch", () -> new Factory<>(HeatHatchBlockEntity.class, HeatHatchBlockEntity::new), MachineRegistries::heatHatchBlocks)
            .register();
    public static final @Nullable DeferredBlock<RecipeResourceHatchBlock<HeatHatchBlockEntity>> HEAT_INPUT = HEAT_INPUT_DEFINITION == null ? null : HEAT_INPUT_DEFINITION.block();

    public static final DeferredBlock<RecipeResourceHatchBlock<HeatHatchBlockEntity>> HEAT_OUTPUT = MachineRegistrar.REGISTRATE
            .block("heat_output_hatch", properties -> new RecipeResourceHatchBlock<HeatHatchBlockEntity>(properties))
            .requires(Mods.MEKANISM)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .registerBlock();

    private static final @Nullable MachineDefinition<PatternProviderBlock> PATTERN_PROVIDER_DEFINITION = MachineRegistrar.REGISTRATE
            .block("me_pattern_provider", PatternProviderBlock::new)
            .requires(Mods.AE2)
            .strength(3F)
            .creative(CreativeSection.PATTERN_BLOCKS)
            .item(PatternProviderBlockItem::new)
            .entity("pattern_provider", () -> new Factory<>(PatternProviderBlockEntity.class, PatternProviderBlockEntity::new))
            .menu("pattern_provider", PatternProviderMenu::fromNetwork, "pattern_provider")
            .register();
    public static final @Nullable DeferredBlock<PatternProviderBlock> ME_PATTERN_PROVIDER = PATTERN_PROVIDER_DEFINITION == null ? null : PATTERN_PROVIDER_DEFINITION.block();

    private static final @Nullable MachineDefinition<CompressedAirHatchBlock> COMPRESSED_AIR_INPUT_DEFINITION = MachineRegistrar.REGISTRATE
            .block("compressed_air_input_hatch", CompressedAirHatchBlock::new)
            .requires(Mods.PNEUMATIC_CRAFT)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity("compressed_air_hatch", () -> new Factory<>(CompressedAirHatchBlockEntity.class, CompressedAirHatchBlockEntity::new), MachineRegistries::compressedAirBlocks)
            .menu("compressed_air_hatch", () -> new MenuType<>(LegacyHatchMenu.Kind.COMPRESSED_AIR::clientMenu, FeatureFlags.DEFAULT_FLAGS), "legacy_hatch")
            .register();
    public static final @Nullable DeferredBlock<CompressedAirHatchBlock> COMPRESSED_AIR_INPUT = COMPRESSED_AIR_INPUT_DEFINITION == null ? null : COMPRESSED_AIR_INPUT_DEFINITION.block();

    public static final DeferredBlock<CompressedAirHatchBlock> COMPRESSED_AIR_OUTPUT = MachineRegistrar.REGISTRATE
            .block("compressed_air_output_hatch", CompressedAirHatchBlock::new)
            .requires(Mods.PNEUMATIC_CRAFT)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .registerBlock();
    private static final @Nullable MachineDefinition<PatternMirrorBlock> PATTERN_MIRROR_DEFINITION = MachineRegistrar.REGISTRATE
            .block("me_pattern_mirror", PatternMirrorBlock::new)
            .requires(Mods.AE2)
            .strength(3F)
            .creative(CreativeSection.PATTERN_BLOCKS)
            .item(PatternMirrorBlockItem::new)
            .entity("pattern_mirror", () -> new Factory<>(PatternMirrorBlockEntity.class, PatternMirrorBlockEntity::new))
            .register();
    public static final @Nullable DeferredBlock<PatternMirrorBlock> ME_PATTERN_MIRROR = PATTERN_MIRROR_DEFINITION == null ? null : PATTERN_MIRROR_DEFINITION.block();

    static {
        MachineRegistrar.registerVariants();
    }

    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> AURA_OUTPUT = MachineRegistrar.REGISTRATE
            .block("aura_output_hatch", properties -> new RecipeResourceHatchBlock<MachineCasingBlockEntity>(properties))
            .requires(Mods.NATURES_AURA)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .registerBlock();
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> WILL_INPUT = MachineRegistrar.REGISTRATE
            .block("will_input_hatch", properties -> new RecipeResourceHatchBlock<MachineCasingBlockEntity>(properties))
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .registerBlock();
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> WILL_OUTPUT = MachineRegistrar.REGISTRATE
            .block("will_output_hatch", properties -> new RecipeResourceHatchBlock<MachineCasingBlockEntity>(properties))
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .registerBlock();
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> MULTI_WILL_INPUT = MachineRegistrar.REGISTRATE
            .block("multi_will_input_hatch", properties -> new RecipeResourceHatchBlock<MachineCasingBlockEntity>(properties))
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .registerBlock();
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> MULTI_WILL_OUTPUT = MachineRegistrar.REGISTRATE
            .block("multi_will_output_hatch", properties -> new RecipeResourceHatchBlock<MachineCasingBlockEntity>(properties))
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .registerBlock();
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> VIS_INPUT = MachineRegistrar.REGISTRATE
            .block("vis_input_hatch", properties -> new RecipeResourceHatchBlock<MachineCasingBlockEntity>(properties))
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .registerBlock();
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> VIS_OUTPUT = MachineRegistrar.REGISTRATE
            .block("vis_output_hatch", properties -> new RecipeResourceHatchBlock<MachineCasingBlockEntity>(properties))
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .registerBlock();
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> FLUX_INPUT = MachineRegistrar.REGISTRATE
            .block("flux_input_hatch", properties -> new RecipeResourceHatchBlock<MachineCasingBlockEntity>(properties))
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .registerBlock();
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> FLUX_OUTPUT = MachineRegistrar.REGISTRATE
            .block("flux_output_hatch", properties -> new RecipeResourceHatchBlock<MachineCasingBlockEntity>(properties))
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .registerBlock();
    public static final DeferredBlock<RecipeResourceHatchBlock<MachineCasingBlockEntity>> CONSTELLATION = MachineRegistrar.REGISTRATE
            .block("constellation_hatch", properties -> new RecipeResourceHatchBlock<MachineCasingBlockEntity>(properties))
            .requires(Mods.ASTRAL_SORCERY)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .registerBlock();
    private static final @Nullable MachineDefinition<StarlightHatchBlock<StarlightInputHatch>> STARLIGHT_INPUT_DEFINITION = MachineRegistrar.REGISTRATE
            .block("starlight_input_hatch", properties -> new StarlightHatchBlock<StarlightInputHatch>(properties, true))
            .requires(Mods.ASTRAL_SORCERY)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .tooltips(StarlightHatchBlock::registrationTooltipLines)
            .entity("starlight_input_hatch", () -> new Factory<>(StarlightInputHatch.class, StarlightInputHatch::new), MachineRegistries::starlightInputBlocks)
            .menu("starlight_hatch", () -> new MenuType<>(LegacyHatchMenu.Kind.STARLIGHT::clientMenu, FeatureFlags.DEFAULT_FLAGS), "legacy_hatch")
            .register();
    public static final @Nullable DeferredBlock<StarlightHatchBlock<StarlightInputHatch>> STARLIGHT_INPUT = STARLIGHT_INPUT_DEFINITION == null ? null : STARLIGHT_INPUT_DEFINITION.block();

    public static final DeferredBlock<StarlightHatchBlock<StarlightInputHatch>> STARLIGHT_INPUT_TRAIT = MachineRegistrar.REGISTRATE
            .block("starlight_input_hatch_trait", properties -> new StarlightHatchBlock<StarlightInputHatch>(properties, true))
            .requires(Mods.ASTRAL_SORCERY)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .registerBlock();
    public static final DeferredBlock<StarlightHatchBlock<StarlightInputHatch>> STARLIGHT_INPUT_BRILLIANT = MachineRegistrar.REGISTRATE
            .block("starlight_input_hatch_brilliant", properties -> new StarlightHatchBlock<StarlightInputHatch>(properties, true))
            .requires(Mods.ASTRAL_SORCERY)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .registerBlock();
    private static final @Nullable MachineDefinition<StarlightHatchBlock<StarlightOutputHatch>> STARLIGHT_OUTPUT_DEFINITION = MachineRegistrar.REGISTRATE
            .block("starlight_output_hatch", properties -> new StarlightHatchBlock<StarlightOutputHatch>(properties, false))
            .requires(Mods.ASTRAL_SORCERY)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity("starlight_output_hatch", () -> new Factory<>(StarlightOutputHatch.class, StarlightOutputHatch::new))
            .register();
    public static final @Nullable DeferredBlock<StarlightHatchBlock<StarlightOutputHatch>> STARLIGHT_OUTPUT = STARLIGHT_OUTPUT_DEFINITION == null ? null : STARLIGHT_OUTPUT_DEFINITION.block();

    private static final @Nullable MachineDefinition<EssentiaHatchBlock<PipeEssentiaHatch>> ESSENTIA_INPUT_DEFINITION = MachineRegistrar.REGISTRATE
            .block("essentia_input_hatch", properties -> new EssentiaHatchBlock<PipeEssentiaHatch>(properties))
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity("essentia_hatch", () -> new Factory<>(PipeEssentiaHatch.class, PipeEssentiaHatch::new), MachineRegistries::pipeEssentiaBlocks)
            .register();

    public static final @Nullable DeferredBlock<EssentiaHatchBlock<PipeEssentiaHatch>> ESSENTIA_INPUT = ESSENTIA_INPUT_DEFINITION == null ? null : ESSENTIA_INPUT_DEFINITION.block();
    public static final DeferredBlock<EssentiaHatchBlock<PipeEssentiaHatch>> ESSENTIA_OUTPUT = MachineRegistrar.REGISTRATE
            .block("essentia_output_hatch", properties -> new EssentiaHatchBlock<PipeEssentiaHatch>(properties))
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .registerBlock();
    private static final @Nullable MachineDefinition<EssentiaHatchBlock<MeEssentiaHatch>> ME_ESSENTIA_INPUT_DEFINITION = MachineRegistrar.REGISTRATE
            .block("me_essentia_input_bus", properties -> new EssentiaHatchBlock<MeEssentiaHatch>(properties))
            .requires(Mods.AE2, Mods.THAUMATURGE, Mods.APPLIED_THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity("me_essentia_bus", () -> new Factory<>(MeEssentiaHatch.class, MeEssentiaHatch::new), MachineRegistries::meEssentiaBlocks)
            .register();
    public static final @Nullable DeferredBlock<EssentiaHatchBlock<MeEssentiaHatch>> ME_ESSENTIA_INPUT = ME_ESSENTIA_INPUT_DEFINITION == null ? null : ME_ESSENTIA_INPUT_DEFINITION.block();

    public static final DeferredBlock<EssentiaHatchBlock<MeEssentiaHatch>> ME_ESSENTIA_STOCK = MachineRegistrar.REGISTRATE
            .block("me_essentia_stock_bus", properties -> new EssentiaHatchBlock<MeEssentiaHatch>(properties))
            .requires(Mods.AE2, Mods.THAUMATURGE, Mods.APPLIED_THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .registerBlock();
    public static final DeferredBlock<EssentiaHatchBlock<MeEssentiaHatch>> ME_ESSENTIA_OUTPUT = MachineRegistrar.REGISTRATE
            .block("me_essentia_output_bus", properties -> new EssentiaHatchBlock<MeEssentiaHatch>(properties))
            .requires(Mods.AE2, Mods.THAUMATURGE, Mods.APPLIED_THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .registerBlock();

    private static final @Nullable MachineDefinition<LifeEssenceHatchBlock> LIFE_ESSENCE_INPUT_DEFINITION = MachineRegistrar.REGISTRATE
            .block("life_essence_input_hatch", LifeEssenceHatchBlock::new)
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity("life_essence_hatch", () -> new Factory<>(LifeEssenceHatchBlockEntity.class, LifeEssenceHatchBlockEntity::new), MachineRegistries::lifeEssenceBlocks)
            .menu("life_essence_hatch", () -> new MenuType<>(LegacyHatchMenu.Kind.LIFE_ESSENCE::clientMenu, FeatureFlags.DEFAULT_FLAGS), "legacy_hatch")
            .register();
    public static final @Nullable DeferredBlock<LifeEssenceHatchBlock> LIFE_ESSENCE_INPUT = LIFE_ESSENCE_INPUT_DEFINITION == null ? null : LIFE_ESSENCE_INPUT_DEFINITION.block();

    public static final DeferredBlock<LifeEssenceHatchBlock> LIFE_ESSENCE_OUTPUT = MachineRegistrar.REGISTRATE
            .block("life_essence_output_hatch", LifeEssenceHatchBlock::new)
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .registerBlock();
    private static final @Nullable MachineDefinition<MeteorHatchBlock> METEOR_OUTPUT_DEFINITION = MachineRegistrar.REGISTRATE
            .block("meteor_output_hatch", MeteorHatchBlock::new)
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity("meteor_output_hatch", () -> new Factory<>(MeteorHatchBlockEntity.class, MeteorHatchBlockEntity::new))
            .register();
    public static final @Nullable DeferredBlock<MeteorHatchBlock> METEOR_OUTPUT = METEOR_OUTPUT_DEFINITION == null ? null : METEOR_OUTPUT_DEFINITION.block();

    // Block entity types, in registration order.
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<StarlightInputHatch>> STARLIGHT_INPUT_ENTITY = STARLIGHT_INPUT_DEFINITION == null ? null : STARLIGHT_INPUT_DEFINITION.entityHolder();
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<StarlightOutputHatch>> STARLIGHT_OUTPUT_ENTITY = STARLIGHT_OUTPUT_DEFINITION == null ? null : STARLIGHT_OUTPUT_DEFINITION.entityHolder();
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<PipeEssentiaHatch>> PIPE_ESSENTIA_ENTITY = ESSENTIA_INPUT_DEFINITION == null ? null : ESSENTIA_INPUT_DEFINITION.entityHolder();
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<MeEssentiaHatch>> ME_ESSENTIA_ENTITY = ME_ESSENTIA_INPUT_DEFINITION == null ? null : ME_ESSENTIA_INPUT_DEFINITION.entityHolder();
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<MeteorHatchBlockEntity>> METEOR_ENTITY = METEOR_OUTPUT_DEFINITION == null ? null : METEOR_OUTPUT_DEFINITION.entityHolder();
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<LifeEssenceHatchBlockEntity>> LIFE_ESSENCE_ENTITY = LIFE_ESSENCE_INPUT_DEFINITION == null ? null : LIFE_ESSENCE_INPUT_DEFINITION.entityHolder();
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<PatternProviderBlockEntity>> PATTERN_PROVIDER_ENTITY = PATTERN_PROVIDER_DEFINITION == null ? null : PATTERN_PROVIDER_DEFINITION.entityHolder();
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<PatternMirrorBlockEntity>> PATTERN_MIRROR_ENTITY = PATTERN_MIRROR_DEFINITION == null ? null : PATTERN_MIRROR_DEFINITION.entityHolder();
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineHatchBlockEntity>> HATCH_ENTITY = MachineRegistrar.HATCH_ENTITY;
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineCasingBlockEntity>> CASING_ENTITY = ENVIRONMENT_HATCH_DEFINITION.entityHolder();
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<LaserInputHatchBlockEntity>> LASER_INPUT_ENTITY = LASER_INPUT_HATCH_DEFINITION == null ? null : LASER_INPUT_HATCH_DEFINITION.entityHolder();
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<EmberInputHatchBlockEntity>> EMBER_INPUT_ENTITY = MachineRegistrar.EMBER_INPUT_ENTITY;
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<SparkManaHatchBlockEntity>> SPARK_MANA_ENTITY = SPARK_MANA_INPUT_DEFINITION == null ? null : SPARK_MANA_INPUT_DEFINITION.entityHolder();
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<AuraInputHatchBlockEntity>> AURA_INPUT_ENTITY = AURA_INPUT_DEFINITION == null ? null : AURA_INPUT_DEFINITION.entityHolder();
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<HeatHatchBlockEntity>> HEAT_ENTITY = HEAT_INPUT_DEFINITION == null ? null : HEAT_INPUT_DEFINITION.entityHolder();
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NetworkHatchBlockEntity>> NETWORK_HATCH_ENTITY = MachineRegistrar.NETWORK_HATCH_ENTITY;
    public static final @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<CompressedAirHatchBlockEntity>> COMPRESSED_AIR_ENTITY = COMPRESSED_AIR_INPUT_DEFINITION == null ? null : COMPRESSED_AIR_INPUT_DEFINITION.entityHolder();
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineControllerBlockEntity>> CONTROLLER_ENTITY = CONTROLLER_DEFINITION.entityHolder();
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FactoryControllerBlockEntity>> FACTORY_CONTROLLER_ENTITY = FACTORY_CONTROLLER_DEFINITION.entityHolder();
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<UpgradeBusBlockEntity>> UPGRADE_BUS_ENTITY = MachineRegistrar.UPGRADE_BUS_ENTITY;
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ParallelControllerBlockEntity>> PARALLEL_CONTROLLER_ENTITY = MachineRegistrar.PARALLEL_CONTROLLER_ENTITY;

    // Menus
    public static final @Nullable DeferredHolder<MenuType<?>, MenuType<PatternProviderMenu>> PATTERN_PROVIDER_MENU = PATTERN_PROVIDER_DEFINITION == null ? null : PATTERN_PROVIDER_DEFINITION.menuHolder();
    public static final DeferredHolder<MenuType<?>, MenuType<MachineHatchMenu>> HATCH_MENU = MachineRegistrar.HATCH_MENU;
    public static final DeferredHolder<MenuType<?>, MenuType<NetworkHatchMenu>> NETWORK_HATCH_MENU = MachineRegistrar.NETWORK_HATCH_MENU;
    public static final DeferredHolder<MenuType<?>, MenuType<GroupInputMenu>> GROUP_INPUT_MENU = MachineRegistrar.GROUP_INPUT_MENU;
    public static final DeferredHolder<MenuType<?>, MenuType<MachineControllerMenu>> CONTROLLER_MENU = CONTROLLER_DEFINITION.menuHolder();
    public static final DeferredHolder<MenuType<?>, MenuType<MachineResourceMenu>> RESOURCE_MENU = MachineRegistrar.RESOURCE_MENU;
    public static final @Nullable DeferredHolder<MenuType<?>, MenuType<LegacyHatchMenu>> LIFE_ESSENCE_MENU = LIFE_ESSENCE_INPUT_DEFINITION == null ? null : LIFE_ESSENCE_INPUT_DEFINITION.menuHolder("life_essence_hatch");
    public static final @Nullable DeferredHolder<MenuType<?>, MenuType<LegacyHatchMenu>> COMPRESSED_AIR_MENU = COMPRESSED_AIR_INPUT_DEFINITION == null ? null : COMPRESSED_AIR_INPUT_DEFINITION.menuHolder("compressed_air_hatch");
    public static final @Nullable DeferredHolder<MenuType<?>, MenuType<LegacyHatchMenu>> STARLIGHT_MENU = STARLIGHT_INPUT_DEFINITION == null ? null : STARLIGHT_INPUT_DEFINITION.menuHolder("starlight_hatch");

    public static final DeferredHolder<MenuType<?>, MenuType<FactoryControllerMenu>> FACTORY_CONTROLLER_MENU = FACTORY_CONTROLLER_DEFINITION.menuHolder();
    public static final DeferredHolder<MenuType<?>, MenuType<UpgradeBusMenu>> UPGRADE_BUS_MENU = MachineRegistrar.UPGRADE_BUS_MENU;
    public static final DeferredHolder<MenuType<?>, MenuType<ParallelControllerMenu>> PARALLEL_CONTROLLER_MENU = MachineRegistrar.PARALLEL_CONTROLLER_MENU;

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = MachineRegistrar.REGISTRATE.tab("machines")
            .title("itemGroup.mmcece.machines", "MMCE Community Edition", "模块化机械 - 社区社区版")
            .icon(() -> CONTROLLER.asItem().getDefaultInstance())
            .displayItems(MachineCreativeTab::displayItems)
            .register();

    private MachineRegistries() {}

    /** Triggers static built-in declarations before the registrar is attached to the mod event bus. */
    public static void prepareRegistration() {}

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<MachineCasingBlockEntity>>> casingBlocks() {
        return CASINGS.values().stream();
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<MachineHatchBlockEntity>>> allHatchBlocks() {
        return Stream.concat(HATCHES.values().stream(), ExternalHatchRegistrationRegistry.freeze().stream());
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<NetworkHatchBlockEntity>>> networkHatchBlocks() {
        return NETWORK_HATCHES.values().stream();
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<EmberInputHatchBlockEntity>>> emberHatchBlocks() {
        return EMBER_INPUT_HATCHES.values().stream();
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<SparkManaHatchBlockEntity>>> sparkManaBlocks() {
        return Stream.of(SPARK_MANA_INPUT, SPARK_MANA_OUTPUT);
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<HeatHatchBlockEntity>>> heatHatchBlocks() {
        return Stream.of(HEAT_INPUT, HEAT_OUTPUT);
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<CompressedAirHatchBlockEntity>>> compressedAirBlocks() {
        return Stream.of(COMPRESSED_AIR_INPUT, COMPRESSED_AIR_OUTPUT);
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<StarlightInputHatch>>> starlightInputBlocks() {
        return Stream.of(STARLIGHT_INPUT, STARLIGHT_INPUT_TRAIT, STARLIGHT_INPUT_BRILLIANT);
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<PipeEssentiaHatch>>> pipeEssentiaBlocks() {
        return Stream.of(ESSENTIA_INPUT, ESSENTIA_OUTPUT);
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<MeEssentiaHatch>>> meEssentiaBlocks() {
        return Stream.of(ME_ESSENTIA_INPUT, ME_ESSENTIA_STOCK, ME_ESSENTIA_OUTPUT);
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<LifeEssenceHatchBlockEntity>>> lifeEssenceBlocks() {
        return Stream.of(LIFE_ESSENCE_INPUT, LIFE_ESSENCE_OUTPUT);
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<MachineControllerBlockEntity>>> controllerBlocks() {
        return Stream.concat(Stream.of(CONTROLLER), DEDICATED_CONTROLLERS.values().stream());
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<FactoryControllerBlockEntity>>> factoryControllerBlocks() {
        return Stream.concat(Stream.of(FACTORY_CONTROLLER), DEDICATED_FACTORIES.values().stream());
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<UpgradeBusBlockEntity>>> upgradeBusBlocks() {
        return UPGRADE_BUSES.values().stream();
    }

    static Stream<? extends DeferredBlock<? extends MMBaseBlock<ParallelControllerBlockEntity>>> parallelControllerBlocks() {
        return PARALLEL_CONTROLLERS.values().stream();
    }
}
