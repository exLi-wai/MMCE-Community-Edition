package com.lw.modularmachine.integration.kubejs.gui;

import com.lw.modularmachine.api.client.gui.GuiDrawContext;
import com.lw.modularmachine.api.client.gui.GuiRect;
import com.lw.modularmachine.api.client.gui.MachineGuiExtensions;
import com.lw.modularmachine.client.ui.BoundProgressBarElement;
import com.lw.modularmachine.client.ui.HatchUiActions;
import com.lw.modularmachine.client.ui.HatchUiAutoAssembler;
import com.lw.modularmachine.client.ui.NineSliceElement;
import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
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

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KubeJSGuiExtensionTest {

    private static final ResourceLocation ID = ResourceLocation.parse("mmcece_testaddon:mixed_hatch");
    private static final String ACTIVATE = "gauge_water.activate";
    private static final String RATIO = "gauge_water.ratio";
    private static final String PNG = "addon:textures/gui/water.png";
    private final UiTemplateLoader loader = UiTemplateLoader.INSTANCE;
    private final HatchUiAutoAssembler assembler = new HatchUiAutoAssembler(loader);
    private final AtomicBoolean enabled = new AtomicBoolean();
    private final AtomicInteger fired = new AtomicInteger();
    private final UiBindingSource bindings = UiBindingSource.snapshot(Map.of("gauge_water.amount", new UiBindingValue.LongValue(75),
            RATIO, new UiBindingValue.DoubleValue(.75), "ready", new UiBindingValue.BooleanValue(true)));

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        KubeJSGuiInstaller.initialize();
    }

    @AfterEach
    void clear() {
        KubeJSGuiClientBridge.reload(event -> true);
        loader.reload(Map.of());
    }

    private HatchUiAutoAssembler.Screen open() {
        var definition = HatchBuilder.create("mixed_hatch").itemInput("items", HatchTier.ITEMS.get(2)).fluidInput("water", HatchTier.FLUIDS.get(2)).build();
        var slots = HatchItemSlots.create(definition, Map.of("items", new HatchItemSlots.Size(6, 5)));
        var actions = new HatchUiActions(Map.of(ACTIVATE, new Action(enabled::get, fired::incrementAndGet), "other", new Action(() -> true, () -> fail())),
                (module, action, payload) -> fail("unexpected packet"));
        return assembler.assemble(new HatchUiAutoAssembler.Host(ID, definition, slots.plan(), slots.channels(), bindings, actions), 400, 300, ignored -> {});
    }

    private void reload(Consumer<KubeJSGuiBuilder> declaration) {
        long previous = loader.generation();
        KubeJSGuiClientBridge.reload(event -> {
            event.register(ID.toString(), declaration);
            return true;
        });
        assertEquals(previous + 1, loader.generation());
    }

    @Test
    void builtinHatchOverrideJavaScriptAndJsonMergeAndUnwindIndependently() {
        assertEquals(176, open().panel().bounds().width());
        assembler.register(ID, new UiBlueprint(Map.of(), null, panel -> {}, new UiBounds(0, 0, 210, 210), UiBlueprint.DEFAULT.style()));
        assertEquals(210, open().panel().bounds().width());
        try (var addon = MachineGuiExtensions.register(ID, gui -> gui.window(220, 210)
                .region("items", new GuiRect(10, 10, 90, 54), 3, true).region("water", new GuiRect(114, 10, 20, 60)))) {
            assertEquals(220, open().panel().bounds().width());
            reload(gui -> gui.window(240, 210).layout("absolute").region("items", 20, 10, 90, 54, 4, true).addExclusion(-40, 5, 20, 10));
            var script = open();
            assertEquals(240, script.panel().bounds().width());
            assertEquals(new Position(21, 29), script.positions().get(4));
            loader.reload(Map.of(ID, """
                    {"window":{"width":260,"height":220},"rules":[{"id":"items","x":32,"y":12,"width":72,"height":54,"columns":3}]}
                    """));
            var json = open();
            assertEquals(260, json.panel().bounds().width());
            assertEquals(new Position(33, 31), json.positions().get(3));
            assertTrue(json.root().covers(31, 46));
            loader.reload(Map.of());
            assertEquals(script.positions(), open().positions());
            reload(gui -> gui.window(250, 210).region("items", 114, 10, 72, 54, 3, false).addExclusion(-60, 1, 10, 10));
            var overlap = open();
            assertEquals(220, overlap.panel().bounds().width());
            assertTrue(overlap.root().exclusionAreas().isEmpty());
            reload(gui -> gui.window(235, 210));
            assertEquals(235, open().panel().bounds().width());
            KubeJSGuiClientBridge.reload(event -> {
                event.register(ID.toString(), gui -> gui.window(290, 210));
                return false;
            });
            assertEquals(220, open().panel().bounds().width());
            reload(gui -> gui.window(230, 210));
            assertEquals(230, open().panel().bounds().width());
            KubeJSGuiClientBridge.reload(event -> true);
            assertEquals(220, open().panel().bounds().width());
        }
        assertEquals(210, open().panel().bounds().width());
    }

    @Test
    void revokedRetainedButtonsAndFailedClickProposalsNeverExecute() {
        var retained = new AtomicReference<KubeJSGuiActionContext>();
        reload(gui -> {
            gui.at("overlay", -30, 4, 24, 15).floating().button("Water", ACTIVATE, a -> {
                retained.set(a);
                assertTrue(a.has(ACTIVATE));
                assertFalse(a.has("send_packet"));
                assertTrue(a.isAvailable(ACTIVATE));
                assertFalse(a.trigger("other"));
                assertFalse(a.trigger("send_packet"));
                assertTrue(a.trigger(ACTIVATE));
                assertFalse(a.trigger(ACTIVATE));
            });
            gui.at("overlay", 5, 4, 24, 15).button("Rejected", "send_packet", a -> fail());
            gui.at("overlay", 35, 4, 24, 15).button("Fail", ACTIVATE, a -> {
                a.trigger(ACTIVATE);
                throw new IllegalArgumentException();
            });
            gui.at("overlay", 65, 4, 24, 15).button("Revoked", ACTIVATE, a -> {
                a.trigger(ACTIVATE);
                enabled.set(false);
            });
        });
        var screen = open();
        var area = screen.panel().bounds();
        Consumer<Integer> press = x -> assertTrue(screen.root().dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, area.x() + x, area.y() + 8, 0, 0, 0)));
        press.accept(-20);
        assertNull(retained.get());
        enabled.set(true);
        press.accept(10);
        press.accept(40);
        press.accept(70);
        assertEquals(0, fired.get());
        enabled.set(true);
        press.accept(-20);
        assertEquals(1, fired.get());
        assertFalse(retained.get().trigger(ACTIVATE));
        reload(gui -> gui.layout("tabs"));
        assertNotNull(open().tabs());
        assertFalse(screen.root().dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, area.x() - 20, area.y() + 8, 0, 0, 0)));
        assertEquals(1, fired.get());
    }

    @Test
    void allLayersAnimateReadBindingsAndIsolateFailedDynamicCallbacks() {
        var retained = new AtomicReference<KubeJSGuiState>();
        var escaped = new AtomicReference<KubeJSGuiCanvas>();
        var draws = new AtomicInteger();
        reload(gui -> {
            gui.window(240, 210);
            gui.at("background", 142, 12, 32, 16).gradient(0xffaabbccL, -1, true);
            gui.at("behind_slots", 142, 12, 32, 16).animation(PNG, 96, 48, 0, 0, 3, 32, 0, 2)
                    .boundAnimation(PNG, 96, 48, 0, 16, 3, 32, 0, RATIO).texture(PNG, 96, 48, 0, 32);
            gui.at("foreground", 142, 12, 32, 16).nineSlice(PNG, 96, 48, 0, 0, 16, 12, 2)
                    .progress(RATIO, "left_to_right", -1).texturedProgress(RATIO, "bottom_to_top", PNG, 96, 48, 0, 0, 16, 12, 2);
            gui.at("foreground", 142, 12, 32, 16).visibleWhen(s -> s.flag("ready")).dynamicText(s -> {
                retained.set(s);
                assertEquals(75, s.number("gauge_water.amount"));
                assertFalse(s.has("missing"));
                return s.text("gauge_water.amount");
            }, -1, false);
            gui.at("overlay", 142, 12, 32, 16).dynamicText(s -> { throw new IllegalArgumentException(); }, 0, false)
                    .dynamicTooltip(s -> s.text("gauge_water.amount")).draw((s, c) -> {
                        c.tooltip("aborted");
                        throw new IllegalStateException();
                    }).draw((s, c) -> {
                        escaped.set(c);
                        assertEquals(.75, s.ratio(RATIO));
                        c.tooltip("accepted");
                        draws.incrementAndGet();
                    });
        });
        var screen = open();
        var root = screen.root();
        assertEquals(240, screen.panel().bounds().width());
        assertEquals(2, root.layout().stream().filter(p -> p.element() instanceof BoundProgressBarElement && p.element().bounds().equals(new UiBounds(142, 12, 32, 16))).count());
        assertTrue(root.layout().stream().anyMatch(p -> p.element() instanceof NineSliceElement));
        var graphics = mock(GuiGraphics.class);
        var font = mock(Font.class);
        when(graphics.pose()).thenReturn(new PoseStack());
        var minecraft = mock(Minecraft.class);
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS); var buffers = mockConstruction(Tesselator.class); var renderer = mockStatic(RenderSystem.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            renderer.when(RenderSystem::getShaderColor).thenReturn(new float[] { 1, 1, 1, 1 });
            root.beginFrame();
            for (var layer : UiLayer.values()) {
                root.render(layer, graphics, font, 224, 58, 4, .5F);
            }
            root.endFrame();
        }
        assertEquals(1, draws.get());
        assertFalse(retained.get().has("ready"));
        assertThrows(IllegalStateException.class, () -> escaped.get().tooltip("late"));
        verify(graphics).drawString(font, Component.literal("75"), 0, 0, -1, false);
        verify(graphics).blit(ResourceLocation.parse(PNG), 0, 0, 64, 0, 32, 16, 96, 48);
        verify(graphics).blit(ResourceLocation.parse(PNG), 0, 0, 64, 16, 32, 16, 96, 48);
        verify(graphics).renderComponentTooltip(font, List.of(Component.literal("accepted")), 224, 58);
        verify(graphics, never()).renderComponentTooltip(eq(font), eq(List.of(Component.literal("aborted"))), anyInt(), anyInt());
    }

    @Test
    void textureChecksUsePackHeadersForBothDeclarationsAndDrawsAndBoundMissingLookups() {
        var resources = mock(ResourceManager.class);
        var button = ResourceLocation.parse("mmcece:textures/gui/button.png");
        when(resources.listResources(eq("mmce_ui"), any())).thenReturn(Map.of());
        when(resources.getResource(button)).thenReturn(Optional.of(new Resource(null,
                () -> getClass().getResourceAsStream("/assets/mmcece/textures/gui/button.png"))));
        loader.onResourceManagerReload(resources);
        try (var addon = MachineGuiExtensions.register(ID, gui -> gui.window(220, 210))) {
            reload(gui -> gui.window(240, 210).at("background", 10, 10, 20, 12)
                    .nineSlice(button.toString(), 256, 256, 0, 0, 200, 20, 2));
            assertEquals(220, open().panel().bounds().width());
            reload(gui -> gui.window(240, 210).at("background", 10, 10, 20, 12)
                    .nineSlice(button.toString(), 200, 20, 0, 0, 200, 20, 2));
            assertEquals(240, open().panel().bounds().width());
        }
        var renderer = new KubeJSGuiRenderer();
        var frame = mock(GuiDrawContext.class);
        var graphics = mock(GuiGraphics.class);
        when(frame.graphics()).thenReturn(graphics);
        var area = new GuiPlan.Rect(0, 0, 20, 12);
        Consumer<String> draw = path -> renderer.draw(frame, area, null, new GuiPlan.Draw((s, c) -> {
            c.rectangle(0, 0, 1, 1, -1);
            c.texture(0, 0, 10, 10, path, 200, 20, 0, 0);
        }));
        draw.accept(button.toString());
        verify(graphics).fill(0, 0, 1, 1, -1);
        clearInvocations(graphics);
        for (int i = 0; i < 32; i++) {
            var path = "addon:textures/absent" + i + ".png";
            when(frame.frameId()).thenReturn((long) i);
            assertThrows(IllegalArgumentException.class, () -> draw.accept(path));
        }
        verifyNoInteractions(graphics);
        verify(resources, times(32)).getResource(any());
        verify(resources, never()).getResource(ResourceLocation.parse("addon:textures/absent31.png"));
        draw.accept(button.toString());
        verify(graphics).fill(0, 0, 1, 1, -1);
        verify(graphics).blit(button, 0, 0, 10, 10, 0, 0, 10, 10, 200, 20);
        verify(resources).getResource(button);
    }

    @Test
    void canvasValidatesBeforePaintingAndLimitsTheEntireWindowPerFrame() {
        var renderer = new KubeJSGuiRenderer();
        var frame = mock(GuiDrawContext.class);
        var graphics = mock(GuiGraphics.class);
        when(frame.graphics()).thenReturn(graphics);
        when(graphics.pose()).thenReturn(new PoseStack());
        var area = new GuiPlan.Rect(20, 20, 40, 20);
        Consumer<GuiPlan.Draw> draw = callback -> renderer.draw(frame, area, null, callback);
        assertThrows(IllegalArgumentException.class, () -> draw.accept(new GuiPlan.Draw((s, canvas) -> {
            canvas.rectangle(1, 2, 3, 4, -1);
            canvas.texture(0, 0, 1, 1, "bad:textures/../oops.png", 16, 16, 0, 0);
        })));
        assertThrows(IllegalArgumentException.class, () -> draw.accept(new GuiPlan.Draw((s, canvas) -> canvas.text(40, 0, "x", 0))));
        assertThrows(IllegalArgumentException.class, () -> draw.accept(new GuiPlan.Draw((s, canvas) -> canvas.progress(0, 0, 2, 2, Double.NaN, 0))));
        when(frame.frameId()).thenReturn(1L);
        assertThrows(IllegalArgumentException.class, () -> draw.accept(new GuiPlan.Draw((s, canvas) -> {
            for (int i = 0; i < 64; i++) {
                canvas.rectangle(1, 2, 3, 4, -1);
            }
            assertThrows(IllegalArgumentException.class, () -> canvas.tooltip("overflow"));
        })));
        draw.accept(new GuiPlan.Draw((s, c) -> fail("aborted batches must consume their budget")));
        verify(graphics, never()).fill(anyInt(), anyInt(), anyInt(), anyInt(), anyInt());
        when(frame.frameId()).thenReturn(2L);
        draw.accept(new GuiPlan.Draw((s, c) -> {
            for (int i = 0; i < 63; i++) {
                c.rectangle(1, 2, 3, 4, -1);
            }
        }));
        draw.accept(new GuiPlan.Draw((s, c) -> c.rectangle(1, 2, 3, 4, -1)));
        draw.accept(new GuiPlan.Draw((s, c) -> fail("shared frame budget exhausted")));
        verify(graphics, times(64)).fill(1, 2, 4, 6, -1);
        when(frame.frameId()).thenReturn(3L);
        draw.accept(new GuiPlan.Draw((s, c) -> {
            c.gradient(2, 3, 5, 6, 1, 2);
            c.text(0, 0, "text", -1);
            c.progress(0, 0, 12, 4, .75, 7);
            c.texture(0, 0, 10, 8, PNG, 96, 48, 5, 3);
            c.nineSlice(0, 0, 30, 14, PNG, 96, 48, 0, 0, 20, 12, 2);
            c.tooltip("Water");
        }));
        verify(graphics).fillGradient(2, 3, 7, 9, 1, 2);
        verify(graphics).fill(0, 0, 9, 4, 7);
        verify(graphics).blit(ResourceLocation.parse(PNG), 0, 0, 10, 8, 5, 3, 10, 8, 96, 48);
        verify(graphics).blit(ResourceLocation.parse(PNG), 2, 2, 26, 10, 2, 2, 16, 8, 96, 48);
        verify(frame).tooltip(Component.literal("Water"));
    }
}
