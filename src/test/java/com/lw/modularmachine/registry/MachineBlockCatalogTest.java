package com.lw.modularmachine.registry;

import com.lw.modularmachine.IsolatedModClasses;
import com.lw.modularmachine.block.mmcece.MachineCasingBlock;
import com.lw.modularmachine.block.mmcece.MachineHatchBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.item.controller.MachineControllerItem;
import com.lw.modularmachine.registry.MachineBlockCatalog.BlockPresentation;
import com.lw.modularmachine.registry.MachineBlockCatalog.CreativeSection;
import com.lw.modularmachine.util.Mods;
import com.lw.modularmachine.util.json.JsonIO;

import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class MachineBlockCatalogTest {

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void tintAndVisibilityAreIndependent() {
        var catalog = new MachineBlockCatalog();
        var tint = ResourceLocation.parse("test:tint");
        var model = ResourceLocation.parse("test:model");
        catalog.add(Blocks.STONE, tint, new BlockPresentation(true, false, false));
        catalog.add(Blocks.GLASS, model, new BlockPresentation(false, true, false));

        assertTrue(catalog.hasMachineTint(Blocks.STONE));
        assertFalse(catalog.hasMachineTint(Blocks.GLASS));
        assertFalse(catalog.hasMachineTint(Blocks.DIRT));
        assertEquals(Set.of(model), catalog.visibilityModels());
        assertTrue(catalog.casingModels().isEmpty());
    }

    @Test
    void casingViewTracksRegistrationAndModelSnapshotsIncludeLateControllers() {
        var catalog = new MachineBlockCatalog();
        var casings = catalog.casingModels();
        var casing = ResourceLocation.parse("test:casing");
        var controller = ResourceLocation.parse("test:dedicated");
        catalog.add(Blocks.IRON_BLOCK, casing, BlockPresentation.CASING);
        var initial = catalog.visibilityModels();
        catalog.add(Blocks.GOLD_BLOCK, controller, BlockPresentation.COMPONENT);

        assertTrue(catalog.hasMachineTint(Blocks.IRON_BLOCK));
        assertTrue(catalog.hasMachineTint(Blocks.GOLD_BLOCK));
        assertEquals(Map.of(Blocks.IRON_BLOCK, casing), casings);
        assertEquals(Set.of(casing), initial);
        assertEquals(Set.of(casing, controller), catalog.visibilityModels());
        assertThrows(UnsupportedOperationException.class, casings::clear);
        assertThrows(UnsupportedOperationException.class, initial::clear);
    }

    @Test
    void sectionViewsTrackLateDeclarationsWithoutResolvingHolders() {
        var catalog = new MachineBlockCatalog();
        var casings = catalog.blocks(CreativeSection.CASINGS);
        var first = block("first");
        var second = block("second");
        catalog.declare(CreativeSection.CASINGS, first);
        catalog.declare(CreativeSection.RESOURCE_HATCHES, block("port"));
        catalog.declare(CreativeSection.CASINGS, second);

        assertEquals(List.of(first, second), casings);
        assertFalse(first.isBound());
        assertThrows(UnsupportedOperationException.class, casings::clear);
        assertTrue(catalog.visibilityModels().isEmpty());
    }

    @Test
    void creativeFamiliesUseTheExpectedTintVisibilityAndCasingModels() {
        var casingFamilies = Set.of(
                CreativeSection.LASER_HATCH,
                CreativeSection.CASINGS,
                CreativeSection.EMBER_HATCHES,
                CreativeSection.TICKING_HATCHES);
        for (var section : CreativeSection.values()) {
            var holder = new MMDefinition.BlockEntry<>(DeferredBlock.createBlock(ResourceLocation.withDefaultNamespace(casingFamilies.contains(section) ? "iron_block" : "stone")), null, List.of());
            var family = new MachineBlockCatalog();
            family.declare(section, holder);
            family.add(holder.get(), holder.id(), section.presentation);
            var block = family.blocks(section).getFirst().get();

            assertTrue(family.hasMachineTint(block), section.name());
            assertEquals(Set.of(holder.id()), family.visibilityModels());
            assertEquals(casingFamilies.contains(section) ? Map.of(block, holder.id()) : Map.of(), family.casingModels());
        }
    }

    @Test
    void publishedLanguagesContainEveryRegisteredKeyAndExplicitTranslation() throws Throwable {
        var mods = mock(ModList.class);
        for (var mod : Mods.values()) {
            when(mods.isLoaded(mod.modid)).thenReturn(true);
        }
        try (var isolated = new IsolatedModClasses(); var modList = mockStatic(ModList.class)) {
            modList.when(ModList::get).thenReturn(mods);
            var check = isolated.loadClass(PublishedLanguages.class.getName()).asSubclass(Executable.class);
            check.getConstructor().newInstance().execute();
        }
    }

    public static final class PublishedLanguages implements Executable {

        @Override
        public void execute() throws IOException {
            MachineRegistries.prepareRegistration();
            var catalog = MachineRegistrar.REGISTRATE.languages();
            var keys = new LinkedHashMap<String, Set<String>>();
            for (var locale : catalog.locales()) {
                var path = "assets/mmcece/lang/" + locale + ".json";
                var resources = Collections.list(getClass().getClassLoader().getResources(path));
                assertEquals(1, resources.size(), path);
                try (var input = resources.getFirst().openStream()) {
                    var published = JsonIO.parseUtf8(input.readAllBytes()).getAsJsonObject();
                    keys.put(locale, published.keySet());
                    for (String key : catalog.defaults(locale).keySet()) {
                        // This hatch is registered only for development testing.
                        if (!FMLEnvironment.production && key.equals("block.mmcece.quad_input_hatch")) {
                            continue;
                        }
                        assertTrue(published.has(key), () -> path + " missing " + key);
                    }
                    catalog.translations(locale).forEach((key, translation) -> {
                        assertTrue(published.has(key), () -> path + " missing " + key);
                        assertEquals(translation, published.get(key).getAsString(), () -> path + " " + key);
                    });
                }
            }
            assertEquals(keys.get("en_us"), keys.get("zh_cn"));
        }
    }

    @Test
    void staticRegistrationAndTabRetainTheirDistinctOrders() {
        MachineRegistries.prepareRegistration();
        var controllers = List.of("machine_controller", "factory_controller");
        var upgrades = new ArrayList<String>();
        var parallel = List.of("pig", "normal", "reinforced", "elite", "super", "ultimate", "transcend", "dark_extreme", "photon", "daydream", "infinite");
        parallel.forEach(tier -> upgrades.add("parallel_controller_" + tier));
        for (var tier : List.of("normal", "reinforced", "elite", "super", "ultimate")) {
            upgrades.add("upgrade_bus_" + tier);
        }
        var variants = new ArrayList<String>();
        for (var name : List.of("plain", "vent", "firebox", "gearbox", "reinforced", "circuitry")) {
            variants.add("machine_casing_" + name);
        }
        for (var hatch : List.of("item_input_bus", "item_output_bus", "fluid_input_hatch", "fluid_output_hatch", "energy_input_hatch", "energy_output_hatch")) {
            for (var tier : List.of("tiny", "small", "normal", "reinforced", "big", "huge", "ludicrous")) {
                variants.add(hatch + "_" + tier);
            }
            if (!hatch.startsWith("item_")) {
                variants.add(hatch + (hatch.startsWith("fluid_") ? "_vacuum" : "_ultimate"));
            }
        }
        var tools = List.of("modularium_ingot", "machine_wrench", "configuration_card", "machine_projector", "ranged_construct_tool");
        var blocks = new ArrayList<>(controllers);
        blocks.add("environment_hatch");
        blocks.addAll(upgrades);
        blocks.addAll(variants);
        assertEquals(blocks, paths(MachineRegistrar.REGISTRATE.registeredBlocks()));

        var items = new ArrayList<>(tools);
        items.addAll(controllers);
        items.add("environment_hatch");
        items.addAll(upgrades);
        items.addAll(variants);
        assertEquals(items, paths(MachineRegistrar.REGISTRATE.registeredItems()));

        var expected = new ArrayList<>(controllers);
        expected.addAll(upgrades);
        expected.addAll(tools);
        expected.add("environment_hatch");
        expected.addAll(variants);
        var actual = new ArrayList<String>();
        MachineCreativeTab.forEachEntry(MachineRegistries.BLOCK_CATALOG, List.of(), List.of(), List.of(), holder -> actual.add(holder.id().getPath()));
        assertEquals(expected, actual);
    }

    @Test
    void variantsKeepTheirPositionWithOptionalDeclarations() throws Exception {
        var mods = mock(ModList.class);
        when(mods.isLoaded(Mods.AE2.modid)).thenReturn(true);
        when(mods.isLoaded(Mods.NATURES_AURA.modid)).thenReturn(true);
        try (var isolated = new IsolatedModClasses(); var modList = mockStatic(ModList.class)) {
            modList.when(ModList::get).thenReturn(mods);
            var check = isolated.loadClass(OptionalOrder.class.getName()).asSubclass(Runnable.class);
            check.getConstructor().newInstance().run();
        }
    }

    // Keep simulated dependencies out of the no-mod tests by isolating MMCE statics.
    public static final class OptionalOrder implements Runnable {

        @Override
        public void run() {
            MachineRegistries.prepareRegistration();
            var registrar = MachineRegistrar.REGISTRATE;
            var blocks = paths(registrar.registeredBlocks());
            var items = paths(registrar.registeredItems());
            assertEquals(blocks, items.stream().filter(blocks::contains).toList());
            assertTrue(blocks.contains("me_pattern_mirror"));
            assertEquals(blocks.indexOf("me_pattern_mirror") + 1, blocks.indexOf("parallel_controller_pig"));
            assertTrue(blocks.indexOf("energy_output_hatch_ultimate") > blocks.indexOf("parallel_controller_pig"));
            assertTrue(blocks.indexOf("aura_output_hatch") > blocks.indexOf("energy_output_hatch_ultimate"));

            var casings = List.of("environment_hatch", "machine_casing_plain", "machine_casing_vent",
                    "machine_casing_firebox", "machine_casing_gearbox", "machine_casing_reinforced",
                    "machine_casing_circuitry", "aura_output_hatch");
            assertEquals(casings, MachineRegistries.CASINGS.values().stream().map(entry -> entry.id().getPath()).toList());
            assertEquals(casings, blocks.stream().filter(casings::contains).toList());
            var tab = new ArrayList<String>();
            MachineCreativeTab.forEachEntry(MachineRegistries.BLOCK_CATALOG, List.of(), List.of(), List.of(), entry -> tab.add(entry.id().getPath()));
            int start = tab.indexOf("environment_hatch");
            assertEquals(casings, tab.subList(start, start + casings.size()));
            assertTrue(tab.indexOf("me_pattern_mirror") < tab.indexOf("parallel_controller_pig"));
            assertTrue(tab.indexOf("parallel_controller_pig") < start);
            assertEquals("item_input_bus_tiny", tab.get(start + casings.size()));
            var menus = registrar.registeredMenus();
            assertEquals(menus.size(), menus.stream().map(MachineMenu::id).distinct().count());
            assertTrue(menus.containsAll(List.of(MachineMenu.PATTERN_PROVIDER, MachineMenu.HATCH, MachineMenu.RESOURCE, MachineMenu.GROUP_INPUT)));
        }
    }

    @Test
    void menusKeepTheirDeclarationOrderAndSkipUnavailableDependencies() {
        MachineRegistries.prepareRegistration();
        var registered = MachineRegistrar.REGISTRATE.registeredMenus();
        assertEquals(List.of(MachineMenu.CONTROLLER, MachineMenu.FACTORY_CONTROLLER, MachineMenu.PARALLEL_CONTROLLER,
                MachineMenu.UPGRADE_BUS, MachineMenu.HATCH, MachineMenu.GROUP_INPUT, MachineMenu.RESOURCE), registered);
        assertEquals(List.of("machine_controller", "factory_controller", "parallel_controller", "upgrade_bus", "machine_port", "input_group", "machine_resource"),
                registered.stream().map(menu -> menu.id().getPath()).toList());
        assertThrows(UnsupportedOperationException.class, registered::clear);
        assertFalse(MachineMenu.PATTERN_PROVIDER.isEnabled());
        assertFalse(MachineMenu.NETWORK_HATCH.isEnabled());
        var missing = assertThrows(IllegalStateException.class, MachineMenu.PATTERN_PROVIDER::holder);
        assertTrue(missing.getMessage().contains("pattern_provider"));
        var builder = MachineRegistrar.REGISTRATE.block("test_menu", MachineCasingBlock::new).menu(MachineMenu.HATCH);
        assertThrows(IllegalStateException.class, () -> builder.menu(MachineMenu.HATCH));
    }

    @Test
    void registrarDoesNotDeclareBlocksForUnavailableOptionalMods() {
        Assumptions.assumeFalse(Mods.GTM.isLoaded());
        int blockCount = MachineRegistrar.REGISTRATE.registeredBlocks().size();

        var result = MachineRegistrar.REGISTRATE.block("gated_test_block", MachineCasingBlock::new)
                .requires(Mods.GTM)
                .register();

        assertNull(result);
        assertEquals(blockCount, MachineRegistrar.REGISTRATE.registeredBlocks().size());
    }

    @Test
    void tabKeepsDedicatedRolesBlueprintsAndOptionalFamiliesAtLegacyPositions() {
        var catalog = new MachineBlockCatalog();
        catalog.declare(CreativeSection.CONTROLLERS, block("machine_controller"));
        catalog.declare(CreativeSection.CONTROLLERS, block("factory_controller"));
        catalog.declare(CreativeSection.CASINGS, block("environment_hatch"));
        catalog.declare(CreativeSection.LASER_HATCH, block("laser_input_hatch"));
        catalog.declare(CreativeSection.TICKING_HATCHES, block("heat_input_hatch"));
        catalog.declare(CreativeSection.PATTERN_BLOCKS, block("me_pattern_provider"));
        catalog.declare(CreativeSection.TICKING_HATCHES, block("compressed_air_output_hatch"));
        catalog.declare(CreativeSection.PATTERN_BLOCKS, block("me_pattern_mirror"));
        catalog.declare(CreativeSection.PARALLEL_CONTROLLERS, block("parallel_controller_pig"));
        catalog.declare(CreativeSection.UPGRADE_BUSES, block("upgrade_bus_normal"));
        catalog.declare(CreativeSection.CASINGS, block("machine_casing_plain"));
        catalog.declare(CreativeSection.RESOURCE_HATCHES, block("item_input_bus_tiny"));
        catalog.declare(CreativeSection.NETWORK_HATCHES, block("me_item_input_bus"));
        catalog.declare(CreativeSection.EMBER_HATCHES, block("ember_input_hatch_tiny"));
        catalog.declare(CreativeSection.CASINGS, block("aura_output_hatch"));
        catalog.declare(CreativeSection.TICKING_HATCHES, block("meteor_output_hatch"));
        var actual = new ArrayList<String>();
        MachineCreativeTab.forEachEntry(
                catalog,
                List.of(block("ordinary_b"), block("ordinary_a")),
                List.of(block("factory_b"), block("factory_a")),
                List.of(new MMDefinition.ItemEntry<>(DeferredItem.createItem(ResourceLocation.parse("test:blueprint/b"))), new MMDefinition.ItemEntry<>(DeferredItem.createItem(ResourceLocation.parse("test:blueprint/a")))),
                holder -> actual.add(holder.id().getPath()));

        assertEquals(List.of(
                "machine_controller", "factory_controller", "ordinary_b", "ordinary_a", "factory_b", "factory_a",
                "laser_input_hatch", "me_pattern_provider", "me_pattern_mirror", "parallel_controller_pig", "upgrade_bus_normal",
                "modularium_ingot", "machine_wrench", "configuration_card", "blueprint/b", "blueprint/a", "machine_projector", "ranged_construct_tool",
                "environment_hatch", "machine_casing_plain", "aura_output_hatch", "item_input_bus_tiny", "ember_input_hatch_tiny",
                "heat_input_hatch", "compressed_air_output_hatch", "meteor_output_hatch", "me_item_input_bus"), actual);
    }

    @Test
    void customItemAndSingleEntityRetainTheirTypesAndCloseTogether() {
        var registrar = new MachineRegistrar();
        var block = registrar.entityBlock("typed_controller", MachineControllerBlock::new);
        var typed = block.item(MachineControllerItem::new);
        assertThrows(IllegalStateException.class, () -> block.simpleItem());
        var registration = typed.entity("typed_entity", () -> new MachineRegistrar.Factory<>(
                MachineControllerBlockEntity.class, MachineControllerBlockEntity::new));
        var definition = registration.register();
        DeferredItem<MachineControllerItem> item = definition.itemHolder();
        assertEquals(definition.id(), item.getId());
        assertEquals("typed_entity", definition.entity().id().getPath());
        assertThrows(IllegalStateException.class, registration::register);
        assertEquals(1, registrar.registeredItems().size());
        assertEquals(1, registrar.registeredBlocks().size());
    }

    private static final class TestHatchBlockItem extends BlockItem {

        private TestHatchBlockItem(MachineHatchBlock block, Properties properties) {
            super(block, properties);
        }
    }

    @Test
    void hatchItemStagePreservesTypeAndClosesAllEarlierReferences() {
        var registrar = new MachineRegistrar();
        var family = registrar.<MachineHatchBlockEntity>family("typed_ports", () -> {
            throw new AssertionError("Premature entity resolution");
        });
        var simple = registrar.hatch("plain_port", family).itemInput(9).simpleItem();
        MMDefinition.EntityBlockEntry<MachineHatchBlock, MachineHatchBlockEntity, BlockItem> plain = simple.register();
        DeferredItem<BlockItem> simpleItem = plain.itemHolder();
        assertFalse(simpleItem.isBound());
        assertThrows(IllegalStateException.class, simple::register);
        assertThrows(IllegalStateException.class, () -> simple.aliases(false));

        var original = registrar.hatch("mixed_port", family).itemInput(9).fluidOutput(1000)
                .itemProperties(properties -> properties.stacksTo(16));
        var stage = original.item(TestHatchBlockItem::new);
        assertThrows(IllegalStateException.class, original::register);
        assertThrows(IllegalStateException.class, original::simpleItem);
        assertThrows(IllegalStateException.class, () -> original.item(BlockItem::new));
        assertThrows(IllegalStateException.class, () -> original.energyInput(1000));
        var mixed = stage.register();
        DeferredItem<TestHatchBlockItem> customItem = mixed.itemHolder();
        assertSame(customItem, mixed.item().holder());
        assertFalse(customItem.isBound());
        assertSame(plain.entity(), mixed.entity());
        assertFalse(mixed.entity().isBound());
        assertThrows(IllegalStateException.class, stage::register);
        assertThrows(IllegalStateException.class, () -> original.aliases(false));
        assertEquals(List.of("plain_port", "mixed_port"), paths(registrar.registeredItems()));
    }

    @Test
    void customHatchItemReceivesConfiguredPropertiesAtCreation() {
        var blocks = mock(DeferredRegister.Blocks.class);
        var items = mock(DeferredRegister.Items.class);
        var id = ResourceLocation.parse("mmcece:configured_port");
        var block = mock(MachineHatchBlock.class);
        var holder = spy(DeferredBlock.<MachineHatchBlock>createBlock(id));
        doReturn(block).when(holder).get();
        when(blocks.<MachineHatchBlock>register(eq(id.getPath()), org.mockito.ArgumentMatchers.<Function<ResourceLocation, MachineHatchBlock>>any())).thenReturn(holder);
        ArgumentCaptor<Supplier<TestHatchBlockItem>> factory = ArgumentCaptor.captor();
        when(items.<TestHatchBlockItem>register(eq(id.getPath()), factory.capture())).thenReturn(DeferredItem.createItem(id));
        MachineRegistrar registrar;
        try (var registers = mockStatic(DeferredRegister.class, CALLS_REAL_METHODS)) {
            registers.when(() -> DeferredRegister.createBlocks("mmcece")).thenReturn(blocks);
            registers.when(() -> DeferredRegister.createItems("mmcece")).thenReturn(items);
            registrar = new MachineRegistrar();
        }
        var family = registrar.<MachineHatchBlockEntity>family("configured_ports", () -> {
            throw new AssertionError("Premature entity resolution");
        });
        // Minecraft's item registry is frozen after bootstrap. Inspect the factory arguments instead.
        var expected = mock(TestHatchBlockItem.class);
        try (var properties = mockConstruction(Item.Properties.class)) {
            registrar.hatch(id.getPath(), family).itemInput(9)
                    .itemProperties(settings -> settings.stacksTo(16))
                    .item((actual, settings) -> {
                        assertSame(block, actual);
                        verify(settings).stacksTo(16);
                        return expected;
                    }).register();
            verify(holder, never()).get();
            assertTrue(properties.constructed().isEmpty());
            assertSame(expected, factory.getValue().get());
            assertEquals(1, properties.constructed().size());
        }
    }

    @Test
    void skippedCustomHatchLeavesNoRegistryOrCatalogEntries() {
        var registrar = new MachineRegistrar();
        var family = registrar.<MachineHatchBlockEntity>family("missing_ports", () -> {
            throw new AssertionError("Premature entity resolution");
        }, MachineMenu.HATCH);
        var group = new LinkedHashMap<String, MMDefinition.EntityBlockEntry<MachineHatchBlock, MachineHatchBlockEntity, ?>>();
        var stage = registrar.hatch("missing_port", family).requires(Mods.GTM).itemInput(9)
                .creative(CreativeSection.RESOURCE_HATCHES).group(group).item(TestHatchBlockItem::new);
        assertNull(stage.register());
        assertThrows(IllegalStateException.class, stage::register);
        assertNull(family.activeDefinition());
        assertTrue(group.isEmpty());
        assertTrue(registrar.registeredBlocks().isEmpty());
        assertTrue(registrar.registeredItems().isEmpty());
        assertTrue(registrar.registeredMenus().isEmpty());
        assertTrue(registrar.catalog().blocks(CreativeSection.RESOURCE_HATCHES).isEmpty());
    }

    @Test
    void definitionsAreLazyAndBuildersCloseEvenWhenSkipped() {
        var registrar = new MachineRegistrar();
        var item = registrar.simpleItem("lazy_ingot").tooltip("Simple", "简单");
        var ingot = item.register();
        assertFalse(ingot.isBound());
        assertEquals(ResourceLocation.parse("mmcece:lazy_ingot"), ingot.id());
        assertTrue(assertThrows(IllegalStateException.class, item::register).getMessage().contains("lazy_ingot"));
        assertThrows(IllegalStateException.class, () -> item.lang("en_us", "Late"));
        var block = registrar.block("lazy_block", net.minecraft.world.level.block.Block::new).simpleItem();
        var result = block.register();
        assertFalse(result.isBound());
        assertEquals(result.id(), result.itemHolder().getId());
        assertThrows(IllegalStateException.class, block::register);
        assertThrows(IllegalStateException.class, () -> block.strength(7));
        var empty = registrar.block("without_item", net.minecraft.world.level.block.Block::new).register();
        assertNull(empty.item());
        assertThrows(IllegalStateException.class, empty::itemHolder);

        var skipped = registrar.hatch("skipped", registrar.family("absent", () -> {
            throw new AssertionError("Premature entity resolution");
        })).requires(Mods.GTM).simpleItem().itemInput(2).menu(MachineMenu.PATTERN_PROVIDER)
                .creative(CreativeSection.RESOURCE_HATCHES).lang("zh_cn", "跳过");
        assertNull(skipped.register());
        assertThrows(IllegalStateException.class, skipped::register);
        assertTrue(assertThrows(IllegalStateException.class, () -> skipped.fluidInput(1)).getMessage().contains("skipped"));
        assertTrue(registrar.languages().translations("zh_cn").values().stream().noneMatch("跳过"::equals));
        assertTrue(registrar.catalog().blocks(CreativeSection.RESOURCE_HATCHES).isEmpty());
        assertTrue(registrar.registeredMenus().isEmpty());
        assertEquals(2, registrar.registeredBlocks().size());
        assertEquals(2, registrar.registeredItems().size());
    }

    @Test
    void eachHatchOwnsTheSameThreeTypedMenusAndEntityDefinition() {
        MachineRegistries.prepareRegistration();
        var family = MachineRegistries.HATCH_ENTITY;
        assertTrue(family != null);
        assertFalse(family.isBound());
        assertNull(MachineRegistries.NETWORK_HATCH_ENTITY);
        assertNull(MachineRegistries.ME_PATTERN_PROVIDER);
        assertEquals("machine_port", family.id().getPath());
        assertTrue(MachineRegistries.HATCHES.size() > 1);
        for (var hatch : MachineRegistries.HATCHES.values()) {
            assertSame(family, hatch.entity());
            assertSame(MachineMenu.HATCH, hatch.menu(MachineMenu.HATCH));
            assertSame(MachineMenu.GROUP_INPUT, hatch.menu(MachineMenu.GROUP_INPUT));
            assertSame(MachineMenu.RESOURCE, hatch.menu(MachineMenu.RESOURCE));
            assertThrows(IllegalArgumentException.class, () -> hatch.menu(MachineMenu.CONTROLLER));
            assertThrows(UnsupportedOperationException.class, hatch.menus()::clear);
        }
        assertEquals(Map.of("machine_controller", "controller_geo", "factory_controller", "controller_geo"), MachineRegistrar.REGISTRATE.entityRenderers());
        assertTrue(MachineRegistries.CASINGS.values().stream().allMatch(block -> block.entity() == MachineRegistries.CASING_ENTITY));
    }

    @Test
    void missingEntityBindingReportsTheBlock() {
        var id = ResourceLocation.parse("test:missing");
        var block = org.mockito.Mockito.mock(MachineCasingBlock.class);
        assertTrue(assertThrows(IllegalStateException.class, () -> MachineRegistrar.verifyBinding(id, block)).getMessage().contains(id.toString()));
    }

    @Test
    void registryAndComponentEntriesAreTypedAndSingleUse() {
        var registrar = new MachineRegistrar();
        var recipes = registrar.registry(net.minecraft.core.registries.Registries.RECIPE_TYPE);
        assertSame(recipes, registrar.registry(net.minecraft.core.registries.Registries.RECIPE_TYPE));
        var declaration = recipes.entry("typed_recipe", () -> new net.minecraft.world.item.crafting.RecipeType<com.lw.modularmachine.machine.recipe.MachineRecipe>() {});
        var recipe = declaration.register();
        assertFalse(recipe.isBound());
        assertTrue(assertThrows(IllegalStateException.class, declaration::register).getMessage().contains("typed_recipe"));
        var component = registrar.<Integer>dataComponent("typed_value")
                .persistent(com.mojang.serialization.Codec.INT)
                .networkSynchronized(net.minecraft.network.codec.ByteBufCodecs.VAR_INT);
        assertEquals("typed_value", component.register().id().getPath());
        assertThrows(IllegalStateException.class, component::register);
        assertThrows(IllegalStateException.class, () -> component.persistent(com.mojang.serialization.Codec.INT));
    }

    private static MMDefinition.BlockEntry<?, ?> block(String name) {
        return new MMDefinition.BlockEntry<>(DeferredBlock.createBlock(ResourceLocation.fromNamespaceAndPath("test", name)), null, List.of());
    }

    private static List<String> paths(Collection<? extends DeferredHolder<?, ?>> holders) {
        return holders.stream().map(holder -> holder.getId().getPath()).toList();
    }
}
