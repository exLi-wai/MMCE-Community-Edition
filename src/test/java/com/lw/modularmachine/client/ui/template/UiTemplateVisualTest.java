package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.client.ui.AbsoluteLayer;
import com.lw.modularmachine.client.ui.BoundProgressBarElement;
import com.lw.modularmachine.client.ui.NineSliceElement;
import com.lw.modularmachine.client.ui.TextureRegionElement;
import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiElement;
import com.lw.modularmachine.client.ui.UiRenderContext;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import com.mojang.blaze3d.vertex.PoseStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UiTemplateVisualTest {

    private static final ResourceLocation TEXTURE = ResourceLocation.parse("test:textures/bar.png");
    private static final String SOURCE = """
            {"texture":"test:textures/bar.png","texture_width":96,"texture_height":36,"u":2,"v":1,"width":20,"height":12}
            """;
    private static final UiBounds TARGET = new UiBounds(0, 0, 40, 24);
    private final GuiGraphics graphics = mock(GuiGraphics.class);

    private UiElement element(String fields) {
        var loader = new UiTemplateLoader();
        var id = ResourceLocation.parse("test:bar");
        String json = """
                {"elements":[{"id":"a","x":0,"y":0,"width":40,"height":24,"layer":"FOREGROUND",%s}]}
                """.formatted(fields);
        loader.reload(Map.of(id, json));
        assertTrue(loader.contains(id));
        var panel = new AbsoluteLayer(TARGET, false);
        loader.assemble(id, UiBlueprint.DEFAULT, Set.of(), Map.of(), blueprint -> {
            blueprint.decorate().accept(panel);
            return panel;
        });
        return panel.children().getFirst();
    }

    private void draw(UiElement element, double ratio, long tick) {
        when(graphics.pose()).thenReturn(new PoseStack());
        GuiPanelDraw.at(graphics, 0, 0, 0, 40, 24, panel -> element.draw(new UiRenderContext(graphics, panel, null, TARGET, 0, 0, tick, 0,
                key -> key.equals("r") ? new UiBindingValue.DoubleValue(ratio) : UiBindingValue.EMPTY, null)));
    }

    @Test
    void asymmetricCornersUseSourcePixelsWhileCenterStretches() {
        String source = SOURCE.replace("}", ",\"border\":{\"left\":1,\"right\":3,\"top\":2,\"bottom\":4}}");
        var slice = assertInstanceOf(NineSliceElement.class, element("\"kind\":\"nine_slice\",\"source\":" + source));
        var parts = new ArrayList<UiBounds>();
        slice.slices((x, y, w, h, u, v, sw, sh) -> parts.add(new UiBounds(x, y, w, h)));
        assertEquals(9, parts.size());
        assertEquals(new UiBounds(1, 2, 36, 18), parts.get(4));
        draw(slice, 0, 0);
        verify(graphics).blit(TEXTURE, 0, 0, 1, 2, 2, 1, 1, 2, 96, 36);
        verify(graphics).blit(TEXTURE, 1, 2, 36, 18, 3, 3, 16, 6, 96, 36);
        verify(graphics).blit(TEXTURE, 37, 20, 3, 4, 19, 9, 3, 4, 96, 36);
    }

    @Test
    void solidColorAndZeroProgressUseOnlyTheirOwnPaint() {
        var solid = element("\"kind\":\"progress\",\"binding\":\"r\",\"direction\":\"BOTTOM_TO_TOP\",\"color\":4294967295");
        draw(solid, .25, 0);
        verify(graphics).fill(0, 18, 40, 24, -1);
        var bar = textured("LEFT_TO_RIGHT");
        draw(bar, 0, 0);
        verify(graphics).blit(TEXTURE, 0, 0, 40, 24, 2, 1, 20, 12, 96, 36);
        verify(graphics, never()).blit(TEXTURE, 0, 0, 40, 24, 22, 1, 20, 12, 96, 36);
        verify(graphics, never()).enableScissor(anyInt(), anyInt(), anyInt(), anyInt());
    }

    private BoundProgressBarElement textured(String direction) {
        var fields = """
                "kind":"progress","binding":"r","direction":"%s","empty":%s,"fill":%s
                """.formatted(direction, SOURCE, SOURCE.replace("\"u\":2", "\"u\":22"));
        return assertInstanceOf(BoundProgressBarElement.class, element(fields));
    }

    @ParameterizedTest
    @CsvSource({ "LEFT_TO_RIGHT,0,0,10,24", "RIGHT_TO_LEFT,30,0,40,24", "BOTTOM_TO_TOP,0,18,40,24", "TOP_TO_BOTTOM,0,0,40,6" })
    void fillIsClippedWithoutRescalingOrMovingTheEmptySurface(String direction, int x, int y, int right, int bottom) {
        draw(textured(direction), .25, 0);
        var calls = inOrder(graphics);
        calls.verify(graphics).blit(TEXTURE, 0, 0, 40, 24, 2, 1, 20, 12, 96, 36);
        calls.verify(graphics).enableScissor(x, y, right, bottom);
        calls.verify(graphics).blit(TEXTURE, 0, 0, 40, 24, 22, 1, 20, 12, 96, 36);
        calls.verify(graphics).disableScissor();
    }

    @Test
    void gameTickWrapsAndBoundRatioClampsToTheLastFrame() {
        String texture = """
                "kind":"texture","texture":"test:textures/bar.png","texture_width":96,"texture_height":36,"u":56,"v":0,
                "frames":{"step_u":-14,"step_v":3,"count":5,%s}
                """;
        var timed = assertInstanceOf(TextureRegionElement.class, element(texture.formatted("\"ticks\":2")));
        draw(timed, 0, 9);
        verify(graphics).blit(TEXTURE, 0, 0, 0, 12, 40, 24, 96, 36);
        draw(timed, 1, 10);
        verify(graphics).blit(TEXTURE, 0, 0, 56, 0, 40, 24, 96, 36);
        var bound = element(texture.formatted("\"binding\":\"r\""));
        draw(bound, .5, 1000);
        verify(graphics).blit(TEXTURE, 0, 0, 28, 6, 40, 24, 96, 36);
        draw(bound, 1.1, 0);
        verify(graphics, times(2)).blit(TEXTURE, 0, 0, 0, 12, 40, 24, 96, 36);
    }
}
