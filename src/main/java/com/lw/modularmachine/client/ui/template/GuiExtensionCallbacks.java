package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.api.client.controller.ControllerUi;
import com.lw.modularmachine.api.client.gui.GuiActionView;
import com.lw.modularmachine.api.client.gui.GuiDrawCallback;
import com.lw.modularmachine.api.client.gui.GuiDrawContext;
import com.lw.modularmachine.api.client.gui.GuiRect;
import com.lw.modularmachine.api.client.gui.GuiStateView;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiElement;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.UiRenderContext;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** Short-lived views detach from the menu before returning to the host. A failed callback publishes nothing. */
final class GuiExtensionCallbacks {

    private static final Logger LOGGER = LoggerFactory.getLogger(GuiExtensionCallbacks.class);
    private final ResourceLocation id;
    private final Map<String, UiControls.Action> actions;
    private boolean warned;

    GuiExtensionCallbacks(ResourceLocation id, Map<String, UiControls.Action> actions) {
        this.id = id;
        this.actions = actions;
    }

    private void warn(Throwable failure) {
        if (!warned) {
            warned = true;
            LOGGER.warn("Ignoring GUI callback failure for {} ({})", id, failure.getClass().getSimpleName());
        }
    }

    private <T> T read(UiBindingSource source, Function<GuiStateView, T> callback, T fallback) {
        var state = new State(source);
        try {
            return Objects.requireNonNull(callback.apply(state));
        } catch (RuntimeException | LinkageError failure) {
            warn(failure);
            return fallback;
        } finally {
            state.close();
        }
    }

    UiBindingPredicate visibility(Predicate<GuiStateView> condition) {
        Objects.requireNonNull(condition);
        return source -> read(source, condition::test, false);
    }

    UiElement text(UiLayer layer, UiBounds area, Function<GuiStateView, Component> value, int color, boolean shadow) {
        return new CustomDrawElement(layer, area, c -> read(c.bindings(), state -> {
            var text = Objects.requireNonNull(value.apply(state));
            c.clipped(new UiBounds(0, 0, area.width(), area.height()), () -> c.graphics().drawString(c.font(), text, 0, 0, color, shadow));
            return true;
        }, false));
    }

    UiElement tooltip(UiLayer layer, UiBounds area, Function<GuiStateView, List<Component>> lines) {
        return new CustomDrawElement(layer, area, context -> {
            if (!context.hovered()) {
                return;
            }
            read(context.bindings(), state -> {
                var result = lines.apply(state);
                if (result.size() > 32) {
                    throw new IllegalArgumentException("Too many tooltip lines");
                }
                context.tooltip(List.copyOf(result));
                return true;
            }, false);
        });
    }

    UiControls.Action button(String name, Consumer<GuiActionView> click) {
        var action = name == null ? null : actions.get(name);
        if (action == null) {
            return UiControls.Action.DISABLED;
        }
        return new UiControls.Action(action.enabled(), () -> {
            var view = new Click(name, actions);
            try {
                click.accept(view);
            } catch (RuntimeException | LinkageError failure) {
                warn(failure);
                return;
            } finally {
                view.actions = Map.of();
            }
            if (view.requested) {
                action.invoke();
            }
        });
    }

    UiElement draw(UiLayer layer, UiBounds area, GuiDrawCallback callback) {
        var rect = new GuiRect(area.x(), area.y(), area.width(), area.height());
        return new CustomDrawElement(layer, area, context -> {
            var frame = new Frame(context, rect);
            try {
                frame.paint(callback);
                for (var exclusion : frame.exclusions) {
                    context.root().excludeLocal(exclusion.x(), exclusion.y(), exclusion.width(), exclusion.height());
                }
            } catch (RuntimeException | LinkageError failure) {
                warn(failure);
            } finally {
                frame.state.close();
                frame.context = null;
            }
        });
    }

    private static final class Click implements GuiActionView {

        private final Thread owner = Thread.currentThread();
        private final String name;
        private Map<String, UiControls.Action> actions;
        private boolean requested;

        Click(String name, Map<String, UiControls.Action> actions) {
            this.name = name;
            this.actions = actions;
        }

        @Override
        public boolean has(String key) {
            return owner == Thread.currentThread() && key != null && actions.containsKey(key);
        }

        @Override
        public boolean isAvailable(String key) {
            return has(key) && actions.get(key).enabled().getAsBoolean();
        }

