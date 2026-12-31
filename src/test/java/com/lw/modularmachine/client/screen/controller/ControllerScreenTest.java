package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.api.client.controller.ControllerClientEvents.GuiEvent;
import com.lw.modularmachine.api.client.gui.GuiRect;
import com.lw.modularmachine.api.client.gui.MachineGuiExtensions;
import com.lw.modularmachine.api.upgrade.UpgradeRatio.Display;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.client.controller.ControllerClientPublisher;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiClientBridge;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiInstaller;
import com.lw.modularmachine.machine.controller.ControllerBlueprintInventory;
import com.lw.modularmachine.machine.controller.script.ControllerScriptStateOwner;
import com.lw.modularmachine.machine.orientation.ControllerPlacementData;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.TestMenuTypes;
import com.lw.modularmachine.menu.controller.ControllerBlueprintMenu;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.menu.controller.MachineControllerMenu;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.menu.module.MenuModuleView;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusThread;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;
import com.lw.modularmachine.registry.MachineMenu;

import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.items.SlotItemHandler;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real container screen init, reload, modal routing and rendering, with a headless client and local menu replicas. */
class ControllerScreenTest {

    private static final ResourceLocation BLOCK = ResourceLocation.parse("addon:dedicated");
    private static final UiTemplateLoader LOADER = UiTemplateLoader.INSTANCE;
    private final Minecraft minecraft = mock(Minecraft.class, RETURNS_DEEP_STUBS);
    private final Font font = mock(Font.class);
    private final GuiGraphics graphics = mock(GuiGraphics.class);
    private final ControllerBlueprintInventory handler = mock(ControllerBlueprintInventory.class);
    private Inventory inventory;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static void set(Class<?> type, Object instance, String name, Object value) throws ReflectiveOperationException {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(instance, value);
    }

    @BeforeEach
    void client() throws ReflectiveOperationException {
        minecraft.level = mock(ClientLevel.class);
        minecraft.player = mock(LocalPlayer.class);
        set(Level.class, minecraft.level, "isClientSide", true);
        set(Minecraft.class, minecraft, "font", font);
        when(minecraft.level.dimension()).thenReturn(Level.OVERWORLD);
        when(minecraft.player.level()).thenReturn(minecraft.level);
        when(minecraft.isSameThread()).thenReturn(true);
        when(minecraft.getConnection()).thenReturn(null);
        when(font.plainSubstrByWidth(anyString(), anyInt())).thenAnswer(call -> call.getArgument(0));
        when(font.plainSubstrByWidth(anyString(), anyInt(), anyBoolean())).thenAnswer(call -> call.getArgument(0));
        when(graphics.pose()).thenReturn(new PoseStack());
        when(graphics.guiHeight()).thenReturn(300);
        when(graphics.guiWidth()).thenReturn(400);
        when(handler.getStackInSlot(0)).thenReturn(ItemStack.EMPTY);
        inventory = new Inventory(minecraft.player);
    }

    @AfterEach
    void clear() {
        LOADER.reload(Map.of());
    }

    private void blueprintMenu(ControllerBlueprintMenu menu, boolean factory) throws ReflectiveOperationException {
        // Use the production slot factories, including the final blueprint handler, without deferred menu registration.
        var backing = new ControllerBlueprintMenu(null, 1, inventory, mock(ControllerScriptStateOwner.class), handler, factory ? 112 : 8, factory ? 255 : 151, BLOCK) {

            @Override
            public boolean stillValid(Player player) {
                return true;
            }
        };
        set(AbstractContainerMenu.class, menu, "slots", backing.slots);
        when(menu.positionSlots(anyMap())).thenAnswer(call -> backing.positionSlots(call.getArgument(0)));
        when(menu.templateId()).thenReturn(backing.templateId());
        when(menu.getCarried()).thenReturn(ItemStack.EMPTY);
    }

    private MachineControllerScreen machine() throws ReflectiveOperationException {
        return machine("CONFIRMED");
    }

    private MachineControllerScreen machine(String structure) throws ReflectiveOperationException {
        var menu = mock(MachineControllerMenu.class);
        blueprintMenu(menu, false);
        var controller = mock(MachineControllerBlockEntity.class);
        when(controller.machineId()).thenReturn(BLOCK);
        when(menu.controller()).thenReturn(controller);
        when(menu.guiCustomData()).thenReturn("{}");
        when(menu.status()).thenReturn(new MachinePayloads.ControllerStatusPayload(MachinePayloads.PROTOCOL_VERSION, BlockPos.ZERO, BLOCK,
                1, structure, "NONE", "NORTH", 0, true, 0, 0, "RUNNING", "addon:test", "RUNNING", 5, 10, 4, 6, List.of()));
        return new MachineControllerScreen(menu, inventory, Component.empty());
    }

