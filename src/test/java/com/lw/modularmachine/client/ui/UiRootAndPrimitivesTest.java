package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.client.screen.LegacyGuiScrollbar;
import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.lw.modularmachine.client.ui.UiLayer.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

final class UiRootAndPrimitivesTest {

    private static final UiBounds AREA = new UiBounds(0, 0, 20, 12);
    private final AbsoluteLayer tree = new AbsoluteLayer(new UiBounds(30, 40, 176, 166), false);
    private final AtomicBoolean shown = new AtomicBoolean(true);
    private final List<UiEvent> received = new ArrayList<>();
    private final List<Integer> actions = new ArrayList<>();
    private final UiRoot root = new UiRoot(tree, key -> new UiBindingValue.BooleanValue(shown.get()),
            (index, id, bytes) -> actions.add(id));

    private CustomDrawElement element(UiLayer layer, boolean consume) {
        return new CustomDrawElement(layer, AREA, context -> {}, (event, source, send) -> {
            received.add(event);
            if (consume) {
                send.send(0, layer.ordinal(), new byte[0]);
            }
            return consume;
        });
    }

    private boolean mouse(UiEvent.Kind kind, int x, int y) {
        return root.dispatch(UiEvent.mouse(kind, x, y, 0, 0, 1));
    }

    @Test
    void layerOrderIsStableAcrossContainersAndConditions() {
        tree.add(element(OVERLAY, true).visibleWhen(UiBindingPredicate.flag("open")));
        tree.add(element(BEHIND_SLOTS, true));
        tree.add(element(FOREGROUND, true));
        tree.add(element(BACKGROUND, true));
        var layers = new ArrayList<UiLayer>();
        for (var layer : UiLayer.values()) {
            root.visit(layer, p -> layers.add(p.element().layer()));
        }
        assertEquals(List.of(BACKGROUND, BEHIND_SLOTS, FOREGROUND, OVERLAY), layers);
        assertTrue(mouse(UiEvent.Kind.PRESS, 30, 40));
        assertEquals(List.of(3), actions);
        shown.set(false);
        assertFalse(root.modal());
        assertEquals(3, root.layout().size());
        assertTrue(mouse(UiEvent.Kind.RELEASE, 30, 40));
        assertTrue(mouse(UiEvent.Kind.SCROLL, 30, 40));
        assertEquals(List.of(3, 2), actions);
    }

    @Test
    void nestedClipsAreScreenRelativeButGesturesAndFocusAreLocal() {
        var parent = tree.add(new AbsoluteLayer(new UiBounds(5, 8, 10, 10), true));
        var inner = parent.add(new AbsoluteLayer(new UiBounds(-2, 4, 20, 10), true));
        inner.add(element(FOREGROUND, true));
        assertEquals(new UiBounds(35, 52, 10, 6), root.layout().getFirst().clip());
        assertFalse(mouse(UiEvent.Kind.PRESS, 34, 52));
        assertFalse(mouse(UiEvent.Kind.PRESS, 45, 52));
        assertTrue(mouse(UiEvent.Kind.PRESS, 35, 52));
        assertEquals(2, received.getFirst().x());
        assertEquals(0, received.getFirst().y());
        assertTrue(mouse(UiEvent.Kind.DRAG, 3, 4));
        assertTrue(mouse(UiEvent.Kind.RELEASE, 3, 4));
        assertFalse(mouse(UiEvent.Kind.DRAG, 3, 4));
        assertTrue(root.dispatch(UiEvent.key(UiEvent.Kind.KEY_PRESS, 32, 1, 0)));
        assertTrue(root.dispatch(UiEvent.key(UiEvent.Kind.CHAR, 'a', 0, 0)));
        root.clearFocus();
        assertFalse(root.dispatch(UiEvent.key(UiEvent.Kind.KEY_RELEASE, 32, 1, 0)));
    }

    @Test
    void laterSiblingWinsAndModalStopsOutsideClicksAndKeys() {
        tree.add(element(FOREGROUND, true));
        tree.add(element(FOREGROUND, false));
        assertTrue(mouse(UiEvent.Kind.PRESS, 31, 41));
        assertEquals(2, received.size());
        tree.add(element(OVERLAY, false).floating(true).visibleWhen(UiBindingPredicate.flag("open")));
        assertTrue(root.modal());
        assertTrue(mouse(UiEvent.Kind.SCROLL, 31, 41));
        assertTrue(mouse(UiEvent.Kind.PRESS, 5, 5));
        assertTrue(root.dispatch(UiEvent.key(UiEvent.Kind.KEY_PRESS, 32, 0, 0)));
        assertEquals(List.of(2), actions);
        var area = root.exclusionAreas().getFirst();
        assertEquals(30, area.getX());
        assertEquals(40, area.getY());
        shown.set(false);
        assertTrue(root.exclusionAreas().isEmpty());
        assertFalse(mouse(UiEvent.Kind.PRESS, 5, 5));
    }