        @Override
        public boolean trigger(String key) {
            if (!name.equals(key) || requested || !isAvailable(key)) {
                return false;
            }
            requested = true;
            return true;
        }
    }

    private static final class State implements GuiStateView {

        private final Thread owner = Thread.currentThread();
        private UiBindingSource source;

        State(UiBindingSource source) {
            this.source = source;
        }

        void close() {
            source = UiBindingSource.EMPTY;
        }

        private UiBindingValue get(String key) {
            if (owner != Thread.currentThread()) {
                return UiBindingValue.EMPTY;
            }
            try {
                return source.get(ControllerUi.checkedKey(key));
            } catch (IllegalArgumentException invalid) {
                return UiBindingValue.EMPTY;
            }
        }

        @Override
        public boolean has(String key) {
            return get(key) != UiBindingValue.EMPTY;
        }

        @Override
        public boolean flag(String key) {
            return get(key) instanceof UiBindingValue.BooleanValue value && value.value();
        }

        @Override
        public double number(String key) {
            return get(key).number(0);
        }

        @Override
        public double ratio(String key) {
            return Math.clamp(number(key), 0, 1);
        }

        @Override
        public String text(String key) {
            return get(key).text();
        }
    }

    /** Share the buffer but keep a separate pose stack and unwind only scissors opened by this callback. */
    private static final class CallbackGraphics extends GuiGraphics {

        private final GuiGraphics host;
        private int scissors;

        CallbackGraphics(GuiGraphics host) {
            super(Minecraft.getInstance(), host.bufferSource());
            this.host = host;
            pose().last().pose().set(host.pose().last().pose());
            pose().last().normal().set(host.pose().last().normal());
        }

        @Override
        public void enableScissor(int left, int top, int right, int bottom) {
            host.enableScissor(left, top, right, bottom);
            scissors++;
        }

        @Override
        public void disableScissor() {
            if (scissors == 0) {
                throw new IllegalStateException("No callback scissor to close");
            }
            scissors--;
            host.disableScissor();
        }

        @Override
        public boolean containsPointInScissor(int x, int y) {
            return host.containsPointInScissor(x, y);
        }

        void finish() {
            while (scissors > 0) {
                disableScissor();
            }
        }
    }

    private static final class Frame implements GuiDrawContext {

        private final Thread owner = Thread.currentThread();
        private final GuiRect bounds;
        private final State state;
        private final List<GuiRect> exclusions = new ArrayList<>();
        private UiRenderContext context;
        private CallbackGraphics graphics;

        Frame(UiRenderContext context, GuiRect bounds) {
            this.context = context;
            this.bounds = bounds;
            state = new State(context.bindings());
        }

        private UiRenderContext current() {
            if (Thread.currentThread() != owner || context == null) {
                throw new IllegalStateException("Outside GUI draw callback");
            }
            return context;
        }

        @Override
        public GuiGraphics graphics() {
            var host = current().graphics();
            if (graphics == null) {
                graphics = new CallbackGraphics(host);
            }
            return graphics;
        }

        void paint(GuiDrawCallback callback) {
            try {
                callback.draw(this);
            } finally {
                if (graphics != null) {
                    graphics.finish();
                    graphics = null;
                }
            }
        }

        @Override
        public Font font() {
            return current().font();
        }

        @Override
        public GuiRect bounds() {
            return bounds;
        }

        @Override
        public int windowWidth() {
            return current().root().windowBounds().width();
        }

        @Override
        public int windowHeight() {
            return current().root().windowBounds().height();
        }

        @Override
        public int mouseX() {
            return current().mouseX();
        }

        @Override
        public int mouseY() {
            return current().mouseY();
        }

        @Override
        public float partialTick() {
            return current().partialTick();
        }

        @Override
        public GuiStateView state() {
            return state;
        }

        @Override
        public long frameId() {
            return current().root().frameId();
        }

        @Override
        public void tooltip(Component line) {
            current().tooltip(List.of(line));
        }

        @Override
        public void addExclusion(GuiRect rectangle) {
            current();
            if (exclusions.size() >= UiTemplateLoader.MAX_ELEMENTS) {
                throw new IllegalArgumentException("GUI exclusion budget exceeded");
            }
            exclusions.add(Objects.requireNonNull(rectangle));
        }
    }
}