    @Test
    void controllerSnapshotsBelongToTheCurrentMenuAndWaitForTheLocalBinding() throws ReflectiveOperationException {
        var controller = mock(MachineControllerBlockEntity.class);
        when(controller.getLevel()).thenReturn(minecraft.level);
        when(controller.getBlockState()).thenReturn(Blocks.CHEST.defaultBlockState());
        when(controller.getBlockPos()).thenReturn(BlockPos.ZERO);
        when(controller.blueprintInventory()).thenReturn(handler);
        when(controller.schemaSupported()).thenReturn(true);
        when(minecraft.level.getBlockEntity(BlockPos.ZERO)).thenReturn(controller);
        when(controller.machineId()).thenReturn(ControllerPlacementData.UNBOUND_MACHINE);
        var menu = TestMenuTypes.construct(MachineMenu.CONTROLLER, () -> new MachineControllerMenu(3, inventory, controller));
        minecraft.player.containerMenu = menu;
        var unbound = snapshot(BlockPos.ZERO, ControllerPlacementData.UNBOUND_MACHINE, 1);
        menu.acceptStatus(unbound);
        assertSame(unbound, menu.status());
        menu.acceptStatus(snapshot(BlockPos.ZERO.above(), BLOCK, 2));
        assertSame(unbound, menu.status());

        var bound = snapshot(BlockPos.ZERO, BLOCK, 2);
        menu.acceptStatus(bound);
        assertNull(menu.status());
        when(controller.machineId()).thenReturn(BLOCK);
        assertSame(bound, menu.status());
        menu.acceptStatus(snapshot(BlockPos.ZERO, BLOCK, 1));
        assertSame(bound, menu.status());

        var next = TestMenuTypes.construct(MachineMenu.CONTROLLER, () -> new MachineControllerMenu(3, inventory, controller));
        minecraft.player.containerMenu = next;
        menu.acceptStatus(bound);
        assertNull(menu.status());
        assertNull(next.status());
        next.acceptStatus(bound);
        assertSame(bound, next.status());
        when(minecraft.level.getBlockEntity(BlockPos.ZERO)).thenReturn(null);
        assertNull(next.status());
    }

    private static MachinePayloads.ControllerStatusPayload snapshot(BlockPos position, ResourceLocation machine, long epoch) {
        return new MachinePayloads.ControllerStatusPayload(MachinePayloads.PROTOCOL_VERSION, position, machine, epoch,
                "CONFIRMED", "NONE", "NORTH", 0, true, 0, 0, "RUNNING", "addon:test", "RUNNING", 5, 10, 4, 6, List.of());
    }

    private static FactoryStatusThread row(int index) {
        var one = new Display(1, 0, 0);
        boolean running = index == 0;
        return new FactoryStatusThread("line_" + index, BLOCK, null, true, 0, index + 1, 1, false, 0, one, one, one,
                running ? "RUNNING" : "IDLE", "NONE", 1, new UUID(0, running ? 1 : 0), running ? "RUNNING" : "", running ? 5 : 0, running ? 10 : 0);
    }

    private FactoryControllerScreen factory() throws ReflectiveOperationException {
        var menu = mock(FactoryControllerMenu.class);
        blueprintMenu(menu, true);
        var factory = mock(FactoryControllerBlockEntity.class);
        when(factory.machineId()).thenReturn(BLOCK);
        when(menu.factory()).thenReturn(factory);
        when(menu.guiCustomData()).thenReturn("{}");
        var rows = IntStream.range(0, 8).mapToObj(ControllerScreenTest::row).toList();
        when(menu.status()).thenReturn(new MachinePayloads.FactoryStatusPayload(MachinePayloads.FACTORY_STATUS_VERSION, BlockPos.ZERO, BLOCK, 1,
                0, true, false, "PENDING", "NONE", 4, 6, ParallelCapacity.Allowance.SINGLE, rows.size(), rows));
        when(menu.threads()).thenReturn(rows);
        when(menu.thread(anyString())).thenAnswer(call -> rows.stream().filter(row -> row.threadId().equals(call.getArgument(0))).findFirst().orElse(null));
        return new FactoryControllerScreen(menu, inventory, Component.empty());
    }

