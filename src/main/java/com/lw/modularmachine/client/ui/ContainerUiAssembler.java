package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.util.client.gui.GuiTextures;
import com.lw.modularmachine.util.client.gui.GuiTextures.SlotFrame;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Centered container candidate. Validate every grid, including those initially hidden, before publishing slots. */
public class ContainerUiAssembler {

    private static final String INVENTORY = "player.inventory";
    private static final String HOTBAR = "player.hotbar";
    public static final Set<String> PLAYER_CONTROLS = Set.of(INVENTORY, HOTBAR);
    private static final int PLAYER_WIDTH = 9 * SlotGrid.PITCH;

    private final UiBlueprint blueprint;
    private final AbsoluteLayer panel;
    private final UiRoot root;
    private final Map<String, NativeWidgetElement> widgets = new LinkedHashMap<>();
    private final List<UiBounds> occupied = new ArrayList<>();

    public ContainerUiAssembler(UiBlueprint blueprint, UiBounds defaults, GuiTextures.Atlas atlas, int width, int height, UiBindingSource bindings) {
        this(blueprint, blueprint.sizeOr(defaults), width, height, bindings, (module, action, bytes) -> {});
        if (blueprint.layout() == UiBlueprint.Layout.TABS) {
            throw new IllegalArgumentException("This window has no channel tabs");
        }
        var window = blueprint.sizeOr(defaults);
        if (builtIn()) {
            panel.add(new TextureRegionElement(UiLayer.BACKGROUND, window, atlas, 0, 0));
        } else {
            blueprint.mountBackground(panel, window);
        }
    }

    ContainerUiAssembler(UiBlueprint blueprint, UiBounds window, int width, int height, UiBindingSource bindings, UiRoot.Actions actions) {
        this.blueprint = blueprint;
        panel = new AbsoluteLayer(window.move((width - window.width()) / 2, (height - window.height()) / 2), false);
        root = new UiRoot(panel, bindings, actions);
    }

    public boolean builtIn() {
        return blueprint == UiBlueprint.DEFAULT;
    }

    int centeredPlayerSlots(SlotPlan plan) {
        return playerSlotsAt(plan, (panel.bounds().width() - PLAYER_WIDTH) / 2 + 1, 0);
    }

    /** Anchor by the first item pixel. Hidden grids still reserve space above the bottom edge. */
    public int playerSlotsAt(SlotPlan plan, int playerX, int extraBottom) {
        int top = panel.bounds().height();
        int y = top - 83 - extraBottom;
        for (var segment : plan.segments()) {
            var area = switch (segment.semantic()) {
                case PLAYER_INVENTORY -> grid(INVENTORY, new UiBounds(playerX - 1, y, PLAYER_WIDTH, 54), plan, segment, 9);
                case PLAYER_HOTBAR -> grid(HOTBAR, new UiBounds(playerX - 1, y + 58, PLAYER_WIDTH, 18), plan, segment, 9);
                default -> null;
            };
            if (area != null) {
                top = Math.min(top, area.y());
            }
        }
        return top;
    }

    public void grid(String id, UiBounds fallback, SlotPlan plan, int firstSlot, int columns) {
        grid(id, fallback, plan, plan.segment(firstSlot), columns);
    }

    private UiBounds grid(String id, UiBounds fallback, SlotPlan plan, SlotPlan.Segment segment, int columns) {
        var area = reserve(id, fallback);
        var rule = rule(id);
        panel.add(new ItemSlotGridElement(area, plan, segment, rule.columns() == 0 ? columns : rule.columns(),
                slotFrame(SlotFrame.VANILLA)).visibleWhen(rule.visible()));
        return area;
    }

    public SlotFrame slotFrame(SlotFrame fallback) {
        return SlotFrame.select(builtIn(), blueprint.style().slot(), fallback);
    }

    /** Virtual resource grids and physical slots must never share a hit area, even when initially hidden. */
    public UiBounds reserve(String id, UiBounds fallback) {
        return reserve(place(id, fallback));
    }

    UiBounds reserve(UiBounds area) {
        area.requireInside(panel.bounds().width(), panel.bounds().height());
        if (!available(area)) {
            throw new IllegalArgumentException("Overlapping slot grids");
        }
        occupied.add(area);
        return area;
    }

    public boolean available(UiBounds area) {
        for (var other : occupied) {
            var overlap = area.intersect(other);
            if (overlap.width() != 0 && overlap.height() != 0) {
                return false;
            }
        }
        return true;
    }

    /** Keep registration order for vanilla focus traversal, independent of how screens retrieve controls. */
    public void widget(String id, UiBounds area, AbstractWidget widget, BooleanSupplier enabled) {
        widget(id, rule(id), area, widget, enabled, UiBindingPredicate.ALWAYS);
    }

    /** Multiple buttons in a grid share the grid's template rule and have independent visibility. */
    public void widget(String id, UiBlueprint.Rule rule, UiBounds area, AbstractWidget widget, BooleanSupplier enabled, UiBindingPredicate visible) {
        var element = new NativeWidgetElement(rule.layerOr(UiLayer.BEHIND_SLOTS), area, widget, enabled);
        if (widgets.putIfAbsent(id, element) != null) {
            throw new IllegalArgumentException("Duplicate native widget: " + id);
        }
        panel.add(element.visibleWhen(source -> visible.test(source) && rule.visible().test(source)));
    }

    public void button(String id, Component label, UiBounds area, Action action) {
        var button = Button.builder(label, ignored -> action.invoke()).bounds(0, 0, area.width(), area.height()).build();
        widget(id, area, button, action.enabled());
    }

    public <T extends AbstractWidget> T widget(String id, Class<T> type) {
        var element = widgets.get(id);
        if (element == null) {
            throw new IllegalArgumentException("Unknown native widget: " + id);
        }
        return type.cast(element.widget());
    }

    public List<NativeWidgetElement> widgets() {
        return List.copyOf(widgets.values());
    }

    public void draw(String id, UiBounds fallback, UiLayer layer, Consumer<UiRenderContext> paint) {
        var rule = rule(id);
        panel.add(new CustomDrawElement(rule.layerOr(layer), place(id, fallback), paint).visibleWhen(rule.visible()));
    }

    public UiBounds place(String id, UiBounds fallback) {
        var window = panel.bounds();
        return rule(id).place(fallback, window.width(), blueprint.style().padding()).requireInside(window.width(), window.height());
    }

    public UiBlueprint.Rule rule(String id) {
        return blueprint.rule(id);
    }

    public AbsoluteLayer panel() {
        return panel;
    }

    public UiRoot root() {
        return root;
    }
}
