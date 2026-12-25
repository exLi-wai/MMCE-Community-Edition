package com.lw.modularmachine.api.client.gui;

import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** Valid only during customization. All positions are in GUI pixels relative to the window or tab page. */
public interface MachineGuiBuilder {

    MachineGuiBuilder window(int width, int height);

    MachineGuiBuilder layout(GuiLayoutMode mode);

    /** Zero columns inherits the host's grid policy. The rule replaces any earlier rule for this name. */
    MachineGuiBuilder region(String name, GuiRect bounds, int columns, Predicate<GuiStateView> visible);

    default MachineGuiBuilder region(String name, GuiRect bounds, int columns, boolean visible) {
        return region(name, bounds, columns, state -> visible);
    }

    default MachineGuiBuilder region(String name, GuiRect bounds) {
        return region(name, bounds, 0, true);
    }

    MachineGuiBuilder addExclusion(GuiRect bounds);

    /** Select the paint layer and area for one or more decorations. */
    Elements at(GuiLayer layer, GuiRect bounds);

    interface Elements {

        /** Allow drawing outside the window, report the area to viewers and consume pointer presses. */
        Elements floating();

        Elements visibleWhen(Predicate<GuiStateView> condition);

        void text(Function<GuiStateView, Component> value, int color, boolean shadow);

        default void text(Component value, int color, boolean shadow) {
            text(state -> value, color, shadow);
        }

        void gradient(int from, int to, boolean horizontal);

        void texture(GuiTextureRegion region);

        void nineSlice(GuiNineSlice slice);

        void progress(GuiProgressFill fill);

        void tooltip(Function<GuiStateView, List<Component>> lines);

        default void tooltip(Component line) {
            tooltip(state -> List.of(line));
        }

        /** The host checks the named action again when the player clicks. Unknown actions are disabled. */
        default void button(String label, String action) {
            button(label, action, actions -> actions.trigger(action));
        }

        /** The click callback may request its declared action once. A failed callback discards the request. */
        void button(String label, String action, Consumer<GuiActionView> click);

        void draw(GuiDrawCallback callback);
    }
}
