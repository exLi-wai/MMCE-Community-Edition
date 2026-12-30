package com.lw.modularmachine.registry;

import com.lw.modularmachine.block.HatchBlock;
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
import com.lw.modularmachine.item.ae2.NetworkHatchBlockItem;
import com.lw.modularmachine.item.ae2.PatternMirrorBlockItem;
import com.lw.modularmachine.item.ae2.PatternProviderBlockItem;
import com.lw.modularmachine.item.controller.ControllerBlockItem;
import com.lw.modularmachine.item.controller.DedicatedControllerItem;
import com.lw.modularmachine.item.controller.MachineControllerItem;
import com.lw.modularmachine.item.tool.MachineConstructionTool;
import com.lw.modularmachine.item.tool.MachineWrenchItem;
import com.lw.modularmachine.item.tool.RangedConstructToolItem;
import com.lw.modularmachine.machine.component.EmberHatchTier;
import com.lw.modularmachine.machine.component.HatchBlockVariants;
import com.lw.modularmachine.machine.component.HatchChannelSpec;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchSpec;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.parallel.ParallelControllerTier;
import com.lw.modularmachine.machine.upgrade.UpgradeBusTier;
import com.lw.modularmachine.registry.MMDefinition.BlockEntry;
import com.lw.modularmachine.registry.MMDefinition.EntityBlockEntry;
import com.lw.modularmachine.registry.MMDefinition.Entry;
import com.lw.modularmachine.registry.MMDefinition.ItemEntry;
import com.lw.modularmachine.registry.MachineBlockCatalog.CreativeSection;
import com.lw.modularmachine.registry.MachineRegistrar.EntityFamily;
import com.lw.modularmachine.registry.MachineRegistrar.Factory;
import com.lw.modularmachine.util.Mods;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.registries.RegisterEvent;

import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import static com.lw.modularmachine.registry.MachineRegistrar.REGISTRATE;

/** Built-in declarations and ordered content groups. */
public final class MachineRegistries {

    public static final MachineBlockCatalog BLOCK_CATALOG = REGISTRATE.catalog();
    /**
     * Read-only after block registration. Independent of entity types and ticking.
     */
    public static final Map<Block, ResourceLocation> CASING_MODELS = BLOCK_CATALOG.casingModels();
    public static final Map<String, EntityBlockEntry<MachineControllerBlock, MachineControllerBlockEntity, DedicatedControllerItem>> DEDICATED_CONTROLLERS = new LinkedHashMap<>();
    public static final Map<String, EntityBlockEntry<FactoryControllerBlock, FactoryControllerBlockEntity, DedicatedControllerItem>> DEDICATED_FACTORIES = new LinkedHashMap<>();
    public static final Map<ResourceLocation, ItemEntry<MachineBlueprintItem>> BLUEPRINTS = new LinkedHashMap<>();
    public static final Map<String, EntityBlockEntry<? extends MMBaseBlock<MachineCasingBlockEntity>, MachineCasingBlockEntity, ?>> CASINGS = new LinkedHashMap<>();
    public static final Map<String, EntityBlockEntry<MachineHatchBlock, MachineHatchBlockEntity, ?>> HATCHES = new LinkedHashMap<>();
    public static final Map<String, EntityBlockEntry<NetworkHatchBlock, NetworkHatchBlockEntity, NetworkHatchBlockItem>> NETWORK_HATCHES = new LinkedHashMap<>();
    public static final Map<String, EntityBlockEntry<EmberInputHatchBlock, EmberInputHatchBlockEntity, ?>> EMBER_INPUT_HATCHES = new LinkedHashMap<>();
    public static final Map<String, BlockEntry<? extends MMBaseBlock<?>, ?>> TICKING_RECIPE_HATCHES = new LinkedHashMap<>();
    public static final Map<String, EntityBlockEntry<UpgradeBusBlock, UpgradeBusBlockEntity, ?>> UPGRADE_BUSES = new LinkedHashMap<>();
    public static final Map<String, EntityBlockEntry<ParallelControllerBlock, ParallelControllerBlockEntity, ?>> PARALLEL_CONTROLLERS = new LinkedHashMap<>();

