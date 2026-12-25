package com.lw.modularmachine.integration.kubejs.gui;

import com.lw.modularmachine.api.client.gui.GuiLayer;
import com.lw.modularmachine.api.client.gui.GuiLayoutMode;
import com.lw.modularmachine.api.client.gui.GuiNineSlice;
import com.lw.modularmachine.api.client.gui.GuiProgressFill;
import com.lw.modularmachine.api.client.gui.GuiRect;
import com.lw.modularmachine.api.client.gui.GuiStateView;
import com.lw.modularmachine.api.client.gui.GuiTextureRegion;
import com.lw.modularmachine.api.client.gui.MachineGuiBuilder;
import com.lw.modularmachine.client.ui.template.ClientGuiExtensionAdapter;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.lw.modularmachine.integration.kubejs.gui.GuiPlan.*;

/** Loaded exclusively by ClientBootstrap. The public Java builder owns all host validation and action dispatch. */
public final class KubeJSGuiInstaller {

    private static Map<ResourceLocation, Target> installed = Map.of();

    private KubeJSGuiInstaller() {}

    public static void initialize() {
        KubeJSGuiClientBridge.setInstaller(KubeJSGuiInstaller::replace);
    }

    private static void replace(Map<ResourceLocation, GuiPlan> plans) {
        var next = new HashMap<ResourceLocation, Target>();
        plans.forEach((id, plan) -> next.put(id, new Target(plan)));
        ClientGuiExtensionAdapter.replaceScripts(next);
        installed.values().forEach(target -> target.plan = null);
        installed = next;
    }

    private static GuiRect bounds(Rect area) {
        return new GuiRect(area.x(), area.y(), area.width(), area.height());
    }

    private static GuiNineSlice source(Slice image) {
        var area = image.source();
        int border = image.border();
        return new GuiNineSlice(image.id(), area.x(), area.y(), area.width(), area.height(), image.atlas().width(), image.atlas().height(), border, border, border, border);
    }

    private static KubeJSGuiState state(GuiStateView view) {
        return new KubeJSGuiState(view::has, view::flag, view::number, view::ratio, view::text);
    }

    /** Mounted controls retain only this revocable target and numeric indices, never old script closures. */
    private static final class Target implements Consumer<MachineGuiBuilder> {

        private volatile GuiPlan plan;

        Target(GuiPlan plan) {
            this.plan = plan;
        }

        @Override
        public void accept(MachineGuiBuilder gui) {
            var current = plan;
            if (current == null) {
                return;
            }
            if (current.window() != null) {
                gui.window(current.window().width(), current.window().height());
            }
            if (current.layout() != null) {
                gui.layout(GuiLayoutMode.valueOf(current.layout()));
            }
            for (int i = 0; i < current.regions().size(); i++) {
                int index = i;
                var region = current.regions().get(i);
                gui.region(region.name(), bounds(region.bounds()), region.columns(), view -> {
                    var active = plan;
                    return active != null && active.regions().get(index).visible().test(state(view));
                });
            }
            for (var area : current.exclusions()) {
                gui.addExclusion(bounds(area));
            }
            var renderer = new KubeJSGuiRenderer();
            for (int i = 0; i < current.elements().size(); i++) {
                mount(gui, current.elements().get(i), i, renderer);
            }
        }

        private Paint paint(int index) {
            var active = plan;
            return active == null ? null : active.elements().get(index).paint();
        }

        private void mount(MachineGuiBuilder gui, Element element, int index, KubeJSGuiRenderer renderer) {
            var area = element.bounds();
            var at = gui.at(GuiLayer.valueOf(element.layer()), bounds(area));
            if (element.floating()) {
                at.floating();
            }
            at.visibleWhen(view -> {
                var active = plan;
                if (active == null) {
                    return false;
                }
                var visible = active.elements().get(index).visible();
                return visible == null || visible.test(state(view));
            });
            switch (element.paint()) {
                case Text label -> at.text(view -> paint(index) instanceof Text current ?
                        Component.literal(text(current.value().apply(state(view)))) : Component.empty(), label.color(), label.shadow());
                case Tooltip ignored -> at.tooltip(view -> paint(index) instanceof Tooltip current ?
                        List.of(Component.literal(text(current.line().apply(state(view))))) : List.of());
                case Gradient gradient -> at.gradient(gradient.from(), gradient.to(), gradient.horizontal());
                case Texture animation -> {
                    var first = animation.first();
                    at.texture(new GuiTextureRegion(first.id(), first.atlas().width(), first.atlas().height(), first.source().x(), first.source().y(),
                            animation.count(), animation.stepU(), animation.stepV(), animation.ticks(), animation.binding()));
                }
                case Slice image -> at.nineSlice(source(image));
                case Progress bar -> at.progress(new GuiProgressFill(bar.binding(), GuiProgressFill.Direction.valueOf(bar.direction()), bar.color(),
                        bar.texture() == null ? null : source(bar.texture())));
                case Button button -> at.button(button.label(), button.action(), actions -> {
                    if (paint(index) instanceof Button current) {
                        current.click().accept(new KubeJSGuiActionContext(actions::has, actions::isAvailable, actions::trigger));
                    }
                });
                case Draw ignored -> at.draw(frame -> {
                    if (paint(index) instanceof Draw current) {
                        renderer.draw(frame, area, state(frame.state()), current);
                    }
                });
            }
        }
    }
}
