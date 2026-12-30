package com.lw.modularmachine.client.screen;

import com.lw.modularmachine.api.client.gui.GuiLayer;
import com.lw.modularmachine.api.client.gui.GuiRect;
import com.lw.modularmachine.api.client.gui.MachineGuiExtensions;
import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.client.screen.network.NetworkHatchScreen;
import com.lw.modularmachine.client.screen.network.PatternProviderScreen;
import com.lw.modularmachine.client.ui.NativeWidgetElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.UiRoot;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.integration.emi.MachineEmiPlugin;
import com.lw.modularmachine.integration.emi.recipe.EmiPreviewInput;
import com.lw.modularmachine.integration.emi.transfer.NetworkHatchEmiDragDropHandler;
import com.lw.modularmachine.integration.jei.MachineJeiPlugin;
import com.lw.modularmachine.integration.jei.transfer.NetworkHatchGhostIngredientHandler;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiClientBridge;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiInstaller;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchSpec;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.NetworkHatchSnapshot;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;
import com.lw.modularmachine.menu.network.NetworkScreenMenuFactory;
import com.lw.modularmachine.menu.network.PatternProviderMenu;
import com.lw.modularmachine.network.hatch.NetworkHatchPayloads;
import com.lw.modularmachine.network.hatch.NetworkHatchPayloads.Operation;
import com.lw.modularmachine.network.hatch.PatternProviderPayloads;
import com.lw.modularmachine.storage.TransactionalItemStackHandler;

import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.SlotItemHandler;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import dev.emi.emi.api.EmiExclusionArea;
import dev.emi.emi.api.EmiRegistry;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.Bounds;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.glfw.GLFW;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Exercise physical menu replicas and both viewer bridges without a game window. */
class NetworkScreenTest {

    private static final UiTemplateLoader LOADER = UiTemplateLoader.INSTANCE;
    private static final ResourceLocation BLOCK = ResourceLocation.parse("minecraft:stone");
    private static final UUID SESSION = new UUID(1, 2);
    private final Minecraft minecraft = mock(Minecraft.class, RETURNS_DEEP_STUBS);
    private final Font font = mock(Font.class);
    private final GuiGraphics graphics = mock(GuiGraphics.class);
    private Inventory inventory;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void client() throws ReflectiveOperationException {
        minecraft.level = mock(ClientLevel.class);
        minecraft.player = mock(LocalPlayer.class);
        minecraft.gameMode = mock(MultiPlayerGameMode.class);
        set(Level.class, minecraft.level, "isClientSide", true);
        when(minecraft.level.enabledFeatures()).thenReturn(FeatureFlags.DEFAULT_FLAGS);
        set(Minecraft.class, minecraft, "font", font);
        set(Minecraft.class, minecraft, "options", mock(Options.class, RETURNS_DEEP_STUBS));
        set(Options.class, minecraft.options, "keyPickItem", mock(KeyMapping.class));
        when(minecraft.options.touchscreen().get()).thenReturn(false);
        when(minecraft.player.level()).thenReturn(minecraft.level);
        when(minecraft.player.isAlive()).thenReturn(true);
        inventory = new Inventory(minecraft.player);
        when(minecraft.player.getInventory()).thenReturn(inventory);
        when(minecraft.isSameThread()).thenReturn(true);
        when(font.plainSubstrByWidth(anyString(), anyInt())).thenAnswer(call -> call.getArgument(0));
        when(font.plainSubstrByWidth(anyString(), anyInt(), anyBoolean())).thenAnswer(call -> call.getArgument(0));
        when(font.split(any(FormattedText.class), anyInt())).thenReturn(List.of(FormattedCharSequence.EMPTY));
        when(graphics.pose()).thenReturn(new PoseStack());
        when(graphics.guiHeight()).thenReturn(300);
        when(graphics.guiWidth()).thenReturn(400);
    }

    private static void set(Class<?> type, Object target, String name, Object value) throws ReflectiveOperationException {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @AfterEach
    void clear() {
        LOADER.reload(Map.of());
    }

    private void render(AuxiliaryScreen<?> screen, int x, int y) {
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS);
                var buffers = mockConstruction(Tesselator.class);
                var renderer = mockStatic(RenderSystem.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            renderer.when(RenderSystem::getShaderColor).thenReturn(new float[] { 1, 1, 1, 1 });
            screen.render(graphics, x, y, 0);
        }
    }

    private static void position(AbstractContainerMenu menu, int index, int x, int y) {
        var slot = menu.slots.get(index);
        assertEquals(index, slot.index);
        assertEquals(x, slot.x);
        assertEquals(y, slot.y);
        assertTrue(slot.isActive());
    }

    private static void playerSlots(AbstractContainerMenu menu, int start, int x, int y, int hotbarX, int hotbarY) {
        assertEquals(start + 36, menu.slots.size());
        for (int index = 0; index < 36; index++) {
            position(menu, start + index, (index < 27 ? x : hotbarX) + index % 9 * 18, index < 27 ? y + index / 9 * 18 : hotbarY);
            assertEquals((index + 9) % 36, menu.slots.get(start + index).getContainerSlot());
        }
    }

    private static boolean hasArea(AuxiliaryScreen<?> screen, int x, int y, int w, int h) {
        var expected = new UiBounds(screen.getGuiLeft() + x, screen.getGuiTop() + y, w, h);
        return screen.uiRoot.layout().stream().anyMatch(p -> p.bounds().equals(expected));
    }

    private static String binding(AuxiliaryScreen<?> screen, String key) {
        return screen.binding(key).text();
    }

    private static void click(AuxiliaryScreen<?> screen, int x, int y, int button) {
        x += screen.getGuiLeft();
        y += screen.getGuiTop();
        assertTrue(screen.mouseClicked(x, y, button));
        assertTrue(screen.mouseReleased(x, y, button));
    }