    private static ParallelControllerPayloads.Status status(boolean editable) {
        return new ParallelControllerPayloads.Status(1, BlockPos.ZERO, new UUID(1, 2), 3, 100, 25, editable);
    }

    private ParallelControllerScreen parallel() throws ReflectiveOperationException {
        var menu = mock(ParallelControllerMenu.class);
        when(menu.templateId()).thenReturn(BLOCK);
        when(menu.status()).thenReturn(status(true));
        var slots = NonNullList.<Slot>create();
        PlayerInventorySlots.add(inventory, slots::add, 8, 84, 142);
        set(AbstractContainerMenu.class, menu, "slots", slots);
        var layout = new PlayerInventorySlots.Layout();
        when(menu.positionSlots(anyMap())).thenAnswer(call -> layout.publish(slots, call.getArgument(0), (i, p) -> fail()));
        when(menu.getCarried()).thenReturn(ItemStack.EMPTY);
        return new ParallelControllerScreen(menu, inventory, Component.empty());
    }

    private static void position(Slot slot, int x, int y) {
        assertEquals(x, slot.x);
        assertEquals(y, slot.y);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void dedicatedLayoutAndGenericFallbackKeepBlueprintHandlerAndPlayerBacking(boolean factory) throws Exception {
        var screen = factory ? factory() : machine();
        var generic = factory ? FactoryControllerMenu.DEFAULT_TEMPLATE : MachineControllerMenu.DEFAULT_TEMPLATE;
        int width = factory ? 280 : 176;
        int x = factory ? 112 : 8;
        var held = new ItemStack(Items.DIAMOND, 3);
        var blueprint = new ItemStack(Items.PAPER);
        inventory.setItem(0, held);
        when(handler.getStackInSlot(0)).thenReturn(blueprint);
        screen.init(minecraft, 400, 300);
        var menu = screen.getMenu();
        assertEquals(width, screen.getXSize());
        assertEquals(213, screen.getYSize());
        assertEquals(37, menu.slots.size());
        position(menu.slots.get(0), x, 131);
        position(menu.slots.get(27), x, 189);
        position(menu.slots.get(36), x + 143, 8);
        String json = """
                {"window":{"width":320,"height":250}, "rules":[
                {"id":"blueprint","x":295,"y":15,"width":18,"height":18},
                {"id":"player.inventory","x":119,"y":151,"width":162,"height":54},
                {"id":"player.hotbar","x":119,"y":210,"width":162,"height":18}]}
                """;
        LOADER.reload(Map.of(generic, json));
        screen.uiExclusionAreas();
        assertEquals(320, screen.getXSize());
        position(menu.slots.get(0), 120, 152);
        position(menu.slots.get(27), 120, 211);
        position(menu.slots.get(36), 296, 16);
        assertSame(blueprint, menu.slots.get(36).getItem());
        assertInstanceOf(SlotItemHandler.class, menu.slots.get(36));
        menu.slots.get(36).setChanged();
        verify(handler).markChanged();
        for (int i = 0; i < 36; i++) {
            assertEquals(i, menu.slots.get(i).index);
            assertEquals((i + 9) % 36, menu.slots.get(i).getContainerSlot());
        }
        LOADER.reload(Map.of(generic, json, BLOCK, json.replace("320", "344")));
        screen.containerTick();
        assertEquals(344, screen.getXSize());
        for (String invalid : List.of("{", json.replace("295", "119").replace("\"y\":15,", "\"y\":151,"), json.replace("295", "319"))) {
            LOADER.reload(Map.of(generic, json, BLOCK, invalid));
            screen.uiExclusionAreas();
            assertEquals(width, screen.getXSize());
            assertSame(menu, screen.getMenu());
            assertSame(held, menu.slots.get(27).getItem());
            assertSame(blueprint, menu.slots.get(36).getItem());
            assertEquals(36, menu.slots.get(36).index);
            position(menu.slots.get(36), x + 143, 8);
        }
    }

    @Test
    void kubeJsControllerReloadResolvesEachLayerIndependentlyAndKeepsTheBlueprint() throws Exception {
        KubeJSGuiInstaller.initialize();
        var screen = machine();
        var blueprint = new ItemStack(Items.PAPER);
        when(handler.getStackInSlot(0)).thenReturn(blueprint);
        screen.init(minecraft, 400, 300);
        var menu = screen.getMenu();
        try (var addon = MachineGuiExtensions.register(BLOCK, gui -> gui.window(260, 230)
                .region("blueprint", new GuiRect(206, 10, 18, 18)))) {
            KubeJSGuiClientBridge.reload(event -> {
                event.register("mmcece:machine_controller", gui -> gui.window(280, 250)
                        .region("player.inventory", 24, 150, 162, 54)
                        .regionWhen("player.hotbar", 24, 210, 162, 18, 9, s -> s.flag("controller.ready")));
                return true;
            });
            screen.uiExclusionAreas();
            assertEquals(280, screen.getXSize());
            position(menu.slots.get(36), 207, 11);
            position(menu.slots.get(27), 25, 211);
            KubeJSGuiClientBridge.reload(event -> {
                event.register("mmcece:machine_controller", gui -> gui.window(330, 250));
                event.register(BLOCK.toString(), gui -> gui.window(300, 250).region("blueprint", 250, 10, 18, 18));
                return true;
            });
            screen.containerTick();
            assertEquals(300, screen.getXSize());
            position(menu.slots.get(36), 251, 11);
            position(menu.slots.get(27), 8, 226);
            LOADER.reload(Map.of(MachineControllerMenu.DEFAULT_TEMPLATE, "{\"window\":{\"width\":310,\"height\":250}}"));
            screen.uiExclusionAreas();
            assertEquals(310, screen.getXSize());
            position(menu.slots.get(36), 251, 11);
            LOADER.reload(Map.of());
            KubeJSGuiClientBridge.reload(event -> true);
            screen.uiExclusionAreas();
            assertEquals(260, screen.getXSize());
            position(menu.slots.get(36), 207, 11);
        } finally {
            KubeJSGuiClientBridge.reload(event -> true);
        }
        screen.uiExclusionAreas();
        assertEquals(176, screen.getXSize());
        position(menu.slots.get(36), 151, 8);
        assertSame(menu, screen.getMenu());
        assertSame(blueprint, menu.slots.get(36).getItem());
    }

    @Test
    void controllerStatusAndDynamicBlueprintVisibilityUseTheSameReplica() throws Exception {
        var screen = machine();
        LOADER.reload(Map.of(BLOCK, """
                {"rules":[{"id":"blueprint","visible_when":{"op":"flag","key":"controller.ready"}}],
                 "elements":[{"kind":"text","id":"progress","text":"{controller.progress}/{controller.duration}",
                 "layer":"OVERLAY","x":180,"y":10,"width":40,"height":10,"floating":true,
                 "visible_when":{"op":"flag","key":"controller.formed"}}]}
                """));
        screen.init(minecraft, 400, 300);
        assertEquals("0.5", screen.binding("controller.ratio").text());
        assertEquals("addon:dedicated", screen.binding("controller.machine").text());
        assertEquals("4", screen.binding("controller.tick_micros").text());
        assertEquals(1, screen.uiExclusionAreas().size());
        var menu = screen.getMenu();
        var status = menu.status();
        when(menu.status()).thenReturn(null);
        screen.containerTick();
        assertFalse(menu.slots.get(36).isActive());
        assertTrue(screen.uiExclusionAreas().isEmpty());
        when(menu.status()).thenReturn(status);
        screen.containerTick();
        assertTrue(menu.slots.get(36).isActive());
        position(menu.slots.get(36), 151, 8);
    }

    @Test
    void numericWidgetsKeepLegacyOrderAndSubmitOnlyEditableDrafts() throws Exception {
        var screen = parallel();
        screen.init(minecraft, 400, 300);
        assertEquals(176, screen.getXSize());
        assertEquals(166, screen.getYSize());
        assertEquals(36, screen.getMenu().slots.size());
        position(screen.getMenu().slots.get(0), 8, 84);
        position(screen.getMenu().slots.get(27), 8, 142);
        assertEquals(7, screen.children().size());
        var field = (EditBox) screen.children().getFirst();
        assertEquals(112 + 73, field.getX());
        assertEquals(67 + 48, field.getY());
        assertEquals(95, field.getWidth());
        int[] columns = { 7, 72, 139 };
        int[] values = { 24, 26, 15, 35, 0, 100 };
        for (int i = 0; i < 6; i++) {
            var button = (Button) screen.children().get(i + 1);
            assertEquals(112 + columns[i / 2], button.getX());
            assertEquals(67 + (i % 2 == 0 ? 26 : 60), button.getY());
            assertEquals(30, button.getWidth());
            assertEquals(20, button.getHeight());
            button.onPress();
            verify(screen.getMenu()).requestValue(values[i]);
        }
        field.setFocused(true);
        field.setValue("47");
        assertTrue(screen.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0));
        verify(screen.getMenu()).requestValue(47);
        assertFalse(field.isFocused());
        assertEquals("", field.getValue());
        field.setValue("19");
        when(screen.getMenu().status()).thenReturn(status(false));
        screen.containerTick();
        assertEquals("", field.getValue());
        assertFalse(((Button) screen.children().get(1)).active);
        assertEquals("0.25", screen.binding("parallel.ratio").text());
    }