    @Test
    void modalContainerRestrictsOtherLayersAndVisibilityIsFrozenOnlyDuringOneFrame() {
        var panel = tree.add(new AbsoluteLayer(AREA, true));
        panel.floating(true).visibleWhen(UiBindingPredicate.flag("open"));
        panel.add(element(FOREGROUND, true));
        tree.add(element(OVERLAY, true));
        root.beginFrame();
        try {
            shown.set(false);
            assertTrue(root.modal());
            assertTrue(mouse(UiEvent.Kind.PRESS, 32, 41));
            assertEquals(List.of(2), actions);
        } finally {
            root.endFrame();
        }
        assertFalse(root.modal());
        assertTrue(mouse(UiEvent.Kind.RELEASE, 32, 41));
        assertTrue(mouse(UiEvent.Kind.PRESS, 32, 41));
        assertEquals(List.of(2, 3), actions);
        assertThrows(IllegalArgumentException.class, () -> panel.add(tree));
        assertThrows(IllegalArgumentException.class, () -> tree.add(panel));
    }

    @Test
    void directionalProgressClampsAndCropsFromCorrectEdge() {
        var expected = List.of(new UiBounds(0, 0, 5, 12), new UiBounds(15, 0, 5, 12), new UiBounds(0, 9, 20, 3), new UiBounds(0, 0, 20, 3));
        for (var direction : BoundProgressBarElement.Direction.values()) {
            var bar = new BoundProgressBarElement(FOREGROUND, AREA, "energy.ratio", direction, 0);
            assertEquals(expected.get(direction.ordinal()), bar.fill(.25));
            assertEquals(AREA, bar.fill(2));
            assertEquals(bar.fill(0), bar.fill(-1));
            assertEquals(bar.fill(0), bar.fill(Double.NaN));
        }
    }

    @Test
    void textIsLiteralAndAnimationAndConditionalColorsUseReadOnlyValues() {
        var source = UiBindingSource.snapshot(Map.of("items.name", new UiBindingValue.TextValue("$1{other}"),
                "ratio", new UiBindingValue.DoubleValue(.625), "active", new UiBindingValue.BooleanValue(true)));
        assertEquals("$1{other} 0.625 true ", BoundLabelElement.interpolate("{items.name} {ratio} {active} {absent}", source));
        assertEquals(5, new TextureRegionElement.Frames(8, 16, 0, 1, "ratio").index(0, source));
        assertEquals(1, new TextureRegionElement.Frames(8, 0, 16, 2, null).index(18, source));
        var normal = new GradientRectElement.Colors(1, 2);
        var active = new GradientRectElement.Colors(3, 4);
        var rect = new GradientRectElement(BACKGROUND, AREA, true, normal, active, UiBindingPredicate.flag("active"));
        assertEquals(active, rect.colors(source));
        assertEquals(normal, rect.colors(UiBindingSource.EMPTY));
    }

    @Test
    void nineSliceKeepsUvCornersAndCoversTinyAndLargePanelsExactlyOnce() {
        var source = new GuiTextures.NineSlice(ResourceLocation.parse("mmcece:plate"), 3, 5, 20, 22, 256, 256, 4);
        for (int size : new int[] { 1, 3, 8, 9, 112 }) {
            var element = new NineSliceElement(BACKGROUND, new UiBounds(0, 0, size, size), source);
            var coverage = new int[size][size];
            var parts = new ArrayList<UiBounds>();
            element.slices((x, y, w, h, u, v, sw, sh) -> {
                assertTrue(u >= 3 && v >= 5 && u + sw <= 23 && v + sh <= 27);
                parts.add(new UiBounds(u, v, sw, sh));
                for (int row = y; row < y + h; row++) {
                    for (int column = x; column < x + w; column++) {
                        coverage[row][column]++;
                    }
                }
            });
            if (size > 8) {
                assertEquals(9, parts.size());
                assertEquals(new UiBounds(3, 5, 4, 4), parts.getFirst());
                assertEquals(new UiBounds(19, 23, 4, 4), parts.getLast());
            }
            for (var row : coverage) {
                for (int count : row) {
                    assertEquals(1, count);
                }
            }
        }
    }

