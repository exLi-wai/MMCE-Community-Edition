package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.api.client.controller.ControllerUi;
import com.lw.modularmachine.api.client.gui.GuiActionView;
import com.lw.modularmachine.api.client.gui.GuiDrawCallback;
import com.lw.modularmachine.api.client.gui.GuiLayer;
import com.lw.modularmachine.api.client.gui.GuiLayoutMode;
import com.lw.modularmachine.api.client.gui.GuiNineSlice;
import com.lw.modularmachine.api.client.gui.GuiProgressFill;
import com.lw.modularmachine.api.client.gui.GuiRect;
import com.lw.modularmachine.api.client.gui.GuiStateView;
import com.lw.modularmachine.api.client.gui.GuiTextureRegion;
import com.lw.modularmachine.api.client.gui.MachineGuiBuilder;
import com.lw.modularmachine.api.client.gui.MachineGuiExtensions.Registration;
import com.lw.modularmachine.client.ui.BoundProgressBarElement;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.NineSliceElement;
import com.lw.modularmachine.client.ui.TextureRegionElement;
import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiElement;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** Each build owns its rule map and fresh, unattached decorations until the host validates the combined layout. */
public final class ClientGuiExtensionAdapter implements MachineGuiBuilder {

    private static final ConcurrentHashMap<ResourceLocation, Entry> REGISTRY = new ConcurrentHashMap<>();
    private static final AtomicLong REVISION = new AtomicLong();
    private static volatile ScriptLayer scripts = new ScriptLayer(0, Map.of());

    private record ScriptLayer(long revision, Map<ResourceLocation, Consumer<MachineGuiBuilder>> entries) {}

    private final Thread owner = Thread.currentThread();
    private final Set<String> controls;
    private GuiExtensionCallbacks callbacks;
    private Consumer<GuiTextures.Atlas> textures;
    private final Map<String, UiBlueprint.Rule> rules = new HashMap<>();
    private final List<UiElement> decorations = new ArrayList<>();
    private UiBounds window;
    private UiBlueprint.Layout layout;
    private boolean closed;

    private ClientGuiExtensionAdapter(ResourceLocation id, Set<String> controls, Map<String, UiControls.Action> actions, Consumer<GuiTextures.Atlas> textures) {
        this.controls = controls;
        callbacks = new GuiExtensionCallbacks(id, actions);
        this.textures = textures;
    }

    private static final class Entry {

        private final Consumer<MachineGuiBuilder> customize;

        Entry(Consumer<MachineGuiBuilder> customize) {
            this.customize = Objects.requireNonNull(customize);
        }
    }

    public static Registration register(ResourceLocation id, Consumer<MachineGuiBuilder> customize) {
        var entry = new Entry(customize);
        REGISTRY.put(Objects.requireNonNull(id), entry);
        REVISION.incrementAndGet();
        return () -> {
            if (REGISTRY.remove(id, entry)) {
                REVISION.incrementAndGet();
            }
        };
    }

    static long revision() {
        return REVISION.get() + scripts.revision();
    }

    /** A single publication for the whole script load, with no registration handles shared with addons. */
    public static synchronized void replaceScripts(Map<ResourceLocation, ? extends Consumer<MachineGuiBuilder>> next) {
        scripts = new ScriptLayer(scripts.revision() + 1, Map.copyOf(next));
    }

    static Consumer<MachineGuiBuilder> script(ResourceLocation id) {
        return scripts.entries().get(id);
    }

    static boolean contains(ResourceLocation id) {
        return REGISTRY.containsKey(id);
    }

    static UiBlueprint apply(ResourceLocation id, UiBlueprint base, Set<String> controls, Map<String, UiControls.Action> actions, Consumer<GuiTextures.Atlas> textures) {
        var entry = REGISTRY.get(id);
        if (entry == null) {
            return base;
        }
        return apply(id, base, controls, actions, textures, entry.customize);
    }

    static UiBlueprint apply(ResourceLocation id, UiBlueprint base, Set<String> controls, Map<String, UiControls.Action> actions, Consumer<GuiTextures.Atlas> textures, Consumer<MachineGuiBuilder> customize) {
        var builder = new ClientGuiExtensionAdapter(id, controls, actions, textures);
        try {
            customize.accept(builder);
            return builder.finish(base);
        } finally {
            builder.closed = true;
            builder.decorations.clear();
            builder.rules.clear();
            builder.callbacks = null;
            builder.textures = null;
        }
    }

    private UiBlueprint finish(UiBlueprint base) {
        if (window == null && layout == null && rules.isEmpty() && decorations.isEmpty()) {
            return base;
        }
        var merged = new HashMap<>(base.rules());
        merged.putAll(rules);
        var elements = List.copyOf(decorations);
        var mode = layout == null ? base.layout() : layout;
        var size = window == null ? base.window() : window;
        return new UiBlueprint(merged, base.background(), panel -> {
            base.decorate().accept(panel);
            for (var element : elements) {
                if (!element.floating()) {
                    element.bounds().requireInside(panel.bounds().width(), panel.bounds().height());
                }
                panel.add(element);
            }
        }, size, base.style(), mode);
    }