    @Test
    void parallelTemplateUsesGuardedActionsRestoresSlotsAndCancelsOldPress() throws Exception {
        var screen = parallel();
        var menu = screen.getMenu();
        var stack = new ItemStack(Items.APPLE);
        inventory.setItem(9, stack);
        String template = """
                {"window":{"width":230,"height":210},"rules":[
                  {"id":"player.inventory","x":24,"y":108,"width":162,"height":54},
                  {"id":"input","x":78,"y":50,"width":100,"height":12},
                  {"id":"plus_1","visible_when":{"op":"flag","key":"parallel.editable"}}],
                "elements":[{"kind":"button","id":"step","action":"parallel.delta_+10","text":"+10",
                 "layer":"FOREGROUND","x":190,"y":6,"width":30,"height":20}]}
                """;
        LOADER.reload(Map.of(ParallelControllerMenu.DEFAULT_TEMPLATE, template));
        screen.init(minecraft, 400, 300);
        assertEquals(230, screen.getXSize());
        position(menu.slots.getFirst(), 25, 109);
        assertEquals(85 + 78, ((EditBox) screen.children().getFirst()).getX());
        assertTrue(screen.mouseClicked(280, 55, 0));
        verify(menu).requestValue(35);
        when(menu.status()).thenReturn(status(false));
        assertTrue(screen.mouseClicked(280, 55, 0));
        verify(menu, times(1)).requestValue(anyInt());
        assertFalse(((Button) screen.children().get(2)).visible);
        LOADER.reload(Map.of(BLOCK, template.replace("parallel.delta_+10", "factory.toggle")));
        assertTrue(screen.mouseDragged(280, 55, 0, 1, 1));
        assertTrue(screen.mouseReleased(280, 55, 0));
        assertEquals(176, screen.getXSize());
        assertEquals(7, screen.children().size());
        position(menu.slots.getFirst(), 8, 84);
        assertSame(stack, menu.slots.getFirst().getItem());
        assertSame(menu, screen.getMenu());
    }