    @Test
    void asymmetricBordersKeepOuterPixelsAndStretchOnlyTheInterior() {
        var borders = new GuiTextures.Borders(2, 3, 6, 5);
        var source = new GuiTextures.NineSlice(ResourceLocation.parse("mmcece:plate"), 3, 5, 20, 22, 256, 256, borders);
        var clipped = mock(GuiTextures.SliceConsumer.class);
        GuiTextures.slices(source, 11, 17, 5, 6, clipped);
        var order = inOrder(clipped);
        order.verify(clipped).draw(11, 17, 1, 2, 3, 5, 1, 2);
        order.verify(clipped).draw(12, 17, 4, 2, 19, 5, 4, 2);
        order.verify(clipped).draw(11, 19, 1, 4, 3, 23, 1, 4);
        order.verify(clipped).draw(12, 19, 4, 4, 19, 23, 4, 4);
        verifyNoMoreInteractions(clipped);

        var stretched = mock(GuiTextures.SliceConsumer.class);
        GuiTextures.slices(source, 11, 17, 23, 33, stretched);
        verify(stretched).draw(13, 20, 15, 25, 5, 8, 12, 14);
    }

    @Test
    void scrollingWindowMatchesLegacyMaskAndThumbAtEveryRow() {
        var grid = new SlotGrid(17, 8, 8, 4);
        for (int cell = 0; cell < 32; cell++) {
            var bounds = grid.contentBounds(cell);
            assertEquals(16 + 18 * (cell % 8), bounds.left() - 1);
            assertEquals(7 + 18 * (cell / 8), bounds.top() - 1);
            assertEquals(18, bounds.width() + 2);
        }
        for (int rows : new int[] { 5, 6, 35, 1024 }) {
            int height = Math.max(8, 280 / rows);
            for (int row = 0; row <= rows - 4; row++) {
                assertEquals((70 - height) * row / (rows - 4), LegacyGuiScrollbar.thumbOffset(row, rows - 4, 70, height));
            }
        }
    }

    @Test
    void modalForwardsScreenCoordinatesAndEveryInputExactlyOnceEvenWhenNativeReturnsFalse() {
        tree.add(element(OVERLAY, true));
        var target = mock(GuiEventListener.class);
        root.mountModal(320, 240, () -> target, c -> {});
        assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, 32.5, 41.25, 1, 0, 0)));
        assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.DRAG, -5, 241, 1, -37.5, 199.75)));
        assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.RELEASE, -5, 241, 1, 0, 0)));
        assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.SCROLL, 31, 42, 0, -2, 3)));
        assertTrue(root.dispatch(UiEvent.key(UiEvent.Kind.KEY_PRESS, 65, 30, 2)));
        assertTrue(root.dispatch(UiEvent.key(UiEvent.Kind.KEY_RELEASE, 65, 30, 2)));
        assertTrue(root.dispatch(UiEvent.key(UiEvent.Kind.CHAR, '林', 0, 1)));
        verify(target).mouseClicked(32.5, 41.25, 1);
        verify(target).mouseDragged(-5, 241, 1, -37.5, 199.75);
        verify(target).mouseReleased(-5, 241, 1);
        verify(target).mouseScrolled(31, 42, -2, 3);
        verify(target).keyPressed(65, 30, 2);
        verify(target).keyReleased(65, 30, 2);
        verify(target).charTyped('林', 1);
        verifyNoMoreInteractions(target);
        assertTrue(received.isEmpty());
    }

    @Test
    void openingAModalDuringPressCannotRefocusTheOpenerOrForwardItsRelease() {
        var open = new AtomicBoolean();
        var modal = mock(GuiEventListener.class);
        tree.add(new CustomDrawElement(FOREGROUND, AREA, c -> {}, (event, source, host) -> {
            received.add(event);
            open.set(true);
            return true;
        }));
        root.mountModal(320, 240, () -> open.get() ? modal : null, c -> {});
        assertTrue(mouse(UiEvent.Kind.PRESS, 32, 41));
        assertTrue(mouse(UiEvent.Kind.DRAG, 5, 5));
        assertTrue(mouse(UiEvent.Kind.RELEASE, 32, 41));
        verifyNoInteractions(modal);
        open.set(false);
        assertFalse(root.dispatch(UiEvent.key(UiEvent.Kind.KEY_PRESS, 65, 30, 2)));
        assertEquals(1, received.size());
    }

    @Test
    void hiddenCaptureCannotResumeOrReleaseOntoAnotherElement() {
        tree.add(element(FOREGROUND, true));
        tree.add(element(OVERLAY, true).visibleWhen(UiBindingPredicate.flag("open")));
        assertTrue(mouse(UiEvent.Kind.PRESS, 31, 41));
        shown.set(false);
        assertTrue(mouse(UiEvent.Kind.DRAG, 31, 41));
        shown.set(true);
        assertTrue(mouse(UiEvent.Kind.DRAG, 31, 41));
        assertTrue(mouse(UiEvent.Kind.RELEASE, 31, 41));
        assertEquals(List.of(3), actions);
        assertTrue(mouse(UiEvent.Kind.PRESS, 31, 41));
        assertTrue(mouse(UiEvent.Kind.RELEASE, 31, 41));
        assertEquals(List.of(3, 3, 3), actions);
    }
}
