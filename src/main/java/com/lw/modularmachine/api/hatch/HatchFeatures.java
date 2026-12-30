package com.lw.modularmachine.api.hatch;

import com.lw.modularmachine.api.component.ResourceType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Static capabilities of a hatch channel. No world, configuration or runtime binding is needed. */
public interface HatchFeatures {

    int MAX_CHANNEL_ID_LENGTH = 64;
    int MAX_MODULE_NAME_LENGTH = 64;
    int MAX_MODULES = 512;
    int MAX_SLOT_SEGMENTS = 128;
    int MAX_CONTAINER_SLOTS = Short.MAX_VALUE;
    int PLAYER_SLOTS = 36;

    ResourceType resource();

    /** Declared capacity before configuration and any retained slots are applied. */
    long capacity();

    HatchDirection direction();

    boolean network();

    default boolean supportsAutoIoSettings() {
        return !network() && resource() != ResourceType.ENERGY;
    }

    default boolean supportsInputGroup() {
        return direction() == HatchDirection.INPUT && (resource() == ResourceType.ITEM || resource() == ResourceType.FLUID || resource() == ResourceType.CHEMICAL);
    }

    default boolean supportsContainer() {
        return !network() && (resource() == ResourceType.FLUID || resource() == ResourceType.CHEMICAL);
    }

    /** Higher priority first, with ties resolved in channel declaration order. */
    default int containerPriority() {
        return resource() == ResourceType.CHEMICAL ? 1 : 0;
    }

    default boolean supportsComparator() {
        return !network() && (resource() == ResourceType.ITEM || resource() == ResourceType.FLUID || resource() == ResourceType.ENERGY);
    }

    default boolean hasGauge() {
        return resource() == ResourceType.FLUID || resource() == ResourceType.CHEMICAL || resource() == ResourceType.ENERGY;
    }

    enum Module {

        GAUGE("gauge_"),
        AUTO_IO("io_");

        private final String prefix;

        Module(String prefix) {
            this.prefix = prefix;
        }

        public String instanceId(String channel) {
            return prefix + channel;
        }

        public boolean matches(String name) {
            return name.startsWith(prefix);
        }
    }

    /** Channel modules in wire order. A shared input group, when present, follows all channels. */
    default List<Module> modules() {
        var modules = new ArrayList<Module>(2);
        if (hasGauge()) {
            modules.add(Module.GAUGE);
        }
        if (supportsAutoIoSettings()) {
            modules.add(Module.AUTO_IO);
        }
        return List.copyOf(modules);
    }

    /** Check the nominal layout. A live menu additionally checks retained inventory slots. */
    static void validateLayout(String name, Map<String, ? extends HatchFeatures> channels) {
        int modules = channels.values().stream().anyMatch(HatchFeatures::supportsInputGroup) ? 1 : 0;
        int segments = 2;
        long slots = 0;
        for (var entry : channels.entrySet()) {
            String id = entry.getKey();
            var channel = entry.getValue();
            if (id.length() > MAX_CHANNEL_ID_LENGTH || !id.matches("[a-z][a-z0-9_]*")) {
                throw new IllegalArgumentException("Invalid channel ID '" + id + "' in " + name);
            }
            for (var module : channel.modules()) {
                String instance = module.instanceId(id);
                if (instance.length() > MAX_MODULE_NAME_LENGTH) {
                    throw new IllegalArgumentException("Channel ID '" + id + "' makes module instance '" + instance + "' exceed the " + MAX_MODULE_NAME_LENGTH + "-character limit in " + name);
                }
                modules++;
            }
            if (channel.resource() == ResourceType.ITEM) {
                segments++;
                slots += channel.capacity();
            }
        }
        if (segments > MAX_SLOT_SEGMENTS) {
            throw new IllegalArgumentException(name + " derives " + segments + " SlotPlan segments, maximum is " + MAX_SLOT_SEGMENTS);
        }
        if (modules > MAX_MODULES) {
            throw new IllegalArgumentException(name + " derives " + modules + " modules, maximum is " + MAX_MODULES);
        }
        if (slots + PLAYER_SLOTS > MAX_CONTAINER_SLOTS) {
            throw new IllegalArgumentException(name + " has " + slots + " item slots plus " + PLAYER_SLOTS + " player slots, exceeding " + MAX_CONTAINER_SLOTS);
        }
    }
}