    @Test
    void factoryScrollbarUsesTheWholeDrawnTrackAndExcludesOutsidePixels() throws Exception {
        var screen = factory();
        screen.init(minecraft, 400, 300);
        int x = screen.getGuiLeft() + 8 + 86;
        int y = screen.getGuiTop() + 8;
        assertTrue(screen.mouseClicked(x, y + 196, 0));
        assertEquals("line_2", screen.binding("factory.thread.id").text());
        assertTrue(screen.mouseDragged(x + 12, y + 1, 0, 12, -195));
        assertEquals("line_2", screen.binding("factory.thread.id").text());
        assertTrue(screen.mouseDragged(x + 11, y, 0, -1, -1));
        assertEquals("line_0", screen.binding("factory.thread.id").text());
        assertTrue(screen.mouseDragged(x + 1, y + 197, 0, -10, 197));
        assertEquals("line_0", screen.binding("factory.thread.id").text());
        assertTrue(screen.mouseReleased(x + 1, y + 197, 0));
    }

    @Test
    void parallelDraftSurvivesRebuildAndDisabledInputLosesScreenFocus() throws Exception {
        var screen = parallel();
        screen.init(minecraft, 400, 300);
        var original = (EditBox) screen.children().getFirst();
        original.setValue("39");
        LOADER.reload(Map.of(ParallelControllerMenu.DEFAULT_TEMPLATE, """
                {"rules":[{"id":"input","x":75,"y":48,"width":95,"height":10}]}
                """));
        screen.containerTick();
        assertEquals(7, screen.children().size());
        var field = (EditBox) screen.children().getFirst();
        assertNotSame(original, field);
        assertEquals("39", field.getValue());
        assertEquals(screen.getGuiLeft() + 75, field.getX());
        screen.setFocused(field);
        assertTrue(field.isFocused());
        when(screen.getMenu().status()).thenReturn(status(false));
        screen.containerTick();
        assertFalse(field.active);
        assertFalse(field.isFocused());
        assertNull(screen.getFocused());
        verify(screen.getMenu(), never()).requestValue(anyInt());
    }

