package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.api.client.gui.GuiRect;
import com.lw.modularmachine.api.client.gui.MachineGuiExtensions;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiClientBridge;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiInstaller;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.network.gui.MenuModuleNetwork;
import com.lw.modularmachine.network.gui.MenuModulePayloads.MenuOpenData;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleStateUpdate;

import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Headless vanilla screen lifecycle, with test menus instead of registered addon blocks. */
class HatchScreenReloadTest {

    private static final UiTemplateLoader LOADER = UiTemplateLoader.INSTANCE;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @AfterEach
    void clear() {
        LOADER.reload(Map.of());
    }

    @Test
    void kubeJsMixedHatchRebuildRestoresPhysicalStoresOnReplacementFailureAndRemoval() {
        var id = ResourceLocation.parse("mmcece_testaddon:mixed_hatch");
        var definition = HatchBuilder.create("mixed_hatch").itemInput("items", HatchTier.ITEMS.get(2))
                .fluidInput("water", HatchTier.FLUIDS.get(2)).build();
        var schema = HatchItemSlots.create(definition, Map.of("items", new HatchItemSlots.Size(6, 6)));
        var menu = mock(MachineHatchMenu.class);
        when(menu.hatchId()).thenReturn(id);
        when(menu.definition()).thenReturn(definition);
        when(menu.combinedSlots()).thenReturn(schema);
        when(menu.slotPlan()).thenReturn(schema.plan());
        when(menu.moduleView()).thenReturn(HatchMenuModules.view(schema.plan(), definition));
        var inventory = new Inventory(null);
        var machine = new SimpleContainer(6);
        var result = new ItemStack(Items.IRON_INGOT, 3);
        var held = new ItemStack(Items.DIAMOND, 5);
        machine.setItem(4, result);
        inventory.setItem(0, held);
        var slots = new ArrayList<Slot>();
        for (int i = 0; i < 6; i++) {
            slots.add(new Slot(machine, i, -10000, -10000));
        }
        PlayerInventorySlots.add(inventory, slots::add, 8, 84, 142);
        var layout = new PlayerInventorySlots.Layout();
        when(menu.positionSlots(anyMap())).thenAnswer(call -> layout.publish(slots, call.getArgument(0),
                (index, pos) -> new Slot(machine, index, pos.x(), pos.y())));
        KubeJSGuiInstaller.initialize();
        var screen = new MachineHatchScreen(menu, inventory, Component.empty());
        screen.init(mock(Minecraft.class, RETURNS_DEEP_STUBS), 400, 300);
        var original = slots.get(4);
        try (var addon = MachineGuiExtensions.register(id, gui -> gui.window(226, 210)
                .region("items", new GuiRect(10, 10, 90, 54), 3, true)
                .region("water", new GuiRect(114, 10, 20, 60)))) {
            KubeJSGuiClientBridge.reload(event -> {
                event.register(id.toString(), gui -> gui.window(240, 210).layout("absolute")
                        .region("items", 18, 10, 90, 54, 4, true)
                        .region("player.inventory", 18, 80, 126, 90, 6, true)
                        .region("player.hotbar", 28, 178, 162, 18, 9, true));
                return true;
            });
            screen.uiExclusionAreas();
            assertEquals(240, screen.getXSize());
            assertEquals(19, slots.get(4).x);
            assertEquals(29, slots.get(4).y);
            assertEquals(99, slots.get(12).y);
            assertEquals(29, slots.get(33).x);
            assertSame(held, slots.get(33).getItem());
            KubeJSGuiClientBridge.reload(event -> {
                event.register(id.toString(), gui -> gui.window(250, 220).region("items", 20, 10, 90, 54, 3, false));
                return true;
            });
            screen.uiExclusionAreas();
            assertEquals(250, screen.getXSize());
            assertFalse(layout.active(4));
            assertSame(result, slots.get(4).getItem());
            KubeJSGuiClientBridge.reload(event -> {
                event.register(id.toString(), gui -> gui.window(270, 230));
                throw new IllegalArgumentException("load failed");
            });
            screen.uiExclusionAreas();
            assertEquals(226, screen.getXSize());
            assertTrue(layout.active(4));
            assertEquals(29, slots.get(4).x);
            assertSame(result, slots.get(4).getItem());
        } finally {
            KubeJSGuiClientBridge.reload(event -> true);
        }
        screen.uiExclusionAreas();
        assertSame(menu, screen.getMenu());
        assertEquals(176, screen.getXSize());
        assertEquals(original.x, slots.get(4).x);
        assertEquals(original.y, slots.get(4).y);
        assertSame(result, slots.get(4).getItem());
        assertSame(held, slots.get(33).getItem());
    }

