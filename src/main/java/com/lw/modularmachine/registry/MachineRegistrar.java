package com.lw.modularmachine.registry;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.hatch.ExternalHatchSpec;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.block.ae2.NetworkHatchBlock;
import com.lw.modularmachine.block.embers.EmberInputHatchBlock;
import com.lw.modularmachine.block.mmcece.MachineCasingBlock;
import com.lw.modularmachine.block.mmcece.MachineHatchBlock;
import com.lw.modularmachine.block.mmcece.UpgradeBusBlock;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.ParallelControllerBlock;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.blockentity.botania.SparkManaHatchBlockEntity;
import com.lw.modularmachine.blockentity.embers.EmberInputHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.ParallelControllerBlockEntity;
import com.lw.modularmachine.item.MachineBlueprintItem;
import com.lw.modularmachine.item.MachineTooltipItem;
import com.lw.modularmachine.item.ae2.NetworkHatchBlockItem;
import com.lw.modularmachine.item.controller.DedicatedControllerItem;
import com.lw.modularmachine.machine.component.EmberHatchTier;
import com.lw.modularmachine.machine.component.HatchBlockVariants;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchChannelSpec;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchSpec;
import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.parallel.ParallelControllerTier;
import com.lw.modularmachine.machine.upgrade.UpgradeBusTier;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;
import com.lw.modularmachine.menu.upgrade.UpgradeBusMenu;
import com.lw.modularmachine.registry.MachineBlockCatalog.BlockPresentation;
import com.lw.modularmachine.registry.MachineBlockCatalog.CreativeSection;
import com.lw.modularmachine.util.Mods;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.network.IContainerFactory;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.RegisterEvent;

import com.mojang.serialization.Codec;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

/** Owns MMCE content declarations and coordinates their platform registry entries. */
public final class MachineRegistrar {