    @Test
    void factorySelectionScrollModalAndModuleAuthorizationSurviveReload() throws Exception {
        var screen = factory();
        var menu = screen.getMenu();
        var view = mock(MenuModuleView.class);
        when(menu.moduleView()).thenReturn(view);
        when(view.get("thread_editor.editable")).thenReturn(new UiBindingValue.BooleanValue(false));
        String template = """
                {"window":{"width":340,"height":240},"rules":[{"id":"threads","x":18,"y":10,"width":98,"height":197}],
                 "elements":[{"kind":"button","id":"toggle","action":"factory.toggle","text":"toggle",
                 "layer":"FOREGROUND","x":290,"y":6,"width":40,"height":20}]}
                """;
        LOADER.reload(Map.of(BLOCK, template));
        screen.init(minecraft, 400, 300);
        assertEquals("8", screen.binding("factory.thread_count").text());
        assertEquals("1", screen.binding("factory.running_count").text());
        assertEquals("line_0", screen.binding("factory.thread.id").text());
        assertTrue(screen.mouseScrolled(390, 288, 0, -1));
        assertEquals("line_1", screen.binding("factory.thread.id").text());
        assertTrue(screen.mouseClicked(325, 40, 0));
        verify(menu, never()).toggleThread(anyInt(), anyString());
        when(view.get("thread_editor.editable")).thenReturn(new UiBindingValue.BooleanValue(true));
        assertTrue(screen.mouseClicked(325, 40, 0));
        verify(menu).toggleThread(0, "line_1");
        assertTrue(screen.mouseClicked(51, 76, 0));
        assertEquals("line_2", screen.binding("factory.thread.id").text());
        assertEquals("3", screen.binding("factory.thread.parallel").text());
        assertEquals(1, screen.uiExclusionAreas().size());
        var bounds = screen.threadEditorBounds();
        assertEquals(268, bounds.width());
        assertEquals(201, bounds.height());
        ((EditBox) screen.children().getFirst()).setValue("iron");
        ((EditBox) screen.children().getLast()).setValue("45");
        LOADER.reload(Map.of());
        assertEquals(1, screen.uiExclusionAreas().size());
        assertEquals("iron", ((EditBox) screen.children().getFirst()).getValue());
        assertEquals("45", ((EditBox) screen.children().getLast()).getValue());
        assertTrue(screen.mouseScrolled(390, 288, 0, -1));
        assertTrue(screen.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0));
        assertTrue(screen.uiExclusionAreas().isEmpty());
        assertTrue(screen.children().isEmpty());
        assertEquals("line_2", screen.binding("factory.thread.id").text());
        assertSame(menu, screen.getMenu());
    }

    @Test
    void customProgressAndNineSliceRenderAndSubmitUsesTheNativeDraft() throws Exception {
        LOADER.reload(Map.of(BLOCK, """
                {"window":{"width":240,"height":200},
                 "style":{"background":{"texture":"addon:textures/gui/frame.png","u":0,"v":0,"width":18,"height":18,"border":3}},
                 "rules":[{"id":"title","visible_when":{"op":"flag","key":"parallel.editable"}}],
                 "elements":[{"kind":"progress","id":"load","x":5,"y":90,"width":80,"height":5,"direction":"LEFT_TO_RIGHT",
                    "binding":"parallel.ratio","color":4278256131,"layer":"FOREGROUND"},
                    {"kind":"button","id":"apply","text":"Apply","action":"parallel.submit","x":184,"y":48,"width":48,"height":16,"layer":"OVERLAY"}]}
                """));
        var screen = parallel();
        screen.init(minecraft, 400, 300);
        assertEquals(240, screen.getXSize());
        var field = (EditBox) screen.children().getFirst();
        field.setValue("73");
        assertTrue(screen.mouseClicked(268, 100, 0));
        verify(screen.getMenu()).requestValue(73);
        assertEquals("", field.getValue());
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS);
                var buffers = mockConstruction(Tesselator.class);
                var renderer = mockStatic(RenderSystem.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            renderer.when(RenderSystem::getShaderColor).thenReturn(new float[] { 1, 1, 1, 1 });
            screen.render(graphics, 5, 5, 0);
            verify(graphics).fill(0, 0, 20, 5, 0xFF010203);
            verify(graphics).drawString(font, Component.translatable("menu.mmcece.parallel.title"), 0, 0, 0xFFFFFF, true);
            LOADER.reload(Map.of());
            screen.render(graphics, 5, 5, 0);
            verify(graphics).blit(ResourceLocation.parse("mmcece:textures/gui/numeric_input.png"), 0, 0, 0, 0, 176, 166, 256, 256);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void realGuiEventRendersAndDispatchesOncePerTickOnBothScreens(boolean factory) throws Exception {
        var screen = factory ? factory() : machine("PENDING");
        BlockEntity entity = factory ? ((FactoryControllerMenu) screen.getMenu()).factory() : ((MachineControllerMenu) screen.getMenu()).controller();
        when(entity.getLevel()).thenReturn(minecraft.level);
        when(entity.getBlockPos()).thenReturn(BlockPos.ZERO);
        when(entity.getBlockState()).thenReturn(Blocks.STONE.defaultBlockState());
        when(minecraft.level.getBlockEntity(BlockPos.ZERO)).thenReturn(entity);
        var extra = mock(FormattedCharSequence.class);
        when(font.split(Component.literal("line from extraInfo"), 187)).thenReturn(List.of(extra));
        var calls = new AtomicInteger();
        var texture = ResourceLocation.parse("addon:textures/gui/test.png");
        Consumer<GuiEvent> listener = event -> {
            assertEquals(factory, event.getController().factory());
            event.addInfo("line from extraInfo");
            var ui = event.getUi();
            switch (calls.incrementAndGet()) {
                case 2 -> {
                    ui.text("FOREGROUND", 1, 1, 100, 12, "discard me");
                    ui.button("OVERLAY", 1, 1, 30, 12, "bad", "unknown.action");
                    return;
                }
                case 3 -> {
                    ui.text("OVERLAY", -1, 1, 100, 12, "outside");
                    return;
                }
                case 4 -> {
                    return;
                }
                default -> {}
            }
            ui.gradient("BACKGROUND", 10, 4, 17, 7, 0xFF000001, 0xFF000002);
            ui.texture("BEHIND_SLOTS", 14, 5, 12, 8, texture.toString(), 2, 3);
            ui.text("FOREGROUND", 12, 18, 120, 10, factory ? "threads {factory.thread_count}" : "progress {controller.progress}");
            ui.progress("FOREGROUND", 12, 32, 80, 5, factory ? "factory.thread.ratio" : "controller.ratio", "LEFT_TO_RIGHT", 0xFF010203);
            ui.button("OVERLAY", 115, 64, 45, 16, "info", "controller.toggle_info");
            ui.tooltip("OVERLAY", 115, 64, 45, 16, "hover");
        };
        // RenderSystem normally allocates a native LWJGL buffer during class initialization.
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS);
                var buffers = mockConstruction(Tesselator.class);
                var renderer = mockStatic(RenderSystem.class)) {
            renderer.when(RenderSystem::getShaderColor).thenReturn(new float[] { 1, 1, 1, 1 });
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            var shutdown = NeoForge.EVENT_BUS.getClass().getDeclaredField("shutdown");
            shutdown.setAccessible(true);
            boolean stopped = shutdown.getBoolean(NeoForge.EVENT_BUS);
            NeoForge.EVENT_BUS.addListener(GuiEvent.class, listener);
            NeoForge.EVENT_BUS.start();
            try {
                screen.init(minecraft, 400, 300);
                assertEquals(1, calls.get());
                int x = screen.getGuiLeft() + 120;
                int y = screen.getGuiTop() + 68;
                screen.render(graphics, x, y, 0);
                var legacy = ResourceLocation.parse("mmcece:textures/gui/" + (factory ? "guifactory" : "guicontroller_large") + ".png");
                var order = inOrder(graphics);
                order.verify(graphics).blit(legacy, 0, 0, 0, 0, factory ? 280 : 176, 213, factory ? 280 : 256, factory ? 213 : 256);
                order.verify(graphics).fillGradient(0, 0, 17, 7, 0xFF000001, 0xFF000002);
                order.verify(graphics).blit(texture, 0, 0, 2, 3, 12, 8, 256, 256);
                order.verify(graphics).drawString(eq(font), same(extra), anyInt(), anyInt(), eq(0xFFFFFF), eq(true));
                order.verify(graphics).drawString(font, Component.literal(factory ? "threads 8" : "progress 5"), 0, 0, 0xFFFFFFFF, true);
                order.verify(graphics).fill(0, 0, 40, 5, 0xFF010203);
                order.verify(graphics).renderComponentTooltip(font, List.of(Component.literal("hover")), x, y);
                assertTrue(screen.mouseClicked(x, y, 0));
                clearInvocations(graphics);
                screen.render(graphics, x, y, 0);
                verify(graphics, never()).drawString(eq(font), same(extra), anyInt(), anyInt(), anyInt(), anyBoolean());
                assertTrue(screen.mouseReleased(x, y, 0));
                LOADER.reload(Map.of());
                assertTrue(screen.mouseClicked(x, y, 0));
                assertEquals(1, calls.get());
                for (int tick = 2; tick <= 4; tick++) {
                    screen.containerTick();
                    clearInvocations(graphics);
                    screen.render(graphics, x, y, 0);
                    assertEquals(tick, calls.get());
                    verify(graphics).drawString(eq(font), same(extra), anyInt(), anyInt(), eq(0xFFFFFF), eq(true));
                    verify(graphics, never()).renderComponentTooltip(eq(font), anyList(), anyInt(), anyInt());
                    verify(graphics, never()).drawString(eq(font), eq("info"), anyInt(), anyInt(), anyInt(), anyBoolean());
                    verify(graphics, never()).drawString(eq(font), eq(Component.literal("discard me")), anyInt(), anyInt(), anyInt(), anyBoolean());
                }
                assertTrue(screen.mouseReleased(x, y, 0));
                screen.containerTick();
                clearInvocations(graphics);
                screen.render(graphics, x, y, 0);
                verify(graphics).renderComponentTooltip(font, List.of(Component.literal("hover")), x, y);
                when(entity.isRemoved()).thenReturn(true);
                screen.containerTick();
                clearInvocations(graphics);
                screen.render(graphics, x, y, 0);
                verify(graphics, never()).renderComponentTooltip(eq(font), anyList(), anyInt(), anyInt());
                verify(graphics, never()).drawString(eq(font), same(extra), anyInt(), anyInt(), anyInt(), anyBoolean());
                assertEquals(5, calls.get());
                screen.removed();
                assertTrue(screen.uiExclusionAreas().isEmpty());
            } finally {
                NeoForge.EVENT_BUS.unregister(listener);
                shutdown.setBoolean(NeoForge.EVENT_BUS, stopped);
                minecraft.level = null;
                ControllerClientPublisher.invalidate();
            }
        }
    }

    @Test
    void editorOwnsKeyboardAndDragUntilReloadOrOutsideClose() throws Exception {
        var screen = factory();
        screen.init(minecraft, 400, 300);
        int x = screen.getGuiLeft() + 10;
        int y = screen.getGuiTop() + 44;
        assertTrue(screen.mouseClicked(x, y, 0));
        assertTrue(screen.mouseReleased(x, y, 0));
        assertTrue(screen.keyPressed(GLFW.GLFW_KEY_TAB, 0, 0));
        var search = (EditBox) screen.children().getFirst();
        assertTrue(search.isFocused());
        assertTrue(screen.charTyped('q', 0));
        assertTrue(screen.keyReleased(GLFW.GLFW_KEY_Q, 0, 0));
        assertEquals("q", search.getValue());
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS); var keys = mockStatic(Screen.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            assertTrue(screen.mouseClicked(search.getX() + 5, search.getY() + 5, 0));
        }
        LOADER.reload(Map.of());
        assertTrue(screen.mouseDragged(391, 291, 0, 300, 170));
        assertTrue(screen.mouseReleased(391, 291, 0));
        assertFalse(search.isFocused());
        assertNotSame(search, screen.children().getFirst());
        assertEquals("q", ((EditBox) screen.children().getFirst()).getValue());
        assertTrue(screen.keyPressed(GLFW.GLFW_KEY_TAB, 0, 0));
        assertTrue(screen.keyPressed(GLFW.GLFW_KEY_TAB, 0, 0));
        var parallel = (EditBox) screen.children().getLast();
        assertTrue(parallel.isFocused());
        parallel.setValue("37");
        assertTrue(screen.keyPressed(GLFW.GLFW_KEY_KP_ENTER, 0, 0));
        verify(screen.getMenu()).sendThreadAction("line_1", MachinePayloads.FactoryAction.SET_PARALLEL_LIMIT, null, 37);
        assertTrue(screen.mouseClicked(398, 299, 0));
        assertNull(screen.threadEditorBounds());
        assertFalse(parallel.isFocused());
        assertTrue(screen.mouseDragged(x, y, 0, -300, -200));
        assertTrue(screen.mouseReleased(x, y, 0));
        assertNull(screen.threadEditorBounds());
        assertTrue(screen.children().isEmpty());
    }
}
