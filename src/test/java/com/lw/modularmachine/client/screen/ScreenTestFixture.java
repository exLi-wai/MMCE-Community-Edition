package com.lw.modularmachine.client.screen;

import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;

import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.LoadingModList;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Register on the test instance. No player, inventory or rendered template survives into another test. */
final class ScreenTestFixture implements BeforeEachCallback, AfterEachCallback {

    final Minecraft minecraft = mock(Minecraft.class, RETURNS_DEEP_STUBS);
    final Font font = mock(Font.class);
    final GuiGraphics graphics = mock(GuiGraphics.class);
    Inventory inventory;

    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Override
    public void beforeEach(ExtensionContext context) throws ReflectiveOperationException {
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

    @Override
    public void afterEach(ExtensionContext context) {
        UiTemplateLoader.INSTANCE.reload(Map.of());
    }

    void render(MachineContainerScreen<?> screen, int x, int y) {
        try (var client = mockStatic(Minecraft.class, CALLS_REAL_METHODS);
                var buffers = mockConstruction(Tesselator.class);
                var renderer = mockStatic(RenderSystem.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            renderer.when(RenderSystem::getShaderColor).thenReturn(new float[] { 1, 1, 1, 1 });
            screen.render(graphics, x, y, 0);
        }
    }

    static void position(AbstractContainerMenu menu, int index, int x, int y) {
        var slot = menu.slots.get(index);
        assertEquals(index, slot.index);
        assertEquals(x, slot.x);
        assertEquals(y, slot.y);
        assertTrue(slot.isActive());
    }

    static void playerSlots(AbstractContainerMenu menu, int start, int x, int y, int hotbarX, int hotbarY) {
        assertEquals(start + 36, menu.slots.size());
        for (int index = 0; index < 36; index++) {
            if (index < 27) {
                position(menu, start + index, x + index % 9 * 18, y + index / 9 * 18);
            } else {
                position(menu, start + index, hotbarX + index % 9 * 18, hotbarY);
            }
            assertEquals((index + 9) % 36, menu.slots.get(start + index).getContainerSlot());
        }
    }

    static boolean hasArea(AuxiliaryScreen<?> screen, int x, int y, int w, int h) {
        var expected = new UiBounds(screen.getGuiLeft() + x, screen.getGuiTop() + y, w, h);
        return screen.uiRoot.layout().stream().anyMatch(p -> p.bounds().equals(expected));
    }

    static String binding(AuxiliaryScreen<?> screen, String key) {
        return screen.binding(key).text();
    }

    static void click(AuxiliaryScreen<?> screen, int x, int y, int button) {
        x += screen.getGuiLeft();
        y += screen.getGuiTop();
        assertTrue(screen.mouseClicked(x, y, button));
        assertTrue(screen.mouseReleased(x, y, button));
    }
}
