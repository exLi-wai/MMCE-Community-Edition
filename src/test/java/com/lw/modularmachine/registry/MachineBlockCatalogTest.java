package com.lw.modularmachine.registry;

import com.lw.modularmachine.block.mmcece.MachineCasingBlock;
import com.lw.modularmachine.registry.MachineBlockCatalog.BlockPresentation;
import com.lw.modularmachine.registry.MachineBlockCatalog.CreativeSection;
import com.lw.modularmachine.util.Mods;

import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
            var holder = DeferredBlock.createBlock(ResourceLocation.withDefaultNamespace(casingFamilies.contains(section) ? "iron_block" : "stone"));
            var family = new MachineBlockCatalog();
            family.declare(section, holder);
            family.add(holder.get(), holder.getId(), section.presentation);
            var block = family.blocks(section).getFirst().get();

            assertTrue(family.hasMachineTint(block), section.name());
            assertEquals(Set.of(holder.getId()), family.visibilityModels());
            assertEquals(casingFamilies.contains(section) ? Map.of(block, holder.getId()) : Map.of(), family.casingModels());
        }
    }

    @Test
    void staticRegistrationAndTabRetainTheirDistinctOrders() {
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
        MachineCreativeTab.forEachEntry(MachineRegistries.BLOCK_CATALOG, List.of(), List.of(), List.of(), holder -> actual.add(holder.getId().getPath()));
        assertEquals(expected, actual);
    }

    @Test
    void menusKeepTheirDeclarationOrderAndSkipUnavailableDependencies() {
        MachineRegistries.prepareRegistration();
        var registered = MachineRegistrar.REGISTRATE.registeredMenus();
        assertEquals(List.of(MachineMenu.CONTROLLER, MachineMenu.FACTORY_CONTROLLER, MachineMenu.PARALLEL_CONTROLLER,
                MachineMenu.UPGRADE_BUS, MachineMenu.HATCH, MachineMenu.GROUP_INPUT, MachineMenu.RESOURCE), registered);
        assertEquals(List.of("machine_controller", "factory_controller", "parallel_controller", "upgrade_bus", "machine_port", "input_group", "machine_resource"),
                registered.stream().map(menu -> menu.holder().getId().getPath()).toList());
        assertThrows(UnsupportedOperationException.class, registered::clear);
        assertNull(MachineRegistries.PATTERN_PROVIDER_MENU);
        assertNull(MachineRegistries.NETWORK_HATCH_MENU);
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
                List.of(DeferredItem.createItem(ResourceLocation.parse("test:blueprint/b")), DeferredItem.createItem(ResourceLocation.parse("test:blueprint/a"))),
                holder -> actual.add(holder.getId().getPath()));

        assertEquals(List.of(
                "machine_controller", "factory_controller", "ordinary_b", "ordinary_a", "factory_b", "factory_a",
                "laser_input_hatch", "me_pattern_provider", "me_pattern_mirror", "parallel_controller_pig", "upgrade_bus_normal",
                "modularium_ingot", "machine_wrench", "configuration_card", "blueprint/b", "blueprint/a", "machine_projector", "ranged_construct_tool",
                "environment_hatch", "machine_casing_plain", "aura_output_hatch", "item_input_bus_tiny", "ember_input_hatch_tiny",
                "heat_input_hatch", "compressed_air_output_hatch", "meteor_output_hatch", "me_item_input_bus"), actual);
    }

    private static DeferredBlock<?> block(String name) {
        return DeferredBlock.createBlock(ResourceLocation.fromNamespaceAndPath("test", name));
    }

    private static List<String> paths(Collection<? extends DeferredHolder<?, ?>> holders) {
        return holders.stream().map(holder -> holder.getId().getPath()).toList();
    }
}