    private static final String HATCH = """
            {"window":{"width":260,"height":246},"layout":"absolute",
             "rules":[{"id":"network.ghost","x":50,"y":62,"width":162,"height":18,"visible_when":{"key":"network.online","op":"flag"}},
              {"id":"network.buffer","x":15,"y":92,"width":162,"height":18},
              {"id":"player.inventory","x":20,"y":140,"width":162,"height":54},
              {"id":"player.hotbar","x":28,"y":206,"width":162,"height":18}],
             "elements":[{"id":"side","kind":"text","layer":"OVERLAY","floating":true,"x":-40,"y":5,"width":38,"height":12,
                "text":"{network.mode}/{network.slot_count}/{network.configured_count}","visible_when":{"key":"network.editable","op":"flag"}},
              {"id":"clear","kind":"button","action":"network.clear_2","text":"X","layer":"FOREGROUND","x":225,"y":12,"width":22,"height":16},
              {"id":"edit","kind":"button","action":"network.amount_2","text":"#","layer":"FOREGROUND","x":225,"y":32,"width":22,"height":16},
              {"id":"mark","kind":"button","action":"network.mark_6","text":"+","layer":"FOREGROUND","x":225,"y":52,"width":22,"height":16}]}
            """;
    private static final String PROVIDER = """
            {"window":{"width":310,"height":260},
             "style":{"background":{"texture":"test:textures/plate.png","u":0,"v":0,"width":18,"height":18,"border":3}},
             "rules":[{"id":"pattern.slots","columns":6,"x":28,"y":30,"width":108,"height":108},
              {"id":"pattern.returns","x":196,"y":207,"width":18,"height":36,"columns":1,"visible_when":{"key":"pattern.filtered","op":"flag"}},
              {"id":"pattern.cache","x":225,"y":27,"width":69,"height":126},
              {"id":"pattern.fluid","x":235,"y":184,"width":18,"height":18},
              {"id":"player.inventory","x":17,"y":155,"width":162,"height":54},
              {"id":"player.hotbar","x":7,"y":220,"width":162,"height":18}],
             "elements":[{"id":"side","kind":"text","layer":"OVERLAY","floating":true,"x":-40,"y":5,"width":38,"height":12,
               "text":"{pattern.selected_slot}/{pattern.total_rows}","visible_when":{"key":"pattern.editable","op":"flag"}},
              {"id":"return","kind":"button","action":"pattern.return_all","text":"R","layer":"FOREGROUND","x":150,"y":33,"width":25,"height":16},
              {"id":"show","kind":"button","action":"pattern.select_all","text":"A","layer":"FOREGROUND","x":150,"y":53,"width":25,"height":16},
              {"id":"down","kind":"button","action":"pattern.scroll_down","text":"D","layer":"FOREGROUND","x":150,"y":73,"width":25,"height":16}]}
            """;

    private NetworkHatchScreen hatch(HatchKind kind) throws Exception {
        var block = mock(NetworkHatchBlockEntity.class, RETURNS_DEEP_STUBS);
        when(block.resources().kind()).thenReturn(kind);
        when(block.inputGroup().canGroupInput()).thenReturn(kind.isInput());
        when(block.getBlockState()).thenReturn(Blocks.STONE.defaultBlockState());
        when(block.getBlockPos()).thenReturn(BlockPos.ZERO);
        when(block.menuValid(minecraft.player)).thenReturn(true);
        var menu = spy(NetworkScreenMenuFactory.hatch(3, inventory, block));
        doNothing().when(menu).request(any(), anyInt(), anyInt());
        doNothing().when(menu).requestGhost(anyInt(), any(), any(), anyLong());
        assertEquals(BLOCK, menu.templateId());
        return open(new NetworkHatchScreen(menu, inventory, Component.literal("Network")));
    }

    private PatternProviderScreen provider() throws Exception {
        var block = mock(PatternProviderBlockEntity.class);
        when(block.getBlockState()).thenReturn(Blocks.STONE.defaultBlockState());
        when(block.getBlockPos()).thenReturn(BlockPos.ZERO);
        when(block.getLevel()).thenReturn(minecraft.level);
        when(minecraft.level.getBlockEntity(BlockPos.ZERO)).thenReturn(block);
        when(block.patternInventory()).thenReturn(new ItemStackHandler(36));
        when(block.independentItems()).thenReturn(new TransactionalItemStackHandler(2, () -> {}, () -> {}, () -> {}));
        when(block.canMutate()).thenReturn(true);
        when(minecraft.player.mayBuild()).thenReturn(true);
        when(minecraft.level.mayInteract(minecraft.player, BlockPos.ZERO)).thenReturn(true);
        var menu = spy(NetworkScreenMenuFactory.provider(3, inventory, block));
        doNothing().when(menu).request(any(), anyInt(), anyInt());
        assertEquals(BLOCK, menu.templateId());
        return open(new PatternProviderScreen(menu, inventory, Component.literal("Provider")));
    }

    private <S extends AuxiliaryScreen<?>> S open(S screen) {
        minecraft.screen = screen;
        minecraft.player.containerMenu = screen.getMenu();
        screen.init(minecraft, 400, 300);
        assertNotNull(screen.uiRoot);
        return screen;
    }

    private static NetworkHatchResource.Item item() {
        return new NetworkHatchResource.Item(new ItemStack(Items.IRON_INGOT));
    }

    private static void status(NetworkHatchScreen screen, int sequence, boolean editable, boolean active, long revision) {
        var menu = screen.getMenu();
        var kind = menu.hatch().resources().kind();
        var rows = IntStream.range(0, HatchSpec.networkRows(kind.isInput())).mapToObj(i -> i == 2 && kind == HatchKind.ITEM_INPUT ?
                new NetworkHatchSnapshot.Row(item(), 17, item(), 8) : new NetworkHatchSnapshot.Row(null, 0, null, 0)).toList();
        menu.acceptStatus(new NetworkHatchPayloads.Status(3, BlockPos.ZERO, SESSION, sequence, editable,
                new NetworkHatchSnapshot(kind.resource(), kind.isInput(), revision, active, true, rows)));
    }

    private static void status(PatternProviderScreen screen, int sequence, boolean editable, int selected) {
        var entries = List.of(new PatternProviderPayloads.Entry(item(), 26, 3, 1, true));
        screen.getMenu().acceptStatus(new PatternProviderPayloads.Status(3, BlockPos.ZERO, SESSION, sequence, editable,
                new PatternProviderPayloads.Snapshot(1, Collections.nCopies(36, 1L), selected, 1, 12, entries, null, 0, 8000)));
    }

    private static Bounds bounds(Rect2i rect) {
        return new Bounds(rect.getX(), rect.getY(), rect.getWidth(), rect.getHeight());
    }