    @Test
    void itemScreenRebuildsOnTheSameMenuAndRestoresBothInventories() throws IOException {
        var id = ResourceLocation.parse("mmcece_testaddon:duplex_bus");
        try (var input = getClass().getResourceAsStream("/assets/mmcece_testaddon/mmce_ui/duplex_bus.json")) {
            LOADER.reload(Map.of(id, new String(input.readAllBytes(), StandardCharsets.UTF_8)));
        }
        var definition = HatchBuilder.create("fixture").itemInput("in", HatchTier.ITEMS.getFirst())
                .itemOutput("out", HatchTier.ITEMS.getFirst()).build();
        var schema = HatchItemSlots.create(definition, Map.of("in", new HatchItemSlots.Size(1, 1), "out", new HatchItemSlots.Size(1, 0)));
        var menu = mock(MachineHatchMenu.class);
        when(menu.hatchId()).thenReturn(id);
        when(menu.definition()).thenReturn(definition);
        when(menu.combinedSlots()).thenReturn(schema);
        when(menu.slotPlan()).thenReturn(schema.plan());
        when(menu.moduleView()).thenReturn(HatchMenuModules.view(schema.plan(), definition));
        var inventory = new Inventory(null);
        when(menu.hatchPosition()).thenReturn(BlockPos.ZERO);
        var machine = new SimpleContainer(2);
        var result = new ItemStack(Items.IRON_INGOT, 3);
        machine.setItem(1, result);
        var held = new ItemStack(Items.DIAMOND, 5);
        inventory.setItem(0, held);
        var slots = new ArrayList<Slot>();
        slots.add(new Slot(machine, 0, -10000, -10000));
        slots.add(new Slot(machine, 1, -10000, -10000));
        PlayerInventorySlots.add(inventory, slots::add, 8, 84, 142);
        var layout = new PlayerInventorySlots.Layout();
        when(menu.positionSlots(anyMap())).thenAnswer(call -> layout.publish(slots, call.getArgument(0),
                (index, pos) -> new Slot(machine, index, pos.x(), pos.y())));
        var screen = new MachineHatchScreen(menu, inventory, Component.empty());
        var minecraft = mock(Minecraft.class, RETURNS_DEEP_STUBS);
        screen.init(minecraft, 400, 300);
        assertEquals(220, screen.getXSize());
        assertEquals(200, screen.getYSize());
        assertEquals(90, screen.getGuiLeft());
        assertEquals(50, screen.getGuiTop());
        assertEquals(119, slots.get(1).x);
        assertEquals(30, slots.get(29).x);
        assertEquals(2, screen.autoIoExclusionAreas().size());
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            assertTrue(screen.mouseClicked(75, 58, 0));
            assertTrue(screen.isAutoIoPanelOpen());
            LOADER.reload(Map.of());
            assertEquals(5, screen.autoIoExclusionAreas().size());
            assertTrue(screen.mouseReleased(75, 58, 0));
            assertTrue(screen.isAutoIoPanelOpen());
            click(screen, 190, 66);
            assertTrue(screen.isAutoIoPanelOpen());
            // Only the top of the second tab is clear of the panel retained across reload.
            click(screen, 156, 48);
        }
        assertFalse(screen.isAutoIoPanelOpen());
        assertEquals(4, screen.autoIoExclusionAreas().size());
        assertSame(menu, screen.getMenu());
        assertEquals(176, screen.getXSize());
        assertEquals(166, screen.getYSize());
        assertEquals(112, screen.getGuiLeft());
        assertEquals(67, screen.getGuiTop());
        assertEquals(-10000, slots.get(1).x);
        assertEquals(8, slots.get(29).x);
        assertEquals(142, slots.get(29).y);
        assertSame(held, slots.get(29).getItem());
        click(screen, 156, 48);
        assertEquals(-10000, slots.get(0).x);
        assertTrue(layout.active(1));
        assertSame(result, slots.get(1).getItem());
    }

    private static MachineHatchScreen combinedScreen(Minecraft minecraft, HatchDefinition definition, Map<String, HatchItemSlots.Size> sizes) {
        var schema = HatchItemSlots.create(definition, sizes);
        var menu = mock(MachineHatchMenu.class);
        when(menu.hatchId()).thenReturn(ResourceLocation.parse("mmcece_testaddon:" + definition.id()));
        when(menu.definition()).thenReturn(definition);
        when(menu.combinedSlots()).thenReturn(schema);
        when(menu.slotPlan()).thenReturn(schema.plan());
        when(menu.hatchPosition()).thenReturn(BlockPos.ZERO);
        var view = HatchMenuModules.view(schema.plan(), definition);
        when(menu.moduleView()).thenReturn(view);
        view.accept(new MenuOpenData(1, SESSION, 1, view.descriptors(), schema.plan()));
        var screen = new MachineHatchScreen(menu, new Inventory(null), Component.empty());
        screen.init(minecraft, 400, 300);
        return screen;
    }

    private static final UUID SESSION = UUID.randomUUID();

    private static void click(MachineHatchScreen screen, int x, int y) {
        assertTrue(screen.mouseClicked(x, y, 0));
        assertTrue(screen.mouseReleased(x, y, 0));
    }

    private static void faces(MachineHatchScreen screen, int index, int mask, boolean editable) {
        var bytes = HatchMenuModules.AUTO_IO.encodeState(new HatchMenuModules.Faces(mask, editable));
        screen.getMenu().moduleView().accept(new ModuleStateUpdate(1, SESSION, 1, index, 1, true, bytes));
    }

    @Test
    void fourChannelHatchUsesOneVanillaGroupButtonAcrossTabs() {
        var definition = HatchBuilder.create("quad_input_hatch")
                .energyInput("energy", HatchTier.ENERGY.get(2))
                .fluidInput("fluid", HatchTier.FLUIDS.get(2))
                .itemInput("items", HatchTier.ITEMS.get(2))
                .chemicalInput("chemical", HatchTier.CHEMICALS.get(2))
                .build();
        var minecraft = mock(Minecraft.class, RETURNS_DEEP_STUBS);
        minecraft.player = mock(LocalPlayer.class);
        minecraft.gameMode = mock(MultiPlayerGameMode.class);
        var screen = combinedScreen(minecraft, definition, Map.of("items", new HatchItemSlots.Size(6, 6)));
        var view = screen.getMenu().moduleView();
        int index = view.descriptors().getLast().moduleIndex();
        assertEquals(HatchMenuModules.INPUT_GROUP, view.descriptors().getLast().instanceId());
        var group = assertInstanceOf(Button.class, screen.children().getFirst());
        assertEquals(Component.translatable("menu.mmcece.group.open"), group.getMessage());
        assertEquals(2, screen.children().size());
        assertFalse(group.active);
        try (var network = mockStatic(MenuModuleNetwork.class)) {
            click(screen, 290, 75);
            var bytes = HatchMenuModules.GROUP.encodeState(new HatchMenuModules.Group(-1));
            view.accept(new ModuleStateUpdate(1, SESSION, 1, index, 1, true, bytes));
            click(screen, 182, 55);
            assertSame(group, screen.children().getFirst());
            assertTrue(group.active);
            assertEquals(Component.translatable("menu.mmcece.group.open"), group.getMessage());
            assertTrue(screen.mouseClicked(290, 75, 1));
            assertTrue(screen.mouseReleased(290, 75, 1));
            network.verifyNoInteractions();
            click(screen, 290, 75);
            network.verify(() -> MenuModuleNetwork.send(view, index, HatchMenuModules.ACTIVATE, new byte[0]));
            when(minecraft.player.isSpectator()).thenReturn(true);
            click(screen, 290, 75);
            assertFalse(group.active);
            network.verifyNoMoreInteractions();
            verifyNoInteractions(minecraft.gameMode);
        }
    }

    @Test
    void sharedPanelTargetsTheSelectedModuleAndKeepsItAcrossReload() {
        var definition = HatchBuilder.create("triple").itemInput("ore", HatchTier.ITEMS.getFirst())
                .fluidOutput("water", HatchTier.FLUIDS.getFirst()).chemicalInput("gas", HatchTier.CHEMICALS.getFirst(), 2).build();
        var minecraft = mock(Minecraft.class, RETURNS_DEEP_STUBS);
        minecraft.player = mock(LocalPlayer.class);
        minecraft.gameMode = mock(MultiPlayerGameMode.class);
        var screen = combinedScreen(minecraft, definition, Map.of("ore", new HatchItemSlots.Size(1, 1)));
        var menu = screen.getMenu();
        var view = menu.moduleView();
        assertEquals(List.of("io_ore", "gauge_water", "io_water", "gauge_gas", "io_gas", "gauge_gas_2", "input_group"),
                view.descriptors().stream().map(module -> module.instanceId()).toList());
        var enabled = HatchMenuModules.AUTO_IO.encodeAction(0, new HatchMenuModules.SetFace(Direction.UP, true));
        var disabled = HatchMenuModules.AUTO_IO.encodeAction(0, new HatchMenuModules.SetFace(Direction.UP, false));
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS); var network = mockStatic(MenuModuleNetwork.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            assertEquals(176, screen.getXSize());
            assertEquals(166, screen.getYSize());
            var areas = screen.autoIoExclusionAreas();
            assertEquals(5, areas.size());
            assertTrue(areas.stream().anyMatch(area -> area.getWidth() == 40 && area.getHeight() == 20 && area.getX() == 288));
            click(screen, 96, 74);
            assertTrue(screen.isAutoIoPanelOpen());
            assertTrue(UiBindingPredicate.flag("auto_io.open").test(screen.bindings()));
            assertEquals(6, screen.autoIoExclusionAreas().size());
            click(screen, 168, 128);
            network.verifyNoInteractions();
            faces(screen, 0, 0, true);
            faces(screen, 2, 1 << Direction.UP.get3DDataValue(), true);
            faces(screen, 4, 0, false);
            click(screen, 168, 128);
            network.verify(() -> MenuModuleNetwork.send(view, 0, 0, enabled));
            click(screen, 168, 104);
            LOADER.reload(Map.of());
            click(screen, 168, 128);
            network.verify(() -> MenuModuleNetwork.send(view, 2, 0, disabled));
            click(screen, 202, 104);
            click(screen, 168, 128);
            faces(screen, 4, 0, true);
            when(minecraft.player.isSpectator()).thenReturn(true);
            click(screen, 168, 128);
            when(minecraft.player.isSpectator()).thenReturn(false);
            click(screen, 168, 128);
            network.verify(() -> MenuModuleNetwork.send(view, 4, 0, enabled));
            network.verifyNoMoreInteractions();
            verify(menu, never()).inputHatch();
            verify(menu, never()).autoIoMask();
            verifyNoInteractions(minecraft.gameMode);
            click(screen, 212, 83);
            assertTrue(screen.isAutoIoPanelOpen());
            assertTrue(screen.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0));
            assertFalse(screen.isAutoIoPanelOpen());
        }
    }

    @Test
    void duplicateChannelsPageByDeclarationAndSkipExtraTanksAndEnergy() {
        var tier = HatchTier.FLUIDS.getFirst();
        var definition = HatchBuilder.create("paged").fluidInput("water", tier, 3).energyInput("energy", HatchTier.ENERGY.getFirst())
                .fluidInput("steam", tier).fluidOutput("other", tier).fluidOutput("waste", tier).build();
        var minecraft = mock(Minecraft.class, RETURNS_DEEP_STUBS);
        minecraft.player = mock(LocalPlayer.class);
        minecraft.gameMode = mock(MultiPlayerGameMode.class);
        LOADER.reload(Map.of(ResourceLocation.parse("mmcece_testaddon:paged"), """
                {"elements":[{"kind":"button","id":"settings","action":"auto_io.open","text":"IO","x":64,"y":10,"width":30,"height":16,"layer":"FOREGROUND"}]}
                """));
        var screen = combinedScreen(minecraft, definition, Map.of());
        var view = screen.getMenu().moduleView();
        var enabled = HatchMenuModules.AUTO_IO.encodeAction(0, new HatchMenuModules.SetFace(Direction.UP, true));
        faces(screen, 1, 0, true);
        faces(screen, 6, 0, true);
        faces(screen, 10, 0, true);
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS); var network = mockStatic(MenuModuleNetwork.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            click(screen, 185, 78);
            assertTrue(screen.isAutoIoPanelOpen());
            click(screen, 185, 104);
            click(screen, 185, 128);
            network.verify(() -> MenuModuleNetwork.send(view, 6, 0, enabled));
            click(screen, 245, 104);
            click(screen, 185, 128);
            network.verify(() -> MenuModuleNetwork.send(view, 10, 0, enabled));
            click(screen, 123, 102);
            click(screen, 185, 128);
            network.verify(() -> MenuModuleNetwork.send(view, 1, 0, enabled));
            network.verifyNoMoreInteractions();
            click(screen, 30, 30);
            assertFalse(screen.isAutoIoPanelOpen());
        }
    }

    @Test
    void energyOnlyHasNoSettingsOrGroup() {
        var definition = HatchBuilder.create("power").energyInput("source", HatchTier.ENERGY.getFirst())
                .energyOutput("sink", HatchTier.ENERGY.getFirst()).build();
        var screen = combinedScreen(mock(Minecraft.class, RETURNS_DEEP_STUBS), definition, Map.of());
        assertEquals(2, screen.autoIoExclusionAreas().size());
        assertTrue(screen.autoIoExclusionAreas().stream().allMatch(area -> area.getWidth() == 24 && area.getY() == 43));
        assertTrue(screen.children().isEmpty());
    }

    @Test
    void resourceScreenReportsGroupSettingsAndOpenPanelWithoutLeakingOldAreas() {
        var id = ResourceLocation.parse("mmcece_testaddon:fluid");
        LOADER.reload(Map.of(id, """
                {"window":{"width":220,"height":200},"elements":[
                    {"kind":"button","id":"settings","action":"auto_io.open","text":"IO","x":64,"y":10,"width":30,"height":16,"layer":"FOREGROUND"}]}
                """));
        var hatch = mock(MachineHatchBlockEntity.class);
        when(hatch.definition()).thenReturn(HatchBuilder.create("fixture").fluidInput("main", HatchTier.FLUIDS.getFirst()).build());
        var menu = mock(MachineResourceMenu.class);
        when(menu.hatch()).thenReturn(hatch);
        when(menu.hatchId()).thenReturn(id);
        when(menu.canConfigureAutoIo()).thenReturn(true);
        when(menu.canGroupInput()).thenReturn(true);
        when(menu.hatchPosition()).thenReturn(BlockPos.ZERO);
        var inventory = new Inventory(null);
        var slots = new ArrayList<Slot>();
        PlayerInventorySlots.add(inventory, slots::add, 8, 84, 142);
        var layout = new PlayerInventorySlots.Layout();
        when(menu.positionSlots(anyMap())).thenAnswer(call -> layout.publish(slots, call.getArgument(0), (index, position) -> fail()));
        var screen = new MachineResourceScreen(menu, inventory, Component.empty());
        screen.init(mock(Minecraft.class, RETURNS_DEEP_STUBS), 400, 300);
        assertEquals(220, screen.getXSize());
        assertEquals(118, slots.getFirst().y);
        var areas = screen.autoIoExclusionAreas();
        assertEquals(2, areas.size());
        assertTrue(areas.stream().anyMatch(area -> area.getX() == 310 && area.getWidth() == 40));
        assertTrue(areas.stream().anyMatch(area -> area.getX() == 70 && area.getWidth() == 20));
        assertTrue(screen.mouseClicked(315, 55, 1));
        assertTrue(screen.mouseReleased(315, 55, 1));
        assertTrue(screen.mouseClicked(155, 61, 0));
        assertTrue(screen.mouseReleased(155, 61, 0));
        assertTrue(screen.isAutoIoPanelOpen());
        assertEquals(3, screen.autoIoExclusionAreas().size());
        assertTrue(screen.mouseClicked(350, 220, 0));
        assertTrue(screen.mouseReleased(350, 220, 0));
        assertFalse(screen.isAutoIoPanelOpen());
        LOADER.reload(Map.of());
        var restored = screen.autoIoExclusionAreas();
        assertEquals(2, restored.size());
        assertTrue(restored.stream().anyMatch(area -> area.getX() == 288));
        assertTrue(restored.stream().anyMatch(area -> area.getX() == 92));
        assertEquals(84, slots.getFirst().y);
        assertEquals(176, screen.getXSize());
        assertEquals(2, screen.children().size());
        assertSame(menu, screen.getMenu());
    }

    @Test
    void autoIoRestoresTheNewGearAfterReloadAndConsumesTheClosingGesture() {
        var definition = HatchBuilder.create("two_fluids").fluidInput("water", HatchTier.FLUIDS.getFirst())
                .fluidOutput("steam", HatchTier.FLUIDS.getFirst()).build();
        var minecraft = mock(Minecraft.class, RETURNS_DEEP_STUBS);
        minecraft.player = mock(LocalPlayer.class);
        minecraft.gameMode = mock(MultiPlayerGameMode.class);
        var screen = combinedScreen(minecraft, definition, Map.of());
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            var oldGear = screen.children().getLast();
            click(screen, 96, 74);
            assertTrue(screen.mouseScrolled(150, 110, 0, -1));
            assertTrue(screen.keyReleased(GLFW.GLFW_KEY_E, 0, 0));
            assertTrue(screen.charTyped('e', 0));
            when(minecraft.getLastInputType().isKeyboard()).thenReturn(true);
            assertTrue(screen.mouseClicked(212, 83, 0));
            LOADER.reload(Map.of());
            assertTrue(screen.mouseDragged(395, 290, 0, 183, 207));
            assertTrue(screen.mouseReleased(395, 290, 0));
            assertTrue(screen.isAutoIoPanelOpen());
            assertNull(screen.getFocused());
            var newGear = screen.children().getLast();
            assertNotSame(oldGear, newGear);
            assertTrue(screen.mouseClicked(96, 74, 0));
            assertFalse(screen.isAutoIoPanelOpen());
            assertSame(newGear, screen.getFocused());
            assertFalse(oldGear.isFocused());
            assertTrue(screen.mouseDragged(121, 152, 0, 25, 78));
            assertTrue(screen.mouseReleased(121, 152, 0));
            assertFalse(screen.isAutoIoPanelOpen());
            verifyNoInteractions(minecraft.gameMode);
        }
    }
}
