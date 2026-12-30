package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.api.client.gui.DraggablePanel;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.module.UiBindingSource;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** One tree per screen initialization. Draw, hit testing and exclusion use the same screen rectangles. */
public final class UiRoot {

    @FunctionalInterface
    public interface Actions {

        void send(int moduleIndex, int actionId, byte[] bytes);
    }

    public record Placement(UiElement element, UiBounds bounds, UiBounds clip) {

        boolean hit(UiEvent event) {
            return bounds.contains(event.x(), event.y()) && (clip == null || clip.contains(event.x(), event.y()));
        }
    }

    private final AbsoluteLayer tree;
    private final UiBindingSource bindings;
    private final Actions actions;
    private final List<Supplier<ScreenRectangle>> extra = new ArrayList<>();
    private final List<ScreenRectangle> frameExtra = new ArrayList<>();
    // A null owner reserves a cancelled button until its release, without retaining the old element.
    private final Map<Integer, UiElement> captured = new HashMap<>();
    private UiElement focus;
    private List<Placement> frame;
    private List<Component> tooltip = List.of();
    private long frameId;
    private long inputRevision;

    public UiRoot(AbsoluteLayer tree, UiBindingSource bindings, Actions actions) {
        this.tree = tree;
        this.bindings = bindings;
        this.actions = actions;
    }

    /** Screen-space input shield. The moving panel supplies its own exclusion, independent of the shield. */
    public void mountModal(int width, int height, Supplier<? extends GuiEventListener> target, Consumer<UiRenderContext> draw) {
        var screen = new UiBounds(-tree.bounds().x(), -tree.bounds().y(), width, height);
        tree.add(new CustomDrawElement(UiLayer.OVERLAY, screen, draw, (event, source, host) -> {
            var listener = target.get();
            return listener != null && event.dispatchTo(listener);
        }).visibleWhen(source -> target.get() != null).modalOnly());
    }

    public void exclude(Supplier<ScreenRectangle> area) {
        extra.add(area);
    }

    /** Adds a rectangle expressed relative to this screen's window. */
    public void excludeLocal(int x, int y, int width, int height) {
        if (frameExtra.size() >= 128 || width <= 0 || height <= 0 || width > 4096 || height > 4096) {
            return;
        }
        UiBounds origin = tree.bounds();
        frameExtra.add(new ScreenRectangle(origin.x() + x, origin.y() + y, width, height));
    }

    public UiBindingSource bindings() {
        return bindings;
    }

    public UiBounds windowBounds() {
        return tree.bounds();
    }

    public void exclude(DraggablePanel panel) {
        exclude(panel::bounds);
    }

    public List<Rect2i> exclusionAreas() {
        var result = new ArrayList<Rect2i>();
        for (var p : layout()) {
            if (p.element().floating()) {
                UiBounds area = p.clip() == null ? p.bounds() : p.bounds().intersect(p.clip());
                if (area.width() > 0 && area.height() > 0) {
                    result.add(new Rect2i(area.x(), area.y(), area.width(), area.height()));
                }
            }
        }
        for (var supplier : extra) {
            var area = supplier.get();
            if (area != null && area.width() > 0 && area.height() > 0) {
                result.add(new Rect2i(area.left(), area.top(), area.width(), area.height()));
            }
        }
        for (var area : frameExtra) {
            result.add(new Rect2i(area.left(), area.top(), area.width(), area.height()));
        }
        return List.copyOf(result);
    }

    public boolean covers(double x, double y) {
        return exclusionAreas().stream().anyMatch(area -> x >= area.getX() && y >= area.getY() && x < area.getX() + area.getWidth() && y < area.getY() + area.getHeight());
    }

    /** Resolve visibility and geometry once for all four hooks, then release the frame on exit. */
    public void beginFrame() {
        frameId++;
        frameExtra.clear();
        frame = layout();
    }

    public long frameId() {
        return frameId;
    }

    public void endFrame() {
        frame = null;
    }

    public List<Placement> layout() {
        if (frame != null) {
            return frame;
        }
        var placements = new ArrayList<Placement>();
        collect(tree, 0, 0, null, placements);
        placements.sort(Comparator.comparing(p -> p.element().layer()));
        return List.copyOf(placements);
    }

    private void collect(UiElement element, int x, int y, UiBounds clip, List<Placement> placements) {
        if (!element.visible(bindings)) {
            return;
        }
        element.root = this;
        UiBounds bounds = element.placement(bindings).move(x, y);
        if (element instanceof UiContainer container) {
            if (container.clipped()) {
                clip = clip == null ? bounds : bounds.intersect(clip);
            }
            if (clip != null && (clip.width() == 0 || clip.height() == 0)) {
                return;
            }
            if (container.paintsContainer() || container.floating() || container.modal()) {
                placements.add(new Placement(container, bounds, clip));
            }
            for (var child : container.layoutChildren(bindings)) {
                collect(child, bounds.x(), bounds.y(), clip, placements);
            }
        } else {
            var visible = clip == null ? bounds : bounds.intersect(clip);
            if (visible.width() > 0 && visible.height() > 0) {
                placements.add(new Placement(element, bounds, clip));
            }
        }
    }

