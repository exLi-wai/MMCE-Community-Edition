package com.lw.modularmachine.menu.module;

import com.lw.modularmachine.api.hatch.HatchFeatures;

import net.minecraft.resources.ResourceLocation;

import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

public record ModuleDescriptor(ResourceLocation typeId, String instanceId, int moduleIndex, int moduleVersion) {

    public static final int MAX_MODULES = HatchFeatures.MAX_MODULES;
    public static final int MAX_TYPE_LENGTH = 128;
    public static final int MAX_NAME_LENGTH = 64;
    private static final Pattern INSTANCE = Pattern.compile("[a-z0-9_-]+");

    public ModuleDescriptor {
        if (typeId.getPath().isEmpty() || typeId.toString().length() > MAX_TYPE_LENGTH || instanceId.length() > MAX_NAME_LENGTH || !INSTANCE.matcher(instanceId).matches() || moduleIndex < 0 || moduleIndex >= MAX_MODULES || moduleVersion < 1) {
            throw new IllegalArgumentException("Invalid menu module identity");
        }
    }

    public static List<ModuleDescriptor> validate(List<ModuleDescriptor> descriptors) {
        if (descriptors.size() > MAX_MODULES) {
            throw new IllegalArgumentException("Too many menu modules");
        }
        var copy = List.copyOf(descriptors);
        var names = new HashSet<String>();
        for (int i = 0; i < copy.size(); i++) {
            var descriptor = copy.get(i);
            if (descriptor.moduleIndex() != i || !names.add(descriptor.instanceId())) {
                throw new IllegalArgumentException("Ambiguous menu module identity");
            }
        }
        return copy;
    }
}
