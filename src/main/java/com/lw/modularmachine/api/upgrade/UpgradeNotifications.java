package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.api.controller.MachineEvents;
import com.lw.modularmachine.machine.upgrade.UpgradeNotificationPublisher;

import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

/**
 * Read-only machine notifications, once per active installed upgrade source.
 */
public final class UpgradeNotifications {

    public enum Type {
        MACHINE_PRE_TICK,
        MACHINE_POST_TICK,
        STRUCTURE_FORMED,
        STRUCTURE_UPDATE
    }

    public record Context(Type type, MachineEvents.Context machineEvent) {

        public Context {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(machineEvent, "machineEvent");
            if (!machineEvent.type().name().equals(type.name())) {
                throw new IllegalArgumentException("Invalid upgrade notification context");
            }
        }
    }

    @FunctionalInterface
    public interface Listener {

        void onEvent(Context context, UpgradeEvents.Upgrade upgrade);
    }

    private UpgradeNotifications() {}

    public static void register(ResourceLocation id, Listener listener) {
        UpgradeNotificationPublisher.register(id, listener);
    }

    public static void remove(ResourceLocation id) {
        UpgradeNotificationPublisher.remove(id);
    }

    public static void invalidate(ResourceLocation id) {
        UpgradeNotificationPublisher.invalidate(id);
    }

    public static boolean isRegistered(ResourceLocation id) {
        return UpgradeNotificationPublisher.isRegistered(id);
    }
}
