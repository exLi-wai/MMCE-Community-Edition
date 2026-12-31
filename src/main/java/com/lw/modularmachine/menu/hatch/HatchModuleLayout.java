package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.api.hatch.HatchFeatures.Module;
import com.lw.modularmachine.machine.component.HatchChannelSpec;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.menu.module.ModuleDescriptor;

import java.util.ArrayList;
import java.util.List;

/** Local channel bindings in wire order. Only descriptors are sent to the other side. */
public final class HatchModuleLayout {

    public sealed interface Entry permits Channel, InputGroup {

        ModuleDescriptor descriptor();
    }

    public record Channel(HatchChannelSpec channel, Module module, ModuleDescriptor descriptor) implements Entry {}

    public record InputGroup(ModuleDescriptor descriptor) implements Entry {}

    private final List<Entry> entries;

    private HatchModuleLayout(List<Entry> entries) {
        this.entries = List.copyOf(entries);
    }

    public static HatchModuleLayout of(HatchDefinition definition) {
        var entries = new ArrayList<Entry>();
        for (var channel : definition.channels()) {
            for (var module : channel.modules()) {
                String name = module.instanceId(channel.id());
                var descriptor = switch (module) {
                    case GAUGE -> new ModuleDescriptor(HatchMenuModules.GAUGE_ID, name, entries.size(), HatchMenuModules.GAUGE_VERSION);
                    case AUTO_IO -> HatchMenuModules.AUTO_IO.descriptor(name, entries.size());
                };
                entries.add(new Channel(channel, module, descriptor));
            }
        }
        if (definition.supportsInputGroup()) {
            entries.add(new InputGroup(HatchMenuModules.GROUP.descriptor(HatchMenuModules.INPUT_GROUP, entries.size())));
        }
        return new HatchModuleLayout(entries);
    }

    public List<Entry> entries() {
        return entries;
    }

    public List<ModuleDescriptor> descriptors() {
        return entries.stream().map(Entry::descriptor).toList();
    }
}
