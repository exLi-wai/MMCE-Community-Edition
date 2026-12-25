package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.api.client.gui.GuiRect;
import com.lw.modularmachine.api.client.gui.MachineGuiExtensions;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiClientBridge;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiInstaller;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;

import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
        screen.init(mock(Minecraft.class, RETURNS_DEEP_STUBS), 400, 300);
        assertEquals(220, screen.getXSize());
        assertEquals(200, screen.getYSize());
        assertEquals(90, screen.getGuiLeft());
        assertEquals(50, screen.getGuiTop());
        assertEquals(119, slots.get(1).x);
        assertEquals(30, slots.get(29).x);
        assertEquals(2, screen.autoIoExclusionAreas().size());
        assertTrue(screen.mouseClicked(47, 58, 0));
        LOADER.reload(Map.of());
        assertEquals(1, screen.autoIoExclusionAreas().size());
        assertTrue(screen.mouseReleased(47, 58, 0));
        assertSame(menu, screen.getMenu());
        assertEquals(176, screen.getXSize());
        assertEquals(166, screen.getYSize());
        assertEquals(112, screen.getGuiLeft());
        assertEquals(67, screen.getGuiTop());
        assertEquals(-10000, slots.get(1).x);
        assertEquals(8, slots.get(29).x);
        assertEquals(142, slots.get(29).y);
        assertSame(held, slots.get(29).getItem());
        assertTrue(screen.mouseClicked(250, 75, 0));
        assertTrue(screen.mouseReleased(250, 75, 0));
        assertEquals(-10000, slots.get(0).x);
        assertTrue(layout.active(1));
        assertSame(result, slots.get(1).getItem());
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
}
