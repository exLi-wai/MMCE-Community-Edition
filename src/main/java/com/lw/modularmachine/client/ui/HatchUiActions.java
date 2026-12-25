package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.module.ModuleDescriptor;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;

import net.minecraft.core.Direction;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** A per-menu whitelist shared by template buttons and built-in controls. No packet fields come from JSON. */
public record HatchUiActions(Map<String, Action> buttons, UiRoot.Actions send) {

    public HatchUiActions {
        buttons = Map.copyOf(buttons);
    }

    public boolean hasFaces(String channel) {
        return buttons.containsKey("io_" + channel + "." + Direction.UP.getName());
    }

    public static HatchUiActions single(HatchDefinition definition, Action group, Action gauge, Action settings, BooleanSupplier editable, Consumer<Direction> toggle) {
        var buttons = new HashMap<String, Action>();
        var channel = definition.singleChannel();
        var kind = channel.spec().kind();
        String id = channel.id();
        if (kind.resource() != ResourceType.ITEM) {
            var activate = kind.resource() == ResourceType.ENERGY ? Action.DISABLED : gauge;
            buttons.put("gauge_" + id + ".activate", activate);
            buttons.put("gauge.activate", activate);
        }
        if (kind.resource() != ResourceType.ENERGY) {
            if (kind.isInput() && group != null) {
                buttons.put("group_" + id + ".open", group);
                buttons.put("group.open", group);
            }
            if (settings != null) {
                buttons.put("auto_io.open", settings);
                for (var face : Direction.values()) {
                    var action = new Action(editable, () -> toggle.accept(face));
                    buttons.put("auto_io." + face.getName(), action);
                    buttons.put("io_" + id + "." + face.getName(), action);
                }
            }
        }
        return new HatchUiActions(buttons, (index, action, bytes) -> {});
    }

    public static HatchUiActions combined(HatchDefinition definition, List<ModuleDescriptor> modules, UiBindingSource source, UiRoot.Actions send, BooleanSupplier allowed, BooleanSupplier holding) {
        if (definition.hasSingleChannel() || !HatchMenuModules.descriptors(definition).equals(modules)) {
            throw new IllegalArgumentException("Unexpected port modules");
        }
        var buttons = new HashMap<String, Action>();
        for (var descriptor : modules) {
            String name = descriptor.instanceId();
            int index = descriptor.moduleIndex();
            if (name.startsWith("io_")) {
                var editable = UiBindingPredicate.flag(name + ".editable");
                for (var face : Direction.values()) {
                    buttons.put(name + "." + face.getName(), new Action(() -> allowed.getAsBoolean() && editable.test(source), () -> {
                        boolean enabled = (source.integer(name + ".mask") & (1 << face.get3DDataValue())) == 0;
                        var change = new HatchMenuModules.SetFace(face, enabled);
                        send.send(index, HatchMenuModules.SET_FACE, HatchMenuModules.AUTO_IO.encodeAction(HatchMenuModules.SET_FACE, change));
                    }));
                }
            } else if (name.startsWith("group_")) {
                var ready = UiBindingPredicate.exists(name + ".value");
                buttons.put(name + ".open", new Action(() -> allowed.getAsBoolean() && ready.test(source), () -> send.send(index, HatchMenuModules.ACTIVATE, new byte[0])));
            } else {
                var channel = definition.channel(name.substring("gauge_".length())).orElseThrow();
                var supported = UiBindingPredicate.compare(name + ".capacity", UiBindingPredicate.Comparison.GT, new UiBindingValue.LongValue(0));
                var activate = channel.spec().kind().resource() == ResourceType.ENERGY ? Action.DISABLED : new Action(
                        () -> allowed.getAsBoolean() && holding.getAsBoolean() && supported.test(source),
                        () -> send.send(index, HatchMenuModules.ACTIVATE, new byte[0]));
                buttons.put(name + ".activate", activate);
            }
        }
        return new HatchUiActions(buttons, send);
    }
}
