package com.lw.modularmachine.machine.controller.registration;

import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Entry;

import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Internal startup declarations. The catalog seals them before deferred
 * registrations.
 */
public final class ControllerStartup {

    private record Role(ResourceLocation machine, boolean factory) {}

    private static Map<ResourceLocation, MachineControllerRegistrationFlags> roles = new HashMap<>();
    private static final Map<Role, Entry> overrides = new HashMap<>();
    private static volatile boolean frozen;

    private ControllerStartup() {}

    private static void editable() {
        if (frozen)
            throw new IllegalStateException("Controller registration is closed. Restart the client and server");
    }

    public static synchronized void registerRoles(ResourceLocation machine, boolean hasFactory, boolean factoryOnly) {
        editable();
        if (roles.putIfAbsent(machine, new MachineControllerRegistrationFlags(hasFactory, factoryOnly)) != null)
            throw new IllegalArgumentException("Duplicate controller roles for " + machine);
    }

    public static synchronized void register(Entry entry) {
        editable();
        var key = new Role(entry.machine(), entry.factory());
        if (overrides.putIfAbsent(key, entry) != null)
            throw new IllegalArgumentException("Duplicate controller override " + key);
    }

    static synchronized void freeze() {
        roles = Map.copyOf(roles);
        frozen = true;
    }

    static synchronized MachineControllerRegistrationFlags resolveRoles(ResourceLocation machine, MachineControllerRegistrationFlags configured) {
        return roles.getOrDefault(machine, configured);
    }

    /** A reload may change the file but cannot replace registered controllers. */
    public static MachineControllerRegistrationFlags roles(ResourceLocation id, MachineControllerRegistrationFlags configured) {
        if (frozen) {
            var registered = DedicatedControllerCatalog.machine(id);
            if (registered != null) {
                return new MachineControllerRegistrationFlags(registered.hasFactory(), registered.factoryOnly());
            }
        }
        return resolveRoles(id, configured);
    }

    static synchronized Entry resolve(Entry generated) {
        return overrides.getOrDefault(new Role(generated.machine(), generated.factory()), generated);
    }

    static synchronized void validate(Set<ResourceLocation> machines, List<Entry> entries, Set<ResourceLocation> skipped) {
        for (var machine : roles.keySet()) {
            if (!machines.contains(machine) && !skipped.contains(machine)) {
                throw new IllegalArgumentException("Controller roles reference unknown machine " + machine);
            }
        }
        for (var entry : overrides.values()) {
            if (!skipped.contains(entry.machine()) && !entries.contains(entry)) {
                throw new IllegalArgumentException("Controller override requires an existing machine and enabled role");
            }
        }
        overrides.clear();
    }
}