    private static final EntityFamily<StarlightInputHatch> STARLIGHT_INPUT_FAMILY = REGISTRATE.family("starlight_input_hatch", () -> new Factory<>(StarlightInputHatch.class, StarlightInputHatch::new), MachineMenu.STARLIGHT);
    private static final EntityFamily<PipeEssentiaHatch> PIPE_ESSENTIA_FAMILY = REGISTRATE.family("essentia_hatch", () -> new Factory<>(PipeEssentiaHatch.class, PipeEssentiaHatch::new));
    private static final EntityFamily<MeEssentiaHatch> ME_ESSENTIA_FAMILY = REGISTRATE.family("me_essentia_bus", () -> new Factory<>(MeEssentiaHatch.class, MeEssentiaHatch::new));
    private static final EntityFamily<LifeEssenceHatchBlockEntity> LIFE_ESSENCE_FAMILY = REGISTRATE.family("life_essence_hatch", () -> new Factory<>(LifeEssenceHatchBlockEntity.class, LifeEssenceHatchBlockEntity::new), MachineMenu.LIFE_ESSENCE);
    private static final EntityFamily<MachineHatchBlockEntity> HATCH_FAMILY = REGISTRATE.familyWithExternalMembers("machine_port", () -> new Factory<>(MachineHatchBlockEntity.class, MachineHatchBlockEntity::new), () -> ExternalHatchRegistrationRegistry.freeze().stream(), MachineMenu.HATCH, MachineMenu.GROUP_INPUT, MachineMenu.RESOURCE);
    private static final EntityFamily<MachineCasingBlockEntity> CASING_FAMILY = REGISTRATE.family("machine_casing", () -> new Factory<>(MachineCasingBlockEntity.class, MachineCasingBlockEntity::new));
    private static final EntityFamily<EmberInputHatchBlockEntity> EMBER_INPUT_FAMILY = REGISTRATE.family("ember_input_hatch", () -> new Factory<>(EmberInputHatchBlockEntity.class, EmberInputHatchBlockEntity::new));
    private static final EntityFamily<SparkManaHatchBlockEntity> SPARK_MANA_FAMILY = REGISTRATE.family("spark_mana_hatch", () -> new Factory<>(SparkManaHatchBlockEntity.class, SparkManaHatchBlockEntity::new));
    private static final EntityFamily<HeatHatchBlockEntity> HEAT_FAMILY = REGISTRATE.family("heat_hatch", () -> new Factory<>(HeatHatchBlockEntity.class, HeatHatchBlockEntity::new));
    private static final EntityFamily<NetworkHatchBlockEntity> NETWORK_HATCH_FAMILY = REGISTRATE.family("network_port", () -> new Factory<>(NetworkHatchBlockEntity.class, NetworkHatchBlockEntity::new), MachineMenu.NETWORK_HATCH);
    private static final EntityFamily<CompressedAirHatchBlockEntity> COMPRESSED_AIR_FAMILY = REGISTRATE.family("compressed_air_hatch", () -> new Factory<>(CompressedAirHatchBlockEntity.class, CompressedAirHatchBlockEntity::new), MachineMenu.COMPRESSED_AIR);
    private static final EntityFamily<MachineControllerBlockEntity> CONTROLLER_FAMILY = REGISTRATE.family("machine_controller", () -> new Factory<>(MachineControllerBlockEntity.class, MachineControllerBlockEntity::new), MachineMenu.CONTROLLER);
    private static final EntityFamily<FactoryControllerBlockEntity> FACTORY_CONTROLLER_FAMILY = REGISTRATE.family("factory_controller", () -> new Factory<>(FactoryControllerBlockEntity.class, FactoryControllerBlockEntity::new), MachineMenu.FACTORY_CONTROLLER);
    private static final EntityFamily<UpgradeBusBlockEntity> UPGRADE_BUS_FAMILY = REGISTRATE.family("upgrade_bus", () -> new Factory<>(UpgradeBusBlockEntity.class, UpgradeBusBlockEntity::new), MachineMenu.UPGRADE_BUS);
    private static final EntityFamily<ParallelControllerBlockEntity> PARALLEL_CONTROLLER_FAMILY = REGISTRATE.family("parallel_controller", () -> new Factory<>(ParallelControllerBlockEntity.class, ParallelControllerBlockEntity::new), MachineMenu.PARALLEL_CONTROLLER);

