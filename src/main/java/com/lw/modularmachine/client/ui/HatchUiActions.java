package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.api.hatch.HatchFeatures.Module;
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

    public Action face(String channel, Direction face) {
        return buttons.getOrDefault(Module.AUTO_IO.instanceId(channel) + "." + face.getName(), Action.DISABLED);
    }

    public static HatchUiActions single(HatchDefinition definition, Action group, Action gauge, Action settings, BooleanSupplier editable, Consumer<Direction> toggle) {
        var buttons = new HashMap<String, Action>();
        var channel = definition.singleChannel();
        var spec = channel.spec();
        String id = channel.id();
        if (spec.hasGauge()) {
            boolean canActivate = spec.supportsContainer() && gauge != null;
            var activate = canActivate ? gauge : Action.DISABLED;
            buttons.put(Module.GAUGE.instanceId(id) + ".activate", activate);
            buttons.put("gauge.activate", activate);
        }
        if (spec.supportsInputGroup() && group != null) {
            buttons.put(HatchMenuModules.INPUT_GROUP + ".open", group);
            buttons.put("group.open", group);
        }
        if (spec.supportsAutoIoSettings() && settings != null) {
            buttons.put("auto_io.open", settings);
            for (var face : Direction.values()) {
                var action = new Action(editable, () -> toggle.accept(face));
                buttons.put("auto_io." + face.getName(), action);
                buttons.put(Module.AUTO_IO.instanceId(id) + "." + face.getName(), action);
            }
        }
        return new HatchUiActions(buttons, (index, action, bytes) -> {});
    }

    public static HatchUiActions combined(HatchDefinition definition, List<ModuleDescriptor> modules, UiBindingSource source, UiRoot.Actions send, BooleanSupplier allowed, BooleanSupplier holding, Action settings) {
        if (definition.hasSingleChannel() || !HatchMenuModules.descriptors(definition).equals(modules)) {
            throw new IllegalArgumentException("Unexpected port modules");
        }
        var buttons = new HashMap<String, Action>();
        for (var descriptor : modules) {
            String name = descriptor.instanceId();
            int index = descriptor.moduleIndex();
            if (Module.AUTO_IO.matches(name)) {
                buttons.put("auto_io.open", settings);
                var editable = UiBindingPredicate.flag(name + ".editable");
                for (var face : Direction.values()) {
                    buttons.put(name + "." + face.getName(), new Action(() -> allowed.getAsBoolean() && editable.test(source), () -> {
                        boolean enabled = (source.integer(name + ".mask") & (1 << face.get3DDataValue())) == 0;
                        var change = new HatchMenuModules.SetFace(face, enabled);
                        send.send(index, HatchMenuModules.SET_FACE, HatchMenuModules.AUTO_IO.encodeAction(HatchMenuModules.SET_FACE, change));
                    }));
                }
            } else if (HatchMenuModules.INPUT_GROUP.equals(name)) {
                var ready = UiBindingPredicate.exists(name + ".value");
                buttons.put(name + ".open", new Action(() -> allowed.getAsBoolean() && ready.test(source), () -> send.send(index, HatchMenuModules.ACTIVATE, new byte[0])));
            } else {
                var channel = definition.channel(name.substring(name.indexOf('_') + 1)).orElseThrow();
                var supported = UiBindingPredicate.compare(name + ".capacity", UiBindingPredicate.Comparison.GT, new UiBindingValue.LongValue(0));
                Action activate = Action.DISABLED;
                if (channel.spec().supportsContainer()) {
                    activate = new Action(
                            () -> allowed.getAsBoolean() && holding.getAsBoolean() && supported.test(source),
                            () -> send.send(index, HatchMenuModules.ACTIVATE, new byte[0]));
                }
                buttons.put(name + ".activate", activate);
            }
        }
        return new HatchUiActions(buttons, send);
    }
}
