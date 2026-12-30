package com.lw.modularmachine.registry;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.block.mmcece.MachineHatchBlock;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.item.MachineTooltipItem;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchChannelBuilder;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchSpec;
import com.lw.modularmachine.registry.MMDefinition.BlockEntry;
import com.lw.modularmachine.registry.MMDefinition.EntityBlockEntry;
import com.lw.modularmachine.registry.MMDefinition.Entry;
import com.lw.modularmachine.registry.MMDefinition.ItemEntry;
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
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import com.mojang.serialization.Codec;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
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
    private final BlockDropResources dropResources = new BlockDropResources();
    private final MachineBlockCatalog catalog = new MachineBlockCatalog();
    private final MachineLanguageCatalog languages = new MachineLanguageCatalog();
    private final List<MachineMenu<?>> registeredMenus = new ArrayList<>();
    private final Map<String, String> entityRenderers = new LinkedHashMap<>();
    private final Map<ResourceKey<?>, RegistryBuilder<?>> additionalRegistries = new LinkedHashMap<>();
    private boolean registriesRegistered;

    public static final MachineRegistrar REGISTRATE = new MachineRegistrar();

    public record Factory<T extends BlockEntity>(Class<T> type, BlockEntityType.BlockEntitySupplier<T> constructor) {}

    MachineRegistrar() {}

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

    /** No platform entry exists until a member passes all its declaration gates. */
    public final class EntityFamily<T extends BlockEntity> {

        private final String name;
        private final Supplier<Factory<T>> factory;
        private final List<MachineMenu<?>> sharedMenus;
        private final List<DeferredBlock<? extends MMBaseBlock<T>>> members = new ArrayList<>();
        private final Supplier<Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>>> external;
        private @Nullable Entry<BlockEntityType<?>, BlockEntityType<T>> definition;
        private boolean frozen;

        private EntityFamily(String name, Supplier<Factory<T>> factory,
                             Supplier<Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>>> external, MachineMenu<?>... menus) {
            this.name = name;
            this.factory = factory;
            this.external = external;
            sharedMenus = List.of(menus);
        }

        @Nullable
        Entry<BlockEntityType<?>, BlockEntityType<T>> activeDefinition() {
            return definition;
        }

        public Entry<BlockEntityType<?>, BlockEntityType<T>> definition() {
            if (definition == null) {
                throw new IllegalStateException("No active members for block entity " + name);
            }
            return definition;
        }

        private <B extends MMBaseBlock<T>, I extends BlockItem> EntityBlockEntry<B, T, I> join(DeferredBlock<B> block,
                                                                                               @Nullable ItemEntry<I> item, List<MachineMenu<?>> menus) {
            if (frozen) {
                throw new IllegalStateException("Late member " + block.getId() + " for " + name);
            }
            members.add(block);
            if (definition == null) {
                definition = new Entry<>(blockEntities.register(name, id -> {
                    frozen = true;
                    var spec = factory.get();
                    return createEntity(id, spec.type(), spec.constructor(), Stream.concat(members.stream(), external.get()));
                }));
            }
            return new EntityBlockEntry<>(block, item, menus, definition);
        }
    }

    public <T extends BlockEntity> EntityFamily<T> family(String name, Supplier<Factory<T>> factory, MachineMenu<?>... menus) {
        return new EntityFamily<>(name, factory, Stream::empty, menus);
    }

    <T extends BlockEntity> EntityFamily<T> familyWithExternalMembers(String name, Supplier<Factory<T>> factory,
                                                                      Supplier<Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>>> external, MachineMenu<?>... menus) {
        return new EntityFamily<>(name, factory, external, menus);
    }

    static <T extends BlockEntity> BlockEntityType<T> createEntity(
                                                                   ResourceLocation id,
                                                                   Class<T> entityClass,
                                                                   BlockEntityType.BlockEntitySupplier<T> factory,
                                                                   Stream<? extends DeferredBlock<? extends MMBaseBlock<T>>> definitions) {
        var holders = definitions.toList();
        if (holders.isEmpty()) {
            throw new IllegalStateException("Empty block entity family " + id);
        }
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

    void verifyBindings() {
        for (var holder : blocks.getEntries()) {
            verifyBinding(holder.getId(), holder.get());
        }
    }

    static void verifyBinding(ResourceLocation id, Block block) {
        if (block instanceof MMBaseBlock<?> base && !base.hasEntityBinding()) {
            throw new IllegalStateException("Missing block entity registration for " + id);
        }
    }

    public List<MachineMenu<?>> registeredMenus() {
        return List.copyOf(registeredMenus);
    }

    public Map<String, String> entityRenderers() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(entityRenderers));
    }

    public <B extends Block> BlockBuilder<B> block(String name, Function<BlockBehaviour.Properties, B> factory) {
        return block(ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, name), factory);
    }

    public <B extends Block> BlockBuilder<B> block(ResourceLocation id, Function<BlockBehaviour.Properties, B> factory) {
        return new BlockBuilder<>(this, id, factory);
    }

    public <T extends BlockEntity, B extends MMBaseBlock<T>> EntityBlockBuilder<B, T> entityBlock(String name, Function<BlockBehaviour.Properties, B> factory) {
        return new EntityBlockBuilder<>(this, ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, name), factory);
    }

    /** Returns the registrar-owned declaration chain for any additional NeoForge registry. */
    // A canonical ResourceKey identifies exactly one registry element type.
    @SuppressWarnings("unchecked")
    public <T> RegistryBuilder<T> registry(ResourceKey<? extends Registry<T>> registryKey) {
        Objects.requireNonNull(registryKey, "registryKey");
        if (registriesRegistered) {
            throw new IllegalStateException("Registry declarations are already attached to the mod event bus");
        }
        var existing = additionalRegistries.get(registryKey);
        if (existing != null) {
            return (RegistryBuilder<T>) existing;
        }
        var declaration = new RegistryBuilder<>(this, registryKey);
        additionalRegistries.put(registryKey, declaration);
        return declaration;
    }

    private void ensureRegistryDeclarationsOpen(ResourceLocation registryKey) {
        if (registriesRegistered) {
            throw new IllegalStateException("Registry " + registryKey + " is already attached to the mod event bus");
        }
    }

    /** Starts a chain that owns a single standalone item registration. */
    public <I extends Item> ItemBuilder<I> item(String name, Function<Item.Properties, I> factory) {
        return new ItemBuilder<>(this, name, factory, factory);
    }

    /** Starts a chain for a standard item with vanilla properties. */
    public ItemBuilder<Item> simpleItem(String name) {
        return new ItemBuilder<>(this, name, Item::new, properties -> new MachineTooltipItem(properties) {});
    }

    /** Starts the shared ordinary-hatch declaration chain. */
    public HatchRegistrationBuilder hatch(String name, EntityFamily<MachineHatchBlockEntity> family) {
        return new HatchRegistrationBuilder(this, name, family);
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

    public void register(IEventBus bus) {
        if (registriesRegistered) {
            throw new IllegalStateException("Machine registrar was already attached to a mod event bus");
        }
        registriesRegistered = true;
        bus.addListener(dropResources::register);
        blocks.register(bus);
        items.register(bus);
        blockEntities.register(bus);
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

        public <I extends T> EntryBuilder<T, I> entry(String name, Supplier<? extends I> factory) {
            registrate.ensureRegistryDeclarationsOpen(registryKey);
            return new EntryBuilder<>(this, name, factory);
        }

        private void attach(IEventBus bus) {
            deferredRegister.register(bus);
        }
    }

    public static final class EntryBuilder<R, I extends R> {

        private final RegistryBuilder<R> registry;
        private final String name;
        private final Supplier<? extends I> factory;
        private boolean registered;

        private EntryBuilder(RegistryBuilder<R> registry, String name, Supplier<? extends I> factory) {
            this.registry = registry;
            this.name = name;
            this.factory = factory;
        }

        public Entry<R, I> register() {
            if (registered) {
                throw new IllegalStateException("Already registered " + registry.registryKey + " entry " + name);
            }
            registry.registrate.ensureRegistryDeclarationsOpen(registry.registryKey);
            registered = true;
            return new Entry<>(registry.deferredRegister.register(name, factory));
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

        public Entry<DataComponentType<?>, DataComponentType<T>> register() {
            ensureOpen();
            registered = true;
            if (persistentCodec == null || networkCodec == null) {
                throw new IllegalStateException("Data component " + name + " requires persistent and network codecs");
            }
            Codec<T> codec = persistentCodec;
            StreamCodec<? super RegistryFriendlyByteBuf, T> streamCodec = networkCodec;
            return new Entry<>(registrate.dataComponents.register(
                    name,
                    () -> DataComponentType.<T>builder()
                            .persistent(codec)
                            .networkSynchronized(streamCodec)
                            .build()));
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

        public Entry<CreativeModeTab, CreativeModeTab> register() {
            ensureOpen();
            registered = true;
            if (title == null || icon == null || displayItems == null) {
                throw new IllegalStateException("Creative tab " + name + " requires a title, icon, and item generator");
            }
            Component registeredTitle = title;
            Supplier<ItemStack> registeredIcon = icon;
            CreativeModeTab.DisplayItemsGenerator registeredDisplayItems = displayItems;
            return new Entry<>(registrate.tabs.register(
                    name,
                    () -> CreativeModeTab.builder()
                            .title(registeredTitle)
                            .icon(registeredIcon)
                            .displayItems(registeredDisplayItems)
                            .build()));
        }

        private void ensureOpen() {
            if (registered) {
                throw new IllegalStateException("Creative tab declaration " + name + " is already registered");
            }
        }
    }

    @FunctionalInterface
    private interface BlockResult<B extends Block, I extends BlockItem, D extends BlockEntry<B, I>> {

        D create(DeferredBlock<B> block, @Nullable ItemEntry<I> item, List<MachineMenu<?>> menus);
    }

    public abstract static sealed class BlockDeclaration<B extends Block, S extends BlockDeclaration<B, S>> {

        abstract S self();

        final MachineRegistrar registrate;
        final ResourceLocation id;
        final String name;
        private final Function<BlockBehaviour.Properties, B> factory;
        private final LanguageSpec language = new LanguageSpec();
        private @Nullable Mods dependency;
        private Consumer<BlockBehaviour.Properties> properties = ignored -> {};
        private CreativeSection creative;
        private BlockPresentation presentation;
        private Consumer<Item.Properties> blockItemProperties = ignored -> {};
        private boolean registerItem;
        private BiFunction<? super B, Item.Properties, ? extends BlockItem> selectedItem;

        final void selectItem(BiFunction<? super B, Item.Properties, ? extends BlockItem> factory) {
            ensureOpen();
            selectedItem = Objects.requireNonNull(factory);
            registerItem = true;
        }

        boolean hatchTools;
        private BlockDropResources.Drop drop;
        private final Map<String, MachineMenu<?>> menus = new LinkedHashMap<>();
        private final List<BiFunction<B, ItemStack, List<Component>>> tooltips = new ArrayList<>();
        private @Nullable String rendererKey;
        private boolean registered;

        private BlockDeclaration(MachineRegistrar registrate, ResourceLocation id, Function<BlockBehaviour.Properties, B> factory) {
            this.registrate = registrate;
            this.id = id;
            name = id.getPath();
            this.factory = factory;
            language.defaultTranslation("en_us", "block." + id.getNamespace() + "." + name, englishName(name));
        }

        /** Sets a localized block name under the key derived from this block ID. */
        public S lang(String locale, String value) {
            ensureOpen();
            language.translation(locale, "block." + id.getNamespace() + "." + name, value);
            return self();
        }

        public S withoutDefaultEnglishName() {
            ensureOpen();
            language.removeDefaultTranslation("en_us", "block." + id.getNamespace() + "." + name);
            return self();
        }

        /** Adds a translation entry associated with this block registration. */
        public S translation(String locale, String key, String value) {
            ensureOpen();
            language.translation(locale, key, value);
            return self();
        }

        /** Adds a translatable tooltip line and registers its English and Chinese text. */
        public S tooltip(String english, String chinese) {
            String suffix = tooltips.isEmpty() ? "" : "." + tooltips.size();
            return tooltip("tooltip." + id.getNamespace() + "." + name + suffix, english, chinese);
        }

        public S tooltip(String english, String chinese, ChatFormatting color) {
            String suffix = tooltips.isEmpty() ? "" : "." + tooltips.size();
            return tooltip("tooltip." + id.getNamespace() + "." + name + suffix, english, chinese, color);
        }

        /** Adds a tooltip line with an explicit translation key and both supported locales. */
        public S tooltip(String key, String english, String chinese) {
            return tooltip(key, english, chinese, ChatFormatting.GRAY);
        }

        public S tooltip(String key, String english, String chinese, ChatFormatting color) {
            ensureOpen();
            language.translation("en_us", key, english);
            language.translation("zh_cn", key, chinese);
            return tooltipKey(key, color);
        }

        /** Adds an existing translation key, including any runtime arguments. */
        public S tooltipKey(String key, Object... arguments) {
            return tooltipKey(key, ChatFormatting.GRAY, arguments);
        }

        public S tooltipKey(String key, ChatFormatting color, Object... arguments) {
            ensureOpen();
            Component line = Component.translatable(key, arguments).withStyle(color);
            tooltips.add((block, stack) -> List.of(line));
            return self();
        }

        /** Adds a tooltip whose content depends on the registered block instance. */
        public S tooltip(Function<? super B, ? extends Component> tooltip) {
            ensureOpen();
            tooltips.add((block, stack) -> List.of(tooltip.apply(block)));
            return self();
        }

        /** Adds a tooltip whose content depends on the block and its carried item data. */
        public S tooltip(BiFunction<? super B, ItemStack, ? extends Component> tooltip) {
            ensureOpen();
            tooltips.add((block, stack) -> List.of(tooltip.apply(block, stack)));
            return self();
        }

        /** Adds one or more dynamic lines for this registered block. */
        public S tooltips(BiFunction<? super B, ItemStack, ? extends Iterable<Component>> tooltips) {
            ensureOpen();
            this.tooltips.add((block, stack) -> {
                var lines = new ArrayList<Component>();
                tooltips.apply(block, stack).forEach(lines::add);
                return List.copyOf(lines);
            });
            return self();
        }

        public S requires(Mods... dependencies) {
            ensureOpen();
            if (dependency != null) {
                return self();
            }
            for (var mod : dependencies) {
                if (!mod.isLoaded()) {
                    dependency = mod;
                    return self();
                }
            }
            return self();
        }

        public S strength(float strength) {
            ensureOpen();
            return properties(blockProperties -> blockProperties.strength(strength, 10F));
        }

        public S strength(float strength, float explosionResistance) {
            ensureOpen();
            return properties(blockProperties -> blockProperties.strength(strength, explosionResistance));
        }

        public S properties(Consumer<BlockBehaviour.Properties> properties) {
            ensureOpen();
            this.properties = this.properties.andThen(properties);
            return self();
        }

        public S creative(CreativeSection creative) {
            ensureOpen();
            this.creative = creative;
            if (presentation == null) {
                presentation = creative.presentation;
            }
            return self();
        }

        public S presentation(BlockPresentation presentation) {
            ensureOpen();
            this.presentation = presentation;
            return self();
        }

        public S dropsSelf() {
            ensureOpen();
            drop = BlockDropResources.SELF;
            return self();
        }

        public S drops(Supplier<? extends Item> item) {
            ensureOpen();
            drop = BlockDropResources.item(item);
            return self();
        }

        public S noDrops() {
            ensureOpen();
            drop = BlockDropResources.NONE;
            return self();
        }

        public S lootTable(ResourceLocation table) {
            ensureOpen();
            drop = BlockDropResources.table(table);
            return self();
        }

        public S simpleItem() {
            ensureOpen();
            registerItem = true;
            return self();
        }

        public S itemProperties(Consumer<Item.Properties> itemProperties) {
            ensureOpen();
            registerItem = true;
            blockItemProperties = blockItemProperties.andThen(itemProperties);
            return self();
        }

        public S menu(MachineMenu<?> menu) {
            ensureOpen();
            addMenu(menu);
            return self();
        }

        final void addMenu(MachineMenu<?> menu) {
            if (menus.putIfAbsent(menu.name(), menu) != null) {
                throw new IllegalStateException("Duplicate menu " + menu.name() + " in block declaration " + id);
            }
        }

        public S renderer(String rendererKey) {
            ensureOpen();
            this.rendererKey = rendererKey;
            return self();
        }

        final <I extends BlockItem, D extends BlockEntry<B, I>> @Nullable D submit(
                                                                                   BiFunction<? super B, Item.Properties, I> itemFactory, BlockResult<B, I, D> result,
                                                                                   @Nullable Consumer<? super D> group) {
            ensureSubmission(itemFactory);
            registered = true;
            if (!ModularMachine.MODID.equals(id.getNamespace())) {
                throw new IllegalStateException("Block " + id + " belongs to another namespace and must be submitted by its registry adapter");
            }
            if (dependency != null) {
                return null;
            }
            if (drop == BlockDropResources.SELF && !registerItem) {
                throw new IllegalStateException("Self-drop requires a block item for " + id);
            }
            language.commit(registrate.languages);
            var holder = registrate.blocks.register(name, id -> {
                return createBlock(registrate.properties().strength(3F, 10F), id);
            });
            if (drop != null) {
                registrate.dropResources.declare(id, drop, hatchTools);
            }
            ItemEntry<I> item = null;
            if (registerItem) {
                item = new ItemEntry<>(registrate.items.register(name, () -> {
                    var itemProperties = new Item.Properties();
                    blockItemProperties.accept(itemProperties);
                    return itemFactory.apply(holder.get(), itemProperties);
                }));
            }
            D definition = result.create(holder, item, List.copyOf(menus.values()));
            if (creative != null) {
                registrate.catalog.declare(creative, definition);
            }
            if (group != null) {
                group.accept(definition);
            }
            for (var menu : menus.values()) {
                if (!registrate.registeredMenus.contains(menu)) {
                    menu.register(registrate.menus);
                    registrate.registeredMenus.add(menu);
                }
            }
            if (rendererKey != null) {
                registrate.entityRenderers.put(name, rendererKey);
            }
            return definition;
        }

        /** Submits a declaration to another mod's block register for that mod's namespace. */
        final DeferredBlock<B> submitExternal(DeferredRegister.Blocks target) {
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
        final B createExternal(Supplier<BlockBehaviour.Properties> baseProperties) {
            ensureOpen();
            registered = true;
            if (dependency != null) {
                throw new IllegalStateException("External block " + id + " cannot be created because " + dependency + " is unavailable");
            }
            requireExternalAdapterOwnership();
            return createBlock(Objects.requireNonNull(baseProperties.get(), "baseProperties"), id);
        }

        private void requireExternalAdapterOwnership() {
            if (drop != null || creative != null || registerItem || !menus.isEmpty() || rendererKey != null) {
                throw new IllegalStateException("External block " + id + " has related registrations owned by its registry adapter");
            }
        }

        final B createBlock(BlockBehaviour.Properties blockProperties, ResourceLocation blockId) {
            properties.accept(blockProperties);
            if (drop == BlockDropResources.NONE) {
                blockProperties.noLootTable();
            }
            B block = factory.apply(blockProperties);
            if (!tooltips.isEmpty()) {
                if (!(block instanceof MMBaseBlock<?> baseBlock)) {
                    throw new IllegalStateException("Block " + blockId + " declares builder tooltips but does not extend MMBaseBlock");
                }
                baseBlock.installRegisteredTooltips(tooltips.stream()
                        .<Function<ItemStack, List<Component>>>map(tooltip -> stack -> tooltip.apply(block, stack))
                        .toList());
            }
            registrate.catalog.add(block, blockId, presentation == null ? BlockPresentation.COMPONENT : presentation);
            return block;
        }

        final void ensureOpen() {
            ensureSubmission(null);
        }

        final void ensureSubmission(@Nullable BiFunction<? super B, Item.Properties, ? extends BlockItem> factory) {
            if (selectedItem != null && selectedItem != factory) {
                throw new IllegalStateException("Use the selected item builder for " + id);
            }
            if (registered) {
                throw new IllegalStateException("Block declaration " + id + " is already registered");
            }
        }
    }

    public static final class BlockBuilder<B extends Block> extends BlockDeclaration<B, BlockBuilder<B>> {

        private Consumer<BlockEntry<B, ?>> group;

        private BlockBuilder(MachineRegistrar registrar, ResourceLocation id, Function<BlockBehaviour.Properties, B> factory) {
            super(registrar, id, factory);
        }

        @Override
        BlockBuilder<B> self() {
            return this;
        }

        public BlockBuilder<B> group(Map<String, ? super BlockEntry<B, ?>> entries) {
            ensureOpen();
            group = entry -> entries.put(name, entry);
            return this;
        }

        public @Nullable BlockEntry<B, BlockItem> register() {
            return submit(BlockItem::new, BlockEntry<B, BlockItem>::new, group);
        }

        public <I extends BlockItem> ItemBlockBuilder<B, I> item(BiFunction<? super B, Item.Properties, I> factory) {
            selectItem(factory);
            return new ItemBlockBuilder<>(this, factory);
        }

        public DeferredBlock<B> registerInto(DeferredRegister.Blocks target) {
            checkExternal();
            return submitExternal(target);
        }

        public B createForExternalRegistry(Supplier<BlockBehaviour.Properties> properties) {
            checkExternal();
            return createExternal(properties);
        }

        private void checkExternal() {
            ensureOpen();
            if (group != null) {
                throw new IllegalStateException("External block " + id + " cannot join a built-in group");
            }
        }
    }

    public static final class ItemBlockBuilder<B extends Block, I extends BlockItem> {

        private final BlockBuilder<B> block;
        private final BiFunction<? super B, Item.Properties, I> factory;

        private ItemBlockBuilder(BlockBuilder<B> block, BiFunction<? super B, Item.Properties, I> factory) {
            this.block = block;
            this.factory = Objects.requireNonNull(factory);
        }

        public @Nullable BlockEntry<B, I> register() {
            return block.submit(factory, BlockEntry<B, I>::new, block.group);
        }
    }

    public static final class EntityBlockBuilder<B extends MMBaseBlock<T>, T extends BlockEntity> extends BlockDeclaration<B, EntityBlockBuilder<B, T>> {

        private Consumer<EntityBlockEntry<B, T, ?>> group;

        private EntityBlockBuilder(MachineRegistrar registrar, ResourceLocation id, Function<BlockBehaviour.Properties, B> factory) {
            super(registrar, id, factory);
        }

        @Override
        EntityBlockBuilder<B, T> self() {
            return this;
        }

        public EntityBlockBuilder<B, T> group(Map<String, ? super EntityBlockEntry<B, T, ?>> entries) {
            ensureOpen();
            group = entry -> entries.put(name, entry);
            return this;
        }

        public <I extends BlockItem> EntityItemBuilder<B, T, I> item(BiFunction<? super B, Item.Properties, I> factory) {
            selectItem(factory);
            return new EntityItemBuilder<>(this, factory);
        }

        public EntityRegistration<B, T, BlockItem> entity(EntityFamily<T> family) {
            return new EntityRegistration<>(this, BlockItem::new, family);
        }

        public EntityRegistration<B, T, BlockItem> entity(String name, Supplier<Factory<T>> factory) {
            return entity(registrate.family(name, factory));
        }
    }

    public static final class EntityItemBuilder<B extends MMBaseBlock<T>, T extends BlockEntity, I extends BlockItem> {

        private final EntityBlockBuilder<B, T> block;
        private final BiFunction<? super B, Item.Properties, I> factory;

        private EntityItemBuilder(EntityBlockBuilder<B, T> block, BiFunction<? super B, Item.Properties, I> factory) {
            this.block = block;
            this.factory = Objects.requireNonNull(factory);
        }

        public EntityRegistration<B, T, I> entity(EntityFamily<T> family) {
            return new EntityRegistration<>(block, factory, family);
        }

        public EntityRegistration<B, T, I> entity(String name, Supplier<Factory<T>> factory) {
            return entity(block.registrate.family(name, factory));
        }
    }

    public static final class EntityRegistration<B extends MMBaseBlock<T>, T extends BlockEntity, I extends BlockItem> {

        private final EntityBlockBuilder<B, T> block;
        private final BiFunction<? super B, Item.Properties, I> factory;
        private final EntityFamily<T> family;

        private EntityRegistration(EntityBlockBuilder<B, T> block, BiFunction<? super B, Item.Properties, I> factory, EntityFamily<T> family) {
            block.ensureSubmission(factory);
            this.block = block;
            this.factory = factory;
            this.family = family;
        }

        public @Nullable EntityBlockEntry<B, T, I> register() {
            block.ensureSubmission(factory);
            family.sharedMenus.forEach(block::addMenu);
            return block.<I, EntityBlockEntry<B, T, I>>submit(factory, family::join, block.group);
        }
    }

    /** Fluent declaration for one ordinary single- or multi-channel hatch. */
    public static final class HatchRegistrationBuilder implements HatchChannelBuilder<HatchRegistrationBuilder> {

        private final EntityBlockBuilder<MachineHatchBlock, MachineHatchBlockEntity> block;
        private final EntityFamily<MachineHatchBlockEntity> family;
        private HatchBuilder channels;
        private boolean aliasesEnabled = true;

        private HatchRegistrationBuilder(MachineRegistrar registrate, String name, EntityFamily<MachineHatchBlockEntity> family) {
            channels = HatchBuilder.create(name);
            this.family = family;
            block = registrate.entityBlock(name, properties -> MachineHatchBlock.registered(properties, channels.build(), aliasesEnabled));
            block.hatchTools = true;
            block.dropsSelf();
        }

        @Override
        public String nextChannelId(HatchKind kind, int slots) {
            return channels.nextChannelId(kind, slots);
        }

        public HatchRegistrationBuilder channel(String id, HatchKind kind, HatchTier tier) {
            ensureOpen();
            channels = channels.channel(id, kind, tier);
            return this;
        }

        @Override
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

        @Override
        public HatchRegistrationBuilder gaugeSlots(String id, HatchSpec spec, int slots) {
            ensureOpen();
            channels = channels.gaugeSlots(id, spec, slots);
            return this;
        }

        public HatchRegistrationBuilder uiTemplate(@Nullable ResourceLocation uiTemplate) {
            ensureOpen();
            channels = channels.uiTemplate(uiTemplate);
            return this;
        }

        /** Enables structure aliases for this hatch (the default). */
        public HatchRegistrationBuilder aliases() {
            ensureOpen();
            aliasesEnabled = true;
            return this;
        }

        public HatchRegistrationBuilder aliases(boolean enabled) {
            ensureOpen();
            aliasesEnabled = enabled;
            return this;
        }

        public HatchRegistrationBuilder requires(Mods... dependencies) {
            ensureOpen();
            block.requires(dependencies);
            return this;
        }

        public HatchRegistrationBuilder dropsSelf() {
            ensureOpen();
            block.dropsSelf();
            return this;
        }

        public HatchRegistrationBuilder drops(Supplier<? extends Item> item) {
            ensureOpen();
            block.drops(item);
            return this;
        }

        public HatchRegistrationBuilder noDrops() {
            ensureOpen();
            block.noDrops();
            return this;
        }

        public HatchRegistrationBuilder lootTable(ResourceLocation table) {
            ensureOpen();
            block.lootTable(table);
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

        public HatchRegistrationBuilder group(Map<String, ? super EntityBlockEntry<MachineHatchBlock, MachineHatchBlockEntity, ?>> group) {
            ensureOpen();
            block.group(group);
            return this;
        }

        public HatchRegistrationBuilder simpleItem() {
            ensureOpen();
            block.simpleItem();
            return this;
        }

        /** Selects the concrete item type and closes hatch configuration. */
        public <I extends BlockItem> EntityRegistration<MachineHatchBlock, MachineHatchBlockEntity, I> item(
                                                                                                            BiFunction<? super MachineHatchBlock, Item.Properties, I> factory) {
            return block.item(factory).entity(family);
        }

        public HatchRegistrationBuilder itemProperties(Consumer<Item.Properties> itemProperties) {
            ensureOpen();
            block.itemProperties(itemProperties);
            return this;
        }

        public HatchRegistrationBuilder menu(MachineMenu<?> menu) {
            ensureOpen();
            block.menu(menu);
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

        public @Nullable EntityBlockEntry<MachineHatchBlock, MachineHatchBlockEntity, BlockItem> register() {
            return block.entity(family).register();
        }

        private void ensureOpen() {
            block.ensureOpen();
        }
    }

    /** Fluent registration for non-block items. */
    public static final class ItemBuilder<I extends Item> {

        private final MachineRegistrar registrate;
        private final String name;
        private final Function<Item.Properties, I> factory;
        private final Function<Item.Properties, I> tooltipFactory;
        private final LanguageSpec language = new LanguageSpec();
        private @Nullable Mods dependency;
        private CreativeSection creative;
        private Consumer<Item.Properties> properties = ignored -> {};
        private final List<BiFunction<I, ItemStack, Component>> tooltips = new ArrayList<>();
        private boolean registered;

        private ItemBuilder(MachineRegistrar registrate, String name, Function<Item.Properties, I> factory, Function<Item.Properties, I> tooltipFactory) {
            this.registrate = registrate;
            this.name = name;
            this.factory = factory;
            this.tooltipFactory = tooltipFactory;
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

        public @Nullable ItemEntry<I> register() {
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
            var definition = new ItemEntry<>(holder);
            if (creative != null) {
                registrate.catalog.declare(creative, definition);
            }
            return definition;
        }

        private I createItem(Item.Properties itemProperties) {
            I item = tooltips.isEmpty() ? factory.apply(itemProperties) : tooltipFactory.apply(itemProperties);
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
}
