package com.lw.modularmachine.machine.configuration;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.resources.ResourceLocation;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/** One source, in assembly and contribution order. Empty cards have no component. */
public record ConfigurationSnapshot(List<ConfigurationData> entries) {

    public static final int MAX_ENTRIES = 32;

    public ConfigurationSnapshot {
        if (entries.isEmpty() || entries.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("Invalid configuration count");
        }
        entries = List.copyOf(entries);
        var ids = new HashSet<ResourceLocation>();
        for (var entry : entries) {
            if (!entry.type().valueClass().isInstance(entry) || !ids.add(entry.type().id())) {
                throw new IllegalArgumentException("Incorrect or duplicate configuration " + entry.type().id());
            }
        }
    }

    public static ConfigurationSnapshot of(ConfigurationData... values) {
        return new ConfigurationSnapshot(List.of(values));
    }

    public <T extends ConfigurationData> Optional<T> find(ConfigurationType<T> type) {
        for (var entry : entries) {
            if (entry.type() == type) {
                return Optional.of(type.valueClass().cast(entry));
            }
        }
        return Optional.empty();
    }

    public Component typeName() {
        return entries.size() == 1 ? entries.getFirst().typeName() : ComponentUtils.formatList(entries, ConfigurationData::typeName);
    }

    Component syncFailure() {
        return entries.size() == 1 ? entries.getFirst().syncFailure() : ConfigurationData.feedback("unavailable");
    }

    ConfigurationSnapshot syncSample() {
        return new ConfigurationSnapshot(entries.stream().map(entry -> {
            var sample = entry.syncSample();
            if (sample.type() != entry.type()) {
                throw new IllegalArgumentException("Wrong sample type");
            }
            return sample;
        }).toList());
    }
}