    private final DeferredRegister.Blocks blocks = DeferredRegister.createBlocks(ModularMachine.MODID);
    private final DeferredRegister.Items items = DeferredRegister.createItems(ModularMachine.MODID);
    private final DeferredRegister<BlockEntityType<?>> blockEntities = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ModularMachine.MODID);
    private final DeferredRegister<MenuType<?>> menus = DeferredRegister.create(Registries.MENU, ModularMachine.MODID);
    private final DeferredRegister<DataComponentType<?>> dataComponents = DeferredRegister.create(Registries.DATA_COMPONENT_TYPE, ModularMachine.MODID);
    private final DeferredRegister<CreativeModeTab> tabs = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ModularMachine.MODID);
    private final MachineBlockCatalog catalog = new MachineBlockCatalog();
    private final MachineLanguageCatalog languages = new MachineLanguageCatalog();
    private final Map<String, String> menuScreens = new LinkedHashMap<>();
    private final Map<String, DeferredHolder<MenuType<?>, ? extends MenuType<?>>> menuTypes = new LinkedHashMap<>();
    private final Map<String, String> entityRenderers = new LinkedHashMap<>();
    private final Map<ResourceLocation, RegistryBuilder<?>> additionalRegistries = new LinkedHashMap<>();
    private boolean registriesRegistered;

    public static final MachineRegistrar REGISTRATE = new MachineRegistrar();

    public record Factory<T extends BlockEntity>(Class<T> type, BlockEntityType.BlockEntitySupplier<T> constructor) {}

    static DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineHatchBlockEntity>> HATCH_ENTITY;
    static DeferredHolder<MenuType<?>, MenuType<MachineHatchMenu>> HATCH_MENU;
    static DeferredHolder<MenuType<?>, MenuType<GroupInputMenu>> GROUP_INPUT_MENU;
    static DeferredHolder<MenuType<?>, MenuType<MachineResourceMenu>> RESOURCE_MENU;
    static DeferredHolder<BlockEntityType<?>, BlockEntityType<NetworkHatchBlockEntity>> NETWORK_HATCH_ENTITY;
    static DeferredHolder<MenuType<?>, MenuType<NetworkHatchMenu>> NETWORK_HATCH_MENU;
    static DeferredHolder<BlockEntityType<?>, BlockEntityType<EmberInputHatchBlockEntity>> EMBER_INPUT_ENTITY;
    static DeferredHolder<BlockEntityType<?>, BlockEntityType<SparkManaHatchBlockEntity>> SPARK_MANA_ENTITY;
    static DeferredHolder<BlockEntityType<?>, BlockEntityType<UpgradeBusBlockEntity>> UPGRADE_BUS_ENTITY;
    static DeferredHolder<MenuType<?>, MenuType<UpgradeBusMenu>> UPGRADE_BUS_MENU;
    static DeferredHolder<BlockEntityType<?>, BlockEntityType<ParallelControllerBlockEntity>> PARALLEL_CONTROLLER_ENTITY;
    static DeferredHolder<MenuType<?>, MenuType<ParallelControllerMenu>> PARALLEL_CONTROLLER_MENU;

    private MachineRegistrar() {}

    Collection<? extends DeferredHolder<Block, ? extends Block>> registeredBlocks() {
        return blocks.getEntries();
    }

    Collection<? extends DeferredHolder<Item, ? extends Item>> registeredItems() {
        return items.getEntries();
    }

    MachineBlockCatalog catalog() {
        return catalog;
    }

    MachineLanguageCatalog languages() {
        return languages;
    }

    /** Shared base properties for blocks submitted to the registrar-owned registry. */
    private BlockBehaviour.Properties properties() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops();
    }

    private <T extends BlockEntity> DeferredHolder<BlockEntityType<?>, BlockEntityType<T>> registerEntity(
                                                                                                          String name,
                                                                                                          Supplier<Factory<T>> factory,
                                                                                                          Supplier<Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>>> blocks) {
        return blockEntities.register(name, id -> {
            var definition = factory.get();
            return createEntity(id, definition.type(), definition.constructor(), blocks.get());
        });
    }

    static <T extends BlockEntity> BlockEntityType<T> createEntity(
                                                                   ResourceLocation id,
                                                                   Class<T> entityClass,
                                                                   BlockEntityType.BlockEntitySupplier<T> factory,
                                                                   Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>> definitions) {
        var holders = definitions.toList();
        var blocks = holders.stream().map(DeferredBlock::get).toList();
        var seen = new HashSet<Block>();
        for (int index = 0; index < blocks.size(); index++) {
            if (!seen.add(blocks.get(index))) {
                throw new IllegalStateException("Duplicate block " + holders.get(index).getId() + " for " + id);
            }
        }

        var type = BlockEntityType.Builder.of(factory, blocks.toArray(Block[]::new)).build(null);
        BlockEntityTicker<T> ticker = ServerTicking.class.isAssignableFrom(entityClass) ? (level, pos, state, entity) -> ((ServerTicking) entity).serverTick() : null;
        var binding = new MMBaseBlock.Binding<>(id, entityClass, type, ticker);
        for (int index = 0; index < blocks.size(); index++) {
            blocks.get(index).bindEntity(holders.get(index).getId(), binding);
        }
        return type;
    }

    private void verifyBindings(RegisterEvent event) {
        if (!event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) {
            return;
        }
        for (var holder : REGISTRATE.blocks.getEntries()) {
            if (holder.get() instanceof MMBaseBlock<?> block && !block.hasEntityBinding()) {
                throw new IllegalStateException("Missing block entity registration for " + holder.getId());
            }
        }
        for (var holder : ExternalHatchRegistrationRegistry.registeredBlocks()) {
            if (!holder.get().hasEntityBinding()) {
                throw new IllegalStateException("Missing shared port entity registration for external block " + holder.getId());
            }
        }
    }

    public Map<String, String> menuScreens() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(menuScreens));
    }

    public Map<String, DeferredHolder<MenuType<?>, ? extends MenuType<?>>> menuTypes() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(menuTypes));
    }

    public Map<String, String> entityRenderers() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(entityRenderers));
    }

    public <B extends Block> BlockBuilder<B> block(String name, Function<BlockBehaviour.Properties, B> factory) {
        return block(ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, name), factory);
    }

    /** Starts a block declaration for an adapter that owns a different namespace or registry event. */
    public <B extends Block> BlockBuilder<B> block(ResourceLocation id, Function<BlockBehaviour.Properties, B> factory) {
        return new BlockBuilder<>(this, id, factory);
    }

    /** Returns the registrar-owned declaration chain for any additional NeoForge registry. */
    @SuppressWarnings("unchecked")
    public <T> RegistryBuilder<T> registry(ResourceKey<? extends Registry<T>> registryKey) {
        Objects.requireNonNull(registryKey, "registryKey");
        if (registriesRegistered) {
            throw new IllegalStateException("Registry declarations are already attached to the mod event bus");
        }
        ResourceLocation key = registryKey.location();
        var existing = additionalRegistries.get(key);
        if (existing != null) {
            return (RegistryBuilder<T>) existing;
        }
        var declaration = new RegistryBuilder<>(this, registryKey);
        additionalRegistries.put(key, declaration);
        return declaration;
    }

    private void ensureRegistryDeclarationsOpen(ResourceLocation registryKey) {
        if (registriesRegistered) {
            throw new IllegalStateException("Registry " + registryKey + " is already attached to the mod event bus");
        }
    }

    /** Starts a chain that owns a single standalone item registration. */
    public <I extends Item> ItemBuilder<I> item(String name, Function<Item.Properties, I> factory) {
        return new ItemBuilder<>(this, name, factory, false);
    }

    /** Starts a chain for a standard item with vanilla properties. */
    public ItemBuilder<Item> simpleItem(String name) {
        return new ItemBuilder<>(this, name, Item::new, true);
    }

    /** Starts the shared ordinary-hatch declaration chain. */
    public HatchRegistrationBuilder hatch(String name) {
        return new HatchRegistrationBuilder(this, name);
    }

    private static final class LanguageSpec {

        private final Map<String, Map<String, String>> defaults = new LinkedHashMap<>();
        private final Map<String, Map<String, String>> translations = new LinkedHashMap<>();

        private void defaultTranslation(String locale, String key, String value) {
            defaults.computeIfAbsent(locale, ignored -> new LinkedHashMap<>()).putIfAbsent(key, value);
        }

        private void removeDefaultTranslation(String locale, String key) {
            var entries = defaults.get(locale);
            if (entries != null) {
                entries.remove(key);
            }
        }

        private void translation(String locale, String key, String value) {
            translations.computeIfAbsent(locale, ignored -> new LinkedHashMap<>()).put(key, value);
        }

        private void commit(MachineLanguageCatalog catalog) {
            defaults.forEach((locale, entries) -> entries.forEach((key, value) -> catalog.defaultTranslation(locale, key, value)));
            translations.forEach((locale, entries) -> entries.forEach((key, value) -> catalog.declare(locale, key, value)));
        }
    }

    /** Starts a chain for one persistent and network-synchronized data component. */
    public <T> DataComponentBuilder<T> dataComponent(String name) {
        return new DataComponentBuilder<>(this, name);
    }

    /** Starts a chain for one creative tab. */
    public TabBuilder tab(String name) {
        return new TabBuilder(this, name);
    }

    static DeferredBlock<MachineHatchBlock> externalHatch(
                                                          DeferredRegister.Blocks blocks, ExternalHatchSpec spec, HatchDefinition definition) {
        return REGISTRATE.block(spec.id(), properties -> MachineHatchBlock.external(properties, definition))
                .strength(3F, 10F)
                .tooltips(MachineHatchBlock::registrationTooltipLines)
                .registerInto(blocks);
    }

    static void registerVariants() {
        for (var tier : ParallelControllerTier.values()) {
            String id = "parallel_controller_" + tier.path();
            var declaration = REGISTRATE.block(id, p -> new ParallelControllerBlock(p, tier))
                    .strength(5F)
                    .creative(CreativeSection.PARALLEL_CONTROLLERS)
                    .simpleItem()
                    .tooltips(ParallelControllerBlock::registrationTooltipLines);
            if (MachineRegistries.PARALLEL_CONTROLLERS.isEmpty()) {
                declaration.entity(
                        "parallel_controller",
                        () -> new Factory<>(ParallelControllerBlockEntity.class, ParallelControllerBlockEntity::new),
                        MachineRegistries::parallelControllerBlocks)
                        .menu("parallel_controller", ParallelControllerMenu::new, "parallel_controller");
            }
            var definition = declaration.register();
            if (definition.entityHolder() != null) {
                PARALLEL_CONTROLLER_ENTITY = definition.entityHolder();
                PARALLEL_CONTROLLER_MENU = definition.menuHolder("parallel_controller");
            }
            MachineRegistries.PARALLEL_CONTROLLERS.put(id, definition.block());
        }
        for (var tier : UpgradeBusTier.values()) {
            String id = "upgrade_bus_" + tier.name().toLowerCase(Locale.ROOT);
            var declaration = REGISTRATE.block(id, p -> new UpgradeBusBlock(p, tier))
                    .strength(3F)
                    .creative(CreativeSection.UPGRADE_BUSES)
                    .simpleItem()
                    .tooltips(UpgradeBusBlock::registrationTooltipLines);
            if (MachineRegistries.UPGRADE_BUSES.isEmpty()) {
                declaration.entity(
                        "upgrade_bus",
                        () -> new Factory<>(UpgradeBusBlockEntity.class, UpgradeBusBlockEntity::new),
                        MachineRegistries::upgradeBusBlocks)
                        .menu("upgrade_bus", UpgradeBusMenu::new, "upgrade_bus");
            }
            var definition = declaration.register();
            if (definition.entityHolder() != null) {
                UPGRADE_BUS_ENTITY = definition.entityHolder();
                UPGRADE_BUS_MENU = definition.menuHolder("upgrade_bus");
            }
            MachineRegistries.UPGRADE_BUSES.put(id, definition.block());
        }
        MachineRegistries.CASINGS.put("environment_hatch", MachineRegistries.ENVIRONMENT_HATCH);
        for (String name : new String[] { "plain", "vent", "firebox", "gearbox", "reinforced", "circuitry" }) {
            String id = "machine_casing_" + name;
            var holder = REGISTRATE.block(id, MachineCasingBlock::new)
                    .strength(2F)
                    .creative(CreativeSection.CASINGS)
                    .simpleItem()
                    .registerBlock();
            MachineRegistries.CASINGS.put(name, holder);
        }
        for (HatchKind kind : HatchKind.values()) {
            HatchBlockVariants.forKind(kind).tiers().forEach((tier, location) -> {
                String id = location.getPath();
                var declaration = REGISTRATE.hatch(id)
                        .channel(HatchChannelSpec.SINGLE_CHANNEL_ID, kind, tier)
                        .creative(CreativeSection.RESOURCE_HATCHES)
                        .group(MachineRegistries.HATCHES)
                        .simpleItem()
                        .tooltips(MachineHatchBlock::registrationTooltipLines)
                        .legacyAliases();
                if (MachineRegistries.HATCHES.isEmpty()) {
                    declaration.entity(
                            "machine_port",
                            () -> new Factory<>(MachineHatchBlockEntity.class, MachineHatchBlockEntity::new),
                            MachineRegistries::allHatchBlocks)
                            .menu("machine_port", MachineHatchMenu::new, "machine_hatch")
                            .menu("input_group", GroupInputMenu::new, "group_input")
                            .menu("machine_resource", MachineResourceMenu::new, "machine_resource");
                }
                var definition = declaration.register();
                if (HATCH_ENTITY == null && definition.entityHolder() != null) {
                    HATCH_ENTITY = definition.entityHolder();
                    HATCH_MENU = definition.menuHolder("machine_port");
                    GROUP_INPUT_MENU = definition.menuHolder("input_group");
                    RESOURCE_MENU = definition.menuHolder("machine_resource");
                }
            });
        }
        for (HatchKind kind : HatchKind.values()) {
            HatchBlockVariants.forKind(kind).network().ifPresent(location -> {
                String id = location.getPath();
                var declaration = REGISTRATE.block(id, p -> new NetworkHatchBlock(p, kind))
                        .strength(3F)
                        .creative(CreativeSection.NETWORK_HATCHES)
                        .item(NetworkHatchBlockItem::new)
                        .tooltips(NetworkHatchBlock::registrationTooltipLines);
                if (MachineRegistries.NETWORK_HATCHES.isEmpty()) {
                    declaration.entity(
                            "network_port",
                            () -> new Factory<>(NetworkHatchBlockEntity.class, NetworkHatchBlockEntity::new),
                            MachineRegistries::networkHatchBlocks)
                            .menu("network_port", NetworkHatchMenu::new, "network_hatch");
                }
                var definition = declaration.register();
                if (NETWORK_HATCH_ENTITY == null && definition.entityHolder() != null) {
                    NETWORK_HATCH_ENTITY = definition.entityHolder();
                    NETWORK_HATCH_MENU = definition.menuHolder("network_port");
                }
                MachineRegistries.NETWORK_HATCHES.put(id, definition.block());
            });
        }
        if (Mods.EMBERS.isLoaded()) {
            for (var tier : EmberHatchTier.values()) {
                String id = "ember_input_hatch_" + tier.path();
                var declaration = REGISTRATE.block(id, p -> new EmberInputHatchBlock(p, tier))
                        .strength(3F)
                        .creative(CreativeSection.EMBER_HATCHES)
                        .simpleItem()
                        .tooltips(EmberInputHatchBlock::registrationTooltipLines);
                if (MachineRegistries.EMBER_INPUT_HATCHES.isEmpty()) {
                    declaration.entity(
                            "ember_input_hatch",
                            () -> new Factory<>(EmberInputHatchBlockEntity.class, EmberInputHatchBlockEntity::new),
                            MachineRegistries::emberHatchBlocks);
                }
                var definition = declaration.register();
                if (EMBER_INPUT_ENTITY == null && definition.entityHolder() != null) {
                    EMBER_INPUT_ENTITY = definition.entityHolder();
                }
                MachineRegistries.EMBER_INPUT_HATCHES.put(id, definition.block());
            }
        }
    }

    private void registerMachines(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            for (var machine : DedicatedControllerCatalog.machines()) {
                String path = "blueprint/" + machine.id().getNamespace() + "/" + machine.id().getPath();
                var blueprint = REGISTRATE
                        .item(path, properties -> new MachineBlueprintItem(properties.stacksTo(16), machine))
                        .withoutDefaultEnglishName()
                        .register();
                MachineRegistries.BLUEPRINTS.put(machine.id(), blueprint);
            }
            for (var entry : DedicatedControllerCatalog.entries()) {
                String path = entry.registryPath();
                if (entry.factory()) {
                    var holder = REGISTRATE.block(path, p -> new FactoryControllerBlock(p, entry))
                            .withoutDefaultEnglishName()
                            .strength(5F)
                            .item((block, properties) -> new DedicatedControllerItem(block, properties, entry))
                            .registerBlock();
                    MachineRegistries.DEDICATED_FACTORIES.put(entry.id(), holder);
                } else {
                    var holder = REGISTRATE.block(path, p -> new MachineControllerBlock(p, entry))
                            .withoutDefaultEnglishName()
                            .strength(5F)
                            .item((block, properties) -> new DedicatedControllerItem(block, properties, entry))
                            .registerBlock();
                    MachineRegistries.DEDICATED_CONTROLLERS.put(entry.id(), holder);
                }
            }
        }
    }

    public void register(IEventBus bus) {
        if (registriesRegistered) {
            throw new IllegalStateException("Machine registrar was already attached to a mod event bus");
        }
        MachineDataComponents.prepareRegistration();
        registriesRegistered = true;
        bus.addListener(EventPriority.HIGHEST, this::registerMachines);
        blocks.register(bus);
        items.register(bus);
        blockEntities.register(bus);
        bus.addListener(EventPriority.LOWEST, this::verifyBindings);
        menus.register(bus);
        dataComponents.register(bus);
        tabs.register(bus);
        additionalRegistries.values().forEach(registry -> registry.attach(bus));
    }

    /** Typed declaration view over a registrar-owned NeoForge deferred register. */
    public static final class RegistryBuilder<T> {

        private final MachineRegistrar registrate;
        private final ResourceLocation registryKey;
        private final DeferredRegister<T> deferredRegister;

        private RegistryBuilder(MachineRegistrar registrate, ResourceKey<? extends Registry<T>> registryKey) {
            this.registrate = registrate;
            this.registryKey = registryKey.location();
            deferredRegister = DeferredRegister.create(registryKey, ModularMachine.MODID);
        }

        public <I extends T> DeferredHolder<T, I> entry(String name, Supplier<? extends I> factory) {
            registrate.ensureRegistryDeclarationsOpen(registryKey);
            return deferredRegister.register(name, factory);
        }

        private void attach(IEventBus bus) {
            deferredRegister.register(bus);
        }
    }

    /** Fluent declaration of one persistent and synchronized item data component. */
    public static final class DataComponentBuilder<T> {

        private final MachineRegistrar registrate;
        private final String name;
        private @Nullable Codec<T> persistentCodec;
        private @Nullable StreamCodec<? super RegistryFriendlyByteBuf, T> networkCodec;
        private boolean registered;

        private DataComponentBuilder(MachineRegistrar registrate, String name) {
            this.registrate = registrate;
            this.name = name;
        }

        public DataComponentBuilder<T> persistent(Codec<T> codec) {
            ensureOpen();
            persistentCodec = codec;
            return this;
        }

        public DataComponentBuilder<T> networkSynchronized(StreamCodec<? super RegistryFriendlyByteBuf, T> codec) {
            ensureOpen();
            networkCodec = codec;
            return this;
        }

        public DeferredHolder<DataComponentType<?>, DataComponentType<T>> register() {
            ensureOpen();
            registered = true;
            if (persistentCodec == null || networkCodec == null) {
                throw new IllegalStateException("Data component " + name + " requires persistent and network codecs");
            }
            Codec<T> codec = persistentCodec;
            StreamCodec<? super RegistryFriendlyByteBuf, T> streamCodec = networkCodec;
            return registrate.dataComponents.register(
                    name,
                    () -> DataComponentType.<T>builder()
                            .persistent(codec)
                            .networkSynchronized(streamCodec)
                            .build());
        }

        private void ensureOpen() {
            if (registered) {
                throw new IllegalStateException("Data component declaration " + name + " is already registered");
            }
        }
    }

    /** Fluent declaration of one creative tab. */
    public static final class TabBuilder {

        private final MachineRegistrar registrate;
        private final String name;
        private @Nullable Component title;
        private @Nullable Supplier<ItemStack> icon;
        private CreativeModeTab.DisplayItemsGenerator displayItems;
        private boolean registered;

        private TabBuilder(MachineRegistrar registrate, String name) {
            this.registrate = registrate;
            this.name = name;
        }

        public TabBuilder title(String key, String english, String chinese) {
            ensureOpen();
            registrate.languages.declare("en_us", key, english);
            registrate.languages.declare("zh_cn", key, chinese);
            title = Component.translatable(key);
            return this;
        }

        public TabBuilder title(Component title) {
            ensureOpen();
            this.title = title;
            return this;
        }

        public TabBuilder icon(Supplier<ItemStack> icon) {
            ensureOpen();
            this.icon = icon;
            return this;
        }

        public TabBuilder displayItems(CreativeModeTab.DisplayItemsGenerator displayItems) {
            ensureOpen();
            this.displayItems = displayItems;
            return this;
        }

        public DeferredHolder<CreativeModeTab, CreativeModeTab> register() {
            ensureOpen();
            registered = true;
            if (title == null || icon == null || displayItems == null) {
                throw new IllegalStateException("Creative tab " + name + " requires a title, icon, and item generator");
            }
            Component registeredTitle = title;
            Supplier<ItemStack> registeredIcon = icon;
            CreativeModeTab.DisplayItemsGenerator registeredDisplayItems = displayItems;
            return registrate.tabs.register(
                    name,
                    () -> CreativeModeTab.builder()
                            .title(registeredTitle)
                            .icon(registeredIcon)
                            .displayItems(registeredDisplayItems)
                            .build());
        }

        private void ensureOpen() {
            if (registered) {
                throw new IllegalStateException("Creative tab declaration " + name + " is already registered");
            }
        }
    }

    public static final class BlockBuilder<B extends Block> {

        private final MachineRegistrar registrate;
        private final ResourceLocation id;
        private final String name;
        private final Function<BlockBehaviour.Properties, B> factory;
        private final LanguageSpec language = new LanguageSpec();
        private @Nullable Mods dependency;
        private Consumer<BlockBehaviour.Properties> properties = ignored -> {};
        private CreativeSection creative;
        private BlockPresentation presentation;
        private Consumer<DeferredBlock<B>> group;
        private BiFunction<Block, Item.Properties, BlockItem> itemFactory;
        private Consumer<Item.Properties> blockItemProperties = ignored -> {};
        private boolean customBlockItemProperties;
        private boolean registerItem;
        private @Nullable DeferredItem<? extends Item> itemHolder;
        private EntitySpec<?> entity;
        private final Map<String, MenuSpec<?>> menus = new LinkedHashMap<>();
        private final List<BiFunction<B, ItemStack, List<Component>>> tooltips = new ArrayList<>();
        private @Nullable String rendererKey;
        private boolean registered;

        private BlockBuilder(MachineRegistrar registrate, ResourceLocation id, Function<BlockBehaviour.Properties, B> factory) {
            this.registrate = registrate;
            this.id = id;
            name = id.getPath();
            this.factory = factory;
            language.defaultTranslation("en_us", "block." + id.getNamespace() + "." + name, englishName(name));
        }

        /** Sets a localized block name under the key derived from this block ID. */
        public BlockBuilder<B> lang(String locale, String value) {
            ensureOpen();
            language.translation(locale, "block." + id.getNamespace() + "." + name, value);
            return this;
        }

        public BlockBuilder<B> withoutDefaultEnglishName() {
            ensureOpen();
            language.removeDefaultTranslation("en_us", "block." + id.getNamespace() + "." + name);
            return this;
        }

        /** Adds a translation entry associated with this block registration. */
        public BlockBuilder<B> translation(String locale, String key, String value) {
            ensureOpen();
            language.translation(locale, key, value);
            return this;
        }

        /** Adds a translatable tooltip line and registers its English and Chinese text. */
        public BlockBuilder<B> tooltip(String english, String chinese) {
            String suffix = tooltips.isEmpty() ? "" : "." + tooltips.size();
            return tooltip("tooltip." + id.getNamespace() + "." + name + suffix, english, chinese);
        }

        public BlockBuilder<B> tooltip(String english, String chinese, ChatFormatting color) {
            String suffix = tooltips.isEmpty() ? "" : "." + tooltips.size();
            return tooltip("tooltip." + id.getNamespace() + "." + name + suffix, english, chinese, color);
        }

        /** Adds a tooltip line with an explicit translation key and both supported locales. */
        public BlockBuilder<B> tooltip(String key, String english, String chinese) {
            return tooltip(key, english, chinese, ChatFormatting.GRAY);
        }

        public BlockBuilder<B> tooltip(String key, String english, String chinese, ChatFormatting color) {
            ensureOpen();
            language.translation("en_us", key, english);
            language.translation("zh_cn", key, chinese);
            return tooltipKey(key, color);
        }

        /** Adds an existing translation key, including any runtime arguments. */
        public BlockBuilder<B> tooltipKey(String key, Object... arguments) {
            return tooltipKey(key, ChatFormatting.GRAY, arguments);
        }

        public BlockBuilder<B> tooltipKey(String key, ChatFormatting color, Object... arguments) {
            ensureOpen();
            Component line = Component.translatable(key, arguments).withStyle(color);
            tooltips.add((block, stack) -> List.of(line));
            return this;
        }

        /** Adds a tooltip whose content depends on the registered block instance. */
        public BlockBuilder<B> tooltip(Function<? super B, ? extends Component> tooltip) {
            ensureOpen();
            tooltips.add((block, stack) -> List.of(tooltip.apply(block)));
            return this;
        }

        /** Adds a tooltip whose content depends on the block and its carried item data. */
        public BlockBuilder<B> tooltip(BiFunction<? super B, ItemStack, ? extends Component> tooltip) {
            ensureOpen();
            tooltips.add((block, stack) -> List.of(tooltip.apply(block, stack)));
            return this;
        }

        /** Adds one or more dynamic lines for this registered block. */
        public BlockBuilder<B> tooltips(BiFunction<? super B, ItemStack, ? extends Iterable<Component>> tooltips) {
            ensureOpen();
            this.tooltips.add((block, stack) -> {
                var lines = new ArrayList<Component>();
                tooltips.apply(block, stack).forEach(lines::add);
                return List.copyOf(lines);
            });
            return this;
        }

        public BlockBuilder<B> requires(Mods... dependencies) {
            ensureOpen();
            if (dependency != null) {
                return this;
            }
            for (var mod : dependencies) {
                if (!mod.isLoaded()) {
                    dependency = mod;
                    return this;
                }
            }
            return this;
        }

        public BlockBuilder<B> strength(float strength) {
            ensureOpen();
            return properties(blockProperties -> blockProperties.strength(strength, 10F));
        }

        public BlockBuilder<B> strength(float strength, float explosionResistance) {
            ensureOpen();
            return properties(blockProperties -> blockProperties.strength(strength, explosionResistance));
        }

        public BlockBuilder<B> properties(Consumer<BlockBehaviour.Properties> properties) {
            ensureOpen();
            this.properties = this.properties.andThen(properties);
            return this;
        }

        public BlockBuilder<B> creative(CreativeSection creative) {
            ensureOpen();
            this.creative = creative;
            if (presentation == null) {
                presentation = creative.presentation;
            }
            return this;
        }

        public BlockBuilder<B> presentation(BlockPresentation presentation) {
            ensureOpen();
            this.presentation = presentation;
            return this;
        }

        @SuppressWarnings({ "unchecked", "rawtypes" })
        public BlockBuilder<B> group(Map<String, ?> group) {
            ensureOpen();
            this.group = holder -> ((Map) group).put(name, holder);
            return this;
        }

        public BlockBuilder<B> simpleItem() {
            ensureOpen();
            registerItem = true;
            itemFactory = null;
            return this;
        }

        public BlockBuilder<B> item(BiFunction<Block, Item.Properties, BlockItem> itemFactory) {
            ensureOpen();
            registerItem = true;
            this.itemFactory = itemFactory;
            return this;
        }

        public BlockBuilder<B> itemProperties(Consumer<Item.Properties> itemProperties) {
            ensureOpen();
            registerItem = true;
            customBlockItemProperties = true;
            blockItemProperties = blockItemProperties.andThen(itemProperties);
            return this;
        }

        /**
         * Attach the block entity family to this declaration. If no explicit
         * valid block supplier is given, this block is the sole member.
         */
        public <T extends BlockEntity> BlockBuilder<B> entity(
                                                              String entityName,
                                                              Supplier<Factory<T>> factory) {
            ensureOpen();
            entity = new EntitySpec<>(entityName, factory, null);
            return this;
        }

        public <T extends BlockEntity> BlockBuilder<B> entity(
                                                              String entityName,
                                                              Supplier<Factory<T>> factory,
                                                              Supplier<Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>>> validBlocks) {
            ensureOpen();
            entity = new EntitySpec<>(entityName, factory, validBlocks);
            return this;
        }

        public <T extends AbstractContainerMenu> BlockBuilder<B> menu(
                                                                      String menuName,
                                                                      IContainerFactory<T> factory,
                                                                      String screenKey) {
            ensureOpen();
            addMenu(menuName, () -> IMenuTypeExtension.create(factory), screenKey);
            return this;
        }

        public <T extends AbstractContainerMenu> BlockBuilder<B> menu(
                                                                      String menuName, Supplier<MenuType<T>> factory, String screenKey) {
            ensureOpen();
            addMenu(menuName, factory, screenKey);
            return this;
        }

        private <T extends AbstractContainerMenu> void addMenu(String menuName, Supplier<MenuType<T>> factory, String screenKey) {
            if (menus.putIfAbsent(menuName, new MenuSpec<>(menuName, factory, screenKey)) != null) {
                throw new IllegalStateException("Duplicate menu " + menuName + " in block declaration " + name);
            }
        }

        public BlockBuilder<B> renderer(String rendererKey) {
            ensureOpen();
            this.rendererKey = rendererKey;
            return this;
        }

        @SuppressWarnings({ "unchecked", "rawtypes" })
        public <T extends BlockEntity> @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<T>> entityHolder() {
            return (DeferredHolder) (entity == null ? null : entity.holder);
        }

        public @Nullable MachineDefinition<B> register() {
            DeferredBlock<B> block = registerBlock();
            if (block == null) {
                return null;
            }
            Map<String, DeferredHolder<MenuType<?>, ?>> registeredMenus = new LinkedHashMap<>();
            menus.forEach((menuName, menu) -> registeredMenus.put(menuName, menu.holder));

            return new MachineDefinition<>(block, itemHolder, entityHolder(), registeredMenus);
        }

        /** Registers this declaration and returns only its block holder. */
        public @Nullable DeferredBlock<B> registerBlock() {
            ensureOpen();
            registered = true;
            if (!ModularMachine.MODID.equals(id.getNamespace())) {
                throw new IllegalStateException("Block " + id + " belongs to another namespace and must be submitted by its registry adapter");
            }
            if (dependency != null) {
                return null;
            }
            language.commit(registrate.languages);
            var holder = registrate.blocks.register(name, id -> {
                return createBlock(registrate.properties().strength(3F, 10F), id);
            });
            if (creative != null) {
                registrate.catalog.declare(creative, holder);
            }
            if (group != null) {
                group.accept(holder);
            }
            if (registerItem) {
                if (itemFactory == null && !customBlockItemProperties) {
                    itemHolder = registrate.items.registerSimpleBlockItem(holder);
                } else {
                    itemHolder = registrate.items.register(name, () -> {
                        Item.Properties itemProperties = new Item.Properties();
                        blockItemProperties.accept(itemProperties);
                        return itemFactory == null ? new BlockItem(holder.get(), itemProperties) : itemFactory.apply(holder.get(), itemProperties);
                    });
                }
            }
            if (entity != null) {
                entity.register(registrate, holder);
            }
            menus.values().forEach(menu -> menu.register(registrate));
            if (rendererKey != null) {
                registrate.entityRenderers.put(name, rendererKey);
            }
            return holder;
        }

        /** Submits a declaration to another mod's block register for that mod's namespace. */
        public DeferredBlock<B> registerInto(DeferredRegister.Blocks target) {
            ensureOpen();
            registered = true;
            Objects.requireNonNull(target, "target");
            if (!target.getNamespace().equals(id.getNamespace())) {
                throw new IllegalArgumentException("Block " + id + " must be submitted to its namespace-owned block register");
            }
            if (dependency != null) {
                throw new IllegalStateException("External block " + id + " cannot be registered because " + dependency + " is unavailable");
            }
            requireExternalAdapterOwnership();
            return target.register(name, registryId -> createBlock(registrate.properties().strength(3F, 10F), registryId));
        }

        /**
         * Builds this declaration for a registry adapter that owns its own
         * registration event. The adapter remains responsible for submitting
         * the returned block and registering any related objects.
         */
        public B createForExternalRegistry(Supplier<BlockBehaviour.Properties> baseProperties) {
            ensureOpen();
            registered = true;
            if (dependency != null) {
                throw new IllegalStateException("External block " + id + " cannot be created because " + dependency + " is unavailable");
            }
            requireExternalAdapterOwnership();
            return createBlock(Objects.requireNonNull(baseProperties.get(), "baseProperties"), id);
        }

        private void requireExternalAdapterOwnership() {
            if (creative != null || group != null || registerItem || entity != null || !menus.isEmpty() || rendererKey != null) {
                throw new IllegalStateException("External block " + id + " has related registrations owned by its registry adapter");
            }
        }

        private B createBlock(BlockBehaviour.Properties blockProperties, ResourceLocation blockId) {
            properties.accept(blockProperties);
            B block = factory.apply(blockProperties);
            if (!tooltips.isEmpty()) {
                if (!(block instanceof MMBaseBlock<?> baseBlock)) {
                    throw new IllegalStateException("Block " + blockId + " declares builder tooltips but does not extend MMBaseBlock");
                }
                @SuppressWarnings("unchecked")
                MMBaseBlock<BlockEntity> typedBlock = (MMBaseBlock<BlockEntity>) baseBlock;
                typedBlock.installRegisteredTooltips(tooltips.stream()
                        .<Function<ItemStack, List<Component>>>map(tooltip -> stack -> tooltip.apply(block, stack))
                        .toList());
            }
            if (entity != null && !(block instanceof MMBaseBlock<?>)) {
                throw new IllegalStateException("Block " + blockId + " declares a block entity but does not extend MMBaseBlock");
            }
            registrate.catalog.add(block, blockId, presentation == null ? BlockPresentation.COMPONENT : presentation);
            return block;
        }

        private void ensureOpen() {
            if (registered) {
                throw new IllegalStateException("Block declaration " + name + " is already registered");
            }
        }

        @SuppressWarnings({ "unchecked", "rawtypes" })
        public <T extends AbstractContainerMenu> @Nullable DeferredHolder<MenuType<?>, MenuType<T>> menuHolder(String menuName) {
            var menu = menus.get(menuName);
            return menu == null ? null : (DeferredHolder) menu.holder;
        }

        public <T extends AbstractContainerMenu> DeferredHolder<MenuType<?>, MenuType<T>> menuHolder() {
            if (menus.isEmpty()) {
                return null;
            }
            return menuHolder(menus.keySet().stream().reduce((first, second) -> second).orElseThrow());
        }

        private static final class EntitySpec<T extends BlockEntity> {

            private final String name;
            private final Supplier<Factory<T>> factory;
            private final @Nullable Supplier<Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>>> validBlocks;
            private @Nullable DeferredHolder<BlockEntityType<?>, BlockEntityType<T>> holder;

            private EntitySpec(String name, Supplier<Factory<T>> factory,
                               @Nullable Supplier<Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>>> validBlocks) {
                this.name = name;
                this.factory = factory;
                this.validBlocks = validBlocks;
            }

            private void register(MachineRegistrar registrate, DeferredBlock<?> block) {
                Supplier<Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>>> blocks = validBlocks;
                if (blocks == null) {
                    @SuppressWarnings("unchecked")
                    DeferredBlock<? extends MMBaseBlock<T>> typed = (DeferredBlock<? extends MMBaseBlock<T>>) (DeferredBlock<?>) block;
                    blocks = () -> Stream.of(typed);
                }
                holder = registrate.registerEntity(name, factory, blocks);
            }
        }
    }

    /** Fluent declaration for one ordinary single- or multi-channel hatch. */
    public static final class HatchRegistrationBuilder {

        private final BlockBuilder<MachineHatchBlock> block;
        private HatchBuilder channels;
        private boolean legacyAliases = true;
        private boolean registered;

        private HatchRegistrationBuilder(MachineRegistrar registrate, String name) {
            channels = HatchBuilder.create(name);
            block = registrate.block(name, properties -> MachineHatchBlock.registered(properties, channels.build(), legacyAliases));
        }

        public HatchRegistrationBuilder channel(String id, HatchKind kind, HatchTier tier) {
            ensureOpen();
            channels = channels.channel(id, kind, tier);
            return this;
        }

        public HatchRegistrationBuilder channel(String id, HatchSpec spec) {
            ensureOpen();
            channels = channels.channel(id, spec);
            return this;
        }

        public HatchRegistrationBuilder channel(String id, HatchSpec spec, String storageKey) {
            ensureOpen();
            channels = channels.channel(id, spec, storageKey);
            return this;
        }

        public HatchRegistrationBuilder itemInput(String id, HatchTier tier) {
            return channel(id, HatchKind.ITEM_INPUT, tier);
        }

        public HatchRegistrationBuilder itemOutput(String id, HatchTier tier) {
            return channel(id, HatchKind.ITEM_OUTPUT, tier);
        }

        public HatchRegistrationBuilder fluidInput(String id, HatchTier tier) {
            return channel(id, HatchKind.FLUID_INPUT, tier);
        }

        public HatchRegistrationBuilder fluidOutput(String id, HatchTier tier) {
            return channel(id, HatchKind.FLUID_OUTPUT, tier);
        }

        public HatchRegistrationBuilder energyInput(String id, HatchTier tier) {
            return channel(id, HatchKind.ENERGY_INPUT, tier);
        }

        public HatchRegistrationBuilder energyOutput(String id, HatchTier tier) {
            return channel(id, HatchKind.ENERGY_OUTPUT, tier);
        }

        public HatchRegistrationBuilder chemicalInput(String id, HatchTier tier) {
            return channel(id, HatchKind.CHEMICAL_INPUT, tier);
        }

        public HatchRegistrationBuilder chemicalOutput(String id, HatchTier tier) {
            return channel(id, HatchKind.CHEMICAL_OUTPUT, tier);
        }

        public HatchRegistrationBuilder uiTemplate(@Nullable ResourceLocation uiTemplate) {
            ensureOpen();
            channels = channels.uiTemplate(uiTemplate);
            return this;
        }

        /** Marks this built-in hatch as eligible for the existing legacy resource aliases. */
        public HatchRegistrationBuilder legacyAliases() {
            ensureOpen();
            legacyAliases = true;
            return this;
        }

        public HatchRegistrationBuilder legacyAliases(boolean enabled) {
            ensureOpen();
            legacyAliases = enabled;
            return this;
        }

        public HatchRegistrationBuilder requires(Mods... dependencies) {
            ensureOpen();
            block.requires(dependencies);
            return this;
        }

        public HatchRegistrationBuilder strength(float strength) {
            ensureOpen();
            block.strength(strength);
            return this;
        }

        public HatchRegistrationBuilder strength(float strength, float explosionResistance) {
            ensureOpen();
            block.strength(strength, explosionResistance);
            return this;
        }

        public HatchRegistrationBuilder properties(Consumer<BlockBehaviour.Properties> properties) {
            ensureOpen();
            block.properties(properties);
            return this;
        }

        public HatchRegistrationBuilder creative(CreativeSection creative) {
            ensureOpen();
            block.creative(creative);
            return this;
        }

        public HatchRegistrationBuilder presentation(BlockPresentation presentation) {
            ensureOpen();
            block.presentation(presentation);
            return this;
        }

        public HatchRegistrationBuilder group(Map<String, ?> group) {
            ensureOpen();
            block.group(group);
            return this;
        }

        public HatchRegistrationBuilder simpleItem() {
            ensureOpen();
            block.simpleItem();
            return this;
        }

        public HatchRegistrationBuilder item(BiFunction<Block, Item.Properties, BlockItem> itemFactory) {
            ensureOpen();
            block.item(itemFactory);
            return this;
        }

        public HatchRegistrationBuilder itemProperties(Consumer<Item.Properties> itemProperties) {
            ensureOpen();
            block.itemProperties(itemProperties);
            return this;
        }

        public <T extends BlockEntity> HatchRegistrationBuilder entity(String name, Supplier<Factory<T>> factory) {
            ensureOpen();
            block.entity(name, factory);
            return this;
        }

        public <T extends BlockEntity> HatchRegistrationBuilder entity(
                                                                       String name,
                                                                       Supplier<Factory<T>> factory,
                                                                       Supplier<Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>>> validBlocks) {
            ensureOpen();
            block.entity(name, factory, validBlocks);
            return this;
        }

        public <T extends AbstractContainerMenu> HatchRegistrationBuilder menu(
                                                                               String name, IContainerFactory<T> factory, String screenKey) {
            ensureOpen();
            block.menu(name, factory, screenKey);
            return this;
        }

        public <T extends AbstractContainerMenu> HatchRegistrationBuilder menu(
                                                                               String name, Supplier<MenuType<T>> factory, String screenKey) {
            ensureOpen();
            block.menu(name, factory, screenKey);
            return this;
        }

        public HatchRegistrationBuilder lang(String locale, String value) {
            ensureOpen();
            block.lang(locale, value);
            return this;
        }

        public HatchRegistrationBuilder withoutDefaultEnglishName() {
            ensureOpen();
            block.withoutDefaultEnglishName();
            return this;
        }

        public HatchRegistrationBuilder translation(String locale, String key, String value) {
            ensureOpen();
            block.translation(locale, key, value);
            return this;
        }

        public HatchRegistrationBuilder tooltip(String english, String chinese) {
            ensureOpen();
            block.tooltip(english, chinese);
            return this;
        }

        public HatchRegistrationBuilder tooltip(String key, String english, String chinese) {
            ensureOpen();
            block.tooltip(key, english, chinese);
            return this;
        }

        public HatchRegistrationBuilder tooltip(String english, String chinese, ChatFormatting color) {
            ensureOpen();
            block.tooltip(english, chinese, color);
            return this;
        }

        public HatchRegistrationBuilder tooltip(
                                                String key, String english, String chinese, ChatFormatting color) {
            ensureOpen();
            block.tooltip(key, english, chinese, color);
            return this;
        }

        public HatchRegistrationBuilder tooltipKey(String key, Object... arguments) {
            ensureOpen();
            block.tooltipKey(key, arguments);
            return this;
        }

        public HatchRegistrationBuilder tooltip(Function<? super MachineHatchBlock, ? extends Component> tooltip) {
            ensureOpen();
            block.tooltip(tooltip);
            return this;
        }

        public HatchRegistrationBuilder tooltip(BiFunction<? super MachineHatchBlock, ItemStack, ? extends Component> tooltip) {
            ensureOpen();
            block.tooltip(tooltip);
            return this;
        }

        public HatchRegistrationBuilder tooltips(BiFunction<? super MachineHatchBlock, ItemStack, ? extends Iterable<Component>> tooltips) {
            ensureOpen();
            block.tooltips(tooltips);
            return this;
        }

        public @Nullable MachineDefinition<MachineHatchBlock> register() {
            ensureOpen();
            registered = true;
            return block.register();
        }

        public @Nullable DeferredBlock<MachineHatchBlock> registerBlock() {
            MachineDefinition<MachineHatchBlock> definition = register();
            return definition == null ? null : definition.block();
        }

        private void ensureOpen() {
            if (registered) {
                throw new IllegalStateException("Hatch declaration is already registered");
            }
        }
    }

    /** Fluent registration for non-block items. */
    public static final class ItemBuilder<I extends Item> {

        private final MachineRegistrar registrate;
        private final String name;
        private final Function<Item.Properties, I> factory;
        private final boolean simpleItem;
        private final LanguageSpec language = new LanguageSpec();
        private @Nullable Mods dependency;
        private CreativeSection creative;
        private Consumer<Item.Properties> properties = ignored -> {};
        private final List<BiFunction<I, ItemStack, Component>> tooltips = new ArrayList<>();
        private boolean registered;

        private ItemBuilder(MachineRegistrar registrate, String name, Function<Item.Properties, I> factory, boolean simpleItem) {
            this.registrate = registrate;
            this.name = name;
            this.factory = factory;
            this.simpleItem = simpleItem;
            language.defaultTranslation("en_us", "item." + ModularMachine.MODID + "." + name, englishName(name));
        }

        public ItemBuilder<I> requires(Mods... dependencies) {
            ensureOpen();
            if (dependency != null) {
                return this;
            }
            for (var mod : dependencies) {
                if (!mod.isLoaded()) {
                    dependency = mod;
                    break;
                }
            }
            return this;
        }

        public ItemBuilder<I> properties(Consumer<Item.Properties> properties) {
            ensureOpen();
            this.properties = this.properties.andThen(properties);
            return this;
        }

        public ItemBuilder<I> creative(CreativeSection creative) {
            ensureOpen();
            this.creative = creative;
            return this;
        }

        public ItemBuilder<I> lang(String locale, String value) {
            ensureOpen();
            language.translation(locale, "item." + ModularMachine.MODID + "." + name, value);
            return this;
        }

        public ItemBuilder<I> withoutDefaultEnglishName() {
            ensureOpen();
            language.removeDefaultTranslation("en_us", "item." + ModularMachine.MODID + "." + name);
            return this;
        }

        public ItemBuilder<I> translation(String locale, String key, String value) {
            ensureOpen();
            language.translation(locale, key, value);
            return this;
        }

        /** Adds a generated translation key and registers its text in English and Chinese. */
        public ItemBuilder<I> tooltip(String english, String chinese) {
            String suffix = tooltips.isEmpty() ? "" : "." + tooltips.size();
            return tooltip("tooltip." + ModularMachine.MODID + "." + name + suffix, english, chinese);
        }

        public ItemBuilder<I> tooltip(String english, String chinese, ChatFormatting color) {
            String suffix = tooltips.isEmpty() ? "" : "." + tooltips.size();
            return tooltip("tooltip." + ModularMachine.MODID + "." + name + suffix, english, chinese, color);
        }

        /** Adds a tooltip line with a chosen key and both supported locale values. */
        public ItemBuilder<I> tooltip(String key, String english, String chinese) {
            return tooltip(key, english, chinese, ChatFormatting.GRAY);
        }

        public ItemBuilder<I> tooltip(String key, String english, String chinese, ChatFormatting color) {
            ensureOpen();
            language.translation("en_us", key, english);
            language.translation("zh_cn", key, chinese);
            return tooltipKey(key, color);
        }

        /** Adds a tooltip line that uses an existing translation key. */
        public ItemBuilder<I> tooltipKey(String key, Object... arguments) {
            return tooltipKey(key, ChatFormatting.GRAY, arguments);
        }

        public ItemBuilder<I> tooltipKey(String key, ChatFormatting color, Object... arguments) {
            ensureOpen();
            Component line = Component.translatable(key, arguments).withStyle(color);
            tooltips.add((item, stack) -> line);
            return this;
        }

        /** Adds a tooltip line whose arguments can use the item and carried stack. */
        public ItemBuilder<I> tooltip(BiFunction<? super I, ItemStack, ? extends Component> tooltip) {
            ensureOpen();
            tooltips.add((item, stack) -> tooltip.apply(item, stack));
            return this;
        }

        public DeferredItem<I> register() {
            ensureOpen();
            registered = true;
            if (dependency != null) {
                return null;
            }
            language.commit(registrate.languages);
            var holder = registrate.items.register(name, () -> {
                var itemProperties = new Item.Properties();
                properties.accept(itemProperties);
                return createItem(itemProperties);
            });
            if (creative != null) {
                registrate.catalog.declare(creative, holder);
            }
            return holder;
        }

        private I createItem(Item.Properties itemProperties) {
            if (simpleItem && !tooltips.isEmpty()) {
                @SuppressWarnings("unchecked")
                I registeredItem = (I) new MachineTooltipItem(itemProperties) {};
                installTooltips(registeredItem, (MachineTooltipItem) registeredItem);
                return registeredItem;
            }
            I item = factory.apply(itemProperties);
            if (tooltips.isEmpty()) {
                return item;
            }

            if (item instanceof MachineTooltipItem tooltipItem) {
                installTooltips(item, tooltipItem);
                return item;
            }
            throw new IllegalStateException("Item " + name + " declares builder tooltips but does not extend MachineTooltipItem");
        }

        private void installTooltips(I item, MachineTooltipItem tooltipItem) {
            tooltipItem.installRegisteredTooltips(tooltips.stream()
                    .<Function<ItemStack, Component>>map(tooltip -> stack -> tooltip.apply(item, stack))
                    .toList());
        }

        private void ensureOpen() {
            if (registered) {
                throw new IllegalStateException("Item declaration " + name + " is already registered");
            }
        }
    }

    private static String englishName(String id) {
        var name = new StringBuilder();
        boolean capitalize = true;
        for (char character : id.toCharArray()) {
            if (character == '_') {
                name.append(' ');
                capitalize = true;
            } else {
                name.append(capitalize ? Character.toUpperCase(character) : character);
                capitalize = false;
            }
        }
        return name.toString();
    }

    private static final class MenuSpec<T extends AbstractContainerMenu> {

        private final String name;
        private final Supplier<MenuType<T>> factory;
        private final String screenKey;
        private @Nullable DeferredHolder<MenuType<?>, MenuType<T>> holder;

        private MenuSpec(String name, Supplier<MenuType<T>> factory, String screenKey) {
            this.name = name;
            this.factory = factory;
            this.screenKey = screenKey;
        }

        private void register(MachineRegistrar registrate) {
            holder = registrate.menus.register(name, factory);
            registrate.menuTypes.put(name, holder);
            registrate.menuScreens.put(name, screenKey);
        }
    }
}
