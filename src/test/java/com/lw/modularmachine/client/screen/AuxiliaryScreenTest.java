package com.lw.modularmachine.client.screen;

import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.api.upgrade.UpgradeRatio.Display;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.client.screen.hatch.GroupInputScreen;
import com.lw.modularmachine.client.screen.hatch.LegacyHatchScreen;
import com.lw.modularmachine.client.screen.hatch.MachineHatchScreen;
import com.lw.modularmachine.client.screen.upgrade.UpgradeBusScreen;
import com.lw.modularmachine.client.ui.ContainerUiAssembler;
import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.integration.emi.MachineEmiPlugin;
import com.lw.modularmachine.integration.emi.recipe.EmiPreviewInput;
import com.lw.modularmachine.integration.jei.MachineJeiPlugin;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiClientBridge;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiInstaller;
import com.lw.modularmachine.integration.pneumaticcraft.CompressedAirGauge;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.TestMenuTypes;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.menu.hatch.HatchMenuHost;
import com.lw.modularmachine.menu.hatch.LegacyHatchMenu;
import com.lw.modularmachine.menu.hatch.LegacyHatchMenu.Kind;
import com.lw.modularmachine.menu.hatch.LegacyScreenMenuFactory;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.upgrade.UpgradeBusMenu;
import com.lw.modularmachine.network.hatch.GroupInputPayloads;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads;
import com.lw.modularmachine.registry.MMDefinition.BlockEntry;
import com.lw.modularmachine.registry.MachineMenu;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.items.SlotItemHandler;

import dev.emi.emi.api.EmiExclusionArea;
import dev.emi.emi.api.EmiRegistry;
import dev.emi.emi.api.widget.Bounds;
import io.netty.buffer.Unpooled;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.glfw.GLFW;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.lw.modularmachine.client.screen.ScreenTestFixture.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real menu replicas, slot factories, renderer hooks and resource generations with a headless client. */
class AuxiliaryScreenTest {

    private static final UiTemplateLoader LOADER = UiTemplateLoader.INSTANCE;
    private static final ResourceLocation BLOCK = ResourceLocation.parse("minecraft:stone");
    private static final UUID SESSION = new UUID(1, 2);
    @RegisterExtension
    final ScreenTestFixture fixture = new ScreenTestFixture();

    @BeforeAll
    static void bootstrap() {
        ScreenTestFixture.bootstrap();
        MachineRegistries.prepareRegistration();
    }