    public static final ItemEntry<Item> MODULARIUM_INGOT = REGISTRATE
            .simpleItem("modularium_ingot")
            .register();
    public static final ItemEntry<MachineWrenchItem> WRENCH = REGISTRATE
            .item("machine_wrench", MachineWrenchItem::new)
            .properties(properties -> properties.stacksTo(1))
            .lang("en_us", "Machine Wrench")
            .lang("zh_cn", "机器扳手")
            .tooltip("tooltip.mmcece.machine_wrench",
                    "Main hand: click the front to roll; sneak to reverse; click another face to set the front.",
                    "主手使用：点正面滚转，潜行反向滚转，点其他面设为正面。", ChatFormatting.WHITE)
            .register();
    public static final ItemEntry<ConfigurationCardItem> CONFIGURATION_CARD = REGISTRATE
            .item("configuration_card", ConfigurationCardItem::new)
            .properties(properties -> properties.stacksTo(1))
            .lang("en_us", "Configuration Memory Card")
            .lang("zh_cn", "配置存储卡")
            .tooltip("tooltip.mmcece.configuration_card",
                    "Main hand: sneak-use a block to save, use to apply; sneak-use air to clear",
                    "主手潜行右键保存，右键应用；潜行对空气使用清空")
            .register();
    public static final ItemEntry<MachineConstructionTool> PROJECTOR = REGISTRATE
            .item("machine_projector", MachineConstructionTool::new)
            .properties(properties -> properties.stacksTo(1))
            .lang("en_us", "Machine Projector")
            .lang("zh_cn", "机器结构投影仪")
            .tooltip("tooltip.mmcece.machine_projector",
                    "Shift-scroll to change the layers stored in this tool. Right-click a controller to project with those layers. Sneak-use clears projection. Construction uses the configured item and the projected layers.",
                    "Shift＋滚轮调整保存在此工具中的层数，右键控制器按该层数投影。潜行使用取消投影。配置物品触发搭建并沿用投影层数。", ChatFormatting.WHITE)
            .register();
    public static final ItemEntry<RangedConstructToolItem> RANGED_CONSTRUCT_TOOL = REGISTRATE
            .item("ranged_construct_tool", RangedConstructToolItem::new)
            .properties(properties -> properties.stacksTo(1))
            .lang("en_us", "Ranged Construction Selection Tool")
            .lang("zh_cn", "范围建造选择工具")
            .tooltip("tooltip.mmcece.ranged_construct_tool",
                    "Right-click in your main hand to open the editor. Choose a structure button, then Ctrl + right-click two corners.",
                    "主手右键打开界面；点击结构按钮后 Ctrl＋右键选两点。")
            .register();

    public static final EntityBlockEntry<MachineControllerBlock, MachineControllerBlockEntity, MachineControllerItem> CONTROLLER = REGISTRATE
            .entityBlock("machine_controller", MachineControllerBlock::new)
            .strength(5F)
            .creative(CreativeSection.CONTROLLERS)
            .renderer("controller_geo")
            .item(MachineControllerItem::new)
            .entity(CONTROLLER_FAMILY)
            .register();

    public static final EntityBlockEntry<FactoryControllerBlock, FactoryControllerBlockEntity, ControllerBlockItem> FACTORY_CONTROLLER = REGISTRATE
            .entityBlock("factory_controller", FactoryControllerBlock::new)
            .strength(5F)
            .creative(CreativeSection.CONTROLLERS)
            .renderer("controller_geo")
            .item(ControllerBlockItem::new)
            .entity(FACTORY_CONTROLLER_FAMILY)
            .register();

    public static final EntityBlockEntry<MachineCasingBlock, MachineCasingBlockEntity, BlockItem> ENVIRONMENT_HATCH = REGISTRATE
            .entityBlock("environment_hatch", MachineCasingBlock::new)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .simpleItem()
            .entity(CASING_FAMILY)
            .register();

    public static final @Nullable EntityBlockEntry<LaserInputHatchBlock, LaserInputHatchBlockEntity, BlockItem> LASER_INPUT_HATCH = REGISTRATE
            .entityBlock("laser_input_hatch", LaserInputHatchBlock::new)
            .requires(Mods.MEKANISM)
            .strength(3F)
            .creative(CreativeSection.LASER_HATCH)
            .simpleItem()
            .entity("laser_input_hatch", () -> new Factory<>(LaserInputHatchBlockEntity.class, LaserInputHatchBlockEntity::new))
            .register();

