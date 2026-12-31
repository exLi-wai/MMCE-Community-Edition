package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchModuleLayout;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class UiLayoutAndBlueprintTest {

    private static final ResourceLocation ID = ResourceLocation.parse("mmcece_testaddon:dual");
    private static final HatchBuilder ITEMS = HatchBuilder.create("dual").itemInput("items", HatchTier.ITEMS.get(1));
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
    void playerGridsFollowSemanticsAndReserveHiddenAreas() {
        var plan = new SlotPlan(List.of(
                new SlotPlan.Segment(0, 9, SlotSemantic.PLAYER_HOTBAR, 9, SlotPlan.NONE),
                new SlotPlan.Segment(9, 10, SlotSemantic.INPUT, 10, SlotPlan.NONE),
                new SlotPlan.Segment(10, 37, SlotSemantic.PLAYER_INVENTORY, 37, SlotPlan.NONE)));
        var hidden = new UiBounds(7, 12, 162, 18);
        var blueprint = new UiBlueprint(Map.of("player.hotbar", new UiBlueprint.Rule(hidden, 0, source -> false)), null, panel -> {});
        var ui = new ContainerUiAssembler(blueprint, PANEL, 320, 240, UiBindingSource.EMPTY, (module, action, data) -> fail());

        assertEquals(12, ui.centeredPlayerSlots(plan));
        var positions = ui.root().slotPositions();
        assertEquals(27, positions.size());
        assertEquals(new Position(8, 84), positions.get(10));
        assertEquals(new Position(152, 120), positions.get(36));
        assertThrows(IllegalArgumentException.class, () -> ui.grid("machine", hidden, plan, 9, 1));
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
        var layout = root(panel).layout();
        assertEquals(new UiBounds(1, 3, 30, 18), row.bounds());
        assertEquals(new UiBounds(3, 6, 10, 6), first.bounds());
        assertEquals(new UiBounds(15, 3, 12, 12), second.bounds());
        assertEquals(new UiBounds(4, 9, 10, 6), layout.getFirst().bounds());
        assertEquals(new UiBounds(3, 7, 24, 20), column.bounds());
        assertEquals(new UiBounds(2, 11, 20, 7), bottom.bounds());
    }

    @Test
    void switchingTabsCancelsDragAndSidePanelsPublishAbsoluteBounds() {
        var panel = new AbsoluteLayer(PANEL.move(20, 30), false);
        var tabs = panel.add(new TabPaneElement(new UiBounds(0, 0, 90, 80), 14));
        var inputs = new ArrayList<UiEvent.Kind>();
        var first = tabs.page("in").add(new CustomDrawElement(UiLayer.FOREGROUND, new UiBounds(0, 0, 30, 30), c -> {}, (event, b, a) -> inputs.add(event.kind())));
        var second = tabs.page("out");
        second.add(new SidePanelElement(PANEL, SidePanelElement.Edge.LEFT, 2, 17, 40));
        var nextInputs = new ArrayList<UiEvent.Kind>();
        second.add(new CustomDrawElement(UiLayer.FOREGROUND, first.bounds(), c -> {}, (event, b, a) -> nextInputs.add(event.kind())));
        var root = root(panel);
        assertTrue(root.exclusionAreas().isEmpty());
        assertTrue(root.dispatch(press(23, 48)));
        tabs.select(1);
        assertFalse(root.layout().stream().anyMatch(p -> p.element() == first));
        var drag = UiEvent.mouse(UiEvent.Kind.DRAG, 23, 48, 0, 0, 1);
        var release = UiEvent.mouse(UiEvent.Kind.RELEASE, 23, 48, 0, 0, 0);
        assertTrue(root.dispatch(drag));
        assertTrue(root.dispatch(release));
        assertEquals(List.of(), nextInputs);
        assertFalse(root.dispatch(UiEvent.mouse(UiEvent.Kind.DRAG, 150, 120, 0, 1, 0)));
        assertTrue(root.dispatch(press(23, 48)));
        assertTrue(root.dispatch(drag));
        assertTrue(root.dispatch(release));
        assertEquals(List.of(UiEvent.Kind.PRESS, UiEvent.Kind.DRAG, UiEvent.Kind.RELEASE), nextInputs);
        assertEquals(List.of(UiEvent.Kind.PRESS), inputs);
        var area = root.exclusionAreas().getFirst();
        assertEquals(3, area.getX());
        assertEquals(46, area.getY());
        assertEquals(17, area.getWidth());
        assertTrue(root.dispatch(press(21, 31)));
        assertTrue(root.layout().stream().anyMatch(p -> p.element() == first));
        assertTrue(root.exclusionAreas().isEmpty());
    }

    @Test
    void clearingChildrenSwallowsOnlyTheirOutstandingButtons() {
        var panel = new AbsoluteLayer(PANEL, false);
        var underneath = new ArrayList<UiEvent.Kind>();
        panel.add(new CustomDrawElement(UiLayer.BACKGROUND, PANEL, c -> {}, (event, b, a) -> underneath.add(event.kind())));
        var layer = panel.add(new AbsoluteLayer(new UiBounds(0, 0, 30, 30), true));
        var removed = new ArrayList<UiEvent.Kind>();
        layer.add(new CustomDrawElement(UiLayer.FOREGROUND, layer.bounds(), c -> {}, (event, b, a) -> removed.add(event.kind())));
        var root = root(panel);
        assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, 70, 70, 1, 0, 0)));
        assertTrue(root.dispatch(press(10, 10)));
        layer.clear();
        layer.clear();
        assertFalse(root.dispatch(UiEvent.key(UiEvent.Kind.KEY_PRESS, 65, 0, 0)));
        assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.RELEASE, 10, 10, 0, 0, 0)));
        assertEquals(List.of(UiEvent.Kind.PRESS), removed);
        assertEquals(List.of(UiEvent.Kind.PRESS), underneath);
        assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.DRAG, -1, -1, 1, -71, -71)));
        assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.RELEASE, -1, -1, 1, 0, 0)));
        assertEquals(List.of(UiEvent.Kind.PRESS, UiEvent.Kind.DRAG, UiEvent.Kind.RELEASE), underneath);
    }

    private static HatchUiAutoAssembler.Screen assemble(HatchUiAutoAssembler assembler, HatchDefinition definition, SlotPlan plan, UiBindingSource bindings, UiRoot.Actions send) {
        var segments = new LinkedHashMap<String, SlotPlan.Segment>();
        var slots = plan.segments().iterator();
        for (var channel : definition.channels()) {
            if (channel.spec().kind().resource() == ResourceType.ITEM) {
                segments.put(channel.id(), slots.next());
            }
        }
        var actions = definition.hasSingleChannel() ? HatchUiActions.single(definition, null, null, null, () -> false, face -> fail()) : HatchUiActions.combined(
                definition, HatchModuleLayout.of(definition).descriptors(), bindings, send, () -> true, () -> true, Action.DISABLED);
        var host = new HatchUiAutoAssembler.Host(ID, definition, plan, segments, bindings, actions);
        return assembler.assemble(host, 176, 166, screen -> {});
    }

    private static HatchUiAutoAssembler.Screen assemble(HatchUiAutoAssembler assembler, HatchDefinition definition, SlotPlan plan, UiBindingSource bindings) {
        return assemble(assembler, definition, plan, bindings, (index, id, payload) -> fail());
    }

    private static Map<Integer, Position> machine(HatchUiAutoAssembler.Screen screen) {
        var slots = screen.positions();
        slots.keySet().removeIf(index -> screen.plan().segment(index).semantic() == SlotSemantic.PLAYER_INVENTORY || screen.plan().segment(index).semantic() == SlotSemantic.PLAYER_HOTBAR);
        return slots;
    }

    @Test
    void numericGridsShareOneTabAndDispatchEachTankSeparately() {
        var assembler = new HatchUiAutoAssembler();
        var definition = HatchBuilder.create("multi").fluidInput("liquid", 8000, 2)
                .chemicalOutput("gas", 1000L, 2).itemInput("items", 9).energyOutput("power", 4000, 100).build();
        var modules = HatchModuleLayout.of(definition).descriptors();
        var events = new ArrayList<String>();
        var capacity = new UiBindingValue.LongValue(1000);
        var bindings = UiBindingSource.snapshot(Map.of("gauge_liquid.capacity", capacity, "gauge_liquid_2.capacity", capacity,
                "gauge_gas.capacity", capacity, "gauge_gas_2.capacity", capacity));
        var plan = SlotPlan.itemHatch(9, 9, true);
        var screen = assemble(assembler, definition, plan, bindings, (index, id, data) -> events.add(modules.get(index).instanceId()));
        assertEquals(4, screen.tabs().children().size());
        for (int tab = 0; tab < 2; tab++) {
            screen.tabs().select(tab);
            assertTrue(screen.root().dispatch(press(79, 54)));
            assertTrue(screen.root().dispatch(press(97, 54)));
        }
        assertEquals(List.of("gauge_liquid", "gauge_liquid_2", "gauge_gas", "gauge_gas_2"), events);
        screen.tabs().select(2);
        assertEquals(9, machine(screen).size());
        screen.tabs().select(3);
        assertTrue(machine(screen).isEmpty());
        var single = assemble(assembler, HatchBuilder.create("custom").itemInput("items", 9).build(), plan, bindings);
        assertEquals(new Position(17, 8), single.positions().get(0));
        assertEquals(new Position(17, 26), single.positions().get(8));
    }

    @Test
    void hundredTankTabsScrollAndDispatchToTheLastPhysicalTank() {
        var definition = HatchBuilder.create("large").fluidInput("fluid", 100000, 100)
                .itemInput("items", 64).chemicalInput("chemical", 100000, 100).build();
        var modules = HatchModuleLayout.of(definition).descriptors();
        var events = new ArrayList<String>();
        var capacity = new UiBindingValue.LongValue(100000);
        var bindings = UiBindingSource.snapshot(Map.of("gauge_fluid_100.capacity", capacity, "gauge_chemical_100.capacity", capacity));
        var screen = assemble(new HatchUiAutoAssembler(), definition, SlotPlan.itemHatch(64, 64, true), bindings,
                (index, id, data) -> events.add(modules.get(index).instanceId()));
        var tabs = screen.tabs();
        assertEquals(3, tabs.children().size());
        for (int tab : List.of(0, 2)) {
            tabs.select(tab);
            var page = (AbsoluteLayer) tabs.children().get(tab);
            var view = page.children().stream().filter(ScrollViewElement.class::isInstance)
                    .map(ScrollViewElement.class::cast).findFirst().orElseThrow();
            assertEquals(100, view.content().children().size());
            assertEquals(0, view.offset());
            for (int offset = 0; offset < view.maximum(); offset += 18) {
                assertTrue(screen.root().dispatch(UiEvent.mouse(UiEvent.Kind.SCROLL, 80, 44, 0, 0, -1)));
            }
            assertEquals(view.maximum(), view.offset());
            var cell = view.content().children().getLast().bounds();
            int x = tabs.bounds().x() + view.bounds().x() + cell.x() + 9;
            int y = tabs.bounds().y() + view.bounds().y() + cell.y() + 9 - view.offset();
            assertTrue(screen.root().dispatch(press(x, y)));
        }
        assertEquals(List.of("gauge_fluid_100", "gauge_chemical_100"), events);
    }

    @Test
    void largeTankGroupsUseAvailableSpaceAndScrollOnlyOnOverflow() {
        var assembler = new HatchUiAutoAssembler();
        for (var definition : List.of(HatchBuilder.create("fluids").fluidOutput("out", 1000, 36).build(),
                HatchBuilder.create("chemicals").chemicalInput("gas", 2000, 37).build())) {
            var plan = HatchItemSlots.create(definition, Map.of()).plan();
            var screen = assemble(assembler, definition, plan, UiBindingSource.EMPTY);
            assertNull(screen.tabs());
            if (definition.id().equals("fluids")) {
                assertEquals(36, screen.panel().children().stream().filter(HatchTankSlot.class::isInstance).count());
                continue;
            }
            var view = screen.panel().children().stream().filter(ScrollViewElement.class::isInstance)
                    .map(ScrollViewElement.class::cast).findFirst().orElseThrow();
            assertTrue(view.maximum() > 0);
            assertEquals(definition.channels().size(), view.content().children().size());
        }
    }

    @Test
    void classicMixedAndDuplexLayoutsResolveTheCorrectSegments() {
        var assembler = new HatchUiAutoAssembler();
        var plan = SlotPlan.itemHatch(4, 4, true);
        var single = assemble(assembler, ITEMS.build(), plan, UiBindingSource.EMPTY);
        assertNull(single.tabs());
        assertEquals(new Position(70, 18), single.positions().get(0));
        assertEquals(new Position(88, 36), single.positions().get(3));
        var mixed = ITEMS.fluidInput("water", HatchTier.FLUIDS.getFirst()).build();
        var events = new ArrayList<Integer>();
        var modules = HatchModuleLayout.of(mixed).descriptors();
        var readings = UiBindingSource.snapshot(Map.of("gauge_water.capacity", new UiBindingValue.LongValue(100), "input_group.value", new UiBindingValue.LongValue(3)));
        var screen = assemble(assembler, mixed, plan, readings, (index, id, data) -> events.add(index));
        assertEquals(4, machine(screen).size());
        assertEquals(1, screen.root().exclusionAreas().size());
        assertFalse(screen.root().covers(182, 34));
        assertFalse(screen.root().dispatch(press(182, 70)));
        assertFalse(screen.root().dispatch(press(150, 34)));
        assertTrue(screen.root().dispatch(press(150, 14)));
        assertEquals("gauge_water", modules.get(events.getFirst()).instanceId());
        assertTrue(screen.root().dispatch(press(182, 10)));
        assertEquals("input_group", modules.get(events.getLast()).instanceId());
        var duplex = ITEMS.itemOutput("out", HatchTier.ITEMS.getFirst()).build();
        var slots = HatchItemSlots.create(duplex, Map.of("items", new HatchItemSlots.Size(4, 4), "out", new HatchItemSlots.Size(1, 0)));
        var duplexActions = new ArrayList<String>();
        var duplexModules = HatchModuleLayout.of(duplex).descriptors();
        var both = assemble(assembler, duplex, slots.plan(), readings, (index, id, data) -> duplexActions.add(duplexModules.get(index).instanceId()));
        assertEquals(4, machine(both).size());
        assertTrue(both.root().dispatch(press(182, 10)));
        assertTrue(both.root().dispatch(press(44, 15)));
        assertTrue(both.root().dispatch(press(182, 10)));
        assertEquals(List.of("input_group", "input_group"), duplexActions);
        assertEquals(List.of(4), List.copyOf(machine(both).keySet()));
        assertFalse(both.plan().writable(4));
        assertEquals(SlotSemantic.OUTPUT, both.plan().segment(4).semantic());
    }

    @Test
    void blueprintOverridesOrderVisibilityAndAtlasWithoutRenumbering() {
        var assembler = new HatchUiAutoAssembler();
        var duplex = ITEMS.itemOutput("out", HatchTier.ITEMS.getFirst()).build();
        var slots = HatchItemSlots.create(duplex, Map.of("items", new HatchItemSlots.Size(4, 4), "out", new HatchItemSlots.Size(1, 0)));
        var count = new AtomicInteger();
        var blueprint = new UiBlueprint(Map.of("out", new UiBlueprint.Rule(new UiBounds(16, 3, 18, 18), -1, UiBindingPredicate.flag("show"))), null, panel -> count.incrementAndGet()).nineSlice(GuiTextures.LEGACY_BUTTON);
        assembler.register(ID, blueprint);
        assertTrue(machine(assemble(assembler, duplex, slots.plan(), UiBindingSource.EMPTY)).isEmpty());
        var screen = assemble(assembler, duplex, slots.plan(), UiBindingSource.snapshot(Map.of("show", new UiBindingValue.BooleanValue(true))));
        assertSame(slots.plan(), screen.plan());
        assertEquals(Map.of(4, new Position(23, 32)), machine(screen));
        assertInstanceOf(NineSliceElement.class, screen.panel().children().getFirst());
        assertEquals(2, count.get());
        assembler.register(ResourceLocation.parse("other:dual"), UiBlueprint.DEFAULT);
        assertInstanceOf(NineSliceElement.class, assemble(assembler, duplex, slots.plan(), UiBindingSource.EMPTY).panel().children().getFirst());
    }

    @Test
    void wheelAndCapturedThumbUpdateVisibleSlotsWithoutChangingNumbers() {
        var mixed = ITEMS.fluidInput("water", HatchTier.FLUIDS.getFirst()).build();
        var screen = assemble(new HatchUiAutoAssembler(), mixed, SlotPlan.itemHatch(70, 68, true), UiBindingSource.EMPTY);
        var root = screen.root();
        assertEquals(28, machine(screen).size());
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
