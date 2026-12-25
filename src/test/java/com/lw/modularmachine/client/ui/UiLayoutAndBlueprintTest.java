package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.machine.component.PortBuilder;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.menu.port.MachinePortMenu;
import com.lw.modularmachine.menu.port.PortItemSlots;
import com.lw.modularmachine.menu.port.PortMenuModules;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class UiLayoutAndBlueprintTest {

    private static final PortBuilder ITEMS = PortBuilder.create("dual").itemInput("items", HatchTier.ITEMS.get(1));
    private static final UiBounds PANEL = new UiBounds(0, 0, 176, 166);

    private static UiRoot root(AbsoluteLayer panel) {
        return new UiRoot(panel, UiBindingSource.EMPTY, (module, id, data) -> fail("unexpected action"));
    }

    private static GradientRectElement rect(int width, int height) {
        return new GradientRectElement(UiLayer.BACKGROUND, new UiBounds(0, 0, width, height), 0);
    }

    private static UiEvent press(int x, int y) {
        return UiEvent.mouse(UiEvent.Kind.PRESS, x, y, 0, 0, 0);
    }

    @Test
    void integerContainersMeasureAndPackWithAlignment() {
        var panel = new AbsoluteLayer(PANEL, false);
        var row = panel.add(new RowLayout(new UiBounds(1, 3, 0, 0), 2, 3, LinearLayout.Align.CENTER));
        var first = row.add(rect(10, 6));
        var second = row.add(rect(12, 12));
        var column = panel.add(new ColumnLayout(new UiBounds(3, 7, 24, 0), 1, 2, LinearLayout.Align.STRETCH));
        column.add(rect(5, 8));
        var bottom = column.add(rect(6, 7));
        var grid = panel.add(new GridLayout(0, 0, 2, 9, 10, 1));
        grid.add(rect(1, 1));
        grid.add(rect(1, 1));
        var third = grid.add(rect(1, 1));
        var layout = root(panel).layout();
        assertEquals(new UiBounds(1, 3, 30, 18), row.bounds());
        assertEquals(new UiBounds(3, 6, 10, 6), first.bounds());
        assertEquals(new UiBounds(15, 3, 12, 12), second.bounds());
        assertEquals(new UiBounds(4, 9, 10, 6), layout.getFirst().bounds());
        assertEquals(new UiBounds(3, 7, 24, 20), column.bounds());
        assertEquals(new UiBounds(2, 11, 20, 7), bottom.bounds());
        assertEquals(new UiBounds(0, 0, 19, 21), grid.bounds());
        assertEquals(new UiBounds(0, 11, 9, 10), third.bounds());
    }

    @Test
    void switchingTabsCancelsDragAndSidePanelsPublishAbsoluteBounds() {
        var panel = new AbsoluteLayer(PANEL.move(20, 30), false);
        var tabs = panel.add(new TabPaneElement(new UiBounds(0, 0, 90, 80), 14));
        var inputs = new ArrayList<UiEvent.Kind>();
        var first = tabs.page("in").add(new CustomDrawElement(UiLayer.FOREGROUND, new UiBounds(0, 0, 30, 30), c -> {}, (event, b, a) -> inputs.add(event.kind())));
        tabs.page("out").add(new SidePanelElement(PANEL, SidePanelElement.Edge.LEFT, 2, 17, 40));
        var root = root(panel);
        assertTrue(root.exclusionAreas().isEmpty());
        assertTrue(root.dispatch(press(23, 48)));
        tabs.select(1);
        assertFalse(root.layout().stream().anyMatch(p -> p.element() == first));
        assertFalse(root.dispatch(UiEvent.mouse(UiEvent.Kind.DRAG, 23, 48, 0, 0, 1)));
        assertFalse(root.dispatch(press(23, 48)));
        assertEquals(List.of(UiEvent.Kind.PRESS), inputs);
        var area = root.exclusionAreas().getFirst();
        assertEquals(3, area.getX());
        assertEquals(46, area.getY());
        assertEquals(17, area.getWidth());
        assertTrue(root.dispatch(press(21, 31)));
        assertEquals(0, tabs.active());
        assertTrue(root.exclusionAreas().isEmpty());
    }

    @Test
    void classicMixedAndDuplexLayoutsResolveTheCorrectSegments() {
        var assembler = new PortUiAutoAssembler();
        var plan = SlotPlan.itemPort(4, 4, true);
        var single = assembler.assemble(ITEMS.build(), List.of(), plan, UiBindingSource.EMPTY);
        assertNull(single.tabs());
        assertEquals(new MachinePortMenu.Position(70, 18), single.positions().get(0));
        assertEquals(new MachinePortMenu.Position(88, 36), single.positions().get(3));
        var mixed = ITEMS.fluidInput("water", HatchTier.FLUIDS.getFirst()).build();
        var events = new ArrayList<Integer>();
        var modules = PortMenuModules.descriptors(mixed);
        var screen = assembler.assemble(mixed, modules, plan, UiBindingSource.EMPTY, (index, id, data) -> events.add(index), 0, 0, null);
        assertEquals(4, screen.positions().size());
        assertEquals(2, screen.root().exclusionAreas().size());
        assertTrue(screen.root().dispatch(press(150, 34)));
        assertEquals("gauge_water", modules.get(events.getFirst()).instanceId());
        assertTrue(screen.root().dispatch(press(182, 135)));
        assertEquals("group_water", modules.get(events.getLast()).instanceId());
        var duplex = ITEMS.itemOutput("out", HatchTier.ITEMS.getFirst()).build();
        var slots = PortItemSlots.create(duplex, Map.of("items", new PortItemSlots.Size(4, 4), "out", new PortItemSlots.Size(1, 0)));
        var both = assembler.assemble(duplex, PortMenuModules.descriptors(duplex), slots.plan(), UiBindingSource.EMPTY);
        assertEquals(4, both.positions().size());
        assertTrue(both.root().dispatch(press(140, 9)));
        assertEquals(List.of(4), List.copyOf(both.positions().keySet()));
        assertFalse(both.plan().writable(4));
        assertEquals(SlotSemantic.OUTPUT, both.plan().segment(4).semantic());
    }

    @Test
    void blueprintOverridesOrderVisibilityAndAtlasWithoutRenumbering() {
        var assembler = new PortUiAutoAssembler();
        var duplex = ITEMS.itemOutput("out", HatchTier.ITEMS.getFirst()).build();
        var slots = PortItemSlots.create(duplex, Map.of("items", new PortItemSlots.Size(4, 4), "out", new PortItemSlots.Size(1, 0)));
        var count = new AtomicInteger();
        var blueprint = new UiBlueprint(Map.of("out", new UiBlueprint.Rule(new UiBounds(16, 3, 18, 18), -1, UiBindingPredicate.flag("show"))), null, panel -> count.incrementAndGet()).nineSlice(GuiTextures.LEGACY_BUTTON);
        assembler.register("dual", blueprint);
        var modules = PortMenuModules.descriptors(duplex);
        assertTrue(assembler.assemble(duplex, modules, slots.plan(), UiBindingSource.EMPTY).positions().isEmpty());
        var screen = assembler.assemble(duplex, modules, slots.plan(), UiBindingSource.snapshot(Map.of("show", new UiBindingValue.BooleanValue(true))));
        assertSame(slots.plan(), screen.plan());
        assertEquals(Map.of(4, new MachinePortMenu.Position(23, 25)), screen.positions());
        assertInstanceOf(NineSliceElement.class, screen.panel().children().getFirst());
        assertEquals(2, count.get());
        assembler.register(duplex, UiBlueprint.DEFAULT);
        assertSame(UiBlueprint.DEFAULT, assembler.blueprint(duplex));
        assertSame(blueprint, assembler.blueprint(ITEMS.build()));
    }

    @Test
    void wheelAndCapturedThumbUpdateVisibleSlotsWithoutChangingNumbers() {
        var mixed = ITEMS.fluidInput("water", HatchTier.FLUIDS.getFirst()).build();
        var screen = new PortUiAutoAssembler().assemble(mixed, PortMenuModules.descriptors(mixed), SlotPlan.itemPort(70, 68, true), UiBindingSource.EMPTY);
        var root = screen.root();
        assertEquals(28, screen.positions().size());
        var pos = screen.positions().get(0);
        assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.SCROLL, 10, 12, 0, 0, -1)));
        assertEquals(pos, screen.positions().get(7));
        assertFalse(screen.positions().containsKey(0));
        assertTrue(root.dispatch(press(137, 22)));
        assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.DRAG, 140, 110, 0, 3, 88)));
        assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.RELEASE, 140, 110, 0, 0, 0)));
        assertTrue(screen.positions().containsKey(69));
        assertFalse(screen.plan().writable(69));
    }
}