    private UpgradeBusScreen upgrade(int slots, int writable) throws ReflectiveOperationException {
        var bus = mock(UpgradeBusBlockEntity.class);
        when(bus.getBlockState()).thenReturn(Blocks.STONE.defaultBlockState());
        when(bus.getBlockPos()).thenReturn(BlockPos.ZERO);
        when(bus.getLevel()).thenReturn(fixture.minecraft.level);
        when(fixture.minecraft.level.getBlockEntity(BlockPos.ZERO)).thenReturn(bus);
        when(bus.slotCount()).thenReturn(slots);
        when(bus.writableSlots()).thenReturn(writable);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            UpgradeBusMenu.writeOpenData(buffer, bus);
            var menu = TestMenuTypes.construct(MachineMenu.UPGRADE_BUS, () -> new UpgradeBusMenu(1, fixture.inventory, buffer));
            assertEquals(BLOCK, menu.templateId());
            return new UpgradeBusScreen(menu, fixture.inventory, Component.empty());
        } finally {
            buffer.release();
        }
    }

    @Test
    void combinedGroupMenuOpensWithOnlyTheHatchPosition() throws ReflectiveOperationException {
        var hatch = mock(MachineHatchBlockEntity.class, RETURNS_DEEP_STUBS);
        when(hatch.getBlockPos()).thenReturn(BlockPos.ZERO);
        when(hatch.inputGroup().canGroupInput()).thenReturn(true);
        when(fixture.minecraft.level.getBlockEntity(BlockPos.ZERO)).thenReturn(hatch);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeBlockPos(BlockPos.ZERO);
            var menu = TestMenuTypes.construct(MachineMenu.GROUP_INPUT, () -> new GroupInputMenu(1, fixture.inventory, buffer));
            assertSame(hatch, menu.hatch());
            assertFalse(buffer.isReadable());
            verify(hatch, never()).hatchChannel(anyString());
        } finally {
            buffer.release();
        }
    }

    private GroupInputScreen group() throws ReflectiveOperationException {
        var hatch = mock(HatchMenuHost.class, RETURNS_DEEP_STUBS);
        when(hatch.getBlockPos()).thenReturn(BlockPos.ZERO);
        when(hatch.inputGroup().canGroupInput()).thenReturn(true);
        var menu = spy(TestMenuTypes.construct(MachineMenu.GROUP_INPUT, () -> new GroupInputMenu(1, fixture.inventory, hatch)));
        doNothing().when(menu).requestGroup(anyInt());
        doReturn(true).when(menu).stillValid(fixture.minecraft.player);
        return new GroupInputScreen(menu, fixture.inventory, Component.empty());
    }

    private static GroupInputPayloads.Status groupStatus(int revision, int group, boolean editable) {
        return new GroupInputPayloads.Status(1, BlockPos.ZERO, SESSION, revision, group, group < 0 ? 17 : group, editable);
    }

    private LegacyHatchScreen legacy(Kind kind) throws ReflectiveOperationException {
        var template = switch (kind) {
            case LIFE_ESSENCE -> ResourceLocation.parse("mmcece:life_essence_hatch");
            case COMPRESSED_AIR -> ResourceLocation.parse("mmcece:compressed_air_hatch");
            case STARLIGHT -> ResourceLocation.parse("mmcece:starlight_hatch");
        };
        var menu = LegacyScreenMenuFactory.create(kind, 1, fixture.inventory);
        assertEquals(template, menu.templateId());
        return new LegacyHatchScreen(menu, fixture.inventory, Component.literal("Hatch"));
    }

    private static void value(LegacyHatchMenu menu, int index, int value) {
        menu.setData(2 * index, (short) value);
        menu.setData(2 * index + 1, (short) (value >>> 16));
        assertEquals(value, menu.value(index));
    }

    private static void describe(UpgradeBusMenu menu) {
        var owner = new UpgradeBusPayloads.BindingView(BlockPos.ZERO, BLOCK, true, true, List.of(), List.of(), 0, List.of());
        var lines = IntStream.range(0, 18).mapToObj(i -> "line." + i).toList();
        menu.acceptStatus(new UpgradeBusPayloads.Status(1, BlockPos.ZERO, 1, true, List.of(), null,
                List.of(), 0, List.of(), 1, List.of(owner), lines));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 3, 6, 9, 12, 18 })
    void upgradeDefaultsRetainOriginalSlotsThumbAtlasAndScaledDetails(int count) throws Exception {
        var screen = upgrade(count, 1);
        var menu = screen.getMenu();
        screen.init(fixture.minecraft, 400, 300);
        assertEquals(176, screen.getXSize());
        assertEquals(213, screen.getYSize());
        assertEquals("false", binding(screen, "upgrade.ready"));
        playerSlots(menu, count, 8, 131, 8, 189);
        for (int i = 0; i < count; i++) {
            position(menu, i, 8 + i % 3 * 18, 17 + i / 3 * 18);
            assertInstanceOf(SlotItemHandler.class, menu.slots.get(i));
        }
        assertTrue(hasArea(screen, 7, 5, 162, 10));
        assertTrue(hasArea(screen, 66, 16, 89, 108));
        assertTrue(hasArea(screen, 156, 17, 12, 106));
        fixture.render(screen, 0, 0);
        var texture = ResourceLocation.parse("mmcece:textures/gui/guiupgradebus.png");
        verify(fixture.graphics).blit(texture, 0, 0, 0, 0, 176, 213, 256, 256);
        verify(fixture.graphics, times(count)).blit(texture, 0, 0, 7, 130, 18, 18, 256, 256);
        verify(fixture.graphics).blit(ResourceLocation.parse("mmcece:textures/gui/legacy_scrollbar.png"), 0, 0, 12, 0, 12, 15, 24, 15);
        verify(fixture.graphics).drawString(fixture.font, Component.translatable("menu.mmcece.upgrade_bus.title"), 0, 0, 0xFFFFFF, true);
    }

    @Test
    void kubeJsUpgradeBusTracksVisibilityAndRestoresOriginalHandlerAfterReload() throws Exception {
        var screen = upgrade(6, 3);
        var menu = screen.getMenu();
        screen.init(fixture.minecraft, 400, 300);
        var tail = new ItemStack(Items.DIAMOND, 3);
        menu.slots.get(5).set(tail);
        var handler = ((SlotItemHandler) menu.slots.get(5)).getItemHandler();
        KubeJSGuiInstaller.initialize();
        try {
            KubeJSGuiClientBridge.reload(event -> {
                event.register("mmcece:upgrade_bus", gui -> {
                    gui.window(234, 226).regionWhen("upgrade.slots", 12, 20, 36, 54, 2, state -> state.flag("upgrade.ready"));
                    gui.at("overlay", -54, 8, 52, 16).floating().button("Next", "upgrade.scroll_down");
                    gui.at("foreground", 180, 8, 44, 12).dynamicText(state -> state.text("upgrade.slot_count"), -1, false);
                });
                return true;
            });
            screen.containerTick();
            assertEquals(234, screen.getXSize());
            assertFalse(menu.slots.get(5).isActive());
            assertSame(tail, menu.slots.get(5).getItem());
            describe(menu);
            fixture.render(screen, 0, 0);
            position(menu, 5, 31, 57);
            verify(fixture.graphics).drawString(fixture.font, Component.literal("6"), 0, 0, -1, false);
            click(screen, -40, 14, 0);
            assertEquals("1", binding(screen, "upgrade.scroll"));
        } finally {
            KubeJSGuiClientBridge.reload(event -> true);
        }
        screen.containerTick();
        assertEquals(176, screen.getXSize());
        assertTrue(screen.uiExclusionAreas().isEmpty());
        position(menu, 5, 44, 35);
        assertSame(handler, ((SlotItemHandler) menu.slots.get(5)).getItemHandler());
        assertSame(tail, menu.slots.get(5).getItem());
    }

    @Test
    void upgradeDetailsScrollByWheelTrackAndWhiteListedButtons() throws Exception {
        var screen = upgrade(6, 3);
        var menu = screen.getMenu();
        describe(menu);
        screen.init(fixture.minecraft, 400, 300);
        fixture.render(screen, 0, 0);
        verify(fixture.graphics, times(15)).drawString(eq(fixture.font), any(FormattedCharSequence.class), eq(92), anyInt(), eq(0xFFFFFF), eq(true));
        assertTrue(screen.mouseScrolled(390, 280, 0, -1));
        assertEquals("1", binding(screen, "upgrade.scroll"));
        int x = screen.getGuiLeft() + 160;
        int y = screen.getGuiTop() + 17;
        screen.mouseClicked(x - 4, y + 106, 0);
        assertEquals("1", binding(screen, "upgrade.scroll"));
        screen.mouseReleased(x - 4, y + 106, 0);
        screen.mouseClicked(x + 8, y + 106, 0);
        assertEquals("5", binding(screen, "upgrade.scroll"));
        screen.mouseDragged(x, y + 1, 0, 0, -105);
        assertEquals("0", binding(screen, "upgrade.scroll"));
        screen.mouseReleased(x, y + 1, 0);
        LOADER.reload(Map.of(BLOCK, """
                {"window":{"width":230,"height":240},"rules":[
                  {"id":"details","x":80,"y":20,"width":89,"height":108},
                  {"id":"scrollbar","x":170,"y":20,"width":12,"height":106}],
                 "elements":[
                  {"kind":"button","id":"next","text":"Down","action":"upgrade.scroll_down","x":190,"y":20,"width":30,"height":16,"layer":"FOREGROUND"},
                  {"kind":"button","id":"prev","text":"Up","action":"upgrade.scroll_up","x":190,"y":40,"width":30,"height":16,"layer":"FOREGROUND"}]}
                """));
        screen.containerTick();
        assertTrue(hasArea(screen, 80, 20, 89, 108));
        assertTrue(hasArea(screen, 170, 20, 12, 106));
        click(screen, 195, 24, 1);
        assertEquals("0", binding(screen, "upgrade.scroll"));
        click(screen, 195, 24, 0);
        assertEquals("1", binding(screen, "upgrade.scroll"));
        click(screen, 195, 43, 0);
        assertEquals("0", binding(screen, "upgrade.scroll"));
        menu.acceptStatus(new UpgradeBusPayloads.Status(1, BlockPos.ZERO, 2, true, List.of(), null, List.of(), 0, List.of(), 2, List.of()));
        click(screen, 195, 24, 0);
        assertEquals("0", binding(screen, "upgrade.scroll"));
    }

    @Test
    void classicItemMenusReportTheRowsOccupiedByTheirSlots() throws ReflectiveOperationException {
        for (var tier : HatchTier.ITEMS) {
            var definition = HatchBuilder.create("bus").itemInput("in", tier).build();
            var hatch = new MachineHatchBlockEntity(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), definition);
            var menu = TestMenuTypes.construct(MachineMenu.HATCH, () -> (MachineHatchMenu) hatch.createMenu(1, fixture.inventory, fixture.minecraft.player));
            assertTrue(menu.legacyLayout(), tier.name());
            long rows = menu.slots.stream().limit(menu.hatchSlots()).mapToInt(slot -> slot.y).distinct().count();
            assertEquals(rows, menu.rows(), tier.name());
            assertEquals(0, menu.maximumScrollRow(), tier.name());
        }
    }

    @Test
    void onlyTheVisibleChannelIsActiveWhenTwoSlotsHaveTheSameLocalIndex() throws ReflectiveOperationException {
        var tiny = HatchTier.ITEMS.getFirst();
        var definition = HatchBuilder.create("duplex").itemInput("in", tiny).itemOutput("out", tiny).build();
        var hatch = new MachineHatchBlockEntity(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), definition);
        when(fixture.minecraft.level.getBlockEntity(BlockPos.ZERO)).thenReturn(hatch);
        var data = new FriendlyByteBuf(Unpooled.buffer());
        try {
            MachineHatchMenu.writeCombined(data, hatch);
            var menu = TestMenuTypes.construct(MachineMenu.HATCH, () -> new MachineHatchMenu(1, fixture.inventory, data));
            assertEquals(2, menu.hatchSlots());
            menu.getSlot(1).set(new ItemStack(Items.COAL, 3));
            assertTrue(menu.positionSlots(Map.of(0, new Position(14, 25))));
            position(menu, 0, 14, 25);
            assertFalse(menu.getSlot(1).isActive());
            assertFalse(menu.getSlot(1).mayPickup(fixture.minecraft.player));
            assertTrue(menu.positionSlots(Map.of(1, new Position(14, 25))));
            position(menu, 1, 14, 25);
            assertFalse(menu.getSlot(0).isActive());
            assertTrue(menu.getSlot(1).mayPickup(fixture.minecraft.player));
            assertFalse(menu.getSlot(1).mayPlace(new ItemStack(Items.COAL)));
            assertEquals(3, menu.getSlot(1).getItem().getCount());
            assertTrue(hatch.resources("out").inventory().getStackInSlot(0).isEmpty());
        } finally {
            data.release();
        }
    }

    @Test
    void inventoryTooltipFollowsTheLastScrollingTankClip() throws Exception {
        var hatch = mock(MachineHatchBlockEntity.class);
        var definition = HatchBuilder.create("tanks").fluidInput("water", 100000, 100).build();
        when(hatch.definition()).thenReturn(definition);
        when(hatch.getBlockState()).thenReturn(Blocks.STONE.defaultBlockState());
        when(hatch.getBlockPos()).thenReturn(BlockPos.ZERO);
        when(fixture.minecraft.level.getBlockEntity(BlockPos.ZERO)).thenReturn(hatch);
        MachineHatchMenu menu;
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            MachineHatchMenu.writeCombined(buffer, hatch);
            menu = TestMenuTypes.construct(MachineMenu.HATCH, () -> new MachineHatchMenu(1, fixture.inventory, buffer));
            assertFalse(buffer.isReadable());
            assertEquals(0, menu.hatchSlots());
            assertEquals(36, menu.slots.size());
        } finally {
            buffer.release();
        }
        var screen = new MachineHatchScreen(menu, fixture.inventory, Component.empty());
        screen.init(fixture.minecraft, 400, 300);
        var stack = new ItemStack(Items.IRON_INGOT);
        fixture.inventory.setItem(9, stack);
        int x = screen.getGuiLeft() + menu.slots.getFirst().x + 4;
        int y = screen.getGuiTop() + menu.slots.getFirst().y + 4;
        // Avoid querying native keyboard state in the headless client.
        try (var tooltips = mockStatic(Screen.class)) {
            tooltips.when(() -> Screen.getTooltipFromItem(fixture.minecraft, stack)).thenReturn(List.of(stack.getHoverName()));
            fixture.render(screen, x, y);
        }
        var order = inOrder(fixture.graphics);
        order.verify(fixture.graphics, atLeastOnce()).disableScissor();
        order.verify(fixture.graphics).renderTooltip(eq(fixture.font), anyList(), any(), same(stack), eq(x), eq(y));
        order.verify(fixture.graphics, never()).enableScissor(anyInt(), anyInt(), anyInt(), anyInt());
    }

    @Test
    void compactEffectTooltipFollowsTheMovedAndHiddenDetails() throws Exception {
        var screen = upgrade(3, 3);
        var ratio = new Display(Long.MAX_VALUE, 0, 0);
        var entry = new UpgradeBusPayloads.EntryView(BLOCK, 1, ratio, ratio, ratio);
        when(fixture.font.width(ratio + "×")).thenReturn(150);
        screen.getMenu().acceptStatus(new UpgradeBusPayloads.Status(1, BlockPos.ZERO, 1, true, List.of(entry)));
        screen.init(fixture.minecraft, 400, 300);
        fixture.render(screen, 112 + 69, 43 + 25);
        verify(fixture.graphics).renderTooltip(eq(fixture.font), anyList(), eq(181), eq(68));
        LOADER.reload(Map.of(BLOCK, """
                {"rules":[{"id":"details","x":50,"y":32,"width":89,"height":108}]}
                """));
        fixture.render(screen, 165, 84);
        verify(fixture.graphics).renderTooltip(eq(fixture.font), anyList(), eq(165), eq(84));
        LOADER.reload(Map.of(BLOCK, """
                {"rules":[{"id":"details","visible_when":{"key":"upgrade.valid","op":"eq","value":false}}]}
                """));
        clearInvocations(fixture.graphics);
        fixture.render(screen, 181, 68);
        verify(fixture.graphics, never()).renderTooltip(eq(fixture.font), anyList(), anyInt(), anyInt());
    }

    @Test
    void upgradeReloadKeepsHandlerWritableBoundaryAndOriginalQuickMoveRanges() throws Exception {
        var screen = upgrade(6, 3);
        var menu = screen.getMenu();
        var held = new ItemStack(Items.IRON_INGOT, 4);
        var tail = new ItemStack(Items.DIAMOND, 3);
        fixture.inventory.setItem(9, held);
        menu.slots.get(5).set(tail);
        var handler = ((SlotItemHandler) menu.slots.getFirst()).getItemHandler();
        String template = """
                {"window":{"width":234,"height":226},"rules":[
                  {"id":"upgrade.slots","columns":2,"x":12,"y":20,"width":36,"height":54,"visible_when":{"op":"flag","key":"upgrade.ready"}},
                  {"id":"player.inventory","x":21,"y":130,"width":162,"height":54},
                  {"id":"player.hotbar","x":31,"y":190,"width":162,"height":18}],
                 "elements":[{"kind":"text","layer":"OVERLAY","id":"count","x":240,"y":30,"width":40,"height":12,"floating":true,
                   "text":"{upgrade.installed_count}/{upgrade.slot_count}/{upgrade.bound_count}","visible_when":{"key":"upgrade.ready","op":"flag"}}]}
                """;
        LOADER.reload(Map.of(UpgradeBusMenu.DEFAULT_TEMPLATE, template));
        screen.init(fixture.minecraft, 400, 300);
        assertEquals(234, screen.getXSize());
        assertEquals(226, screen.getYSize());
        assertTrue(screen.uiExclusionAreas().isEmpty());
        assertFalse(menu.slots.get(5).isActive());
        assertSame(tail, menu.slots.get(5).getItem());
        describe(menu);
        screen.containerTick();
        assertEquals("3", binding(screen, "upgrade.writable_count"));
        assertEquals("true", binding(screen, "upgrade.ready"));
        playerSlots(menu, 6, 22, 131, 32, 191);
        for (int i = 0; i < 6; i++) {
            position(menu, i, 13 + i % 2 * 18, 21 + i / 2 * 18);
            assertSame(handler, ((SlotItemHandler) menu.slots.get(i)).getItemHandler());
            assertEquals(i < 3, menu.canDragTo(menu.slots.get(i)));
            assertEquals(i < 3, menu.slots.get(i).mayPlace(held));
        }
        assertEquals(1, screen.uiExclusionAreas().size());
        fixture.render(screen, 0, 0);
        verify(fixture.graphics).drawString(fixture.font, Component.literal("1/6/1"), 0, 0, 0xFFFFFFFF, true);
        for (String invalid : List.of("{", template.replace("\"y\":20", "\"y\":130"),
                template.replace("\"columns\":2", "\"columns\":1"), template.replace("\"x\":12", "\"x\":230"),
                template.replace("\"kind\":\"text\"", "\"kind\":\"button\",\"action\":\"group.toggle\""))) {
            LOADER.reload(Map.of(UpgradeBusMenu.DEFAULT_TEMPLATE, template, BLOCK, invalid));
            assertTrue(screen.uiExclusionAreas().isEmpty());
            assertEquals(176, screen.getXSize());
            assertEquals(213, screen.getYSize());
            assertSame(menu, screen.getMenu());
            assertSame(held, menu.slots.get(6).getItem());
            assertSame(tail, menu.slots.get(5).getItem());
            position(menu, 5, 44, 35);
            playerSlots(menu, 6, 8, 131, 8, 189);
            LOADER.reload(Map.of(BLOCK, template));
            screen.containerTick();
            position(menu, 5, 31, 57);
        }
        assertEquals(4, menu.quickMoveStack(fixture.minecraft.player, 6).getCount());
        assertEquals(4, menu.slots.get(0).getItem().getCount());
        assertEquals(3, menu.quickMoveStack(fixture.minecraft.player, 5).getCount());
        assertEquals(3, fixture.inventory.getItem(8).getCount());
        assertTrue(menu.slots.get(5).getItem().isEmpty());
    }

    @Test
    void originalGroupWidgetsAndKeyboardFollowTheLiveStatus() throws Exception {
        var screen = group();
        var menu = screen.getMenu();
        screen.init(fixture.minecraft, 400, 300);
        assertEquals(176, screen.getXSize());
        assertEquals(166, screen.getYSize());
        playerSlots(menu, 0, 8, 84, 8, 142);
        assertEquals(3, screen.children().size());
        var field = (EditBox) screen.children().getFirst();
        var toggle = (Button) screen.children().get(1);
        var back = (Button) screen.children().getLast();
        assertFalse(toggle.active);
        assertTrue(hasArea(screen, 73, 48, 95, 10));
        assertTrue(hasArea(screen, 119, 60, 50, 20));
        assertTrue(hasArea(screen, 176, 4, 40, 20));
        assertTrue(hasArea(screen, 4, 4, 168, 10));
        assertTrue(hasArea(screen, 6, 24, 164, 10));
        assertTrue(hasArea(screen, 6, 49, 66, 10));
        menu.acceptStatus(groupStatus(1, 17, true));
        screen.containerTick();
        assertEquals("17", field.getValue());
        assertTrue(toggle.active);
        field.setFocused(true);
        field.setValue("25");
        assertTrue(screen.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0));
        verify(menu).requestGroup(25);
        field.setFocused(true);
        field.setValue("0");
        assertTrue(screen.keyPressed(GLFW.GLFW_KEY_KP_ENTER, 0, 0));
        assertEquals("17", field.getValue());
        toggle.onPress();
        verify(menu).requestGroup(-1);
        menu.acceptStatus(groupStatus(2, -1, true));
        screen.containerTick();
        assertFalse(field.active);
        toggle.onPress();
        verify(menu).requestGroup(17);
        menu.acceptStatus(groupStatus(3, 17, false));
        screen.containerTick();
        assertFalse(toggle.active);
        toggle.onPress();
        verify(menu, times(3)).requestGroup(anyInt());
        back.onPress();
        verify(fixture.minecraft.gameMode).handleInventoryButtonClick(1, 0);
        fixture.render(screen, 0, 0);
        verify(fixture.graphics).blit(ResourceLocation.parse("mmcece:textures/gui/numeric_input.png"), 0, 0, 0, 0, 176, 166, 256, 256);
        for (var key : List.of("title", "tooltip", "value")) {
            verify(fixture.graphics).drawString(fixture.font, Component.translatable("menu.mmcece.group." + key), 0, 0, 0xFFFFFF, true);
        }
    }

    @Test
    void namedWidgetsAreLocalToEachCandidateAndIndependentOfRegistrationOrder() {
        var bounds = new UiBounds(0, 0, 176, 166);
        var atlas = new GuiTextures.Atlas(BLOCK, 256, 256);
        var first = new ContainerUiAssembler(UiBlueprint.DEFAULT, bounds, atlas, 400, 300, UiBindingSource.EMPTY);
        var second = new ContainerUiAssembler(UiBlueprint.DEFAULT, bounds, atlas, 400, 300, UiBindingSource.EMPTY);
        var toggle = new UiBounds(119, 60, 50, 20);
        first.button("toggle", Component.empty(), toggle, Action.DISABLED);
        IntegerFields.mount(first, fixture.font, Component.empty(), () -> true);
        IntegerFields.mount(second, fixture.font, Component.empty(), () -> true);

        var field = first.widget("input", EditBox.class);
        field.setValue("57");
        assertSame(first.widget("toggle", Button.class), first.widgets().getFirst().widget());
        assertSame(field, first.widgets().getLast().widget());
        assertEquals("", second.widget("input", EditBox.class).getValue());
        assertThrows(IllegalArgumentException.class, () -> second.widget("toggle", Button.class));
        assertThrows(IllegalArgumentException.class, () -> IntegerFields.mount(first, fixture.font, Component.empty(), () -> true));
        assertEquals("57", first.widget("input", EditBox.class).getValue());
        assertEquals(2, first.widgets().size());
    }

    @Test
    void groupTemplateGuardsEveryWriteAndPreservesTheDraftAcrossAtomicFallback() throws Exception {
        String json = """
                {"window":{"width":240,"height":210},"rules":[
                  {"id":"player.inventory","x":20,"y":110,"width":162,"height":54},
                  {"id":"player.hotbar","x":30,"y":172,"width":162,"height":18},
                  {"id":"back","x":183,"y":8,"width":48,"height":18},
                  {"id":"toggle","visible_when":{"key":"group.editable","op":"flag"}},
                  {"id":"input","x":88,"y":42,"width":90,"height":12}],
                 "elements":[
                  {"kind":"button","id":"step","layer":"FOREGROUND","x":10,"y":85,"width":32,"height":16,"text":"+10","action":"group.delta_+10"},
                  {"kind":"button","id":"minus","layer":"FOREGROUND","x":50,"y":85,"width":32,"height":16,"text":"-100","action":"group.delta_-100"},
                  {"kind":"button","id":"apply","layer":"FOREGROUND","x":90,"y":85,"width":32,"height":16,"text":"OK","action":"group.submit"},
                  {"kind":"button","id":"reset","layer":"FOREGROUND","x":130,"y":85,"width":32,"height":16,"text":"X","action":"group.clear"},
                  {"kind":"button","id":"mode","layer":"FOREGROUND","x":170,"y":85,"width":32,"height":16,"text":"M","action":"group.toggle"},
                  {"kind":"text","id":"info","layer":"OVERLAY","x":250,"y":5,"width":46,"height":10,"floating":true,
                    "text":"{group.id}/{group.preferred}/{group.enabled}","visible_when":{"key":"group.enabled","op":"flag"}}]}
                """;
        var screen = group();
        var menu = screen.getMenu();
        var held = new ItemStack(Items.EMERALD, 5);
        fixture.inventory.setItem(9, held);
        screen.init(fixture.minecraft, 400, 300);
        assertEquals("false", binding(screen, "group.ready"));
        assertEquals(1, screen.uiExclusionAreas().size());
        LOADER.reload(Map.of(GroupInputMenu.DEFAULT_TEMPLATE, json));
        menu.acceptStatus(groupStatus(1, 17, true));
        screen.containerTick();
        assertEquals(240, screen.getXSize());
        assertEquals(210, screen.getYSize());
        assertEquals(3, screen.children().size());
        assertTrue(hasArea(screen, 183, 8, 48, 18));
        assertEquals(1, screen.uiExclusionAreas().size());
        playerSlots(menu, 0, 21, 111, 31, 173);
        var input = (EditBox) screen.children().getFirst();
        assertEquals(168, input.getX());
        assertEquals(87, input.getY());
        assertEquals(90, input.getWidth());
        fixture.render(screen, 0, 0);
        verify(fixture.graphics).drawString(fixture.font, Component.literal("17/17/true"), 0, 0, 0xFFFFFFFF, true);
        input.setFocused(true);
        input.setValue("54");
        click(screen, 15, 90, 1);
        verify(menu, never()).requestGroup(anyInt());
        click(screen, 15, 90, 0);
        verify(menu).requestGroup(27);
        verify(menu, never()).requestGroup(54);
        click(screen, 55, 90, 0);
        verify(menu).requestGroup(1);
        click(screen, 95, 90, 0);
        verify(menu).requestGroup(54);
        click(screen, 135, 90, 0);
        verify(menu).requestGroup(-1);
        menu.acceptStatus(groupStatus(2, -1, true));
        assertTrue(screen.uiExclusionAreas().isEmpty());
        assertEquals("true", binding(screen, "group.is_default"));
        for (int x : List.of(15, 55, 95, 135)) {
            click(screen, x, 90, 0);
        }
        verify(menu, times(4)).requestGroup(anyInt());
        click(screen, 175, 90, 0);
        verify(menu).requestGroup(17);
        menu.acceptStatus(groupStatus(3, 17, false));
        for (int x : List.of(15, 55, 95, 135, 175)) {
            click(screen, x, 90, 0);
        }
        assertFalse(input.active);
        assertFalse(((Button) screen.children().get(1)).visible);
        verify(menu, times(5)).requestGroup(anyInt());
        menu.acceptStatus(groupStatus(4, Integer.MAX_VALUE - 1, true));
        click(screen, 15, 90, 0);
        verify(menu).requestGroup(Integer.MAX_VALUE);
        input.setValue("48");
        for (String invalid : List.of(json.replace("group.submit", "upgrade.scroll_up"), json.replace("\"x\":250", "\"x\":5000"),
                json.replace("\"y\":172", "\"y\":125"), json.replace("\"x\":88", "\"x\":230"),
                json.replace("\"floating\":true", "\"floating\":false"))) {
            assertTrue(screen.mouseClicked(95, 135, 1));
            LOADER.reload(Map.of(GroupInputMenu.DEFAULT_TEMPLATE, invalid));
            assertTrue(screen.mouseDragged(95, 135, 1, 0, 1));
            assertTrue(screen.mouseReleased(95, 135, 1));
            assertEquals(176, screen.getXSize());
            assertEquals(166, screen.getYSize());
            assertEquals(3, screen.children().size());
            assertEquals("48", ((EditBox) screen.children().getFirst()).getValue());
            assertSame(menu, screen.getMenu());
            assertSame(held, menu.slots.getFirst().getItem());
            playerSlots(menu, 0, 8, 84, 8, 142);
            LOADER.reload(Map.of(GroupInputMenu.DEFAULT_TEMPLATE, json));
            screen.containerTick();
            assertEquals(240, screen.getXSize());
        }
        LOADER.reload(Map.of());
        screen.containerTick();
        var restored = (EditBox) screen.children().getFirst();
        restored.setFocused(true);
        screen.mouseClicked(120, 80, 0);
        verify(menu).requestGroup(48);
        assertEquals(5, menu.quickMoveStack(fixture.minecraft.player, 0).getCount());
        assertEquals(5, fixture.inventory.getItem(0).getCount());
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void legacyTemplatesKeepDataSlotsInventoryAndQuickMoveThroughReloadAndRejection(Kind kind) throws Exception {
        var screen = legacy(kind);
        var menu = screen.getMenu();
        int count = kind.machineSlots();
        var held = new ItemStack(Items.APPLE, 4);
        fixture.inventory.setItem(0, held);
        var internal = new ItemStack(Items.DIAMOND);
        if (count > 0) {
            menu.slots.getFirst().set(internal);
        }
        value(menu, 0, 100_000);
        value(menu, 1, 200_000);
        String grid = count == 0 ? """
                {"id":"gauge","x":7,"y":85,"width":140,"height":6}
                """ : """
                {"id":"legacy.slots","columns":1,"x":195,"y":10,"width":18,"height":72,"visible_when":{"key":"legacy.amount","op":"gt","value":0}}
                """;
        String json = """
                {"window":{"width":230,"height":215},"layout":"absolute",
                 "style":{"background":{"texture":"addon:textures/gui/skin.png","u":0,"v":0,"width":18,"height":18,"border":3}},
                 "rules":[%s,{"id":"player.inventory","x":30,"y":120,"width":162,"height":54},
                  {"id":"player.hotbar","x":25,"y":181,"width":162,"height":18}],
                 "elements":[
                  {"kind":"text","layer":"OVERLAY","id":"quantity","x":232,"y":13,"width":90,"height":10,"floating":true,
                   "text":"{legacy.kind}/{legacy.amount}/{legacy.capacity}","visible_when":{"op":"gt","key":"legacy.ratio","value":0}},
                  {"kind":"progress","layer":"FOREGROUND","id":"progress","x":8,"y":99,"width":120,"height":7,
                   "color":4278256131,"direction":"LEFT_TO_RIGHT","binding":"legacy.ratio"}]}
                """.formatted(grid);
        LOADER.reload(Map.of(LegacyHatchMenu.DEFAULT_TEMPLATE, json.replace("230", "250")));
        screen.init(fixture.minecraft, 400, 300);
        assertEquals(250, screen.getXSize());
        LOADER.reload(Map.of(LegacyHatchMenu.DEFAULT_TEMPLATE, json.replace("230", "250"), menu.templateId(), json));
        assertEquals(1, screen.uiExclusionAreas().size());
        assertEquals(230, screen.getXSize());
        assertEquals(215, screen.getYSize());
        playerSlots(menu, count, 31, 121, 26, 182);
        for (int i = 0; i < count; i++) {
            position(menu, i, 196, 11 + 18 * i);
        }
        fixture.render(screen, 95, 130);
        verify(fixture.graphics).fill(0, 0, 60, 7, 0xFF010203);
        verify(fixture.graphics).drawString(fixture.font, Component.literal(kind.name() + "/100000/200000"), 0, 0, 0xFFFFFFFF, true);
        if (kind == Kind.STARLIGHT) {
            verify(fixture.graphics).fill(0, 0, 70, 6, 0xFF8CA6EB);
            verify(fixture.graphics).renderTooltip(eq(fixture.font), any(Component.class), eq(95), eq(130));
        }
        value(menu, 0, 0);
        screen.containerTick();
        assertTrue(screen.uiExclusionAreas().isEmpty());
        if (count > 0) {
            assertFalse(menu.slots.getFirst().isActive());
            assertSame(internal, menu.slots.getFirst().getItem());
        }
        value(menu, 0, 100_000);
        for (String invalid : List.of("{", json.replace("absolute", "tabs"), json.replace("\"y\":181", "\"y\":140"),
                json.replace("\"kind\":\"text\"", "\"kind\":\"button\",\"action\":\"upgrade.scroll_down\""))) {
            LOADER.reload(Map.of(menu.templateId(), invalid, LegacyHatchMenu.DEFAULT_TEMPLATE, json));
            screen.containerTick();
            assertEquals(176, screen.getXSize());
            assertEquals(166, screen.getYSize());
            assertTrue(screen.uiExclusionAreas().isEmpty());
            playerSlots(menu, count, 8, 84, 8, 142);
            assertSame(menu, screen.getMenu());
            assertSame(held, menu.slots.get(count + 27).getItem());
            if (count > 0) {
                assertSame(internal, menu.slots.getFirst().getItem());
                position(menu, 0, kind.slotX(0), kind.slotY());
            }
            assertEquals(100_000, menu.value(0));
            LOADER.reload(Map.of(menu.templateId(), json));
            screen.containerTick();
            assertEquals(230, screen.getXSize());
        }
        if (count > 0) {
            assertEquals(1, menu.quickMoveStack(fixture.minecraft.player, 0).getCount());
            assertTrue(fixture.inventory.getItem(8).is(Items.DIAMOND));
        }
        assertEquals(4, menu.quickMoveStack(fixture.minecraft.player, count + 27).getCount());
        assertEquals(4, menu.slots.getFirst().getItem().getCount());
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void legacyDefaultSlotsAtlasAndLabels(Kind kind) throws Exception {
        var screen = legacy(kind);
        var menu = screen.getMenu();
        screen.init(fixture.minecraft, 400, 300);
        assertEquals(176, screen.getXSize());
        assertEquals(166, screen.getYSize());
        assertTrue(screen.uiExclusionAreas().isEmpty());
        int count = switch (kind) {
            case LIFE_ESSENCE -> 1;
            case COMPRESSED_AIR -> 4;
            case STARLIGHT -> 0;
        };
        playerSlots(menu, count, 8, 84, 8, 142);
        for (int i = 0; i < count; i++) {
            position(menu, i, count == 1 ? 81 : 48 + 18 * i, count == 1 ? 30 : 29);
        }
        value(menu, 0, 1500);
        value(menu, 1, 3000);
        value(menu, 2, 500);
        value(menu, 3, 250);
        fixture.render(screen, 120, 138);
        String texture = kind == Kind.STARLIGHT ? "gui_starlightinputhatch" : "inventory_tiny";
        verify(fixture.graphics).blit(ResourceLocation.parse("mmcece:textures/gui/" + texture + ".png"), 0, 0, 0, 0, 176, 166, 256, 256);
        assertTrue(hasArea(screen, 0, 6, 176, 10));
        verify(fixture.graphics).drawString(fixture.font, "Hatch", 88, 0, 0x404040, false);
        switch (kind) {
            case LIFE_ESSENCE -> {
                assertTrue(hasArea(screen, 0, 53, 176, 10));
                assertTrue(hasArea(screen, 8, 73, 160, 10));
                verify(fixture.graphics).drawString(fixture.font, Component.translatable("message.mmcece.life_essence.stock", 1500, 3000), 88, 0, 0x404040, false);
            }
            case COMPRESSED_AIR -> {
                assertTrue(hasArea(screen, 53, 19, 115, 10));
                assertTrue(hasArea(screen, 7, 29, 40, 40));
                verify(fixture.graphics).fill(0, 0, 162, 55, 0xFFC6C6C6);
                for (int x = 40; x < 112; x += 18) {
                    verify(fixture.graphics).fill(x, 10, x + 18, 28, 0xFFFFFFFF);
                }
            }
            case STARLIGHT -> {
                for (int y = 24; y <= 48; y += 12) {
                    assertTrue(hasArea(screen, 8, y, 160, 10));
                }
                assertTrue(hasArea(screen, 6, 69, 165, 10));
                verify(fixture.graphics).fill(0, 0, 82, 10, 0xFF8CA6EB);
                verify(fixture.graphics).renderTooltip(eq(fixture.font), any(Component.class), eq(120), eq(138));
            }
        }
    }

    @Test
    void airGaugeUsesSignedAirVolumeAndBothPressureThresholds() throws Exception {
        var screen = legacy(Kind.COMPRESSED_AIR);
        var menu = screen.getMenu();
        screen.init(fixture.minecraft, 400, 300);
        value(menu, 0, -500);
        value(menu, 1, 1000);
        value(menu, 2, Float.floatToIntBits(5.5F));
        value(menu, 3, Float.floatToIntBits(7.5F));
        assertEquals("-0.5", binding(screen, "legacy.pressure"));
        assertEquals("0.0", binding(screen, "legacy.ratio"));
        assertEquals("", binding(screen, "legacy.attuned"));
        var mods = mock(ModList.class);
        when(mods.isLoaded("pneumaticcraft")).thenReturn(true);
        try (var modList = mockStatic(ModList.class); var gauge = mockStatic(CompressedAirGauge.class)) {
            modList.when(ModList::get).thenReturn(mods);
            fixture.render(screen, 0, 0);
            gauge.verify(() -> CompressedAirGauge.render(fixture.graphics, fixture.font, -.5F, 5.5F, 7.5F, 139, 116));
            LOADER.reload(Map.of(menu.templateId(), """
                    {"rules":[{"id":"pressure","x":10,"y":21,"width":36,"height":36}]}
                    """));
            fixture.render(screen, 0, 0);
            gauge.verify(() -> CompressedAirGauge.render(fixture.graphics, fixture.font, -.5F, 5.5F, 7.5F, 140, 106));
            value(menu, 1, 0);
            fixture.render(screen, 0, 0);
            gauge.verifyNoMoreInteractions();
        }
    }

    @Test
    void upgradeAndHatchRightClicksStillSplitTheSameBackingStacks() throws Exception {
        var bus = upgrade(3, 3);
        var hatch = legacy(Kind.LIFE_ESSENCE);
        for (AuxiliaryScreen<?> screen : List.of(bus, hatch)) {
            var menu = screen.getMenu();
            String id = screen == bus ? "upgrade.slots" : "legacy.slots";
            LOADER.reload(Map.of(menu.templateId(), """
                    {"rules":[{"id":"%s","x":16,"y":20,"width":54,"height":18}]}
                    """.formatted(id)));
            screen.init(fixture.minecraft, 400, 300);
            position(menu, 0, 17, 21);
            menu.slots.getFirst().set(new ItemStack(Items.DIAMOND, 5));
            menu.clicked(0, 1, ClickType.PICKUP, fixture.minecraft.player);
            assertEquals(2, menu.slots.getFirst().getItem().getCount());
            assertEquals(3, menu.getCarried().getCount());
            LOADER.reload(Map.of());
            screen.containerTick();
            assertEquals(3, menu.getCarried().getCount());
            menu.clicked(0, 1, ClickType.PICKUP, fixture.minecraft.player);
            assertEquals(3, menu.slots.getFirst().getItem().getCount());
            assertEquals(2, menu.getCarried().getCount());
        }
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void registeredHatchTitleSelectsTheDedicatedTemplateOnlyForItsOwnKind(Kind kind) throws Exception {
        var id = ResourceLocation.parse(switch (kind) {
            case LIFE_ESSENCE -> "mmcece:life_essence_output_hatch";
            case COMPRESSED_AIR -> "mmcece:compressed_air_input_hatch";
            case STARLIGHT -> "mmcece:starlight_input_hatch_brilliant";
        });
        String key = "block.mmcece." + id.getPath();
        var block = mock(MMBaseBlock.class);
        when(block.getDescriptionId()).thenReturn(key);
        BlockEntry<? extends MMBaseBlock<?>, ?> definition = mock();
        doReturn(block).when(definition).get();
        doReturn(id).when(definition).id();
        var title = Component.translatable(key);
        try (var registry = mockStatic(MachineRegistries.class, CALLS_REAL_METHODS)) {
            registry.when(() -> MachineRegistries.tickingRecipeHatch(id.getPath())).thenReturn(definition);
            assertNull(kind.blockId(Component.translatable(key + "_missing")));
            assertNull(kind.blockId(title));
            when(definition.isBound()).thenReturn(true);
            var menu = legacy(kind).getMenu();
            var screen = new LegacyHatchScreen(menu, fixture.inventory, title);
            String generic = "{\"window\":{\"width\":210,\"height\":210}}";
            LOADER.reload(Map.of(menu.templateId(), generic, id, generic.replace("210", "230")));
            screen.init(fixture.minecraft, 400, 300);
            assertEquals(230, screen.getXSize());
            assertNull(kind.blockId(Component.literal(key)));
            for (var other : Kind.values()) {
                if (other != kind) {
                    assertNull(other.blockId(title));
                }
            }
            LOADER.reload(Map.of(menu.templateId(), generic, id, "{"));
            screen.containerTick();
            assertEquals(176, screen.getXSize());
            LOADER.reload(Map.of(menu.templateId(), generic));
            screen.containerTick();
            assertEquals(210, screen.getXSize());
        }
    }

    @Test
    void resourceManagerReloadMovesAndRestoresAllOpenReplicasWithoutReopening() throws Exception {
        var manager = mock(ResourceManager.class);
        byte[] json = "{\"window\":{\"width\":234,\"height\":240}}".getBytes(StandardCharsets.UTF_8);
        var screens = List.<AuxiliaryScreen<?>>of(upgrade(3, 2), group(), legacy(Kind.LIFE_ESSENCE), legacy(Kind.COMPRESSED_AIR), legacy(Kind.STARLIGHT));
        var stack = new ItemStack(Items.APPLE, 5);
        fixture.inventory.setItem(0, stack);
        for (var screen : screens) {
            var menu = screen.getMenu();
            var id = menu.templateId();
            var file = id.withPath("mmce_ui/" + id.getPath() + ".json");
            screen.init(fixture.minecraft, 400, 300);
            int originalY = menu.slots.getLast().y;
            when(manager.listResources(eq("mmce_ui"), any())).thenReturn(Map.of(file, new Resource(null, () -> new ByteArrayInputStream(json))));
            LOADER.onResourceManagerReload(manager);
            screen.containerTick();
            assertEquals(234, screen.getXSize());
            assertEquals(216, menu.slots.getLast().y);
            assertSame(stack, menu.slots.get(menu.slots.size() - 9).getItem());
            when(manager.listResources(eq("mmce_ui"), any())).thenReturn(Map.of());
            LOADER.onResourceManagerReload(manager);
            screen.uiExclusionAreas();
            assertEquals(176, screen.getXSize());
            assertSame(menu, screen.getMenu());
            assertEquals(originalY, menu.slots.getLast().y);
            assertSame(stack, menu.slots.get(menu.slots.size() - 9).getItem());
        }
    }

    @Test
    void jeiAndEmiReadLiveExclusionsFromEveryRegisteredScreen() throws Exception {
        var jei = mock(IGuiHandlerRegistration.class);
        new MachineJeiPlugin().registerGuiHandlers(jei);
        var emi = mock(EmiRegistry.class);
        try (var client = mockStatic(Minecraft.class); var preview = mockStatic(EmiPreviewInput.class)) {
            var empty = mock(Minecraft.class);
            client.when(Minecraft::getInstance).thenReturn(empty);
            new MachineEmiPlugin().register(emi);
        }
        overlays(jei, emi, UpgradeBusScreen.class, upgrade(3, 3));
        overlays(jei, emi, GroupInputScreen.class, group());
        for (var kind : Kind.values()) {
            overlays(jei, emi, LegacyHatchScreen.class, legacy(kind));
        }
    }

    private <S extends AuxiliaryScreen<?>> void overlays(IGuiHandlerRegistration jei, EmiRegistry emi, Class<S> type, S screen) {
        ArgumentCaptor<IGuiContainerHandler<S>> handler = ArgumentCaptor.captor();
        ArgumentCaptor<EmiExclusionArea<S>> exclusion = ArgumentCaptor.captor();
        verify(jei).addGuiContainerHandler(eq(type), handler.capture());
        verify(emi).addExclusionArea(eq(type), exclusion.capture());
        screen.init(fixture.minecraft, 400, 300);
        for (boolean custom : List.of(false, true, false)) {
            LOADER.reload(custom ? Map.of(screen.getMenu().templateId(), """
                    {"window":{"width":220,"height":240},"elements":[
                      {"kind":"text","id":"side","layer":"OVERLAY","floating":true,"text":"info","x":-36,"y":15,"width":34,"height":12}]}
                    """) : Map.of());
            var expected = new ArrayList<Bounds>();
            if (custom) {
                expected.add(new Bounds(54, 45, 34, 12));
            }
            if (screen instanceof GroupInputScreen) {
                expected.add(custom ? new Bounds(310, 34, 40, 20) : new Bounds(288, 71, 40, 20));
            }
            var actual = new ArrayList<Bounds>();
            exclusion.getValue().addExclusionArea(screen, actual::add);
            assertEquals(expected, actual);
            assertEquals(expected, handler.getValue().getGuiExtraAreas(screen).stream()
                    .map(area -> new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight())).toList());
        }
        screen.removed();
        assertTrue(screen.uiExclusionAreas().isEmpty());
    }
}
