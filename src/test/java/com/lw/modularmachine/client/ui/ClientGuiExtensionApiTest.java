package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.api.client.gui.GuiActionView;
import com.lw.modularmachine.api.client.gui.GuiDrawContext;
import com.lw.modularmachine.api.client.gui.GuiLayer;
import com.lw.modularmachine.api.client.gui.GuiLayoutMode;
import com.lw.modularmachine.api.client.gui.GuiNineSlice;
import com.lw.modularmachine.api.client.gui.GuiProgressFill;
import com.lw.modularmachine.api.client.gui.GuiRect;
import com.lw.modularmachine.api.client.gui.GuiStateView;
import com.lw.modularmachine.api.client.gui.GuiTextureRegion;
import com.lw.modularmachine.api.client.gui.MachineGuiBuilder;
import com.lw.modularmachine.api.client.gui.MachineGuiExtensions;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.client.ui.template.UiStyle;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.controller.ControllerMenu;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;

import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.neoforged.fml.loading.LoadingModList;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClientGuiExtensionApiTest {

    private static final ResourceLocation MIXED = ResourceLocation.parse("mmcece_testaddon:mixed_hatch");
    private static final ResourceLocation CONTROLLER = ResourceLocation.parse("mmcece:machine_controller");
    private static final ResourceLocation PNG = ResourceLocation.parse("mmcece_testaddon:textures/test.png");
    private static final String ACTIVATE = "gauge_water.activate";
    private final UiTemplateLoader loader = UiTemplateLoader.INSTANCE;
    private final HatchUiAutoAssembler assembler = new HatchUiAutoAssembler(loader);
    private final AtomicBoolean enabled = new AtomicBoolean();
    private final AtomicInteger calls = new AtomicInteger();
    private final UiBindingSource bindings = UiBindingSource.snapshot(Map.of(
            "ready", new UiBindingValue.BooleanValue(true), "gauge_water.amount", new UiBindingValue.LongValue(75),
            "gauge_water.ratio", new UiBindingValue.DoubleValue(.75), "gauge_water.label", new UiBindingValue.TextValue("Water")));
    private final List<MachineGuiExtensions.Registration> registrations = new ArrayList<>();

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
        registrations.forEach(MachineGuiExtensions.Registration::close);
        loader.reload(Map.of());
    }

    private MachineGuiExtensions.Registration register(ResourceLocation id, Consumer<MachineGuiBuilder> customize) {
        var registration = MachineGuiExtensions.register(id, customize);
        registrations.add(registration);
        return registration;
    }

    private HatchUiAutoAssembler.Screen open() {
        var definition = HatchBuilder.create("mixed_hatch").itemInput("items", HatchTier.ITEMS.get(2)).fluidInput("water", HatchTier.FLUIDS.getFirst()).build();
        var slots = HatchItemSlots.create(definition, Map.of("items", new HatchItemSlots.Size(9, 8)));
        var actions = new HatchUiActions(Map.of(ACTIVATE, new Action(enabled::get, calls::incrementAndGet), "another", new Action(() -> true, () -> fail("wrong action"))),
                (module, action, payload) -> fail("unexpected packet"));
        var host = new HatchUiAutoAssembler.Host(MIXED, definition, slots.plan(), slots.channels(), bindings, actions);
        return assembler.assemble(host, 400, 300, ignored -> {});
    }

    private static void mixed(MachineGuiBuilder gui) {
        gui.window(240, 210).layout(GuiLayoutMode.ABSOLUTE)
                .region("items", new GuiRect(10, 10, 90, 54), 4, true)
                .region("water", new GuiRect(114, 10, 20, 60), 0, s -> s.flag("ready"))
                .region("player.inventory", new GuiRect(18, 80, 126, 90), 6, true)
                .region("player.hotbar", new GuiRect(28, 178, 162, 18), 9, true);
    }

    private static boolean press(HatchUiAutoAssembler.Screen screen, int x, int button) {
        var window = screen.panel().bounds();
        return screen.root().dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, window.x() + x, window.y() + 8, button, 0, 0));
    }

    @Test
    void fullIdReordersPhysicalSlotsAndReloadMergesWholeRulesAndFreshDecorators() {
        register(ResourceLocation.parse("other:mixed_hatch"), gui -> fail("wrong namespace"));
        var builds = new AtomicInteger();
        var retained = new AtomicReference<MachineGuiBuilder>();
        register(MIXED, gui -> {
            builds.incrementAndGet();
            retained.set(gui);
            mixed(gui);
            gui.at(GuiLayer.OVERLAY, new GuiRect(-22, 5, 20, 12)).floating().button("Water", ACTIVATE);
        });
        var initial = open();
        assertThrows(IllegalStateException.class, () -> retained.get().window(1, 1));
        assertEquals(new UiBounds(80, 45, 240, 210), initial.panel().bounds());
        assertNull(initial.tabs());
        assertEquals(45, initial.positions().size());
        assertEquals(new Position(11, 29), initial.positions().get(4));
        assertFalse(initial.plan().writable(8));
        assertEquals(new Position(19, 99), initial.positions().get(15));
        assertEquals(new Position(29, 179), initial.positions().get(36));
        loader.reload(Map.of(MIXED, """
                {"window":{"width":260,"height":220},"layout":"absolute",
                 "rules":[{"id":"items","x":20,"y":18,"width":72,"height":54,"columns":3}],
                 "elements":[{"id":"label","kind":"text","text":"JSON","x":-46,"y":4,"width":20,"height":12,"layer":"OVERLAY","floating":true}]}
                """));
        var changed = open();
        assertTrue(changed.generation() > initial.generation());
        assertEquals(new UiBounds(70, 40, 260, 220), changed.panel().bounds());
        assertEquals(new Position(21, 37), changed.positions().get(3));
        assertEquals(new Position(19, 99), changed.positions().get(15));
        assertEquals(2, changed.root().exclusionAreas().size());
        assertTrue(changed.root().covers(49, 46));
        loader.reload(Map.of());
        var restored = open();
        assertEquals(initial.positions(), restored.positions());
        assertEquals(1, restored.root().exclusionAreas().size());
        assertEquals(3, builds.get());
    }

    @Test
    void fourPaintHooksSeeLocalCoordinatesAndShortLivedBindingsAndIsolateFailures() {
        var drawn = new ArrayList<GuiLayer>();
        var state = new AtomicReference<GuiStateView>();
        var retained = new AtomicReference<GuiDrawContext>();
        var labels = new AtomicInteger();
        var tips = new AtomicInteger();
        var area = new GuiRect(154, 30, 32, 16);
        register(MIXED, gui -> {
            mixed(gui);
            gui.addExclusion(new GuiRect(-40, 7, 12, 14));
            gui.at(GuiLayer.BACKGROUND, area).gradient(0xFF123456, 0xFF332211, true);
            gui.at(GuiLayer.BEHIND_SLOTS, area).texture(new GuiTextureRegion(PNG, 96, 48, 0, 0, 3, 32, 0, 2, null));
            var slice = new GuiNineSlice(PNG, 0, 0, 16, 12, 96, 48, 2, 2, 2, 2);
            gui.at(GuiLayer.FOREGROUND, area).nineSlice(slice);
            for (var texture : new GuiNineSlice[] { null, slice }) {
                gui.at(GuiLayer.FOREGROUND, area).progress(new GuiProgressFill("gauge_water.ratio", GuiProgressFill.Direction.BOTTOM_TO_TOP, -1, texture));
            }
            gui.at(GuiLayer.FOREGROUND, area).visibleWhen(s -> s.flag("ready")).text(s -> {
                labels.incrementAndGet();
                return Component.literal(s.text("gauge_water.label"));
            }, -1, false);
            gui.at(GuiLayer.OVERLAY, area).tooltip(s -> {
                tips.incrementAndGet();
                return List.of(Component.literal(s.text("gauge_water.amount")));
            });
            gui.at(GuiLayer.OVERLAY, area).text(s -> null, -1, false);
            gui.at(GuiLayer.OVERLAY, area).tooltip(s -> { throw new IllegalArgumentException(); });
            gui.at(GuiLayer.OVERLAY, area).visibleWhen(s -> { throw new IllegalArgumentException(); }).draw(c -> fail());
            gui.at(GuiLayer.BACKGROUND, area).draw(c -> {
                c.addExclusion(new GuiRect(-72, 5, 16, 14));
                c.graphics().pose().pushPose();
                c.graphics().pose().translate(12, 13, 14);
                c.graphics().enableScissor(2, 3, 7, 9);
                throw new IllegalStateException("failed paint");
            });
            for (var layer : GuiLayer.values()) {
                gui.at(layer, area).draw(c -> {
                    assertEquals(area, c.bounds());
                    assertEquals(240, c.windowWidth());
                    assertEquals(210, c.windowHeight());
                    assertEquals(3, c.mouseX());
                    assertEquals(4, c.mouseY());
                    assertEquals(.5F, c.partialTick());
                    assertTrue(c.state().has("ready"));
                    assertFalse(c.state().has(null));
                    assertEquals(0, c.state().number("missing"));
                    assertEquals(.75, c.state().ratio("gauge_water.ratio"));
                    assertEquals(1, c.state().ratio("gauge_water.amount"));
                    assertEquals("Water", c.state().text("gauge_water.label"));
                    if (layer == GuiLayer.OVERLAY && drawn.size() == 3) {
                        c.addExclusion(new GuiRect(-20, 5, 16, 14));
                    }
                    retained.set(c);
                    state.set(c.state());
                    drawn.add(layer);
                });
            }
        });
        var screen = open();
        var root = screen.root();
        var graphics = mock(GuiGraphics.class);
        var font = mock(Font.class);
        when(graphics.pose()).thenReturn(new PoseStack());
        var minecraft = mock(Minecraft.class);
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS); var buffers = mockConstruction(Tesselator.class); var renderer = mockStatic(RenderSystem.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            renderer.when(RenderSystem::getShaderColor).thenReturn(new float[] { 1, 1, 1, 1 });
            for (int frame = 0; frame < 2; frame++) {
                root.beginFrame();
                for (var layer : UiLayer.values()) {
                    root.render(layer, graphics, font, 237, 79, 4, .5F);
                }
                root.endFrame();
                assertEquals(frame == 0, root.covers(61, 51));
                assertFalse(root.covers(9, 51));
                assertTrue(root.covers(41, 53));
            }
        }
        assertEquals(List.of(GuiLayer.values()), drawn.subList(0, 4));
        assertEquals(8, drawn.size());
        assertEquals(2, labels.get());
        assertEquals(2, tips.get());
        assertFalse(state.get().has("ready"));
        assertThrows(IllegalStateException.class, () -> retained.get().addExclusion(area));
        verify(graphics, times(2)).blit(PNG, 0, 0, 64, 0, 32, 16, 96, 48);
        verify(graphics, times(2)).enableScissor(2, 3, 7, 9);
        var invocations = mockingDetails(graphics).getInvocations();
        var opened = invocations.stream().filter(i -> i.getMethod().getName().equals("enableScissor")).count();
        assertEquals(opened, invocations.stream().filter(i -> i.getMethod().getName().equals("disableScissor")).count());
        assertTrue(graphics.pose().clear());
    }

    @Test
    void floatingPressIsConsumedAndCanOnlyCommitOneAuthorizedActionAfterSuccessfulReturn() {
        var retained = new AtomicReference<GuiActionView>();
        register(MIXED, gui -> {
            mixed(gui);
            gui.at(GuiLayer.OVERLAY, new GuiRect(-25, 4, 20, 16)).floating().button("Run", ACTIVATE, view -> {
                retained.set(view);
                assertTrue(view.has(ACTIVATE));
                assertTrue(view.isAvailable(ACTIVATE));
                assertFalse(view.isAvailable(null));
                assertFalse(view.trigger("another"));
                assertFalse(view.trigger("send_packet"));
                assertTrue(view.trigger(ACTIVATE));
                assertFalse(view.trigger(ACTIVATE));
            });
            gui.at(GuiLayer.OVERLAY, new GuiRect(5, 4, 20, 16)).button("Invalid", "send_packet");
            gui.at(GuiLayer.OVERLAY, new GuiRect(30, 4, 20, 16)).button("Fail", ACTIVATE, view -> {
                view.trigger(ACTIVATE);
                throw new IllegalStateException();
            });
            gui.at(GuiLayer.OVERLAY, new GuiRect(55, 4, 20, 16)).button("Revoke", ACTIVATE, view -> {
                view.trigger(ACTIVATE);
                enabled.set(false);
            });
        });
        var screen = open();
        assertTrue(screen.root().covers(61, 54));
        assertTrue(press(screen, -20, 0));
        assertNull(retained.get());
        enabled.set(true);
        assertTrue(press(screen, -20, 1));
        assertTrue(press(screen, 6, 0));
        assertTrue(press(screen, 31, 0));
        assertTrue(press(screen, 56, 0));
        assertEquals(0, calls.get());
        enabled.set(true);
        assertTrue(press(screen, -20, 0));
        assertEquals(1, calls.get());
        assertFalse(retained.get().isAvailable(ACTIVATE));
        assertFalse(retained.get().trigger(ACTIVATE));
    }

    @Test
    void invalidJavaOrJsonRejectsTheCompleteTreeIncludingHiddenGridsAndDecorations() {
        var baseline = open();
        List<Consumer<MachineGuiBuilder>> invalid = List.of(
                gui -> { throw new IllegalStateException(); }, gui -> gui.window(-1, 80),
                gui -> gui.region("unknown", new GuiRect(1, 1, 18, 18)),
                gui -> gui.region("water", new GuiRect(10, 10, 20, 40), 0, false),
                gui -> gui.region("items", new GuiRect(10, 10, 72, 54), 5, true),
                gui -> gui.at(GuiLayer.OVERLAY, new GuiRect(-4, 0, 10, 10)).button("Off", ACTIVATE),
                gui -> gui.at(GuiLayer.OVERLAY, new GuiRect(0, 0, 32, 16)).texture(new GuiTextureRegion(PNG, 64, 16, 0, 0, 3, 32, 0, 1, null)),
                gui -> gui.at(GuiLayer.OVERLAY, new GuiRect(1, 1, 10, 10)).nineSlice(new GuiNineSlice(PNG, 4097, 16, 1)),
                gui -> gui.at(GuiLayer.OVERLAY, new GuiRect(1, 1, 10, 10)).texture(new GuiTextureRegion(PNG.withPath("textures/../bad.png"), 16, 16, 0, 0)),
                gui -> {
                    for (int i = 0; i < 129; i++) {
                        gui.addExclusion(new GuiRect(-20, 1, 16, 16));
                    }
                });
        for (var bad : invalid) {
            register(MIXED, gui -> {
                mixed(gui);
                gui.addExclusion(new GuiRect(-40, 4, 14, 14));
                bad.accept(gui);
            });
            var safe = open();
            assertEquals(baseline.panel().bounds(), safe.panel().bounds());
            assertEquals(baseline.positions(), safe.positions());
            assertTrue(safe.root().exclusionAreas().isEmpty());
        }
        register(MIXED, ClientGuiExtensionApiTest::mixed);
        loader.reload(Map.of(MIXED, "{"));
        assertEquals(baseline.positions(), open().positions());
        loader.reload(Map.of(MIXED, "{\"window\":{\"width\":45,\"height\":90}}"));
        assertEquals(baseline.positions(), open().positions());
    }

    @Test
    void tabsAndTheExistingHatchOverrideShareOnePhysicalPlan() {
        var mounted = new AtomicInteger();
        assembler.register(MIXED, new UiBlueprint(Map.of(), null, panel -> mounted.incrementAndGet(),
                new UiBounds(0, 0, 220, 210), UiStyle.DEFAULT));
        var registration = register(MIXED, gui -> gui.layout(GuiLayoutMode.TABS));
        var screen = open();
        assertEquals(220, screen.panel().bounds().width());
        assertEquals(1, mounted.get());
        assertNotNull(screen.tabs());
        var initial = screen.positions();
        assertEquals(45, initial.size());
        screen.tabs().select(1);
        assertEquals(36, screen.positions().size());
        assertFalse(screen.plan().writable(8));
        screen.tabs().select(0);
        assertEquals(initial, screen.positions());
        registration.close();
        assertNull(open().tabs());
        assertEquals(2, mounted.get());
    }

    @Test
    void actualPngHeaderIsCheckedAgainOnReload() {
        register(MIXED, gui -> {
            mixed(gui);
            gui.at(GuiLayer.OVERLAY, new GuiRect(8, 8, 12, 12)).texture(new GuiTextureRegion(PNG, 96, 48, 0, 0));
        });
        var manager = mock(ResourceManager.class);
        when(manager.listResources(eq("mmce_ui"), any())).thenReturn(Map.of());
        var header = ByteBuffer.allocate(24).putLong(0x89504E470D0A1A0AL).putInt(13).putInt(0x49484452).putInt(96).putInt(48).array();
        when(manager.getResource(PNG)).thenReturn(Optional.of(new Resource(null, () -> new ByteArrayInputStream(header))));
        loader.onResourceManagerReload(manager);
        assertEquals(240, open().panel().bounds().width());
        header[19] = 64;
        loader.onResourceManagerReload(manager);
        assertEquals(176, open().panel().bounds().width());
    }

    @Test
    void controllerResolvesJavaAndResourcePackIndependentlyAndRevokesOnlyCurrentRegistration() {
        var menu = mock(ControllerMenu.class);
        var block = ResourceLocation.parse("addon:dedicated");
        when(menu.templateId()).thenReturn(block);
        var old = register(CONTROLLER, gui -> gui.window(210, 240));
        var generic = register(CONTROLLER, gui -> gui.window(220, 240)
                .region("blueprint", new GuiRect(190, 10, 18, 18))
                .region("player.inventory", new GuiRect(20, 120, 162, 54), 9, true)
                .region("player.hotbar", new GuiRect(20, 190, 162, 18), 9, false));
        old.close();
        var initial = controller(menu);
        assertEquals(220, initial.panel().bounds().width());
        assertEquals(new Position(21, 121), initial.root().slotPositions().get(0));
        assertEquals(new Position(191, 11), initial.root().slotPositions().get(36));
        assertFalse(initial.root().slotPositions().containsKey(27));
        loader.reload(Map.of(block, "{\"window\":{\"width\":260,\"height\":250}}"));
        assertEquals(new Position(191, 11), controller(menu).root().slotPositions().get(36));
        assertEquals(260, controller(menu).panel().bounds().width());
        var specific = register(block, gui -> gui.region("blueprint", new GuiRect(60, 10, 18, 18)));
        loader.reload(Map.of(CONTROLLER, "{\"window\":{\"width\":250,\"height\":240}}"));
        var custom = controller(menu);
        assertEquals(250, custom.panel().bounds().width());
        assertEquals(new Position(61, 11), custom.root().slotPositions().get(36));
        assertEquals(37, custom.root().slotPositions().size());
        specific.close();
        generic.close();
        loader.reload(Map.of());
        assertEquals(176, controller(menu).panel().bounds().width());
    }

    private ControllerUiAssembler controller(ControllerMenu menu) {
        return ControllerUiAssembler.assemble(menu, ControllerUiAssembler.Layout.MACHINE, 400, 300, bindings, Set.of(), Map.of(), ignored -> {});
    }
}
