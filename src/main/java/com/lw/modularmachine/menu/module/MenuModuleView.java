package com.lw.modularmachine.menu.module;

import com.lw.modularmachine.network.gui.MenuModulePayloads.MenuOpenData;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionResult;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleResyncRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleStateUpdate;

import java.util.Arrays;
import java.util.List;

/**
 * A menu-local replica. Only a matching open can establish identity and only state can advance the displayed revision.
 */
public final class MenuModuleView implements UiBindingSource {

    private final List<ModuleDescriptor> descriptors;
    private final SlotPlan slots;
    private final ModuleCodecRegistry.Type<?, ?>[] types;
    private final UiBindingSource[] states;
    private final long[] revisions;
    private final long[] pending;
    private final ModuleActionResult[] results;
    private MenuOpenData open;
    private long sequence;

    public MenuModuleView(ModuleCodecRegistry registry, List<ModuleDescriptor> descriptors, SlotPlan slots) {
        this.descriptors = ModuleDescriptor.validate(descriptors);
        this.slots = slots;
        types = this.descriptors.stream().map(registry::require).toArray(ModuleCodecRegistry.Type[]::new);
        states = new UiBindingSource[types.length];
        revisions = new long[types.length];
        pending = new long[types.length];
        results = new ModuleActionResult[types.length];
        Arrays.fill(revisions, -1);
        Arrays.fill(states, UiBindingSource.EMPTY);
    }

    public List<ModuleDescriptor> descriptors() {
        return descriptors;
    }

    public void accept(MenuOpenData message) {
        if (open == null && descriptors.equals(message.modules()) && slots.equals(message.slots())) {
            open = message;
        }
    }

    public ModuleResyncRequest accept(ModuleStateUpdate message) {
        if (open == null || !open.matches(message)) {
            return null;
        }
        int index = message.moduleIndex();
        if (message.revision() < revisions[index]) {
            return null;
        }
        // v1 codecs describe whole values. Never install an unrecognized delta as a snapshot.
        if (!message.fullSnapshot()) {
            return new ModuleResyncRequest(open.containerId(), open.session(), open.generation(), index, Math.max(0, revisions[index]));
        }
        states[index] = types[index].decodeState(message.payload());
        revisions[index] = message.revision();
        return null;
    }

    public ModuleActionRequest request(int index, int actionId, byte[] bytes) {
        if (open == null || index < 0 || index >= types.length || revisions[index] < 0) {
            return null;
        }
        var request = new ModuleActionRequest(open.containerId(), open.session(), open.generation(), index, actionId,
                revisions[index], ++sequence, bytes);
        pending[index] = sequence;
        results[index] = null;
        return request;
    }

    public void accept(ModuleActionResult result) {
        if (open != null && open.matches(result) && pending[result.moduleIndex()] == result.sequence()) {
            results[result.moduleIndex()] = result;
            pending[result.moduleIndex()] = 0;
        }
    }

    public ModuleActionResult result(int index) {
        return results[index];
    }

    @Override
    public UiBindingValue get(String key) {
        int split = key.indexOf('.');
        if (split > 0) {
            String instance = key.substring(0, split);
            for (var descriptor : descriptors) {
                if (descriptor.instanceId().equals(instance)) {
                    return states[descriptor.moduleIndex()].get(key.substring(split + 1));
                }
            }
        }
        return UiBindingValue.EMPTY;
    }
}