    @ParameterizedTest
    @EnumSource(value = HatchKind.class, mode = EnumSource.Mode.EXCLUDE, names = { "ENERGY_INPUT", "ENERGY_OUTPUT" })
    void sixHatchesRetainTheirAtlasBuffersAndInventory(HatchKind kind) throws Exception {
        var screen = hatch(kind);
        boolean input = kind.isInput();
        int height = input ? 207 : 195;
        assertEquals(176, screen.getXSize());
        assertEquals(height, screen.getYSize());
        assertEquals("false", binding(screen, "network.ready"));
        assertEquals(kind.resource().name(), binding(screen, "network.resource"));
        assertEquals(input ? "INPUT" : "OUTPUT", binding(screen, "network.mode"));
        assertEquals(input ? "9" : "36", binding(screen, "network.slot_count"));
        assertTrue(hasArea(screen, 7, input ? 70 : 23, 162, input ? 18 : 72));
        assertTrue(hasArea(screen, 8, input ? 112 : 101, 160, 10));
        playerSlots(screen.getMenu(), 0, 8, input ? 123 : 113, 8, input ? 181 : 171);
        assertFalse(screen.canAcceptGhosts());
        status(screen, 1, input, true, 6);
        screen.tick();
        assertEquals(input, screen.canAcceptGhosts());
        assertEquals(input ? 10 : 0, screen.children().size());
        if (input) {
            assertEquals(new Bounds(288, 50, 40, 20), bounds(screen.uiExclusionAreas().getFirst()));
            for (int i = 0; i < 9; i++) {
                int x = 120 + 18 * i;
                assertEquals(new Bounds(x, 99, 16, 16), bounds(screen.ghostArea(i)));
                assertEquals(i, screen.ghostSlotAt(x + 15, 114));
                assertEquals(-1, screen.ghostSlotAt(x + 16, 114));
                var gear = (Button) screen.children().get(i);
                assertEquals(x, gear.getX());
                assertEquals(81, gear.getY());
                assertEquals(i == 2 && kind == HatchKind.ITEM_INPUT, gear.visible);
            }
        } else {
            assertEquals(-1, screen.ghostSlotAt(120, 105));
            assertEquals(0, screen.ghostArea(0).getWidth());
            assertTrue(screen.uiExclusionAreas().isEmpty());
        }
        render(screen, 0, 0);
        String texture = input ? "interface" : "me_output";
        verify(graphics).blit(ResourceLocation.parse("mmcece:textures/gui/" + texture + ".png"), 0, 0, 0, 0, 176, height, 256, 256);
    }

    @Test
    void amountGearsRespectSharedTemplateLayerAndDropFocusWhenHidden() throws Exception {
        String template = """
                {"rules":[{"id":"network.amount","layer":"FOREGROUND","visible_when":{"key":"network.editable","op":"flag"}}]}
                """;
        LOADER.reload(Map.of(NetworkHatchMenu.DEFAULT_TEMPLATE, template));
        var screen = hatch(HatchKind.ITEM_INPUT);
        status(screen, 1, true, true, 6);
        screen.tick();
        var gear = (Button) screen.children().get(2);
        assertTrue(gear.visible);
        assertFalse(((Button) screen.children().getFirst()).visible);
        UiRoot tree = screen.uiRoot;
        assertTrue(tree.layout().stream().anyMatch(p -> p.element() instanceof NativeWidgetElement nativeWidget && nativeWidget.widget() == gear && p.element().layer() == UiLayer.FOREGROUND));
        screen.setFocused(gear);
        assertTrue(gear.isFocused());
        status(screen, 2, false, true, 6);
        screen.tick();
        assertFalse(gear.visible);
        assertFalse(gear.isFocused());
        assertNull(screen.getFocused());
        verify(screen.getMenu(), never()).request(any(), anyInt(), anyInt());
    }

    @Test
    void networkActionsHitOnlyVisibleCellsAndReadTheLatestPermissions() throws Exception {
        LOADER.reload(Map.of(NetworkHatchMenu.DEFAULT_TEMPLATE, HATCH));
        var screen = hatch(HatchKind.ITEM_INPUT);
        var menu = screen.getMenu();
        assertEquals(260, screen.getXSize());
        assertEquals(-1, screen.ghostSlotAt(157, 90));
        click(screen, 230, 15, 0);
        verify(menu, never()).request(any(), anyInt(), anyInt());
        status(screen, 1, true, true, 6);
        screen.tick();
        assertEquals("1", binding(screen, "network.configured_count"));
        assertEquals("true", binding(screen, "network.online"));
        playerSlots(menu, 0, 21, 141, 29, 207);
        assertEquals(new Bounds(157, 90, 16, 16), bounds(screen.ghostArea(2)));
        assertEquals(2, screen.ghostSlotAt(157, 90));
        assertEquals(-1, screen.ghostSlotAt(120, 99));
        assertEquals(72, ((Button) screen.children().get(2)).getY());
        render(screen, 158, 91);
        verify(graphics).renderComponentTooltip(eq(font), anyList(), eq(158), eq(91));
        verify(graphics).drawString(font, Component.literal("INPUT/9/1"), 0, 0, 0xFFFFFFFF, true);
        var held = new ItemStack(Items.DIAMOND, 4);
        menu.setCarried(held);
        click(screen, 88, 65, 0);
        click(screen, 88, 65, 1);
        click(screen, 230, 15, 0);
        click(screen, 230, 55, 0);
        verify(menu).request(Operation.SELECT_CARRIED, 2, 17);
        verify(menu).request(Operation.SELECT_CARRIED, 6, 1);
        verify(menu, times(2)).request(Operation.CLEAR, 2, 0);
        status(screen, 2, false, true, 6);
        for (int y : List.of(15, 35, 55)) {
            click(screen, 230, y, 0);
        }
        click(screen, 88, 65, 1);
        assertFalse(((Button) screen.children().get(2)).active);
        assertFalse(screen.canAcceptGhosts());
        verify(menu, times(4)).request(any(), anyInt(), anyInt());
        status(screen, 3, true, false, 6);
        screen.tick();
        assertFalse(((Button) screen.children().get(2)).visible);
        assertEquals(0, screen.ghostArea(2).getWidth());
        assertEquals(-1, screen.ghostSlotAt(157, 90));
        assertSame(held, menu.getCarried());
    }