    public Map<Integer, Position> slotPositions() {
        var slots = new LinkedHashMap<Integer, Position>();
        var bounds = tree.bounds();
        for (var placement : layout()) {
            if (placement.element() instanceof ItemSlotGridElement grid) {
                var area = placement.bounds();
                var visible = placement.clip() == null ? area : area.intersect(placement.clip());
                visible.move(-bounds.x(), -bounds.y()).requireInside(bounds.width(), bounds.height());
                grid.positions(placement, bounds.x(), bounds.y(), slots);
            }
        }
        return slots;
    }

    public void visit(UiLayer layer, Consumer<Placement> draw) {
        for (var placement : layout()) {
            if (placement.element().layer() == layer) {
                draw.accept(placement);
            }
        }
    }

    /** The topmost hovered element wins. Draw only after all local poses and scroll clips have closed. */
    void requestTooltip(List<Component> lines) {
        tooltip = List.copyOf(lines);
    }

    public void render(UiLayer layer, GuiGraphics graphics, Font font, int x, int y, long tick, float partialTick) {
        UiElement modal;
        if (layer == UiLayer.OVERLAY) {
            modal = topModal(layout().reversed());
        } else {
            modal = null;
        }
        try {
            visit(layer, p -> {
                int mouseX = x;
                int mouseY = y;
                if (!inScope(p.element(), modal)) {
                    mouseX = -10000;
                    mouseY = -10000;
                }
                UiRenderContext.draw(this, p, graphics, font, mouseX, mouseY, tick, partialTick, bindings, actions);
            });
            if (!tooltip.isEmpty()) {
                graphics.renderComponentTooltip(font, tooltip, x, y);
            }
        } finally {
            tooltip = List.of();
        }
    }

    private static UiElement topModal(List<Placement> stack) {
        return stack.stream().map(Placement::element).filter(UiElement::modal).findFirst().orElse(null);
    }

    public boolean modal() {
        return layout().stream().anyMatch(p -> p.element().modal());
    }

    void invalidate(UiElement scope) {
        frame = null;
        if (focus != null && inScope(focus, scope)) {
            focus(null);
        }
        captured.replaceAll((button, owner) -> inScope(owner, scope) ? null : owner);
    }

    public void clearFocus() {
        focus(null);
        inputRevision++;
        captured.clear();
    }

    private void focus(UiElement target) {
        if (target == focus) {
            return;
        }
        if (focus != null) {
            focus.focusChanged(false);
        }
        focus = target;
        if (focus != null) {
            focus.focusChanged(true);
        }
    }

    public boolean dispatch(UiEvent event) {
        var stack = layout().reversed();
        // A modal container owns input for its subtree, even across different paint layers.
        var modal = topModal(stack);
        if (event.kind() == UiEvent.Kind.PRESS) {
            captured.remove(event.code());
        }
        if (focus != null && (!inScope(focus, modal) || stack.stream().noneMatch(p -> p.element() == focus))) {
            focus(null);
        }
        // A captured gesture never retargets another element, including a replacement modal.
        if ((event.kind() == UiEvent.Kind.DRAG || event.kind() == UiEvent.Kind.RELEASE) && captured.containsKey(event.code())) {
            UiElement capture;
            if (event.kind() == UiEvent.Kind.RELEASE) {
                capture = captured.remove(event.code());
            } else {
                capture = captured.get(event.code());
            }
            if (capture == null) {
                return true;
            }
            for (var placement : stack) {
                if (placement.element() == capture && inScope(capture, modal)) {
                    return deliver(placement, event, true);
                }
            }
            // Keep the button reserved until release, even if its owner becomes visible again.
            if (event.kind() == UiEvent.Kind.DRAG) {
                captured.put(event.code(), null);
            }
            return true;
        }
        for (var placement : stack) {
            var element = placement.element();
            if (element == modal || !inScope(element, modal)) {
                continue;
            }
            boolean target;
            if (event.keyboard()) {
                target = focus == element;
            } else {
                target = placement.hit(event);
            }
            boolean block = element.floating() && (event.kind() == UiEvent.Kind.PRESS || event.kind() == UiEvent.Kind.SCROLL);
            if (target && deliver(placement, event, block)) {
                return true;
            }
        }
        if (modal != null) {
            for (var placement : stack) {
                if (placement.element() == modal) {
                    return deliver(placement, event, true);
                }
            }
        }
        if (event.kind() == UiEvent.Kind.PRESS) {
            focus(null);
        }
        return false;
    }

    private boolean deliver(Placement placement, UiEvent event, boolean block) {
        var element = placement.element();
        long revision = inputRevision;
        boolean handled = element.input(event.local(placement.bounds()), bindings, actions);
        if (revision != inputRevision) {
            // The callback opened or closed a panel. Do not restore its old focus or capture.
            return true;
        }
        if (!handled && !block) {
            return false;
        }
        if (event.kind() == UiEvent.Kind.PRESS) {
            focus(element);
            captured.put(event.code(), element);
        }
        return true;
    }

    private static boolean inScope(UiElement element, UiElement modal) {
        if (modal == null) {
            return true;
        }
        for (UiElement current = element; current != null; current = current.parent) {
            if (current == modal) {
                return true;
            }
        }
        return false;
    }
}
