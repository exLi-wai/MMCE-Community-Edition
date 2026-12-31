package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.api.client.gui.MachineGuiExtensions;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.client.resource.HatchEnergyBar;
import com.lw.modularmachine.client.ui.HatchUiAutoAssembler.Host;
import com.lw.modularmachine.client.ui.HatchUiAutoAssembler.Screen;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiClientBridge;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiInstaller;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.hatch.HatchModuleLayout;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;

import net.minecraft.SharedConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.glfw.GLFW;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Exercise the same loader, host actions, layout and slot publication used by both hatch screens. */
class HatchTemplateHostTest {

    private static final HatchBuilder IN = HatchBuilder.create("internal_name").itemInput("in", HatchTier.ITEMS.getFirst());
    private static final HatchDefinition DUPLEX = IN.itemOutput("out", HatchTier.ITEMS.getFirst()).build();
    private static final Map<String, HatchItemSlots.Size> BOTH = Map.of("in", new HatchItemSlots.Size(40, 35), "out", new HatchItemSlots.Size(4, 0));
    private static final UiBounds DEFAULT = new UiBounds(112, 67, 176, 166);
    private static final UiBounds LARGE = new UiBounds(90, 50, 220, 200);
    private static final ResourceLocation TEMPLATE = id("shared_hatch");
    private final UiTemplateLoader loader = new UiTemplateLoader();
    private final HatchUiAutoAssembler assembler = new HatchUiAutoAssembler(loader);
    private final Map<String, UiBindingValue> values = new HashMap<>();
    private final List<String> sent = new ArrayList<>();
    private final AtomicBoolean permitted = new AtomicBoolean(true);

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("mmcece_testaddon", path);
    }

    @BeforeEach
    void loadPack() {
        var manager = mock(ResourceManager.class);
        var files = new HashMap<ResourceLocation, Resource>();
        for (String name : List.of("mixed_hatch", "duplex_bus", "multi_hatch", "energy_fluid_hatch")) {
            var path = id("mmce_ui/" + name + ".json");
            String file = "/assets/" + path.getNamespace() + "/" + path.getPath();
            files.put(path, new Resource(null, () -> Objects.requireNonNull(getClass().getResourceAsStream(file))));
        }
        when(manager.listResources(eq("mmce_ui"), any())).thenReturn(files);
        for (String name : List.of("button", "button_2")) {
            var texture = ResourceLocation.parse("mmcece:textures/gui/" + name + ".png");
            when(manager.getResource(texture)).thenReturn(Optional.of(new Resource(null,
                    () -> Objects.requireNonNull(getClass().getResourceAsStream("/assets/mmcece/" + texture.getPath())))));
        }
        loader.onResourceManagerReload(manager);
        KubeJSGuiInstaller.initialize();
        assertTrue(loader.contains(id("mixed_hatch")));
    }

    private Host combined(ResourceLocation id, HatchDefinition definition, Map<String, HatchItemSlots.Size> counts) {
        var slots = HatchItemSlots.create(definition, counts);
        var modules = HatchModuleLayout.of(definition).descriptors();
        UiBindingSource source = key -> values.getOrDefault(key, UiBindingValue.EMPTY);
        var actions = HatchUiActions.combined(definition, modules, source, (index, action, bytes) -> {
            var name = modules.get(index).instanceId();
            if (name.startsWith("io_")) {
                assertEquals(HatchMenuModules.SET_FACE, action);
                assertArrayEquals(HatchMenuModules.AUTO_IO.encodeAction(action, new HatchMenuModules.SetFace(Direction.NORTH, true)), bytes);
            } else {
                assertEquals(HatchMenuModules.ACTIVATE, action);
                assertEquals(0, bytes.length);
            }
            sent.add(name);
        }, permitted::get, () -> true, new Action(() -> true, () -> sent.add("settings")));
        return new Host(id, definition, slots.plan(), slots.channels(), source, actions);
    }

    private Screen open(Host host) {
        return assembler.assemble(host, 400, 300, screen -> {});
    }

    private Host single(ResourceLocation id, HatchDefinition definition, SlotPlan plan) {
        var actions = HatchUiActions.single(definition,
                new Action(permitted::get, () -> sent.add("group")),
                new Action(permitted::get, () -> sent.add("gauge")),
                new Action(permitted::get, () -> sent.add("settings")),
                permitted::get, face -> sent.add(face.getName()));
        Map<String, SlotPlan.Segment> items = plan == PlayerInventorySlots.PLAYER_ONLY ? Map.of() : Map.of("main", plan.segment(0));
        return new Host(id, definition, plan, items, UiBindingSource.EMPTY, actions);
    }

    private static void click(Screen screen, int x, int y) {
        var bounds = screen.panel().bounds();
        for (var kind : List.of(UiEvent.Kind.PRESS, UiEvent.Kind.RELEASE)) {
            assertTrue(screen.root().dispatch(UiEvent.mouse(kind, bounds.x() + x, bounds.y() + y, 0, 0, 0)));
        }
    }

    private static void wheel(Screen screen, int x, int y, int delta) {
        var bounds = screen.panel().bounds();
        assertTrue(screen.root().dispatch(UiEvent.mouse(UiEvent.Kind.SCROLL, bounds.x() + x, bounds.y() + y, 0, 0, delta)));
    }

    @Test
    void sharedTemplatePrefersExactJsonJavaAndKubeJsIds() {
        var hatchId = id("specific_hatch");
        var definition = HatchBuilder.create("specific_hatch").itemInput("main", HatchTier.ITEMS.getFirst()).uiTemplate(TEMPLATE).build();
        var host = single(hatchId, definition, SlotPlan.itemHatch(9, 9, true));
        loader.reload(Map.of(
                TEMPLATE, "{\"window\":{\"width\":210,\"height\":200}}",
                hatchId, "{\"window\":{\"width\":220,\"height\":200}}"));
        try (var templateExtension = MachineGuiExtensions.register(TEMPLATE, gui -> gui.window(230, 200));
                var hatchExtension = MachineGuiExtensions.register(hatchId, gui -> gui.window(240, 200))) {
            KubeJSGuiClientBridge.reload(event -> {
                event.register(TEMPLATE.toString(), gui -> gui.window(250, 200));
                event.register(hatchId.toString(), gui -> gui.window(260, 200));
                return true;
            });
            try {
                var targets = loader.targets(hatchId, TEMPLATE);
                assertEquals(hatchId, targets.template());
                assertEquals(hatchId, targets.extension());
                assertEquals(hatchId, targets.script());
                assertEquals(220, open(host).panel().bounds().width());
            } finally {
                KubeJSGuiClientBridge.reload(event -> true);
            }
        }
    }

    @Test
    void sharedTemplateFallsBackPerLayer() {
        var hatchId = id("shared_instance");
        var definition = HatchBuilder.create("shared_instance").itemInput("main", HatchTier.ITEMS.getFirst()).uiTemplate(TEMPLATE).build();
        var host = single(hatchId, definition, SlotPlan.itemHatch(9, 9, true));
        loader.reload(Map.of());
        try (var extension = MachineGuiExtensions.register(TEMPLATE, gui -> gui.window(230, 200))) {
            KubeJSGuiClientBridge.reload(event -> {
                event.register(TEMPLATE.toString(), gui -> gui.window(250, 200));
                return true;
            });
            try {
                var targets = loader.targets(hatchId, TEMPLATE);
                assertEquals(TEMPLATE, targets.template());
                assertEquals(TEMPLATE, targets.extension());
                assertEquals(TEMPLATE, targets.script());
                assertEquals(250, open(host).panel().bounds().width());
            } finally {
                KubeJSGuiClientBridge.reload(event -> true);
            }
        }
    }

    @Test
    void exactHatchOverrideWinsSharedTemplateOverride() {
        var hatchId = id("shared_override_instance");
        var definition = HatchBuilder.create("shared_override_instance").itemInput("main", HatchTier.ITEMS.getFirst()).uiTemplate(TEMPLATE).build();
        var host = single(hatchId, definition, SlotPlan.itemHatch(9, 9, true));
        loader.reload(Map.of());
        var shared = new UiBounds(0, 0, 220, 200);
        assembler.register(TEMPLATE, new UiBlueprint(Map.of(), null, panel -> {}, shared, UiBlueprint.DEFAULT.style()));
        assertEquals(shared.width(), open(host).panel().bounds().width());
        var exact = new UiBounds(0, 0, 240, 210);
        assembler.register(hatchId, new UiBlueprint(Map.of(), null, panel -> {}, exact, UiBlueprint.DEFAULT.style()));
        assertEquals(exact.width(), open(host).panel().bounds().width());
    }

    @Test
    void nullTemplateKeepsTheExistingSingleIdPath() {
        var hatchId = id("legacy_single_id");
        var host = single(hatchId, HatchBuilder.create("legacy_single_id").itemInput("main", HatchTier.ITEMS.getFirst()).build(),
                SlotPlan.itemHatch(9, 9, true));
        loader.reload(Map.of(hatchId, "{\"window\":{\"width\":220,\"height\":200}}"));
        assertEquals(220, open(host).panel().bounds().width());
    }

    @Test
    void allSevenClassicItemTiersKeepAtlasAndContentPositions() {
        for (var tier : HatchTier.ITEMS) {
            int count = Math.toIntExact(tier.capacity());
            var definition = HatchBuilder.create("legacy").itemInput("main", tier).build();
            var host = single(id("legacy"), definition, SlotPlan.itemHatch(count, count, true));
            var screen = open(host);
            assertTrue(screen.legacy());
            assertInstanceOf(TextureRegionElement.class, screen.panel().children().getFirst());
            assertEquals(DEFAULT, screen.panel().bounds());
            var graphics = mock(GuiGraphics.class);
            drawGrids(screen, graphics);
            verifyNoInteractions(graphics);
            var positions = screen.positions();
            for (int i = 0; i < count; i++) {
                int[] old = MachineHatchMenu.itemPosition(tier.name(), i);
                assertEquals(new Position(old[0], old[1]), positions.get(i), tier.name());
            }
            assertEquals(new Position(8, 84), positions.get(count));
            assertEquals(new Position(8, 142), positions.get(count + 27));
        }
    }

    @Test
    void explicitColumnsOverrideAClassicAtlasUntilTheTemplateIsRemoved() {
        var definition = HatchBuilder.create("classic").itemInput("main", HatchTier.ITEMS.get(2)).build();
        var plan = SlotPlan.itemHatch(6, 6, true);
        var host = single(id("classic"), definition, plan);
        var original = open(host);
        assertEquals(new Position(97, 18), original.positions().get(2));
        assertEquals(new Position(97, 36), original.positions().get(5));
        loader.reload(Map.of(host.hatchId(), """
                {"window":{"width":220,"height":200},
                 "rules":[{"id":"main","columns":2,"x":10,"y":10,"width":100,"height":72}]}
                """));
        var overridden = open(host);
        assertFalse(overridden.legacy());
        assertSame(plan, overridden.plan());
        assertEquals(new Position(11, 29), overridden.positions().get(2));
        assertEquals(new Position(29, 47), overridden.positions().get(5));
        loader.reload(Map.of());
        var restored = open(host);
        assertTrue(restored.legacy());
        assertSame(plan, restored.plan());
        assertEquals(original.positions(), restored.positions());
    }

    @Test
    void sixColumnSingleBusUsesExistingServerWindowsThroughTheRetainedTail() {
        var definition = HatchBuilder.create("large").itemInput("main", HatchTier.ITEMS.getLast()).build();
        var host = single(id("large"), definition, SlotPlan.itemHatch(173, 160, true));
        loader.reload(Map.of(host.hatchId(), """
                {"window":{"width":220,"height":200},
                 "rules":[{"id":"main","columns":6,"x":10,"y":10,"width":160,"height":96}]}
                """));
        var screen = open(host);
        assertEquals(LARGE, screen.panel().bounds());
        assertEquals(4, MachineHatchMenu.maximumViewRows(6));
        for (int step = 0; step <= 25; step++) {
            var slots = screen.positions();
            assertEquals(new Position(11, 11), slots.get(6 * step));
            int first = MachineHatchMenu.windowRow(slots.keySet(), 173) * MachineHatchMenu.GRID_COLUMNS;
            for (int slot : slots.keySet()) {
                assertTrue(slot >= 173 || slot >= first && slot < first + MachineHatchMenu.VISIBLE_SLOTS);
            }
            wheel(screen, 14, 14, -1);
        }
        assertEquals(new Position(83, 65), screen.positions().get(172));
        assertFalse(screen.plan().writable(172));
        loader.reload(Map.of());
        var restored = open(host);
        assertTrue(restored.legacy());
        assertEquals(new Position(17, 8), restored.positions().get(0));
        assertEquals(68, restored.positions().size());
        wheel(restored, 17, 8, -1);
        assertEquals(new Position(17, 8), restored.positions().get(8));
    }

    @Test
    void resourceOnlyHostRepositionsAndRestoresTheSamePlayerSlotsAndActions() {
        var definition = HatchBuilder.create("resource").chemicalInput("main", HatchTier.CHEMICALS.getFirst()).build();
        var host = single(id("resource"), definition, PlayerInventorySlots.PLAYER_ONLY);
        String json = """
                {"window":{"width":220,"height":200},
                 "rules":[{"id":"main","x":20,"y":10,"width":120,"height":20},
                          {"id":"player.inventory","x":18,"y":108,"width":162,"height":54},
                          {"id":"player.hotbar","x":24,"y":170,"width":162,"height":18}],
                 "elements":[
                    {"id":"fill","kind":"button","x":16,"y":50,"width":30,"height":16,"layer":"FOREGROUND","text":"Use","action":"gauge.activate"},
                    {"id":"group","kind":"button","x":52,"y":50,"width":30,"height":16,"layer":"FOREGROUND","text":"#","action":"group.open"},
                    {"id":"gear","kind":"button","x":92,"y":50,"width":30,"height":16,"layer":"FOREGROUND","text":"IO","action":"auto_io.open"},
                    {"id":"face","kind":"button","x":132,"y":50,"width":30,"height":16,"layer":"FOREGROUND","text":"N","action":"auto_io.north"}]}
                """;
        loader.reload(Map.of(host.hatchId(), json));
        var views = new Views(0);
        var screen = assembler.assemble(host, 400, 300, views::publish);
        assertEquals(LARGE, screen.panel().bounds());
        views.assertPlayer(0, 19, 109, 9);
        views.assertPlayer(27, 25, 171, 0);
        click(screen, 21, 11);
        click(screen, 17, 51);
        click(screen, 53, 51);
        click(screen, 93, 51);
        click(screen, 133, 51);
        permitted.set(false);
        click(screen, 17, 51);
        click(screen, 133, 51);
        assertEquals(List.of("gauge", "gauge", "group", "settings", "north"), sent);
        loader.reload(Map.of(host.hatchId(), json.replace("auto_io.north", "auto_io.unknown")));
        var fallback = assembler.assemble(host, 400, 300, views::publish);
        assertTrue(fallback.legacy());
        assertEquals(DEFAULT, fallback.panel().bounds());
        views.assertPlayer(0, 8, 84, 9);
        views.assertPlayer(27, 8, 142, 0);
        assertFalse(fallback.root().dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, 130, 118, 0, 0, 0)));
    }

    @Test
    void fullIdIsolatesResourcesAndJavaOverridesEvenForTheSameDefinition() {
        var first = combined(id("duplex_bus"), DUPLEX, BOTH);
        var second = combined(ResourceLocation.parse("other:duplex_bus"), DUPLEX, BOTH);
        assertEquals(DEFAULT, open(second).panel().bounds());
        assembler.register(second.hatchId(), new UiBlueprint(Map.of(), null, panel -> {}, new UiBounds(0, 0, 200, 184), UiBlueprint.DEFAULT.style()));
        assertEquals(new UiBounds(100, 58, 200, 184), open(second).panel().bounds());
        assertEquals(LARGE, open(first).panel().bounds());
        assertNull(open(first).tabs());
        assertNotNull(open(second).tabs());
    }

    private static int drawGrids(Screen screen, GuiGraphics graphics) {
        int grids = 0;
        for (var placement : screen.root().layout()) {
            if (placement.element() instanceof ItemSlotGridElement grid) {
                grid.draw(new UiRenderContext(graphics, null, null, placement.bounds(), 0, 0, 0, 0, UiBindingSource.EMPTY, null));
                grids++;
            }
        }
        return grids;
    }

    @Test
    void themedGridsCoverMachineInventoryAndHotbarAndKeepScrollPlateFixed() {
        var definition = HatchBuilder.create("mixed").itemInput("items", HatchTier.ITEMS.getFirst()).fluidInput("water", HatchTier.FLUIDS.getFirst()).build();
        var screen = open(combined(id("mixed_hatch"), definition, Map.of("items", new HatchItemSlots.Size(59, 50))));
        var graphics = mock(GuiGraphics.class);
        when(graphics.guiHeight()).thenReturn(300);
        assertEquals(3, drawGrids(screen, graphics));
        var slot = ResourceLocation.parse("mmcece:textures/gui/button_2.png");
        verify(graphics, Mockito.times(3)).blit(slot, 0, 0, 18, 18, 0, 0, 20, 22, 20, 22);
        verify(graphics, Mockito.times(2)).blit(slot, 144, 0, 18, 18, 0, 0, 20, 22, 20, 22);
        verify(graphics).blit(slot, 144, 36, 18, 18, 0, 0, 20, 22, 20, 22);
        var layout = screen.root().layout();
        assertEquals(2, layout.stream().filter(p -> p.element() instanceof NineSliceElement).count());
        assertTrue(layout.stream().anyMatch(p -> p.element() instanceof BoundProgressBarElement));
        assertFalse(layout.stream().anyMatch(p -> p.element() instanceof TextureRegionElement));
        values.put("gauge_water.capacity", new UiBindingValue.LongValue(100));
        values.put("io_items.editable", new UiBindingValue.BooleanValue(true));
        wheel(screen, 13, 11, -1);
        assertTrue(screen.root().layout().stream().anyMatch(p -> p.element() instanceof TextureRegionElement));
        assertTrue(screen.root().layout().stream().anyMatch(p -> p.element() instanceof NineSliceElement && p.bounds().equals(new UiBounds(102, 60, 144, 72))));
    }

    @Test
    void mixedWindowRespectsColumnsPlayerCoordinatesAndLiveActionPermissions() {
        var definition = HatchBuilder.create("mixed").itemInput("items", HatchTier.ITEMS.getFirst()).fluidInput("water", HatchTier.FLUIDS.getFirst()).build();
        var host = combined(id("mixed_hatch"), definition, Map.of("items", new HatchItemSlots.Size(59, 50)));
        var screen = open(host);
        assertEquals(LARGE, screen.panel().bounds());
        assertFalse(screen.panel().children().getFirst() instanceof TextureRegionElement);
        assertEquals(60, screen.positions().size());
        assertEquals(new Position(13, 11), screen.positions().get(0));
        assertEquals(new Position(103, 11), screen.positions().get(5));
        assertEquals(new Position(13, 29), screen.positions().get(6));
        assertEquals(new Position(21, 113), screen.positions().get(59));
        assertEquals(new Position(165, 149), screen.positions().get(85));
        assertEquals(new Position(33, 175), screen.positions().get(86));
        assertEquals(new Position(177, 175), screen.positions().get(94));
        assertEquals(1, screen.root().exclusionAreas().size());
        assertTrue(screen.root().covers(LARGE.x() + 13, LARGE.y() + 91));
        assertFalse(screen.root().covers(LARGE.x() + LARGE.width() + 4, LARGE.y() + 130));
        click(screen, 13, 91);
        click(screen, 66, 91);
        click(screen, 121, 91);
        assertTrue(sent.isEmpty());
        values.put("input_group.value", new UiBindingValue.LongValue(-1));
        values.put("gauge_water.capacity", new UiBindingValue.LongValue(100));
        values.put("io_items.editable", new UiBindingValue.BooleanValue(true));
        click(screen, 13, 91);
        click(screen, 66, 91);
        click(screen, 121, 91);
        click(screen, 170, 14);
        permitted.set(false);
        click(screen, 121, 91);
        assertEquals(List.of("input_group", "gauge_water", "io_items", "gauge_water"), sent);
        for (int i = 0; i < 12; i++) {
            wheel(screen, 13, 11, -1);
        }
        assertEquals(new Position(13, 11), screen.positions().get(36));
        assertEquals(new Position(85, 65), screen.positions().get(58));
        assertFalse(screen.plan().writable(58));
        assertFalse(screen.positions().containsKey(35));
    }

    @Test
    void absoluteDuplexShowsBothDirectionsAndPreservesRoutingOnOverflow() {
        var host = combined(id("duplex_bus"), DUPLEX, BOTH);
        var screen = open(host);
        assertEquals(LARGE, screen.panel().bounds());
        assertNull(screen.tabs());
        assertSame(host.plan(), screen.plan());
        assertEquals(new Position(13, 13), screen.positions().get(0));
        assertEquals(new Position(119, 13), screen.positions().get(40));
        assertEquals(new Position(30, 118), screen.positions().get(44));
        assertEquals(1, screen.root().exclusionAreas().size());
        assertFalse(screen.root().covers(47, 58));
        assertTrue(screen.root().covers(311, 56));
        wheel(screen, 13, 14, -1);
        assertEquals(new Position(13, 13), screen.positions().get(5));
        assertEquals(new Position(119, 13), screen.positions().get(40));
        assertFalse(screen.positions().containsKey(0));
        assertFalse(host.plan().writable(40));
        assertEquals(new SlotPlan.Route(0, 35, false), host.plan().segment(44).quickMove());
    }

    @Test
    void onlySelectedChannelBridgesTheTopBorderAndGapsDoNotSwitchPages() {
        var definition = HatchBuilder.create("quad")
                .energyInput("energy", HatchTier.ENERGY.get(2))
                .fluidInput("fluid", HatchTier.FLUIDS.get(2))
                .itemInput("items", HatchTier.ITEMS.get(2))
                .chemicalInput("chemical", HatchTier.CHEMICALS.get(2)).build();
        var screen = open(combined(id("quad"), definition, Map.of("items", new HatchItemSlots.Size(6, 6))));
        var root = screen.root();
        assertFalse(root.covers(142, 54));
        assertFalse(root.dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, 142, 54, 0, 0, 0)));
        assertFalse(root.covers(156, 66));
        assertTrue(root.covers(130, 66));
        for (int i : List.of(1, 2, 3, 0)) {
            click(screen, 18 + i * 26, -12);
            assertEquals(i, screen.tabs().activeIndex());
            assertEquals(i == 2, screen.positions().containsKey(0));
            var tanks = root.layout().stream().filter(p -> p.element() instanceof HatchTankSlot).toList();
            if (i == 1 || i == 3) {
                assertEquals(1, tanks.size());
                assertEquals(new UiBounds(191, 100, 18, 18), tanks.getFirst().bounds());
                var graphics = mock(GuiGraphics.class);
                var tank = tanks.getFirst();
                tank.element().draw(new UiRenderContext(graphics, null, null, tank.bounds(), -1, -1, 0, 0, UiBindingSource.EMPTY, null));
                verify(graphics).fill(1, 1, 17, 17, 0x38000000);
            } else {
                assertTrue(tanks.isEmpty());
            }
            var tabs = root.layout().stream().filter(p -> p.element() instanceof HatchChannelTab).toList();
            assertEquals(4, tabs.size());
            for (int j = 0; j < tabs.size(); j++) {
                assertEquals(new UiBounds(118 + 26 * j, 43, 24, i == j ? 27 : 22), tabs.get(j).bounds());
            }
        }
        assertTrue(sent.isEmpty());
    }

    @Test
    void scrollingTankTooltipsDrawAfterTheGridReleasesItsClip() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var definition = HatchBuilder.create("large").fluidInput("fluid", 100000, 100)
                .itemInput("items", 64).chemicalInput("chemical", 100000, 100).build();
        var screen = open(combined(id("large"), definition, Map.of("items", new HatchItemSlots.Size(64, 64))));
        var root = screen.root();
        var graphics = mock(GuiGraphics.class);
        var font = mock(Font.class);
        when(graphics.pose()).thenReturn(new PoseStack());
        try (var buffers = Mockito.mockConstruction(Tesselator.class); var renderer = Mockito.mockStatic(RenderSystem.class)) {
            renderer.when(RenderSystem::getShaderColor).thenReturn(new float[] { 1, 1, 1, 1 });
            for (String type : List.of("fluid", "chemical")) {
                screen.tabs().select(type.equals("fluid") ? 0 : 2);
                wheel(screen, 40, 20, -1);
                var tanks = root.layout().stream().filter(p -> p.element() instanceof HatchTankSlot).toList();
                assertEquals(32, tanks.size());
                var first = tanks.getFirst();
                int x = first.bounds().x() + 9;
                int y = first.bounds().y() + 9;
                values.put("gauge_" + type + "_9.capacity", new UiBindingValue.LongValue(100000));
                var lines = List.<Component>of(Component.translatable("message.mmcece." + type + "_empty"),
                        Component.translatable("message.mmcece." + type + "_port", 0L, 100000L));
                Mockito.clearInvocations(graphics);
                root.render(UiLayer.OVERLAY, graphics, font, x, y, 0, 0);
                var order = Mockito.inOrder(graphics);
                order.verify(graphics, Mockito.calls(tanks.size())).disableScissor();
                order.verify(graphics).renderComponentTooltip(font, lines, x, y);
                Mockito.clearInvocations(graphics);
                root.render(UiLayer.OVERLAY, graphics, font, first.clip().x() + first.clip().width(), y, 0, 0);
                verify(graphics, Mockito.never()).renderComponentTooltip(any(), any(), Mockito.anyInt(), Mockito.anyInt());
            }
        }
    }

    @Test
    void channelIconsUseGameModelsWhenMekanismIsAbsent() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var definition = IN.fluidInput("fluid", HatchTier.FLUIDS.getFirst())
                .chemicalInput("chemical", HatchTier.CHEMICALS.getFirst()).build();
        var screen = open(combined(id("icons"), definition, Map.of("in", new HatchItemSlots.Size(1, 1))));
        var graphics = mock(GuiGraphics.class);
        for (var p : screen.root().layout()) {
            if (p.element() instanceof HatchChannelTab tab) {
                tab.draw(new UiRenderContext(graphics, null, null, p.bounds(), -1, -1, 0, 0, UiBindingSource.EMPTY, null));
            }
        }
        var icons = org.mockito.ArgumentCaptor.forClass(ItemStack.class);
        verify(graphics, Mockito.times(3)).renderItem(icons.capture(), eq(4), Mockito.anyInt());
        assertEquals(List.of(Items.CHEST, Items.BUCKET, Items.CAULDRON), icons.getAllValues().stream().map(ItemStack::getItem).toList());
    }

    @Test
    void energyTabsAlignWithTheOrdinaryHatchGauge() {
        var definition = HatchBuilder.create("power_tabs").energyInput("source", HatchTier.ENERGY.getFirst())
                .energyOutput("sink", HatchTier.ENERGY.getFirst()).build();
        var screen = open(combined(id("power_tabs"), definition, Map.of()));
        var panel = screen.panel().bounds();
        var expected = new UiBounds(panel.x() + 15, panel.y() + 10, 20, 61);
        for (int page = 0; page < 2; page++) {
            screen.tabs().select(page);
            assertTrue(screen.root().layout().stream()
                    .anyMatch(p -> p.element() instanceof CustomDrawElement && p.bounds().equals(expected)));
        }
    }

    @Test
    void ordinaryAndCombinedEnergyBarsUseTheSameFillAndTickRegions() {
        var bar = ResourceLocation.parse("mmcece:textures/gui/guibar.png");
        var graphics = mock(GuiGraphics.class);
        HatchEnergyBar.draw(graphics, 0, 100);
        verify(graphics).blit(bar, -1, -1, 14, 9, 22, 63, 256, 256);
        verify(graphics).blit(bar, 0, 0, 176, 0, 20, 61, 256, 256);
        Mockito.verifyNoMoreInteractions(graphics);
        HatchEnergyBar.draw(graphics, 1L << 35, 1L << 36);
        verify(graphics).blit(bar, 0, 30, 196, 30, 20, 31, 256, 256);
        HatchEnergyBar.draw(graphics, 100, 100);
        verify(graphics).blit(bar, 0, 0, 196, 0, 20, 61, 256, 256);
        assertEquals(1, HatchEnergyBar.fillPixels(1, Long.MAX_VALUE));
        assertEquals(0, HatchEnergyBar.fillPixels(100, 0));
    }

    @Test
    void energyTabSamplesTheHatchAtlasAndOnlyClosesItsBorderWhenInactive() {
        var definition = HatchBuilder.create("power").energyInput("source", HatchTier.ENERGY.getFirst())
                .energyOutput("sink", HatchTier.ENERGY.getFirst()).build();
        var screen = open(combined(id("power"), definition, Map.of()));
        var graphics = mock(GuiGraphics.class);
        var frame = ResourceLocation.parse("mmcece:textures/gui/inventory_ludicrous.png");
        var energy = ResourceLocation.parse("mmcece:textures/gui/guibar.png");
        for (var p : screen.root().layout()) {
            if (p.element() instanceof HatchChannelTab tab) {
                tab.draw(new UiRenderContext(graphics, null, null, p.bounds(), -1, -1, 0, 0, UiBindingSource.EMPTY, null));
            }
        }
        verify(graphics).blit(frame, 1, 24, 1, 4, 11, 3, 256, 256);
        verify(graphics).blit(frame, 12, 24, 164, 4, 11, 3, 256, 256);
        verify(graphics).blit(frame, 0, 17, 0, 161, 12, 5, 256, 256);
        verify(graphics).blit(frame, 12, 17, 164, 161, 12, 5, 256, 256);
        verify(graphics).blit(energy, 8, 8, 202, 49, 8, 12, 256, 256);
        verify(graphics).blit(energy, 8, 6, 202, 49, 8, 12, 256, 256);
    }

    private Screen pagedChannels() {
        var builder = HatchBuilder.create("many");
        for (int i = 0; i < 7; i++) {
            builder = builder.energyInput("power_" + i, HatchTier.ENERGY.getFirst());
        }

        return open(combined(id("many"), builder.build(), Map.of()));
    }

    @Test
    void channelArrowsFollowSelectionAndHideUnusedButtonsOnTheLastPage() {
        var screen = pagedChannels();
        assertEquals(6, screen.root().exclusionAreas().size());
        click(screen, 148, -12);
        assertEquals(4, screen.tabs().activeIndex());
        assertEquals(5, screen.root().exclusionAreas().size());
        assertFalse(screen.root().covers(208, 55));
        click(screen, 70, -12);
        assertEquals(6, screen.tabs().activeIndex());
        click(screen, 122, -12);
        assertEquals(0, screen.tabs().activeIndex());
        screen.tabs().select(5);
        assertTrue(screen.root().covers(156, 66));
    }

    @Test
    void focusedChannelArrowsPassKeyboardEventsToTheContainer() {
        var screen = pagedChannels();
        var root = screen.root();
        for (int arrow : List.of(148, 122)) {
            click(screen, arrow, -12);
            assertFalse(root.dispatch(UiEvent.key(UiEvent.Kind.KEY_PRESS, GLFW.GLFW_KEY_ESCAPE, 0, 0)));
            assertFalse(root.dispatch(UiEvent.key(UiEvent.Kind.KEY_PRESS, GLFW.GLFW_KEY_E, 0, 0)));
            assertFalse(root.dispatch(UiEvent.key(UiEvent.Kind.KEY_RELEASE, GLFW.GLFW_KEY_E, 0, 0)));
            assertFalse(root.dispatch(UiEvent.key(UiEvent.Kind.CHAR, 'e', 0, 0)));
        }
    }

    @Test
    void channelArrowsPassSlotDragsAndReleasesToTheContainer() {
        var screen = pagedChannels();
        var root = screen.root();
        var panel = screen.panel().bounds();
        var slot = screen.positions().get(0);
        int x = panel.x() + 148;
        int y = panel.y() - 12;
        int startX = panel.x() + slot.x() + 8;
        int startY = panel.y() + slot.y() + 8;
        assertFalse(root.dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, startX, startY, 0, 0, 0)));
        assertFalse(root.dispatch(UiEvent.mouse(UiEvent.Kind.DRAG, x, y, 0, x - startX, y - startY)));
        assertFalse(root.dispatch(UiEvent.mouse(UiEvent.Kind.RELEASE, x, y, 0, 0, 0)));
        assertEquals(0, screen.tabs().activeIndex());
    }

    @Test
    void floatingLayerShieldsRightClicksAndScrollsWithoutActivatingTheArrow() {
        var screen = pagedChannels();
        var root = screen.root();
        var panel = screen.panel().bounds();
        int x = panel.x() + 148;
        int y = panel.y() - 12;
        var arrow = root.layout().stream().filter(p -> p.element().floating() && p.bounds().contains(x, y)).findFirst().orElseThrow();
        for (var event : List.of(UiEvent.mouse(UiEvent.Kind.PRESS, x, y, 1, 0, 0), UiEvent.mouse(UiEvent.Kind.SCROLL, x, y, 0, 0, 1))) {
            assertFalse(arrow.element().input(event.local(arrow.bounds()), root.bindings(), (index, action, bytes) -> fail()));
            assertTrue(root.dispatch(event));
        }
        assertEquals(0, screen.tabs().activeIndex());
    }

    @Test
    void tabsShareHatchGroupAndRestoreScrolledSlotsIncludingChemicalPage() {
        var definition = IN.itemOutput("out", HatchTier.ITEMS.getFirst()).chemicalInput("gas", HatchTier.CHEMICALS.getFirst()).build();
        var screen = open(combined(id("multi_hatch"), definition, BOTH));
        assertEquals(new UiBounds(6, 5, 208, 109), screen.tabs().bounds());
        wheel(screen, 20, 30, -1);
        var before = screen.positions();
        assertEquals(new Position(15, 9), before.get(6));
        assertTrue(screen.root().covers(311, 56));
        click(screen, 44, -12);
        assertTrue(screen.root().covers(311, 56));
        values.put("input_group.value", new UiBindingValue.LongValue(-1));
        click(screen, 225, 10);
        assertFalse(screen.root().covers(47, 58));
        assertFalse(screen.positions().containsKey(6));
        assertEquals(new Position(21, 12), screen.positions().get(40));
        click(screen, 70, -12);
        assertEquals(36, screen.positions().size());
        assertFalse(screen.root().covers(47, 58));
        assertTrue(screen.root().covers(311, 56));
        click(screen, 225, 10);
        values.put("gauge_gas.capacity", new UiBindingValue.LongValue(10));
        click(screen, 150, 20);
        assertEquals(List.of("input_group", "input_group", "gauge_gas"), sent);
        click(screen, 18, -12);
        assertEquals(before, screen.positions());
    }

    @Test
    void energyIsReadOnlyAndFloatingButtonConsumesPressEvenWhenDisabled() {
        var definition = HatchBuilder.create("bars").energyOutput("energy", HatchTier.ENERGY.getFirst()).fluidOutput("fluid", HatchTier.FLUIDS.getFirst()).build();
        var screen = open(combined(id("energy_fluid_hatch"), definition, Map.of()));
        assertEquals(LARGE, screen.panel().bounds());
        assertNull(screen.tabs());
        click(screen, -40, 12);
        assertTrue(sent.isEmpty());
        values.put("gauge_energy.capacity", new UiBindingValue.LongValue(1000));
        values.put("gauge_fluid.capacity", new UiBindingValue.LongValue(1000));
        click(screen, 17, 13);
        click(screen, 17, 61);
        click(screen, -40, 12);
        assertEquals(List.of("gauge_fluid"), sent);
        assertTrue(screen.root().covers(50, 62));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"rules\":[{\"id\":\"out\",\"x\":0,\"y\":0,\"width\":17,\"height\":18}]",
            "\"rules\":[{\"id\":\"out\",\"x\":190,\"y\":2,\"width\":25,\"height\":18}]",
            "\"rules\":[{\"id\":\"player.inventory\",\"x\":4,\"y\":90,\"width\":161,\"height\":54}]",
            "\"rules\":[{\"id\":\"player.hotbar\",\"x\":12,\"y\":190,\"width\":162,\"height\":18}]",
            "\"rules\":[{\"id\":\"in\",\"x\":8,\"y\":2,\"width\":108,\"height\":72,\"columns\":7}]",
            "\"rules\":[{\"id\":\"io_out\",\"x\":-44,\"y\":6,\"width\":44,\"height\":72}]",
            "\"layout\":\"absolute\"",
            "\"elements\":[{\"kind\":\"button\",\"id\":\"b\",\"x\":1,\"y\":2,\"width\":10,\"height\":10,\"text\":\"x\",\"layer\":\"OVERLAY\",\"action\":\"group_out.open\"}]",
            "\"elements\":[{\"kind\":\"button\",\"id\":\"b\",\"x\":1,\"y\":2,\"width\":10,\"height\":10,\"text\":\"x\",\"layer\":\"OVERLAY\",\"action\":\"send_packet\"}]",
            "\"elements\":[{\"kind\":\"text\",\"id\":\"b\",\"x\":216,\"y\":2,\"width\":10,\"height\":10,\"text\":\"x\",\"layer\":\"OVERLAY\"}]"
    })
    void rejectsEntireCandidateEvenOnInactivePageOrAfterBuildingChildren(String body) {
        var host = combined(id("duplex_bus"), DUPLEX, BOTH);
        loader.reload(Map.of(host.hatchId(), "{\"window\":{\"width\":220,\"height\":200}," + body + "}"));
        assertTrue(loader.contains(host.hatchId()));
        var mounted = new AtomicInteger();
        var screen = assembler.assemble(host, 400, 300, candidate -> mounted.incrementAndGet());
        assertEquals(1, mounted.get());
        assertEquals(DEFAULT, screen.panel().bounds());
        assertNotNull(screen.tabs());
        assertEquals(new Position(8, 84), screen.positions().get(44));
        assertTrue(sent.isEmpty());
    }

    @Test
    void failedDecoratorAndFailedSlotFactoryDiscardTheWholeMount() {
        var host = combined(id("duplex_bus"), DUPLEX, BOTH);
        assembler.register(host.hatchId(), new UiBlueprint(Map.of(), null, panel -> {
            panel.add(new AbsoluteLayer(LARGE, false));
            throw new IllegalStateException("failed decoration");
        }));
        assertEquals(DEFAULT, open(host).panel().bounds());
        assembler.register(host.hatchId(), UiBlueprint.DEFAULT);
        var views = new Views(44);
        var original = List.copyOf(views.slots);
        var mounted = assembler.assemble(host, 400, 300, candidate -> {
            if (candidate.panel().bounds().equals(LARGE)) {
                views.layout.publish(views.slots, candidate.positions(), (index, p) -> {
                    if (index == 40) {
                        throw new IllegalArgumentException("candidate slot factory failed");
                    }
                    return views.create(index, p);
                });
            } else {
                assertEquals(original, views.slots);
                assertFalse(views.layout.mapped());
                views.publish(candidate);
            }
        });
        assertEquals(DEFAULT, mounted.panel().bounds());
        assertFalse(views.layout.active(40));
    }

    @Test
    void reloadAndRemovalRebuildTheSamePlayerAndMachineViews() {
        var host = combined(id("duplex_bus"), DUPLEX, BOTH);
        var views = new Views(44);
        var first = assembler.assemble(host, 400, 300, views::publish);
        assertTrue(views.layout.active(40));
        assertEquals(30, views.slots.get(44).x);
        loader.reload(Map.of(host.hatchId(), "{\"layout\":\"tabs\",\"window\":{\"width\":240,\"height\":208}}"));
        assertNotEquals(first.generation(), loader.generation());
        var next = assembler.assemble(host, 400, 300, views::publish);
        assertEquals(-10000, views.slots.get(40).x);
        assertFalse(views.layout.active(40));
        click(next, 44, -12);
        views.publish(next);
        assertTrue(views.layout.active(40));
        assertFalse(views.layout.active(0));
        loader.onResourceManagerReload(ResourceManager.Empty.INSTANCE);
        assertNotEquals(next.generation(), loader.generation());
        var restored = assembler.assemble(host, 400, 300, views::publish);
        assertSame(first.plan(), restored.plan());
        assertEquals(DEFAULT, restored.panel().bounds());
        assertFalse(views.layout.active(40));
        assertTrue(views.layout.active(0));
        views.assertPlayer(44, 8, 84, 9);
        views.assertPlayer(71, 8, 142, 0);
        var saved = List.copyOf(views.slots);
        assertFalse(views.layout.publish(views.slots, restored.positions(), views::create));
        assertThrows(IllegalArgumentException.class, () -> views.layout.publish(views.slots, Map.of(80, new Position(1, 1)), views::create));
        assertEquals(saved, views.slots);
    }

    private static final class Views {

        private final PlayerInventorySlots.Layout layout = new PlayerInventorySlots.Layout();
        private final List<Slot> slots = new ArrayList<>();
        private final Container store = mock(Container.class);

        Views(int count) {
            for (int i = 0; i < count + 36; i++) {
                var slot = create(i < count ? i : (i - count + 9) % 36, new Position(0, 0));
                slot.index = i;
                slots.add(slot);
            }
        }

        Slot create(int index, Position point) {
            return new Slot(store, index, point.x(), point.y());
        }

        void publish(Screen screen) {
            layout.publish(slots, screen.positions(), this::create);
        }

        void assertPlayer(int index, int x, int y, int local) {
            var slot = slots.get(index);
            assertSame(store, slot.container);
            assertEquals(local, slot.getContainerSlot());
            assertEquals(index, slot.index);
            assertEquals(x, slot.x);
            assertEquals(y, slot.y);
        }
    }
}
