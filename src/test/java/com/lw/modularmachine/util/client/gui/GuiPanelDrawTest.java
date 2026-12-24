package com.lw.modularmachine.util.client.gui;

import net.minecraft.client.gui.navigation.ScreenRectangle;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GuiPanelDrawTest {

    @Test
    void nestedOffsetsAndScaleConvertLocalBoundsToScreenPixelsOnce() {
        var pose = new PoseStack();
        pose.translate(20, 14, 400);
        pose.scale(0.5F, 0.5F, 1F);
        pose.translate(4, 6, 2);
        var local = new ScreenRectangle(1, 3, 6, 8);

        assertEquals(new ScreenRectangle(22, 18, 4, 5), GuiPanelDraw.screenBounds(pose.last().pose(), local));
    }

    @Test
    void roundsNegativeFractionalEdgesOutward() {
        var transform = new Matrix4f().translation(-1.5F, -2.5F, 0);
        var local = new ScreenRectangle(0, 0, 4, 2);

        assertEquals(new ScreenRectangle(-2, -3, 5, 3), GuiPanelDraw.screenBounds(transform, local));
    }

    @Test
    void emptyAxesStayEmptyAtFractionalOffsets() {
        var transform = new Matrix4f().translation(1.5F, 2.5F, 0);

        assertEquals(ScreenRectangle.empty(), GuiPanelDraw.screenBounds(transform, new ScreenRectangle(1, 2, 0, 4)));
        assertEquals(ScreenRectangle.empty(), GuiPanelDraw.screenBounds(transform, new ScreenRectangle(1, 2, 4, 0)));
    }
}