    @Test
    void amountDraftSurvivesReloadAndInvalidRevisionCannotSubmit() throws Exception {
        var screen = hatch(HatchKind.ITEM_INPUT);
        var menu = screen.getMenu();
        var held = new ItemStack(Items.DIAMOND, 4);
        menu.setCarried(held);
        status(screen, 1, true, true, 6);
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS); var keys = mockStatic(Screen.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            assertTrue(screen.mouseScrolled(158, 101, 0, 1));
            assertFalse(screen.canAcceptGhosts());
            assertEquals(new Bounds(112, 91, 176, 112), bounds(screen.uiExclusionAreas().getFirst()));
            assertTrue(screen.charTyped('4', 0));
            assertTrue(screen.charTyped('2', 0));
            LOADER.reload(Map.of(BLOCK, HATCH));
            screen.tick();
            assertEquals(260, screen.getXSize());
            assertTrue(screen.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0));
            verify(menu).request(Operation.SET_AMOUNT, 2, 42);
            assertTrue(screen.canAcceptGhosts());
            click(screen, 230, 36, 0);
            assertFalse(screen.canAcceptGhosts());
            screen.onClose();
            assertTrue(screen.canAcceptGhosts());
            click(screen, 88, 46, 1);
            assertFalse(screen.canAcceptGhosts());
            status(screen, 2, true, true, 7);
            screen.tick();
            assertTrue(screen.canAcceptGhosts());
            verify(menu, times(1)).request(any(), anyInt(), anyInt());
            assertSame(held, menu.getCarried());
            assertSame(menu, screen.getMenu());
        }
    }

    @Test
    void providerDefaultsKeepMachineHandlersAndOriginalControls() throws Exception {
        var screen = provider();
        var menu = screen.getMenu();
        assertEquals(256, screen.getXSize());
        assertEquals(196, screen.getYSize());
        assertEquals("false", binding(screen, "pattern.ready"));
        assertEquals("36", binding(screen, "pattern.pattern_slots"));
        assertEquals("2", binding(screen, "pattern.return_slots"));
        assertEquals("", binding(screen, "pattern.online"));
        playerSlots(menu, 38, 8, 114, 8, 172);
        for (int i = 0; i < 38; i++) {
            position(menu, i, i < 36 ? 8 + i % 9 * 18 : 181 + (i - 36) * 18, i < 36 ? 28 + i / 9 * 18 : 172);
            assertInstanceOf(SlotItemHandler.class, menu.getSlot(i));
        }
        status(screen, 1, true, 3);
        render(screen, 253, 80);
        verify(graphics).blit(ResourceLocation.parse("mmcece:textures/gui/mepatternprovider.png"), 0, 0, 0, 0, 256, 196, 256, 256);
        verify(graphics).renderComponentTooltip(eq(font), anyList(), eq(253), eq(80));
        click(screen, 215, 7, 0);
        click(screen, 232, 172, 1);
        assertTrue(screen.mouseScrolled(253, 80, 0, -1));
        verify(menu).request(PatternProviderPayloads.Operation.RETURN_ALL, 3, 0);
        verify(menu).request(PatternProviderPayloads.Operation.FLUID_CONTAINER, 3, 0);
        verify(menu).request(PatternProviderPayloads.Operation.SCROLL, 3, 2);
    }

    @Test
    void providerReflowsHandlersAndUsesPhysicalIndicesForFilterScrollAndQuickMove() throws Exception {
        LOADER.reload(Map.of(PatternProviderMenu.DEFAULT_TEMPLATE, PROVIDER));
        var screen = provider();
        var menu = screen.getMenu();
        assertEquals(310, screen.getXSize());
        assertEquals(260, screen.getYSize());
        assertFalse(menu.getSlot(36).isActive());
        status(screen, 1, true, 3);
        screen.tick();
        playerSlots(menu, 38, 18, 156, 8, 221);
        for (int i = 0; i < 36; i++) {
            position(menu, i, 29 + i % 6 * 18, 31 + i / 6 * 18);
            assertSame(menu.provider().patternInventory(), ((SlotItemHandler) menu.getSlot(i)).getItemHandler());
        }
        position(menu, 36, 197, 208);
        position(menu, 37, 197, 226);
        assertSame(menu.provider().independentItems(), ((SlotItemHandler) menu.getSlot(37)).getItemHandler());
        assertEquals("1", binding(screen, "pattern.entry_count"));
        assertEquals("8000", binding(screen, "pattern.fluid_capacity"));
        render(screen, 0, 0);
        verify(graphics).drawString(font, Component.literal("3/12"), 0, 0, 0xFFFFFFFF, true);
        try (var keys = mockStatic(Screen.class)) {
            click(screen, 48, 50, 0);
            click(screen, 84, 31, 0);
            verify(menu).request(PatternProviderPayloads.Operation.SELECT_SLOT, 7, 0);
            verify(menu).request(PatternProviderPayloads.Operation.SELECT_SLOT, -1, 0);
        }
        click(screen, 151, 34, 0);
        click(screen, 236, 185, 1);
        verify(menu).request(PatternProviderPayloads.Operation.RETURN_ALL, 3, 0);
        verify(menu).request(PatternProviderPayloads.Operation.FLUID_CONTAINER, 3, 0);
        status(screen, 2, false, 3);
        click(screen, 151, 34, 0);
        click(screen, 216, 8, 0);
        click(screen, 236, 185, 0);
        verify(menu, times(4)).request(any(), anyInt(), anyInt());
        click(screen, 151, 54, 0);
        click(screen, 151, 74, 0);
        assertTrue(screen.mouseClicked(331, 50, 0));
        assertTrue(screen.mouseDragged(398, 298, 0, 67, 248));
        assertTrue(screen.mouseReleased(398, 298, 0));
        verify(menu).request(PatternProviderPayloads.Operation.SCROLL, 3, 0);
        verify(menu).request(PatternProviderPayloads.Operation.SCROLL, 3, 5);
        verify(menu).request(PatternProviderPayloads.Operation.SCROLL, 3, 2);
        verify(menu, times(2)).request(PatternProviderPayloads.Operation.SELECT_SLOT, -1, 0);
        menu.getSlot(37).set(new ItemStack(Items.APPLE, 5));
        status(screen, 3, true, -1);
        screen.tick();
        assertFalse(menu.getSlot(37).isActive());
        assertEquals(5, menu.provider().independentItems().getStackInSlot(1).getCount());
        status(screen, 4, true, 3);
        screen.tick();
        assertEquals(5, menu.quickMoveStack(minecraft.player, 37).getCount());
        assertEquals(5, inventory.getItem(8).getCount());
        assertEquals(5, menu.quickMoveStack(minecraft.player, 73).getCount());
        assertEquals(5, menu.getSlot(0).getItem().getCount());
    }

    @Test
    void viewerTargetsFollowReloadAndRejectStaleDropsAndGaps() throws Exception {
        var screen = hatch(HatchKind.ITEM_INPUT);
        var menu = screen.getMenu();
        status(screen, 1, true, true, 6);
        var stack = new ItemStack(Items.IRON_INGOT);
        @SuppressWarnings("unchecked")
        ITypedIngredient<ItemStack> typed = mock(ITypedIngredient.class);
        when(typed.getType()).thenReturn(VanillaTypes.ITEM_STACK);
        when(typed.getIngredient()).thenReturn(stack);
        var jei = new NetworkHatchGhostIngredientHandler();
        var targets = jei.getTargetsTyped(screen, typed, true);
        assertEquals(9, targets.size());
        var target = targets.get(2);
        assertEquals(new Bounds(156, 99, 16, 16), bounds(target.getArea()));
        LOADER.reload(Map.of(BLOCK, HATCH));
        target.accept(stack);
        verify(menu, never()).requestGhost(anyInt(), any(), any(), anyLong());
        assertEquals(new Bounds(157, 90, 16, 16), bounds(target.getArea()));
        target.accept(stack);
        verify(menu).requestGhost(2, item(), SESSION, 6);
        var emi = NetworkHatchEmiDragDropHandler.INSTANCE;
        var ingredient = mock(EmiIngredient.class);
        var prototype = mock(EmiStack.class);
        when(prototype.getKey()).thenReturn(Items.IRON_INGOT);
        when(prototype.getComponentChanges()).thenReturn(DataComponentPatch.EMPTY);
        when(ingredient.getEmiStacks()).thenReturn(List.of(prototype));
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            // The headless bootstrap leaves NeoForge's input bus stopped.
            var shutdown = NeoForge.EVENT_BUS.getClass().getDeclaredField("shutdown");
            shutdown.setAccessible(true);
            boolean stopped = shutdown.getBoolean(NeoForge.EVENT_BUS);
            try {
                NeoForge.EVENT_BUS.start();
                NeoForge.EVENT_BUS.post(new InputEvent.MouseButton.Pre(0, GLFW.GLFW_PRESS, 0));
            } finally {
                shutdown.setBoolean(NeoForge.EVENT_BUS, stopped);
            }
            emi.render(screen, ingredient, graphics, 175, 90, 0);
            verify(graphics).fill(175, 90, 191, 106, 0x8822BB33);
            assertTrue(emi.dropStack(screen, ingredient, 175, 90));
            verify(menu).requestGhost(3, item(), SESSION, 6);
            assertFalse(emi.dropStack(screen, ingredient, 173, 90));
            assertFalse(emi.dropStack(screen, ingredient, 120, 99));
            screen.chooseGhost(3, List.of(item(), new NetworkHatchResource.Item(new ItemStack(Items.APPLE))), SESSION, 6);
            assertTrue(screen.hasGhostPicker());
            assertEquals(3, screen.uiExclusionAreas().size());
            assertTrue(jei.getTargetsTyped(screen, typed, false).isEmpty());
            assertTrue(screen.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0));
            assertFalse(screen.hasGhostPicker());
        }
        status(screen, 2, true, false, 6);
        assertEquals(0, target.getArea().getWidth());
        assertFalse(emi.dropStack(screen, ingredient, 175, 90));
        assertTrue(jei.getTargetsTyped(screen, typed, true).isEmpty());
    }

    @Test
    void templateRejectionRestoresTheWholeHatchIncludingDragTargets() throws Exception {
        var screen = hatch(HatchKind.ITEM_INPUT);
        var menu = screen.getMenu();
        var held = new ItemStack(Items.APPLE, 8);
        inventory.setItem(9, held);
        status(screen, 1, true, true, 6);
        for (var invalid : List.of("{", HATCH.replace("network.clear_2", "network.clear_9"), HATCH.replace("network.mark_6", "pattern.return_all"),
                HATCH.replace("\"y\":62", "\"y\":92"), HATCH.replace("\"y\":206", "\"y\":151"), HATCH.replace("\"floating\":true", "\"floating\":false"))) {
            LOADER.reload(Map.of(BLOCK, HATCH));
            assertEquals(2, screen.ghostSlotAt(157, 90));
            assertTrue(screen.mouseClicked(158, 91, 1));
            LOADER.reload(Map.of(BLOCK, invalid, NetworkHatchMenu.DEFAULT_TEMPLATE, HATCH));
            assertTrue(screen.mouseReleased(158, 91, 1));
            assertEquals(176, screen.getXSize());
            assertEquals(207, screen.getYSize());
            assertEquals(1, screen.uiExclusionAreas().size());
            assertEquals(10, screen.children().size());
            assertEquals(new Bounds(156, 99, 16, 16), bounds(screen.ghostArea(2)));
            assertSame(menu, screen.getMenu());
            assertSame(held, menu.getSlot(0).getItem());
            playerSlots(menu, 0, 8, 123, 8, 181);
        }
        assertEquals(8, menu.quickMoveStack(minecraft.player, 0).getCount());
        assertEquals(8, inventory.getItem(0).getCount());
    }

    @Test
    void providerRejectsUnauthorizedActionsAndOverlappingHiddenSlotsAtomically() throws Exception {
        var screen = provider();
        var menu = screen.getMenu();
        var stack = new ItemStack(Items.APPLE, 7);
        menu.getSlot(37).set(stack);
        status(screen, 1, true, -1);
        for (var invalid : List.of("{", PROVIDER.replace("pattern.scroll_down", "network.mark_0"),
                PROVIDER.replace("\"x\":196", "\"x\":19"), PROVIDER.replace("\"columns\":6", "\"columns\":5"),
                PROVIDER.replace("\"height\":126", "\"height\":100"), PROVIDER.replace("\"floating\":true", "\"floating\":false"))) {
            LOADER.reload(Map.of(BLOCK, PROVIDER));
            screen.tick();
            assertFalse(menu.getSlot(37).isActive());
            assertEquals(310, screen.getXSize());
            LOADER.reload(Map.of(BLOCK, invalid, PatternProviderMenu.DEFAULT_TEMPLATE, PROVIDER));
            screen.tick();
            assertEquals(256, screen.getXSize());
            assertTrue(screen.uiExclusionAreas().isEmpty());
            assertSame(menu, screen.getMenu());
            position(menu, 35, 152, 82);
            position(menu, 37, 199, 172);
            assertSame(stack, menu.getSlot(37).getItem());
            playerSlots(menu, 38, 8, 114, 8, 172);
        }
    }

    @Test
    void kubeJsNetworkButtonsRecheckPermissionsAndBothViewersDropOldAreas() throws Exception {
        var jei = mock(IGuiHandlerRegistration.class);
        new MachineJeiPlugin().registerGuiHandlers(jei);
        var emi = mock(EmiRegistry.class);
        try (var client = mockStatic(Minecraft.class); var preview = mockStatic(EmiPreviewInput.class)) {
            client.when(Minecraft::getInstance).thenReturn(mock(Minecraft.class));
            new MachineEmiPlugin().register(emi);
        }
        ArgumentCaptor<IGuiContainerHandler<NetworkHatchScreen>> handler = ArgumentCaptor.captor();
        ArgumentCaptor<EmiExclusionArea<NetworkHatchScreen>> exclusion = ArgumentCaptor.captor();
        verify(jei).addGuiContainerHandler(eq(NetworkHatchScreen.class), handler.capture());
        verify(emi).addExclusionArea(eq(NetworkHatchScreen.class), exclusion.capture());
        var screen = hatch(HatchKind.ITEM_INPUT);
        var menu = screen.getMenu();
        var stack = new ItemStack(Items.APPLE);
        inventory.setItem(0, stack);
        var draws = new AtomicInteger();
        var clicks = new AtomicInteger();
        var original = menu.slots.get(27);
        KubeJSGuiInstaller.initialize();
        try {
            KubeJSGuiClientBridge.reload(event -> {
                event.register("mmcece:network_port", gui -> {
                    gui.window(260, 246).region("player.inventory", 20, 140, 162, 54)
                            .region("player.hotbar", 28, 206, 162, 18).addExclusion(-42, 30, 20, 8);
                    gui.at("overlay", -40, 5, 38, 12).floating().button("Clear", "network.clear_2", actions -> {
                        clicks.incrementAndGet();
                        assertTrue(actions.has("network.clear_2"));
                        assertTrue(actions.isAvailable("network.clear_2"));
                        assertFalse(actions.trigger("network.clear_1"));
                        assertTrue(actions.trigger("network.clear_2"));
                        assertFalse(actions.trigger("network.clear_2"));
                    });
                    gui.at("foreground", 210, 5, 40, 16).visibleWhen(s -> s.flag("network.online")).draw((s, c) -> {
                        assertEquals("INPUT", s.text("network.mode"));
                        draws.incrementAndGet();
                    });
                });
                return true;
            });
            status(screen, 1, false, true, 5);
            render(screen, 0, 0);
            assertEquals(260, screen.getXSize());
            position(menu, 27, 29, 207);
            assertEquals(1, draws.get());
            click(screen, -35, 9, 0);
            assertEquals(0, clicks.get());
            verify(menu, never()).request(Operation.CLEAR, 2, 0);
            status(screen, 2, true, true, 6);
            click(screen, -35, 9, 0);
            assertEquals(1, clicks.get());
            verify(menu).request(Operation.CLEAR, 2, 0);
            var actual = new ArrayList<Bounds>();
            exclusion.getValue().addExclusionArea(screen, actual::add);
            assertEquals(actual, handler.getValue().getGuiExtraAreas(screen).stream().map(NetworkScreenTest::bounds).toList());
            assertTrue(actual.contains(new Bounds(30, 32, 38, 12)));
            assertTrue(actual.contains(new Bounds(28, 57, 20, 8)));
        } finally {
            KubeJSGuiClientBridge.reload(event -> true);
        }
        var restored = new ArrayList<Bounds>();
        exclusion.getValue().addExclusionArea(screen, restored::add);
        assertEquals(1, restored.size());
        assertEquals(restored, handler.getValue().getGuiExtraAreas(screen).stream().map(NetworkScreenTest::bounds).toList());
        render(screen, 0, 0);
        assertEquals(1, draws.get());
        position(menu, 27, original.x, original.y);
        assertSame(stack, menu.slots.get(27).getItem());
        assertSame(menu, screen.getMenu());
    }

    @Test
    void javaNetworkExtensionFollowsViewerHooksAndDropsStaleCallbacksAndSlots() throws Exception {
        var jei = mock(IGuiHandlerRegistration.class);
        new MachineJeiPlugin().registerGuiHandlers(jei);
        var emi = mock(EmiRegistry.class);
        try (var client = mockStatic(Minecraft.class); var preview = mockStatic(EmiPreviewInput.class)) {
            client.when(Minecraft::getInstance).thenReturn(mock(Minecraft.class));
            new MachineEmiPlugin().register(emi);
        }
        ArgumentCaptor<IGuiContainerHandler<NetworkHatchScreen>> handler = ArgumentCaptor.captor();
        ArgumentCaptor<EmiExclusionArea<NetworkHatchScreen>> exclusion = ArgumentCaptor.captor();
        verify(jei).addGuiContainerHandler(eq(NetworkHatchScreen.class), handler.capture());
        verify(emi).addExclusionArea(eq(NetworkHatchScreen.class), exclusion.capture());
        var screen = hatch(HatchKind.ITEM_INPUT);
        var menu = screen.getMenu();
        int originalY = menu.slots.getLast().y;
        var draws = new AtomicInteger();
        try (var registration = MachineGuiExtensions.register(NetworkHatchMenu.DEFAULT_TEMPLATE, gui -> {
            gui.window(260, 246).region("player.inventory", new GuiRect(20, 140, 162, 54))
                    .region("player.hotbar", new GuiRect(28, 206, 162, 18));
            gui.at(GuiLayer.FOREGROUND, new GuiRect(-40, 5, 38, 12)).floating().button("Clear", "network.clear_2");
            gui.addExclusion(new GuiRect(-42, 30, 20, 8));
            gui.at(GuiLayer.OVERLAY, new GuiRect(210, 5, 40, 16)).draw(context -> {
                assertEquals("INPUT", context.state().text("network.mode"));
                draws.incrementAndGet();
            });
        })) {
            status(screen, 1, false, true, 5);
            render(screen, 0, 0);
            assertEquals(1, draws.get());
            assertEquals(207, menu.slots.getLast().y);
            click(screen, -35, 9, 0);
            verify(menu, never()).request(NetworkHatchPayloads.Operation.CLEAR, 2, 0);
            status(screen, 2, true, true, 6);
            click(screen, -35, 9, 0);
            verify(menu).request(NetworkHatchPayloads.Operation.CLEAR, 2, 0);
            LOADER.reload(Map.of(BLOCK, "{\"window\":{\"width\":280,\"height\":250}}"));
            var actual = new ArrayList<Bounds>();
            exclusion.getValue().addExclusionArea(screen, actual::add);
            assertEquals(actual, handler.getValue().getGuiExtraAreas(screen).stream().map(NetworkScreenTest::bounds).toList());
            assertTrue(actual.contains(new Bounds(20, 30, 38, 12)));
            assertTrue(actual.contains(new Bounds(18, 55, 20, 8)));
            render(screen, 0, 0);
            assertEquals(2, draws.get());
        }
        LOADER.reload(Map.of());
        render(screen, 0, 0);
        assertEquals(2, draws.get());
        assertEquals(originalY, menu.slots.getLast().y);
        assertEquals(1, handler.getValue().getGuiExtraAreas(screen).size());
        assertSame(menu, screen.getMenu());
    }

    @Test
    void bothPluginsReadLiveExclusionsAfterResourceManagerReloadAndRemoval() throws Exception {
        var jei = mock(IGuiHandlerRegistration.class);
        new MachineJeiPlugin().registerGuiHandlers(jei);
        var emi = mock(EmiRegistry.class);
        try (var client = mockStatic(Minecraft.class); var preview = mockStatic(EmiPreviewInput.class)) {
            client.when(Minecraft::getInstance).thenReturn(mock(Minecraft.class));
            new MachineEmiPlugin().register(emi);
        }
        overlays(jei, emi, NetworkHatchScreen.class, hatch(HatchKind.ITEM_INPUT));
        overlays(jei, emi, PatternProviderScreen.class, provider());
    }

    private <S extends AuxiliaryScreen<?>> void overlays(IGuiHandlerRegistration jei, EmiRegistry emi, Class<S> type, S screen) {
        ArgumentCaptor<IGuiContainerHandler<S>> handler = ArgumentCaptor.captor();
        ArgumentCaptor<EmiExclusionArea<S>> exclusion = ArgumentCaptor.captor();
        verify(jei).addGuiContainerHandler(eq(type), handler.capture());
        verify(emi).addExclusionArea(eq(type), exclusion.capture());
        var menu = screen.getMenu();
        var player = new ItemStack(Items.APPLE, 2);
        inventory.setItem(0, player);
        int originalY = menu.slots.getLast().y;
        for (boolean custom : List.of(true, false)) {
            var manager = mock(ResourceManager.class);
            var file = ResourceLocation.parse("minecraft:mmce_ui/stone.json");
            byte[] json = """
                    {"window":{"width":280,"height":240},"elements":[
                      {"kind":"text","id":"extra","layer":"OVERLAY","floating":true,"text":"info","x":-36,"y":15,"width":34,"height":12}]}
                    """.getBytes(StandardCharsets.UTF_8);
            when(manager.listResources(eq("mmce_ui"), any())).thenReturn(custom ? Map.of(file, new Resource(null, () -> new ByteArrayInputStream(json))) : Map.of());
            LOADER.onResourceManagerReload(manager);
            var expected = new ArrayList<Bounds>();
            if (custom) {
                expected.add(new Bounds(24, 45, 34, 12));
            }
            if (screen instanceof NetworkHatchScreen) {
                expected.add(custom ? new Bounds(340, 34, 40, 20) : new Bounds(288, 50, 40, 20));
            }
            var actual = new ArrayList<Bounds>();
            exclusion.getValue().addExclusionArea(screen, actual::add);
            assertEquals(expected, actual);
            assertEquals(expected, handler.getValue().getGuiExtraAreas(screen).stream().map(NetworkScreenTest::bounds).toList());
            assertSame(menu, screen.getMenu());
            assertSame(player, menu.getSlot(menu.slots.size() - 9).getItem());
            assertEquals(custom ? (screen instanceof NetworkHatchScreen ? 214 : 216) : originalY, menu.slots.getLast().y);
        }
        screen.removed();
        assertTrue(screen.uiExclusionAreas().isEmpty());
    }

    @Test
    void emiRebuildDuringHighlightCancelsTheOldDragBeforeUsingItsCandidates() throws Exception {
        var screen = hatch(HatchKind.ITEM_INPUT);
        status(screen, 1, true, true, 6);
        var emi = NetworkHatchEmiDragDropHandler.INSTANCE;
        var ingredient = mock(EmiIngredient.class);
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            var shutdown = NeoForge.EVENT_BUS.getClass().getDeclaredField("shutdown");
            shutdown.setAccessible(true);
            boolean stopped = shutdown.getBoolean(NeoForge.EVENT_BUS);
            try {
                NeoForge.EVENT_BUS.start();
                NeoForge.EVENT_BUS.post(new InputEvent.MouseButton.Pre(0, GLFW.GLFW_PRESS, 0));
                LOADER.reload(Map.of(BLOCK, HATCH));
                emi.render(screen, ingredient, graphics, 175, 90, 0);
                assertEquals(260, screen.getXSize());
                assertTrue(emi.dropStack(screen, ingredient, 175, 90));
                verifyNoInteractions(ingredient);
                verify(screen.getMenu(), never()).requestGhost(anyInt(), any(), any(), anyLong());
            } finally {
                shutdown.setBoolean(NeoForge.EVENT_BUS, stopped);
            }
        }
    }

    @Test
    void hidingTheCacheCancelsItsCapturedDragUntilTheNextPress() throws Exception {
        LOADER.reload(Map.of(BLOCK, PROVIDER.replace("\"id\":\"pattern.cache\"", "\"id\":\"pattern.cache\",\"visible_when\":{\"key\":\"pattern.filtered\",\"op\":\"flag\"}")));
        var screen = provider();
        status(screen, 1, true, 3);
        assertTrue(screen.mouseClicked(331, 50, 0));
        status(screen, 2, true, -1);
        screen.tick();
        status(screen, 3, true, 3);
        assertTrue(screen.mouseDragged(331, 155, 0, 0, 105));
        assertTrue(screen.mouseReleased(331, 155, 0));
        verify(screen.getMenu(), times(1)).request(any(), anyInt(), anyInt());
    }

    @Test
    void multirowGhostCellsRetainIndicesWithoutAcceptingUnusedCells() throws Exception {
        var grid = HATCH.replace("\"x\":50,\"y\":62,\"width\":162,\"height\":18", "\"x\":180,\"y\":80,\"width\":72,\"height\":54,\"columns\":4");
        LOADER.reload(Map.of(BLOCK, grid));
        var screen = hatch(HatchKind.ITEM_INPUT);
        status(screen, 1, true, true, 6);
        assertEquals(new Bounds(251, 144, 16, 16), bounds(screen.ghostArea(8)));
        assertEquals(8, screen.ghostSlotAt(251, 144));
        assertEquals(-1, screen.ghostSlotAt(269, 144));
        click(screen, 181, 117, 1);
        verify(screen.getMenu()).request(Operation.CLEAR, 8, 0);
    }

    @Test
    void builtInNetworkFramesArePrepaintedAndTemplateFramesFollowTheIconGrid() throws Exception {
        var atlas = ResourceLocation.parse("ae2:textures/guis/states.png");
        var screen = hatch(HatchKind.ITEM_INPUT);
        status(screen, 1, true, true, 6);
        render(screen, 0, 0);
        verify(graphics, never()).blit(eq(atlas), anyInt(), anyInt(), eq(192F), eq(192F), eq(18), eq(18), eq(256), eq(256));
        clearInvocations(graphics);
        String template = """
                {"window":{"width":260,"height":246},"rules":[
                 {"id":"network.ghost","x":10,"y":56,"width":72,"height":54,"columns":4},
                 {"id":"network.buffer","x":10,"y":114,"width":162,"height":18}]}
                """;
        LOADER.reload(Map.of(BLOCK, template));
        render(screen, 0, 0);
        assertEquals(new Bounds(81, 120, 16, 16), bounds(screen.ghostArea(8)));
        assertEquals(8, screen.ghostSlotAt(81, 120));
        assertEquals(-1, screen.ghostSlotAt(99, 120));
        verify(graphics).blit(atlas, 0, 36, 192, 192, 18, 18, 256, 256);
        verify(graphics, never()).blit(atlas, 18, 36, 192, 192, 18, 18, 256, 256);
        verify(graphics, times(2)).renderItem(any(), eq(37), eq(1));
        assertEquals(36, screen.getMenu().slots.size());
    }

    @Test
    void providerFluidUsesAeOrNineSliceWhileCacheKeepsItsAtlasRegion() throws Exception {
        var screen = provider();
        status(screen, 1, true, 3);
        var atlas = ResourceLocation.parse("ae2:textures/guis/states.png");
        var cache = ResourceLocation.parse("mmcece:textures/gui/mepatternprovider.png");
        LOADER.reload(Map.of(BLOCK, PROVIDER));
        render(screen, 0, 0);
        verify(graphics).blit(atlas, -1, -1, 192, 192, 18, 18, 256, 256);
        verify(graphics).blit(cache, 0, 0, 220, 232, 18, 18, 256, 256);
        clearInvocations(graphics);
        var themed = PROVIDER.replace("\"background\"", "\"slot\"");
        LOADER.reload(Map.of(BLOCK, themed));
        render(screen, 0, 0);
        verify(graphics, never()).blit(atlas, -1, -1, 192, 192, 18, 18, 256, 256);
        var plate = ResourceLocation.parse("test:textures/plate.png");
        verify(graphics).blit(plate, -1, -1, 3, 3, 0, 0, 3, 3, 256, 256);
        verify(graphics).blit(plate, 14, 14, 3, 3, 15, 15, 3, 3, 256, 256);
        verify(graphics).blit(cache, 0, 0, 220, 232, 18, 18, 256, 256);
    }

    @Test
    void pickerUsesWholeFramesCancelsStalePressAndSubmitsLastPageOnlyOnce() throws Exception {
        var screen = hatch(HatchKind.ITEM_INPUT);
        status(screen, 1, true, true, 6);
        var menu = screen.getMenu();
        // The footer reduces this viewport to five rows of nine choices once it needs a second page.
        var choices = new ArrayList<NetworkHatchResource>(Collections.nCopies(54, item()));
        var apple = new NetworkHatchResource.Item(new ItemStack(Items.APPLE));
        choices.add(apple);
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            screen.chooseGhost(2, choices, SESSION, 6);
            var area = screen.uiExclusionAreas().getLast();
            int x = area.getX() + 4;
            int y = area.getY() + 24;
            assertTrue(screen.mouseClicked(x, y, 0));
            assertTrue(screen.mouseScrolled(x, y, 0, -1));
            assertTrue(screen.mouseReleased(x, y, 0));
            assertTrue(screen.hasGhostPicker());
            // 55 choices force pagination. The second page has one complete row and one last cell.
            y += 18;
            screen.renderGhostPicker(graphics, x, y);
            verify(graphics).blit(ResourceLocation.parse("ae2:textures/guis/states.png"), 4, 24, 192, 192, 18, 18, 256, 256);
            verify(graphics).fill(5, 43, 21, 59, 200, 0x80FFFFFF);
            verify(graphics, never()).blit(ResourceLocation.parse("ae2:textures/guis/states.png"), 22, 42, 192, 192, 18, 18, 256, 256);
            assertTrue(screen.mouseClicked(x + 18, y, 0));
            assertTrue(screen.mouseReleased(x + 18, y, 0));
            assertTrue(screen.mouseClicked(x, y, 0));
            assertTrue(screen.mouseDragged(-5, -5, 0, -5 - x, -5 - y));
            assertTrue(screen.mouseReleased(-5, -5, 0));
            verify(menu, never()).requestGhost(anyInt(), any(), any(), anyLong());
            assertTrue(screen.mouseClicked(x, y, 0));
            assertTrue(screen.mouseReleased(x + 17.99, y + 17.99, 0));
            assertFalse(screen.hasGhostPicker());
            verify(menu).requestGhost(2, apple, SESSION, 6);
            verify(menu, times(1)).requestGhost(anyInt(), any(), any(), anyLong());
            verify(menu, never()).request(any(), anyInt(), anyInt());
        }
    }

    @Test
    void closingPickerBeforeReleaseCannotTargetANewModalOrAContainerSlot() throws Exception {
        var screen = hatch(HatchKind.ITEM_INPUT);
        status(screen, 1, true, true, 6);
        var choices = List.<NetworkHatchResource>of(item(), new NetworkHatchResource.Item(new ItemStack(Items.APPLE)));
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS); var keys = mockStatic(Screen.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            screen.chooseGhost(2, choices, SESSION, 6);
            assertTrue(screen.mouseClicked(157, 101, 1));
            assertTrue(screen.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0));
            assertFalse(screen.hasGhostPicker());
            assertTrue(screen.mouseScrolled(157, 101, 0, 1));
            assertTrue(screen.mouseDragged(121, 172, 1, -36, 71));
            assertTrue(screen.mouseReleased(121, 172, 1));
            assertTrue(screen.charTyped('9', 0));
            assertTrue(screen.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0));
            assertTrue(screen.canAcceptGhosts());
            verify(screen.getMenu()).request(Operation.SET_AMOUNT, 2, 9);
            verify(screen.getMenu(), times(1)).request(any(), anyInt(), anyInt());
            verify(screen.getMenu(), never()).requestGhost(anyInt(), any(), any(), anyLong());
            verifyNoInteractions(minecraft.gameMode);
        }
    }

    @Test
    void vanillaQuickCraftStillVisitsBothPhysicalSlotsAndReloadCancelsTheNextGesture() throws Exception {
        var screen = hatch(HatchKind.ITEM_INPUT);
        var menu = screen.getMenu();
        menu.setCarried(new ItemStack(Items.APPLE, 4));
        var first = menu.getSlot(0);
        var second = menu.getSlot(1);
        int x = screen.getGuiLeft() + first.x + 4;
        int y = screen.getGuiTop() + first.y + 4;
        int next = screen.getGuiLeft() + second.x + 4;
        assertTrue(screen.mouseClicked(x, y, 0));
        assertTrue(screen.mouseDragged(x, y, 0, 1, 0));
        assertTrue(screen.mouseDragged(next, y, 0, next - x, 0));
        assertTrue(screen.mouseReleased(next, y, 0));
        verify(minecraft.gameMode).handleInventoryMouseClick(menu.containerId, first.index, 1, ClickType.QUICK_CRAFT, minecraft.player);
        verify(minecraft.gameMode).handleInventoryMouseClick(menu.containerId, second.index, 1, ClickType.QUICK_CRAFT, minecraft.player);
        verify(minecraft.gameMode, times(4)).handleInventoryMouseClick(anyInt(), anyInt(), anyInt(), eq(ClickType.QUICK_CRAFT), same(minecraft.player));
        clearInvocations(minecraft.gameMode);
        assertTrue(screen.mouseClicked(next, y, 0));
        assertTrue(screen.mouseDragged(x, y, 0, x - next, 0));
        LOADER.reload(Map.of());
        assertTrue(screen.mouseReleased(x, y, 0));
        verifyNoInteractions(minecraft.gameMode);
    }
}