    private void checkOpen() {
        if (owner != Thread.currentThread() || closed) {
            throw new IllegalStateException("GUI customization has ended");
        }
    }

    private static UiBounds bounds(GuiRect rect) {
        return new UiBounds(rect.x(), rect.y(), rect.width(), rect.height());
    }

    @Override
    public MachineGuiBuilder window(int width, int height) {
        checkOpen();
        window = bounds(new GuiRect(0, 0, width, height));
        return this;
    }

    @Override
    public MachineGuiBuilder layout(GuiLayoutMode mode) {
        checkOpen();
        layout = UiBlueprint.Layout.valueOf(mode.name());
        return this;
    }

    @Override
    public MachineGuiBuilder region(String name, GuiRect area, int columns, Predicate<GuiStateView> visible) {
        checkOpen();
        if (!controls.contains(name) || columns < 0 || columns > 64) {
            throw new IllegalArgumentException("Invalid GUI region or columns");
        }
        rules.put(name, new UiBlueprint.Rule(bounds(area), 0, callbacks.visibility(visible), columns, UiBlueprint.Align.START, null));
        return this;
    }

    @Override
    public MachineGuiBuilder addExclusion(GuiRect area) {
        var placement = new Placement(UiLayer.OVERLAY, bounds(area));
        placement.floating();
        placement.add(new CustomDrawElement(UiLayer.OVERLAY, placement.area, ignored -> {}));
        return this;
    }

    @Override
    public Elements at(GuiLayer layer, GuiRect area) {
        checkOpen();
        return new Placement(UiLayer.valueOf(layer.name()), bounds(area));
    }

    private GuiTextures.NineSlice slice(GuiNineSlice source) {
        var borders = new GuiTextures.Borders(source.left(), source.top(), source.right(), source.bottom());
        var slice = new GuiTextures.NineSlice(source.texture(), source.u(), source.v(), source.width(), source.height(), source.textureWidth(), source.textureHeight(), borders);
        textures.accept(new GuiTextures.Atlas(source.texture(), source.textureWidth(), source.textureHeight()));
        return slice;
    }

    private final class Placement implements Elements {

        private final UiLayer layer;
        private final UiBounds area;
        private boolean floating;
        private Predicate<GuiStateView> visible;

        Placement(UiLayer layer, UiBounds area) {
            this.layer = layer;
            this.area = area;
        }

        @Override
        public Elements floating() {
            checkOpen();
            floating = true;
            return this;
        }

        @Override
        public Elements visibleWhen(Predicate<GuiStateView> condition) {
            checkOpen();
            visible = Objects.requireNonNull(condition);
            return this;
        }

        private void add(UiElement element) {
            checkOpen();
            if (decorations.size() >= UiTemplateLoader.MAX_ELEMENTS) {
                throw new IllegalArgumentException("Java GUI element budget exceeded");
            }
            if (visible != null) {
                element.visibleWhen(callbacks.visibility(visible));
            }
            decorations.add(floating ? element.floating(false) : element);
        }

        @Override
        public void text(Function<GuiStateView, Component> value, int color, boolean shadow) {
            checkOpen();
            add(callbacks.text(layer, area, Objects.requireNonNull(value), color, shadow));
        }

        @Override
        public void gradient(int from, int to, boolean horizontal) {
            add(UiControls.gradient(layer, area, from, to, horizontal));
        }

        @Override
        public void texture(GuiTextureRegion source) {
            checkOpen();
            var atlas = new GuiTextures.Atlas(source.texture(), source.textureWidth(), source.textureHeight());
            var frames = new TextureRegionElement.Frames(source.frameCount(), source.stepU(), source.stepV(), source.ticksPerFrame(), source.binding());
            var element = new TextureRegionElement(layer, area, atlas, source.u(), source.v(), frames);
            textures.accept(atlas);
            add(element);
        }

        @Override
        public void nineSlice(GuiNineSlice source) {
            checkOpen();
            add(new NineSliceElement(layer, area, slice(source)));
        }

        @Override
        public void progress(GuiProgressFill fill) {
            checkOpen();
            var direction = BoundProgressBarElement.Direction.valueOf(fill.direction().name());
            var texture = fill.texture() == null ? null : slice(fill.texture());
            add(new BoundProgressBarElement(layer, area, ControllerUi.checkedKey(fill.binding()), direction, fill.color(), null, texture));
        }

        @Override
        public void tooltip(Function<GuiStateView, List<Component>> lines) {
            checkOpen();
            add(callbacks.tooltip(layer, area, Objects.requireNonNull(lines)));
        }

        @Override
        public void button(String label, String action, Consumer<GuiActionView> click) {
            checkOpen();
            add(UiControls.button(layer, area, ControllerUi.checkedText(label), callbacks.button(action, Objects.requireNonNull(click)), UiStyle.DEFAULT));
        }

        @Override
        public void draw(GuiDrawCallback callback) {
            checkOpen();
            add(callbacks.draw(layer, area, Objects.requireNonNull(callback)));
        }
    }
}