    public static final @Nullable EntityBlockEntry<SparkManaHatchBlock, SparkManaHatchBlockEntity, BlockItem> SPARK_MANA_INPUT = REGISTRATE
            .entityBlock("spark_mana_input_hatch", SparkManaHatchBlock::new)
            .requires(Mods.BOTANIA)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .tooltips(SparkManaHatchBlock::registrationTooltipLines)
            .entity(SPARK_MANA_FAMILY)
            .register();

    public static final @Nullable EntityBlockEntry<SparkManaHatchBlock, SparkManaHatchBlockEntity, BlockItem> SPARK_MANA_OUTPUT = REGISTRATE
            .entityBlock("spark_mana_output_hatch", SparkManaHatchBlock::new)
            .requires(Mods.BOTANIA)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .tooltips(SparkManaHatchBlock::registrationTooltipLines)
            .entity(SPARK_MANA_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<AuraInputHatchBlockEntity>, AuraInputHatchBlockEntity, BlockItem> AURA_INPUT = REGISTRATE
            .entityBlock("aura_input_hatch", RecipeResourceHatchBlock<AuraInputHatchBlockEntity>::new)
            .requires(Mods.NATURES_AURA)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity("aura_input_hatch", () -> new Factory<>(AuraInputHatchBlockEntity.class, AuraInputHatchBlockEntity::new))
            .register();

    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<HeatHatchBlockEntity>, HeatHatchBlockEntity, BlockItem> HEAT_INPUT = REGISTRATE
            .entityBlock("heat_input_hatch", RecipeResourceHatchBlock<HeatHatchBlockEntity>::new)
            .requires(Mods.MEKANISM)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(HEAT_FAMILY)
            .register();

    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<HeatHatchBlockEntity>, HeatHatchBlockEntity, BlockItem> HEAT_OUTPUT = REGISTRATE
            .entityBlock("heat_output_hatch", RecipeResourceHatchBlock<HeatHatchBlockEntity>::new)
            .requires(Mods.MEKANISM)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(HEAT_FAMILY)
            .register();

    public static final @Nullable EntityBlockEntry<PatternProviderBlock, PatternProviderBlockEntity, PatternProviderBlockItem> ME_PATTERN_PROVIDER = REGISTRATE
            .entityBlock("me_pattern_provider", PatternProviderBlock::new)
            .requires(Mods.AE2)
            .strength(3F)
            .creative(CreativeSection.PATTERN_BLOCKS)
            .menu(MachineMenu.PATTERN_PROVIDER)
            .item(PatternProviderBlockItem::new)
            .entity("pattern_provider", () -> new Factory<>(PatternProviderBlockEntity.class, PatternProviderBlockEntity::new))
            .register();

    public static final @Nullable EntityBlockEntry<CompressedAirHatchBlock, CompressedAirHatchBlockEntity, BlockItem> COMPRESSED_AIR_INPUT = REGISTRATE
            .entityBlock("compressed_air_input_hatch", CompressedAirHatchBlock::new)
            .requires(Mods.PNEUMATIC_CRAFT)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(COMPRESSED_AIR_FAMILY)
            .register();

    public static final @Nullable EntityBlockEntry<CompressedAirHatchBlock, CompressedAirHatchBlockEntity, BlockItem> COMPRESSED_AIR_OUTPUT = REGISTRATE
            .entityBlock("compressed_air_output_hatch", CompressedAirHatchBlock::new)
            .requires(Mods.PNEUMATIC_CRAFT)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(COMPRESSED_AIR_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<PatternMirrorBlock, PatternMirrorBlockEntity, PatternMirrorBlockItem> ME_PATTERN_MIRROR = REGISTRATE
            .entityBlock("me_pattern_mirror", PatternMirrorBlock::new)
            .requires(Mods.AE2)
            .strength(3F)
            .creative(CreativeSection.PATTERN_BLOCKS)
            .item(PatternMirrorBlockItem::new)
            .entity("pattern_mirror", () -> new Factory<>(PatternMirrorBlockEntity.class, PatternMirrorBlockEntity::new))
            .register();

    // Preserve declaration order in the registries, casing group and creative section.
    static {
        registerVariants();
    }

    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<MachineCasingBlockEntity>, MachineCasingBlockEntity, BlockItem> AURA_OUTPUT = REGISTRATE
            .entityBlock("aura_output_hatch", RecipeResourceHatchBlock<MachineCasingBlockEntity>::new)
            .requires(Mods.NATURES_AURA)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .entity(CASING_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<MachineCasingBlockEntity>, MachineCasingBlockEntity, BlockItem> WILL_INPUT = REGISTRATE
            .entityBlock("will_input_hatch", RecipeResourceHatchBlock<MachineCasingBlockEntity>::new)
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .entity(CASING_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<MachineCasingBlockEntity>, MachineCasingBlockEntity, BlockItem> WILL_OUTPUT = REGISTRATE
            .entityBlock("will_output_hatch", RecipeResourceHatchBlock<MachineCasingBlockEntity>::new)
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .entity(CASING_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<MachineCasingBlockEntity>, MachineCasingBlockEntity, BlockItem> MULTI_WILL_INPUT = REGISTRATE
            .entityBlock("multi_will_input_hatch", RecipeResourceHatchBlock<MachineCasingBlockEntity>::new)
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .entity(CASING_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<MachineCasingBlockEntity>, MachineCasingBlockEntity, BlockItem> MULTI_WILL_OUTPUT = REGISTRATE
            .entityBlock("multi_will_output_hatch", RecipeResourceHatchBlock<MachineCasingBlockEntity>::new)
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .entity(CASING_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<MachineCasingBlockEntity>, MachineCasingBlockEntity, BlockItem> VIS_INPUT = REGISTRATE
            .entityBlock("vis_input_hatch", RecipeResourceHatchBlock<MachineCasingBlockEntity>::new)
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .entity(CASING_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<MachineCasingBlockEntity>, MachineCasingBlockEntity, BlockItem> VIS_OUTPUT = REGISTRATE
            .entityBlock("vis_output_hatch", RecipeResourceHatchBlock<MachineCasingBlockEntity>::new)
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .entity(CASING_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<MachineCasingBlockEntity>, MachineCasingBlockEntity, BlockItem> FLUX_INPUT = REGISTRATE
            .entityBlock("flux_input_hatch", RecipeResourceHatchBlock<MachineCasingBlockEntity>::new)
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .entity(CASING_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<MachineCasingBlockEntity>, MachineCasingBlockEntity, BlockItem> FLUX_OUTPUT = REGISTRATE
            .entityBlock("flux_output_hatch", RecipeResourceHatchBlock<MachineCasingBlockEntity>::new)
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .entity(CASING_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<RecipeResourceHatchBlock<MachineCasingBlockEntity>, MachineCasingBlockEntity, BlockItem> CONSTELLATION = REGISTRATE
            .entityBlock("constellation_hatch", RecipeResourceHatchBlock<MachineCasingBlockEntity>::new)
            .requires(Mods.ASTRAL_SORCERY)
            .strength(3F)
            .creative(CreativeSection.CASINGS)
            .group(CASINGS)
            .simpleItem()
            .entity(CASING_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<StarlightHatchBlock<StarlightInputHatch>, StarlightInputHatch, BlockItem> STARLIGHT_INPUT = REGISTRATE
            .entityBlock("starlight_input_hatch", StarlightHatchBlock::input)
            .requires(Mods.ASTRAL_SORCERY)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .tooltips(StarlightHatchBlock::registrationTooltipLines)
            .entity(STARLIGHT_INPUT_FAMILY)
            .register();

    public static final @Nullable EntityBlockEntry<StarlightHatchBlock<StarlightInputHatch>, StarlightInputHatch, BlockItem> STARLIGHT_INPUT_TRAIT = REGISTRATE
            .entityBlock("starlight_input_hatch_trait", StarlightHatchBlock::input)
            .requires(Mods.ASTRAL_SORCERY)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(STARLIGHT_INPUT_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<StarlightHatchBlock<StarlightInputHatch>, StarlightInputHatch, BlockItem> STARLIGHT_INPUT_BRILLIANT = REGISTRATE
            .entityBlock("starlight_input_hatch_brilliant", StarlightHatchBlock::input)
            .requires(Mods.ASTRAL_SORCERY)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(STARLIGHT_INPUT_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<StarlightHatchBlock<StarlightOutputHatch>, StarlightOutputHatch, BlockItem> STARLIGHT_OUTPUT = REGISTRATE
            .entityBlock("starlight_output_hatch", StarlightHatchBlock::output)
            .requires(Mods.ASTRAL_SORCERY)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .menu(MachineMenu.STARLIGHT)
            .simpleItem()
            .entity("starlight_output_hatch", () -> new Factory<>(StarlightOutputHatch.class, StarlightOutputHatch::new))
            .register();

    public static final @Nullable EntityBlockEntry<EssentiaHatchBlock<PipeEssentiaHatch>, PipeEssentiaHatch, BlockItem> ESSENTIA_INPUT = REGISTRATE
            .entityBlock("essentia_input_hatch", EssentiaHatchBlock<PipeEssentiaHatch>::new)
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(PIPE_ESSENTIA_FAMILY)
            .register();

    public static final @Nullable EntityBlockEntry<EssentiaHatchBlock<PipeEssentiaHatch>, PipeEssentiaHatch, BlockItem> ESSENTIA_OUTPUT = REGISTRATE
            .entityBlock("essentia_output_hatch", EssentiaHatchBlock<PipeEssentiaHatch>::new)
            .requires(Mods.THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(PIPE_ESSENTIA_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<EssentiaHatchBlock<MeEssentiaHatch>, MeEssentiaHatch, BlockItem> ME_ESSENTIA_INPUT = REGISTRATE
            .entityBlock("me_essentia_input_bus", EssentiaHatchBlock<MeEssentiaHatch>::new)
            .requires(Mods.AE2, Mods.THAUMATURGE, Mods.APPLIED_THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(ME_ESSENTIA_FAMILY)
            .register();

    public static final @Nullable EntityBlockEntry<EssentiaHatchBlock<MeEssentiaHatch>, MeEssentiaHatch, BlockItem> ME_ESSENTIA_STOCK = REGISTRATE
            .entityBlock("me_essentia_stock_bus", EssentiaHatchBlock<MeEssentiaHatch>::new)
            .requires(Mods.AE2, Mods.THAUMATURGE, Mods.APPLIED_THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(ME_ESSENTIA_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<EssentiaHatchBlock<MeEssentiaHatch>, MeEssentiaHatch, BlockItem> ME_ESSENTIA_OUTPUT = REGISTRATE
            .entityBlock("me_essentia_output_bus", EssentiaHatchBlock<MeEssentiaHatch>::new)
            .requires(Mods.AE2, Mods.THAUMATURGE, Mods.APPLIED_THAUMATURGE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(ME_ESSENTIA_FAMILY)
            .register();

    public static final @Nullable EntityBlockEntry<LifeEssenceHatchBlock, LifeEssenceHatchBlockEntity, BlockItem> LIFE_ESSENCE_INPUT = REGISTRATE
            .entityBlock("life_essence_input_hatch", LifeEssenceHatchBlock::new)
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(LIFE_ESSENCE_FAMILY)
            .register();

    public static final @Nullable EntityBlockEntry<LifeEssenceHatchBlock, LifeEssenceHatchBlockEntity, BlockItem> LIFE_ESSENCE_OUTPUT = REGISTRATE
            .entityBlock("life_essence_output_hatch", LifeEssenceHatchBlock::new)
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity(LIFE_ESSENCE_FAMILY)
            .register();
    public static final @Nullable EntityBlockEntry<MeteorHatchBlock, MeteorHatchBlockEntity, BlockItem> METEOR_OUTPUT = REGISTRATE
            .entityBlock("meteor_output_hatch", MeteorHatchBlock::new)
            .requires(Mods.NEO_VITAE)
            .strength(3F)
            .creative(CreativeSection.TICKING_HATCHES)
            .group(TICKING_RECIPE_HATCHES)
            .simpleItem()
            .entity("meteor_output_hatch", () -> new Factory<>(MeteorHatchBlockEntity.class, MeteorHatchBlockEntity::new))
            .register();

    public static final Entry<CreativeModeTab, CreativeModeTab> TAB = REGISTRATE.tab("machines")
            .title("itemGroup.mmcece.machines", "MMCE Community Edition", "模块化机械 - 社区社区版")
            .icon(() -> CONTROLLER.asItem().getDefaultInstance())
            .displayItems(MachineCreativeTab::displayItems)
            .register();

    public static final @Nullable Entry<BlockEntityType<?>, BlockEntityType<PipeEssentiaHatch>> PIPE_ESSENTIA_ENTITY = PIPE_ESSENTIA_FAMILY.activeDefinition();
    public static final @Nullable Entry<BlockEntityType<?>, BlockEntityType<MeEssentiaHatch>> ME_ESSENTIA_ENTITY = ME_ESSENTIA_FAMILY.activeDefinition();
    public static final @Nullable Entry<BlockEntityType<?>, BlockEntityType<LifeEssenceHatchBlockEntity>> LIFE_ESSENCE_ENTITY = LIFE_ESSENCE_FAMILY.activeDefinition();
    public static final Entry<BlockEntityType<?>, BlockEntityType<MachineHatchBlockEntity>> HATCH_ENTITY = HATCH_FAMILY.definition();
    public static final Entry<BlockEntityType<?>, BlockEntityType<MachineCasingBlockEntity>> CASING_ENTITY = CASING_FAMILY.definition();
    public static final @Nullable Entry<BlockEntityType<?>, BlockEntityType<EmberInputHatchBlockEntity>> EMBER_INPUT_ENTITY = EMBER_INPUT_FAMILY.activeDefinition();
    public static final @Nullable Entry<BlockEntityType<?>, BlockEntityType<SparkManaHatchBlockEntity>> SPARK_MANA_ENTITY = SPARK_MANA_FAMILY.activeDefinition();
    public static final @Nullable Entry<BlockEntityType<?>, BlockEntityType<HeatHatchBlockEntity>> HEAT_ENTITY = HEAT_FAMILY.activeDefinition();
    public static final @Nullable Entry<BlockEntityType<?>, BlockEntityType<NetworkHatchBlockEntity>> NETWORK_HATCH_ENTITY = NETWORK_HATCH_FAMILY.activeDefinition();
    public static final @Nullable Entry<BlockEntityType<?>, BlockEntityType<CompressedAirHatchBlockEntity>> COMPRESSED_AIR_ENTITY = COMPRESSED_AIR_FAMILY.activeDefinition();
    public static final Entry<BlockEntityType<?>, BlockEntityType<UpgradeBusBlockEntity>> UPGRADE_BUS_ENTITY = UPGRADE_BUS_FAMILY.definition();
    public static final Entry<BlockEntityType<?>, BlockEntityType<ParallelControllerBlockEntity>> PARALLEL_CONTROLLER_ENTITY = PARALLEL_CONTROLLER_FAMILY.definition();

    private MachineRegistries() {}

    /** Triggers static built-in declarations before the registrar is attached to the mod event bus. */
    public static void prepareRegistration() {}

    static MachineRegistrar.HatchRegistrationBuilder hatch(String id) {
        return REGISTRATE.hatch(id, HATCH_FAMILY);
    }

    static void publishHatches() {
        var hatches = new LinkedHashMap<ResourceLocation, Block>();
        for (var holder : REGISTRATE.registeredBlocks()) {
            var block = holder.get();
            if (block instanceof HatchBlock) {
                hatches.put(holder.getId(), block);
            }
        }
        for (var holder : ExternalHatchRegistrationRegistry.registeredBlocks()) {
            if (!holder.get().hasEntityBinding()) {
                throw new IllegalStateException("Missing shared port entity registration for external block " + holder.getId());
            }
            hatches.put(holder.getId(), holder.get());
        }
        HatchBlockVariants.installRegistered(hatches);
    }

    private static void registerVariants() {
        for (var tier : ParallelControllerTier.values()) {
            String id = "parallel_controller_" + tier.path();
            REGISTRATE.entityBlock(id, p -> new ParallelControllerBlock(p, tier))
                    .strength(5F)
                    .creative(CreativeSection.PARALLEL_CONTROLLERS)
                    .simpleItem()
                    .tooltips(ParallelControllerBlock::registrationTooltipLines)
                    .group(PARALLEL_CONTROLLERS)
                    .entity(PARALLEL_CONTROLLER_FAMILY)
                    .register();
        }
        for (var tier : UpgradeBusTier.values()) {
            String id = "upgrade_bus_" + tier.name().toLowerCase(Locale.ROOT);
            REGISTRATE.entityBlock(id, p -> new UpgradeBusBlock(p, tier))
                    .strength(3F)
                    .creative(CreativeSection.UPGRADE_BUSES)
                    .simpleItem()
                    .tooltips(UpgradeBusBlock::registrationTooltipLines)
                    .group(UPGRADE_BUSES)
                    .entity(UPGRADE_BUS_FAMILY)
                    .register();
        }
        CASINGS.put("environment_hatch", ENVIRONMENT_HATCH);
        for (String name : new String[] { "plain", "vent", "firebox", "gearbox", "reinforced", "circuitry" }) {
            String id = "machine_casing_" + name;
            var definition = REGISTRATE.entityBlock(id, MachineCasingBlock::new)
                    .strength(2F)
                    .creative(CreativeSection.CASINGS)
                    .simpleItem()
                    .entity(CASING_FAMILY)
                    .register();
            CASINGS.put(name, definition);
        }
        for (HatchKind kind : HatchKind.values()) {
            HatchBlockVariants.forKind(kind).tiers().forEach((tier, location) -> {
                String id = location.getPath();
                hatch(id)
                        .channel(HatchChannelSpec.SINGLE_CHANNEL_ID, kind, tier)
                        .creative(CreativeSection.RESOURCE_HATCHES)
                        .group(HATCHES)
                        .simpleItem()
                        .tooltips(MachineHatchBlock::registrationTooltipLines)
                        .register();
            });
        }
        if (!FMLEnvironment.production) {
            hatch("quad_input_hatch")
                    .requires(Mods.MEKANISM)
                    .fluidInput(100000, 100)
                    .itemInput(64)
                    .chemicalInput(100000, 100)
                    .energyInput(1000000, 100)
                    .aliases(false)
                    .creative(CreativeSection.RESOURCE_HATCHES)
                    .group(HATCHES)
                    .simpleItem()
                    .tooltips(MachineHatchBlock::registrationTooltipLines)
                    .register();
        }
        for (HatchKind kind : HatchKind.values()) {
            HatchBlockVariants.forKind(kind).network().ifPresent(location -> {
                String id = location.getPath();
                var block = REGISTRATE.entityBlock(id, p -> new NetworkHatchBlock(p, kind))
                        .strength(3F)
                        .creative(CreativeSection.NETWORK_HATCHES)
                        .tooltips(NetworkHatchBlock::registrationTooltipLines);
                if (HatchSpec.network(kind).supportsInputGroup()) {
                    block.menu(MachineMenu.GROUP_INPUT);
                }
                var definition = block.item(NetworkHatchBlockItem::new)
                        .entity(NETWORK_HATCH_FAMILY)
                        .register();
                NETWORK_HATCHES.put(id, definition);
            });
        }
        if (Mods.EMBERS.isLoaded()) {
            for (var tier : EmberHatchTier.values()) {
                String id = "ember_input_hatch_" + tier.path();
                REGISTRATE.entityBlock(id, p -> new EmberInputHatchBlock(p, tier))
                        .strength(3F)
                        .creative(CreativeSection.EMBER_HATCHES)
                        .simpleItem()
                        .tooltips(EmberInputHatchBlock::registrationTooltipLines)
                        .group(EMBER_INPUT_HATCHES)
                        .entity(EMBER_INPUT_FAMILY)
                        .register();
            }
        }
    }

    static void registerMachines(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            for (var machine : DedicatedControllerCatalog.machines()) {
                String path = "blueprint/" + machine.id().getNamespace() + "/" + machine.id().getPath();
                var blueprint = REGISTRATE
                        .item(path, properties -> new MachineBlueprintItem(properties.stacksTo(16), machine))
                        .withoutDefaultEnglishName()
                        .register();
                BLUEPRINTS.put(machine.id(), blueprint);
            }
            for (var entry : DedicatedControllerCatalog.entries()) {
                String path = entry.registryPath();
                if (entry.factory()) {
                    var definition = REGISTRATE.entityBlock(path, p -> new FactoryControllerBlock(p, entry))
                            .withoutDefaultEnglishName()
                            .strength(5F)
                            .item((block, properties) -> new DedicatedControllerItem(block, properties, entry))
                            .entity(FACTORY_CONTROLLER_FAMILY)
                            .register();
                    DEDICATED_FACTORIES.put(entry.id(), definition);
                } else {
                    var definition = REGISTRATE.entityBlock(path, p -> new MachineControllerBlock(p, entry))
                            .withoutDefaultEnglishName()
                            .strength(5F)
                            .item((block, properties) -> new DedicatedControllerItem(block, properties, entry))
                            .entity(CONTROLLER_FAMILY)
                            .register();
                    DEDICATED_CONTROLLERS.put(entry.id(), definition);
                }
            }
        }
    }
}
